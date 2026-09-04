package com.createpic.model;

/**
 * 一条 API 配置
 */
public class ApiConfig {
    private String id;
    private String name;      // 显示名，如：图片分析API / 即梦Seedream
    private String type;      // analyze=图片分析, generate=生图
    private String provider;  // analyze / jimeng / doubao / tongyi / qianfan
    private String apiKey;
    private boolean enabled;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getType() { return type; }
    public void setType(String type) { this.type = type; }
    public String getProvider() { return provider; }
    public void setProvider(String provider) { this.provider = provider; }
    public String getApiKey() { return apiKey; }
    public void setApiKey(String apiKey) { this.apiKey = apiKey; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
}
