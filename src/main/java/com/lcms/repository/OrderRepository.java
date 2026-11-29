package com.lcms.repository;

import com.lcms.model.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 订单表读写（JdbcTemplate）。填写订单号入库时自动写入下单时间。
 */
@Repository
public class OrderRepository {

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final JdbcTemplate jdbc;

    /** 订单查询基句：status 存 lcms_status.id，联表取状态名 */
    private static final String SELECT_BASE =
            "SELECT o.*, s.name AS status_name FROM lcms_order o LEFT JOIN lcms_status s ON s.id = o.status";

    private static final RowMapper<Order> MAPPER = (rs, i) -> {
        Order o = new Order();
        o.setId(rs.getLong("id"));
        long acc = rs.getLong("account_id");
        o.setAccountId(rs.wasNull() ? null : acc);
        o.setOrderNo(rs.getString("order_no"));
        int sid = rs.getInt("status");
        o.setStatusId(rs.wasNull() ? null : sid);
        o.setStatus(rs.getString("status_name"));
        o.setFollowSystem(rs.getString("follow_system"));
        o.setProduct(rs.getString("product"));
        o.setExpressNo(rs.getString("express_no"));
        o.setExpressAddress(rs.getString("express_address"));
        o.setAddressChanged(rs.getString("address_changed"));
        o.setAddressChangeResult(rs.getString("address_change_result"));
        o.setNoChangeAddressReason(rs.getString("no_change_address_reason"));
        o.setPickedUp(rs.getString("picked_up"));
        o.setExpressStatus(rs.getString("express_status"));
        o.setArrived(rs.getString("arrived"));
        o.setPickupCode(rs.getString("pickup_code"));
        o.setArrivedRemark(rs.getString("arrived_remark"));
        o.setArrivedImage(rs.getString("arrived_image"));
        o.setArrivedCheckTime(rs.getString("arrived_check_time"));
        o.setFollower(rs.getString("follower"));
        o.setOrderTime(rs.getString("order_time"));
        o.setPayer(rs.getString("payer"));
        o.setPayAmount(rs.getString("pay_amount"));
        o.setRebateAmount(rs.getString("rebate_amount"));
        o.setRebateRate(rs.getString("rebate_rate"));
        o.setScanExpressNo(rs.getString("scan_express_no"));
        o.setScanExpressNoTime(rs.getString("scan_express_no_time"));
        o.setScanImage(rs.getString("scan_image"));
        int ir = rs.getInt("is_refunded");
        o.setIsRefunded(rs.wasNull() ? null : ir);
        o.setRefundRequestedAt(rs.getString("refund_requested_at"));
        o.setRefundRemark(rs.getString("refund_remark"));
        o.setOrderAddress(rs.getString("order_address"));
        o.setAddrCodes(rs.getString("addr_codes"));
        o.setNoExpressReason(rs.getString("no_express_reason"));
        o.setExpressTime(rs.getString("express_time"));
        o.setNoExpressTime(rs.getString("no_express_time"));
        return o;
    };

    public OrderRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<Order> findAll(String keyword, Integer statusId, Long accountId) {
        StringBuilder sql = new StringBuilder(SELECT_BASE).append(" WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (keyword != null && !keyword.isBlank()) {
            String like = "%" + keyword.trim() + "%";
            sql.append(" AND (order_no LIKE ? OR express_no LIKE ? OR follower LIKE ? OR payer LIKE ?)");
            args.add(like);
            args.add(like);
            args.add(like);
            args.add(like);
        }
        if (statusId != null) {
            sql.append(" AND o.status = ?");
            args.add(statusId);
        }
        if (accountId != null) {
            sql.append(" AND o.account_id = ?");
            args.add(accountId);
        }
        sql.append(" ORDER BY o.id DESC");
        return jdbc.query(sql.toString(), MAPPER, args.toArray());
    }

    public Order findById(Long id) {
        List<Order> list = jdbc.query(SELECT_BASE + " WHERE o.id = ?", MAPPER, id);
        return list.isEmpty() ? null : list.get(0);
    }

