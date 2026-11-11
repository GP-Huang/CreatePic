package com.rebate.dxt;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * DXT 快照表读写：整日覆盖写入（同一天重跑 = 先删后插）与查询。
 */
@Repository
public class DxtSnapshotRepository {

    private static final String ITEM_SQL =
            "INSERT INTO dxt_item_snapshot (stat_date, captured_at, item_id, shop_name, item_name, " +
                    "brand_id, brand_name, category_id, category_name, commission_rate, subsidy_rate, " +
                    "share_link, cover_url, expire_time, favorite, rank_no) " +
                    "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";

    private static final String BRAND_SQL =
            "INSERT INTO dxt_brand_snapshot (stat_date, brand_id, brand_name, category_id, category_name, " +
                    "item_count, rated_count, max_rate, min_rate, avg_rate, median_rate, max_subsidy, avg_subsidy, " +
                    "top_item_id, top_item_name, top_rate) " +
                    "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";

    private static final String CATEGORY_SQL =
            "INSERT INTO dxt_category_snapshot (stat_date, category_id, category_name, item_count, brand_count, " +
                    "max_rate, avg_rate, median_rate, top_item_id, top_item_name, top_rate) " +
                    "VALUES (?,?,?,?,?,?,?,?,?,?,?)";

    private final JdbcTemplate jdbc;

    public DxtSnapshotRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 整日覆盖写入（单事务）：同一天重跑不会产生重复数据 */
    @Transactional
    public void replaceDay(String statDate, List<Object[]> items, List<Object[]> brands, List<Object[]> categories) {
        jdbc.update("DELETE FROM dxt_item_snapshot WHERE stat_date = ?", statDate);
        jdbc.update("DELETE FROM dxt_brand_snapshot WHERE stat_date = ?", statDate);
        jdbc.update("DELETE FROM dxt_category_snapshot WHERE stat_date = ?", statDate);
        if (!items.isEmpty()) {
            jdbc.batchUpdate(ITEM_SQL, items);
        }
        if (!brands.isEmpty()) {
            jdbc.batchUpdate(BRAND_SQL, brands);
        }
        if (!categories.isEmpty()) {
            jdbc.batchUpdate(CATEGORY_SQL, categories);
        }
    }

    /** 写抓取日志（同一天覆盖） */
    public void saveLog(String statDate, String startedAt, String finishedAt, int pageCount, int itemCount,
                        int brandCount, int categoryCount, int totalReported, Double userFactor,
                        Double subsidyFactor, long elapsedMs, String status, String message) {
        jdbc.update("INSERT INTO dxt_snapshot_log (stat_date, started_at, finished_at, page_count, item_count, " +
                        "brand_count, category_count, total_reported, user_commission_factor, user_subsidy_factor, " +
                        "elapsed_ms, status, message) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?) " +
                        "ON CONFLICT(stat_date) DO UPDATE SET started_at=excluded.started_at, " +
                        "finished_at=excluded.finished_at, page_count=excluded.page_count, " +
                        "item_count=excluded.item_count, brand_count=excluded.brand_count, " +
                        "category_count=excluded.category_count, total_reported=excluded.total_reported, " +
                        "user_commission_factor=excluded.user_commission_factor, " +
                        "user_subsidy_factor=excluded.user_subsidy_factor, elapsed_ms=excluded.elapsed_ms, " +
                        "status=excluded.status, message=excluded.message",
                statDate, startedAt, finishedAt, pageCount, itemCount, brandCount, categoryCount, totalReported,
                userFactor, subsidyFactor, elapsedMs, status, message);
    }

    /** 有快照的日期（倒序） */
    public List<String> findDates(int limit) {
        return jdbc.queryForList(
                "SELECT stat_date FROM dxt_snapshot_log WHERE status = 'ok' " +
                        "ORDER BY stat_date DESC LIMIT ?", String.class, limit);
    }

    /** 某天品牌榜（按最高返利率倒序） */
    public List<java.util.Map<String, Object>> findBrands(String statDate, int limit) {
        return jdbc.queryForList(
                "SELECT brand_id AS brandId, brand_name AS brandName, category_name AS categoryName, " +
                        "item_count AS itemCount, max_rate AS maxRate, avg_rate AS avgRate, median_rate AS medianRate, " +
                        "top_item_id AS topItemId, top_item_name AS topItemName, top_rate AS topRate " +
                        "FROM dxt_brand_snapshot WHERE stat_date = ? ORDER BY max_rate DESC LIMIT ?",
                statDate, limit);
    }

    /** 某天分类大盘 */
    public List<java.util.Map<String, Object>> findCategories(String statDate) {
        return jdbc.queryForList(
                "SELECT category_id AS categoryId, category_name AS categoryName, item_count AS itemCount, " +
                        "brand_count AS brandCount, max_rate AS maxRate, avg_rate AS avgRate, median_rate AS medianRate " +
                        "FROM dxt_category_snapshot WHERE stat_date = ? ORDER BY max_rate DESC", statDate);
    }

