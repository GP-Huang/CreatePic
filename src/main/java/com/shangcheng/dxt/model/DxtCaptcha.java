package com.shangcheng.dxt.model;

/**
 * dxt登录验证码：uuid 用于登录时关联，img 为 base64 图片（data:image/png;base64,...）
 */
public class DxtCaptcha {
    private String uuid;
    private String img;

    public DxtCaptcha() {
    }

    public DxtCaptcha(String uuid, String img) {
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
