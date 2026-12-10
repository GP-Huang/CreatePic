package com.shangcheng.zds.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.shangcheng.zds.store.ZdsSessionStore;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * zds（电商工作系统）登录业务：
 * 无验证码，账号密码直登。login() 用配置的账号密码 + from_uid 调上游登录，保存 token。
 */
@Service
public class ZdsAuthService {

    private static final Logger log = LogManager.getLogger(ZdsAuthService.class);

    private final ZdsClient client;
    private final ZdsSessionStore sessionStore;
    private final String username;
    private final String password;
    private final String fromUid;

    public ZdsAuthService(ZdsClient client,
                          ZdsSessionStore sessionStore,
                          @Value("${zds.username:}") String username,
                          @Value("${zds.password:}") String password,
                          @Value("${zds.from-uid:}") String fromUid) {
        this.client = client;
        this.sessionStore = sessionStore;
        this.username = username;
        this.password = password;
        this.fromUid = fromUid;
    }

    public Map<String, Object> login() {
        if (username == null || username.isBlank() || password == null || password.isBlank()) {
            throw new IllegalArgumentException("未配置zds账号/密码（zds.username / zds.password）");
        }
        JsonNode root = client.login(username.trim(), password, fromUid);
        String token = root.path("data").path("token").asText();
        if (token.isBlank()) {
            throw new IllegalArgumentException("登录失败：上游未返回 token");
        }
        sessionStore.save(token);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("success", true);
        return result;
    }

    public Map<String, Object> status() {
        Map<String, Object> m = new LinkedHashMap<>();
        boolean loggedIn = false;
        String token = sessionStore.getToken();
        if (token != null && !token.isBlank()) {
            try {
                client.getUserInfo(token);
                loggedIn = true;
            } catch (Exception e) {
                log.warn("登录态已失效：{}", e.getMessage());
            }
        }
        m.put("loggedIn", loggedIn);
        return m;
    }

