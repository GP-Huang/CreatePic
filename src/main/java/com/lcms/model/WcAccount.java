package com.lcms.model;

import lombok.Data;

/**
 * WC 账号池：微信号 / 微信密码 / A16 缓存密钥 / 手机号 / 验证码 /
 * 是否可用 / 不可用原因 / 使用人 / 使用方式 / 账号编号。
 */
@Data
public class WcAccount {
    private Long id;
    private String wechatNo;
    private String wechatPassword;
    private String a16Key;
    private String phone;
    private String verifyCode;
    private String available;          // 1=可用 0=不可用 空=待判定
    private String unavailableReason;
    private String user;               // 使用人 = 房间名
    private String useMethod;          // 使用方式
    private String accountNo;          // 账号编号（人员代号+序号）
    private String wechatSource;       // 微信来源
    private String insDate;
    private String modDate;
}
