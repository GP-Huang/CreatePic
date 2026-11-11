package com.rebate.dxt;

import jakarta.annotation.PostConstruct;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * DXT 选品库返利快照表结构（独立模块，只存 DXT 平台数据）。
 *
 * 三张快照表 + 一张抓取日志表：
 *  - dxt_item_snapshot     ：商品日快照（全量，每天 5581 条左右）
 *  - dxt_brand_snapshot    ：品牌日聚合（824 个品牌，看涨跌用）
 *  - dxt_category_snapshot ：分类日聚合（11 个分类，看大盘用）
 *  - dxt_snapshot_log      ：每次抓取的执行记录（条数/耗时/账号系数/成败）
 */
@Component
public class DxtSnapshotSchema {

    private final JdbcTemplate jdbc;

    public DxtSnapshotSchema(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @PostConstruct
    public void init() {
        // 商品日快照：全量，唯一键 (stat_date, item_id)
        jdbc.execute("CREATE TABLE IF NOT EXISTS dxt_item_snapshot (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "stat_date TEXT NOT NULL, " +
                "captured_at TEXT, " +
                "item_id TEXT NOT NULL, " +
                "shop_name TEXT, " +
                "item_name TEXT, " +
                "brand_id TEXT, " +
                "brand_name TEXT, " +
                "category_id TEXT, " +
                "category_name TEXT, " +
                "commission_rate REAL, " +
                "subsidy_rate REAL, " +
                "share_link TEXT, " +
                "cover_url TEXT, " +
                "expire_time TEXT, " +
                "favorite INTEGER, " +
                "rank_no INTEGER, " +
                "UNIQUE (stat_date, item_id))");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_dxt_item_date ON dxt_item_snapshot(stat_date, rank_no)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_dxt_item_item ON dxt_item_snapshot(item_id, stat_date)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_dxt_item_brand ON dxt_item_snapshot(brand_id, stat_date)");

        // 品牌日聚合：涨跌分析主表，唯一键 (stat_date, brand_id)
        jdbc.execute("CREATE TABLE IF NOT EXISTS dxt_brand_snapshot (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "stat_date TEXT NOT NULL, " +
                "brand_id TEXT NOT NULL, " +
                "brand_name TEXT, " +
                "category_id TEXT, " +
                "category_name TEXT, " +
                "item_count INTEGER, " +
                "rated_count INTEGER, " +
                "max_rate REAL, " +
                "min_rate REAL, " +
                "avg_rate REAL, " +
                "median_rate REAL, " +
                "max_subsidy REAL, " +
                "avg_subsidy REAL, " +
                "top_item_id TEXT, " +
                "top_item_name TEXT, " +
                "top_rate REAL, " +
                "UNIQUE (stat_date, brand_id))");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_dxt_brand_date ON dxt_brand_snapshot(stat_date, max_rate)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_dxt_brand_brand ON dxt_brand_snapshot(brand_id, stat_date)");

        // 分类日聚合：大盘视角
        jdbc.execute("CREATE TABLE IF NOT EXISTS dxt_category_snapshot (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "stat_date TEXT NOT NULL, " +
                "category_id TEXT NOT NULL, " +
                "category_name TEXT, " +
                "item_count INTEGER, " +
                "brand_count INTEGER, " +
                "max_rate REAL, " +
                "avg_rate REAL, " +
                "median_rate REAL, " +
                "top_item_id TEXT, " +
                "top_item_name TEXT, " +
                "top_rate REAL, " +
                "UNIQUE (stat_date, category_id))");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_dxt_cat_date ON dxt_category_snapshot(stat_date)");

        // 抓取日志：每天一行（重跑覆盖），用于判断当天数据是否完整
        jdbc.execute("CREATE TABLE IF NOT EXISTS dxt_snapshot_log (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "stat_date TEXT NOT NULL, " +
                "started_at TEXT, " +
                "finished_at TEXT, " +
                "page_count INTEGER, " +
                "item_count INTEGER, " +
                "brand_count INTEGER, " +
                "category_count INTEGER, " +
                "total_reported INTEGER, " +
                "user_commission_factor REAL, " +
                "user_subsidy_factor REAL, " +
                "elapsed_ms INTEGER, " +
                "status TEXT, " +
                "message TEXT, " +
                "UNIQUE (stat_date))");

        // 店铺 → 品牌 映射（用 shop.shopName 匹配快照里的 shop_name，
        // 同一店铺对应多个品牌时取出现次数最多的那个；每次快照后重建）
        jdbc.execute("CREATE TABLE IF NOT EXISTS dxt_shop_brand_map (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "stat_date TEXT, " +
                "shop_id INTEGER, " +
                "shop_name TEXT, " +
                "brand_id TEXT, " +
                "brand_name TEXT, " +
                "manual_brand TEXT, " +
                "brand_agree INTEGER, " +
                "brand_item_count INTEGER, " +
                "match_total INTEGER, " +
                "match_ratio REAL, " +
                "updated_at TEXT, " +
                "UNIQUE (shop_id))");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_dxt_shopmap_brand ON dxt_shop_brand_map(brand_id)");
        // 老表补列
        List<String> smCols = jdbc.query("PRAGMA table_info(dxt_shop_brand_map)", (rs, i) -> rs.getString("name"));
        if (!smCols.isEmpty() && !smCols.contains("manual_brand")) {
            jdbc.execute("ALTER TABLE dxt_shop_brand_map ADD COLUMN manual_brand TEXT");
        }
        if (!smCols.isEmpty() && !smCols.contains("brand_agree")) {
            jdbc.execute("ALTER TABLE dxt_shop_brand_map ADD COLUMN brand_agree INTEGER");
        }
    }
}