    /** 品牌历史（最近 N 天，倒序，前端绘图时自行反转） */
    public List<java.util.Map<String, Object>> findBrandHistory(String brandId, int limit) {
        return jdbc.queryForList(
                "SELECT stat_date AS statDate, brand_name AS brandName, item_count AS itemCount, " +
                        "max_rate AS maxRate, avg_rate AS avgRate, median_rate AS medianRate, " +
                        "top_item_name AS topItemName, top_rate AS topRate " +
                        "FROM dxt_brand_snapshot WHERE brand_id = ? " +
                        "ORDER BY stat_date DESC LIMIT ?", brandId, limit);
    }

    /** 某天某品牌的商品明细（按返利率倒序） */
    public List<java.util.Map<String, Object>> findItems(String statDate, String brandId, int limit) {
        StringBuilder sql = new StringBuilder(
                "SELECT item_id AS itemId, shop_name AS shopName, item_name AS itemName, " +
                        "brand_id AS brandId, brand_name AS brandName, category_name AS categoryName, " +
                        "commission_rate AS commissionRate, subsidy_rate AS subsidyRate, " +
                        "share_link AS shareLink, expire_time AS expireTime, rank_no AS rankNo " +
                        "FROM dxt_item_snapshot WHERE stat_date = ? ");
        List<Object> args = new ArrayList<>();
        args.add(statDate);
        if (brandId != null && !brandId.isBlank()) {
            sql.append("AND brand_id = ? ");
            args.add(brandId);
        }
        sql.append("ORDER BY commission_rate DESC LIMIT ?");
        args.add(limit);
        return jdbc.queryForList(sql.toString(), args.toArray());
    }

    /** 最近几次抓取日志 */
    public List<java.util.Map<String, Object>> findLogs(int limit) {
        return jdbc.queryForList(
                "SELECT stat_date AS statDate, started_at AS startedAt, finished_at AS finishedAt, " +
                        "page_count AS pageCount, item_count AS itemCount, brand_count AS brandCount, " +
                        "category_count AS categoryCount, total_reported AS totalReported, " +
                        "user_commission_factor AS userCommissionFactor, elapsed_ms AS elapsedMs, " +
                        "status, message FROM dxt_snapshot_log ORDER BY stat_date DESC LIMIT ?", limit);
    }

    /** 最新有数据的日期（无数据返回 null） */
    public String findLatestDate() {
        List<String> list = jdbc.queryForList(
                "SELECT stat_date FROM dxt_snapshot_log WHERE status = 'ok' ORDER BY stat_date DESC LIMIT 1",
                String.class);
        return list.isEmpty() ? null : list.get(0);
    }

    /** 早于 statDate 的最近一个有数据的日期（无则 null） */
    public String findPrevDate(String statDate) {
        List<String> list = jdbc.queryForList(
                "SELECT stat_date FROM dxt_snapshot_log WHERE status = 'ok' AND stat_date < ? " +
                        "ORDER BY stat_date DESC LIMIT 1", String.class, statDate);
        return list.isEmpty() ? null : list.get(0);
    }

    // ==================== 店铺 ↔ 品牌 映射 ====================

    /** 我自己的 dxt 店铺（shop 表） */
    public List<java.util.Map<String, Object>> findMyShops() {
        return jdbc.queryForList(
                "SELECT id AS shopId, IFNULL(shopName,'') AS shopName, IFNULL(logo,'') AS manualBrand FROM shop " +
                        "WHERE market = 'dxt' ORDER BY id");
    }

    /** 某天快照里「店铺名 → 品牌」的商品数分布 */
    public List<java.util.Map<String, Object>> findShopBrandCounts(String statDate) {
        return jdbc.queryForList(
                "SELECT shop_name AS shopName, IFNULL(brand_id,'') AS brandId, " +
                        "IFNULL(brand_name,'') AS brandName, COUNT(*) AS cnt " +
                        "FROM dxt_item_snapshot WHERE stat_date = ? " +
                        "GROUP BY shop_name, brand_id ORDER BY shop_name, cnt DESC", statDate);
    }

    /** 整表重建店铺→品牌映射 */
    @Transactional
    public void replaceShopBrandMap(List<Object[]> rows) {
        jdbc.update("DELETE FROM dxt_shop_brand_map");
        if (!rows.isEmpty()) {
            jdbc.batchUpdate("INSERT INTO dxt_shop_brand_map (stat_date, shop_id, shop_name, brand_id, " +
                    "brand_name, manual_brand, brand_agree, brand_item_count, match_total, match_ratio, updated_at) " +
                    "VALUES (?,?,?,?,?,?,?,?,?,?,?)", rows);
        }
    }

