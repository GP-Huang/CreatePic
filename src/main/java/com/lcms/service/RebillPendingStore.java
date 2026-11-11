package com.lcms.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 改单（删除-重报）进行中的草稿：记录「哪个账号在什么时刻被删了哪些记录、什么时候到期」。
 * 存 JSON 文件，避免为临时状态多加一张表；进程重启也能继续计时。
 */
@Component
public class RebillPendingStore {

    private static final Logger log = LogManager.getLogger(RebillPendingStore.class);
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final ObjectMapper mapper = new ObjectMapper();
    private final Path file;
    private final List<Map<String, Object>> items = new ArrayList<>();

    public RebillPendingStore(@Value("${lcms.rebill-file:./data/lcms/rebill_pending.json}") String path) {
        this.file = Paths.get(path);
        load();
    }

    private synchronized void load() {
        try {
            if (!Files.exists(file)) {
                return;
            }
            String json = Files.readString(file);
            if (json == null || json.isBlank()) {
                return;
            }
            List<Map<String, Object>> list = mapper.readValue(json,
                    mapper.getTypeFactory().constructCollectionType(List.class, Map.class));
            items.clear();
            items.addAll(list);
        } catch (Exception e) {
            log.warn("读取改单草稿失败（按空处理）：{}", e.getMessage());
        }
    }

    private synchronized void save() {
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, mapper.writeValueAsString(items));
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) {
            log.warn("写入改单草稿失败：{}", e.getMessage());
        }
    }

    public synchronized List<Map<String, Object>> list() {
        return new ArrayList<>(items);
    }

    public synchronized Map<String, Object> find(Long accountId) {
        for (Map<String, Object> m : items) {
            Object v = m.get("accountId");
            if (v != null && accountId != null && accountId.toString().equals(v.toString())) {
                return m;
            }
        }
        return null;
    }

    public synchronized void put(Long accountId, String user, String accountNo, String deletedAt, LocalDateTime expireAt) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("accountId", accountId);
        m.put("user", user);
        m.put("accountNo", accountNo);
        m.put("deletedAt", deletedAt);
        m.put("expireAt", expireAt.format(FMT));
        m.put("createdAt", LocalDateTime.now().format(FMT));
        items.removeIf(x -> accountId != null && accountId.toString().equals(String.valueOf(x.get("accountId"))));
        items.add(m);
        save();
    }

    public synchronized void touch(Long accountId, LocalDateTime expireAt) {
        Map<String, Object> m = find(accountId);
        if (m == null) {
            return;
        }
        m.put("expireAt", expireAt.format(FMT));
        save();
    }

    public synchronized void remove(Long accountId) {
        items.removeIf(x -> accountId != null && accountId.toString().equals(String.valueOf(x.get("accountId"))));
        save();
    }

    /** 已到期的草稿 */
    public synchronized List<Map<String, Object>> expired(LocalDateTime now) {
        List<Map<String, Object>> list = new ArrayList<>();
        String nowStr = now.format(FMT);
        for (Map<String, Object> m : items) {
            Object exp = m.get("expireAt");
            if (exp != null && exp.toString().compareTo(nowStr) <= 0) {
                list.add(m);
            }
        }
        return list;
    }
}
