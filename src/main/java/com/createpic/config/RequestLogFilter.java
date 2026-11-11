package com.createpic.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 请求日志过滤器：记录所有进入后端的请求（方法 + URI）。
 * 用于判断「请求到底有没有到达后端」——如果某个文件上传失败但这里没有对应日志，
 * 说明请求在后端之前（浏览器/网络/代理）就断了。
 */
@Component
@Order(1)
public class RequestLogFilter extends OncePerRequestFilter {

    private static final Logger log = LogManager.getLogger(RequestLogFilter.class);

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String method = request.getMethod();
        String uri = request.getRequestURI();
        if (uri.startsWith("/api/zzz")) {
            // 中转站相关请求：INFO 级别，带 Content-Length
            log.info("收到请求：{} {}（Content-Length={}）", method, uri, request.getContentLengthLong());
        } else {
            // 其它请求：DEBUG 级别，避免刷屏
            log.debug("收到请求：{} {}", method, uri);
        }
        filterChain.doFilter(request, response);
    }
}
