package com.lcms.config;

import com.lcms.repository.AccountRepository;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * 乐诚管理系统（LCMS）表结构：启动时自动创建（已存在则跳过），并初始化跟单状态。
 * 四张表：账号 lcms_account、订单 lcms_order、人员 lcms_person、状态 lcms_status。
 */
@Slf4j
@Component
public class LcmsSchema {

    private final JdbcTemplate jdbc;
    private final AccountRepository accountRepository;

    public LcmsSchema(JdbcTemplate jdbc, AccountRepository accountRepository) {
        this.jdbc = jdbc;
        this.accountRepository = accountRepository;
    }

    @PostConstruct
    public void init() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS lcms_account (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "douyin_no TEXT, " +
                "phone TEXT, " +
                "email TEXT, " +
                "verify_link TEXT, " +
                "password TEXT, " +
                "login_method TEXT, " +
                "user TEXT, " +
                "teen_password TEXT, " +
                "available TEXT, " +
                "unavailable_reason TEXT, " +
                "unavailable_image TEXT, " +
                "account_source TEXT, " +
                "account_no TEXT, " +
                "ins_date TEXT, " +
                "mod_date TEXT, " +
                "take_address TEXT)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_lcms_account_user ON lcms_account(user)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_lcms_account_douyin ON lcms_account(douyin_no)");
        jdbc.execute("CREATE UNIQUE INDEX IF NOT EXISTS idx_lcms_account_account_no ON lcms_account(account_no)");

        // 新增账号模板：字段与「账号导入模板.xlsx」的 7 列一致（使用人/青少年/可用性/原因/截图不进模板）
        jdbc.execute("CREATE TABLE IF NOT EXISTS lcms_account_template (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "name TEXT NOT NULL, " +
                "douyin_no TEXT, " +
                "phone TEXT, " +
                "email TEXT, " +
                "verify_link TEXT, " +
                "password TEXT, " +
                "account_source TEXT, " +
                "login_method TEXT, " +
                "used_count INTEGER NOT NULL DEFAULT 0, " +
                "sort_no INTEGER NOT NULL DEFAULT 0, " +
                "created_at TEXT, " +
                "updated_at TEXT)");
        jdbc.execute("CREATE UNIQUE INDEX IF NOT EXISTS idx_lcms_account_template_name ON lcms_account_template(name)");
        // 老库补列：取号地址（随机地址||||附近地址||||小区地址，首次生成后固定不变）
        List<String> accountCols = jdbc.query("PRAGMA table_info(lcms_account)", (rs, i) -> rs.getString("name"));
        if (!accountCols.contains("take_address")) {
            jdbc.execute("ALTER TABLE lcms_account ADD COLUMN take_address TEXT");
        }
        // 地址段编号清单（与 take_address 同序同长度，如 rand1,rand2,fq,fd,nearby,community；老数据为空）
        if (!accountCols.contains("addr_codes")) {
            jdbc.execute("ALTER TABLE lcms_account ADD COLUMN addr_codes TEXT");
        }

        jdbc.execute("CREATE TABLE IF NOT EXISTS lcms_order (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "account_id INTEGER, " +
                "order_no TEXT, " +
                "status INTEGER, " +
                "follow_system TEXT, " +
                "product TEXT, " +
                "express_no TEXT, " +
                "express_time TEXT, " +
                "express_address TEXT, " +
                "no_express_reason TEXT, " +
                "no_express_time TEXT, " +
                "address_changed TEXT, " +
                "no_change_address_reason TEXT, " +
                "address_change_result TEXT, " +
                "picked_up TEXT, " +
                "express_status TEXT, " +
                "arrived TEXT, " +
                "pickup_code TEXT, " +
                "arrived_remark TEXT, " +
                "arrived_image TEXT, " +
                "arrived_check_time TEXT, " +
                "follower TEXT, " +
                "order_time TEXT, " +
                "payer TEXT, " +
                "pay_amount TEXT, " +
                "rebate_amount TEXT, " +
                "rebate_rate TEXT, " +
                "scan_express_no TEXT, " +
                "is_refunded INTEGER, " +
                "address_change_time TEXT, " +
                "refund_requested_at TEXT, " +
                "refund_remark TEXT, " +
                "order_address TEXT, " +
                "scan_image TEXT, " +
                "scan_express_no_time TEXT, " +
                "arrived_time TEXT)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_lcms_order_account ON lcms_order(account_id)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_lcms_order_status ON lcms_order(status)");
        jdbc.execute("CREATE UNIQUE INDEX IF NOT EXISTS idx_lcms_order_order_no ON lcms_order(order_no)");
        // 老库补列（幂等：先查 PRAGMA 再 ALTER，重复启动不会报 duplicate column）
        List<String> orderCols = jdbc.query("PRAGMA table_info(lcms_order)", (rs, i) -> rs.getString("name"));
        if (!orderCols.contains("address_change_time")) {
            jdbc.execute("ALTER TABLE lcms_order ADD COLUMN address_change_time TEXT");
        }
        // 跟单员人工申请退款的时间（仅审计；系统判定仍以 order_record.refundDetected 为准）
        if (!orderCols.contains("refund_requested_at")) {
            jdbc.execute("ALTER TABLE lcms_order ADD COLUMN refund_requested_at TEXT");
        }
        // 退款备注（跟单员填写，确认已退款 / 无需退款 / 申请退款 时必填）
        if (!orderCols.contains("refund_remark")) {
            jdbc.execute("ALTER TABLE lcms_order ADD COLUMN refund_remark TEXT");
        }
        // 下单地址（取号时从账号 take_address 复制：随机地址||||附近地址||||小区地址）
        if (!orderCols.contains("order_address")) {
            jdbc.execute("ALTER TABLE lcms_order ADD COLUMN order_address TEXT");
        }
        // 库管入库留证图（文件名，存 ./data/lcms/uploads）
        if (!orderCols.contains("scan_image")) {
            jdbc.execute("ALTER TABLE lcms_order ADD COLUMN scan_image TEXT");
        }
        // 入库时间（库管扫码入库的时间；重复扫同一个单号会刷新为最新一次）
        if (!orderCols.contains("scan_express_no_time")) {
            jdbc.execute("ALTER TABLE lcms_order ADD COLUMN scan_express_no_time TEXT");
        }
        // 到货时间：跟单员点「已到货」的那一刻（库管「到货超 36 小时未取件」的计时起点）
        if (!orderCols.contains("arrived_time")) {
            jdbc.execute("ALTER TABLE lcms_order ADD COLUMN arrived_time TEXT");
        }
        // 下单地址的段编号清单（下单时从账号复制，与 order_address 同序同长度：老数据为空）
        if (!orderCols.contains("addr_codes")) {
            jdbc.execute("ALTER TABLE lcms_order ADD COLUMN addr_codes TEXT");
        }

