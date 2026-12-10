package com.lcms.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lcms.repository.AddrSlotRepository;
import com.lcms.service.TakeAddressService;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 地址按钮配置（LCMS「地址配置」页 + 取号页数据源）。
 *
 * <p>只负责配置的读写与预览；账号地址的生成在 {@link TakeAddressService}，
 * 配置改动**只对之后新生成的账号生效**（已生成账号的段编号已快照在 {@code lcms_account.addr_codes}）。
 */
@RestController
public class AddrSlotController {

    private static final Logger log = LogManager.getLogger(AddrSlotController.class);

    private final AddrSlotRepository repo;
    private final TakeAddressService takeAddressService;
    private final ObjectMapper json = new ObjectMapper();

    public AddrSlotController(AddrSlotRepository repo, TakeAddressService takeAddressService) {
        this.repo = repo;
        this.takeAddressService = takeAddressService;
    }

    /** 配置列表 + 随机地址个数 + 省市树（页面初始化一次拉全） */
    @GetMapping("/api/lcms/addr-slot/list")
    public Map<String, Object> list() {
        try {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("slots", repo.listAll());
            m.put("randomCount", Math.max(1, repo.countEnabledRandoms()));
            m.put("regions", TakeAddressService.regionTree());
            return Resp.ok(m);
        } catch (Exception e) {
            log.warn("读取地址配置失败：{}", e.getMessage());
            return Resp.err("读取失败：" + e.getMessage());
        }
    }

    /** 按当前配置生成一份预览（不落库），返回整串、段编号、段数 */
    @GetMapping("/api/lcms/addr-slot/preview")
    public Map<String, Object> preview() {
        try {
            return previewResult(takeAddressService.previewBySlots());
        } catch (Exception e) {
            log.warn("地址配置预览失败：{}", e.getMessage());
            return Resp.err("预览失败：" + e.getMessage());
        }
    }

    /**
     * 按**页面当前表单**预览（未保存也能看效果）：request body {@code {slots:[{code,rule},…]}}。
     * 规则与真实生成完全一致（空段跳过），方便先确认地址对不对再保存。
     */
    @SuppressWarnings("unchecked")
    @PostMapping("/api/lcms/addr-slot/preview")
    public Map<String, Object> previewWithBody(@RequestBody Map<String, Object> body) {
        Object slotsObj = body == null ? null : body.get("slots");
        if (!(slotsObj instanceof List<?> list) || list.isEmpty()) {
            return Resp.err("缺少按钮配置");
        }
        try {
            List<Map<String, Object>> slots = new java.util.ArrayList<>();
            for (Object o : list) {
                if (o instanceof Map) {
                    slots.add((Map<String, Object>) o);
                }
            }
            return previewResult(takeAddressService.previewOf(slots));
        } catch (Exception e) {
            log.warn("按表单预览地址失败：{}", e.getMessage());
            return Resp.err("预览失败：" + e.getMessage());
        }
    }

    /** 预览结果：整串 + 编号 + 段数 + 逐段（code / 中文名 / 内容），页面直接渲染即可 */
    private static Map<String, Object> previewResult(TakeAddressService.Generated g) {
        String text = g.text() == null ? "" : g.text();
        String[] segs = text.isBlank() ? new String[0] : text.split("\\|\\|\\|\\|", -1);
        String[] codes = g.codes() == null || g.codes().isBlank() ? new String[0] : g.codes().split(",");
        List<Map<String, Object>> list = new java.util.ArrayList<>();
        for (int i = 0; i < segs.length; i++) {
            String code = i < codes.length ? codes[i].trim() : "";
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("index", i + 1);
            m.put("code", code);
            m.put("label", TakeAddressService.labelOf(code));
            m.put("text", segs[i]);
            list.add(m);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("text", text);
        m.put("codes", g.codes());
        m.put("count", segs.length);
        m.put("segments", list);
        return Resp.ok(m);
    }

    /**
     * 整批保存：前端把每个按钮的 rule 拼成 JSON 一起提交。
     * 随机地址个数由 {@code rand1..randN} 决定；**个数只影响之后新生成的地址**，
     * 多出来的历史随机槽位只置为停用（不删行），已生成账号的地址不受影响。
     */
    @SuppressWarnings("unchecked")
    @PostMapping("/api/lcms/addr-slot/save")
    public Map<String, Object> save(@RequestBody Map<String, Object> body) {
        Object slotsObj = body == null ? null : body.get("slots");
        if (!(slotsObj instanceof List<?> list) || list.isEmpty()) {
            return Resp.err("缺少按钮配置");
        }
        int maxRand = 0;
        try {
            for (Object o : list) {
                if (!(o instanceof Map)) {
                    continue;
                }
                Map<String, Object> s = (Map<String, Object>) o;
                String code = str(s.get("code"));
                if (code.isEmpty()) {
                    continue;
                }
                String rule = str(s.get("rule"));
                if (!rule.isEmpty()) {
                    json.readTree(rule);   // 规则必须是合法 JSON，否则直接拒绝
                }
                repo.upsert(code, str(s.get("label")), toInt(s.get("sortNo"), 100), toBool(s.get("enabled")), rule);
                if (code.startsWith("rand")) {
                    int n = toInt(code.substring(4), 0);
                    maxRand = Math.max(maxRand, n);
                }
            }
            if (maxRand > 0) {
                repo.disableRandomsBeyond(maxRand);
            }
            log.info("地址配置已保存：按钮{}个 随机地址{}个", list.size(), maxRand);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("randomCount", maxRand);
            return Resp.ok(m);
        } catch (Exception e) {
            log.warn("保存地址配置失败：{}", e.getMessage());
            return Resp.err("保存失败：" + e.getMessage());
        }
    }

    private static String str(Object v) {
        return v == null ? "" : v.toString().trim();
    }

    private static int toInt(Object v, int def) {
        if (v == null) {
            return def;
        }
        try {
            return Integer.parseInt(v.toString().trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static boolean toBool(Object v) {
        if (v == null) {
            return true;
        }
        String s = v.toString().trim();
        return !("false".equalsIgnoreCase(s) || "0".equals(s));
    }
}
