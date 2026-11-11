package com.database.shangcheng;

/**
 * 店铺表实体：id(唯一键), market(商城), logo(品牌), shopName(店铺名),
 * shareLink(返利链接), commissionRate(返利率)。
 */
public class Shop {
    private Long id;
    private String market;
    private String logo;
    private String shopName;
    private String shareLink;
    private Double commissionRate;
    private String expireTime;
    private String productId;
    private String title;
    private Integer offline;
    private Integer missCount;
    private String offlineAt;
    /** 数据来源：ranking=「热门」排行榜加入；catalog=选品库搜索加入（刷新策略不同） */
    private String source;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getMarket() { return market; }
    public void setMarket(String market) { this.market = market; }

    public String getLogo() { return logo; }
    public void setLogo(String logo) { this.logo = logo; }

    public String getShopName() { return shopName; }
    public void setShopName(String shopName) { this.shopName = shopName; }

    public String getShareLink() { return shareLink; }
    public void setShareLink(String shareLink) { this.shareLink = shareLink; }

    public Double getCommissionRate() { return commissionRate; }
    public void setCommissionRate(Double commissionRate) { this.commissionRate = commissionRate; }

    public String getExpireTime() { return expireTime; }
    public void setExpireTime(String expireTime) { this.expireTime = expireTime; }

    public String getProductId() { return productId; }
    public void setProductId(String productId) { this.productId = productId; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public Integer getOffline() { return offline; }
    public void setOffline(Integer offline) { this.offline = offline; }

    public Integer getMissCount() { return missCount; }
    public void setMissCount(Integer missCount) { this.missCount = missCount; }

    public String getOfflineAt() { return offlineAt; }
    public void setOfflineAt(String offlineAt) { this.offlineAt = offlineAt; }

    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
}
