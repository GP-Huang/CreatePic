package com.createpic.model;

import java.util.ArrayList;
import java.util.List;

/**
 * 多商品存储文件结构（profiles.json）：当前选中的商品 + 全部商品
 */
public class ProfileStore {
    private String currentId = "";
    private List<ProductProfile> items = new ArrayList<>();

    public String getCurrentId() { return currentId; }
    public void setCurrentId(String currentId) { this.currentId = currentId; }
    public List<ProductProfile> getItems() { return items; }
    public void setItems(List<ProductProfile> items) { this.items = items; }
}
