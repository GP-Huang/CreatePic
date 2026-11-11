package com.shangcheng.dxt.service;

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
import java.util.List;
import java.util.Map;

/**
 * dxt（MIRO报单系统）上游接口客户端。
 *
 * 已逆向确认的接口：
 *  GET  /auth/captcha      -> {code:"0000", data:{uuid, img}}
 *  POST /auth/login        -> body {userName, password, code, uuid}，成功 data:{token, refreshToken}
 *  GET  /auth/getUserInfo  -> header Authorization: Bearer <token>，data 为用户信息
 *
 * 统一响应结构 {code, msg, data}，成功 code 为 "0000"。
 */
@Component
public class DxtClient {

    private final WebClient.Builder wb;
    private final ObjectMapper mapper = new ObjectMapper();
    private final String baseUrl;

    public DxtClient(WebClient.Builder wb,
                     @Value("${dxt.base-url:https://ch.miro13141927.com/api}") String baseUrl) {
        this.wb = wb;
        this.baseUrl = baseUrl;
    }

    public JsonNode getCaptcha() {
        return request(HttpMethod.GET, "/auth/captcha", null, null);
    }

    public JsonNode login(String userName, String password, String code, String uuid) {
        Map<String, Object> body = Map.of(
                "userName", userName,
                "password", password,
                "code", code,
                "uuid", uuid);
        return request(HttpMethod.POST, "/auth/login", body, null);
    }

    public JsonNode getUserInfo(String token) {
        return request(HttpMethod.GET, "/auth/getUserInfo", null, token);
    }

    public JsonNode searchItems(String token, String keyword, String categoryId, String brandId,
                                String sort, int current, int size, String favorite) {
        URI uri = UriComponentsBuilder.fromHttpUrl(baseUrl)
                .path("/catalog/items")
                .queryParam("current", current)
                .queryParam("size", size)
                .queryParam("categoryId", blankToEmpty(categoryId))
                .queryParam("brandId", blankToEmpty(brandId))
                .queryParam("keyword", blankToEmpty(keyword))
                .queryParam("sort", (sort == null || sort.isBlank()) ? "commission" : sort)
                .queryParam("favorite", blankToEmpty(favorite))
                .build()
                .encode()
                .toUri();
        WebClient.ResponseSpec resp = wb.baseUrl(baseUrl).build().get()
                .uri(uri)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .retrieve();
        return toData(resp, "GET", "/catalog/items");
    }

    /** 订单认领查询：body 为订单号字符串数组，返回 data（数组）。 */
    public JsonNode claimSearch(String token, List<String> orderIds) {
        return requestList(HttpMethod.POST, "/orders/claim/search", orderIds, token);
    }

    /** 订单认领报单（提交）：body 为订单号字符串数组，返回 data（数组）。 */
    public JsonNode claimReport(String token, List<String> orderIds) {
        return requestList(HttpMethod.POST, "/orders/claim/report", orderIds, token);
    }

    private JsonNode requestList(HttpMethod method, String uri, List<String> body, String token) {
        WebClient.RequestBodySpec spec = wb.baseUrl(baseUrl).build().method(method).uri(uri);
        if (body != null) {
            spec.contentType(MediaType.APPLICATION_JSON).bodyValue(body);
        }
        if (token != null && !token.isBlank()) {
            spec.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return toData(spec.retrieve(), method.name(), uri);
    }

    private JsonNode request(HttpMethod method, String uri, Map<String, Object> body, String token) {
        WebClient.RequestBodySpec spec = wb.baseUrl(baseUrl).build().method(method).uri(uri);
        if (body != null) {
            spec.contentType(MediaType.APPLICATION_JSON).bodyValue(body);
        }
        if (token != null && !token.isBlank()) {
            spec.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return toData(spec.retrieve(), method.name(), uri);
    }

    private JsonNode toData(WebClient.ResponseSpec resp, String method, String uri) {
        String json;
        try {
            json = resp.bodyToMono(String.class).block();
        } catch (Exception e) {
            throw new IllegalArgumentException("调用dxt接口失败(" + method + " " + uri + "): " + e.getMessage(), e);
        }

        try {
            JsonNode root = mapper.readTree(json);
            String code = root.path("code").asText();
            String msg = root.path("msg").asText("");
            if (!"0000".equals(code)) {
                throw new IllegalArgumentException("dxt返回错误[" + code + "]: " + msg);
            }
            return root.path("data");
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("解析dxt响应失败: " + e.getMessage(), e);
        }
    }

    private static String blankToEmpty(String s) {
        return s == null ? "" : s;
    }
}
