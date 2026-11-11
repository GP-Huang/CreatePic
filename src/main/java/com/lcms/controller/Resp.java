package com.lcms.controller;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 统一 JSON 响应工具。
 */
public final class Resp {

    private Resp() {
    }

    public static Map<String, Object> ok() {
        return ok(null);
    }

    public static Map<String, Object> ok(Object data) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        m.put("data", data);
        return m;
    }

    public static Map<String, Object> err(String msg) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", false);
        m.put("msg", msg);
        return m;
    }
}