        jdbc.execute("CREATE TABLE IF NOT EXISTS lcms_person (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "name TEXT, " +
                "short_name TEXT, " +
                "position TEXT, " +
                "relations TEXT, " +
                "code TEXT)");
        jdbc.execute("CREATE UNIQUE INDEX IF NOT EXISTS idx_lcms_person_code ON lcms_person(code)");

        jdbc.execute("CREATE TABLE IF NOT EXISTS lcms_status (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "name TEXT)");

        // 猛中福袋下单（独立表：不报单、不跟单、不参与退款反查）
        jdbc.execute("CREATE TABLE IF NOT EXISTS lcms_fudai_order (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "phone_no TEXT, " +
                "order_no TEXT NOT NULL, " +
                "express_no TEXT, " +
                "product TEXT, " +
                "pickup_code TEXT, " +
                "order_address TEXT, " +
                "order_time TEXT, " +
                "is_rebate INTEGER NOT NULL DEFAULT 0, " +
                "follow_time TEXT, " +
                "scan_express_no TEXT, " +
                "picked_up TEXT, " +
                "pickup_time TEXT)");
        jdbc.execute("CREATE UNIQUE INDEX IF NOT EXISTS idx_lcms_fudai_order_no ON lcms_fudai_order(order_no)");
        jdbc.execute("CREATE UNIQUE INDEX IF NOT EXISTS idx_lcms_fudai_express_no ON lcms_fudai_order(express_no)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_lcms_fudai_phone ON lcms_fudai_order(phone_no)");

        // 删除记录表：账号/订单删除时留存完整快照
        jdbc.execute("CREATE TABLE IF NOT EXISTS lcms_deleted (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "table_name TEXT, " +
                "record_id INTEGER, " +
                "data TEXT, " +
                "deleted_at TEXT)");

        // WC 账号池（取号用，无报单）
        jdbc.execute("CREATE TABLE IF NOT EXISTS lcms_wc_account (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "wechat_no TEXT, " +
                "wechat_password TEXT, " +
                "a16_key TEXT, " +
                "phone TEXT, " +
                "verify_code TEXT, " +
                "available TEXT, " +
                "unavailable_reason TEXT, " +
                "user TEXT, " +
                "use_method TEXT, " +
                "account_no TEXT, " +
                "ins_date TEXT, " +
                "mod_date TEXT, " +
                "wechat_source TEXT)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_lcms_wc_account_user ON lcms_wc_account(user)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_lcms_wc_account_wechat ON lcms_wc_account(wechat_no)");
        jdbc.execute("CREATE UNIQUE INDEX IF NOT EXISTS idx_lcms_wc_account_account_no ON lcms_wc_account(account_no)");
        // 老库补列：微信来源（ALTER 只能追加到末尾，新建库也放在末尾，保证两边列顺序一致）
        List<String> wcCols = jdbc.query("PRAGMA table_info(lcms_wc_account)", (rs, i) -> rs.getString("name"));
        if (!wcCols.contains("wechat_source")) {
            jdbc.execute("ALTER TABLE lcms_wc_account ADD COLUMN wechat_source TEXT");
        }

        // 改单备份表：删除的订单 / 报单记录搬到这里（只有自增 id + deleted_at 两个新增字段）
        // 故意不建唯一索引：同一账号可能多次删除，备份表里允许多个相同订单号
        jdbc.execute("CREATE TABLE IF NOT EXISTS lcms_order_delete (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "order_id INTEGER, " +
                "account_id INTEGER, " +
                "order_no TEXT, " +
                "status INTEGER, " +
                "follow_system TEXT, " +
                "product TEXT, " +
                "express_no TEXT, " +
                "express_time TEXT, " +
                "express_address TEXT, " +
                "no_express_reason TEXT, " +
                "no_express_time TEXT, " +
                "address_changed TEXT, " +
                "no_change_address_reason TEXT, " +
                "address_change_result TEXT, " +
                "picked_up TEXT, " +
                "express_status TEXT, " +
                "arrived TEXT, " +
                "pickup_code TEXT, " +
                "arrived_remark TEXT, " +
                "arrived_image TEXT, " +
                "arrived_check_time TEXT, " +
                "follower TEXT, " +
                "order_time TEXT, " +
                "payer TEXT, " +
                "pay_amount TEXT, " +
                "rebate_amount TEXT, " +
                "rebate_rate TEXT, " +
                "scan_express_no TEXT, " +
                "is_refunded INTEGER, " +
                "address_change_time TEXT, " +
                "refund_requested_at TEXT, " +
                "refund_remark TEXT, " +
                "order_address TEXT, " +
                "scan_image TEXT, " +
                "scan_express_no_time TEXT, " +
                "arrived_time TEXT, " +
                "deleted_at TEXT)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_lcms_order_delete_acct ON lcms_order_delete(account_id)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_lcms_order_delete_at ON lcms_order_delete(deleted_at)");
        // 老库补列：库管入库留证图
        List<String> delCols = jdbc.query("PRAGMA table_info(lcms_order_delete)", (rs, i) -> rs.getString("name"));
        if (!delCols.contains("scan_image")) {
            jdbc.execute("ALTER TABLE lcms_order_delete ADD COLUMN scan_image TEXT");
        }
        if (!delCols.contains("scan_express_no_time")) {
            jdbc.execute("ALTER TABLE lcms_order_delete ADD COLUMN scan_express_no_time TEXT");
        }
        if (!delCols.contains("arrived_time")) {
            jdbc.execute("ALTER TABLE lcms_order_delete ADD COLUMN arrived_time TEXT");
        }
        // 改单备份也要带上地址段编号，否则还原后无法确定哪段是「小区地址」
        if (!delCols.contains("addr_codes")) {
            jdbc.execute("ALTER TABLE lcms_order_delete ADD COLUMN addr_codes TEXT");
        }

