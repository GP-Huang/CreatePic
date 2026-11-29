package com.database.shangcheng;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

/**
 * 报单记录表读写（JdbcTemplate）。
 * 同一 (market, orderId) 重复报单时 upsert 覆盖更新。
 */
@Repository
public class OrderRecordRepository {

    private final JdbcTemplate jdbc;

    private static final RowMapper<OrderRecord> MAPPER = (rs, i) -> {
        OrderRecord r = new OrderRecord();
        r.setId(rs.getLong("id"));
        r.setMarket(rs.getString("market"));
        r.setOrderId(rs.getString("orderId"));
        r.setAccountId(lng(rs, "accountId"));
        r.setShopName(rs.getString("shopName"));
        r.setProductName(rs.getString("productName"));
        r.setProductImg(rs.getString("productImg"));
        r.setShareLink(rs.getString("shareLink"));
        r.setPayAmount(dbl(rs, "payAmount"));
        r.setCommissionRate(dbl(rs, "commissionRate"));
        r.setCommission(dbl(rs, "commission"));
        r.setQuantity(intg(rs, "quantity"));
        r.setStatusCode(intg(rs, "statusCode"));
        r.setStatusText(rs.getString("statusText"));
        r.setBindStatus(intg(rs, "bindStatus"));
        r.setRiskType(intg(rs, "riskType"));
        r.setAfterSalesStatus(rs.getString("afterSalesStatus"));
        r.setSettleStatus(intg(rs, "settleStatus"));
        r.setSettleTime(rs.getString("settleTime"));
        r.setSettleAmount(dbl(rs, "settleAmount"));
        r.setRefundTime(rs.getString("refundTime"));
        r.setRefundAmount(dbl(rs, "refundAmount"));
        r.setIsRefunded(intg(rs, "isRefunded"));
        r.setRefundDetected(intg(rs, "refundDetected"));
        r.setRefundDetectedAt(rs.getString("refundDetectedAt"));
        r.setOrderCreateTime(rs.getString("orderCreateTime"));
        r.setReportTime(rs.getString("reportTime"));
        r.setSelfRemark(rs.getString("selfRemark"));
        r.setCreatedAt(rs.getString("createdAt"));
        r.setUpdatedAt(rs.getString("updatedAt"));
        return r;
    };

    public OrderRecordRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 返利金额缺失（null 或 0）时，用「实付 × 返利率%」四舍五入保留 2 位补上。
     * 已有值不覆盖（平台返回的以平台为准）。
     */
    private static void fillCommission(OrderRecord r) {
        if (r == null) {
            return;
        }
        boolean missing = r.getCommission() == null || r.getCommission() == 0;
        Double pay = r.getPayAmount();
        Double rate = r.getCommissionRate();
        if (!missing || pay == null || pay <= 0 || rate == null || rate <= 0) {
            return;
        }
        double v = new BigDecimal(String.valueOf(pay))
                .multiply(new BigDecimal(String.valueOf(rate)))
                .divide(new BigDecimal("100"), 2, RoundingMode.HALF_UP)
                .doubleValue();
        r.setCommission(v);
    }

