package com.rebate.dxt;

import com.fasterxml.jackson.databind.JsonNode;
import com.shangcheng.dxt.service.DxtAuthService;
import com.shangcheng.dxt.service.DxtClient;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * DXT 选品库返利全量快照（方案 A）：每天把 /catalog/items 全量抓一遍，
 * 商品明细 + 品牌聚合 + 分类聚合同日覆盖写入，并记一条抓取日志。
 *
 * 只读上游接口，不做任何提交/认领动作。
 */
@Service
public class DxtSnapshotService {

    private static final Logger log = LogManager.getLogger(DxtSnapshotService.class);

    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    /** 上游单页上限实测为 50（传更大值也只返回 50） */
    private static final int PAGE_SIZE = 50;
    /** 翻页安全上限（50 * 400 = 2 万条，远超当前 5581） */
    private static final int MAX_PAGES = 400;
    /** 每页间隔，避免触发上游风控 */
    private static final long PAGE_INTERVAL_MS = 250L;

    private final DxtClient dxtClient;
    private final DxtAuthService dxtAuth;
    private final DxtSnapshotRepository repository;

    public DxtSnapshotService(DxtClient dxtClient, DxtAuthService dxtAuth, DxtSnapshotRepository repository) {
        this.dxtClient = dxtClient;
        this.dxtAuth = dxtAuth;
        this.repository = repository;
    }

    /**
     * 抓取并写入当天快照。可重复调用（同一天覆盖）。返回执行摘要。
     */
    public Map<String, Object> crawl() {
        String statDate = LocalDate.now().format(DATE_FMT);
        String startedAt = LocalDateTime.now().format(FMT);
        long begin = System.currentTimeMillis();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("statDate", statDate);

        String token = dxtAuth.currentToken();
        if (token == null || token.isBlank()) {
            String msg = "DXT 未登录，无法抓取选品库";
            log.warn("{}（{}）", msg, statDate);
            repository.saveLog(statDate, startedAt, LocalDateTime.now().format(FMT),
                    0, 0, 0, 0, 0, null, null, System.currentTimeMillis() - begin, "fail", msg);
            result.put("ok", false);
            result.put("message", msg);
            return result;
        }

        Double[] factor = readUserFactor(token);
        List<Item> items = new ArrayList<>();
        int page = 1;
        int totalReported = 0;
        try {
            while (page <= MAX_PAGES) {
                JsonNode data = dxtClient.searchItems(token, null, null, null, "commission", page, PAGE_SIZE, null);
                if (data == null) {
                    break;
                }
                int total = data.path("total").asInt(0);
                if (total > totalReported) {
                    totalReported = total;
                }
                JsonNode records = data.path("records");
                if (!records.isArray() || records.isEmpty()) {
                    break;
                }
                for (JsonNode rec : records) {
                    items.add(Item.of(rec));
                }
                if (records.size() < PAGE_SIZE) {
                    break;
                }
                if (totalReported > 0 && items.size() >= totalReported) {
                    break;
                }
                page++;
                sleep(PAGE_INTERVAL_MS);
            }
        } catch (Exception e) {
            String msg = "抓取中断：" + e.getMessage();
            log.error("DXT 快照抓取失败（{}）：已抓 {} 条", statDate, items.size(), e);
            if (items.isEmpty()) {
                repository.saveLog(statDate, startedAt, LocalDateTime.now().format(FMT),
                        page, 0, 0, 0, totalReported, factor[0], factor[1],
                        System.currentTimeMillis() - begin, "fail", msg);
                result.put("ok", false);
                result.put("message", msg);
                return result;
            }
            // 部分成功：已抓到的照写，日志标记 fail 便于发现
        }

        if (items.isEmpty()) {
            String msg = "选品库返回 0 条";
            repository.saveLog(statDate, startedAt, LocalDateTime.now().format(FMT),
                    page, 0, 0, 0, totalReported, factor[0], factor[1],
                    System.currentTimeMillis() - begin, "fail", msg);
            result.put("ok", false);
            result.put("message", msg);
            return result;
        }

        // 排名：按返利率倒序、返利率相同按商品 id 升序
        items.sort((a, b) -> {
            int c = Double.compare(nz(b.rate), nz(a.rate));
            return c != 0 ? c : a.itemId.compareTo(b.itemId);
        });
        String capturedAt = LocalDateTime.now().format(FMT);
        List<Object[]> itemRows = new ArrayList<>(items.size());
        for (int i = 0; i < items.size(); i++) {
            Item it = items.get(i);
            itemRows.add(new Object[]{
                    statDate, capturedAt, it.itemId, it.shopName, it.itemName,
                    it.brandId, it.brandName, it.categoryId, it.categoryName,
                    it.rate, it.subsidy, it.shareLink, it.coverUrl, it.expireTime,
                    it.favorite, i + 1});
        }

        List<Object[]> brandRows = buildBrandRows(statDate, items);
        List<Object[]> categoryRows = buildCategoryRows(statDate, items);
        repository.replaceDay(statDate, itemRows, brandRows, categoryRows);
        int mapped = rebuildShopBrandMap(statDate);

        long elapsed = System.currentTimeMillis() - begin;
        repository.saveLog(statDate, startedAt, LocalDateTime.now().format(FMT), page,
                itemRows.size(), brandRows.size(), categoryRows.size(), totalReported,
                factor[0], factor[1], elapsed, "ok",
                totalReported > 0 && itemRows.size() < totalReported
                        ? "条数少于上游 total（" + itemRows.size() + "/" + totalReported + "）"
                        : null);
        log.info("DXT 快照完成：{} 商品 {} 条 / 品牌 {} 个 / 分类 {} 个，店铺映射 {} 个，耗时 {}ms，上游 total={}",
                statDate, itemRows.size(), brandRows.size(), categoryRows.size(), mapped, elapsed, totalReported);

        result.put("ok", true);
        result.put("itemCount", itemRows.size());
        result.put("brandCount", brandRows.size());
        result.put("categoryCount", categoryRows.size());
        result.put("shopMappedCount", mapped);
        result.put("pageCount", page);
        result.put("totalReported", totalReported);
        result.put("elapsedMs", elapsed);
        return result;
    }

