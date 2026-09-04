package com.createpic.model;

/**
 * 商品基本信息（用于自动生成生图提示词）
 */
public class ProductProfile {
    private String id;
    private String productName = "";
    private String category = "";
    private String sellingPoints = "";
    private String targetAudience = "";
    private String scene = "";   // 白底 / 场景 / 渐变
    private String style = "";   // 高级 / 简约 / 国风 / 插画
    private String ratio = "1:1";

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getProductName() { return productName; }
    public void setProductName(String productName) { this.productName = productName; }
    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }
    public String getSellingPoints() { return sellingPoints; }
    public void setSellingPoints(String sellingPoints) { this.sellingPoints = sellingPoints; }
    public String getTargetAudience() { return targetAudience; }
    public void setTargetAudience(String targetAudience) { this.targetAudience = targetAudience; }
    public String getScene() { return scene; }
    public void setScene(String scene) { this.scene = scene; }
    public String getStyle() { return style; }
    public void setStyle(String style) { this.style = style; }
    public String getRatio() { return ratio; }
    public void setRatio(String ratio) { this.ratio = ratio; }
}
