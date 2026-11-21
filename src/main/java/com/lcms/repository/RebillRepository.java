package com.lcms.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 改单（删除-重报）数据访问：账号查询、订单/报单记录查询、备份表搬移与还原。
 * 备份表 lcms_order_delete / order_record_delete 故意没有唯一索引，允许同一单被多次删除。
 */
@Repository
public class RebillRepository {

    /**
     * 改单备份/还原的订单列清单。
     * 注意：必须与 lcms_order / lcms_order_delete 的实际列保持同步，
     * 否则「撤销改单 / 60 分钟超时自动还原」时这些列的值会丢成 NULL。
     */
    private static final String ORDER_COLS = "account_id, order_no, status, follow_system, product, express_no, express_time, " +
            "express_address, no_express_reason, no_express_time, address_changed, no_change_address_reason, address_change_result, picked_up, express_status, " +
            "arrived, pickup_code, arrived_remark, arrived_image, arrived_check_time, follower, order_time, payer, pay_amount, rebate_amount, rebate_rate, scan_express_no, is_refunded, " +
            "address_change_time, refund_requested_at, refund_remark, order_address, scan_image, scan_express_no_time, arrived_time, addr_codes";

    private static final String RECORD_COLS = "market, orderId, accountId, shopName, productName, productImg, " +
            "shareLink, payAmount, commissionRate, commission, quantity, statusCode, statusText, bindStatus, " +
            "riskType, afterSalesStatus, settleStatus, settleTime, settleAmount, refundTime, refundAmount, " +
            "isRefunded, refundDetected, refundDetectedAt, orderCreateTime, reportTime, selfRemark, createdAt, updatedAt";

    private final JdbcTemplate jdbc;

    public RebillRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 按账号编号 / 手机号 / 抖音号 / 使用人 模糊查账号 */
    public List<Map<String, Object>> findAccounts(String q) {
        String like = "%" + (q == null ? "" : q.trim()) + "%";
        return jdbc.query(
                "SELECT id, IFNULL(account_no,'') AS accountNo, IFNULL(user,'') AS user, IFNULL(phone,'') AS phone, " +
                        "IFNULL(douyin_no,'') AS douyinNo, IFNULL(available,'') AS available " +
                        "FROM lcms_account WHERE IFNULL(account_no,'') LIKE ? OR IFNULL(phone,'') LIKE ? " +
                        "OR IFNULL(douyin_no,'') LIKE ? OR IFNULL(user,'') LIKE ? ORDER BY id DESC LIMIT 50",
                (rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", rs.getLong("id"));
                    m.put("accountNo", rs.getString("accountNo"));
                    m.put("user", rs.getString("user"));
                    m.put("phone", rs.getString("phone"));
                    m.put("douyinNo", rs.getString("douyinNo"));
                    m.put("available", rs.getString("available"));
                    return m;
                }, like, like, like, like);
    }

