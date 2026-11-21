package com.createpic.controller;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.HashMap;
import java.util.Map;

/**
 * 全局异常处理：把业务错误信息友好地返回给前端，并记录日志方便排查
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LogManager.getLogger(GlobalExceptionHandler.class);

    /** 上传文件超过大小限制（发生在进入 Controller 之前的 multipart 解析阶段） */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, Object>> handleMaxUpload(MaxUploadSizeExceededException e) {
        log.warn("上传文件超过大小限制：{}", e.getMessage());
        Map<String, Object> body = new HashMap<>();
        body.put("error", "文件超过大小限制");
        return ResponseEntity.badRequest().body(body);
    }

    /**
     * 业务校验失败（口令错误、参数不合法、越权等）：这是「用户输入问题」，不是系统异常。
     * 只记一行 WARN、**不打堆栈**，避免刷满 ERROR 日志。
     */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> handleBadRequest(IllegalArgumentException e) {
        log.warn("请求被拒绝：{}", e.getMessage());
        Map<String, Object> body = new HashMap<>();
        body.put("error", e.getMessage() == null ? "参数不合法" : e.getMessage());
        return ResponseEntity.badRequest().body(body);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handle(Exception e) {
        if (e instanceof NoResourceFoundException) {
            // robots.txt / favicon 等静态资源 404，属正常噪音，不打 ERROR
            log.debug("静态资源不存在：{}", e.getMessage());
        } else {
            log.error("请求处理异常：{}", e.getMessage(), e);
        }
        Map<String, Object> body = new HashMap<>();
        body.put("error", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        return ResponseEntity.badRequest().body(body);
    }
}
