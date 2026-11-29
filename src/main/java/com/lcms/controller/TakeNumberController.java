package com.lcms.controller;

import com.lcms.repository.PersonRepository;
import com.lcms.service.TakeAddressService;
import com.lcms.service.TakeNumberService;
import com.zzz.RoomStore;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.servlet.ModelAndView;

import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 取号接口（房间版）：取号 → 可用/不可用判定 → 订单报单落库。
 * 详见 docs/取号功能设计.md。
 */
@RestController
public class TakeNumberController {

    private static final Logger log = LogManager.getLogger(TakeNumberController.class);

    private final TakeNumberService service;
    private final RoomStore roomStore;
    private final PersonRepository personRepository;
    private final WebClient.Builder webClientBuilder;

    public TakeNumberController(TakeNumberService service,
                                RoomStore roomStore,
                                PersonRepository personRepository,
                                WebClient.Builder webClientBuilder) {
        this.service = service;
        this.roomStore = roomStore;
        this.personRepository = personRepository;
        this.webClientBuilder = webClientBuilder;
    }

    /**
     * 取号入口是否可用：房间开关 showTakeNumber **且** 该房间人员在 LCMS 里是「下单员」
     * （与跟单员 showFollower + 跟单员、库管 showWarehouse + 库管 保持一致）。
     */
    private boolean takeNumberEnabled(String room) {
        return roomStore.showTakeNumber(room)
                && personRepository.findByShortNameAndPosition(room, "下单员") != null;
    }

    // ==================== 页面 / 显隐 ====================

