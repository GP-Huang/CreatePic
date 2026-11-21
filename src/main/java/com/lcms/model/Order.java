package com.lcms.model;

import lombok.Data;

/**
 * 订单表实体：账号、订单号、跟单状态、跟单系统、产品、快递信息、
 * 是否改地址/取件/到货、跟单员、下单时间、付款人。
 */
@Data
public class Order {
    private Long id;                // 唯一 ID
    private Long accountId;         // 关联 lcms_account.id（取号账号）
    private String orderNo;         // 订单号
    private String status;          // 跟单状态名（接口用；库内存 lcms_status.id）
    private Integer statusId;       // 跟单状态 id（lcms_status.id，联表查出/保存时写入）
    private String followSystem;    // 跟单系统（dxt/fsg/zds）
    private String product;         // 产品
    private String expressNo;       // 快递单号
    private String expressAddress;  // 快递地址
    private String addressChanged;  // 是否改地址
    private String addressChangeResult;  // 改地址处理方式（仅 address_changed=是 时填写）
    private String noChangeAddressReason;  // 未改地址原因
    private String pickedUp;        // 是否取件
    private String expressStatus;   // 快递在途状态
    private String arrived;         // 是否到货（是/否）
    private String pickupCode;      // 取件码（已到货且有码时填写）
    private String arrivedRemark;   // 到货备注（选填）
    private String arrivedImage;    // 到货图片文件名（选填，存 ./data/lcms/uploads）
    private String arrivedCheckTime; // 上次确认「未到货」的时间（用于 4 小时后再进待办）
    private String follower;        // 跟单员
    private String orderTime;       // 下单时间
    private String payer;           // 付款人（hgp/房间名）
    private String payAmount;       // 实付款（来自报单记录 payAmount）
    private String rebateAmount;    // 返利金额
    private String rebateRate;      // 返利百分比
    private String scanExpressNo;   // 扫码得到的快递单号
    private String scanExpressNoTime; // 扫码入库时间（重复扫同单号会刷新为最新一次）
    private String scanImage;       // 库管入库留证图文件名（存 ./data/lcms/uploads）
    private Integer isRefunded;     // 是否被人工退款（0=否 1=是）
    private String orderAddress;    // 下单地址（N 段，用 |||| 分隔，取号时从账号复制，之后不变）
    private String addrCodes;       // 下单地址每段对应的按钮编号（与 orderAddress 同序同长度，快照）
    private String refundRequestedAt; // 跟单员人工申请退款的时间（审计；NULL=非人工申请）
    private String refundRemark;      // 退款备注（确认已退款 / 无需退款 / 申请退款 时必填）
    private Integer refundDetected;   // 只读：order_record.refundDetected（1=系统退款反查发现），来自联表
    private String noExpressReason; // 没有快递单号的原因
    private String expressTime;     // 填快递单号的时间
    private String noExpressTime;   // 填「没有快递单号原因」的时间
}
