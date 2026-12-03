package com.lcms.controller;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.sql.ResultSetMetaData;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * SQL 执行（管理工具）：需密码，执行任意 SQL；查询返回结果集，其它返回影响行数。
 */
@RestController
public class SqlController {

    private static final Logger log = LogManager.getLogger(SqlController.class);

    private final JdbcTemplate jdbc;
    private final String password;
    private final com.database.DatabaseBackupScheduler backupScheduler;

    public SqlController(JdbcTemplate jdbc, @Value("${lcms.sql-password:}") String password,
                         com.database.DatabaseBackupScheduler backupScheduler) {
        this.jdbc = jdbc;
        this.password = password;
        this.backupScheduler = backupScheduler;
        if (password == null || password.isBlank()) {
            log.warn("未配置 SQL 口令（环境变量 LCMS_SQL_PASSWORD 为空）：SQL 执行与「手动备份」接口将全部拒绝"
                    + "（定时自动备份由 DatabaseBackupScheduler 负责，不受影响）");
        }
    }

    /** 未配置口令时一律拒绝（避免空串空对空）；配置来源：环境变量 LCMS_SQL_PASSWORD */
    private boolean passwordOk(String pwd) {
        boolean ok = password != null && !password.isBlank() && pwd != null && pwd.equals(password);
        if (!ok) {
            // 排查用：把（错误的）输入原样记下来，方便看出是拼错 / 多了空格 / 大小写
            log.warn("SQL 口令错误：输入口令=[{}]（长度={}，期望长度={}）",
                    pwd == null ? "<null>" : pwd, pwd == null ? 0 : pwd.length(),
                    password == null ? 0 : password.length());
        }
        return ok;
    }

    /** 立即备份一次数据库（整库），返回文件名；参数：{password} */
    @PostMapping("/api/lcms/sql/backup")
    public Map<String, Object> backup(@RequestBody(required = false) Map<String, String> body) {
        String pwd = body == null ? null : body.get("password");
        if (!passwordOk(pwd)) {
            log.warn("SQL 备份被拒：{}", password == null || password.isBlank()
                    ? "未配置口令（环境变量 LCMS_SQL_PASSWORD 为空）" : "密码错误");
            return Resp.err("密码错误");
        }
        try {
            return Resp.ok(backupScheduler.backup());
        } catch (Exception e) {
            log.warn("手动备份失败：{}", e.getMessage());
            return Resp.err("备份失败：" + e.getMessage());
        }
    }

    @PostMapping("/api/lcms/sql/execute")
    public Map<String, Object> execute(@RequestBody Map<String, String> body) {
        String pwd = body == null ? null : body.get("password");
        String sql = body == null ? null : body.get("sql");
        if (!passwordOk(pwd)) {
            log.warn("SQL 执行被拒：{}", password == null || password.isBlank()
                    ? "未配置口令（环境变量 LCMS_SQL_PASSWORD 为空）" : "密码错误");
            return Resp.err("密码错误");
        }
        if (sql == null || sql.isBlank()) {
            return Resp.err("SQL 不能为空");
        }
        String trimmed = sql.trim();
        String permError = checkPermission(trimmed);
        if (permError != null) {
            log.warn("SQL 权限校验拒绝：{} -> {}", trimmed, permError);
            return Resp.err(permError);
        }
        try {
            if (isQuery(trimmed)) {
                Map<String, Object> result = jdbc.query(trimmed, rs -> {
                    ResultSetMetaData md = rs.getMetaData();
                    int n = md.getColumnCount();
                    List<String> columns = new ArrayList<>();
                    List<Map<String, Object>> rows = new ArrayList<>();
                    for (int i = 1; i <= n; i++) {
                        columns.add(md.getColumnLabel(i));
                    }
                    while (rs.next()) {
                        Map<String, Object> row = new LinkedHashMap<>();
                        for (int i = 1; i <= n; i++) {
                            row.put(md.getColumnLabel(i), rs.getObject(i));
                        }
                        rows.add(row);
                    }
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("columns", columns);
                    m.put("rows", rows);
                    return m;
                });
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("type", "query");
                data.put("columns", result.get("columns"));
                data.put("rows", result.get("rows"));
                data.put("rowCount", ((List<?>) result.get("rows")).size());
                log.info("SQL 查询：{} -> {}行", trimmed, data.get("rowCount"));
                return Resp.ok(data);
            } else {
                int affected = jdbc.update(trimmed);
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("type", "update");
                data.put("affected", affected);
                log.info("SQL 执行：{} -> 影响{}行", trimmed, affected);
                return Resp.ok(data);
            }
        } catch (Exception e) {
            log.warn("SQL 执行失败：{} -> {}", trimmed, e.getMessage());
            return Resp.err("SQL 错误：" + e.getMessage());
        }
    }

