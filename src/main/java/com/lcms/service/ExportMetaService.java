package com.lcms.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 导出字段元数据：表结构（PRAGMA） + 中文名（export_column_label）。
 *
 * SQLite 不支持列注释，中文名统一维护在 export_column_label 表里（LcmsSchema 启动时 seed），
 * 表里查不到时回退成原始字段名，保证永远不会出现空表头。
 */
@Service
public class ExportMetaService {

    /** 允许查询字段的表白名单（防止随意对任意表做元数据/导出） */
    private static final Set<String> ALLOWED_TABLES = new HashSet<>(Arrays.asList(
            "lcms_account",
            "lcms_wc_account",
            "lcms_order",
            "dxt_item_snapshot",
            "dxt_brand_snapshot",
            "dxt_category_snapshot",
            "dxt_snapshot_log",
            "dxt_shop_brand_map"));

    private final JdbcTemplate jdbc;

    public ExportMetaService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public static boolean isAllowed(String table) {
        return table != null && ALLOWED_TABLES.contains(table.trim());
    }

    /** 字段列表：[{column, label, type, pk}]，顺序 = 建表顺序 */
    public List<Map<String, Object>> columns(String table) {
        String t = requireAllowed(table);
        Map<String, String> labels = labelMap(t);
        List<Map<String, Object>> list = new ArrayList<>();
        jdbc.query("PRAGMA table_info(" + t + ")", rs -> {
            String name = rs.getString("name");
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("column", name);
            m.put("label", labels.getOrDefault(name, name));
            m.put("type", rs.getString("type"));
            m.put("pk", rs.getInt("pk") > 0);
            list.add(m);
        });
        return list;
    }

    /** 全部字段名（按建表顺序） */
    public List<String> columnNames(String table) {
        String t = requireAllowed(table);
        List<String> names = new ArrayList<>();
        jdbc.query("PRAGMA table_info(" + t + ")", rs -> {
            names.add(rs.getString("name"));
        });
        return names;
    }

    /** column → 中文名 */
    public Map<String, String> labelMap(String table) {
        String t = requireAllowed(table);
        Map<String, String> map = new LinkedHashMap<>();
        jdbc.query("SELECT column_name, label FROM export_column_label WHERE table_name = ?",
                rs -> {
                    map.put(rs.getString("column_name"), rs.getString("label"));
                }, t);
        return map;
    }

    /** 校验并过滤前端传来的字段：只保留这张表真实存在的列；为空则返回全部列 */
    public List<String> sanitizeColumns(String table, List<String> requested) {
        List<String> all = columnNames(table);
        if (requested == null || requested.isEmpty()) {
            return all;
        }
        Set<String> allow = new HashSet<>(all);
        List<String> picked = new ArrayList<>();
        for (String c : requested) {
            if (c != null && allow.contains(c) && !picked.contains(c)) {
                picked.add(c);
            }
        }
        // 按表结构顺序输出（稳定，不受前端勾选顺序影响）
        List<String> ordered = new ArrayList<>();
        for (String c : all) {
            if (picked.contains(c)) {
                ordered.add(c);
            }
        }
        return ordered.isEmpty() ? all : ordered;
    }

    private String requireAllowed(String table) {
        if (!isAllowed(table)) {
            throw new IllegalArgumentException("不支持的导出表：" + table);
        }
        return table.trim();
    }
}
