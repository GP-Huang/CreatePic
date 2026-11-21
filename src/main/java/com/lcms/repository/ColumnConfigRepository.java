package com.lcms.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 列表「显示字段」配置（lcms_column_config）。
 *
 * <p>一行 = 某页面（account/order/wc）某表某字段：是否显示（1/0）+ 页面显示名称。
 * 每次查询前会自动按 {@code PRAGMA table_info} 补齐缺失字段（新增列自动出现在配置里，默认显示），
 * 所以数据库加字段后不用手工维护这张表。</p>
 */
@Repository
public class ColumnConfigRepository {

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /** 页面 → 表名 */
    private static final Map<String, String> PAGE_TABLES = new LinkedHashMap<>();

    static {
        PAGE_TABLES.put("account", "lcms_account");
        PAGE_TABLES.put("order", "lcms_order");
        PAGE_TABLES.put("wc", "lcms_wc_account");
        // 异常快递（漏录快递）：新页，复用同一套显示字段配置
        PAGE_TABLES.put("miss", "lcms_miss_express");
    }

    private final JdbcTemplate jdbc;

    public ColumnConfigRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public static boolean isSupportedPage(String page) {
        return page != null && PAGE_TABLES.containsKey(page.trim().toLowerCase());
    }

    public static String tableOf(String page) {
        return PAGE_TABLES.get(page.trim().toLowerCase());
    }

    /**
     * 取某页面的全部字段配置（顺带补齐新列）。
     *
     * @return 每项：column(snake) / key(camel) / label / show(1|0) / sort
     */
    public List<Map<String, Object>> list(String page) {
        String p = page.trim().toLowerCase();
        String table = tableOf(p);
        if (table == null) {
            return new ArrayList<>();
        }
        seed(p, table);
        return jdbc.queryForList(
                "SELECT column_name AS col, label, show_flag AS showFlag, sort_no AS sortNo " +
                        "FROM lcms_column_config WHERE page = ? AND table_name = ? " +
                        "ORDER BY sort_no, id",
                p, table).stream().map(r -> {
            Map<String, Object> m = new LinkedHashMap<>();
            String col = String.valueOf(r.get("col"));
            m.put("column", col);
            m.put("key", toCamel(col));
            Object label = r.get("label");
            m.put("label", label == null || String.valueOf(label).isBlank() ? col : String.valueOf(label));
            Object sf = r.get("showFlag");
            m.put("show", (sf instanceof Number n && n.intValue() == 0) ? 0 : 1);
            m.put("sort", r.get("sortNo"));
            return m;
        }).toList();
    }

    /** 保存显示/隐藏与显示名称（只更新已存在的字段，避免凭空插入脏数据） */
    public int saveItem(String page, String column, int show, String label) {
        return saveItem(page, column, show, label, null);
    }

    /**
     * 保存显示/隐藏、显示名称与列顺序。
     *
     * @param sortNo 列顺序（页面「显示字段」弹窗里的排列序号，从 0 开始）；
     *               传 null 表示不调整顺序（保持原值）
     */
    public int saveItem(String page, String column, int show, String label, Integer sortNo) {
        String p = page == null ? "" : page.trim().toLowerCase();
        String table = tableOf(p);
        if (table == null || column == null || column.isBlank()) {
            return 0;
        }
        String col = toSnake(column.trim());
        String now = LocalDateTime.now().format(FMT);
        String lb = (label == null || label.isBlank()) ? col : label.trim();
        if (sortNo == null) {
            return jdbc.update(
                    "UPDATE lcms_column_config SET show_flag = ?, label = ?, updated_at = ? " +
                            "WHERE page = ? AND table_name = ? AND column_name = ?",
                    show == 0 ? 0 : 1, lb, now, p, table, col);
        }
        return jdbc.update(
                "UPDATE lcms_column_config SET show_flag = ?, label = ?, sort_no = ?, updated_at = ? " +
                        "WHERE page = ? AND table_name = ? AND column_name = ?",
                show == 0 ? 0 : 1, lb, sortNo, now, p, table, col);
    }

