package com.database.shangcheng;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * 店铺表读写（JdbcTemplate）。
 */
@Repository
public class ShopRepository {

    private final JdbcTemplate jdbc;

    private static final RowMapper<Shop> MAPPER = (rs, i) -> {
        Shop s = new Shop();
        s.setId(rs.getLong("id"));
        s.setMarket(rs.getString("market"));
        s.setLogo(rs.getString("logo"));
        s.setShopName(rs.getString("shopName"));
        s.setShareLink(rs.getString("shareLink"));
        s.setExpireTime(rs.getString("expireTime"));
        s.setProductId(rs.getString("productId"));
        s.setTitle(rs.getString("title"));
        s.setOffline(rs.getObject("offline") == null ? null : rs.getInt("offline"));
        s.setMissCount(rs.getObject("missCount") == null ? null : rs.getInt("missCount"));
        s.setOfflineAt(rs.getString("offlineAt"));
        double cr = rs.getDouble("commissionRate");
        s.setCommissionRate(rs.wasNull() ? null : cr);
        s.setSource(rs.getString("source"));
        return s;
    };

    public ShopRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public int insert(Shop s) {
        return jdbc.update(
                "INSERT INTO shop (market, logo, shopName, shareLink, productId, title, expireTime, commissionRate, source) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                s.getMarket(), s.getLogo(), s.getShopName(), s.getShareLink(), s.getProductId(), s.getTitle(),
                s.getExpireTime(), s.getCommissionRate(), s.getSource());
    }

    /** 回写数据来源（ranking / catalog）：用于历史空来源店铺的自动识别 */
    public int updateSource(Long id, String source) {
        return jdbc.update("UPDATE shop SET source = ? WHERE id = ?", source, id);
    }

    /** 刷新店铺口令与失效时间 */
    public int updateLinkAndExpire(Long id, String shareLink, String expireTime) {
        return jdbc.update("UPDATE shop SET shareLink = ?, expireTime = ? WHERE id = ?",
                shareLink, expireTime, id);
    }

    /** 补写商品 id（上游商品 id，zds 刷新用） */
    public int updateProductId(Long id, String productId) {
        return jdbc.update("UPDATE shop SET productId = ? WHERE id = ?", productId, id);
    }

    /** 补写商品标题（上游 title，zds 刷新用） */
    public int updateTitle(Long id, String title) {
        return jdbc.update("UPDATE shop SET title = ? WHERE id = ?", title, id);
    }

    /** 全部未过期且未标记离线的店铺：expireTime 为空或无法解析的保留，已过期的剔除（SQLite datetime 比较） */
    public List<Shop> findAll() {
        return jdbc.query(
                "SELECT * FROM shop WHERE IFNULL(offline, 0) = 0 AND (expireTime IS NULL OR TRIM(expireTime) = '' " +
                        "OR datetime(expireTime) IS NULL " +
                        "OR datetime(expireTime) >= datetime('now', 'localtime')) " +
                        "ORDER BY id DESC",
                MAPPER);
    }

    /** 刷新命中：重置连续未匹配计数，取消离线标记 */
    public int markHit(Long id) {
        return jdbc.update("UPDATE shop SET missCount = 0, offline = 0, offlineAt = NULL WHERE id = ?", id);
    }

    /** 刷新未命中：累加 missCount，达到阈值后标记 offline（记录首次离线时间） */
    public int markMiss(Long id, int threshold, String now) {
        return jdbc.update(
                "UPDATE shop SET missCount = IFNULL(missCount, 0) + 1, " +
                        "offline = CASE WHEN IFNULL(missCount, 0) + 1 >= ? THEN 1 ELSE IFNULL(offline, 0) END, " +
                        "offlineAt = CASE WHEN IFNULL(missCount, 0) + 1 >= ? AND IFNULL(offlineAt, '') = '' THEN ? ELSE offlineAt END " +
                        "WHERE id = ?",
                threshold, threshold, now, id);
    }

    /** 删除「已标记离线」且过期超过 days 天的店铺（expireTime 为空时按 offlineAt 计算） */
    public int deleteOfflineExpired(int days) {
        return jdbc.update(
                "DELETE FROM shop WHERE IFNULL(offline, 0) = 1 " +
                        "AND datetime(COALESCE(NULLIF(TRIM(expireTime), ''), offlineAt)) < datetime('now', 'localtime', ?)",
                "-" + days + " days");
    }

    public List<Shop> findByMarket(String market) {
        return jdbc.query("SELECT * FROM shop WHERE market = ? ORDER BY id DESC", MAPPER, market);
    }

    public List<Shop> search(String keyword) {
        String like = "%" + keyword + "%";
        return jdbc.query(
                "SELECT * FROM shop WHERE shopName LIKE ? OR logo LIKE ? OR market LIKE ? ORDER BY id DESC",
                MAPPER, like, like, like);
    }

    public boolean existsByMarketAndShopName(String market, String shopName) {
        Integer c = jdbc.queryForObject(
                "SELECT COUNT(*) FROM shop WHERE market = ? AND shopName = ?",
                Integer.class, market, shopName);
        return c != null && c > 0;
    }

    /** 同商城 + 同店名 + 同口令是否存在（zds 同名直播间多商品用，null 安全比较） */
    public boolean existsByMarketAndShopNameAndLink(String market, String shopName, String shareLink) {
        Integer c = jdbc.queryForObject(
                "SELECT COUNT(*) FROM shop WHERE market = ? AND shopName = ? AND IFNULL(shareLink, '') = IFNULL(?, '')",
                Integer.class, market, shopName, shareLink);
        return c != null && c > 0;
    }

    public int deleteByMarketAndShopName(String market, String shopName) {
        return jdbc.update("DELETE FROM shop WHERE market = ? AND shopName = ?", market, shopName);
    }

    /** 只删同店名 + 同口令的那一条（zds 同名直播间多商品用，null 安全比较） */
    public int deleteByMarketAndShopNameAndLink(String market, String shopName, String shareLink) {
        return jdbc.update(
                "DELETE FROM shop WHERE market = ? AND shopName = ? AND IFNULL(shareLink, '') = IFNULL(?, '')",
                market, shopName, shareLink);
    }

    public int deleteByMarketAndLogo(String market, String logo) {
        return jdbc.update("DELETE FROM shop WHERE market = ? AND logo = ?", market, logo);
    }
}