    public int insert(Order o) {
        String orderTime = o.getOrderTime();
        if ((orderTime == null || orderTime.isBlank()) && o.getOrderNo() != null && !o.getOrderNo().isBlank()) {
            orderTime = LocalDateTime.now().format(FMT);
        }
        return jdbc.update(
                "INSERT INTO lcms_order (account_id, order_no, status, follow_system, product, express_no, express_time, " +
                        "express_address, address_changed, no_change_address_reason, address_change_result, picked_up, express_status, " +
                        "no_express_reason, no_express_time, " +
                        "arrived, pickup_code, arrived_remark, arrived_image, arrived_check_time, follower, order_time, payer, " +
                        "pay_amount, rebate_amount, rebate_rate, scan_express_no, is_refunded, refund_requested_at, order_address, addr_codes) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                o.getAccountId(), o.getOrderNo(), o.getStatusId(), o.getFollowSystem(), o.getProduct(),
                o.getExpressNo(), o.getExpressTime(), o.getExpressAddress(), o.getAddressChanged(),
                o.getNoChangeAddressReason(), o.getAddressChangeResult(), o.getPickedUp(), o.getExpressStatus(),
                o.getNoExpressReason(), o.getNoExpressTime(),
                o.getArrived(), o.getPickupCode(), o.getArrivedRemark(), o.getArrivedImage(), o.getArrivedCheckTime(),
                o.getFollower(), orderTime, o.getPayer(), o.getPayAmount(), o.getRebateAmount(), o.getRebateRate(),
                o.getScanExpressNo(), o.getIsRefunded(), o.getRefundRequestedAt(), o.getOrderAddress(), o.getAddrCodes());
    }

    public int update(Order o) {
        return jdbc.update(
                "UPDATE lcms_order SET account_id=?, order_no=?, status=?, follow_system=?, product=?, " +
                        "express_no=?, express_time=?, express_address=?, address_changed=?, no_change_address_reason=?, " +
                        "address_change_result=?, picked_up=?, express_status=?, no_express_reason=?, no_express_time=?, " +
                        "arrived=?, pickup_code=?, arrived_remark=?, arrived_image=?, arrived_check_time=?, follower=?, " +
                        "order_time=?, payer=?, pay_amount=?, rebate_amount=?, rebate_rate=?, scan_express_no=?, is_refunded=?, " +
                        "refund_requested_at=? WHERE id=?",
                o.getAccountId(), o.getOrderNo(), o.getStatusId(), o.getFollowSystem(), o.getProduct(),
                o.getExpressNo(), o.getExpressTime(), o.getExpressAddress(), o.getAddressChanged(),
                o.getNoChangeAddressReason(), o.getAddressChangeResult(), o.getPickedUp(), o.getExpressStatus(),
                o.getNoExpressReason(), o.getNoExpressTime(),
                o.getArrived(), o.getPickupCode(), o.getArrivedRemark(), o.getArrivedImage(), o.getArrivedCheckTime(),
                o.getFollower(), o.getOrderTime(), o.getPayer(), o.getPayAmount(), o.getRebateAmount(), o.getRebateRate(),
                o.getScanExpressNo(), o.getIsRefunded(), o.getRefundRequestedAt(), o.getId());    }

    public int delete(Long id) {
        return jdbc.update("DELETE FROM lcms_order WHERE id = ?", id);
    }

    public int count() {
        Integer c = jdbc.queryForObject("SELECT COUNT(*) FROM lcms_order", Integer.class);
        return c == null ? 0 : c;
    }

    /** 按状态名统计（LEFT JOIN 保证 0 单的状态也在结果里） */
    public Map<String, Integer> countByStatus() {
        return jdbc.query(
                "SELECT s.name AS name, COUNT(o.id) AS c FROM lcms_status s " +
                        "LEFT JOIN lcms_order o ON o.status = s.id GROUP BY s.id ORDER BY s.id",
                rs -> {
                    Map<String, Integer> m = new java.util.LinkedHashMap<>();
                    while (rs.next()) {
                        m.put(rs.getString("name"), rs.getInt("c"));
                    }
                    return m;
                });
    }

    public int countToday() {
        String today = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd"));
        Integer c = jdbc.queryForObject(
                "SELECT COUNT(*) FROM lcms_order WHERE order_time LIKE ?", Integer.class, today + "%");
        return c == null ? 0 : c;
    }

    /** 订单号是否已存在（取号保存前去重） */
    public boolean existsByOrderNo(String orderNo) {
        Integer c = jdbc.queryForObject(
                "SELECT COUNT(*) FROM lcms_order WHERE order_no = ?", Integer.class, orderNo);
        return c != null && c > 0;
    }

