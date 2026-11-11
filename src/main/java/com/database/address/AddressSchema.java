package com.database.address;

import jakarta.annotation.PostConstruct;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * 地址库表结构：启动时自动创建（已存在则跳过）。
 */
@Component
public class AddressSchema {

    private final JdbcTemplate jdbc;

    public AddressSchema(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @PostConstruct
    public void init() {
        // 兼容旧版表结构（name/phone/address）：存在 name 列则直接重建
        if (columnExists("address", "name")) {
            jdbc.execute("DROP TABLE address");
        }
        jdbc.execute("CREATE TABLE IF NOT EXISTS address (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "address TEXT, " +
                "count INTEGER NOT NULL DEFAULT 0)");
    }

    private boolean columnExists(String table, String column) {
        try {
            List<Map<String, Object>> rows = jdbc.queryForList("PRAGMA table_info(" + table + ")");
            for (Map<String, Object> row : rows) {
                Object name = row.get("name");
                if (name != null && column.equalsIgnoreCase(name.toString())) {
                    return true;
                }
            }
        } catch (Exception e) {
            // 表不存在等，忽略
        }
        return false;
    }
}
