package com.database.shangcheng;

import jakarta.annotation.PostConstruct;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 商城相关表结构：启动时自动创建（已存在则跳过）。
 * 店铺表 + 品牌表，并为百万级查询建立索引。
 * 品牌按商城(market)隔离，互不影响。
 */
@Component
public class ShangchengSchema {

    private final JdbcTemplate jdbc;

    public ShangchengSchema(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @PostConstruct
    public void init() {
        // 先建 shop 表：品牌表迁移时需要按店铺所属商城回填 market
        jdbc.execute("CREATE TABLE IF NOT EXISTS shop (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "market TEXT NOT NULL, " +
                "logo TEXT, " +
                "shopName TEXT, " +
                "shareLink TEXT, " +
                "productId TEXT, " +
                "title TEXT, " +
                "expireTime TEXT, " +
                "commissionRate REAL, " +
                "source TEXT)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_shop_market ON shop(market)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_shop_shopName ON shop(shopName)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_shop_logo ON shop(logo)");
        migrateShopTable();

        // 品牌表：market + logo，同一商城内容名唯一
        jdbc.execute("CREATE TABLE IF NOT EXISTS brand (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "market TEXT NOT NULL, " +
                "logo TEXT NOT NULL)");
        migrateBrandTable();
        jdbc.execute("CREATE UNIQUE INDEX IF NOT EXISTS idx_brand_market_logo ON brand(market, logo)");

        // 报单记录表：统一三平台（dxt/fsg/zds）报单成功数据
        jdbc.execute("CREATE TABLE IF NOT EXISTS order_record (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "market TEXT NOT NULL, " +
                "orderId TEXT NOT NULL, " +
                "accountId INTEGER, " +
                "shopName TEXT, " +
                "productName TEXT, " +
                "productImg TEXT, " +
                "shareLink TEXT, " +
                "payAmount REAL, " +
                "commissionRate REAL, " +
                "commission REAL, " +
                "quantity INTEGER, " +
                "statusCode INTEGER, " +
                "statusText TEXT, " +
                "bindStatus INTEGER, " +
                "riskType INTEGER, " +
                "afterSalesStatus TEXT, " +
                "settleStatus INTEGER, " +
                "settleTime TEXT, " +
                "settleAmount REAL, " +
                "refundTime TEXT, " +
                "refundAmount REAL, " +
                "isRefunded INTEGER, " +
                "refundDetected INTEGER, " +
                "refundDetectedAt TEXT, " +
                "orderCreateTime TEXT, " +
                "reportTime TEXT, " +
                "selfRemark TEXT, " +
                "createdAt TEXT, " +
                "updatedAt TEXT, " +
                "UNIQUE (market, orderId))");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_order_record_market ON order_record(market)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_order_record_orderId ON order_record(orderId)");
        migrateOrderRecordTable();
    }

    /** 老版本 order_record 表没有退款反查字段，补上 */
    private void migrateOrderRecordTable() {
        List<String> cols = jdbc.query("SELECT name FROM pragma_table_info('order_record')",
                (rs, i) -> rs.getString(1));
        if (!cols.contains("refundDetected")) {
            jdbc.execute("ALTER TABLE order_record ADD COLUMN refundDetected INTEGER");
        }
        if (!cols.contains("refundDetectedAt")) {
            jdbc.execute("ALTER TABLE order_record ADD COLUMN refundDetectedAt TEXT");
        }
    }

    /** 老版本 shop 表没有 expireTime / productId / title 列，补上 */
    private void migrateShopTable() {
        List<String> cols = jdbc.query("SELECT name FROM pragma_table_info('shop')",
                (rs, i) -> rs.getString(1));
        if (!cols.contains("expireTime")) {
            jdbc.execute("ALTER TABLE shop ADD COLUMN expireTime TEXT");
        }
        if (!cols.contains("productId")) {
            jdbc.execute("ALTER TABLE shop ADD COLUMN productId TEXT");
        }
        if (!cols.contains("title")) {
            jdbc.execute("ALTER TABLE shop ADD COLUMN title TEXT");
        }
        // 离线标记：连续多次刷新未匹配 -> offline=1（客户页隐藏）；长期过期后自动删除
        if (!cols.contains("offline")) {
            jdbc.execute("ALTER TABLE shop ADD COLUMN offline INTEGER DEFAULT 0");
        }
        if (!cols.contains("missCount")) {
            jdbc.execute("ALTER TABLE shop ADD COLUMN missCount INTEGER DEFAULT 0");
        }
        if (!cols.contains("offlineAt")) {
            jdbc.execute("ALTER TABLE shop ADD COLUMN offlineAt TEXT");
        }
        // 数据来源：ranking=从「热门」排行榜加入（刷新时只在排行榜里更新）；catalog=从选品库搜索加入（按原逻辑刷新）
        if (!cols.contains("source")) {
            jdbc.execute("ALTER TABLE shop ADD COLUMN source TEXT");
        }
    }

    /** 老版本 brand 表只有 logo 且全局唯一，迁移为 market + logo（按商城隔离） */
    private void migrateBrandTable() {
        List<String> cols = jdbc.query("SELECT name FROM pragma_table_info('brand')",
                (rs, i) -> rs.getString(1));
        if (cols.contains("market")) {
            return;
        }
        jdbc.execute("DROP TABLE IF EXISTS brand_mig");
        jdbc.execute("CREATE TABLE brand_mig (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "market TEXT NOT NULL, " +
                "logo TEXT NOT NULL)");
        jdbc.execute("INSERT INTO brand_mig (market, logo) " +
                "SELECT COALESCE((SELECT s.market FROM shop s WHERE s.logo = b.logo LIMIT 1), 'dxt'), b.logo " +
                "FROM brand b");
        jdbc.execute("DROP TABLE brand");
        jdbc.execute("ALTER TABLE brand_mig RENAME TO brand");
    }
}