    /** 按账号查订单（取号页回显） */
    public List<Order> findByAccountId(Long accountId) {
        return jdbc.query(SELECT_BASE + " WHERE o.account_id = ? ORDER BY o.id DESC", MAPPER, accountId);
    }

    /** 删除某账号的全部订单（修改后重存时先清空旧单） */
    public int deleteByAccountId(Long accountId) {
        return jdbc.update("DELETE FROM lcms_order WHERE account_id = ?", accountId);
    }

    /**
     * 按快递单号查「其他订单」的归属（同号重复提醒用；<b>只读</b>，不影响任何业务）。
     * <p>返回每行：{@code orderId / orderNo / accountId / accountNo / room}。</p>
     */
    public List<Map<String, Object>> findExpressHits(String expressNo, Long excludeOrderId) {
        if (expressNo == null || expressNo.isBlank()) {
            return new ArrayList<>();
        }
        String sql = "SELECT o.id AS orderId, o.order_no AS orderNo, o.account_id AS accountId, " +
                "IFNULL(a.account_no, '') AS accountNo, IFNULL(a.user, '') AS room " +
                "FROM lcms_order o LEFT JOIN lcms_account a ON a.id = o.account_id " +
                "WHERE TRIM(o.express_no) = ?";
        if (excludeOrderId == null) {
            return jdbc.queryForList(sql + " ORDER BY o.id DESC", expressNo.trim());
        }
        return jdbc.queryForList(sql + " AND o.id <> ? ORDER BY o.id DESC", expressNo.trim(), excludeOrderId);
    }