        // ===== 地址按钮配置（取号页地址按钮：随机地址 N 个 / 飞区 / 飞区详细 / 附近地址 / 小区地址） =====
        // rule 存生成规则 JSON（各类按钮字段不同，不强求统一）；sort_no 小的先拼，空段生成时会跳过
        jdbc.execute("CREATE TABLE IF NOT EXISTS lcms_addr_slot (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "code TEXT NOT NULL UNIQUE, " +
                "label TEXT, " +
                "sort_no INTEGER NOT NULL DEFAULT 100, " +
                "enabled INTEGER NOT NULL DEFAULT 1, " +
                "kind TEXT NOT NULL DEFAULT 'random', " +
                "rule TEXT, " +
                "remark TEXT, " +
                "created_at TEXT, " +
                "updated_at TEXT)");
        // 默认配置：**只在表为空时**插入一次。
        // 不能逐个 INSERT OR IGNORE —— 那样「个数改小 → 删除多余随机槽 → 重启」会把
        // rand2/rand3 用默认规则（hz 杭州）补回来，导致「3 个随机地址里 2 个其实是杭州」。
        Integer slotCount = jdbc.queryForObject("SELECT COUNT(*) FROM lcms_addr_slot", Integer.class);
        if (slotCount == null || slotCount == 0) {
            seedAddrSlot("rand1", "随机地址 1", 10, "{\"rule\":\"hz\"}");
            seedAddrSlot("rand2", "随机地址 2", 20, "{\"rule\":\"hz\"}");
            seedAddrSlot("rand3", "随机地址 3", 30, "{\"rule\":\"hz\"}");
            seedAddrSlot("fq", "飞区", 800, "{\"name\":\"\",\"phone\":\"\",\"province\":\"浙江省\",\"city\":\"杭州市\"}");
            seedAddrSlot("fd", "飞区详细", 810,
                    "{\"prefix\":\"杭州市 西湖区 丰潭路 西斗门 湖畔莲花港家园\",\"areaMax\":0,\"buildingMax\":18,\"floorMax\":6,\"roomMax\":0,\"code\":\"\"}");
            seedAddrSlot("nearby", "附近地址", 820, "{}");
            seedAddrSlot("community", "小区地址", 830,
                    "{\"name\":\"迪\",\"phone\":\"19883177569\",\"region\":\"浙江省杭州市西湖区古荡街道\",\"detail\":\"湖畔莲花港家园\","
                            + "\"areaMax\":0,\"buildingMax\":30,\"floorMax\":4,\"roomMax\":999,\"code\":\"\"}");
        }

        // 快递事件流水：跟单员/库管每次动作记一行，用于历史回溯与「哪些店铺/产品难维护」统计
        jdbc.execute("CREATE TABLE IF NOT EXISTS lcms_order_express_log (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "order_id INTEGER, " +
                "event_type TEXT, " +
                "value TEXT, " +
                "follower TEXT, " +
                "created_at TEXT)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_express_log_order ON lcms_order_express_log(order_id)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_express_log_type ON lcms_order_express_log(event_type)");

        // 漏录快递：库管扫到但 lcms_order 里还没有的快递单号，先记录产品，等跟单员补单号后定时任务回填入库时间
        jdbc.execute("CREATE TABLE IF NOT EXISTS lcms_miss_express (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "express_no TEXT, " +
                "product_name TEXT, " +
                "image TEXT, " +
                "created_at TEXT, " +
                "updated_at TEXT)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_lcms_miss_express_no ON lcms_miss_express(express_no)");
        // 历史快递单号：跟单员在「需要跟踪」里改单号（商家换单）时留痕，卡片上可查旧单号
        jdbc.execute("CREATE TABLE IF NOT EXISTS lcms_order_express_history (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "order_id INTEGER, " +
                "old_no TEXT, " +
                "new_no TEXT, " +
                "reason TEXT, " +
                "follower TEXT, " +
                "created_at TEXT)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_express_history_order ON lcms_order_express_history(order_id)");        // 列表「显示字段」配置：页面 + 表 + 字段 + 显隐 + 显示名称
        jdbc.execute("CREATE TABLE IF NOT EXISTS lcms_column_config (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "page TEXT NOT NULL, " +
                "table_name TEXT NOT NULL, " +
                "column_name TEXT NOT NULL, " +
                "show_flag INTEGER NOT NULL DEFAULT 1, " +
                "label TEXT, " +
                "sort_no INTEGER NOT NULL DEFAULT 0, " +
                "updated_at TEXT)");
        jdbc.execute("CREATE UNIQUE INDEX IF NOT EXISTS idx_lcms_column_config_uniq " +
                "ON lcms_column_config(page, table_name, column_name)");

        // 跟单页三个 Tab 的时间门槛配置（启动时由 FollowerDelayConfig 读一次；改库需重启生效）
        jdbc.execute("CREATE TABLE IF NOT EXISTS lcms_follower_delay (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "config_key TEXT NOT NULL, " +
                "config_name TEXT, " +
                "hours INTEGER NOT NULL DEFAULT 0, " +
                "created_at TEXT, " +
                "updated_at TEXT)");
        jdbc.execute("CREATE UNIQUE INDEX IF NOT EXISTS idx_lcms_follower_delay_key ON lcms_follower_delay(config_key)");
        // 种子数据：只在缺行时插入（INSERT OR IGNORE），绝不覆盖手工改过的值
        seedFollowerDelay("address_first", "需改地址·没有快递单号（小时）", 4);
        seedFollowerDelay("track_first", "需要跟踪·首次（填完快递单号后，小时）", 24);
        seedFollowerDelay("track_retry", "未到货·派送中 / 改地址失败（小时）", 8);
        seedFollowerDelay("track_retry_nextday", "未到货·隔日达（小时）", 24);
        seedFollowerDelay("track_retry_48h", "未到货·48 小时档（小时）", 48);
        // 漏单匹配入库的轮询间隔（分钟级 tick，到点才真正匹配；下限 1 小时）
        seedFollowerDelay("miss_match", "漏单匹配入库·每隔几小时重试一次（小时，下限 1）", 1);

