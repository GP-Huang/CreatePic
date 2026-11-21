package com.shangcheng.bps.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.shangcheng.bps.store.BpsSessionStore;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * BPS 业务：自动登录 + 选品搜索 + 报单（查 / 报 / 记录）。
 *
 * 平台没有模糊搜索接口（keyword 参数无效），搜索策略：
 *  ① brandName 精确匹配 → ② liveRoomName 精确匹配 → ③ 拉前 4 页（200 条）本地 contains 匹配
 * 结果按 liveRoomName（直播间 = 店铺）去重，同一直播间保留有效期最新的一条。
 *
 * 上游 commissionRate 为 null → 对外统一返回 0（页面显示 0%）。
 * 报单只传订单号；errCode=0 只代表请求成功，成功与否看返回的有效/重复/无效计数。
 */
@Service
public class BpsAuthService {

    private static final Logger log = LogManager.getLogger(BpsAuthService.class);

    /** 上游单页上限（pageSize 实测 50 可用） */
    private static final int PAGE_SIZE = 50;
    /** 模糊搜索时最多拉多少页（本地过滤） */
    private static final int SEARCH_PAGES = 4;

    private final BpsClient client;
    private final BpsSessionStore sessionStore;
    private final String username;
    private final String password;

    public BpsAuthService(BpsClient client,
                          BpsSessionStore sessionStore,
                          @Value("${bps.username:}") String username,
                          @Value("${bps.password:}") String password) {
        this.client = client;
        this.sessionStore = sessionStore;
        this.username = username;
        this.password = password;
    }

    /** 当前登录状态（不探测上游，避免每次刷新都打请求） */
    public Map<String, Object> status() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("loggedIn", sessionStore.isLoggedIn());
        m.put("username", username == null ? "" : username);
        return m;
    }

    /** 确保有 token：没有就自动登录一次 */
    private void ensureToken() {
        if (sessionStore.isLoggedIn()) {
            return;
        }
        if (username == null || username.isBlank() || password == null || password.isBlank()) {
            throw new IllegalArgumentException("未配置BPS账号/密码（bps.username / bps.password）");
        }
        JsonNode data = client.login(username.trim(), password);
        String auth = data.path("auth").asText("");
        String userId = data.path("account").path("id").asText("");
        if (auth.isBlank()) {
            throw new IllegalArgumentException("登录失败：上游未返回 auth");
        }
        sessionStore.save(auth, userId);
        log.info("BPS 自动登录成功：user={} userId={}", username, userId);
    }

    /** token 可能过期：鉴权类错误时强制重登一次再试 */
    private JsonNode callWithRetry(java.util.function.Function<String[], JsonNode> fn) {
        ensureToken();
        try {
            return fn.apply(new String[]{sessionStore.getToken(), sessionStore.getUserId()});
        } catch (Exception e) {
            log.warn("BPS 调用失败，尝试重新登录后重试：{}", e.getMessage());
            sessionStore.save("", "");
            ensureToken();
            return fn.apply(new String[]{sessionStore.getToken(), sessionStore.getUserId()});
        }
    }

    /**
     * 选品搜索。
     *
     * @param keyword    店铺名 / 品牌 / 品类关键词（可空 = 返回首页列表）
     * @param categoryId 品类 ID（可空）
     */
    public Map<String, Object> catalog(String keyword, String categoryId) {
        String kw = keyword == null ? "" : keyword.trim();
        List<JsonNode> records = new ArrayList<>();

        if (kw.isEmpty()) {
            records.addAll(fetchPage(null, null, categoryId, 1));
            if (records.isEmpty() && categoryId != null && !categoryId.isBlank()) {
                // 品类下第一页为空时补一次不带品类
                records.addAll(fetchPage(null, null, null, 1));
            }
        } else {
            // ① 品牌精确
            records.addAll(fetchPage(kw, null, categoryId, 1));
            // ② 直播间名精确
            if (records.isEmpty()) {
                records.addAll(fetchPage(null, kw, categoryId, 1));
            }
            // ③ 前 N 页本地模糊
            if (records.isEmpty()) {
                for (int p = 1; p <= SEARCH_PAGES; p++) {
                    List<JsonNode> page = fetchPage(null, null, categoryId, p);
                    if (page.isEmpty()) {
                        break;
                    }
                    for (JsonNode r : page) {
                        if (contains(r, kw)) {
                            records.add(r);
                        }
                    }
                    if (page.size() < PAGE_SIZE) {
                        break;
                    }
                }
            }
        }

        Map<String, JsonNode> byRoom = new LinkedHashMap<>();
        for (JsonNode r : records) {
            String room = r.path("liveRoomName").asText("");
            if (room.isEmpty()) {
                continue;
            }
            JsonNode old = byRoom.get(room);
            if (old == null || newer(r, old)) {
                byRoom.put(room, r);
            }
        }

        List<Map<String, Object>> items = new ArrayList<>(byRoom.size());
        for (JsonNode r : byRoom.values()) {
            items.add(toItem(r));
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("total", items.size());
        m.put("items", items);
        return m;
    }

    private List<JsonNode> fetchPage(String brandName, String liveRoomName, String categoryId, int page) {
        JsonNode data = callWithRetry(t -> client.catalogPage(t[0], t[1], brandName, liveRoomName, categoryId, page, PAGE_SIZE));
        JsonNode recs = data.path("records");
        List<JsonNode> list = new ArrayList<>();
        if (recs.isArray()) {
            recs.forEach(list::add);
        }
        return list;
    }

    private static boolean contains(JsonNode r, String kw) {
        String k = kw.toLowerCase();
        return r.path("liveRoomName").asText("").toLowerCase().contains(k)
                || r.path("brandName").asText("").toLowerCase().contains(k)
                || r.path("categoryName").asText("").toLowerCase().contains(k)
                || r.path("productName").asText("").toLowerCase().contains(k);
    }

    /** endTime 更新的一条优先 */
    private static boolean newer(JsonNode a, JsonNode b) {
        String ta = a.path("validEndTime").asText("");
        String tb = b.path("validEndTime").asText("");
        return ta.compareTo(tb) > 0;
    }

    /**
     * 对外只暴露必要字段（不泄露上游内部 id / 录入人 / 佣金明细）。
     * commissionRate 固定 0：上游该字段为 null。
     */
    private Map<String, Object> toItem(JsonNode r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("shopName", r.path("liveRoomName").asText(""));
        m.put("brandName", r.path("brandName").asText(""));
        m.put("categoryName", r.path("categoryName").asText(""));
        m.put("productName", r.path("productName").asText(""));
        m.put("productImg", r.path("mainImage").asText(""));
        m.put("shareLink", r.path("miniapp").asText(""));
        m.put("signalText", r.path("signalPass").asText(""));
        m.put("expireTime", r.path("validEndTime").asText(""));
        m.put("commissionRate", 0);
        return m;
    }

    /** 当前登录 token（无 token 时先尝试自动登录；失败返回 null，供报单/反查复用） */
    public String currentToken() {
        if (sessionStore.isLoggedIn()) {
            return sessionStore.getToken();
        }
        try {
            ensureToken();
        } catch (Exception e) {
            log.warn("BPS 自动登录失败：{}", e.getMessage());
            return null;
        }
        return sessionStore.getToken();
    }

    /** 当前登录账号 ID（BPS 报单的 qdAccountId 就用它） */
    public String currentUserId() {
        return sessionStore.getUserId();
    }
}
