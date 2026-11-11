package com.database;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.sqlite.SQLiteDataSource;

import javax.sql.DataSource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 数据库配置：SQLite 单文件数据库（轻量、零配置、百万级无压力）。
 * 连接串在 application.yml 的 database.url 配置，默认 ./data/app.db。
 */
@Configuration
public class DatabaseConfig {

    @Value("${database.url:jdbc:sqlite:./data/app.db}")
    private String url;

    @Bean
    public DataSource dataSource() throws Exception {
        ensureParentDir();
        SQLiteDataSource ds = new SQLiteDataSource();
        ds.setUrl(url);
        return ds;
    }

    @Bean
    public JdbcTemplate jdbcTemplate(DataSource dataSource) {
        return new JdbcTemplate(dataSource);
    }

    /** SQLite 会自动建库文件，但不会建父目录，这里提前建好 ./data */
    private void ensureParentDir() throws Exception {
        String p = url;
        if (p.startsWith("jdbc:sqlite:")) {
            p = p.substring("jdbc:sqlite:".length());
        }
        Path path = Paths.get(p).toAbsolutePath().normalize();
        Path parent = path.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
    }
}
