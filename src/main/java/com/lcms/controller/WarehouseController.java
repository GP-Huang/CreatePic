package com.lcms.controller;

import com.lcms.service.WarehouseService;
import com.zzz.RoomStore;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.ModelAndView;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 库管入库页（房间版）：扫码匹配快递单号并入库。
 */
@RestController
public class WarehouseController {

    private static final Logger log = LogManager.getLogger(WarehouseController.class);

    private final RoomStore roomStore;
    private final WarehouseService service;
    /** 留证图目录（与 /api/lcms/file/{name}、缩略图共用） */
    private final Path uploadDir;

    public WarehouseController(RoomStore roomStore, WarehouseService service,
                              @Value("${lcms.work-dir:./data/lcms}") String lcmsWorkDir) throws Exception {
        this.roomStore = roomStore;
        this.service = service;
        this.uploadDir = Paths.get(lcmsWorkDir).toAbsolutePath().normalize().resolve("uploads");
        Files.createDirectories(this.uploadDir);
    }

    @GetMapping("/{room}/zzz/warehouse.html")
    public Object page(@PathVariable String room) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        return new ModelAndView("forward:/zzz/warehouse.html");
    }

    /** 导航显隐：当前恒开（后续可按房间开关/角色控制） */
    @GetMapping("/{room}/api/zzz/warehouse-enabled")
    public Object enabled(@PathVariable String room) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", service.enabled(room));
        return m;
    }

    /** 扫码入库（可能返回 needProduct=true 表示缺产品，需前端弹窗补产品） */
    @PostMapping("/{room}/api/zzz/warehouse/scan")
    public Object scan(@PathVariable String room, @RequestBody Map<String, Object> body) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        if (!service.enabled(room)) {
            throw new IllegalArgumentException("库管页面未开启");
        }
        return service.scan(room, str(body.get("code")), str(body.get("image")));
    }

    /**
     * 扫码入库 + 留证图（一次请求搞定）。
     * multipart：code=快递单号、file=图片（已由前端压到 1920 长边）。
     * 命中 → 写 scan_image；未匹配（漏单）→ 把文件名回给前端，等补产品确认时再入库；
     * 已入库/已录漏单 → 删掉图片。
     */
    @PostMapping("/{room}/api/zzz/warehouse/scan-image")
    public Object scanWithImage(@PathVariable String room,
                               @RequestParam("code") String code,
                               @RequestParam(value = "file", required = false) MultipartFile file) throws Exception {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        if (!service.enabled(room)) {
            throw new IllegalArgumentException("库管页面未开启");
        }
        String imageName = null;
        if (file != null && !file.isEmpty()) {
            String original = file.getOriginalFilename();
            String ext = ".jpg";
            if (original != null && original.lastIndexOf('.') > 0) {
                String e = original.substring(original.lastIndexOf('.')).toLowerCase();
                if (e.equals(".jpg") || e.equals(".jpeg") || e.equals(".png") || e.equals(".webp")) {
                    ext = e;
                }
            }
            imageName = UUID.randomUUID().toString().replace("-", "") + ext;
            file.transferTo(uploadDir.resolve(imageName).toFile());
        }
        try {
            Map<String, Object> m = service.scan(room, code, imageName);
            Object matched = m.get("matched");
            boolean hit = matched instanceof Number n && n.intValue() > 0;
            boolean keepForMiss = Boolean.TRUE.equals(m.get("unmatched"));
            if (imageName != null && !hit && !keepForMiss) {
                // 已入库 / 已录漏单 → 图片用不上，删掉避免堆积
                Files.deleteIfExists(uploadDir.resolve(imageName));
                m.remove("image");
                log.info("库管入库未命中（已入库/已录），已删除留证图：room={} code={} image={}", room, code, imageName);
            } else if (imageName != null && keepForMiss) {
                m.put("image", imageName);
                log.info("库管漏单暂存留证图：room={} code={} image={}", room, code, imageName);
            }
            return m;
        } catch (Exception e) {
            if (imageName != null) {
                Files.deleteIfExists(uploadDir.resolve(imageName));
            }
            throw e;
        }
    }

    /** 补产品并入库 */
    @PostMapping("/{room}/api/zzz/warehouse/confirm")
    public Object confirm(@PathVariable String room, @RequestBody Map<String, Object> body) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        if (!service.enabled(room)) {
            throw new IllegalArgumentException("库管页面未开启");
        }
        service.confirm(room, str(body.get("code")), str(body.get("product")), str(body.get("image")));
        return ok();
    }

    /** 需入库列表（Tab：已到货且未扫码入库） */
    @GetMapping("/{room}/api/zzz/warehouse/pending")
    public Object pending(@PathVariable String room) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        if (!service.enabled(room)) {
            throw new IllegalArgumentException("库管页面未开启");
        }
        return service.pending(room);
    }

    /** 需入库卡片：历史快递单号（商家换单留痕，新的在前；只读） */
    @GetMapping("/{room}/api/zzz/warehouse/express-history")
    public Object expressHistory(@PathVariable String room, @RequestParam("orderId") Long orderId) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        if (!service.enabled(room)) {
            throw new IllegalArgumentException("库管页面未开启");
        }
        return service.expressHistory(room, orderId);
    }

    /** 账号编号弹窗：按编号取后台账号信息（只读，库管页专用） */
    @GetMapping("/{room}/api/zzz/warehouse/account-info")
    public Object accountInfo(@PathVariable String room,
                              @RequestParam(value = "accountNo", required = false) String accountNo) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        if (!service.enabled(room)) {
            throw new IllegalArgumentException("库管页面未开启");
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        m.put("data", service.accountInfo(room, accountNo));
        return m;
    }

    private static Map<String, Object> ok() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        return m;
    }

    /** 需入库卡片「修改」：改到货备注（只改 arrived_remark，记一条「到货备注」流水） */
    @PostMapping("/{room}/api/zzz/warehouse/arrived-remark")
    public Object updateArrivedRemark(@PathVariable String room, @RequestBody Map<String, Object> body) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        if (!service.enabled(room)) {
            throw new IllegalArgumentException("库管页面未开启");
        }
        service.updateArrivedRemark(room, toLong(body == null ? null : body.get("orderId")),
                str(body == null ? null : body.get("remark")));
        return ok();
    }

    /** 需入库卡片「历史 N」：到货备注的修改历史（新的在前） */
    @GetMapping("/{room}/api/zzz/warehouse/arrived-remark-history")
    public Object arrivedRemarkHistory(@PathVariable String room, @RequestParam("orderId") Long orderId) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        if (!service.enabled(room)) {
            throw new IllegalArgumentException("库管页面未开启");
        }
        return service.arrivedRemarkHistory(room, orderId);
    }

    /** 需入库卡片「修改」：改取件码（只改 pickup_code，记一条「取件码」流水） */
    @PostMapping("/{room}/api/zzz/warehouse/pickup-code")
    public Object updatePickupCode(@PathVariable String room, @RequestBody Map<String, Object> body) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        if (!service.enabled(room)) {
            throw new IllegalArgumentException("库管页面未开启");
        }
        service.updatePickupCode(room, toLong(body == null ? null : body.get("orderId")),
                str(body == null ? null : body.get("pickupCode")));
        return ok();
    }

    /** 需入库卡片「历史 N」：取件码的修改历史（新的在前） */
    @GetMapping("/{room}/api/zzz/warehouse/pickup-code-history")
    public Object pickupCodeHistory(@PathVariable String room, @RequestParam("orderId") Long orderId) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        if (!service.enabled(room)) {
            throw new IllegalArgumentException("库管页面未开启");
        }
        return service.pickupCodeHistory(room, orderId);
    }

    private static String str(Object v) {
        return v == null ? null : v.toString();
    }

    private static Long toLong(Object v) {
        if (v instanceof Number n) {
            return n.longValue();
        }
        if (v == null) {
            return null;
        }
        try {
            return Long.parseLong(String.valueOf(v).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