    /** 插入或更新（按 market+orderId 唯一键去重，重复报单覆盖更新） */
    public int upsert(OrderRecord r) {
        fillCommission(r);
        return jdbc.update(
            "INSERT INTO order_record (" +
            "market, orderId, accountId, shopName, productName, productImg, shareLink, " +
            "payAmount, commissionRate, commission, quantity, " +
            "statusCode, statusText, bindStatus, riskType, afterSalesStatus, " +
            "settleStatus, settleTime, settleAmount, refundTime, refundAmount, isRefunded, " +
            "orderCreateTime, reportTime, selfRemark, createdAt, updatedAt) " +
            "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) " +
            "ON CONFLICT(market, orderId) DO UPDATE SET " +
            "accountId=excluded.accountId, shopName=excluded.shopName, productName=excluded.productName, " +
            "productImg=excluded.productImg, shareLink=excluded.shareLink, " +
            "payAmount=excluded.payAmount, commissionRate=excluded.commissionRate, " +
            "commission=excluded.commission, quantity=excluded.quantity, " +
            "statusCode=excluded.statusCode, statusText=excluded.statusText, " +
            "bindStatus=excluded.bindStatus, riskType=excluded.riskType, " +
            "afterSalesStatus=excluded.afterSalesStatus, settleStatus=excluded.settleStatus, " +
            "settleTime=excluded.settleTime, settleAmount=excluded.settleAmount, " +
            "refundTime=excluded.refundTime, refundAmount=excluded.refundAmount, " +
            "isRefunded=excluded.isRefunded, " +
            "orderCreateTime=excluded.orderCreateTime, reportTime=excluded.reportTime, " +
            "selfRemark=excluded.selfRemark, updatedAt=excluded.updatedAt",
            r.getMarket(), r.getOrderId(), r.getAccountId(), r.getShopName(), r.getProductName(),
            r.getProductImg(), r.getShareLink(), r.getPayAmount(), r.getCommissionRate(),
            r.getCommission(), r.getQuantity(), r.getStatusCode(), r.getStatusText(),
            r.getBindStatus(), r.getRiskType(), r.getAfterSalesStatus(), r.getSettleStatus(),
            r.getSettleTime(), r.getSettleAmount(), r.getRefundTime(), r.getRefundAmount(),
            r.getIsRefunded(), r.getOrderCreateTime(), r.getReportTime(), r.getSelfRemark(),
            r.getCreatedAt(), r.getUpdatedAt());
    }

    public OrderRecord findByMarketAndOrderId(String market, String orderId) {
        List<OrderRecord> list = jdbc.query(
                "SELECT * FROM order_record WHERE market = ? AND orderId = ?", MAPPER, market, orderId);
        return list.isEmpty() ? null : list.get(0);
    }

    /**
     * 退款反查命中：只写反查专用字段（refundDetected / refundDetectedAt），
     * **不动 statusText**（那是平台返回的中文状态文本），也不动 isRefunded（跟单员人工确认字段）。
     */
    public int markRefundedByOrderId(String orderId, String detectedAt) {
        return jdbc.update(
                "UPDATE order_record SET refundDetected = 1, refundDetectedAt = ?, updatedAt = ? " +
                        "WHERE orderId = ?",
                detectedAt, detectedAt, orderId);
    }

    public List<OrderRecord> findAll() {
        return jdbc.query("SELECT * FROM order_record ORDER BY id DESC", MAPPER);
    }

    public List<OrderRecord> findByMarket(String market) {
        return jdbc.query("SELECT * FROM order_record WHERE market = ? ORDER BY id DESC", MAPPER, market);
    }

    /** 删除某账号的全部报单记录（修改后重存时先清空） */
    public int deleteByAccountId(Long accountId) {
        return jdbc.update("DELETE FROM order_record WHERE accountId = ?", accountId);
    }

    /** 删除指定单号的报单记录（修改重存用；调用前须先用 RebillRepository.backupRecords 备份） */
    public int deleteByOrderIds(List<String> orderIds) {
        if (orderIds == null || orderIds.isEmpty()) {
            return 0;
        }
        String in = String.join(",", java.util.Collections.nCopies(orderIds.size(), "?"));
        return jdbc.update("DELETE FROM order_record WHERE orderId IN (" + in + ")", orderIds.toArray());
    }

    private static Double dbl(ResultSet rs, String col) throws SQLException {
        double v = rs.getDouble(col);
        return rs.wasNull() ? null : v;
    }

    private static Integer intg(ResultSet rs, String col) throws SQLException {
        int v = rs.getInt(col);
        return rs.wasNull() ? null : v;
    }

    private static Long lng(ResultSet rs, String col) throws SQLException {
        long v = rs.getLong(col);
        return rs.wasNull() ? null : v;
    }
}
