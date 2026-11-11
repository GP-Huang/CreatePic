package com.lcms.controller;

import com.lcms.model.Account;
import com.lcms.model.Order;
import com.lcms.model.Person;
import com.lcms.model.Status;
import com.lcms.repository.AccountRepository;
import com.lcms.repository.OrderRepository;
import com.lcms.repository.PersonRepository;
import com.lcms.repository.StatusRepository;
import com.lcms.service.DeleteLogService;
import com.lcms.service.ExportMetaService;
import com.lcms.service.OrderExportService;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 订单管理接口（含下拉选项、工作台统计）。
 */
@RestController
public class OrderController {

    private static final Logger log = LogManager.getLogger(OrderController.class);

    private final OrderRepository orderRepo;
    private final AccountRepository accountRepo;
    private final PersonRepository personRepo;
    private final StatusRepository statusRepo;
    private final JdbcTemplate jdbc;
    private final OrderExportService exportService;
    private final ExportMetaService metaService;
    private final DeleteLogService deleteLogService;

    public OrderController(OrderRepository orderRepo, AccountRepository accountRepo,
                           PersonRepository personRepo, StatusRepository statusRepo, JdbcTemplate jdbc,
                           OrderExportService exportService, ExportMetaService metaService,
                           DeleteLogService deleteLogService) {
        this.orderRepo = orderRepo;
        this.accountRepo = accountRepo;
        this.personRepo = personRepo;
        this.statusRepo = statusRepo;
        this.jdbc = jdbc;
        this.exportService = exportService;
        this.metaService = metaService;
        this.deleteLogService = deleteLogService;
    }

    @GetMapping("/api/lcms/order/list")
    public Map<String, Object> list(@RequestParam(value = "keyword", required = false) String keyword,
                                    @RequestParam(value = "status", required = false) String status,
                                    @RequestParam(value = "accountId", required = false) Long accountId) {
        Integer statusId = null;
        if (status != null && !status.isBlank()) {
            Long id = statusRepo.findIdByName(status.trim());
            if (id == null) {
                return Resp.ok(List.of());
            }
            statusId = id.intValue();
        }
        return Resp.ok(orderRepo.findAll(keyword, statusId, accountId));
    }

    @PostMapping("/api/lcms/order/save")
    public Map<String, Object> save(@RequestBody Order o) {
        if ("已跟单".equals(o.getStatus())
                && (o.getFollowSystem() == null || o.getFollowSystem().isBlank())) {
            log.warn("订单保存失败：已跟单但未填跟单系统 orderNo={}", o.getOrderNo());
            return Resp.err("跟单状态为「已跟单」时，必须填写跟单系统");
        }
        boolean hasExpress = o.getExpressNo() != null && !o.getExpressNo().isBlank();
        if (hasExpress && (o.getAddressChanged() == null || o.getAddressChanged().isBlank())) {
            log.warn("订单保存失败：有快递单号但未填是否改地址 orderNo={}", o.getOrderNo());
            return Resp.err("填写快递单号后，「是否改地址」为必填项");
        }
        if ("否".equals(o.getAddressChanged())
                && (o.getNoChangeAddressReason() == null || o.getNoChangeAddressReason().isBlank())) {
            log.warn("订单保存失败：未改地址但未填原因 orderNo={}", o.getOrderNo());
            return Resp.err("未改地址时，必须填写未改地址原因");
        }
        if (o.getId() != null) {
            o.setStatusId(resolveStatusId(o.getStatus()));
            orderRepo.update(o);
            log.info("修改订单：id={}, 订单号={}, 状态={}", o.getId(), o.getOrderNo(), o.getStatus());
        } else {
            o.setStatusId(resolveStatusId(o.getStatus()));
            orderRepo.insert(o);
            log.info("新增订单：订单号={}, 状态={}, 跟单系统={}", o.getOrderNo(), o.getStatus(), o.getFollowSystem());
        }
        return Resp.ok();
    }

    /** 前端传状态名，落库存 lcms_status.id；未填返回 null，状态名不存在抛错 */
    private Integer resolveStatusId(String statusName) {
        if (statusName == null || statusName.isBlank()) {
            return null;
        }
        Long id = statusRepo.findIdByName(statusName.trim());
        if (id == null) {
            throw new IllegalArgumentException("跟单状态不存在：" + statusName);
        }
        return id.intValue();
    }

