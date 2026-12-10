package com.shangcheng.service;

import com.database.shangcheng.Shop;
import com.database.shangcheng.ShopRepository;
import com.shangcheng.bps.service.BpsAuthService;
import com.shangcheng.dxt.service.DxtAuthService;
import com.shangcheng.fsg.service.FsgAuthService;
import com.shangcheng.zds.service.ZdsAuthService;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 店铺口令刷新：每隔 2 小时按平台重新拉取各店铺的口令(shareLink)与失效时间(expireTime)。
 *
 * <p>顺序：DXT → FSG → ZDS → BPS。BPS 原本没有刷新（只能在加店那一次抓到 validEndTime），
 * 口令过期后客户页就永久看不到，所以 2026-12-11 补了 {@link #refreshBps()}。</p>
 */
@Service
public class ShopRefreshService {

    private static final Logger log = LogManager.getLogger(ShopRefreshService.class);

    /** 标题相似度阈值：达到才算同一商品（同直播间多商品时防止张冠李戴） */
    private static final double TITLE_SIMILAR_THRESHOLD = 0.85;
    /** 最优与次优的最小差距：太接近说明无法区分 */
    private static final double TITLE_SIMILAR_GAP = 0.03;
    /** 连续未匹配多少次后标记为离线（2 小时一轮 → 约 6 小时） */
    private static final int OFFLINE_AFTER_MISS = 3;
    /** 已离线且过期超过多少天后自动删除店铺 */
    private static final int OFFLINE_DELETE_DAYS = 10;
    /** 分段交集：候选数超过这个值的段视为“不具区分度”不参与交集 */
    private static final int SEG_MAX_CANDIDATES = 30;

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final ShopRepository shopRepository;
    private final DxtAuthService dxtAuthService;
    private final FsgAuthService fsgAuthService;
    private final ZdsAuthService zdsAuthService;
    private final BpsAuthService bpsAuthService;

    public ShopRefreshService(ShopRepository shopRepository,
                              DxtAuthService dxtAuthService,
                              FsgAuthService fsgAuthService,
                              ZdsAuthService zdsAuthService,
                              BpsAuthService bpsAuthService) {
        this.shopRepository = shopRepository;
        this.dxtAuthService = dxtAuthService;
        this.fsgAuthService = fsgAuthService;
        this.zdsAuthService = zdsAuthService;
        this.bpsAuthService = bpsAuthService;
    }

    /** 启动 1 分钟后首次执行，之后每隔 2 小时执行一次（四家商城依次串行） */
    @Scheduled(fixedRate = 2 * 60 * 60 * 1000L, initialDelay = 60 * 1000L)
    public void refreshAll() {
        refreshDxt();
        refreshFsg();
        refreshZds();
        refreshBps();
        cleanupOfflineShops();
    }

    /**
     * fsg 专用刷新（与 dxt 分开）：候选里没有商品 id，只能靠名字。
     * 关键词：原始店名 → cleanName；匹配：完全同名 → 名称相似度（≥0.85 且唯一）→ 分段交集（唯一）。
     */
    private void refreshFsg() {
        List<Shop> shops = shopRepository.findByMarket("fsg");
        if (shops.isEmpty()) {
            return;
        }
        int updated = 0;
        int miss = 0;
        int failed = 0;
        String now = LocalDateTime.now().format(FMT);
        for (Shop shop : shops) {
            String name = shop.getShopName();
            if (isBlank(name)) {
                log.warn("fsg 刷新口令跳过（店名为空）id={}", shop.getId());
                continue;
            }
            try {
                Map<String, String> hit = hitFsg(shop);
                if (hit != null) {
                    String link = hit.getOrDefault("shareLink", shop.getShareLink());
                    String expire = hit.getOrDefault("expireTime", "");
                    shopRepository.updateLinkAndExpire(shop.getId(), link, expire);
                    shopRepository.markHit(shop.getId());
                    updated++;
                } else {
                    miss++;
                    shopRepository.markMiss(shop.getId(), OFFLINE_AFTER_MISS, now);
                    log.warn("fsg 刷新口令未匹配 shop={}", name);
                }
            } catch (Exception e) {
                failed++;
                log.warn("fsg 刷新口令失败 shop={}: {}", name, e.getMessage());
            }
        }
        log.info("fsg 刷新口令完成 共{}个, 更新{}个, 未匹配{}个, 失败{}个",
                shops.size(), updated, miss, failed);
    }

    private Map<String, String> hitFsg(Shop shop) {
        String raw = shop.getShopName().trim();
        String clean = cleanName(raw);
        List<String> keywords = new ArrayList<>();
        keywords.add(raw);
        if (!clean.isEmpty() && !clean.equals(raw)) {
            keywords.add(clean);
        }
        for (String kw : keywords) {
            List<Map<String, String>> cands = fsgAuthService.refreshCandidates(kw);
            if (cands == null || cands.isEmpty()) {
                continue;
            }
            Map<String, String> hit = matchFsgName(cands, raw, clean);
            if (hit != null) {
                return hit;
            }
        }
        return intersectByName(raw);
    }

    /** 完全同名 → 名称相似度（≥0.85 且与次优差 ≥0.03） */
    private Map<String, String> matchFsgName(List<Map<String, String>> cands, String raw, String clean) {
        for (Map<String, String> c : cands) {
            String sn = c.get("shopName");
            if (sn == null) {
                continue;
            }
            if (raw.equals(sn.trim())) {
                return c;
            }
            if (!clean.isEmpty() && clean.equals(cleanName(sn))) {
                return c;
            }
        }
        Map<String, String> best = null;
        double bestScore = 0;
        double secondScore = 0;
        for (Map<String, String> c : cands) {
            double s = titleSimilarity(raw, c.get("shopName"));
            if (s > bestScore) {
                secondScore = bestScore;
                bestScore = s;
                best = c;
            } else if (s > secondScore) {
                secondScore = s;
            }
        }
        if (best != null && bestScore >= TITLE_SIMILAR_THRESHOLD) {
            if (bestScore - secondScore >= TITLE_SIMILAR_GAP) {
                log.info("fsg 刷新口令按名称相似度命中 shop={} score={} -> {}",
                        raw, String.format("%.2f", bestScore), best.get("shopName"));
                return best;
            }
            log.warn("fsg 刷新口令名称相似度过近无法区分 shop={} best={} second={}",
                    raw, String.format("%.2f", bestScore), String.format("%.2f", secondScore));
        }
        return null;
    }

    /**
     * 分段交集：把店名按非汉字/字母数字切段，各段分别搜索，取店铺名交集；
     * 只有“有区分度（候选 ≤ SEG_MAX_CANDIDATES）的段 ≥ 2”且交集唯一时才认。
     */
    private Map<String, String> intersectByName(String shopName) {
        List<String> segs = segmentsOf(shopName);
        if (segs.size() < 2) {
            return null;
        }
        Map<String, List<Map<String, String>>> bySeg = new LinkedHashMap<>();
        for (String seg : segs) {
            List<Map<String, String>> cands = fsgAuthService.refreshCandidates(seg);
            if (cands == null || cands.isEmpty() || cands.size() > SEG_MAX_CANDIDATES) {
                continue;
            }
            bySeg.put(seg, cands);
        }
        if (bySeg.size() < 2) {
            return null;
        }
        Set<String> inter = null;
        for (List<Map<String, String>> cands : bySeg.values()) {
            Set<String> names = new LinkedHashSet<>();
            for (Map<String, String> c : cands) {
                if (!isBlank(c.get("shopName"))) {
                    names.add(c.get("shopName"));
                }
            }
            if (inter == null) {
                inter = names;
            } else {
                inter.retainAll(names);
            }
            if (inter.isEmpty()) {
                return null;
            }
        }
        if (inter == null || inter.size() != 1) {
            return null;
        }
        String only = inter.iterator().next();
        for (List<Map<String, String>> cands : bySeg.values()) {
            for (Map<String, String> c : cands) {
                if (only.equals(c.get("shopName"))) {
                    log.info("fsg 刷新口令按分段交集命中 shop={} -> {}", shopName, only);
                    return c;
                }
            }
        }
        return null;
    }

    /** 按非汉字/字母数字切段，只保留长度 ≥ 2 的段 */
    private static List<String> segmentsOf(String name) {
        List<String> list = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < name.length(); i++) {
            char ch = name.charAt(i);
            if (Character.isLetterOrDigit(ch)) {
                sb.append(ch);
            } else {
                if (sb.length() >= 2) {
                    list.add(sb.toString());
                }
                sb.setLength(0);
            }
        }
        if (sb.length() >= 2) {
            list.add(sb.toString());
        }
        return list;
    }

    /**
     * dxt 专用刷新（与 fsg 分开）：
     * 关键词按「原始店名 → cleanName」依次尝试（原名能搜到带 emoji 的店），
     * 匹配按「productId 精确 → 完全同名 → 唯一包含」；命中后回填 productId。
     * 连续 OFFLINE_AFTER_MISS 次未匹配 → 标记 offline（客户页隐藏）。
     */
    private void refreshDxt() {
        List<Shop> shops = shopRepository.findByMarket("dxt");
        if (shops.isEmpty()) {
            return;
        }
        int updated = 0;
        int byId = 0;
        int miss = 0;
        int failed = 0;
        String now = LocalDateTime.now().format(FMT);
        for (Shop shop : shops) {
            String name = shop.getShopName();
            if (isBlank(name)) {
                log.warn("dxt 刷新口令跳过（店名为空）id={}", shop.getId());
                continue;
            }
            try {
                Map<String, String> hit = hitDxt(shop);
                if (hit != null) {
                    String link = hit.getOrDefault("shareLink", shop.getShareLink());
                    String expire = hit.getOrDefault("expireTime", "");
                    shopRepository.updateLinkAndExpire(shop.getId(), link, expire);
                    if (isBlank(shop.getProductId()) && !isBlank(hit.get("productId"))) {
                        shopRepository.updateProductId(shop.getId(), hit.get("productId"));
                    }
                    shopRepository.markHit(shop.getId());
                    updated++;
                    if (!isBlank(shop.getProductId())) {
                        byId++;
                    }
                } else {
                    miss++;
                    shopRepository.markMiss(shop.getId(), OFFLINE_AFTER_MISS, now);
                    log.warn("dxt 刷新口令未匹配 shop={} productId={}", name, shop.getProductId());
                }
            } catch (Exception e) {
                failed++;
                log.warn("dxt 刷新口令失败 shop={}: {}", name, e.getMessage());
            }
        }
        log.info("dxt 刷新口令完成 共{}个, 更新{}个(按id命中{}), 未匹配{}个, 失败{}个",
                shops.size(), updated, byId, miss, failed);
    }

    /** dxt 候选定位：productId 精确 → 完全同名 → 唯一包含 */
    private Map<String, String> hitDxt(Shop shop) {
        String raw = shop.getShopName().trim();
        String clean = cleanName(raw);
        List<String> keywords = new ArrayList<>();
        keywords.add(raw);
        if (!clean.isEmpty() && !clean.equals(raw)) {
            keywords.add(clean);
        }
        String pid = shop.getProductId();
        for (String kw : keywords) {
            List<Map<String, String>> cands = dxtAuthService.refreshCandidates(kw);
            if (cands == null || cands.isEmpty()) {
                continue;
            }
            if (!isBlank(pid)) {
                for (Map<String, String> c : cands) {
                    if (pid.trim().equals(c.get("productId"))) {
                        return c;
                    }
                }
            }
            for (Map<String, String> c : cands) {
                String sn = c.get("shopName");
                if (raw.equals(sn)) {
                    return c;
                }
                if (!clean.isEmpty() && clean.equals(cleanName(sn))) {
                    return c;
                }
            }
            Map<String, String> only = uniqueContains(cands, raw);
            if (only != null) {
                return only;
            }
        }
        return null;
    }

    /** 候选里与目标店名互为包含的只有唯一一条时才认（避免张冠李戴） */
    private Map<String, String> uniqueContains(List<Map<String, String>> cands, String shopName) {
        String target = cleanName(shopName);
        if (target.isEmpty()) {
            return null;
        }
        Map<String, String> only = null;
        int n = 0;
        for (Map<String, String> c : cands) {
            String sn = cleanName(c.get("shopName"));
            if (sn.isEmpty()) {
                continue;
            }
            if (sn.contains(target) || target.contains(sn)) {
                n++;
                only = c;
            }
        }
        return n == 1 ? only : null;
    }

    /** 清理：已标记离线且过期超过 N 天的店铺直接删除（平台上已下架） */
    private void cleanupOfflineShops() {
        try {
            int n = shopRepository.deleteOfflineExpired(OFFLINE_DELETE_DAYS);
            if (n > 0) {
                log.info("已删除离线且过期超过{}天的店铺 {} 个", OFFLINE_DELETE_DAYS, n);
            }
        } catch (Exception e) {
            log.warn("清理离线店铺失败：{}", e.getMessage());
        }
    }

    /**
     * zds 专用刷新（按数据来源分流）：
     * <ul>
     *   <li><b>热门来源（source=ranking）</b>：只在本轮排行榜里定位（同店名 + 标题），命中就更新；
     *       榜单里没有 → missCount+1（不回退选品库，符合「热门来的就在热门里更新」）。</li>
     *   <li><b>选品库来源（source=catalog）</b>：按原逻辑（productId 反查 → 标题一致/相似 → 同直播间名兜底）。</li>
     *   <li><b>来源为空（历史数据）</b>：先试排行榜精确定位，命中即回填 source=ranking；未命中按选品库逻辑刷新。</li>
     * </ul>
     * 排行榜每轮只拉一次（约 57 条），供全部热门来源店铺共用。
     */
    private void refreshZds() {
        List<Shop> shops = shopRepository.findByMarket("zds");
        if (shops.isEmpty()) {
            return;
        }
        // 排行榜只拉一次；拉取失败（未登录/网络）只记日志，热门来源本轮记 failed、不计 miss
        List<Map<String, String>> ranking = null;
        boolean rankingOk = false;
        try {
            ranking = zdsAuthService.rankingCandidates();
            rankingOk = true;
        } catch (Exception e) {
            log.warn("zds 排行榜拉取失败（热门来源本轮跳过）：{}", e.getMessage());
        }

        int updated = 0;
        int byPid = 0;
        int byRanking = 0;
        int miss = 0;
        int failed = 0;
        String now = LocalDateTime.now().format(FMT);
        for (Shop shop : shops) {
            String shopName = shop.getShopName();
            if (isBlank(shopName)) {
                log.warn("zds 刷新口令跳过（直播间名为空）id={}", shop.getId());
                continue;
            }
            String source = shop.getSource() == null ? "" : shop.getSource().trim();
            boolean rankingSource = "ranking".equalsIgnoreCase(source);
            try {
                Map<String, String> hit = null;
                boolean hitFromRanking = false;

                if (rankingOk && (rankingSource || source.isEmpty())) {
                    // 热门来源 / 历史空来源：先试排行榜（店名 + 标题定位）
                    hit = hitZdsRanking(ranking, shop);
                    hitFromRanking = hit != null;
                    if (hitFromRanking && source.isEmpty()) {
                        shopRepository.updateSource(shop.getId(), "ranking");   // 历史数据自动归位
                    }
                }
                if (hit == null && !rankingSource) {
                    // 选品库来源（或空来源未在榜单命中）：按原逻辑刷新
                    hit = hitZds(shop);
                    hitFromRanking = false;
                }

                if (hit != null) {
                    String link = hit.getOrDefault("shareLink", shop.getShareLink());
                    String expire = hit.getOrDefault("expireTime", "");
                    shopRepository.updateLinkAndExpire(shop.getId(), link, expire);
                    if (isBlank(shop.getProductId()) && !isBlank(hit.get("productId"))) {
                        shopRepository.updateProductId(shop.getId(), hit.get("productId"));
                    }
                    if (isBlank(shop.getTitle()) && !isBlank(hit.get("title"))) {
                        shopRepository.updateTitle(shop.getId(), hit.get("title"));
                    }
                    shopRepository.markHit(shop.getId());
                    updated++;
                    if (hitFromRanking) {
                        byRanking++;
                    } else if (!isBlank(shop.getProductId())) {
                        byPid++;
                    }
                } else if (rankingSource && !rankingOk) {
                    failed++;   // 排行榜没拉到，不冤枉热门店铺
                } else {
                    miss++;
                    shopRepository.markMiss(shop.getId(), OFFLINE_AFTER_MISS, now);
                    log.warn("zds 刷新口令未匹配 shop={} source={} productId={}",
                            shopName, source.isEmpty() ? "-" : source, shop.getProductId());
                }
            } catch (Exception e) {
                failed++;
                log.warn("zds 刷新口令失败 shop={}: {}", shopName, e.getMessage());
            }
        }
        log.info("zds 刷新口令完成 共{}个, 更新{}个(排行榜命中{}个, 按productId反查{}), 未匹配{}个, 失败{}个",
                shops.size(), updated, byRanking, byPid, miss, failed);
    }

    /**
     * bps 专用刷新：BPS 没有「按店铺查」的接口，只能按直播间名搜一次选品列表；
     * 命中后取该直播间里 validEndTime 最新的那条（上游佣金为 null、固定 0，无法按佣金比）。
     * 命中更新 shareLink + expireTime；未命中 missCount+1，连续 3 轮（约 6 小时）后 offline。
     */
    private void refreshBps() {
        List<Shop> shops = shopRepository.findByMarket("bps");
        if (shops.isEmpty()) {
            return;
        }
        int updated = 0;
        int miss = 0;
        int failed = 0;
        String now = LocalDateTime.now().format(FMT);
        for (Shop shop : shops) {
            String name = shop.getShopName();
            if (isBlank(name)) {
                log.warn("bps 刷新口令跳过（直播间名为空）id={}", shop.getId());
                continue;
            }
            try {
                Map<String, Object> hit = hitBps(name);
                String link = hit == null ? "" : strOf(hit.get("shareLink"));
                if (isBlank(link)) {
                    miss++;
                    shopRepository.markMiss(shop.getId(), OFFLINE_AFTER_MISS, now);
                    log.warn("bps 刷新口令未匹配 shop={}", name);
                    continue;
                }
                String expire = strOf(hit.get("expireTime"));
                shopRepository.updateLinkAndExpire(shop.getId(), link,
                        isBlank(expire) ? shop.getExpireTime() : expire);
                shopRepository.markHit(shop.getId());
                updated++;
            } catch (Exception e) {
                failed++;
                log.warn("bps 刷新口令失败 shop={}: {}", name, e.getMessage());
            }
        }
        log.info("bps 刷新口令完成 共{}个, 更新{}个, 未匹配{}个, 失败{}个", shops.size(), updated, miss, failed);
    }

    /** 按直播间名在 BPS 选品列表里定位：完全同名优先，其次清洗后同名（去标点/emoji） */
    @SuppressWarnings("unchecked")
    private Map<String, Object> hitBps(String shopName) {
        Map<String, Object> res = bpsAuthService.catalog(shopName, null);
        Object itemsObj = res == null ? null : res.get("items");
        if (!(itemsObj instanceof List)) {
            return null;
        }
        String target = cleanName(shopName);
        Map<String, Object> fallback = null;
        for (Object o : (List<Object>) itemsObj) {
            if (!(o instanceof Map)) {
                continue;
            }
            Map<String, Object> it = (Map<String, Object>) o;
            String n = strOf(it.get("shopName"));
            if (n.equals(shopName)) {
                return it;
            }
            if (fallback == null && !target.isEmpty() && target.equals(cleanName(n))) {
                fallback = it;
            }
        }
        return fallback;
    }

    /** Object → String（null 返回空串） */
    private static String strOf(Object v) {
        return v == null ? "" : String.valueOf(v);
    }

    /**
     * 热门榜定位：榜单内同店名（清洗后相等）+ 标题归一化相等 → 同店名 + 标题相似度（≥0.85 且与次优差 ≥0.03）
     * → 该店名在榜单里只有一条时直接用它。定位不到返回 null。
     */
    private static Map<String, String> hitZdsRanking(List<Map<String, String>> ranking, Shop shop) {
        List<Map<String, String>> same = filterByShopName(ranking, shop.getShopName());
        if (same.isEmpty()) {
            return null;
        }
        String title = shop.getTitle();
        if (!isBlank(title)) {
            for (Map<String, String> c : same) {
                if (titleEquals(title, c.get("title"))) {
                    return c;
                }
            }
            Map<String, String> best = null;
            double bestScore = 0;
            double secondScore = 0;
            for (Map<String, String> c : same) {
                double s = titleSimilarity(title, c.get("title"));
                if (s > bestScore) {
                    secondScore = bestScore;
                    bestScore = s;
                    best = c;
                } else if (s > secondScore) {
                    secondScore = s;
                }
            }
            if (best != null && bestScore >= TITLE_SIMILAR_THRESHOLD
                    && bestScore - secondScore >= TITLE_SIMILAR_GAP) {
                return best;
            }
        }
        // 该店名在榜单里只有一条 → 无歧义
        return same.size() == 1 ? same.get(0) : null;
    }

    /** zds 定位：product_id 反查 → 标题(一致/相似) → 同直播间名按「佣金高 + 失效最晚」挑一条 */
    private Map<String, String> hitZds(Shop shop) {
        // ① product_id 反查（19 位商品 id 作为关键词可精确命中）
        String pid = shop.getProductId();
        if (!isBlank(pid)) {
            List<Map<String, String>> same = zdsAuthService.refreshCandidates(pid.trim());
            Map<String, String> byPid = bestCandidate(filterByProductId(same, pid.trim()));
            if (byPid != null) {
                return byPid;
            }
            log.warn("zds 按 productId 反查无结果 shop={} productId={}", shop.getShopName(), pid);
        }

        String keyword = cleanName(shop.getShopName());
        if (keyword.isEmpty()) {
            return null;
        }
        List<Map<String, String>> cands = zdsAuthService.refreshCandidates(keyword);
        if (cands == null || cands.isEmpty()) {
            return null;
        }

        // ② 标题归一化完全相等
        String title = shop.getTitle();
        if (!isBlank(title)) {
            for (Map<String, String> c : cands) {
                if (titleEquals(title, c.get("title"))) {
                    return c;
                }
            }
        }

        // ③ 标题相似度（高阈值 + 与次优拉开差距）
        if (!isBlank(title)) {
            Map<String, String> best = null;
            double bestScore = 0;
            double secondScore = 0;
            for (Map<String, String> c : cands) {
                double s = titleSimilarity(title, c.get("title"));
                if (s > bestScore) {
                    secondScore = bestScore;
                    bestScore = s;
                    best = c;
                } else if (s > secondScore) {
                    secondScore = s;
                }
            }
            if (best != null && bestScore >= TITLE_SIMILAR_THRESHOLD) {
                if (bestScore - secondScore >= TITLE_SIMILAR_GAP) {
                    log.info("zds 刷新口令按标题相似度命中 shop={} score={} title={}",
                            shop.getShopName(), String.format("%.2f", bestScore), best.get("title"));
                    return best;
                }
                log.warn("zds 刷新口令标题相似度过近无法区分 shop={} best={} second={}",
                        shop.getShopName(), String.format("%.2f", bestScore), String.format("%.2f", secondScore));
            }
        }

        // ④ 同直播间名兜底（链接是商品级，同一直播间任一商品都可）
        //    按用户口径：佣金高优先，佣金相同取失效时间最晚
        Map<String, String> sameName = bestCandidate(filterByShopName(cands, shop.getShopName()));
        if (sameName != null) {
            log.info("zds 刷新口令按直播间名兜底命中 shop={} title={} comm={} expire={}",
                    shop.getShopName(), sameName.get("title"), sameName.get("commissionRate"),
                    sameName.get("expireTime"));
            return sameName;
        }
        return null;
    }

    private static List<Map<String, String>> filterByProductId(List<Map<String, String>> cands, String pid) {
        List<Map<String, String>> list = new ArrayList<>();
        if (cands == null || isBlank(pid)) {
            return list;
        }
        for (Map<String, String> c : cands) {
            if (pid.equals(c.get("productId"))) {
                list.add(c);
            }
        }
        return list;
    }

    private static List<Map<String, String>> filterByShopName(List<Map<String, String>> cands, String shopName) {
        List<Map<String, String>> list = new ArrayList<>();
        String target = cleanName(shopName);
        if (cands == null || target.isEmpty()) {
            return list;
        }
        for (Map<String, String> c : cands) {
            if (target.equals(cleanName(c.get("shopName")))) {
                list.add(c);
            }
        }
        return list;
    }

    /**
     * 候选挑选（zds 同一直播间名会搜到多个商品）：
     * 佣金高优先 → 佣金相同取 expireTime 最晚 → 都没有时保持原顺序第一条。
     * 佣金缺失（空/非数字）当作最低；expireTime 空值视为最旧。
     */
    private static Map<String, String> bestCandidate(List<Map<String, String>> cands) {
        if (cands == null || cands.isEmpty()) {
            return null;
        }
        Map<String, String> best = null;
        double bestComm = Double.NEGATIVE_INFINITY;
        String bestExp = "";
        for (Map<String, String> c : cands) {
            double comm = parseCommissionRate(c.get("commissionRate"));
            String exp = c.getOrDefault("expireTime", "");
            if (best == null || comm > bestComm || (comm == bestComm && exp.compareTo(bestExp) > 0)) {
                best = c;
                bestComm = comm;
                bestExp = exp;
            }
        }
        return best;
    }

    /** 佣金率字符串转数字；空 / 非数字 / 非法一律返回负无穷（视为最低） */
    private static double parseCommissionRate(String s) {
        if (s == null || s.isBlank()) {
            return Double.NEGATIVE_INFINITY;
        }
        try {
            return Double.parseDouble(s.trim());
        } catch (Exception e) {
            return Double.NEGATIVE_INFINITY;
        }
    }

    /** 标题归一化后是否一致（去标点/空格/emoji、转小写） */
    private static boolean titleEquals(String a, String b) {
        String x = normalizeTitle(a);
        return !x.isEmpty() && x.equals(normalizeTitle(b));
    }

    /** 只保留字母 / 数字 / 汉字并转小写 */
    private static String normalizeTitle(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (Character.isLetterOrDigit(ch)) {
                sb.append(Character.toLowerCase(ch));
            }
        }
        return sb.toString();
    }

    /** 标题相似度 [0,1]：字符二元组 Dice 系数 2*|A∩B| / (|A|+|B|) */
    private static double titleSimilarity(String a, String b) {
        String x = normalizeTitle(a);
        String y = normalizeTitle(b);
        if (x.isEmpty() || y.isEmpty()) {
            return 0;
        }
        if (x.equals(y)) {
            return 1;
        }
        if (x.length() < 2 || y.length() < 2) {
            return 0;
        }
        Map<String, Integer> grams = new LinkedHashMap<>();
        for (int i = 0; i + 1 < x.length(); i++) {
            grams.merge(x.substring(i, i + 2), 1, Integer::sum);
        }
        int inter = 0;
        for (int i = 0; i + 1 < y.length(); i++) {
            String g = y.substring(i, i + 2);
            Integer n = grams.get(g);
            if (n != null && n > 0) {
                inter++;
                grams.put(g, n - 1);
            }
        }
        return 2.0 * inter / ((x.length() - 1) + (y.length() - 1));
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    /** 清洗店铺名：去掉 emoji/符号，并去掉末尾的（…）/(…) 后缀，用于搜索与比对 */
    private static String cleanName(String name) {
        if (name == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (i < name.length()) {
            int cp = name.codePointAt(i);
            int len = Character.charCount(cp);
            if (!isEmoji(cp)) {
                sb.appendCodePoint(cp);
            }
            i += len;
        }
        String s = sb.toString().trim();
        while (true) {
            String stripped = stripTrailingParens(s);
            if (stripped.equals(s)) {
                break;
            }
            s = stripped;
        }
        return s.trim();
    }

    private static boolean isEmoji(int cp) {
        return (cp >= 0x1F000 && cp <= 0x1FAFF)      // emoji / 象形符号
            || (cp >= 0x2600 && cp <= 0x27BF)        // 杂项符号（含 ❄ U+2744）
            || (cp >= 0x2B00 && cp <= 0x2BFF)
            || (cp >= 0x2190 && cp <= 0x21FF)        // 箭头
            || (cp >= 0x1F1E6 && cp <= 0x1F1FF)      // 区域指示符（国旗）
            || cp == 0xFE0F                          // 变体选择符
            || cp == 0x200D;                         // 零宽连接符 ZWJ
    }

    /** 去掉末尾的全角（…）或半角 (…) 括号组，反复执行直到没有 */
    private static String stripTrailingParens(String s) {
        String t = s.trim();
        if (t.endsWith("）")) {
            int idx = t.lastIndexOf("（");
            if (idx >= 0 && idx < t.length() - 1) {
                return t.substring(0, idx).trim();
            }
        } else if (t.endsWith(")")) {
            int idx = t.lastIndexOf("(");
            if (idx >= 0 && idx < t.length() - 1) {
                return t.substring(0, idx).trim();
            }
        }
        return t;
    }
}
