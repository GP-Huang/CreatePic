package com.createpic.model;

/**
 * Agent 规则：用户规定"拿到图片后如何分析、如何给出提示词"
 */
public class AgentConfig {
    private String rule = "";

    public String getRule() { return rule; }
    public void setRule(String rule) { this.rule = rule; }
}
