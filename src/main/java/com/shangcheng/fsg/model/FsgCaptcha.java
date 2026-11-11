package com.shangcheng.fsg.model;

/**
 * fsg 登录验证码：uuid 用于登录时关联，img 为完整的 data URI（已带 base64 前缀）。
 */
public class FsgCaptcha {
    private String uuid;
    private String img;

    public FsgCaptcha() {
    }

    public FsgCaptcha(String uuid, String img) {
        this.uuid = uuid;
        this.img = img;
    }

    public String getUuid() {
        return uuid;
    }

    public void setUuid(String uuid) {
        this.uuid = uuid;
    }

    public String getImg() {
        return img;
    }

    public void setImg(String img) {
        this.img = img;
    }
}
