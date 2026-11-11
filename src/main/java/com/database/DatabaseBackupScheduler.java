package com.database;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 整库定时备份：每小时 <b>半点（:30）</b>把 app.db **完整备份**成
 * {@code data/backup/app.db.bak-yyyyMMddHHmm}（例如 {@code app.db.bak-202611061330}），
 * 一天 24 份，**保留最近 7 天**，更早的自动删除。
 *
 * <p>备份方式优先用 {@code VACUUM INTO}：它产出的是**完整独立的一致性 db 文件**（等价于整库拷贝），
 * 且在服务运行中安全（不会有半写状态；WAL 模式也不会漏数据）。若该语句不可用则退回普通文件拷贝。</p>
 *
 * <p>配置（application.yml）：</p>
 * <pre>
 * database:
 *   url: jdbc:sqlite:./data/app.db
 *   backup:
 *     enabled: true
 *     dir: ./data/backup
 *     cron: "0 30 * * * *"     # 每小时 30 分
 *     keep-days: 7
 * </pre>
 */
@Component
public class DatabaseBackupScheduler {

    private static final Logger log = LogManager.getLogger(DatabaseBackupScheduler.class);

    /** 文件名：app.db.bak-yyyyMMddHHmm */
    private static final DateTimeFormatter NAME_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmm");
    private static final String PREFIX = "app.db.bak-";

    private final JdbcTemplate jdbc;
    private final String url;
    private final boolean enabled;
    private final String dirCfg;
    private final int keepDays;

    public DatabaseBackupScheduler(JdbcTemplate jdbc,
                                  @Value("${database.url:jdbc:sqlite:./data/app.db}") String url,
                                  @Value("${database.backup.enabled:true}") boolean enabled,
                                  @Value("${database.backup.dir:./data/backup}") String dirCfg,
                                  @Value("${database.backup.keep-days:7}") int keepDays) {
        this.jdbc = jdbc;
        this.url = url;
        this.enabled = enabled;
        this.dirCfg = dirCfg;
        this.keepDays = keepDays;
    }

    /** 每小时 :30 跑一次（cron 可配置） */
    @Scheduled(cron = "${database.backup.cron:0 30 * * * *}")
    public void scheduled() {
        if (!enabled) {
            return;
        }
        try {
            backup();
        } catch (Exception e) {
            // 备份失败绝不能影响业务
            log.warn("数据库定时备份失败：{}", e.getMessage());
        }
    }

    /**
     * 立即备份一次。
     *
     * @return {file, path, sizeKB, method, deleted}
     */
    public synchronized Map<String, Object> backup() throws IOException {
        Path db = dbPath();
        if (!Files.exists(db)) {
            throw new IOException("数据库文件不存在：" + db);
        }
        Path dir = Paths.get(dirCfg).toAbsolutePath().normalize();
        Files.createDirectories(dir);

        String name = PREFIX + LocalDateTime.now().format(NAME_FMT);
        Path target = dir.resolve(name);
        Path tmp = dir.resolve(name + ".tmp");
        Files.deleteIfExists(tmp);

        String method;
        try {
            // 一致性快照：产出完整独立的 db（等价整库拷贝），不带 -wal，可直接改名回 app.db
            jdbc.execute("VACUUM INTO '" + sqlPath(tmp) + "'");
            method = "VACUUM INTO";
        } catch (Exception e) {
            log.warn("VACUUM INTO 备份失败，退回文件拷贝：{}", e.getMessage());
            Files.copy(db, tmp, StandardCopyOption.REPLACE_EXISTING);
            method = "copy";
        }
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);

        int deleted = prune(dir, target);
        long size = Files.size(target);
        log.info("数据库备份完成：{}（{}，{} KB，清理旧备份 {} 个）", target.getFileName(), method, size / 1024, deleted);

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("file", target.getFileName().toString());
        m.put("path", target.toString());
        m.put("sizeKB", size / 1024);
        m.put("method", method);
        m.put("deleted", deleted);
        return m;
    }

    /** 只保留最近 keepDays 天（按文件名里的时间判断，解析不了就用文件修改时间） */
    private int prune(Path dir, Path keep) throws IOException {
        LocalDateTime cutoff = LocalDateTime.now().minusDays(Math.max(1, keepDays));
        int deleted = 0;
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, PREFIX + "*")) {
            for (Path p : ds) {
                if (p.equals(keep) || !Files.isRegularFile(p)) {
                    continue;
                }
                String n = p.getFileName().toString();
                LocalDateTime ts = null;
                String suffix = n.substring(Math.min(n.length(), PREFIX.length()));
                if (suffix.length() >= 12) {
                    try {
                        ts = LocalDateTime.parse(suffix.substring(0, 12), NAME_FMT);
                    } catch (DateTimeParseException ignored) {
                        ts = null;
                    }
                }
                if (ts == null) {
                    ts = LocalDateTime.ofInstant(Files.getLastModifiedTime(p).toInstant(),
                            java.time.ZoneId.systemDefault());
                }
                if (ts.isBefore(cutoff)) {
                    try {
                        Files.deleteIfExists(p);
                        deleted++;
                    } catch (IOException e) {
                        log.warn("删除旧备份失败：{}（{}）", n, e.getMessage());
                    }
                }
            }
        }
        return deleted;
    }

    /** 当前数据库文件路径（jdbc:sqlite:./data/app.db → ./data/app.db） */
    private Path dbPath() {
        String p = url;
        if (p != null && p.startsWith("jdbc:sqlite:")) {
            p = p.substring("jdbc:sqlite:".length());
        }
        return Paths.get(p == null ? "./data/app.db" : p).toAbsolutePath().normalize();
    }

    /** SQLite 字符串字面量里的路径（统一用正斜杠，单引号转义） */
    private static String sqlPath(Path p) {
        return p.toAbsolutePath().toString().replace('\\', '/').replace("'", "''");
    }
}