    /**
     * 我的店铺当日返利概况（品牌按映射取，附上一个快照日的对比）。
     */
    public List<java.util.Map<String, Object>> findMyShopOverview(String statDate, String prevDate) {
        StringBuilder sql = new StringBuilder(
                "SELECT m.shop_id AS shopId, m.shop_name AS shopName, m.brand_id AS brandId, " +
                        "m.brand_name AS brandName, m.manual_brand AS manualBrand, m.brand_agree AS brandAgree, " +
                        "m.brand_item_count AS brandItemCount, " +
                        "m.match_total AS matchTotal, m.match_ratio AS matchRatio, " +
                        "b.item_count AS itemCount, b.max_rate AS maxRate, b.avg_rate AS avgRate, " +
                        "b.median_rate AS medianRate, b.top_item_id AS topItemId, " +
                        "b.top_item_name AS topItemName, b.top_rate AS topRate ");
        List<Object> args = new ArrayList<>();
        if (prevDate == null) {
            sql.append(", NULL AS prevMaxRate ");
        } else {
            sql.append(", (SELECT p.max_rate FROM dxt_brand_snapshot p WHERE p.brand_id = m.brand_id " +
                    "AND p.stat_date = ?) AS prevMaxRate ");
            args.add(prevDate);
        }
        sql.append("FROM dxt_shop_brand_map m " +
                "LEFT JOIN dxt_brand_snapshot b ON b.brand_id = m.brand_id AND b.stat_date = ? ");
        args.add(statDate);
        sql.append("ORDER BY b.max_rate DESC, m.shop_name");
        return jdbc.queryForList(sql.toString(), args.toArray());
    }

    /** shop 表里有、但快照里匹配不到（或匹配不到品牌）的店铺 */
    public List<String> findUnmatchedShops() {
        return jdbc.queryForList(
                "SELECT IFNULL(shopName,'') FROM shop WHERE market = 'dxt' " +
                        "AND id NOT IN (SELECT shop_id FROM dxt_shop_brand_map) ORDER BY id", String.class);
    }

    /** 品牌变动榜（今日 max_rate vs 上一个快照日） */
    public List<java.util.Map<String, Object>> findBrandChanges(String prevDate, String statDate, int limit) {
        return jdbc.queryForList(
                "SELECT t.brand_id AS brandId, t.brand_name AS brandName, t.category_name AS categoryName, " +
                        "t.item_count AS itemCount, t.max_rate AS maxRate, p.max_rate AS prevMaxRate, " +
                        "ROUND(t.max_rate - p.max_rate, 2) AS delta, " +
                        "(SELECT COUNT(*) FROM dxt_shop_brand_map m WHERE m.brand_id = t.brand_id) AS myShopCount " +
                        "FROM dxt_brand_snapshot t JOIN dxt_brand_snapshot p " +
                        "  ON p.brand_id = t.brand_id AND p.stat_date = ? " +
                        "WHERE t.stat_date = ? AND t.max_rate > 0 AND p.max_rate > 0 " +
                        "ORDER BY ABS(t.max_rate - p.max_rate) DESC LIMIT ?",
                prevDate, statDate, limit);
    }

    /** 商品变动榜（今日 commission_rate vs 上一个快照日） */
    public List<java.util.Map<String, Object>> findItemChanges(String prevDate, String statDate, int limit) {
        return jdbc.queryForList(
                "SELECT t.item_id AS itemId, t.item_name AS itemName, t.shop_name AS shopName, " +
                        "t.brand_id AS brandId, t.brand_name AS brandName, t.commission_rate AS rate, " +
                        "p.commission_rate AS prevRate, " +
                        "ROUND(t.commission_rate - p.commission_rate, 2) AS delta, " +
                        "t.share_link AS shareLink, t.expire_time AS expireTime " +
                        "FROM dxt_item_snapshot t JOIN dxt_item_snapshot p " +
                        "  ON p.item_id = t.item_id AND p.stat_date = ? " +
                        "WHERE t.stat_date = ? " +
                        "ORDER BY ABS(t.commission_rate - p.commission_rate) DESC LIMIT ?",
                prevDate, statDate, limit);
    }

    /** 大盘概览：商品数、品牌数、均值/中位/最高、补贴商品数、即将过期口令数 */
    public java.util.Map<String, Object> findOverview(String statDate) {
        return jdbc.queryForMap(
                "SELECT COUNT(*) AS itemCount, " +
                        "COUNT(DISTINCT brand_id) AS brandCount, " +
                        "COUNT(DISTINCT shop_name) AS shopCount, " +
                        "ROUND(AVG(CASE WHEN commission_rate > 0 THEN commission_rate END), 2) AS avgRate, " +
                        "MAX(commission_rate) AS maxRate, " +
                        "SUM(CASE WHEN subsidy_rate > 0 THEN 1 ELSE 0 END) AS subsidyItemCount, " +
                        "SUM(CASE WHEN expire_time <> '' AND datetime(expire_time) < datetime('now','localtime') " +
                        "         THEN 1 ELSE 0 END) AS expiredItemCount " +
                        "FROM dxt_item_snapshot WHERE stat_date = ?", statDate);
    }
}
