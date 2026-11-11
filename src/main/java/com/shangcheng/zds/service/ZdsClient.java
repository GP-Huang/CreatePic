package com.shangcheng.zds.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;

/**
 * zds（电商工作系统）上游接口客户端。
 * 统一响应 {code, data, msg}，成功 code = 200，未登录 code = 1001。
 *
 * 已逆向确认的接口：
 *  POST /login                      -> form {username, password, from_uid}，成功 {code:200, data:{token}}
 *  GET  /user/getInfo               -> header Authorization: Bearer <token>，校验登录态
 *  GET  /user/chainTransferLog/index-> 高佣产品库，{code:200, data:{items:[...], pageInfo:{total}}}
 */
@Component
public class ZdsClient {

    private final WebClient.Builder wb;
    private final ObjectMapper mapper = new ObjectMapper();
    private final String baseUrl;

    public ZdsClient(WebClient.Builder wb,
                     @Value("${zds.base-url:https://api.subsidy.product.fudai.life}") String baseUrl) {
        this.wb = wb;
        this.baseUrl = baseUrl;
    }

    /** 账号密码直登（无验证码）。from_uid 为代理子域标识，例如 w5g5wr74gn */
    public JsonNode login(String username, String password, String fromUid) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("username", username);
        form.add("password", password);
        form.add("from_uid", fromUid == null ? "" : fromUid);
        WebClient.ResponseSpec resp = wb.baseUrl(baseUrl).build().post()
                .uri("/login")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(BodyInserters.fromFormData(form))
                .retrieve();
        return toRoot(resp, "POST", "/login");
    }

    public JsonNode getUserInfo(String token) {
        return request(HttpMethod.GET, "/user/getInfo", null, token);
    }

    /** 高佣产品库搜索：product_id_or_name 支持关键词或抖音链接 */
    public JsonNode searchItems(String token, String keyword, int page, int pageSize) {
        UriComponentsBuilder b = UriComponentsBuilder.fromHttpUrl(baseUrl)
                .path("/user/chainTransferLog/index")
                .queryParam("page", page)
                .queryParam("pageSize", pageSize)
                .queryParam("order_field", 2);
        if (keyword != null && !keyword.isBlank()) {
            b = b.queryParam("product_id_or_name", keyword);
        }
        URI uri = b.build().encode().toUri();
        WebClient.ResponseSpec resp = wb.baseUrl(baseUrl).build().get()
                .uri(uri)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .retrieve();
        return toRoot(resp, "GET", "/user/chainTransferLog/index");
    }

    /** 商品排行榜（orderRanking）：type=2。返回完整 root（data.items[]）。 */
    public JsonNode orderRanking(String token, int type) {
        URI uri = UriComponentsBuilder.fromHttpUrl(baseUrl)
                .path("/user/order/orderRanking")
                .queryParam("type", type)
                .build().encode().toUri();
        WebClient.ResponseSpec resp = wb.baseUrl(baseUrl).build().get()
                .uri(uri)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .retrieve();
        return toRoot(resp, "GET", "/user/order/orderRanking");
    }

    /** 报单记录列表：按订单号查询。返回完整 root（data.items[]）。 */
    public JsonNode reportRecordIndex(String token, String tradeId) {
        URI uri = UriComponentsBuilder.fromHttpUrl(baseUrl)
                .path("/user/reportRecord/index")
                .queryParam("trade_id", tradeId)
                .queryParam("page", 1)
                .queryParam("pageSize", 10)
                .build().encode().toUri();
        WebClient.ResponseSpec resp = wb.baseUrl(baseUrl).build().get()
                .uri(uri)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .retrieve();
        return toRoot(resp, "GET", "/user/reportRecord/index");
    }

    /** 提交/认领报单（body 格式上游未公开，先用 form 提交 trade_id，失败不影响查单）。 */
    public JsonNode reportRecordCommit(String token, String tradeId) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("trade_id", tradeId);
        return request(HttpMethod.POST, "/user/reportRecord/commit", form, token);
    }

    private JsonNode request(HttpMethod method, String uri, MultiValueMap<String, String> form, String token) {
        WebClient.RequestBodySpec spec = wb.baseUrl(baseUrl).build().method(method).uri(uri);
        if (form != null) {
            spec.contentType(MediaType.APPLICATION_FORM_URLENCODED).body(BodyInserters.fromFormData(form));
        }
        if (token != null && !token.isBlank()) {
            spec.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return toRoot(spec.retrieve(), method.name(), uri);
    }

    private JsonNode toRoot(WebClient.ResponseSpec resp, String method, String uri) {
        String json;
        try {
            json = resp.bodyToMono(String.class).block();
        } catch (Exception e) {
            throw new IllegalArgumentException("调用zds接口失败(" + method + " " + uri + "): " + e.getMessage(), e);
        }

        try {
            JsonNode root = mapper.readTree(json);
            int code = root.path("code").asInt(-1);
            String msg = root.path("msg").asText("");
            if (code != 200) {
                throw new IllegalArgumentException("zds返回错误[" + code + "]: " + msg);
            }
            return root;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("解析zds响应失败: " + e.getMessage(), e);
        }
    }
}