    /**
     * 批量取本账号指定单号的下单时间（order_no → order_time）。
     * <p>修改重存时必须把它带回给 {@code insert()}，否则下单时间会被刷成“现在”，
     * 导致跟单页的“超过 N 小时判失败 / 只回查 N 小时内”逻辑全部错位。</p>
     */
    public Map<String, String> findOrderTimes(Long accountId, List<String> orderNos) {
        Map<String, String> map = new HashMap<>();
        if (accountId == null || orderNos == null || orderNos.isEmpty()) {
            return map;
        }
        String in = String.join(",", java.util.Collections.nCopies(orderNos.size(), "?"));
        Object[] args = new Object[orderNos.size() + 1];
        args[0] = accountId;
        for (int i = 0; i < orderNos.size(); i++) {
            args[i + 1] = orderNos.get(i);
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT order_no, order_time FROM lcms_order WHERE account_id = ? AND order_no IN (" + in + ")", args);
        for (Map<String, Object> r : rows) {
            Object no = r.get("order_no");
            Object t = r.get("order_time");
            if (no != null) {
                map.put(String.valueOf(no), t == null ? null : String.valueOf(t));
            }
        }
        return map;
    }

    /**
     * 删除本账号的指定单号（修改重存用）。
     * <p>调用前必须先 {@code RebillRepository.backupOrders()} 备份到 {@code lcms_order_delete}，
     * 否则就是裸删。</p>
     */
    public int deleteByOrderNos(Long accountId, List<String> orderNos) {
        if (accountId == null || orderNos == null || orderNos.isEmpty()) {
            return 0;
        }
        String in = String.join(",", java.util.Collections.nCopies(orderNos.size(), "?"));
        Object[] args = new Object[orderNos.size() + 1];
        args[0] = accountId;
        for (int i = 0; i < orderNos.size(); i++) {
            args[i + 1] = orderNos.get(i);
        }
        return jdbc.update("DELETE FROM lcms_order WHERE account_id = ? AND order_no IN (" + in + ")", args);
    }

    /** 订单号所属账号（订单不存在返回 null）；用于“绝不覆盖其他账号订单”的校验 */
    public Long findAccountIdByOrderNo(String orderNo) {
        List<Long> list = jdbc.query("SELECT account_id FROM lcms_order WHERE order_no = ? LIMIT 1",
                (rs, i) -> {
                    long v = rs.getLong(1);
                    return rs.wasNull() ? null : v;
                }, orderNo);
        return list.isEmpty() ? null : list.get(0);
    }

    // ==================== 跟单员页面（按下单员房间号 + 状态 + 待办条件） ====================

    private static final String FOLLOWER_SELECT =
            "SELECT o.id, o.order_no, o.status, s.name AS status_name, o.follow_system, o.product, " +
                    "o.express_no, o.express_address, o.no_express_reason, o.address_changed, o.no_change_address_reason, o.address_change_result, " +
                    "o.picked_up, o.express_status, o.arrived, o.pickup_code, o.arrived_remark, o.arrived_image, o.arrived_check_time, " +
                    "o.follower, o.order_time, o.payer, " +
                    "o.rebate_amount, o.rebate_rate, o.is_refunded, o.refund_requested_at, o.refund_remark, " +
                    "(SELECT r.refundDetected FROM order_record r WHERE r.orderId = o.order_no LIMIT 1) AS refund_detected, " +
                    "(SELECT COUNT(*) FROM lcms_order_express_history h WHERE h.order_id = o.id) AS express_history_count, " +
                    "a.id AS account_id, a.user AS room, a.douyin_no, a.account_no, " +
                    "a.phone, a.email, a.verify_link, a.password, a.login_method, a.take_address " +
                    "FROM lcms_order o " +
                    "JOIN lcms_account a ON a.id = o.account_id " +
                    "LEFT JOIN lcms_status s ON s.id = o.status ";

    /** 跟单员待办数量：指定下单员房间 + 状态名称（TRIM 比较）+ 待办条件 */
    public int countFollowerPending(List<String> rooms, List<String> statusNames, String pendingCond) {
        if (rooms == null || rooms.isEmpty() || statusNames == null || statusNames.isEmpty()) {
            return 0;
        }
        String sql = "SELECT COUNT(*) FROM lcms_order o " +
                "JOIN lcms_account a ON a.id = o.account_id " +
                "JOIN lcms_status s ON s.id = o.status " +
                "WHERE a.user IN (" + placeholders(rooms.size()) + ") " +
                "AND TRIM(s.name) IN (" + placeholders(statusNames.size()) + ") AND (" + pendingCond + ")";
        List<Object> args = new ArrayList<>(rooms);
        args.addAll(statusNames);
        Integer c = jdbc.queryForObject(sql, Integer.class, args.toArray());
        return c == null ? 0 : c;
    }

    /**
     * 跟单员待办列表（带账号信息）：**按下单员房间 + 下单时间升序**（时间更早的排在前面），
     * 下单时间缺失/无法解析的排最后，再按 id 升序保证顺序稳定。
     */
    public List<Map<String, Object>> listFollowerPending(List<String> rooms, List<String> statusNames, String pendingCond) {
        if (rooms == null || rooms.isEmpty() || statusNames == null || statusNames.isEmpty()) {
            return new ArrayList<>();
        }
        String sql = FOLLOWER_SELECT +
                "WHERE a.user IN (" + placeholders(rooms.size()) + ") " +
                "AND TRIM(s.name) IN (" + placeholders(statusNames.size()) + ") AND (" + pendingCond + ") " +
                "ORDER BY a.user ASC, " +
                "(datetime(o.order_time) IS NULL) ASC, " +
                "datetime(o.order_time) ASC, o.id ASC";
        List<Object> args = new ArrayList<>(rooms);
        args.addAll(statusNames);
        return jdbc.queryForList(sql, args.toArray());
    }

    /** 跟单员填「是否已退款」：动 is_refunded / refund_remark / follower，不碰 status */
    public int updateRefund(Long id, Integer isRefunded, String remark, String follower) {
        return jdbc.update("UPDATE lcms_order SET is_refunded=?, refund_remark=?, follower=? WHERE id=?",
                isRefunded, remark, follower, id);
    }

    /** 退款反查：只改 status（不动其它字段） */
    public int updateStatusId(Long id, Integer statusId) {
        return jdbc.update("UPDATE lcms_order SET status=? WHERE id=?", statusId, id);
    }

    /** 跟单员人工申请退款：status 改为「被退款」+ 审计时间 + 备注（不动 is_refunded 与快递字段） */
    public int requestRefund(Long id, Integer refundStatusId, String requestedAt, String remark, String follower) {
        return jdbc.update(
                "UPDATE lcms_order SET status=?, refund_requested_at=?, refund_remark=?, follower=? WHERE id=?",
                refundStatusId, requestedAt, remark, follower, id);
    }

    /** 撤销人工退款申请：恢复原状态 + 清空审计时间与备注 */
    public int cancelRefund(Long id, Integer restoreStatusId, String follower) {
        return jdbc.update(
                "UPDATE lcms_order SET status=?, refund_requested_at=NULL, refund_remark=NULL, follower=? WHERE id=?",
                restoreStatusId, follower, id);
    }

    /**
     * Tab①「无需退款」流转：status 改为「直下商品」，is_refunded 置 0（不退款），
     * 清空 refund_requested_at（流转后不允许再撤销），写入退款备注。
     * <b>不动 follow_system</b>：商城跟单失败类本来就是空；原来是已跟单的会保留原平台值。
     */
    public int refundToDirect(Long id, Integer directStatusId, String remark, String follower) {
        return jdbc.update(
                "UPDATE lcms_order SET status=?, is_refunded=0, refund_requested_at=NULL, refund_remark=?, follower=? WHERE id=?",
                directStatusId, remark, follower, id);
    }

    /** 该订单是否由系统退款反查发现（order_record.refundDetected=1） */
    public boolean isRefundDetected(String orderNo) {
        if (orderNo == null || orderNo.isBlank()) {
            return false;
        }
        Integer c = jdbc.queryForObject(
                "SELECT COUNT(*) FROM order_record WHERE orderId = ? AND refundDetected = 1",
                Integer.class, orderNo);
        return c != null && c > 0;
    }

    /**
     * 退款反查候选：状态 = 指定状态名（默认已跟单）、**还没入库**（`scan_express_no` 为空；
     * `express_no` 可有可无，关键是未扫码入库）、下单时间落在
     * (fromHours, toHours] 小时内（fromHours&lt;=0 表示不设下限）。
     * 不看 `arrived` 到货状态；只要未入库且仍在已跟单，就参与反查。
     * 下单时间优先用平台的 orderCreateTime，其次 lcms_order.order_time，再次报单时间；
     * 三个时间都解析不出 → 不参与反查。
     *
     * <p><b>{@code toHours = Integer.MAX_VALUE} 表示不设上限</b>：此时**不拼**时间下限条件。
     * 旧实现会拼出 {@code datetime('now','localtime','-2147483647 hours')}，SQLite 算出来是
     * <b>NULL</b>，导致整个条件变成 NULL，这条分支一条都查不到（「10 天后每 4 小时查」实际从未生效）。
     */
    public List<Map<String, Object>> findForRefundCheck(String statusName, int fromHours, int toHours) {
        boolean hasUpper = toHours > 0 && toHours < Integer.MAX_VALUE;
        StringBuilder sql = new StringBuilder(
                "SELECT DISTINCT o.id AS orderId, o.order_no AS orderNo, o.follow_system AS market " +
                "FROM lcms_order o " +
                "JOIN lcms_status s ON s.id = o.status " +
                "LEFT JOIN order_record r ON r.orderId = o.order_no " +
                "WHERE TRIM(s.name) = ? " +
                "AND (o.scan_express_no IS NULL OR TRIM(o.scan_express_no) = '') ");
        List<Object> args = new ArrayList<>();
        args.add(statusName);
        if (hasUpper) {
            sql.append("AND ").append(ORDER_TS_EXPR).append(" >= datetime('now', 'localtime', ?) ");
            args.add("-" + toHours + " hours");
        }
        if (fromHours > 0) {
            sql.append("AND ").append(ORDER_TS_EXPR).append(" < datetime('now', 'localtime', ?) ");
            args.add("-" + fromHours + " hours");
        }
        sql.append("ORDER BY o.id ASC");
        return jdbc.queryForList(sql.toString(), args.toArray());
    }

    /** 下单时间表达式：order_record.orderCreateTime → lcms_order.order_time → order_record.reportTime */
    private static final String ORDER_TS_EXPR =
            "COALESCE(NULLIF(datetime(r.orderCreateTime), ''), NULLIF(datetime(o.order_time), ''), " +
            "NULLIF(datetime(r.reportTime), ''))";

    // ==================== 商城下单（跟单失败后回查） ====================

    /** 指定状态下、下单时间在 toHours 小时内的订单（商城下单回查用） */
    public List<Map<String, Object>> findPendingByStatus(String statusName, int toHours) {
        return jdbc.queryForList(
                "SELECT o.id AS orderId, o.order_no AS orderNo, o.account_id AS accountId " +
                        "FROM lcms_order o " +
                        "JOIN lcms_status s ON s.id = o.status " +
                        "WHERE TRIM(s.name) = ? " +
                        "AND datetime(o.order_time) >= datetime('now', 'localtime', ?) " +
                        "ORDER BY o.id ASC",
                statusName, "-" + toHours + " hours");
    }

    /** 指定状态下、下单时间超过 hours 小时仍未流转的订单 → 改成 failStatusId（返回行数） */
    public int expirePendingByStatus(String statusName, Integer failStatusId, int hours) {
        return jdbc.update(
                "UPDATE lcms_order SET status = ? WHERE id IN (" +
                        "SELECT o.id FROM lcms_order o JOIN lcms_status s ON s.id = o.status " +
                        "WHERE TRIM(s.name) = ? AND datetime(o.order_time) < datetime('now', 'localtime', ?))",
                failStatusId, statusName, "-" + hours + " hours");
    }

    /** 回查命中跟单：改状态 + 补跟单系统/产品/金额（不动下单时间与账号） */
    public int markFollowed(Long id, Integer statusId, String followSystem, String product,
                            String payAmount, String rebateAmount, String rebateRate) {
        return jdbc.update(
                "UPDATE lcms_order SET status=?, follow_system=?, product=?, pay_amount=?, " +
                        "rebate_amount=?, rebate_rate=? WHERE id=?",
                statusId, followSystem, product, payAmount, rebateAmount, rebateRate, id);
    }

    /** 跟单员填快递单号：写 express_no / express_time / express_address 与 follower，不碰 status */
    public int updateExpressNo(Long id, String expressNo, String expressAddress, String follower) {
        String now = LocalDateTime.now().format(FMT);
        return jdbc.update("UPDATE lcms_order SET express_no=?, express_time=?, express_address=?, follower=? WHERE id=?",
                expressNo, now, expressAddress, follower, id);
    }

    /**
     * 修改快递单号（客服填错 / 商家换单）——**只改单号，其它字段一律不动**。
     *
     * <p>历史版本会重置 {@code express_time} 并清空 {@code arrived / pickup_code / arrived_check_time}，
     * 导致：① 单据立刻从「需要跟踪」消失 24 小时；② 改号前已确认的到货状态/未到货时间被抹掉。
     * 现在只更新 {@code express_no}（+ 操作人 {@code follower}），单据**留在原 Tab**、状态原样保留。
     */
    public int changeExpressNo(Long id, String expressNo, String follower) {
        return jdbc.update(
                "UPDATE lcms_order SET express_no=?, follower=? WHERE id=?",
                expressNo, follower, id);
    }

    /** 记一条历史快递单号（改号前 → 改号后） */
    public int insertExpressHistory(Long orderId, String oldNo, String newNo, String reason, String follower) {
        String now = LocalDateTime.now().format(FMT);
        return jdbc.update(
                "INSERT INTO lcms_order_express_history (order_id, old_no, new_no, reason, follower, created_at) " +
                        "VALUES (?, ?, ?, ?, ?, ?)",
                orderId, oldNo, newNo, reason, follower, now);
    }

    /** 某个订单的历史快递单号（新的在前） */
    public List<Map<String, Object>> listExpressHistory(Long orderId) {
        return jdbc.queryForList(
                "SELECT old_no, new_no, reason, follower, created_at FROM lcms_order_express_history " +
                        "WHERE order_id = ? ORDER BY id DESC", orderId);
    }

    /** 跟单员填「没有快递单号的原因」，并写入填写时间（作为再次进入需改地址的计时基准） */
    public int updateNoExpressReason(Long id, String reason, String follower) {
        String now = LocalDateTime.now().format(FMT);
        return jdbc.update("UPDATE lcms_order SET no_express_reason=?, no_express_time=?, follower=? WHERE id=?",
                reason, now, follower, id);
    }

    /** 跟单员填「是否改地址」+ 改地址处理方式 + 未改地址原因 */
    public int updateAddressChanged(Long id, String addressChanged, String addressChangeResult, String noChangeAddressReason, String follower) {
        return jdbc.update("UPDATE lcms_order SET address_changed=?, address_change_result=?, no_change_address_reason=?, follower=? WHERE id=?",
                addressChanged, addressChangeResult, noChangeAddressReason, follower, id);
    }

    /**
     * 库管修改「到货备注」——**只改 arrived_remark**，不动 arrived / pickup_code / arrived_time / follower。
     * 操作人记在 {@code lcms_order_express_log.follower}，不覆盖跟单员姓名。
     */
    public int updateArrivedRemark(Long id, String remark) {
        return jdbc.update("UPDATE lcms_order SET arrived_remark=? WHERE id=?", remark, id);
    }

    /** 到货备注历史：取 express_log 里「到货备注」流水（新的在前） */
    public List<Map<String, Object>> listArrivedRemarkHistory(Long orderId) {
        return jdbc.queryForList(
                "SELECT value, follower, created_at FROM lcms_order_express_log " +
                        "WHERE order_id = ? AND event_type = '到货备注' ORDER BY id DESC", orderId);
    }

    /**
     * 库管修改「取件码」——**只改 pickup_code**，不动 arrived / arrived_remark / arrived_time / follower。
     * 操作人记在 {@code lcms_order_express_log.follower}。
     */
    public int updatePickupCode(Long id, String code) {
        return jdbc.update("UPDATE lcms_order SET pickup_code=? WHERE id=?", code, id);
    }

    /** 取件码历史：取 express_log 里「取件码」流水（新的在前） */
    public List<Map<String, Object>> listPickupCodeHistory(Long orderId) {
        return jdbc.queryForList(
                "SELECT value, follower, created_at FROM lcms_order_express_log " +
                        "WHERE order_id = ? AND event_type = '取件码' ORDER BY id DESC", orderId);
    }

    /**
     * 库管「需入库」列表：不按下单员过滤，按传入条件筛选。
     * 带出账号编号/使用人/抖音号，便于库管核对。
     */
    public List<Map<String, Object>> listInboundPending(String cond) {
        String sql = "SELECT o.id, o.order_no, o.status, s.name AS status_name, o.product, o.express_no, " +
                "o.express_time, o.arrived_time, " +
                "o.pickup_code, o.arrived, o.arrived_remark, o.arrived_image, o.arrived_check_time, " +
                "o.address_changed, o.address_change_result, o.no_change_address_reason, " +
                "o.follower, o.order_time, o.scan_express_no, o.picked_up, " +
                "(SELECT COUNT(*) FROM lcms_order_express_history h WHERE h.order_id = o.id) AS express_history_count, " +
                "(SELECT COUNT(*) FROM lcms_order_express_log g WHERE g.order_id = o.id AND g.event_type = '到货备注') AS arrived_remark_count, " +
                "(SELECT COUNT(*) FROM lcms_order_express_log g WHERE g.order_id = o.id AND g.event_type = '取件码') AS pickup_code_count, " +
                "a.account_no, a.douyin_no, a.user AS room " +
                "FROM lcms_order o " +
                "LEFT JOIN lcms_status s ON s.id = o.status " +
                "LEFT JOIN lcms_account a ON a.id = o.account_id " +
                "WHERE (" + cond + ") ORDER BY o.id DESC";
        return jdbc.queryForList(sql);
    }

    /**
     * 跟单员填「是否到货」+ 取件码 + 备注 + 图片。
     * arrived=是 → 写取件码/备注/图片，清空 arrived_check_time（不需要再计时），写入 arrived_time=当前时间；
     * arrived=否 → 清空取件码/图片/arrived_time，写 arrived_check_time（由调用方按档位算好，可能是未来时间，
     * 「需要跟踪」条件是 arrived_check_time &lt;= now-8h，所以未来时间就代表延后提醒）。
     */
    public int updateArrived(Long id, String arrived, String pickupCode, String arrivedRemark,
                            String arrivedImage, String arrivedCheckTime, String follower) {
        boolean yes = "是".equals(arrived);
        // 到货时间：只记「最后一次点已到货」的时刻；改判未到货时清空，避免残留旧时间被库管超时判定误用
        String arrivedTime = yes ? LocalDateTime.now().format(FMT) : null;
        return jdbc.update("UPDATE lcms_order SET arrived=?, pickup_code=?, arrived_remark=?, arrived_image=?, " +
                        "arrived_check_time=?, arrived_time=?, follower=? WHERE id=?",
                arrived, yes ? pickupCode : null, arrivedRemark, yes ? arrivedImage : null,
                yes ? null : arrivedCheckTime, arrivedTime, follower, id);
    }

    /** 记一条快递事件流水（历史 + 统计用） */
    public int insertExpressLog(Long orderId, String eventType, String value, String follower) {
        String now = LocalDateTime.now().format(FMT);
        return jdbc.update(
                "INSERT INTO lcms_order_express_log (order_id, event_type, value, follower, created_at) VALUES (?, ?, ?, ?, ?)",
                orderId, eventType, value, follower, now);
    }

    /** 库管扫码：按快递单号找还没入库（扫码单号为空）的订单 */
    public List<Order> findPendingByExpressNo(String expressNo) {
        return jdbc.query(SELECT_BASE + " WHERE TRIM(o.express_no) = ? AND (o.scan_express_no IS NULL OR TRIM(o.scan_express_no) = '')",
                MAPPER, expressNo.trim());
    }

    /** 库管扫码：按扫码单号找已入库的订单（重复扫码判断用） */
    public List<Order> findScannedByExpressNo(String scanExpressNo) {
        return jdbc.query(SELECT_BASE + " WHERE TRIM(o.scan_express_no) = ?",
                MAPPER, scanExpressNo.trim());
    }

    /** 按订单号（唯一）取 id */
    public Long findIdByOrderNo(String orderNo) {
        List<Long> list = jdbc.query("SELECT id FROM lcms_order WHERE order_no = ?",
                (rs, i) -> rs.getLong(1), orderNo);
        return list.isEmpty() ? null : list.get(0);
    }

    /** 库管扫码入库：写扫码单号 + 已取件（已入库的不重复写，保证幂等） */
    public int markScanned(Long id, String scanExpressNo) {
        return markScanned(id, scanExpressNo, null);
    }

    /** 库管扫码入库 + 留证图（imageName 为空则不覆盖已有图片） */
    public int markScanned(Long id, String scanExpressNo, String imageName) {
        String now = LocalDateTime.now().format(FMT);
        if (imageName == null || imageName.trim().isEmpty()) {
            return jdbc.update(
                    "UPDATE lcms_order SET scan_express_no=?, picked_up='是', scan_express_no_time=? " +
                            "WHERE id=? AND (scan_express_no IS NULL OR TRIM(scan_express_no) = '')",
                    scanExpressNo, now, id);
        }
        return jdbc.update(
                "UPDATE lcms_order SET scan_express_no=?, picked_up='是', scan_image=?, scan_express_no_time=? " +
                        "WHERE id=? AND (scan_express_no IS NULL OR TRIM(scan_express_no) = '')",
                scanExpressNo, imageName.trim(), now, id);
    }

    /** 重复扫码：刷新入库时间为最新一次（不动单号/图片） */
    public int touchScanExpressNoTime(String scanExpressNo, String time) {
        if (scanExpressNo == null || scanExpressNo.trim().isEmpty()) {
            return 0;
        }
        return jdbc.update("UPDATE lcms_order SET scan_express_no_time=? WHERE TRIM(scan_express_no) = ?",
                time, scanExpressNo.trim());
    }

    /**
     * 异常快递对账用：只给「没有入库图」的订单补 scan_image（已有图不动）。
     *
     * @return 1 = 补上了；0 = 本来就有图 / 订单不存在
     */
    public int fillScanImageIfEmpty(Long id, String imageName) {
        if (imageName == null || imageName.trim().isEmpty()) {
            return 0;
        }
        return jdbc.update(
                "UPDATE lcms_order SET scan_image = ? WHERE id = ? AND (scan_image IS NULL OR TRIM(scan_image) = '')",
                imageName.trim(), id);
    }

    /** 还有几条订单在用这张入库图（删文件前判引用） */
    public int countByScanImage(String imageName) {
        Integer c = jdbc.queryForObject(
                "SELECT COUNT(*) FROM lcms_order WHERE TRIM(scan_image) = ?", Integer.class, imageName);
        return c == null ? 0 : c;
    }

    /** 库管填产品（仅当产品为空时写） */
    public int fillProduct(Long id, String product) {
        return jdbc.update("UPDATE lcms_order SET product=? WHERE id=? AND (product IS NULL OR TRIM(product)='')", product, id);
    }

    private static String placeholders(int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            sb.append(i == 0 ? "?" : ", ?");
        }
        return sb.toString();
    }
}
