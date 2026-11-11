package com.database.shangcheng;

/**
 * 报单记录表实体：统一三平台（dxt/fsg/zds）报单成功后的关键数据。
 * 商品图只存 URL，不存图片本身。
 */
public class OrderRecord {

    // ===== 主键 / 归属 =====
    private Long id;                // 唯一 ID
    private String market;          // 平台：dxt / fsg / zds
    private String orderId;         // 订单号
    private Long accountId;         // 关联 lcms_account.id（取号账号）

    // ===== 商品 / 店铺 =====
    private String shopName;        // 店铺名
    private String productName;     // 商品名
    private String productImg;      // 商品图 URL（只存链接，不存图片）
    private String shareLink;       // 返利链接 weixin://dl/business/?t=...

    // ===== 金额 / 佣金 =====
    private Double payAmount;       // 实付金额（元）
    private Double commissionRate;  // 佣金率 %
    private Double commission;      // 佣金金额（元）
    private Integer quantity;       // 数量

    // ===== 状态 =====
    private Integer statusCode;     // 状态码（DXT/FSG 原生 status）
    private String statusText;      // 状态文字（已跟单 / 支付完成）
    private Integer bindStatus;     // 绑定状态（ZDS：2=已绑定）
    private Integer riskType;       // 风险类型
    private String afterSalesStatus;// 售后状态

    // ===== 结算（仅 ZDS）=====
    private Integer settleStatus;   // 结算状态
    private String settleTime;      // 结算时间
    private Double settleAmount;    // 结算金额

    // ===== 退款（仅 ZDS）=====
    private String refundTime;      // 退款时间
    private Double refundAmount;    // 退款金额
    private Integer isRefunded;     // 是否被人工退款（0=否 1=是）

    // ===== 退款反查（自动）=====
    private Integer refundDetected; // 反查判定被退款：1=是（空/0=否）
    private String refundDetectedAt;// 被退款发现时间（反查命中的时间）

    // ===== 时间 =====
    private String orderCreateTime; // 下单时间
    private String reportTime;      // 报单时间
    private String createdAt;       // 入库时间（系统生成）
    private String updatedAt;       // 更新时间（系统生成）

    // ===== 备注 =====
    private String selfRemark;      // 备注（仅 ZDS）

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getMarket() { return market; }
    public void setMarket(String market) { this.market = market; }

    public String getOrderId() { return orderId; }
    public void setOrderId(String orderId) { this.orderId = orderId; }

    public Long getAccountId() { return accountId; }
    public void setAccountId(Long accountId) { this.accountId = accountId; }

    public String getShopName() { return shopName; }
    public void setShopName(String shopName) { this.shopName = shopName; }

    public String getProductName() { return productName; }
    public void setProductName(String productName) { this.productName = productName; }

    public String getProductImg() { return productImg; }
    public void setProductImg(String productImg) { this.productImg = productImg; }

    public String getShareLink() { return shareLink; }
    public void setShareLink(String shareLink) { this.shareLink = shareLink; }

    public Double getPayAmount() { return payAmount; }
    public void setPayAmount(Double payAmount) { this.payAmount = payAmount; }

    public Double getCommissionRate() { return commissionRate; }
    public void setCommissionRate(Double commissionRate) { this.commissionRate = commissionRate; }

    public Double getCommission() { return commission; }
    public void setCommission(Double commission) { this.commission = commission; }

    public Integer getQuantity() { return quantity; }
    public void setQuantity(Integer quantity) { this.quantity = quantity; }

    public Integer getStatusCode() { return statusCode; }
    public void setStatusCode(Integer statusCode) { this.statusCode = statusCode; }

    public String getStatusText() { return statusText; }
    public void setStatusText(String statusText) { this.statusText = statusText; }

    public Integer getBindStatus() { return bindStatus; }
    public void setBindStatus(Integer bindStatus) { this.bindStatus = bindStatus; }

    public Integer getRiskType() { return riskType; }
    public void setRiskType(Integer riskType) { this.riskType = riskType; }

    public String getAfterSalesStatus() { return afterSalesStatus; }
    public void setAfterSalesStatus(String afterSalesStatus) { this.afterSalesStatus = afterSalesStatus; }

    public Integer getSettleStatus() { return settleStatus; }
    public void setSettleStatus(Integer settleStatus) { this.settleStatus = settleStatus; }

    public String getSettleTime() { return settleTime; }
    public void setSettleTime(String settleTime) { this.settleTime = settleTime; }

    public Double getSettleAmount() { return settleAmount; }
    public void setSettleAmount(Double settleAmount) { this.settleAmount = settleAmount; }

    public String getRefundTime() { return refundTime; }
    public void setRefundTime(String refundTime) { this.refundTime = refundTime; }

    public Double getRefundAmount() { return refundAmount; }
    public void setRefundAmount(Double refundAmount) { this.refundAmount = refundAmount; }

    public Integer getIsRefunded() { return isRefunded; }
    public void setIsRefunded(Integer isRefunded) { this.isRefunded = isRefunded; }

    public Integer getRefundDetected() { return refundDetected; }
    public void setRefundDetected(Integer refundDetected) { this.refundDetected = refundDetected; }

    public String getRefundDetectedAt() { return refundDetectedAt; }
    public void setRefundDetectedAt(String refundDetectedAt) { this.refundDetectedAt = refundDetectedAt; }

    public String getOrderCreateTime() { return orderCreateTime; }
    public void setOrderCreateTime(String orderCreateTime) { this.orderCreateTime = orderCreateTime; }

    public String getReportTime() { return reportTime; }
    public void setReportTime(String reportTime) { this.reportTime = reportTime; }

    public String getSelfRemark() { return selfRemark; }
    public void setSelfRemark(String selfRemark) { this.selfRemark = selfRemark; }

    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }

    public String getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(String updatedAt) { this.updatedAt = updatedAt; }
}
