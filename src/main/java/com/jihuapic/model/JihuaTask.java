package com.jihuapic.model;

import java.util.ArrayList;
import java.util.List;

/**
 * 一条生图/修图任务记录
 */
public class JihuaTask {
    private String id;
    private String tool;       // 工具标识，如 product-kit / background-remove
    private String toolName;   // 工具中文名
    private String status;     // pending / success / failed
    private String prompt;
    private List<String> inputImages = new ArrayList<>();
    private List<String> images = new ArrayList<>();
    private String error;
    private int cost;
    private long createdAt;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getTool() { return tool; }
    public void setTool(String tool) { this.tool = tool; }

    public String getToolName() { return toolName; }
    public void setToolName(String toolName) { this.toolName = toolName; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getPrompt() { return prompt; }
    public void setPrompt(String prompt) { this.prompt = prompt; }

    public List<String> getInputImages() { return inputImages; }
    public void setInputImages(List<String> inputImages) { this.inputImages = inputImages; }

    public List<String> getImages() { return images; }
    public void setImages(List<String> images) { this.images = images; }

    public String getError() { return error; }
    public void setError(String error) { this.error = error; }

    public int getCost() { return cost; }
    public void setCost(int cost) { this.cost = cost; }

    public long getCreatedAt() { return createdAt; }
    public void setCreatedAt(long createdAt) { this.createdAt = createdAt; }
}