    // ==================== 店铺 → 品牌 映射 ====================

    /**
     * 用 shop 表的店铺名去匹配快照里的 shop_name，得到该店铺在选品库里的真实品牌。
     *
     * 匹配顺序（逐级放宽）：① 完全相同 → ② 去掉末尾“直播间”后相同 → ③ 包含关系（双向，取商品数多的）。
     * 一个店铺命中多个品牌时，取「命中商品数最多」的那个（防同名店铺串品牌）。
     *
     * @return 成功映射的店铺数
     */
    public int rebuildShopBrandMap(String statDate) {
        List<Map<String, Object>> myShops = repository.findMyShops();
        List<Map<String, Object>> counts = repository.findShopBrandCounts(statDate);
        if (myShops.isEmpty() || counts.isEmpty()) {
            repository.replaceShopBrandMap(new ArrayList<>());
            return 0;
        }

        // shop_name → (brandId → 商品数)
        Map<String, Map<String, Map<String, Object>>> byName = new LinkedHashMap<>();
        for (Map<String, Object> row : counts) {
            String name = str(row.get("shopName"));
            String brandId = str(row.get("brandId"));
            if (name.isEmpty() || brandId.isEmpty()) {
                continue;
            }
            byName.computeIfAbsent(name, k -> new LinkedHashMap<>())
                    .put(brandId, row);
        }

        String now = LocalDateTime.now().format(FMT);
        List<Object[]> rows = new ArrayList<>();
        for (Map<String, Object> shop : myShops) {
            Object idObj = shop.get("shopId");
            String shopName = str(shop.get("shopName"));
            if (idObj == null || shopName.isEmpty()) {
                continue;
            }
            List<String> names = matchShopNames(shopName, byName);
            if (names.isEmpty()) {
                continue;
            }
            // 汇总命中的品牌商品数
            Map<String, Integer> brandCnt = new LinkedHashMap<>();
            Map<String, String> brandName = new LinkedHashMap<>();
            int total = 0;
            for (String n : names) {
                for (Map<String, Object> row : byName.get(n).values()) {
                    String brandId = str(row.get("brandId"));
                    int cnt = ((Number) row.get("cnt")).intValue();
                    brandCnt.merge(brandId, cnt, Integer::sum);
                    brandName.put(brandId, str(row.get("brandName")));
                    total += cnt;
                }
            }
            if (brandCnt.isEmpty()) {
                continue;
            }
            String bestBrand = null;
            int bestCnt = -1;
            for (Map.Entry<String, Integer> e : brandCnt.entrySet()) {
                if (e.getValue() > bestCnt) {
                    bestCnt = e.getValue();
                    bestBrand = e.getKey();
                }
            }
            String manualBrand = str(shop.get("manualBrand"));
            String brandNameOfBest = brandName.get(bestBrand);
            rows.add(new Object[]{
                    statDate, ((Number) idObj).longValue(), shopName, bestBrand, brandNameOfBest,
                    manualBrand, agreeBrand(manualBrand, brandNameOfBest),
                    bestCnt, total, total == 0 ? null : round4((double) bestCnt / total), now});
        }
        repository.replaceShopBrandMap(rows);
        log.info("DXT 店铺→品牌映射重建：{} 个店铺，成功 {} 个（快照日 {}）", myShops.size(), rows.size(), statDate);
        return rows.size();
    }