    private boolean isQuery(String sql) {
        String kw = firstKeyword(stripLeadingComments(sql));
        return "select".equals(kw) || "with".equals(kw)
                || "pragma".equals(kw) || "explain".equals(kw);
    }

    /** UPDATE/DELETE 需先通过 ctrl_table 权限校验；更新 ctrl_table 本身除外；并拦截危险 DDL */
    private String checkPermission(String sql) {
        String s = stripLeadingComments(sql);
        if (s.endsWith(";")) {
            s = s.substring(0, s.length() - 1).trim();
        }
        if (s.contains(";")) {
            return "一次只能执行一条 SQL";
        }
        String kw = firstKeyword(s);
        if ("update".equals(kw)) {
            String table = extractUpdateTable(s);
            if (table != null && !"ctrl_table".equalsIgnoreCase(table)) {
                Integer v = updateFlag(table);
                if (v == null || v != 1) {
                    return "没有更新权限：" + table;
                }
            }
        } else if ("delete".equals(kw)) {
            String table = extractDeleteTable(s);
            if (table != null) {
                Integer v = deleteFlag(table);
                if (v == null || v != 1) {
                    return "没有删除权限：" + table;
                }
            }
        } else if (isDangerousDdl(kw)) {
            // 例外：ALTER TABLE ... ADD [COLUMN] 这种“只加列”安全改动（线上→本地同步脚本补列用）
            if (!"alter".equals(kw) || !isAlterAddColumn(s)) {
                return "该语句被禁止执行：" + kw.toUpperCase();
            }
        }
        return null;
    }

    /**
     * 只放行「ALTER TABLE t ADD [COLUMN] c [TYPE]」；
     * RENAME / DROP COLUMN / 改表名 等一律仍禁。
     */
    private boolean isAlterAddColumn(String sql) {
        String s = sql.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
        if (s.endsWith(";")) {
            s = s.substring(0, s.length() - 1).trim();
        }
        return s.matches("^alter table [\"`\\[]?[a-z0-9_]+[\"`\\]]? add( column)? "
                + "[\"`\\[]?[a-z0-9_]+[\"`\\]]?( [a-z]+(\\(\\s*\\d+(\\s*,\\s*\\d+)?\\s*\\))?)?$");
    }

    private boolean isDangerousDdl(String kw) {
        return "drop".equals(kw) || "alter".equals(kw) || "attach".equals(kw)
                || "detach".equals(kw) || "vacuum".equals(kw) || "reindex".equals(kw);
    }

    /** 去掉前导注释与空白，用于准确识别语句类型 */
    private String stripLeadingComments(String sql) {
        String s = sql.trim();
        while (s.startsWith("--") || s.startsWith("/*")) {
            if (s.startsWith("--")) {
                int nl = s.indexOf('\n');
                s = nl < 0 ? "" : s.substring(nl + 1);
            } else {
                int end = s.indexOf("*/");
                s = end < 0 ? "" : s.substring(end + 2);
            }
            s = s.trim();
        }
        return s;
    }

    /** 取首关键字（小写） */
    private String firstKeyword(String sql) {
        int i = 0;
        while (i < sql.length() && (Character.isLetter(sql.charAt(i)) || sql.charAt(i) == '_')) {
            i++;
        }
        return sql.substring(0, i).toLowerCase();
    }

    private String extractUpdateTable(String sql) {
        Matcher m = Pattern.compile("(?i)^\\s*update\\s+([a-zA-Z_][a-zA-Z0-9_]*)").matcher(sql);
        return m.find() ? m.group(1) : null;
    }

    private String extractDeleteTable(String sql) {
        Matcher m = Pattern.compile("(?i)^\\s*delete\\s+from\\s+([a-zA-Z_][a-zA-Z0-9_]*)").matcher(sql);
        return m.find() ? m.group(1) : null;
    }

    private Integer deleteFlag(String table) {
        List<Integer> list = jdbc.query("SELECT is_delete FROM ctrl_table WHERE table_name = ?",
                (rs, i) -> rs.getInt(1), table);
        return list.isEmpty() ? null : list.get(0);
    }

    private Integer updateFlag(String table) {
        List<Integer> list = jdbc.query("SELECT id_update FROM ctrl_table WHERE table_name = ?",
                (rs, i) -> rs.getInt(1), table);
        return list.isEmpty() ? null : list.get(0);
    }
}
