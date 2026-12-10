package com.lcms.controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * LCMS 页面导航配置：目前只有「是否显示 SQL 入口」。
 *
 * <p>由环境变量控制（见 application.yml）：{@code SHOW_SQL}（兼容 {@code ShowSql}）
 * = {@code Y / YES / 1 / TRUE} 才显示，其它值或不配都不显示。
 * 前端 {@code lcms/common.js} 的 {@code renderNav()} 读取本接口后决定是否渲染 SQL tab。
 */
@RestController
public class NavConfigController {

    private final boolean showSql;

    public NavConfigController(@Value("${lcms.show-sql:N}") String showSql) {
        this.showSql = isYes(showSql);
    }

    /** Y / YES / 1 / TRUE（忽略大小写与空格）→ true，其余 → false */
    private static boolean isYes(String v) {
        if (v == null) {
            return false;
        }
        String s = v.trim();
        return "Y".equalsIgnoreCase(s)
                || "YES".equalsIgnoreCase(s)
                || "1".equals(s)
                || "TRUE".equalsIgnoreCase(s);
    }

    @GetMapping("/api/lcms/nav-config")
    public Map<String, Object> navConfig() {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("showSql", showSql);
        return Resp.ok(d);
    }
}
