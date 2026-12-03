package com.zzz;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

/**
 * 房间存储：data/room/{room}/ 下按房间隔离 kuaidi/ 与 zzz/。
 * 房间号仅允许大小写字母 + 数字，1~32 位。
 */
@Component
public class RoomStore {

    private static final Logger log = LogManager.getLogger(RoomStore.class);

    /** settings.json 缓存：一次请求里 showXxx() 会被调十几次，避免重复读盘（TTL 2 秒，写时立即失效） */
    private static final long SETTINGS_TTL_MS = 2000L;
    private final Map<String, CachedSettings> settingsCache = new ConcurrentHashMap<>();

    /** 缓存条目：data 本身不可变（对外一律返回副本） */
    private static final class CachedSettings {
        final Map<String, Object> data;
        final long at;

        CachedSettings(Map<String, Object> data, long at) {
            this.data = data;
            this.at = at;
        }
    }

    private final Path baseDir;
    private final ObjectMapper objectMapper;

    public RoomStore(@Value("${room.work-dir:./data/room}") String workDir,
                     ObjectMapper objectMapper) throws Exception {
        Path dir = Paths.get(workDir).toAbsolutePath().normalize();
        Files.createDirectories(dir);
        this.baseDir = dir;
        this.objectMapper = objectMapper;
    }

    public Path baseDir() {
        return baseDir;
    }

    /** 房间号规范：仅大小写字母 + 数字，1~32 位；非法返回 null */
    public static String validate(String room) {
        if (room == null) {
            return null;
        }
        String s = room.trim();
        return s.matches("[A-Za-z0-9]{1,32}") ? s : null;
    }

    /** 房间根目录（不保证存在），安全防穿越；非法返回 null */
    public Path roomDir(String room) {
        String s = validate(room);
        if (s == null) {
            return null;
        }
        Path p = baseDir.resolve(s).normalize();
        return p.startsWith(baseDir) ? p : null;
    }

    public boolean exists(String room) {
        Path p = roomDir(room);
        return p != null && Files.isDirectory(p);
    }

    public Path kuaidiDir(String room) {
        Path p = roomDir(room);
        return p == null ? null : p.resolve("kuaidi");
    }

    public Path zzzDir(String room) {
        Path p = roomDir(room);
        return p == null ? null : p.resolve("zzz");
    }

    public Path zzzFilesDir(String room) {
        Path p = roomDir(room);
        return p == null ? null : p.resolve("zzz").resolve("files");
    }

    /** 取号截图目录：房间 zzz 下的 images/（不保证存在） */
    public Path zzzImagesDir(String room) {
        Path p = roomDir(room);
        return p == null ? null : p.resolve("zzz").resolve("images");
    }

    /** 创建房间目录结构：kuaidi/ + zzz/ + zzz/files/ + 空 text.txt */
    public synchronized void create(String room) throws Exception {
        String s = validate(room);
        if (s == null) {
            throw new IllegalArgumentException("房间号只能包含大小写字母和数字（1~32 位）");
        }
        Files.createDirectories(kuaidiDir(s));
        Files.createDirectories(zzzFilesDir(s));
        Path text = zzzDir(s).resolve("text.txt");
        if (!Files.exists(text)) {
            Files.writeString(text, "", StandardCharsets.UTF_8);
        }
        settingsCache.remove(s);   // 新房间：清掉可能的旧缓存
    }

    /**
     * 补偿用：删除房间目录（仅在「新增人员时建房成功、入库失败」的回滚路径调用）。
     * 删除失败只打日志，不影响主流程。
     */
    public void deleteQuietly(String room) {
        try {
            Path p = roomDir(room);
            settingsCache.remove(room);   // 房间没了，缓存也清掉
            if (p == null || !Files.isDirectory(p)) {
                return;
            }
            try (Stream<Path> walk = Files.walk(p)) {
                walk.sorted(Comparator.reverseOrder()).forEach(f -> f.toFile().delete());
            }
        } catch (Exception e) {
            log.warn("删除房间目录失败：{} {}", room, e.getMessage());
        }
    }

    /** 房间设置文件路径（不存在也不报错） */
    private Path settingsFile(String room) {
        Path p = roomDir(room);
        return p == null ? null : p.resolve("settings.json");
    }

    /** 房间设置的默认值（14 个开关） */
    private static Map<String, Object> defaultSettings() {
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("showHideDone", true);
        def.put("showMerchant", false);
        def.put("showAddress", false);
        def.put("showFile", true);
        def.put("showTakeNumber", false);
        def.put("showWc", false);
        def.put("showBrandSummary", false);
        def.put("showFollower", false);
        def.put("showWarehouse", false);
        def.put("showFudai", false);
        // 商城页各商城是否可见（默认不显示）
        def.put("showDxt", false);
        def.put("showFsg", false);
        def.put("showZds", false);
        def.put("showBps", false);
        return def;
    }

