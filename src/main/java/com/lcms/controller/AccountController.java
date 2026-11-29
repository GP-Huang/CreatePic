package com.lcms.controller;

import com.lcms.model.Account;
import com.lcms.repository.AccountRepository;
import com.lcms.service.AccountExportService;
import com.lcms.service.AccountImportService;
import com.lcms.service.DeleteLogService;
import com.lcms.service.ExportMetaService;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 账号管理接口。
 */
@RestController
public class AccountController {

    private static final Logger log = LogManager.getLogger(AccountController.class);

    private final AccountRepository repo;
    private final AccountImportService importService;
    private final AccountExportService exportService;
    private final ExportMetaService metaService;
    private final DeleteLogService deleteLogService;

    public AccountController(AccountRepository repo, AccountImportService importService,
                             AccountExportService exportService, ExportMetaService metaService,
                             DeleteLogService deleteLogService) {
        this.repo = repo;
        this.importService = importService;
        this.exportService = exportService;
        this.metaService = metaService;
        this.deleteLogService = deleteLogService;
    }

    @GetMapping("/api/lcms/account/list")
    public Map<String, Object> list(@RequestParam(value = "keyword", required = false) String keyword) {
        return Resp.ok(repo.findAll(keyword));
    }

    @PostMapping("/api/lcms/account/save")
    public Map<String, Object> save(@RequestBody Account a) {
        // 是否可用统一存 0/1（历史数据与 Excel 导入可能是 是/否）
        a.setAvailable(Account.normAvailable(a.getAvailable()));
        if (a.getEmail() != null && !a.getEmail().isBlank() && !a.getEmail().contains("@")) {
            log.warn("账号保存失败：邮箱格式错误 email={}", a.getEmail());
            return Resp.err("邮箱号必须包含 @");
        }
        if (a.getAccountSource() == null || a.getAccountSource().isBlank()) {
            log.warn("账号保存失败：账号来源为空 douyinNo={}", a.getDouyinNo());
            return Resp.err("账号来源为必填项");
        }
        if ("0".equals(a.getAvailable())
                && (a.getUnavailableReason() == null || a.getUnavailableReason().isBlank())) {
            log.warn("账号保存失败：不可用但未填原因 douyinNo={}", a.getDouyinNo());
            return Resp.err("账号不可用时，必须填写不可用原因");
        }
        if (a.getId() != null) {
            repo.update(a);
            log.info("修改账号：id={}, 抖音号={}, 来源={}", a.getId(), a.getDouyinNo(), a.getAccountSource());
        } else {
            repo.insert(a);
            log.info("新增账号：抖音号={}, 手机号={}, 来源={}", a.getDouyinNo(), a.getPhone(), a.getAccountSource());
        }
        return Resp.ok();
    }

    @PostMapping("/api/lcms/account/delete")
    public Map<String, Object> delete(@RequestParam("id") Long id) {
        Account a = repo.findById(id);
        if (a != null) {
            deleteLogService.log("account", id, a);
        }
        repo.delete(id);
        log.info("删除账号：id={}", id);
        return Resp.ok();
    }

    /**
     * 暂时封存：{@code available='0'} + 原因「暂时封存」+ {@code user='SystemAdmin'}，
     * 账号随即离开空闲池（取号不分配、搜索搜不到），可随时解封。
     *
     * <p><b>已取过号（有编号）或有订单的账号不允许封存</b>：这两类账号的 {@code user}
     * 一改，跟单页（按 {@code user = 下单员} 过滤）就看不到它的订单了。</p>
     */
    @PostMapping("/api/lcms/account/seal")
    public Map<String, Object> seal(@RequestParam("id") Long id) {
        Account a = repo.findById(id);
        if (a == null) {
            return Resp.err("账号不存在");
        }
        if (a.getAccountNo() != null && !a.getAccountNo().isBlank()) {
            return Resp.err("该账号已有编号（取过号），不能封存");
        }
        if (repo.hasOrders(id)) {
            return Resp.err("该账号已有订单，不能封存");
        }
        repo.seal(id);
        log.info("封存账号：id={} 抖音号={}", id, a.getDouyinNo());
        return Resp.ok();
    }

    /** 解封：恢复成「刚导入」的样子（可用性/原因/截图置空、使用人清空），重新进入空闲池 */
    @PostMapping("/api/lcms/account/unseal")
    public Map<String, Object> unseal(@RequestParam("id") Long id) {
        Account a = repo.findById(id);
        if (a == null) {
            return Resp.err("账号不存在");
        }
        repo.unseal(id);
        log.info("解封账号：id={} 抖音号={}", id, a.getDouyinNo());
        return Resp.ok();
    }

    /** Excel 批量导入账号（模板：账号导入模板.xlsx） */
    @PostMapping("/api/lcms/account/import")
    public Map<String, Object> importExcel(@RequestParam("file") MultipartFile file) {
        if (file == null || file.isEmpty()) {
            log.warn("账号导入：未选择文件");
            return Resp.err("未选择文件");
        }
        try {
            Map<String, Object> result = importService.importExcel(file.getInputStream());
            Object imported = result.get("imported");
            Object skipped = result.get("skipped");
            List<?> errors = (List<?>) result.get("errors");
            if (errors != null && !errors.isEmpty()) {
                log.warn("账号导入：文件={}, 成功={}, 跳过={}, 错误{}条 -> {}",
                        file.getOriginalFilename(), imported, skipped, errors.size(), errors);
            } else {
                log.info("账号导入：文件={}, 成功={}, 跳过={}", file.getOriginalFilename(), imported, skipped);
            }
            return Resp.ok(result);
        } catch (Exception e) {
            log.error("账号导入失败：文件={}", file.getOriginalFilename(), e);
            return Resp.err("导入失败：" + e.getMessage());
        }
    }

    /** 导出当前筛选条件下的账号为 xlsx；body 可带 columns（字段列表，不传=全部字段） */
    @PostMapping("/api/lcms/account/export")
    public ResponseEntity<byte[]> export(@RequestBody(required = false) Map<String, Object> body) throws Exception {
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
        List<Account> filtered = exportService.filter(repo.findAll(null), filters);
        List<String> columns = metaService.sanitizeColumns("lcms_account", requested);
        byte[] bytes = exportService.exportExcel(filtered, columns, metaService.labelMap("lcms_account"));
        log.info("账号导出：{}条，字段{}个（{}）", filtered.size(), columns.size(), columns);
        String filename = "账号导出_" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")) + ".xlsx";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(filename, StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(bytes);
    }
}