    public Map<String, Object> searchItems(String keyword, int current, int size) {
        String token = requireToken();
        JsonNode root = client.searchItems(token, keyword, current, size);
        JsonNode data = root.path("data");

        List<Map<String, Object>> items = new ArrayList<>();
        JsonNode arr = data.path("items");
        if (arr.isArray()) {
            for (JsonNode rec : arr) {
                // ad_type=1 是普通店铺，不符合要求；ad_type=2 才是直播间
                if (rec.path("ad_type").asInt(0) != 2) {
                    continue;
                }
                Map<String, Object> m = new LinkedHashMap<>();
                String shop = rec.path("author_name").asText("");  // 直播间名
                if (shop.isBlank()) {
                    shop = rec.path("shop_name").asText("");
                }
                m.put("shopName", shop);
                m.put("commissionRate", rec.path("commission_split").asDouble(0));
                m.put("shareLink", rec.path("wechat_url").asText(""));
                m.put("expireTime", trimSeconds(rec.path("expire_time").asText("")));
                m.put("brand", rec.path("shop_name").asText(""));  // 品牌
                m.put("productId", rec.path("product_id").asText(""));  // 商品 id（19 位；上游 id 是转链记录 id）
                m.put("recordId", rec.path("id").asText(""));
                m.put("title", rec.path("title").asText(""));
                items.add(m);
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", data.path("pageInfo").path("total").asInt(0));
        result.put("items", items);
        return result;
    }

    /** 商品排行榜（作为商城页本地库优先搜索）：type=2，返回统一结构的 items。 */
    public Map<String, Object> rankingList(int type) {
        String token = requireToken();
        JsonNode root = client.orderRanking(token, type);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", parseRanking(root.path("data").path("items")));
        return result;
    }

    /**
     * 排行榜候选（店铺口令刷新用）：只保留刷新需要的字段。
     * 热门加入的店铺刷新时只走这个接口，因为排行榜没有 productId，只能靠「店名 + 标题」定位。
     */
    public List<Map<String, String>> rankingCandidates() {
        String token = requireToken();
        JsonNode root = client.orderRanking(token, 2);
        List<Map<String, String>> list = new ArrayList<>();
        for (Map<String, Object> r : parseRanking(root.path("data").path("items"))) {
            Map<String, String> m = new LinkedHashMap<>();
            m.put("shopName", objStr(r.get("shopName")));
            m.put("title", objStr(r.get("title")));
            m.put("shareLink", objStr(r.get("shareLink")));
            m.put("expireTime", objStr(r.get("expireTime")));
            m.put("commissionRate", objStr(r.get("commissionRate")));
            list.add(m);
        }
        return list;
    }

    private static String objStr(Object v) {
        return v == null ? "" : String.valueOf(v);
    }

    /** 排行榜 items 解析（过滤店铺类口令 + 按 店名|口令 去重），页面与刷新共用 */
    private static List<Map<String, Object>> parseRanking(JsonNode arr) {
        List<Map<String, Object>> items = new ArrayList<>();
        if (arr == null || !arr.isArray()) {
            return items;
        }
        Set<String> seen = new HashSet<>();
        for (JsonNode rec : arr) {
            // copyContent 含「店铺」的是店铺类口令，不符合要求，不进本地库
            if (rec.path("copyContent").asText("").contains("店铺")) {
                continue;
            }
            // 同一 author_name + wechat_url 是重复数据，去重
            String author = rec.path("author_name").asText("");
            String wechat = rec.path("wechat_url").asText("");
            if (!seen.add(author + "|" + wechat)) {
                continue;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("shopName", author);  // 直播间名在 author_name
            m.put("productId", "");     // 排行榜没有商品 id
            m.put("title", rec.path("title").asText(""));
            m.put("commissionRate", rec.path("commission_rate").asDouble(0));
            m.put("shareLink", wechat);
            m.put("expireTime", trimSeconds(rec.path("expire_time").asText("")));
            m.put("brand", rec.path("shop_name").asText(""));  // 品牌在 shop_name
            m.put("orderNum", rec.path("order_num").asText(""));
            m.put("price", rec.path("price").asText(""));
            m.put("commission", rec.path("commission").asText(""));
            items.add(m);
        }
        return items;
    }

    private String requireToken() {
        String token = sessionStore.getToken();
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("请先登录");
        }
        return token;
    }

    /** 当前登录 token（无登录返回 null，供报单等服务复用） */
    public String currentToken() {
        return sessionStore.getToken();
    }

    /**
     * 刷新店铺口令：按关键词搜索，返回候选 [{shopName, productId, recordId, title, shareLink, expireTime, commissionRate}]。
     * 注意：上游 id = 转链记录 id（每次重新生成口令会变），product_id 才是真正的商品 id（19 位）。
     * 同一直播间名会返回多个商品，挑选由调用方按「佣金高 → 失效最晚」决定。
     */
    public List<Map<String, String>> refreshCandidates(String keyword) {
        String token = requireToken();
        JsonNode root = client.searchItems(token, keyword, 1, 50);
        JsonNode data = root.path("data");
        List<Map<String, String>> list = new ArrayList<>();
        JsonNode arr = data.path("items");
        if (arr.isArray()) {
            for (JsonNode rec : arr) {
                // 直播间名在 author_name（与列表/搜索口径一致），shop_name 是品牌
                String shop = rec.path("author_name").asText("");
                if (shop.isBlank()) {
                    shop = rec.path("shop_name").asText("");
                }
                Map<String, String> m = new LinkedHashMap<>();
                m.put("shopName", shop);
                m.put("productId", rec.path("product_id").asText(""));
                m.put("recordId", rec.path("id").asText(""));
                m.put("title", rec.path("title").asText(""));
                m.put("shareLink", rec.path("wechat_url").asText(""));
                m.put("expireTime", trimSeconds(rec.path("expire_time").asText("")));
                m.put("commissionRate", rec.path("commission_split").asText(""));
                list.add(m);
            }
        }
        return list;
    }

    private static String trimSeconds(String t) {
        if (t == null) {
            return "";
        }
        t = t.trim();
        return t.length() > 16 ? t.substring(0, 16) : t;
    }
}