    @PostMapping("/api/lcms/order/delete")
    public Map<String, Object> delete(@RequestParam("id") Long id) {
        Order o = orderRepo.findById(id);
        if (o != null) {
            deleteLogService.log("order", id, o);
        }
        orderRepo.delete(id);
        log.info("删除订单：id={}", id);
        return Resp.ok();
    }

    /** 导出当前筛选条件下的订单为 xlsx；body 可带 columns（字段列表，不传=全部字段），表头为中文名 */
    @PostMapping("/api/lcms/order/export")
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
        Map<Long, String> accountNames = new HashMap<>();
        for (Account a : accountRepo.findAll(null)) {
            // 订单列表「账号编号」列/导出都用这个映射：优先账号编号，其次抖音号，最后使用人
            String name = a.getAccountNo();
            if (name == null || name.isBlank()) {
                name = a.getDouyinNo();
            }
            if (name == null || name.isBlank()) {
                name = a.getUser();
            }
            accountNames.put(a.getId(), name == null || name.isBlank() ? "#" + a.getId() : name);
        }
        List<Order> filtered = exportService.filter(orderRepo.findAll(null, null, null), filters, accountNames);
        List<String> columns = metaService.sanitizeColumns("lcms_order", requested);
        byte[] bytes = exportService.exportExcel(filtered, accountNames, columns, metaService.labelMap("lcms_order"));
        log.info("订单导出：{}条，字段{}个", filtered.size(), columns.size());
        String filename = "订单导出_" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")) + ".xlsx";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(filename, StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(bytes);
    }

    /** 下拉选项：账号、人员、状态、跟单系统、产品（品牌） */
    @GetMapping("/api/lcms/order/options")
    public Map<String, Object> options() {
        List<Map<String, Object>> accounts = new ArrayList<>();
        for (Account a : accountRepo.findAll(null)) {
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("id", a.getId());
            e.put("douyinNo", a.getDouyinNo());
            e.put("accountNo", a.getAccountNo());
            e.put("user", a.getUser());
            e.put("phone", a.getPhone());
            accounts.add(e);
        }

        List<Map<String, Object>> persons = new ArrayList<>();
        for (Person p : personRepo.findAll(null)) {
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("id", p.getId());
            e.put("name", p.getName());
            e.put("shortName", p.getShortName());
            e.put("position", p.getPosition());
            persons.add(e);
        }

        List<String> statuses = new ArrayList<>();
        for (Status s : statusRepo.findAll()) {
            statuses.add(s.getName());
        }

        // 跟单系统 + 产品（品牌）来自商城品牌表（market 即跟单系统）
        List<String> systems = jdbc.query(
                "SELECT DISTINCT market FROM brand ORDER BY market", (rs, i) -> rs.getString(1));
        if (systems.isEmpty()) {
            systems = List.of("dxt", "fsg", "zds");
        }
        Map<String, List<String>> productsBySystem = new LinkedHashMap<>();
        for (String m : systems) {
            productsBySystem.put(m, new ArrayList<>());
        }
        jdbc.query("SELECT market, logo FROM brand ORDER BY market, logo", rs -> {
            String market = rs.getString("market");
            String logo = rs.getString("logo");
            productsBySystem.computeIfAbsent(market, k -> new ArrayList<>()).add(logo);
        });

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("accounts", accounts);
        data.put("persons", persons);
        data.put("statuses", statuses);
        data.put("systems", systems);
        data.put("productsBySystem", productsBySystem);
        return Resp.ok(data);
    }

    /** 工作台统计 */
    @GetMapping("/api/lcms/summary")
    public Map<String, Object> summary() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("accountCount", accountRepo.count());
        data.put("orderCount", orderRepo.count());
        data.put("todayOrderCount", orderRepo.countToday());
        data.put("personCount", personRepo.count());

        Map<String, Integer> byStatus = orderRepo.countByStatus();
        List<Map<String, Object>> statusCounts = new ArrayList<>();
        for (Status s : statusRepo.findAll()) {
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("name", s.getName());
            e.put("count", byStatus.getOrDefault(s.getName(), 0));
            statusCounts.add(e);
        }
        data.put("statusCounts", statusCounts);
        return Resp.ok(data);
    }
}
