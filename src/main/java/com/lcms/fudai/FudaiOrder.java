package com.lcms.fudai;

/**
 * 猛中福袋订单（表 {@code lcms_fudai_order}）。
 *
 * <p>独立于 {@code lcms_order}：不报单、不跟单、不参与退款反查。
 */
public class FudaiOrder {

    private Long id;
    /** 手机编号（自由文本，可重复；同一编号 7 天内只允许一单） */
    private String phoneNo;
    /** 订单号（唯一） */
    private String orderNo;
    /** 快递单号（唯一，跟单时补录） */
    private String expressNo;
    /** 产品 */
    private String product;
    /** 取件码（跟单时补录） */
    private String pickupCode;
    /** 下单地址（创建时快照，之后固定不变） */
    private String orderAddress;
    /** 下单时间（创建时间） */
    private String orderTime;
    /** 是否为返利：0=否 1=是 */
    private Integer isRebate;
    /** 跟单信息保存时间（跟单页保存快递单号/取件码时自动写入） */
    private String followTime;
    /** 扫码快递单号（库管扫码得到，后续模块用） */
    private String scanExpressNo;
    /** 是否已入库：是/否（后续模块用） */
    private String pickedUp;
    /** 入库时间（后续模块用） */
    private String pickupTime;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getPhoneNo() { return phoneNo; }
    public void setPhoneNo(String phoneNo) { this.phoneNo = phoneNo; }

    public String getOrderNo() { return orderNo; }
    public void setOrderNo(String orderNo) { this.orderNo = orderNo; }

    public String getExpressNo() { return expressNo; }
    public void setExpressNo(String expressNo) { this.expressNo = expressNo; }

    public String getProduct() { return product; }
    public void setProduct(String product) { this.product = product; }

    public String getPickupCode() { return pickupCode; }
    public void setPickupCode(String pickupCode) { this.pickupCode = pickupCode; }

    public String getOrderAddress() { return orderAddress; }
    public void setOrderAddress(String orderAddress) { this.orderAddress = orderAddress; }

    public String getOrderTime() { return orderTime; }
    public void setOrderTime(String orderTime) { this.orderTime = orderTime; }

    public Integer getIsRebate() { return isRebate; }
    public void setIsRebate(Integer isRebate) { this.isRebate = isRebate; }

    public String getFollowTime() { return followTime; }
    public void setFollowTime(String followTime) { this.followTime = followTime; }

    public String getScanExpressNo() { return scanExpressNo; }
    public void setScanExpressNo(String scanExpressNo) { this.scanExpressNo = scanExpressNo; }

    public String getPickedUp() { return pickedUp; }
    public void setPickedUp(String pickedUp) { this.pickedUp = pickedUp; }

    public String getPickupTime() { return pickupTime; }
    public void setPickupTime(String pickupTime) { this.pickupTime = pickupTime; }
}