    @GetMapping("/{room}/zzz/take-number.html")
    public Object page(@PathVariable String room) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        return new ModelAndView("forward:/zzz/take-number.html");
    }

    /** 外层无房间概念，恒不可见；房间按 showTakeNumber 开关 + 该房间人员是下单员。 */
    @GetMapping("/api/zzz/take-number-enabled")
    public Map<String, Object> outerEnabled() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", false);
        return m;
    }

    @GetMapping("/{room}/api/zzz/take-number-enabled")
    public Object roomEnabled(@PathVariable String room) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", takeNumberEnabled(room));
        return m;
    }

    // ==================== 取号核心 ====================

    @GetMapping("/{room}/api/zzz/take-number/current")
    public Object current(@PathVariable String room) {
        return guard(room, () -> Resp.ok(service.current(room)));
    }

    /**
     * 随机区：浙江省杭州市随机一个区，姓名/手机号随机，详细地址留占位（下单时自己替换）。
     * 每次调用都重新随机，**不落库**。
     */
    @GetMapping("/{room}/api/zzz/take-number/random-district")
    public Object randomDistrict(@PathVariable String room) {
        return guard(room, () -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("text", TakeAddressService.randomDistrictAddress());
            return Resp.ok(m);
        });
    }

    /**
     * 详细地址：`杭州市 西湖区 丰潭路 西斗门 湖畔莲花港家园` + 1~18 幢 + 1~6 楼。
     * 每次调用都重新随机，**不落库**。
     */
    @GetMapping("/{room}/api/zzz/take-number/random-detail-address")
    public Object randomDetailAddress(@PathVariable String room) {
        return guard(room, () -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("text", TakeAddressService.randomDetailAddress());
            return Resp.ok(m);
        });
    }

    @PostMapping("/{room}/api/zzz/take-number/take")
    public Object take(@PathVariable String room) {
        return guard(room, () -> Resp.ok(service.take(room)));
    }

    @PostMapping("/{room}/api/zzz/take-number/unavailable")
    public Object unavailable(@PathVariable String room, @RequestBody Map<String, Object> body) {
        return guard(room, () -> {
            String reason = str(body, "reason");
            @SuppressWarnings("unchecked")
            List<String> images = (List<String>) (body == null ? null : body.get("images"));
            service.markUnavailable(room, toLong(body, "accountId"), reason, images, str(body, "douyinNo"));
            return Resp.ok();
        });
    }

    @PostMapping("/{room}/api/zzz/take-number/preview")
    public Object preview(@PathVariable String room, @RequestBody Map<String, Object> body) {
        return guard(room, () -> Resp.ok(service.preview(room, str(body, "orderNo"))));
    }

    // ==================== 主动搜索账号 ====================

    /** 模糊搜索空闲账号（关键字至少 6 位）。 */
    @GetMapping("/{room}/api/zzz/take-number/account/search")
    public Object searchAccount(@PathVariable String room,
                                @RequestParam(value = "keyword", required = false) String keyword) {
        return guard(room, () -> Resp.ok(service.searchFreeAccounts(keyword)));
    }

    /** 使用指定空闲账号作为当前号（body: {id}）。 */
    @PostMapping("/{room}/api/zzz/take-number/account/use")
    public Object useAccount(@PathVariable String room, @RequestBody Map<String, Object> body) {
        return guard(room, () -> Resp.ok(service.useAccount(room, body == null ? null : body.get("id"))));
    }

    /** 补录抖音号（账号没有抖音号时，填完立即保存）。body: {accountId, douyinNo} */
    @PostMapping("/{room}/api/zzz/take-number/douyin-no")
    public Object saveDouyinNo(@PathVariable String room, @RequestBody Map<String, Object> body) {
        return guard(room, () -> Resp.ok(service.saveDouyinNo(room, toLong(body, "accountId"), str(body, "douyinNo"))));
    }

    @PostMapping("/{room}/api/zzz/take-number/save")
    public Object save(@PathVariable String room, @RequestBody Map<String, Object> body) {
        return guard(room, () -> {
            String payer = str(body, "payer");
            return Resp.ok(service.save(room, toLong(body, "accountId"), payer, str(body, "douyinNo"), parseOrderRows(body)));
        });
    }

    /** 兼容两种格式：orders=[{orderNo,status,product,payAmount}]（新）或 orderNos=[...]（旧）。 */
    private static List<Map<String, Object>> parseOrderRows(Map<String, Object> body) {
        List<Map<String, Object>> rows = new ArrayList<>();
        Object raw = body == null ? null : body.get("orders");
        if (raw instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Map<?, ?> m) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("orderNo", m.get("orderNo"));
                    row.put("status", m.get("status"));
                    row.put("product", m.get("product"));
                    row.put("payAmount", m.get("payAmount"));   // 价格（选填，直下商品/商城下单）
                    rows.add(row);
                }
            }
        }
        if (rows.isEmpty()) {
            Object rawNos = body == null ? null : body.get("orderNos");
            if (rawNos instanceof List<?> list) {
                for (Object o : list) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("orderNo", o);
                    rows.add(row);
                }
            }
        }
        return rows;
    }

    // ==================== 截图上传 ====================

    @PostMapping("/{room}/api/zzz/take-number/upload")
    public Object upload(@PathVariable String room, @RequestParam("file") MultipartFile file) {
        return guard(room, () -> {
            if (file == null || file.isEmpty()) {
                return Resp.err("文件为空");
            }
            try {
                Path dir = roomStore.zzzImagesDir(room);
                Files.createDirectories(dir);
                String original = file.getOriginalFilename();
                String base = (original == null || original.trim().isEmpty())
                        ? "img" : Paths.get(original).getFileName().toString();
                if (base == null || base.isEmpty() || ".".equals(base) || "..".equals(base)) {
                    base = "img";
                }
                String name = uniqueName(dir, base);
                try (InputStream in = file.getInputStream()) {
                    Files.copy(in, dir.resolve(name), StandardCopyOption.REPLACE_EXISTING);
                }
                String encoded = URLEncoder.encode(name, StandardCharsets.UTF_8).replace("+", "%20");
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("name", name);
                m.put("url", "/" + room + "/api/zzz/take-number/images/" + encoded);
                log.info("[房间 {}] 取号截图上传：{}", room, name);
                return Resp.ok(m);
            } catch (Exception e) {
                log.warn("[房间 {}] 截图上传失败: {}", room, e.getMessage());
                return Resp.err("上传失败：" + e.getMessage());
            }
        });
    }

    @GetMapping("/{room}/api/zzz/take-number/images/{name}")
    public Object image(@PathVariable String room, @PathVariable String name) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        try {
            Path dir = roomStore.zzzImagesDir(room);
            String safe = Paths.get(name).getFileName().toString();
            if (safe == null || safe.isEmpty() || ".".equals(safe) || "..".equals(safe)) {
                return ResponseEntity.badRequest().build();
            }
            Path file = dir.resolve(safe).normalize();
            if (!file.startsWith(dir) || !Files.exists(file)) {
                return ResponseEntity.notFound().build();
            }
            String contentType = Files.probeContentType(file);
            if (contentType == null) {
                contentType = MediaType.APPLICATION_OCTET_STREAM_VALUE;
            }
            Resource resource = new FileSystemResource(file);
            return ResponseEntity.ok()
                    .contentType(MediaType.parseMediaType(contentType))
                    .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + safe + "\"")
                    .body(resource);
        } catch (Exception e) {
            log.warn("读取取号截图失败 room={} name={}: {}", room, name, e.getMessage());
            return ResponseEntity.notFound().build();
        }
    }

    // ==================== 验证码链接转发 ====================

    @GetMapping("/{room}/api/zzz/verify-link")
    public Object verifyLink(@PathVariable String room, @RequestParam("url") String url) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) {
            return Resp.err("仅支持 http/https 链接");
        }
        try {
            // 需要用 Content-Type 判断「返回的是网页还是纯文本」，所以用 toEntity 而不是 bodyToMono
            org.springframework.http.ResponseEntity<String> resp = webClientBuilder.build().get().uri(url)
                    .retrieve()
                    .toEntity(String.class)
                    .block();
            String body = resp == null || resp.getBody() == null ? "" : resp.getBody();
            if (body.length() > 1_500_000) {          // 超大页面截断，避免卡住弹窗
                body = body.substring(0, 1_500_000);
            }
            String ct = resp == null ? "" : String.valueOf(resp.getHeaders().getContentType()).toLowerCase();
            String head = body.trim().toLowerCase();
            boolean isHtml = ct.contains("html") || head.startsWith("<!doctype") || head.startsWith("<html");
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("status", resp == null ? 200 : resp.getStatusCode().value());
            m.put("isHtml", isHtml);
            m.put("body", body);
            return Resp.ok(m);
        } catch (Exception e) {
            log.warn("验证码链接请求失败 url={}: {}", url, e.getMessage());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("status", -1);
            m.put("error", e.getMessage());
            return Resp.err("请求失败：" + e.getMessage());
        }
    }

    // ==================== 内部工具 ====================

    private Object guard(String room, java.util.function.Supplier<Object> fn) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        if (!takeNumberEnabled(room)) {
            // 与跟单员页一致：只给一句简短提示，不暴露具体原因
            log.warn("[房间 {}] 取号操作被拒：取号页面未开启（房间开关或人员岗位不满足）", room);
            return Resp.err("取号页面未开启");
        }
        try {
            return fn.get();
        } catch (Exception e) {
            log.warn("[房间 {}] 取号操作失败: {}", room, e.getMessage());
            return Resp.err(e.getMessage());
        }
    }

    private static String str(Map<String, Object> body, String key) {
        if (body == null) {
            return null;
        }
        Object v = body.get(key);
        return v == null ? null : v.toString();
    }

    /** 取 body 里的 long（前端传数字或字符串都能识别），没有/非法返回 null。 */
    private static Long toLong(Map<String, Object> body, String key) {
        if (body == null) {
            return null;
        }
        Object v = body.get(key);
        if (v == null) {
            return null;
        }
        try {
            return Long.parseLong(v.toString().trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String uniqueName(Path dir, String base) {
        int idx = base.lastIndexOf('.');
        String stem = idx > 0 ? base.substring(0, idx) : base;
        String ext = idx > 0 ? base.substring(idx) : "";
        String name = base;
        int n = 1;
        while (Files.exists(dir.resolve(name))) {
            name = stem + "(" + n + ")" + ext;
            n++;
        }
        return name;
    }
}