    /** 按表结构补齐配置：新列自动插入（默认显示），已有行不动 */
    private void seed(String page, String table) {
        List<String> cols;
        try {
            cols = jdbc.query("PRAGMA table_info(" + table + ")", (rs, i) -> rs.getString("name"));
        } catch (Exception e) {
            return;
        }
        if (cols == null || cols.isEmpty()) {
            return;
        }
        Map<String, String> labels = exportLabels(table);
        String now = LocalDateTime.now().format(FMT);
        // 新列的顺序号从当前最大值往后接：用户自定义过列顺序时，新字段不会插到中间而是排到最后
        int sort = 0;
        try {
            Integer maxSort = jdbc.queryForObject(
                    "SELECT COALESCE(MAX(sort_no), -1) FROM lcms_column_config WHERE page = ? AND table_name = ?",
                    Integer.class, page, table);
            sort = (maxSort == null ? -1 : maxSort) + 1;
        } catch (Exception ignored) {
            sort = 0;
        }
        for (String col : cols) {
            String label = labels.get(col);
            if (label == null || label.isBlank()) {
                label = col;
            }
            int inserted = jdbc.update(
                    "INSERT OR IGNORE INTO lcms_column_config " +
                            "(page, table_name, column_name, show_flag, label, sort_no, updated_at) " +
                            "VALUES (?, ?, ?, 1, ?, ?, ?)",
                    page, table, col, label, sort, now);
            if (inserted > 0) {
                sort++;   // 只有真正插入新列时才占用下一个序号
            }
            // 早期自动生成的行 label 就是字段名（占位）→ 补到中文名后自动升级；人工改过的不动
            if (!label.equals(col)) {
                jdbc.update(
                        "UPDATE lcms_column_config SET label = ?, updated_at = ? " +
                                "WHERE page = ? AND table_name = ? AND column_name = ? " +
                                "AND (label IS NULL OR TRIM(label) = '' OR label = ?)",
                        label, now, page, table, col, col);
            }
            sort++;
        }
        // 清理已不存在的列（改名/删列后，避免页面出现永远空白的列；人工改的 label 会跟着走）
        StringBuilder ph = new StringBuilder();
        for (int i = 0; i < cols.size(); i++) {
            ph.append(i == 0 ? "?" : ", ?");
        }
        List<Object> args = new ArrayList<>();
        args.add(page);
        args.add(table);
        args.addAll(cols);
        jdbc.update("DELETE FROM lcms_column_config WHERE page = ? AND table_name = ? AND column_name NOT IN (" + ph + ")",
                args.toArray());
    }

    /** 复用导出用的中文名（export_column_label），没有就返回空表 */
    private Map<String, String> exportLabels(String table) {
        Map<String, String> m = new LinkedHashMap<>();
        try {
            Integer n = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name='export_column_label'",
                    Integer.class);
            if (n == null || n == 0) {
                return m;
            }
            jdbc.queryForList(
                    "SELECT column_name AS col, label FROM export_column_label WHERE table_name = ?", table)
                    .forEach(r -> m.put(String.valueOf(r.get("col")), String.valueOf(r.get("label"))));
        } catch (Exception e) {
            // 忽略：没有标签就用字段名
        }
        return m;
    }

    /** account_no → accountNo */
    static String toCamel(String snake) {
        StringBuilder sb = new StringBuilder();
        boolean up = false;
        for (char c : snake.toCharArray()) {
            if (c == '_') {
                up = true;
            } else if (up) {
                sb.append(Character.toUpperCase(c));
                up = false;
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /** accountNo / account_no → account_no */
    static String toSnake(String s) {
        StringBuilder sb = new StringBuilder();
        for (char c : s.toCharArray()) {
            if (Character.isUpperCase(c)) {
                sb.append('_').append(Character.toLowerCase(c));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
