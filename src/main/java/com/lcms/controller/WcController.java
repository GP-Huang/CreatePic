package com.lcms.controller;

import com.lcms.model.Person;
import com.lcms.model.WcAccount;
import com.lcms.repository.PersonRepository;
import com.lcms.repository.WcAccountRepository;
import com.lcms.service.DeleteLogService;
import com.lcms.service.ExportMetaService;
import com.lcms.service.WcExportService;
import com.lcms.service.WcImportService;
import com.lcms.service.WcTakeNumberService;
import com.zzz.RoomStore;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.http.ContentDisposition;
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
import org.springframework.web.servlet.ModelAndView;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * WC 取号（房间版）：取号 → 可用/不可用判定 → 保存 → 下一步 → 取号。
 * LCMS 管理页（/lcms/wc.html）：列表 / 新增 / 编辑 / 删除 / 导入 / 导出 / 模板。
 */
@RestController
public class WcController {

    private static final Logger log = LogManager.getLogger(WcController.class);
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");
    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    /** 字段算「有值」的最小长度 */
    private static final int MIN_FIELD_LEN = 10;

    private final WcTakeNumberService service;
    private final WcImportService importService;
    private final WcExportService exportService;
    private final ExportMetaService metaService;
    private final WcAccountRepository repo;
    private final PersonRepository personRepository;
    private final DeleteLogService deleteLogService;
    private final RoomStore roomStore;

    public WcController(WcTakeNumberService service,
                        WcImportService importService,
                        WcExportService exportService,
                        ExportMetaService metaService,
                        WcAccountRepository repo,
                        PersonRepository personRepository,
                        DeleteLogService deleteLogService,
                        RoomStore roomStore) {
        this.service = service;
        this.importService = importService;
        this.exportService = exportService;
        this.metaService = metaService;
        this.repo = repo;
        this.personRepository = personRepository;
        this.deleteLogService = deleteLogService;
        this.roomStore = roomStore;
    }