    /** 人工填的品牌与上游品牌是否互相对应（互相包含即视为一致；任一为空则 null） */
    private static Integer agreeBrand(String manual, String upstream) {
        String m = normalizeShopName(manual).toLowerCase();
        String u = normalizeShopName(upstream).toLowerCase();
        if (m.isEmpty() || u.isEmpty()) {
            return null;
        }
        return (m.contains(u) || u.contains(m)) ? 1 : 0;
    }

    /** 三级匹配：完全相同 → 去“直播间” → 包含关系 */
    private List<String> matchShopNames(String shopName, Map<String, Map<String, Map<String, Object>>> byName) {
        List<String> hit = new ArrayList<>();
        String key = normalizeShopName(shopName);
        for (String n : byName.keySet()) {
            if (normalizeShopName(n).equals(key)) {
                hit.add(n);
            }
        }
        if (!hit.isEmpty()) {
            return hit;
        }
        // 包含关系：取所有双向包含的候选
        for (String n : byName.keySet()) {
            String nn = normalizeShopName(n);
            if (nn.isEmpty() || key.isEmpty()) {
                continue;
            }
            if (nn.contains(key) || key.contains(nn)) {
                hit.add(n);
            }
        }
        return hit;
    }

    /** 店铺名归一化：去空白 + 去末尾“直播间” */
    private static String normalizeShopName(String s) {
        String v = s == null ? "" : s.replaceAll("\\s+", "").trim();
        while (v.endsWith("直播间")) {
            v = v.substring(0, v.length() - 3);
        }
        return v;
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private static double round4(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }

    // ==================== 聚合 ====================

    private List<Object[]> buildBrandRows(String statDate, List<Item> items) {
        Map<String, BrandAgg> map = new LinkedHashMap<>();
        for (Item it : items) {
            if (it.brandId.isEmpty()) {
                continue;
            }
            BrandAgg agg = map.computeIfAbsent(it.brandId,
                    k -> new BrandAgg(it.brandId, it.brandName, it.categoryId, it.categoryName));
            agg.add(it);
        }
        List<Object[]> rows = new ArrayList<>(map.size());
        for (BrandAgg agg : map.values()) {
            Object[] stat = agg.stat();
            rows.add(new Object[]{
                    statDate, agg.brandId, agg.brandName, agg.categoryId, agg.categoryName,
                    agg.itemCount, agg.ratedCount,
                    stat[0], stat[1], stat[2], stat[3], stat[4], stat[5],
                    agg.topItemId, agg.topItemName, agg.topRate});
        }
        return rows;
    }

    private List<Object[]> buildCategoryRows(String statDate, List<Item> items) {
        Map<String, CategoryAgg> map = new LinkedHashMap<>();
        for (Item it : items) {
            if (it.categoryId.isEmpty()) {
                continue;
            }
            CategoryAgg agg = map.computeIfAbsent(it.categoryId,
                    k -> new CategoryAgg(it.categoryId, it.categoryName));
            agg.add(it);
        }
        List<Object[]> rows = new ArrayList<>(map.size());
        for (CategoryAgg agg : map.values()) {
            Object[] stat = agg.stat();
            rows.add(new Object[]{
                    statDate, agg.categoryId, agg.categoryName, agg.itemCount, agg.brandIds.size(),
                    stat[0], stat[1], stat[2],
                    agg.topItemId, agg.topItemName, agg.topRate});
        }
        return rows;
    }

    /** 品牌聚合：统计只算 commissionRate &gt; 0 的商品，避免 0 返利把均值拉垮 */
    private static class BrandAgg {
        final String brandId;
        final String brandName;
        final String categoryId;
        final String categoryName;
        int itemCount;
        int ratedCount;
        final List<Double> rates = new ArrayList<>();
        final List<Double> subsidies = new ArrayList<>();
        String topItemId = "";
        String topItemName = "";
        double topRate = 0;

        BrandAgg(String brandId, String brandName, String categoryId, String categoryName) {
            this.brandId = brandId;
            this.brandName = brandName;
            this.categoryId = categoryId;
            this.categoryName = categoryName;
        }

        void add(Item it) {
            itemCount++;
            if (it.rate != null) {
                rates.add(it.rate);
                if (it.rate > 0) {
                    ratedCount++;
                }
                if (it.rate > topRate) {
                    topRate = it.rate;
                    topItemId = it.itemId;
                    topItemName = it.itemName;
                }
            }
            if (it.subsidy != null) {
                subsidies.add(it.subsidy);
            }
        }

        /** @return {max, min, avg, median, maxSubsidy, avgSubsidy} */
        Object[] stat() {
            Double max = null;
            Double min = null;
            Double avg = null;
            Double median = null;
            Double maxSub = null;
            Double avgSub = null;
            List<Double> rated = new ArrayList<>();
            for (Double r : rates) {
                if (r != null && r > 0) {
                    rated.add(r);
                }
            }
            if (!rated.isEmpty()) {
                double sum = 0;
                for (double r : rated) {
                    sum += r;
                }
                max = Collections.max(rated);
                min = Collections.min(rated);
                avg = round2(sum / rated.size());
                List<Double> sorted = new ArrayList<>(rated);
                Collections.sort(sorted);
                int n = sorted.size();
                median = n % 2 == 1 ? sorted.get(n / 2) : round2((sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2);
            }
            if (!subsidies.isEmpty()) {
                double sum = 0;
                for (double s : subsidies) {
                    sum += s;
                }
                maxSub = Collections.max(subsidies);
                avgSub = round2(sum / subsidies.size());
            }
            return new Object[]{max, min, avg, median, maxSub, avgSub};
        }
    }

    /** 分类聚合 */
    private static class CategoryAgg {
        final String categoryId;
        final String categoryName;
        int itemCount;
        final Set<String> brandIds = new HashSet<>();
        final List<Double> rates = new ArrayList<>();
        String topItemId = "";
        String topItemName = "";
        double topRate = 0;

        CategoryAgg(String categoryId, String categoryName) {
            this.categoryId = categoryId;
            this.categoryName = categoryName;
        }

        void add(Item it) {
            itemCount++;
            if (!it.brandId.isEmpty()) {
                brandIds.add(it.brandId);
            }
            if (it.rate != null) {
                rates.add(it.rate);
                if (it.rate > topRate) {
                    topRate = it.rate;
                    topItemId = it.itemId;
                    topItemName = it.itemName;
                }
            }
        }

        /** @return {max, avg, median} */
        Object[] stat() {
            List<Double> rated = new ArrayList<>();
            for (Double r : rates) {
                if (r != null && r > 0) {
                    rated.add(r);
                }
            }
            if (rated.isEmpty()) {
                return new Object[]{null, null, null};
            }
            double sum = 0;
            for (double r : rated) {
                sum += r;
            }
            List<Double> sorted = new ArrayList<>(rated);
            Collections.sort(sorted);
            int n = sorted.size();
            Double median = n % 2 == 1 ? sorted.get(n / 2) : round2((sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2);
            return new Object[]{Collections.max(rated), round2(sum / n), median};
        }
    }

    // ==================== 工具 ====================

    /** 单条商品 */
    private static class Item {
        String itemId = "";
        String shopName = "";
        String itemName = "";
        String brandId = "";
        String brandName = "";
        String categoryId = "";
        String categoryName = "";
        Double rate;
        Double subsidy;
        String shareLink = "";
        String coverUrl = "";
        String expireTime = "";
        Integer favorite;

        static Item of(JsonNode rec) {
            Item it = new Item();
            it.itemId = rec.path("id").asText("");
            it.shopName = rec.path("shopName").asText("");
            it.itemName = rec.path("itemName").asText("");
            it.brandId = rec.path("brandId").asText("");
            it.brandName = rec.path("brandName").asText("");
            it.categoryId = rec.path("categoryId").asText("");
            it.categoryName = rec.path("categoryName").asText("");
            it.rate = rec.path("commissionRate").isNumber() ? rec.path("commissionRate").asDouble() : null;
            it.subsidy = rec.path("subsidyRate").isNumber() ? rec.path("subsidyRate").asDouble() : null;
            it.shareLink = rec.path("shareLink").asText("");
            it.coverUrl = rec.path("coverUrl").asText("");
            it.expireTime = formatExpire(rec.path("expireTime"));
            it.favorite = rec.path("favorite").isNumber() ? rec.path("favorite").asInt() : null;
            return it;
        }

        /** 上游是 [2026,10,31,18,27,58] 数组 */
        private static String formatExpire(JsonNode arr) {
            if (arr == null || !arr.isArray() || arr.size() < 5) {
                return "";
            }
            return String.format("%04d-%02d-%02d %02d:%02d",
                    arr.get(0).asInt(), arr.get(1).asInt(), arr.get(2).asInt(),
                    arr.get(3).asInt(), arr.get(4).asInt());
        }
    }

    /** 账号佣金/补贴系数（等级变了数据会整体跳变，记录到日志里便于解释） */
    private Double[] readUserFactor(String token) {
        Double commission = null;
        Double subsidy = null;
        try {
            JsonNode data = dxtClient.getUserInfo(token);
            if (data != null) {
                if (data.path("commissionRate").isNumber()) {
                    commission = data.path("commissionRate").asDouble();
                }
                if (data.path("subsidyRate").isNumber()) {
                    subsidy = data.path("subsidyRate").asDouble();
                }
            }
        } catch (Exception e) {
            log.warn("读取 DXT 账号系数失败（忽略）：{}", e.getMessage());
        }
        return new Double[]{commission, subsidy};
    }

    private static double nz(Double d) {
        return d == null ? 0 : d;
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
