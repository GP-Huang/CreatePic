package com.shangcheng.bps.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * BPS（bpsheab）上游接口客户端。
 *
 * 已逆向确认：
 *  POST /account/account/login                               -> {errCode:0, data:{auth, account:{id}}}
 *  GET  /mall/klLiveRoomProduct/queryKlLiveRoomProductQdH5Page -> {errCode:0, data:{total, records:[...]}}
 *  GET  /mall/klLiveRoomProduct/getBrandList                  -> {errCode:0, data:[品牌名...]}
 *  GET  /mall/klProductCategory/queryKlProductCategoryPage     -> {errCode:0, data:{records:[...]}}
 *
 * 统一响应 {errCode, errMsg, data}，errCode=0 成功。
 */
@Component
public class BpsClient {

    private final WebClient.Builder wb;
    private final ObjectMapper mapper = new ObjectMapper();
    private final String baseUrl;

    public BpsClient(WebClient.Builder wb,
                     @Value("${bps.base-url:https://api.bpshe.com/}") String baseUrl) {
        this.wb = wb;
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl : baseUrl + "/";
    }

    /** 账号密码登录，返回整个 data（含 auth / account） */
    public JsonNode login(String mobile, String password) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("loginType", "password");
        body.put("mobile", mobile);
        body.put("password", password);
        URI uri = URI.create(baseUrl + "account/account/login");
        WebClient.RequestBodySpec spec = wb.baseUrl(baseUrl).build().post().uri(uri)
                .header("AppId", "vh")
                .header("osType", "h5")
                .contentType(MediaType.APPLICATION_JSON);
        return toData(spec.bodyValue(body).retrieve(), "POST " + uri);
    }

    /**
     * 直播间商品分页。
     *
     * @param brandName    精确品牌过滤（可空）
     * @param liveRoomName 精确直播间名过滤（可空）
     * @param categoryId   品类过滤（可空）
     */
    public JsonNode catalogPage(String token, String userId, String brandName, String liveRoomName,
                                String categoryId, int current, int pageSize) {
        UriComponentsBuilder b = UriComponentsBuilder.fromHttpUrl(baseUrl + "mall/klLiveRoomProduct/queryKlLiveRoomProductQdH5Page")
                .queryParam("current", current)
                .queryParam("pageSize", pageSize);
        if (brandName != null && !brandName.isBlank()) {
            b.queryParam("brandName", brandName.trim());
        }
        if (liveRoomName != null && !liveRoomName.isBlank()) {
            b.queryParam("liveRoomName", liveRoomName.trim());
        }
        if (categoryId != null && !categoryId.isBlank()) {
            b.queryParam("categoryId", categoryId.trim());
        }
        URI uri = b.build().encode().toUri();
        return toData(wb.baseUrl(baseUrl).build().get().uri(uri).headers(h -> headers(h, token, userId)).retrieve(),
                "GET " + uri);
    }

    /** 品牌名列表（实测 7016 个，无分页） */
    public JsonNode brandList(String token, String userId) {
        URI uri = URI.create(baseUrl + "mall/klLiveRoomProduct/getBrandList");
        return toData(wb.baseUrl(baseUrl).build().get().uri(uri).headers(h -> headers(h, token, userId)).retrieve(),
                "GET " + uri);
    }

    /** 品类分页 */
    public JsonNode categoryPage(String token, String userId) {
        URI uri = UriComponentsBuilder.fromHttpUrl(baseUrl + "mall/klProductCategory/queryKlProductCategoryPage")
                .queryParam("current", 1).queryParam("size", 50).build().encode().toUri();
        return toData(wb.baseUrl(baseUrl).build().get().uri(uri).headers(h -> headers(h, token, userId)).retrieve(),
                "GET " + uri);
    }

    private static void headers(HttpHeaders h, String token, String userId) {
        h.set("AppId", "vh");
        h.set("osType", "h5");
        if (token != null && !token.isBlank()) {
            h.set("Authorization", token);
        }
        if (userId != null && !userId.isBlank()) {
            h.set("UserId", userId);
        }
    }

    private JsonNode toData(WebClient.ResponseSpec resp, String what) {
        String json;
        try {
            json = resp.bodyToMono(String.class).block();
        } catch (Exception e) {
            throw new IllegalArgumentException("调用BPS接口失败(" + what + "): " + e.getMessage(), e);
        }
        if (json == null || json.isBlank()) {
            throw new IllegalArgumentException("调用BPS接口失败(" + what + "): 返回为空");
        }
        try {
            JsonNode root = mapper.readTree(json);
            int code = root.path("errCode").asInt(-1);
            if (code != 0) {
                throw new IllegalArgumentException("BPS接口返回失败(" + what + "): "
                        + root.path("errMsg").asText("errCode=" + code));
            }
            return root.path("data");
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("解析BPS响应失败(" + what + "): " + e.getMessage(), e);
        }
    }
}
