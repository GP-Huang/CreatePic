package com.createpic.model;

import java.util.ArrayList;
import java.util.List;

/**
 * API 配置存储文件的结构（apis.json）
 */
public class ApiStore {
    private List<ApiConfig> apis = new ArrayList<>();

    public List<ApiConfig> getApis() { return apis; }
    public void setApis(List<ApiConfig> apis) { this.apis = apis; }
}
