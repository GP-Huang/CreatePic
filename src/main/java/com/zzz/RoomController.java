package com.zzz;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 房间管理：只有知道口令的管理员才能创建 / 查看房间（无删除）。
 */
@RestController
public class RoomController {

    private static final Logger log = LogManager.getLogger(RoomController.class);

    private final RoomStore store;
    private final String adminKey;

    public RoomController(RoomStore store,
                          @Value("${room.admin-key:}") String adminKey) {
        this.store = store;
        this.adminKey = adminKey;
    }

    /** 创建房间 */
    @PostMapping("/api/rooms")
    public ResponseEntity<Map<String, Object>> create(@RequestBody Map<String, String> body) throws Exception {
        String key = body == null ? null : body.get("key");
        if (!ok(key)) {
            return forbidden();
        }
        String name = body == null ? null : body.get("name");
        String s = RoomStore.validate(name);
        if (s == null) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("error", "房间号只能包含大小写字母和数字（1~32 位）");
            return ResponseEntity.badRequest().body(m);
        }
        // 与「人员简称=房间号」口径一致：Windows 目录不区分大小写，统一转小写
        s = s.toLowerCase(Locale.ROOT);
        if (store.exists(s)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("error", "房间已存在: " + s);
            return ResponseEntity.badRequest().body(m);
        }
        store.create(s);
        log.info("创建房间：{}", s);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        m.put("room", s);
        m.put("kuaidiUrl", "/" + s + "/kuaidi/");
        m.put("zzzUrl", "/" + s + "/zzz/");
        return ResponseEntity.ok(m);
    }

    /** 列出所有房间 */
    @GetMapping("/api/rooms")
    public ResponseEntity<?> list(@RequestParam("key") String key) throws Exception {
        if (!ok(key)) {
            return forbidden();
        }
        List<Map<String, Object>> rooms = new ArrayList<>();
        try (Stream<Path> stream = Files.list(store.baseDir())) {
            List<Path> dirs = stream.filter(Files::isDirectory)
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .collect(Collectors.toList());
            for (Path p : dirs) {
                String room = p.getFileName().toString();
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("room", room);
                m.put("kuaidiUrl", "/" + room + "/kuaidi/");
                m.put("zzzUrl", "/" + room + "/zzz/");
                m.put("showHideDone", store.showHideDone(room));
                m.put("showMerchant", store.showMerchant(room));
                m.put("showAddress", store.showAddress(room));
                m.put("showFile", store.showFile(room));
                m.put("showTakeNumber", store.showTakeNumber(room));
                m.put("showWc", store.showWc(room));
                m.put("showBrandSummary", store.showBrandSummary(room));
                m.put("showFollower", store.showFollower(room));
                m.put("showWarehouse", store.showWarehouse(room));
                m.put("showFudai", store.showFudai(room));
                m.put("showDxt", store.showMall(room, "dxt"));
                m.put("showFsg", store.showMall(room, "fsg"));
                m.put("showZds", store.showMall(room, "zds"));
                m.put("showBps", store.showMall(room, "bps"));
                rooms.add(m);
            }
        }
        return ResponseEntity.ok(rooms);
    }

    /** 更新房间设置（目前仅 showHideDone，后续可扩展） */
    @PostMapping("/api/rooms/settings")
    public ResponseEntity<Map<String, Object>> updateSettings(@RequestBody Map<String, Object> body) throws Exception {
        Object keyObj = body == null ? null : body.get("key");
        String key = keyObj == null ? null : keyObj.toString();
        if (!ok(key)) {
            return forbidden();
        }
        Object roomObj = body == null ? null : body.get("room");
        String room = roomObj == null ? null : roomObj.toString();
        String s = RoomStore.validate(room);
        if (s == null || !store.exists(s)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("error", "房间不存在: " + room);
            return ResponseEntity.badRequest().body(m);
        }
        Map<String, Object> settings = store.settings(s);
        if (body.containsKey("showHideDone")) {
            Object v = body.get("showHideDone");
            settings.put("showHideDone", (v instanceof Boolean) ? (Boolean) v : true);
        }
        if (body.containsKey("showMerchant")) {
            Object v = body.get("showMerchant");
            settings.put("showMerchant", (v instanceof Boolean) ? (Boolean) v : false);
        }
        if (body.containsKey("showAddress")) {
            Object v = body.get("showAddress");
            settings.put("showAddress", (v instanceof Boolean) ? (Boolean) v : false);
        }
        if (body.containsKey("showFile")) {
            Object v = body.get("showFile");
            settings.put("showFile", (v instanceof Boolean) ? (Boolean) v : true);
        }
        if (body.containsKey("showTakeNumber")) {
            Object v = body.get("showTakeNumber");
            settings.put("showTakeNumber", (v instanceof Boolean) ? (Boolean) v : false);
        }
        if (body.containsKey("showWc")) {
            Object v = body.get("showWc");
            settings.put("showWc", (v instanceof Boolean) ? (Boolean) v : false);
        }
        if (body.containsKey("showBrandSummary")) {
            Object v = body.get("showBrandSummary");
            settings.put("showBrandSummary", (v instanceof Boolean) ? (Boolean) v : false);
        }
        if (body.containsKey("showFollower")) {
            Object v = body.get("showFollower");
            settings.put("showFollower", (v instanceof Boolean) ? (Boolean) v : false);
        }
        if (body.containsKey("showWarehouse")) {
            Object v = body.get("showWarehouse");
            settings.put("showWarehouse", (v instanceof Boolean) ? (Boolean) v : false);
        }
        if (body.containsKey("showFudai")) {
            Object v = body.get("showFudai");
            settings.put("showFudai", (v instanceof Boolean) ? (Boolean) v : false);
        }
        // 各商城显隐（默认 false 不显示）：DXT / FSG / ZDS / BPS
        String[] mallFields = {"showDxt", "showFsg", "showZds", "showBps"};
        for (String f : mallFields) {
            if (body.containsKey(f)) {
                Object v = body.get(f);
                settings.put(f, (v instanceof Boolean) ? (Boolean) v : false);
            }
        }
        store.saveSettings(s, settings);
        log.info("更新房间设置：{} {}", s, settings);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        m.put("room", s);
        m.put("showHideDone", settings.get("showHideDone"));
        m.put("showMerchant", settings.get("showMerchant"));
        m.put("showAddress", settings.get("showAddress"));
        m.put("showFile", settings.get("showFile"));
        m.put("showTakeNumber", settings.get("showTakeNumber"));
        m.put("showWc", settings.get("showWc"));
        m.put("showBrandSummary", settings.get("showBrandSummary"));
        m.put("showFollower", settings.get("showFollower"));
        m.put("showWarehouse", settings.get("showWarehouse"));
        m.put("showFudai", settings.get("showFudai"));
        m.put("showDxt", settings.get("showDxt"));
        m.put("showFsg", settings.get("showFsg"));
        m.put("showZds", settings.get("showZds"));
        m.put("showBps", settings.get("showBps"));
        return ResponseEntity.ok(m);
    }

    private boolean ok(String key) {
        boolean pass = adminKey != null && !adminKey.isEmpty() && adminKey.equals(key);
        if (!pass) {
            // 排查用：把（错误的）输入原样记下来，方便看出是拼错 / 多了空格 / 大小写
            log.warn("房间管理口令错误：输入口令=[{}]（长度={}，期望长度={}）",
                    key == null ? "<null>" : key, key == null ? 0 : key.length(),
                    adminKey == null ? 0 : adminKey.length());
        }
        return pass;
    }

    private ResponseEntity<Map<String, Object>> forbidden() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("error", "口令错误");
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(m);
    }
}
