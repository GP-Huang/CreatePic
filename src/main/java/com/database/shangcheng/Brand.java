package com.database.shangcheng;

/**
 * 品牌表实体：id(唯一键), market(所属商城), logo(品牌名字)。
 * 品牌按商城隔离。
 */
public class Brand {
    private Long id;
    private String market;
    private String logo;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getMarket() { return market; }
    public void setMarket(String market) { this.market = market; }

    public String getLogo() { return logo; }
    public void setLogo(String logo) { this.logo = logo; }
}