    public Map<String, Object> findAccount(Long id) {
        List<Map<String, Object>> list = jdbc.query("SELECT * FROM lcms_account WHERE id = ?", (rs, i) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", rs.getLong("id"));
            m.put("accountNo", rs.getString("account_no"));
            m.put("user", rs.getString("user"));
            m.put("phone", rs.getString("phone"));
            m.put("douyinNo", rs.getString("douyin_no"));
            m.put("email", rs.getString("email"));
            m.put("verifyLink", rs.getString("verify_link"));
            m.put("password", rs.getString("password"));
            m.put("loginMethod", rs.getString("login_method"));
            m.put("available", rs.getString("available"));
            m.put("unavailableReason", rs.getString("unavailable_reason"));
            return m;
        }, id);
        return list.isEmpty() ? null : list.get(0);
    }

    /** 该账号已提交的订单（lcms_order + 状态名） */
    public List<Map<String, Object>> listOrders(Long accountId) {
        return jdbc.query(
                "SELECT o.id, o.order_no, IFNULL(s.name,'') AS status, IFNULL(o.product,'') AS product, " +
                        "IFNULL(o.follow_system,'') AS followSystem, IFNULL(o.express_no,'') AS expressNo, " +
                        "IFNULL(o.order_time,'') AS orderTime, IFNULL(o.payer,'') AS payer " +
                        "FROM lcms_order o LEFT JOIN lcms_status s ON s.id = o.status " +
                        "WHERE o.account_id = ? ORDER BY o.id",
                (rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", rs.getLong("id"));
                    m.put("orderNo", rs.getString("order_no"));
                    m.put("status", rs.getString("status"));
                    m.put("product", rs.getString("product"));
                    m.put("followSystem", rs.getString("followSystem"));
                    m.put("expressNo", rs.getString("expressNo"));
                    m.put("orderTime", rs.getString("orderTime"));
                    m.put("payer", rs.getString("payer"));
                    return m;
                }, accountId);
    }

    /** 该账号已提交的报单记录（order_record） */
    public List<Map<String, Object>> listRecords(Long accountId) {
        return jdbc.query(
                "SELECT id, IFNULL(market,'') AS market, IFNULL(orderId,'') AS orderId, " +
                        "IFNULL(shopName,'') AS shopName, IFNULL(productName,'') AS productName, " +
                        "IFNULL(commission,'') AS commission, IFNULL(statusText,'') AS statusText, " +
                        "IFNULL(reportTime,'') AS reportTime FROM order_record WHERE accountId = ? ORDER BY id",
                (rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", rs.getLong("id"));
                    m.put("market", rs.getString("market"));
                    m.put("orderId", rs.getString("orderId"));
                    m.put("shopName", rs.getString("shopName"));
                    m.put("productName", rs.getString("productName"));
                    m.put("commission", rs.getString("commission"));
                    m.put("statusText", rs.getString("statusText"));
                    m.put("reportTime", rs.getString("reportTime"));
                    return m;
                }, accountId);
    }

    public int countOrders(Long accountId) {
        Integer c = jdbc.queryForObject("SELECT COUNT(*) FROM lcms_order WHERE account_id = ?", Integer.class, accountId);
        return c == null ? 0 : c;
    }

    public int countRecords(Long accountId) {
        Integer c = jdbc.queryForObject("SELECT COUNT(*) FROM order_record WHERE accountId = ?", Integer.class, accountId);
        return c == null ? 0 : c;
    }

    /** 把该账号的订单搬进备份表（返回搬移行数） */
    public int backupOrders(Long accountId, String deletedAt) {
        return jdbc.update("INSERT INTO lcms_order_delete (order_id, " + ORDER_COLS + ", deleted_at) " +
                "SELECT id, " + ORDER_COLS + ", ? FROM lcms_order WHERE account_id = ?", deletedAt, accountId);
    }

    public int backupRecords(Long accountId, String deletedAt) {
        return jdbc.update("INSERT INTO order_record_delete (record_id, " + RECORD_COLS + ", deleted_at) " +
                "SELECT id, " + RECORD_COLS + ", ? FROM order_record WHERE accountId = ?", deletedAt, accountId);
    }

    public int deleteOrders(Long accountId) {
        return jdbc.update("DELETE FROM lcms_order WHERE account_id = ?", accountId);
    }

    public int deleteRecords(Long accountId) {
        return jdbc.update("DELETE FROM order_record WHERE accountId = ?", accountId);
    }

    /** 从备份表还原订单（订单号已被占用则跳过） */
    public int restoreOrders(String deletedAt) {
        return jdbc.update("INSERT INTO lcms_order (" + ORDER_COLS + ") SELECT " + ORDER_COLS +
                " FROM lcms_order_delete b WHERE b.deleted_at = ? " +
                "AND NOT EXISTS (SELECT 1 FROM lcms_order o WHERE o.order_no = b.order_no)", deletedAt);
    }

    /** 从备份表还原报单记录（(market, orderId) 已被占用则跳过） */
    public int restoreRecords(String deletedAt) {
        return jdbc.update("INSERT INTO order_record (" + RECORD_COLS + ") SELECT " + RECORD_COLS +
                " FROM order_record_delete b WHERE b.deleted_at = ? " +
                "AND NOT EXISTS (SELECT 1 FROM order_record r WHERE r.market = b.market AND r.orderId = b.orderId)",
                deletedAt);
    }

    public int countBackupOrders(String deletedAt) {
        Integer c = jdbc.queryForObject("SELECT COUNT(*) FROM lcms_order_delete WHERE deleted_at = ?", Integer.class, deletedAt);
        return c == null ? 0 : c;
    }

    public int countBackupRecords(String deletedAt) {
        Integer c = jdbc.queryForObject("SELECT COUNT(*) FROM order_record_delete WHERE deleted_at = ?", Integer.class, deletedAt);
        return c == null ? 0 : c;
    }

    /**
     * 本次改单备份的那批订单（给「＋ 用原订单填入」和重报时回填地址/下单时间用）。
     *
     * <p>注意：不能用 {@code xxx AS camelCase} 别名（{@code ColumnMapRowMapper} 会把列名转小写），
     * 这里显式拼 map，保证调用方拿到驼峰键。
     */
    public List<Map<String, Object>> listBackupOrders(String deletedAt) {
        return jdbc.query(
                "SELECT order_no, status, product, follow_system, pay_amount, order_address, addr_codes, order_time " +
                        "FROM lcms_order_delete WHERE deleted_at = ? ORDER BY id",
                (rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("orderNo", rs.getString("order_no"));
                    m.put("status", rs.getString("status"));
                    m.put("product", rs.getString("product"));
                    m.put("followSystem", rs.getString("follow_system"));
                    m.put("payAmount", rs.getString("pay_amount"));
                    m.put("orderAddress", rs.getString("order_address"));
                    m.put("addrCodes", rs.getString("addr_codes"));
                    m.put("orderTime", rs.getString("order_time"));
                    return m;
                }, deletedAt);
    }
}
