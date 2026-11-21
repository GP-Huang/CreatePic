package com.rebate.dxt;

import com.lcms.controller.Resp;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * DXT 选品库返利快照接口（独立模块）。
 *
 *  POST /api/rebate/dxt/snapshot                手动抓取（同一天覆盖，需 password）
 *  POST /api/rebate/dxt/map/rebuild             只重建「我的店铺 → 品牌」映射（需 password）
 *  GET  /api/rebate/dxt/overview                大盘概览（最新日期 + 抓取日志 + 分类 + 覆盖率）
 *  GET  /api/rebate/dxt/my-shops                我的店铺视角（店铺 → 品牌 → 今日返利 & 对比）
 *  GET  /api/rebate/dxt/unmatched               对不上快照的店铺
 *  GET  /api/rebate/dxt/changes                 品牌 / 商品变动榜（今日 vs 上一个快照日）
 *  GET  /api/rebate/dxt/brands                  某天品牌榜
 *  GET  /api/rebate/dxt/brand/history           品牌历史
 *  GET  /api/rebate/dxt/items                   商品明细
 *  GET  /api/rebate/dxt/dates | /logs           日期 / 抓取日志
 */
@RestController
@RequestMapping("/api/rebate/dxt")
public class DxtSnapshotController {

    private final DxtSnapshotService service;
    private final DxtSnapshotRepository repository;
    /** 手动操作密码，复用 SQL 页面密码，避免被随便触发（一次约 112 次上游请求） */
    private final String password;

    public DxtSnapshotController(DxtSnapshotService service, DxtSnapshotRepository repository,
                                 @Value("${lcms.sql-password:}") String password) {
        this.service = service;
        this.repository = repository;
        this.password = password;
    }

    /** 手动抓取当天快照（约 30 秒），需传 password */
    @PostMapping("/snapshot")
    public Map<String, Object> snapshot(@RequestParam(value = "password", required = false) String pwd) {
        if (!check(pwd)) {
            return Resp.err("密码错误");
        }
        Map<String, Object> r = service.crawl();
        return Boolean.TRUE.equals(r.get("ok")) ? Resp.ok(r) : Resp.err(String.valueOf(r.get("message")));
    }

    /** 只重建「店铺 → 品牌」映射（不重抓上游） */
    @PostMapping("/map/rebuild")
    public Map<String, Object> rebuildMap(@RequestParam(value = "password", required = false) String pwd,
                                          @RequestParam(value = "date", required = false) String date) {
        if (!check(pwd)) {
            return Resp.err("密码错误");
        }
        String d = resolveDate(date);
        if (d == null) {
            return Resp.err("还没有快照数据");
        }
        int n = service.rebuildShopBrandMap(d);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("statDate", d);
        data.put("mappedShops", n);
        return Resp.ok(data);
    }

    /** 大盘概览 */
    @GetMapping("/overview")
    public Map<String, Object> overview(@RequestParam(value = "date", required = false) String date) {
        String d = resolveDate(date);
        if (d == null) {
            return Resp.err("还没有快照数据，请先抓取（POST /api/rebate/dxt/snapshot?password=xxx）");
        }
        String prev = repository.findPrevDate(d);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("statDate", d);
        data.put("prevDate", prev);
        data.put("overview", repository.findOverview(d));
        data.put("categories", repository.findCategories(d));
        data.put("logs", repository.findLogs(5));
        data.put("myShopCount", repository.findMyShops().size());
        data.put("mappedShopCount", repository.findMyShopOverview(d, prev).size());
        data.put("unmatchedShops", repository.findUnmatchedShops());
        return Resp.ok(data);
    }

    /** 我的店铺视角：店铺 → 快照里的真实品牌 → 该品牌今日返利 + 与上一快照日对比 */
    @GetMapping("/my-shops")
    public Map<String, Object> myShops(@RequestParam(value = "date", required = false) String date) {
        String d = resolveDate(date);
        if (d == null) {
            return Resp.err("还没有快照数据");
        }
        String prev = repository.findPrevDate(d);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("statDate", d);
        data.put("prevDate", prev);
        data.put("shops", repository.findMyShopOverview(d, prev));
        return Resp.ok(data);
    }

    /** 对不上快照的店铺（shop 表里有、快照里找不到） */
    @GetMapping("/unmatched")
    public Map<String, Object> unmatched() {
        return Resp.ok(repository.findUnmatchedShops());
    }

    /** 变动榜：品牌 + 商品（今日 vs 上一个快照日） */
    @GetMapping("/changes")
    public Map<String, Object> changes(@RequestParam(value = "date", required = false) String date,
                                       @RequestParam(value = "limit", defaultValue = "20") int limit) {
        String d = resolveDate(date);
        if (d == null) {
            return Resp.err("还没有快照数据");
        }
        String prev = repository.findPrevDate(d);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("statDate", d);
        data.put("prevDate", prev);
        if (prev == null) {
            data.put("brands", List.of());
            data.put("items", List.of());
            data.put("message", "只有一个快照日，暂无可对比数据");
            return Resp.ok(data);
        }
        data.put("brands", repository.findBrandChanges(prev, d, limit));
        data.put("items", repository.findItemChanges(prev, d, limit));
        return Resp.ok(data);
    }

    @GetMapping("/dates")
    public Map<String, Object> dates(@RequestParam(value = "limit", defaultValue = "30") int limit) {
        return Resp.ok(repository.findDates(limit));
    }

    @GetMapping("/brands")
    public Map<String, Object> brands(@RequestParam(value = "date", required = false) String date,
                                      @RequestParam(value = "limit", defaultValue = "50") int limit) {
        String d = resolveDate(date);
        if (d == null) {
            return Resp.err("还没有快照数据");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("statDate", d);
        data.put("brands", repository.findBrands(d, limit));
        return Resp.ok(data);
    }

    @GetMapping("/categories")
    public Map<String, Object> categories(@RequestParam(value = "date", required = false) String date) {
        String d = resolveDate(date);
        if (d == null) {
            return Resp.err("还没有快照数据");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("statDate", d);
        data.put("categories", repository.findCategories(d));
        return Resp.ok(data);
    }

    @GetMapping("/brand/history")
    public Map<String, Object> brandHistory(@RequestParam("brandId") String brandId,
                                            @RequestParam(value = "limit", defaultValue = "90") int limit) {
        List<Map<String, Object>> rows = repository.findBrandHistory(brandId, limit);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("brandId", brandId);
        data.put("history", rows);
        return Resp.ok(data);
    }

    @GetMapping("/items")
    public Map<String, Object> items(@RequestParam(value = "date", required = false) String date,
                                     @RequestParam(value = "brandId", required = false) String brandId,
                                     @RequestParam(value = "limit", defaultValue = "100") int limit) {
        String d = resolveDate(date);
        if (d == null) {
            return Resp.err("还没有快照数据");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("statDate", d);
        data.put("items", repository.findItems(d, brandId, limit));
        return Resp.ok(data);
    }

    @GetMapping("/logs")
    public Map<String, Object> logs(@RequestParam(value = "limit", defaultValue = "10") int limit) {
        return Resp.ok(repository.findLogs(limit));
    }

    private boolean check(String pwd) {
        // 未配置口令（环境变量 LCMS_SQL_PASSWORD）时一律拒绝
        return password != null && !password.isBlank() && pwd != null && pwd.equals(password);
    }

    /** date 为空时取最新有数据的日期 */
    private String resolveDate(String date) {
        if (date != null && !date.isBlank()) {
            return date.trim();
        }
        return repository.findLatestDate();
    }
}
