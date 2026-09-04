package com.createpic.service;

import com.createpic.model.ProductProfile;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * 需求拆分 -> 提示词生成
 * 用「商品基本信息 + 当次需求 + 风格」组合出英文提示词（基础版，规则实现）
 * 将来要更聪明，可在这里接入图片分析 API / LLM 做语义增强，接口不变。
 */
@Service
public class PromptService {

    /**
     * 组装英文提示词：基本信息优先，当次需求补充
     */
    public String buildPrompt(ProductProfile p, String raw, String styleOverride) {
        StringBuilder sb = new StringBuilder("high-end commercial photography, ");

        if (p != null) {
            if (!isBlank(p.getProductName())) sb.append(p.getProductName()).append(", ");
            if (!isBlank(p.getCategory())) sb.append(p.getCategory()).append(", ");
            if (!isBlank(p.getSellingPoints())) sb.append("highlight: ").append(p.getSellingPoints()).append(", ");
            if (!isBlank(p.getTargetAudience())) sb.append("for ").append(p.getTargetAudience()).append(", ");
            if (!isBlank(p.getScene())) sb.append(translateScene(p.getScene())).append(", ");
        }

        if (!isBlank(raw)) sb.append(raw).append(", ");

        String style = !isBlank(styleOverride) ? styleOverride
                : (p != null && !isBlank(p.getStyle())) ? p.getStyle() : "";
        if (!isBlank(style)) sb.append(translateStyle(style)).append(", ");

        sb.append("studio soft lighting, rim light, ultra detailed texture, 4k, sharp focus, centered composition");
        return sb.toString();
    }

    /**
     * 中文版提示词（供人阅读的规则版，未配 DeepSeek 时兜底用）
     */
    public String buildZhPrompt(ProductProfile p, String raw, String styleOverride) {
        StringBuilder sb = new StringBuilder("高级商业摄影，");

        if (p != null) {
            if (!isBlank(p.getProductName())) sb.append(p.getProductName()).append("，");
            if (!isBlank(p.getCategory())) sb.append(p.getCategory()).append("，");
            if (!isBlank(p.getSellingPoints())) sb.append("突出卖点：").append(p.getSellingPoints()).append("，");
            if (!isBlank(p.getTargetAudience())) sb.append("面向").append(p.getTargetAudience()).append("，");
            if (!isBlank(p.getScene())) sb.append(p.getScene()).append("背景，");
        }

        if (!isBlank(raw)) sb.append(raw).append("，");

        String style = !isBlank(styleOverride) ? styleOverride
                : (p != null && !isBlank(p.getStyle())) ? p.getStyle() : "";
        if (!isBlank(style)) sb.append(style).append("风格，");

        sb.append("柔和影棚光，轮廓光，极致材质细节，4K，锐利对焦，居中构图");
        return sb.toString();
    }

    public String negativePrompt() {
        return "blurry, low quality, ugly, deformed, watermark, text, oversaturated, amateur, extra limbs";
    }

    private String translateScene(String s) {
        if (s.contains("白底")) return "pure white background";
        if (s.contains("场景")) return "natural scene background";
        if (s.contains("渐变")) return "soft gradient background";
        return s;
    }

    private String translateStyle(String s) {
        if (s.contains("高级") || s.contains("奢华")) return "luxury style";
        if (s.contains("简约")) return "minimalist style";
        if (s.contains("国风")) return "chinese traditional style";
        if (s.contains("插画") || s.contains("手绘")) return "illustration style";
        return s;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    /** 旧版兼容：仅按需求文字拆分（保留供展示用） */
    public Map<String, String> splitRequirement(String raw) {
        return Map.of("raw", raw == null ? "" : raw.trim());
    }
}
