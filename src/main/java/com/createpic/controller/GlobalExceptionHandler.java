package com.createpic.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.HashMap;
import java.util.Map;

/**
 * 全局异常处理：把业务错误信息友好地返回给前端
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handle(Exception e) {
        Map<String, Object> body = new HashMap<>();
        body.put("error", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        return ResponseEntity.badRequest().body(body);
    }
}
