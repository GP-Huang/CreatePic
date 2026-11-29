package com.lcms.model;

import lombok.Data;

/**
 * 账号表实体：抖音号、手机号、邮箱、验证码链接、密码、使用人、
 * 青少年模式密码、是否可用、不可用原因、不可用截图。
 */
@Data
public class Account {
    private Long id;                  // 唯一 ID
    private String douyinNo;          // 抖音号
    private String phone;             // 手机号
    private String email;             // 邮箱号
    private String verifyLink;        // 验证码链接
    private String password;          // 密码
    private String loginMethod;       // 账号登陆方式
    private String user;              // 使用人（= 房间名）
    private String teenPassword;      // 青少年模式密码
    private String available;         // 是否可用（1=可用 0=不可用）
    private String unavailableReason; // 不可用原因
    private String unavailableImage;  // 不可用截图（JSON 多张）
    private String accountSource;     // 账号来源
    private String accountNo;         // 账号编号（人员代号+序号，如 A1，可用保存成功后写入）
    private String takeAddress;       // 取号地址（N 段，用 |||| 分隔，首次生成后固定）
    private String addrCodes;         // 取号地址每段对应的按钮编号（与 takeAddress 同序同长度，如 rand1,rand2,fq,fd,nearby,community）
    private String insDate;           // 插入时间
    private String modDate;           // 修改时间

    /**
     * 是否可用归一：库里历史数据有 1/0/是/否/空（Excel 导入与后台表单写的就是中文），
     * 统一成 1=可用、0=不可用、null=待判定。未知值原样保留，避免吞数据。
     */
    public static String normAvailable(String v) {
        String s = v == null ? "" : v.trim();
        if (s.isEmpty()) {
            return null;
        }
        if ("1".equals(s) || "是".equals(s) || "可用".equals(s) || "Y".equalsIgnoreCase(s)) {
            return "1";
        }
        if ("0".equals(s) || "否".equals(s) || "不可用".equals(s) || "N".equalsIgnoreCase(s)) {
            return "0";
        }
        return s;
    }
}
