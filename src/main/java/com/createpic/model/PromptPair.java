package com.createpic.model;

/**
 * 提示词对：中文（人看）+ 英文（喂生图 API）
 */
public class PromptPair {
    private String zh = "";
    private String en = "";

    public PromptPair() {
    }

    public PromptPair(String zh, String en) {
        this.zh = zh;
        this.en = en;
    }

    public String getZh() { return zh; }
    public void setZh(String zh) { this.zh = zh; }
    public String getEn() { return en; }
    public void setEn(String en) { this.en = en; }
}
