package com.shangcheng.fsg.service;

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
import java.util.List;
import java.util.Map;

/**
 * fsg（AdTouch电商工作平台-分销端）上游接口客户端。
 * 基于 RuoYi 框架，统一前缀 /prod-api，响应 {code, msg, ...}，成功 code = 200。
 *
 * 已逆向确认的接口：
 *  GET  /prod-api/captchaImage             -> {code:200, img(base64), uuid, captchaEnabled}
 *  POST /prod-api/login                    -> body {username, password, code, uuid, rid}，成功 {code:200, token}
 *  GET  /prod-api/getInfo                  -> header Authorization: Bearer <token>，校验登录态
 *  GET  /prod-api/product/repository/list  -> 选品库（直播间/口令/佣金），{code:200, rows:[...], total}
 */
@Component
public class FsgClient {

    private final WebClient.Builder wb;
    private final ObjectMapper mapper = new ObjectMapper();
    private final String baseUrl;

    public FsgClient(WebClient.Builder wb,
                     @Value("${fsg.base-url:https://ats.lanjingads.com}") String baseUrl) {
        this.wb = wb;
        this.baseUrl = baseUrl;
    }

    public JsonNode getCaptcha() {
        return request(HttpMethod.GET, "/prod-api/captchaImage", null, null);
    }

    /** 子账号登录：username=子账号名称, rid=主账号ID, code=验证码, uuid=验证码标识 */
    public JsonNode login(String username, String password, String code, String uuid, String rid) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("username", username);
        body.put("password", password);
        body.put("code", code);
        body.put("uuid", uuid);
        body.put("rid", rid);
        return request(HttpMethod.POST, "/prod-api/login", body, null);
    }

    public JsonNode getUserInfo(String token) {
        return request(HttpMethod.GET, "/prod-api/getInfo", null, token);
    }

    /** 选品库搜索：kw=关键词, bid=品牌id, cid=分类id, sort=C佣金比例/T最新 */
    public JsonNode searchItems(String token, String keyword, String brandId, String categoryId,
                                String sort, int pageNum, int pageSize) {
        UriComponentsBuilder b = UriComponentsBuilder.fromHttpUrl(baseUrl)
                .path("/prod-api/product/repository/list")
                .queryParam("pageNum", pageNum)
                .queryParam("pageSize", pageSize)
                .queryParam("sort", (sort == null || sort.isBlank()) ? "C" : sort);
        // 空值必须省略参数：上游会把 bid/cid 当数字解析，传 "" 会报 For input string
        if (keyword != null && !keyword.isBlank()) {
            b = b.queryParam("kw", keyword);
        }
        if (brandId != null && !brandId.isBlank()) {
            b = b.queryParam("bid", brandId);
        }
        if (categoryId != null && !categoryId.isBlank()) {
            b = b.queryParam("cid", categoryId);
        }
        URI uri = b.build()
                .encode()
                .toUri();
        WebClient.ResponseSpec resp = wb.baseUrl(baseUrl).build().get()
                .uri(uri)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .retrieve();
        return toRoot(resp, "GET", "/product/repository/list");
    }

    /** 报单查询：body 为订单号字符串数组。返回完整 root（data 在 root.path("data")）。 */
    public JsonNode reportList(String token, List<String> orderIds) {
        WebClient.RequestBodySpec spec = wb.baseUrl(baseUrl).build().post()
                .uri("/prod-api/orders/report/list");
        spec.contentType(MediaType.APPLICATION_JSON).bodyValue(orderIds);
        spec.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        return toRoot(spec.retrieve(), "POST", "/orders/report/list");
    }

    private JsonNode request(HttpMethod method, String uri, Map<String, Object> body, String token) {
        WebClient.RequestBodySpec spec = wb.baseUrl(baseUrl).build().method(method).uri(uri);
        if (body != null) {
            spec.contentType(MediaType.APPLICATION_JSON).bodyValue(body);
        }
        if (token != null && !token.isBlank()) {
            spec.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return toRoot(spec.retrieve(), method.name(), uri);
    }

    /** 返回完整 JSON（RuoYi 不同接口字段位置不同：login 的 token、captcha 的 uuid 都在顶层） */
    private JsonNode toRoot(WebClient.ResponseSpec resp, String method, String uri) {
        String json;
        try {
            json = resp.bodyToMono(String.class).block();
        } catch (Exception e) {
            throw new IllegalArgumentException("调用fsg接口失败(" + method + " " + uri + "): " + e.getMessage(), e);
        }

        try {
            JsonNode root = mapper.readTree(json);
            int code = root.path("code").asInt(-1);
            String msg = root.path("msg").asText("");
            if (code != 200) {
                throw new IllegalArgumentException("fsg返回错误[" + code + "]: " + msg);
            }
            return root;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("解析fsg响应失败: " + e.getMessage(), e);
        }
    }
}