    @GetMapping("/{room}/zzz/wc.html")
    public Object page(@PathVariable String room) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        return new ModelAndView("forward:/zzz/wc.html");
    }

    /** 外层无房间概念，恒不可见。 */
    @GetMapping("/api/zzz/wc-enabled")
    public Map<String, Object> outerEnabled() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", false);
        return m;
    }

    @GetMapping("/{room}/api/zzz/wc-enabled")
    public Object roomEnabled(@PathVariable String room) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", roomStore.showWc(room));
        return m;
    }

    @GetMapping("/{room}/api/zzz/wc/current")
    public Object current(@PathVariable String room) {
        return guard(room, () -> Resp.ok(service.current(room)));
    }

    @PostMapping("/{room}/api/zzz/wc/take")
    public Object take(@PathVariable String room) {
        return guard(room, () -> Resp.ok(service.take(room)));
    }

    @PostMapping("/{room}/api/zzz/wc/save")
    public Object save(@PathVariable String room, @RequestBody Map<String, Object> body) {
        return guard(room, () -> Resp.ok(service.save(room,
                str(body, "available"), str(body, "unavailableReason"), str(body, "useMethod"))));
    }

    // 账号维护（新增 / 导入 / 导出 / 模板）只在 LCMS 管理页提供，房间页只能取号判定。

    // ===== LCMS 管理页（/lcms/wc.html） =====

    @GetMapping("/api/lcms/wc/list")
    public Map<String, Object> list() {
        return Resp.ok(repo.findAll());
    }

    @PostMapping("/api/lcms/wc/save")
    public Map<String, Object> saveAccount(@RequestBody WcAccount a) {
        String no = a.getWechatNo() == null ? "" : a.getWechatNo().trim();
        WcAccount dup = no.isEmpty() ? null : repo.findByWechatNo(no);
        if (dup != null && !dup.getId().equals(a.getId())) {
            return Resp.err("微信号「" + no + "」已存在");
        }
        // 微信号非必填：五个字段里至少 2 个「有效值」（去空白后 ≥ MIN_FIELD_LEN 个字符）
        int filled = 0;
        for (String v : new String[]{no, a.getWechatPassword(), a.getA16Key(), a.getPhone(), a.getVerifyCode()}) {
            if (validValue(v)) {
                filled++;
            }
        }
        if (filled < 2) {
            return Resp.err("微信号 / 微信密码 / A16缓存密钥 / 手机号 / 验证码 至少需要 2 个有值，且每个至少 " + MIN_FIELD_LEN + " 个字符");
        }
        String avail = a.getAvailable() == null ? "" : a.getAvailable().trim();
        if (!avail.isEmpty() && !"1".equals(avail) && !"0".equals(avail)) {
            return Resp.err("是否可用只能是 1 或 0");
        }
        if ("0".equals(avail) && (a.getUnavailableReason() == null || a.getUnavailableReason().isBlank())) {
            return Resp.err("不可用时必须填写不可用原因");
        }
        a.setWechatNo(no.isEmpty() ? null : no);
        a.setAvailable(avail.isEmpty() ? null : avail);
        a.setUnavailableReason("0".equals(avail) ? a.getUnavailableReason().trim() : null);
        a.setWechatPassword(trimToNull(a.getWechatPassword()));
        a.setA16Key(trimToNull(a.getA16Key()));
        a.setPhone(trimToNull(a.getPhone()));
        a.setVerifyCode(trimToNull(a.getVerifyCode()));
        a.setUser(trimToNull(a.getUser()));
        a.setUseMethod(trimToNull(a.getUseMethod()));
        a.setWechatSource(trimToNull(a.getWechatSource()));
        a.setAccountNo(trimToNull(a.getAccountNo()));
        if (a.getAccountNo() != null) {
            WcAccount dupNo = repo.findByAccountNo(a.getAccountNo());
            if (dupNo != null && !dupNo.getId().equals(a.getId())) {
                return Resp.err("账号编号「" + a.getAccountNo() + "」已存在");
            }
        }
        if (a.getId() != null) {
            repo.update(a);
            log.info("WC 账号修改：id={}, 微信号={}", a.getId(), a.getWechatNo());
        } else {
            repo.insert(a);
            if (a.getId() == null) {
                a.setId(repo.findLatestId());
            }
            log.info("WC 账号新增：微信号={}", a.getWechatNo());
        }
        assignAccountNoIfNeeded(a);
        return Resp.ok();
    }

    /** 管理页把账号标记为可用且没有编号时，补写「人员代号 + 全局已用最大序号 + 1」（与 LCMS 同口径）。 */
    private void assignAccountNoIfNeeded(WcAccount a) {
        if (!"1".equals(a.getAvailable())) {
            return;
        }
        WcAccount saved = a.getId() != null
                ? repo.findById(a.getId())
                : (trimToNull(a.getWechatNo()) == null ? null : repo.findByWechatNo(a.getWechatNo()));
        if (saved == null || (saved.getAccountNo() != null && !saved.getAccountNo().isBlank())) {
            return;
        }
        String user = saved.getUser();
        if (user == null || user.isBlank()) {
            return;
        }
        Person p = personRepository.findByShortName(user);
        if (p == null || p.getCode() == null || p.getCode().isBlank()) {
            return;
        }
        String code = p.getCode().trim();
        for (int attempt = 1; attempt <= 3; attempt++) {
            String accountNo = code + (repo.maxSeqByCode(code) + 1);
            try {
                if (repo.updateAccountNoIfBlank(saved.getId(), accountNo) > 0) {
                    log.info("补写 WC 账号编号：id={} accountNo={}", saved.getId(), accountNo);
                }
                return;
            } catch (Exception e) {
                log.warn("写 WC 账号编号失败（第{}/3次，重算重试）：id={} accountNo={} {}",
                        attempt, saved.getId(), accountNo, e.getMessage());
            }
        }
        log.error("WC 账号编号连续 3 次写入失败，需人工处理：id={}", saved.getId());
    }

    @PostMapping("/api/lcms/wc/delete")
    public Map<String, Object> deleteAccount(@RequestParam("id") Long id) {
        WcAccount a = repo.findById(id);
        if (a != null) {
            deleteLogService.log("wc_account", id, a);
        }
        repo.delete(id);
        log.info("WC 账号删除：id={}", id);
        return Resp.ok();
    }

    @PostMapping("/api/lcms/wc/import")
    public Map<String, Object> importWc(@RequestParam("file") MultipartFile file) {
        if (file == null || file.isEmpty()) {
            return Resp.err("未选择文件");
        }
        try {
            Map<String, Object> result = importService.importExcel(file.getInputStream());
            List<?> errors = (List<?>) result.get("errors");
            if (errors != null && !errors.isEmpty()) {
                log.warn("WC 账号导入：文件={}, 成功={}, 跳过={}, 错误{}条",
                        file.getOriginalFilename(), result.get("imported"), result.get("skipped"), errors.size());
            } else {
                log.info("WC 账号导入：文件={}, 成功={}, 跳过={}",
                        file.getOriginalFilename(), result.get("imported"), result.get("skipped"));
            }
            return Resp.ok(result);
        } catch (Exception e) {
            log.error("WC 账号导入失败：文件={}", file.getOriginalFilename(), e);
            return Resp.err("导入失败：" + e.getMessage());
        }
    }

    /** 导出 WC 账号为 xlsx；body 可带 columns（字段列表，不传=全部字段），表头为中文名 */
    @PostMapping("/api/lcms/wc/export")
    public ResponseEntity<byte[]> exportWc(@RequestBody(required = false) Map<String, Object> body) throws Exception {
        Map<String, String> filters = new LinkedHashMap<>();
        List<String> requested = new ArrayList<>();
        if (body != null) {
            for (Map.Entry<String, Object> e : body.entrySet()) {
                if ("columns".equals(e.getKey())) {
                    if (e.getValue() instanceof List<?> list) {
                        for (Object o : list) {
                            if (o != null) {
                                requested.add(String.valueOf(o));
                            }
                        }
                    }
                } else if (e.getValue() != null) {
                    filters.put(e.getKey(), String.valueOf(e.getValue()));
                }
            }
        }
        List<WcAccount> filtered = filterWc(repo.findAll(), filters);
        List<String> columns = metaService.sanitizeColumns("lcms_wc_account", requested);
        byte[] bytes = exportService.exportExcel(filtered, columns, metaService.labelMap("lcms_wc_account"));
        log.info("WC 账号导出：{}条，字段{}个", filtered.size(), columns.size());
        return xlsx(bytes, "WC账号导出_" + LocalDateTime.now().format(FMT) + ".xlsx");
    }

    @GetMapping("/api/lcms/wc/template")
    public Object templateWc() {
        try {
            return xlsx(exportService.template(), "WC账号导入模板.xlsx");
        } catch (Exception e) {
            return Resp.err("模板生成失败：" + e.getMessage());
        }
    }

    private static List<WcAccount> filterWc(List<WcAccount> all, Map<String, String> f) {
        if (f == null || f.isEmpty()) {
            return all;
        }
        String wechatNo = f.get("wechatNo");
        String user = f.get("user");
        String useMethod = f.get("useMethod");
        String accountNo = f.get("accountNo");
        String avail = f.get("available");
        List<WcAccount> out = new ArrayList<>();
        for (WcAccount a : all) {
            if (!like(a.getWechatNo(), wechatNo)) continue;
            if (!like(a.getUser(), user)) continue;
            if (!like(a.getUseMethod(), useMethod)) continue;
            if (!like(a.getAccountNo(), accountNo)) continue;
            if (avail != null && !avail.isBlank()) {
                boolean blank = a.getAvailable() == null || a.getAvailable().isBlank();
                if ("_empty_".equals(avail)) {
                    if (!blank) continue;
                } else if (!avail.equals(a.getAvailable())) {
                    continue;
                }
            }
            out.add(a);
        }
        return out;
    }

    private static boolean like(String v, String f) {
        return f == null || f.isBlank() || (v != null && v.toLowerCase().contains(f.trim().toLowerCase()));
    }

    private static boolean validValue(String v) {
        return v != null && v.trim().length() >= MIN_FIELD_LEN;
    }

    private static String trimToNull(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private ResponseEntity<byte[]> xlsx(byte[] bytes, String filename) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(filename, StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(XLSX))
                .body(bytes);
    }

    private Object guard(String room, Supplier<Object> fn) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        try {
            return fn.get();
        } catch (Exception e) {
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
}