        // 老库补列：漏单留证图（文件名）
        List<String> missCols = jdbc.query("PRAGMA table_info(lcms_miss_express)", (rs, i) -> rs.getString("name"));
        if (!missCols.contains("image")) {
            jdbc.execute("ALTER TABLE lcms_miss_express ADD COLUMN image TEXT");
        }

        jdbc.execute("CREATE TABLE IF NOT EXISTS order_record_delete (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "record_id INTEGER, " +
                "market TEXT, " +
                "orderId TEXT, " +
                "accountId INTEGER, " +
                "shopName TEXT, " +
                "productName TEXT, " +
                "productImg TEXT, " +
                "shareLink TEXT, " +
                "payAmount REAL, " +
                "commissionRate REAL, " +
                "commission REAL, " +
                "quantity INTEGER, " +
                "statusCode TEXT, " +
                "statusText TEXT, " +
                "bindStatus TEXT, " +
                "riskType TEXT, " +
                "afterSalesStatus TEXT, " +
                "settleStatus TEXT, " +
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
                "deleted_at TEXT)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_order_record_delete_acct ON order_record_delete(accountId)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_order_record_delete_at ON order_record_delete(deleted_at)");

        seedCtrlTable();
        seedStatus();
        ensureOrderColumns();
        backfillAmounts();
        backfillScanTime();
        backfillAccountNo();
        seedExportLabels();
    }

    /** 老库补列（CREATE TABLE IF NOT EXISTS 不会改已存在的表） */
    private void ensureOrderColumns() {
        List<String> cols = jdbc.query("PRAGMA table_info(lcms_order)", (rs, i) -> rs.getString("name"));
        // 列名统一：no_change_reason → no_change_address_reason（老库直接改名，数据不丢）
        if (cols.contains("no_change_reason") && !cols.contains("no_change_address_reason")) {
            jdbc.execute("ALTER TABLE lcms_order RENAME COLUMN no_change_reason TO no_change_address_reason");
            cols = jdbc.query("PRAGMA table_info(lcms_order)", (rs, i) -> rs.getString("name"));
        }
        if (!cols.contains("no_express_reason")) {
            jdbc.execute("ALTER TABLE lcms_order ADD COLUMN no_express_reason TEXT");
        }
        if (!cols.contains("pay_amount")) {
            jdbc.execute("ALTER TABLE lcms_order ADD COLUMN pay_amount TEXT");
        }
        if (!cols.contains("address_change_result")) {
            jdbc.execute("ALTER TABLE lcms_order ADD COLUMN address_change_result TEXT");
        }
        if (!cols.contains("no_express_time")) {
            jdbc.execute("ALTER TABLE lcms_order ADD COLUMN no_express_time TEXT");
        }
        if (!cols.contains("express_time")) {
            jdbc.execute("ALTER TABLE lcms_order ADD COLUMN express_time TEXT");
        }
        // 跟单页「需要跟踪」：取件码 + 到货备注 + 未到货确认时间（用于 4 小时后再进待办）
        if (!cols.contains("pickup_code")) {
            jdbc.execute("ALTER TABLE lcms_order ADD COLUMN pickup_code TEXT");
        }
        if (!cols.contains("arrived_remark")) {
            jdbc.execute("ALTER TABLE lcms_order ADD COLUMN arrived_remark TEXT");
        }
        if (!cols.contains("arrived_image")) {
            jdbc.execute("ALTER TABLE lcms_order ADD COLUMN arrived_image TEXT");
        }
        if (!cols.contains("arrived_check_time")) {
            jdbc.execute("ALTER TABLE lcms_order ADD COLUMN arrived_check_time TEXT");
        }
        // 老数据回填：已有快递单号但 express_time 为空 → 用下单时间兜底（否则老单进不了「需要跟踪」）
        jdbc.update("UPDATE lcms_order SET express_time = order_time WHERE TRIM(IFNULL(express_no, '')) <> '' AND (express_time IS NULL OR TRIM(express_time) = '')");
        // 老数据回填：已到货但 arrived_time 为空 → 先取流水里最后一次「是否到货=是」的时间，取不到再用填单号时间
        jdbc.update("UPDATE lcms_order SET arrived_time = COALESCE(" +
                "(SELECT MAX(l.created_at) FROM lcms_order_express_log l " +
                "WHERE l.order_id = lcms_order.id AND l.event_type = '是否到货' AND l.value = '是'), " +
                "express_time) " +
                "WHERE arrived = '是' AND (arrived_time IS NULL OR TRIM(arrived_time) = '')");
        // 备份表同步补列（不存在时 PRAGMA 返回空，直接跳过）
        List<String> delCols = jdbc.query("PRAGMA table_info(lcms_order_delete)", (rs, i) -> rs.getString("name"));
        if (!delCols.isEmpty() && delCols.contains("no_change_reason") && !delCols.contains("no_change_address_reason")) {
            jdbc.execute("ALTER TABLE lcms_order_delete RENAME COLUMN no_change_reason TO no_change_address_reason");
            delCols = jdbc.query("PRAGMA table_info(lcms_order_delete)", (rs, i) -> rs.getString("name"));
        }
        if (!delCols.isEmpty() && !delCols.contains("pay_amount")) {
            jdbc.execute("ALTER TABLE lcms_order_delete ADD COLUMN pay_amount TEXT");
        }
        if (!delCols.isEmpty() && !delCols.contains("address_change_result")) {
            jdbc.execute("ALTER TABLE lcms_order_delete ADD COLUMN address_change_result TEXT");
        }
        if (!delCols.isEmpty() && !delCols.contains("no_express_time")) {
            jdbc.execute("ALTER TABLE lcms_order_delete ADD COLUMN no_express_time TEXT");
        }
        if (!delCols.isEmpty() && !delCols.contains("express_time")) {
            jdbc.execute("ALTER TABLE lcms_order_delete ADD COLUMN express_time TEXT");
        }
        if (!delCols.isEmpty() && !delCols.contains("pickup_code")) {
            jdbc.execute("ALTER TABLE lcms_order_delete ADD COLUMN pickup_code TEXT");
        }
        if (!delCols.isEmpty() && !delCols.contains("arrived_remark")) {
            jdbc.execute("ALTER TABLE lcms_order_delete ADD COLUMN arrived_remark TEXT");
        }
        if (!delCols.isEmpty() && !delCols.contains("arrived_image")) {
            jdbc.execute("ALTER TABLE lcms_order_delete ADD COLUMN arrived_image TEXT");
        }
        if (!delCols.isEmpty() && !delCols.contains("arrived_check_time")) {
            jdbc.execute("ALTER TABLE lcms_order_delete ADD COLUMN arrived_check_time TEXT");
        }
        // 备份表必须与 RebillRepository.ORDER_COLS 保持一致，否则「撤销改单 / 超时还原」会丢这些列
        if (!delCols.isEmpty() && !delCols.contains("address_change_time")) {
            jdbc.execute("ALTER TABLE lcms_order_delete ADD COLUMN address_change_time TEXT");
        }
        if (!delCols.isEmpty() && !delCols.contains("refund_requested_at")) {
            jdbc.execute("ALTER TABLE lcms_order_delete ADD COLUMN refund_requested_at TEXT");
        }
        if (!delCols.isEmpty() && !delCols.contains("refund_remark")) {
            jdbc.execute("ALTER TABLE lcms_order_delete ADD COLUMN refund_remark TEXT");
        }
        if (!delCols.isEmpty() && !delCols.contains("order_address")) {
            jdbc.execute("ALTER TABLE lcms_order_delete ADD COLUMN order_address TEXT");
        }
        // 报单记录备份表：退款反查字段
        List<String> recCols = jdbc.query("PRAGMA table_info(order_record_delete)", (rs, i) -> rs.getString("name"));
        if (!recCols.isEmpty() && !recCols.contains("refundDetected")) {
            jdbc.execute("ALTER TABLE order_record_delete ADD COLUMN refundDetected INTEGER");
        }
        if (!recCols.isEmpty() && !recCols.contains("refundDetectedAt")) {
            jdbc.execute("ALTER TABLE order_record_delete ADD COLUMN refundDetectedAt TEXT");
        }
    }

    /**
     * 金额自动补齐（幂等，只补空值，可重复执行，启动时跑一次）：
     *  1) order_record.commission 为空/0，且 payAmount>0、commissionRate>0 → ROUND(payAmount * commissionRate / 100, 2)
     *     （只对返利单生效；直下商品等普通单没有返利数据，不动）
     *  2) lcms_order.pay_amount / rebate_amount / rebate_rate 为空 → 按订单号从 order_record 回填
     *     <b>只补「已跟单」的订单</b>：直下商品 / 商城下单 / 商城跟单失败 本来就没有返利数据，
     *     补了也是空，还会让每 5 分钟的定时任务反复「补 N 行」（日志噪音 + 无谓写库）。
     */
    public void backfillAmounts() {
        if (!tableExists("order_record")) {
            return;
        }
        List<String> orCols = jdbc.query("PRAGMA table_info(order_record)", (rs, i) -> rs.getString("name"));
        if (!orCols.contains("commission") || !orCols.contains("payAmount") || !orCols.contains("commissionRate")) {
            log.warn("order_record 缺少金额列，跳过金额补齐：{}", orCols);
            return;
        }
        try {
            // ① order_record.commission：算得出来才补（算出 0.00 视为算不出来，不再反复命中）
            int fixedCommission = jdbc.update(
                    "UPDATE order_record SET commission = ROUND(payAmount * commissionRate / 100, 2) " +
                    "WHERE (commission IS NULL OR commission = 0) AND payAmount > 0 AND commissionRate > 0 " +
                    "  AND ROUND(payAmount * commissionRate / 100, 2) > 0");
            // ② lcms_order：逐字段「目标为空 且 对应源有值」才更新；
            //    order_record 里该字段本身为空（如 FSG 单没有佣金率）→ 直接跳过，避免每 5 分钟重复写同一批空值。
            String paySrc    = "(SELECT r.payAmount      FROM order_record r WHERE r.orderId = lcms_order.order_no LIMIT 1)";
            String rebateSrc = "(SELECT r.commission     FROM order_record r WHERE r.orderId = lcms_order.order_no LIMIT 1)";
            String rateSrc   = "(SELECT r.commissionRate FROM order_record r WHERE r.orderId = lcms_order.order_no LIMIT 1)";
            int filledOrder = jdbc.update(
                    "UPDATE lcms_order SET " +
                    "pay_amount    = COALESCE(NULLIF(TRIM(pay_amount), ''),    " + paySrc + "), " +
                    "rebate_amount = COALESCE(NULLIF(TRIM(rebate_amount), ''), " + rebateSrc + "), " +
                    "rebate_rate   = COALESCE(NULLIF(TRIM(rebate_rate), ''),   " + rateSrc + ") " +
                    "WHERE (IFNULL(TRIM(pay_amount), '') = ''    AND IFNULL(TRIM(" + paySrc + "), '') <> '' " +
                    "    OR IFNULL(TRIM(rebate_amount), '') = '' AND IFNULL(TRIM(" + rebateSrc + "), '') <> '' " +
                    "    OR IFNULL(TRIM(rebate_rate), '') = ''   AND IFNULL(TRIM(" + rateSrc + "), '') <> '') " +
                    "  AND EXISTS (SELECT 1 FROM order_record r WHERE r.orderId = lcms_order.order_no) " +
                    // 只补「已跟单」：其它状态没有返利金额可补
                    "  AND status IN (SELECT id FROM lcms_status WHERE TRIM(name) = '已跟单')");
            if (fixedCommission > 0 || filledOrder > 0) {
                log.info("金额自动补齐：order_record.commission 补 {} 行，lcms_order 金额补 {} 行", fixedCommission, filledOrder);
            }
        } catch (Exception e) {
            log.error("金额自动补齐失败：{}", e.getMessage(), e);
        }
    }

    /**
     * 账号编号回填（幂等，启动时跑一次）：
     * 「有使用人、编号为空」且（未标记不可用 或 已有订单）的账号
     * → 编号 = 人员代号 + (该房间已用最大序号 + 1)。
     * <p>排除「不可用且无订单」的账号，保持「不可用不占编号」；已有编号绝不覆盖，可重复执行。</p>
     * <p>历史成因：以前只在取号「首次保存」时写编号（{@code if (!reSave)}），导入/手工新增/订单页
     * 直接建的账号永远没有编号，订单页就退化成显示抖音号。</p>
     */
    public void backfillAccountNo() {
        try {
            if (!tableExists("lcms_account") || !tableExists("lcms_person")) {
                return;
            }
            String hasOrder = tableExists("lcms_order")
                    ? "EXISTS (SELECT 1 FROM lcms_order o WHERE o.account_id = lcms_account.id)"
                    : "0";
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT id, user FROM lcms_account " +
                    "WHERE IFNULL(TRIM(user), '') <> '' " +
                    "  AND IFNULL(TRIM(account_no), '') = '' " +
                    "  AND (IFNULL(TRIM(available), '') <> '0' OR " + hasOrder + ") " +
                    "ORDER BY user, id");
            if (rows.isEmpty()) {
                return;
            }
            int fixed = 0;
            for (Map<String, Object> r : rows) {
                Object idObj = r.get("id");
                Object userObj = r.get("user");
                if (!(idObj instanceof Number) || userObj == null) {
                    continue;
                }
                String user = String.valueOf(userObj).trim();
                if (user.isEmpty()) {
                    continue;
                }
                String code = personCode(user);
                if (code == null) {
                    continue;
                }
                // 与取号保存同一套公式与写法：人员代号 + (全局已用最大序号 + 1)，只在为空时写
                String accountNo = code + (accountRepository.maxSeqByCode(code) + 1);
                if (accountRepository.updateAccountNoIfBlank(((Number) idObj).longValue(), accountNo) > 0) {
                    fixed++;
                }
            }
            if (fixed > 0) {
                log.info("账号编号自动补齐：共补 {} 个", fixed);
            }
        } catch (Exception e) {
            log.error("账号编号自动补齐失败：{}", e.getMessage(), e);
        }
    }

    /** 该使用人（房间简称）对应人员的代号（优先「下单员」）；没配代号返回 null */
    private String personCode(String user) {
        List<String> list = jdbc.query(
                "SELECT code FROM lcms_person WHERE short_name = ? " +
                "ORDER BY (position = '下单员') DESC, id LIMIT 1",
                (rs, i) -> rs.getString(1), user);
        if (list.isEmpty() || list.get(0) == null || list.get(0).isBlank()) {
            return null;
        }
        return list.get(0).trim();
    }

    /**
     * 入库时间回填（幂等，启动时跑一次）：已有 scan_express_no 但 scan_time 为空的订单，
     * 用快递流水里最早那条「取件入库」的时间补齐。之后再扫码会正常写。
     */
    public void backfillScanTime() {
        try {
            int n = jdbc.update("UPDATE lcms_order SET scan_express_no_time = (" +
                    "SELECT MIN(l.created_at) FROM lcms_order_express_log l " +
                    "WHERE l.order_id = lcms_order.id AND l.event_type = '取件入库') " +
                    "WHERE (scan_express_no_time IS NULL OR TRIM(scan_express_no_time) = '') " +
                    "AND scan_express_no IS NOT NULL AND TRIM(scan_express_no) <> '' " +
                    "AND EXISTS (SELECT 1 FROM lcms_order_express_log l " +
                    "WHERE l.order_id = lcms_order.id AND l.event_type = '取件入库')");
            if (n > 0) {
                log.info("入库时间回填：{} 条", n);
            }
        } catch (Exception e) {
            log.warn("入库时间回填失败：{}", e.getMessage());
        }
    }

    private boolean tableExists(String name) {
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = ?", Integer.class, name);
        return n != null && n > 0;
    }

    // ==================== 导出字段中文名 ====================

    /** 建「导出字段中文名」表（SQLite 不支持列注释，只能自己维护） */
    private void ensureExportLabelTable() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS export_column_label (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "table_name TEXT NOT NULL, " +
                "column_name TEXT NOT NULL, " +
                "label TEXT NOT NULL, " +
                "UNIQUE (table_name, column_name))");
    }

    /**
     * 幂等补齐各表的字段中文名（已存在的行不覆盖，方便人工在库里改名）。
     * 覆盖：lcms_account / lcms_wc_account / lcms_order / DXT 返利四表 + 店铺品牌映射。
     */
    private void seedExportLabels() {
        ensureExportLabelTable();
        // 列名改名迁移：把旧列名的中文名挪到新列名（保留人工改过的名字），再清掉残留
        jdbc.update("UPDATE OR IGNORE export_column_label SET column_name='no_change_address_reason' " +
                "WHERE table_name='lcms_order' AND column_name='no_change_reason'");
        jdbc.update("DELETE FROM export_column_label WHERE table_name='lcms_order' AND column_name='no_change_reason'");
        String[][] rows = {
                // ---------- 账号 ----------
                {"lcms_account", "id", "ID"},
                {"lcms_account", "douyin_no", "抖音号"},
                {"lcms_account", "phone", "手机号"},
                {"lcms_account", "email", "邮箱号"},
                {"lcms_account", "verify_link", "验证码链接"},
                {"lcms_account", "password", "密码"},
                {"lcms_account", "login_method", "账号登陆方式"},
                {"lcms_account", "user", "使用人"},
                {"lcms_account", "teen_password", "青少年模式密码"},
                {"lcms_account", "available", "是否可用"},
                {"lcms_account", "unavailable_reason", "不可用原因"},
                {"lcms_account", "unavailable_image", "不可用截图"},
                {"lcms_account", "account_source", "账号来源"},
                {"lcms_account", "account_no", "账号编号"},
                {"lcms_account", "take_address", "取号地址"},
                {"lcms_account", "ins_date", "插入时间"},
                {"lcms_account", "mod_date", "修改时间"},
                // ---------- WC 账号 ----------
                {"lcms_wc_account", "id", "ID"},
                {"lcms_wc_account", "wechat_no", "微信号"},
                {"lcms_wc_account", "wechat_password", "微信密码"},
                {"lcms_wc_account", "a16_key", "A16 密钥"},
                {"lcms_wc_account", "phone", "手机号"},
                {"lcms_wc_account", "verify_code", "验证码"},
                {"lcms_wc_account", "available", "是否可用"},
                {"lcms_wc_account", "unavailable_reason", "不可用原因"},
                {"lcms_wc_account", "user", "使用人"},
                {"lcms_wc_account", "use_method", "使用方式"},
                {"lcms_wc_account", "account_no", "账号编号"},
                {"lcms_wc_account", "wechat_source", "微信来源"},
                {"lcms_wc_account", "ins_date", "插入时间"},
                {"lcms_wc_account", "mod_date", "修改时间"},
                // ---------- 订单 ----------
                {"lcms_order", "id", "ID"},
                {"lcms_order", "account_id", "账号编号"},
                {"lcms_order", "order_no", "订单号"},
                {"lcms_order", "status", "跟单状态"},
                {"lcms_order", "follow_system", "跟单系统"},
                {"lcms_order", "product", "产品"},
                {"lcms_order", "express_no", "快递单号"},
                {"lcms_order", "express_time", "填快递单号时间"},
                {"lcms_order", "express_address", "快递地址"},
                {"lcms_order", "no_express_reason", "无快递单号原因"},
                {"lcms_order", "no_express_time", "填无单号原因时间"},
                {"lcms_order", "address_changed", "是否改地址"},
                {"lcms_order", "address_change_result", "改地址处理方式"},
                {"lcms_order", "no_change_address_reason", "未改地址原因"},
                {"lcms_order", "picked_up", "是否取件"},
                {"lcms_order", "express_status", "快递在途状态"},
                {"lcms_order", "arrived", "是否到货"},
                {"lcms_order", "pickup_code", "取件码"},
                {"lcms_order", "arrived_remark", "到货备注"},
                {"lcms_order", "arrived_image", "到货图片"},
                {"lcms_order", "arrived_check_time", "未到货确认时间"},
                {"lcms_order", "follower", "跟单员"},
                {"lcms_order", "order_time", "下单时间"},
                {"lcms_order", "payer", "付款人"},
                {"lcms_order", "pay_amount", "实付款"},
                {"lcms_order", "rebate_amount", "返利金额"},
                {"lcms_order", "rebate_rate", "返利百分比"},
                {"lcms_order", "scan_express_no", "扫码快递单号"},
                {"lcms_order", "is_refunded", "是否已退款"},
                {"lcms_order", "order_address", "下单地址"},
                {"lcms_order", "address_change_time", "改地址时间"},
                {"lcms_order", "refund_requested_at", "申请退款时间"},
                {"lcms_order", "refund_remark", "退款备注"},
                {"lcms_order", "scan_image", "入库扫码图片"},
                {"lcms_order", "scan_express_no_time", "入库时间"},
                // ---------- DXT 商品快照 ----------
                {"dxt_item_snapshot", "id", "ID"},
                {"dxt_item_snapshot", "stat_date", "快照日"},
                {"dxt_item_snapshot", "captured_at", "采集时间"},
                {"dxt_item_snapshot", "item_id", "商品ID"},
                {"dxt_item_snapshot", "shop_name", "店铺名"},
                {"dxt_item_snapshot", "item_name", "商品名"},
                {"dxt_item_snapshot", "brand_id", "品牌ID"},
                {"dxt_item_snapshot", "brand_name", "品牌名"},
                {"dxt_item_snapshot", "category_id", "分类ID"},
                {"dxt_item_snapshot", "category_name", "分类名"},
                {"dxt_item_snapshot", "commission_rate", "返利率(%)"},
                {"dxt_item_snapshot", "subsidy_rate", "补贴率(%)"},
                {"dxt_item_snapshot", "share_link", "口令链接"},
                {"dxt_item_snapshot", "cover_url", "商品主图"},
                {"dxt_item_snapshot", "expire_time", "口令失效时间"},
                {"dxt_item_snapshot", "favorite", "上游收藏标记"},
                {"dxt_item_snapshot", "rank_no", "当日返利排名"},
                // ---------- DXT 品牌快照 ----------
                {"dxt_brand_snapshot", "id", "ID"},
                {"dxt_brand_snapshot", "stat_date", "快照日"},
                {"dxt_brand_snapshot", "brand_id", "品牌ID"},
                {"dxt_brand_snapshot", "brand_name", "品牌名"},
                {"dxt_brand_snapshot", "category_id", "分类ID"},
                {"dxt_brand_snapshot", "category_name", "分类名"},
                {"dxt_brand_snapshot", "item_count", "商品数"},
                {"dxt_brand_snapshot", "rated_count", "有返利商品数"},
                {"dxt_brand_snapshot", "max_rate", "最高返利率(%)"},
                {"dxt_brand_snapshot", "min_rate", "最低返利率(%)"},
                {"dxt_brand_snapshot", "avg_rate", "平均返利率(%)"},
                {"dxt_brand_snapshot", "median_rate", "中位返利率(%)"},
                {"dxt_brand_snapshot", "max_subsidy", "最高补贴率(%)"},
                {"dxt_brand_snapshot", "avg_subsidy", "平均补贴率(%)"},
                {"dxt_brand_snapshot", "top_item_id", "最高返利商品ID"},
                {"dxt_brand_snapshot", "top_item_name", "最高返利商品名"},
                {"dxt_brand_snapshot", "top_rate", "最高返利率(%)"},
                // ---------- DXT 分类快照 ----------
                {"dxt_category_snapshot", "id", "ID"},
                {"dxt_category_snapshot", "stat_date", "快照日"},
                {"dxt_category_snapshot", "category_id", "分类ID"},
                {"dxt_category_snapshot", "category_name", "分类名"},
                {"dxt_category_snapshot", "item_count", "商品数"},
                {"dxt_category_snapshot", "brand_count", "品牌数"},
                {"dxt_category_snapshot", "max_rate", "最高返利率(%)"},
                {"dxt_category_snapshot", "avg_rate", "平均返利率(%)"},
                {"dxt_category_snapshot", "median_rate", "中位返利率(%)"},
                {"dxt_category_snapshot", "top_item_id", "最高返利商品ID"},
                {"dxt_category_snapshot", "top_item_name", "最高返利商品名"},
                {"dxt_category_snapshot", "top_rate", "最高返利率(%)"},
                // ---------- DXT 抓取日志 ----------
                {"dxt_snapshot_log", "id", "ID"},
                {"dxt_snapshot_log", "stat_date", "快照日"},
                {"dxt_snapshot_log", "started_at", "开始时间"},
                {"dxt_snapshot_log", "finished_at", "结束时间"},
                {"dxt_snapshot_log", "page_count", "抓取页数"},
                {"dxt_snapshot_log", "item_count", "商品条数"},
                {"dxt_snapshot_log", "brand_count", "品牌数"},
                {"dxt_snapshot_log", "category_count", "分类数"},
                {"dxt_snapshot_log", "total_reported", "上游总数"},
                {"dxt_snapshot_log", "user_commission_factor", "账号佣金系数"},
                {"dxt_snapshot_log", "user_subsidy_factor", "账号补贴系数"},
                {"dxt_snapshot_log", "elapsed_ms", "耗时(ms)"},
                {"dxt_snapshot_log", "status", "状态(ok/fail)"},
                {"dxt_snapshot_log", "message", "备注"},
                // ---------- DXT 店铺→品牌映射 ----------
                {"dxt_shop_brand_map", "id", "ID"},
                {"dxt_shop_brand_map", "stat_date", "快照日"},
                {"dxt_shop_brand_map", "shop_id", "店铺ID(shop表)"},
                {"dxt_shop_brand_map", "shop_name", "店铺名"},
                {"dxt_shop_brand_map", "brand_id", "品牌ID"},
                {"dxt_shop_brand_map", "brand_name", "品牌名"},
                {"dxt_shop_brand_map", "manual_brand", "人工品牌"},
                {"dxt_shop_brand_map", "brand_agree", "品牌字面一致(1/0)"},
                {"dxt_shop_brand_map", "brand_item_count", "品牌商品数"},
                {"dxt_shop_brand_map", "match_total", "匹配商品总数"},
                {"dxt_shop_brand_map", "match_ratio", "匹配占比"},
                {"dxt_shop_brand_map", "updated_at", "更新时间"},
        };
        for (String[] r : rows) {
            jdbc.update("INSERT INTO export_column_label (table_name, column_name, label) VALUES (?,?,?) " +
                    "ON CONFLICT(table_name, column_name) DO NOTHING", r[0], r[1], r[2]);
        }
    }

    /** 权限控制表：记录所有表，默认无更新/删除权限（is_delete / id_update 默认 0） */
    private void seedCtrlTable() {        jdbc.execute("CREATE TABLE IF NOT EXISTS ctrl_table (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "table_name TEXT, " +
                "is_delete INTEGER DEFAULT 0, " +
                "id_update INTEGER DEFAULT 0)");
        java.util.List<String> tables = jdbc.query(
                "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' AND name != 'ctrl_table' ORDER BY name",
                (rs, i) -> rs.getString(1));
        for (String t : tables) {
            Integer c = jdbc.queryForObject("SELECT COUNT(*) FROM ctrl_table WHERE table_name = ?", Integer.class, t);
            if (c == null || c == 0) {
                jdbc.update("INSERT INTO ctrl_table (table_name, is_delete, id_update) VALUES (?, 0, 0)", t);
            }
        }
    }

    /** 首次启动写入默认跟单状态；老库补写「商城下单」/「商城跟单失败」。 */
    private void seedStatus() {
        Integer c = jdbc.queryForObject("SELECT COUNT(*) FROM lcms_status", Integer.class);
        if (c != null && c == 0) {
            jdbc.update("INSERT INTO lcms_status (name) VALUES ('已跟单')");
            jdbc.update("INSERT INTO lcms_status (name) VALUES ('直下商品')");
            jdbc.update("INSERT INTO lcms_status (name) VALUES ('被退款')");
        }
        ensureStatus("商城下单");
        // 「商城跟单失败」历史订单用的是 id=5；若被误删，按固定 id 补回，保证老单能对上状态名
        ensureStatusWithId(5, "商城跟单失败");
    }

    /** 幂等补一种状态（老库升级用） */
    private void ensureStatus(String name) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM lcms_status WHERE name = ?", Integer.class, name);
        if (n == null || n == 0) {
            jdbc.update("INSERT INTO lcms_status (name) VALUES (?)", name);
        }
    }

    /** 幂等补状态；id 未被占用时用固定 id，保证历史订单的 status 仍能关联到名称 */
    private void ensureStatusWithId(long id, String name) {
        Integer byName = jdbc.queryForObject("SELECT COUNT(*) FROM lcms_status WHERE name = ?", Integer.class, name);
        if (byName != null && byName > 0) {
            return;
        }
        Integer byId = jdbc.queryForObject("SELECT COUNT(*) FROM lcms_status WHERE id = ?", Integer.class, id);
        if (byId == null || byId == 0) {
            jdbc.update("INSERT INTO lcms_status (id, name) VALUES (?, ?)", id, name);
        } else {
            jdbc.update("INSERT INTO lcms_status (name) VALUES (?)", name);
        }
    }

    /**
     * 跟单时间配置种子：只在 config_key 不存在时插入（INSERT OR IGNORE），
     * 绝不覆盖用户手工改过的 hours。
     */
    private void seedFollowerDelay(String key, String name, int hours) {
        jdbc.update("INSERT OR IGNORE INTO lcms_follower_delay " +
                        "(config_key, config_name, hours, created_at, updated_at) " +
                        "VALUES (?, ?, ?, datetime('now','localtime'), datetime('now','localtime'))",
                key, name, hours);
    }

    /**
     * 地址按钮配置种子：只在 code 不存在时插入（INSERT OR IGNORE），绝不覆盖用户改过的配置。
     * rule 是各类按钮各自结构的 JSON；enabled 默认启用。
     */
    private void seedAddrSlot(String code, String label, int sortNo, String rule) {
        jdbc.update("INSERT OR IGNORE INTO lcms_addr_slot " +
                        "(code, label, sort_no, enabled, kind, rule, created_at, updated_at) " +
                        "VALUES (?, ?, ?, 1, 'random', ?, datetime('now','localtime'), datetime('now','localtime'))",
                code, label, sortNo, rule);
    }
}