    /**
     * 读取房间设置（带 2 秒缓存；<b>始终返回副本</b>，调用方可随意修改后再 saveSettings）。
     * 无文件 / 解析失败 → 返回默认值。
     */
    public synchronized Map<String, Object> settings(String room) {
        Map<String, Object> def = defaultSettings();
        Path f = settingsFile(room);
        if (f == null) {
            return def;                       // 房间名非法：不缓存
        }
        long now = System.currentTimeMillis();
        CachedSettings c = settingsCache.get(room);
        if (c != null && now - c.at < SETTINGS_TTL_MS) {
            def.putAll(c.data);
            return def;
        }
        if (!Files.exists(f)) {
            settingsCache.put(room, new CachedSettings(new LinkedHashMap<>(), now));
            return def;
        }
        try {
            Map<String, Object> saved = objectMapper.readValue(f.toFile(), new TypeReference<Map<String, Object>>() {});
            Map<String, Object> copy = saved == null ? new LinkedHashMap<>() : new LinkedHashMap<>(saved);
            settingsCache.put(room, new CachedSettings(copy, now));
            def.putAll(copy);
        } catch (Exception e) {
            log.warn("读取房间设置失败（用默认值）：{}", f, e);
        }
        return def;
    }

    /** 客户是否能看到「隐藏已取件」按钮（默认 true） */
    public boolean showHideDone(String room) {
        Object v = settings(room).get("showHideDone");
        return !Boolean.FALSE.equals(v);
    }

    /** 客户是否能看到对外展示的店铺（默认 false） */
    public boolean showMerchant(String room) {
        Object v = settings(room).get("showMerchant");
        return Boolean.TRUE.equals(v);
    }

    /** 客户是否能看到「地址库」按钮（默认 false） */
    public boolean showAddress(String room) {
        Object v = settings(room).get("showAddress");
        return Boolean.TRUE.equals(v);
    }

    /** 客户是否能看到「文件中转站」按钮（默认 true） */
    public boolean showFile(String room) {
        Object v = settings(room).get("showFile");
        return !Boolean.FALSE.equals(v);
    }

    /** 客户是否能看到「取号」按钮（默认 false） */
    public boolean showTakeNumber(String room) {
        Object v = settings(room).get("showTakeNumber");
        return Boolean.TRUE.equals(v);
    }

    /** 客户是否能看到「WC」按钮（默认 false） */
    public boolean showWc(String room) {
        Object v = settings(room).get("showWc");
        return Boolean.TRUE.equals(v);
    }

    /** 商城页是否显示「汇总品牌名」快跳区（默认 false） */
    public boolean showBrandSummary(String room) {
        Object v = settings(room).get("showBrandSummary");
        return Boolean.TRUE.equals(v);
    }

    /** 是否显示「跟单」入口（默认 false，还需房间人员在 lcms_person 里是跟单员） */
    public boolean showFollower(String room) {
        Object v = settings(room).get("showFollower");
        return Boolean.TRUE.equals(v);
    }

    /** 是否显示「库管」入口（默认 false，还需房间人员在 lcms_person 里是库管） */
    public boolean showWarehouse(String room) {
        Object v = settings(room).get("showWarehouse");
        return Boolean.TRUE.equals(v);
    }

    /** 是否显示「猛中福袋」入口（默认 false） */
    public boolean showFudai(String room) {
        Object v = settings(room).get("showFudai");
        return Boolean.TRUE.equals(v);
    }

    /**
     * 商城页里某个商城是否可见（dxt / fsg / zds / bps，默认 **false 不显示**）。
     * 总开关仍是 {@link #showMerchant(String)}，这里是逐个商城的细粒度开关。
     */
    public boolean showMall(String room, String market) {
        if (market == null || market.isBlank()) {
            return false;
        }
        String key = "show" + market.trim().substring(0, 1).toUpperCase()
                + market.trim().substring(1).toLowerCase();
        Object v = settings(room).get(key);
        return Boolean.TRUE.equals(v);
    }

    /** 保存房间设置（全量覆盖） */
    public synchronized void saveSettings(String room, Map<String, Object> settings) throws Exception {
        String s = validate(room);
        if (s == null) {
            throw new IllegalArgumentException("房间号只能包含大小写字母和数字（1~32 位）");
        }
        Path f = roomDir(s).resolve("settings.json");
        Files.createDirectories(f.getParent());
        objectMapper.writeValue(f.toFile(), settings);
        settingsCache.remove(s);   // 写完立即失效，下一次读盘拿到最新值
    }

    /** 地址不存在 → 404 JSON */
    public static ResponseEntity<Map<String, Object>> notFound(String room) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("error", "地址不存在: " + room);
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(m);
    }
}
