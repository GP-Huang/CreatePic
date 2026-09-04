package com.createpic.model;

/**
 * 单个 AI 提供方的生成结果
 */
public class GenerateResult {
    private final String provider;
    private final byte[] image;
    private final String error;
    private final boolean failed;

    public GenerateResult(String provider, byte[] image) {
        this.provider = provider;
        this.image = image;
        this.error = null;
        this.failed = false;
    }

    public GenerateResult(String provider, String error, boolean failed) {
        this.provider = provider;
        this.image = null;
        this.error = error;
        this.failed = failed;
    }

    public String getProvider() {
        return provider;
    }

    public byte[] getImage() {
        return image;
    }

    public String getError() {
        return error;
    }

    public boolean isFailed() {
        return failed;
    }
}
