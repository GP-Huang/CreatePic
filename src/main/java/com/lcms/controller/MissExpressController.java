package com.lcms.controller;

import com.lcms.repository.MissExpressRepository;
import com.lcms.service.WarehouseService;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 异常快递（漏录快递 lcms_miss_express）管理页接口。
 *
 * <ul>
 *   <li>GET  /api/lcms/miss-express/list        全部记录（按 id 倒序，页面自己搜索/筛选/分页）</li>
 *   <li>POST /api/lcms/miss-express/save        body {id?, expressNo, productName, image}，expressNo 唯一</li>
 *   <li>POST /api/lcms/miss-express/delete      body {id}</li>
 * </ul>
 *
 * <p>状态不是字段，由 {@code updated_at} 推导：空 = 未匹配；有值 = 已被「漏单自动匹配」入库。</p>
 */
@RestController
public class MissExpressController {

    private static final Logger log = LogManager.getLogger(MissExpressController.class);

    private final MissExpressRepository repo;
    private final WarehouseService warehouseService;

    public MissExpressController(MissExpressRepository repo, WarehouseService warehouseService) {
        this.repo = repo;
        this.warehouseService = warehouseService;
    }

    @GetMapping("/api/lcms/miss-express/list")
    public Map<String, Object> list() {
        List<Map<String, Object>> rows = repo.listAll();
        return Resp.ok(rows);
    }

    @PostMapping("/api/lcms/miss-express/save")
    public Map<String, Object> save(@RequestBody Map<String, Object> body) {
        if (body == null) {
            return Resp.err("没有提交内容");
        }
        String expressNo = str(body.get("expressNo"));
        if (expressNo.isEmpty()) {
            return Resp.err("快递单号不能为空");
        }
        if (expressNo.length() < 6 || expressNo.length() > 60) {
            return Resp.err("快递单号长度需为 6~60 位字符");
        }
        String product = str(body.get("productName"));
        String image = str(body.get("image"));
        Long id = toLong(body.get("id"));
        if (id != null) {
            Long owner = repo.findIdByExpressNo(expressNo);
            if (owner != null && !owner.equals(id)) {
                return Resp.err("该快递单号已存在（express_no 唯一）");
            }
            repo.update(id, expressNo, product, image);
            log.info("异常快递修改：id={} expressNo={} product={} image={}", id, expressNo, product, image);
        } else {
            if (repo.existsByExpressNo(expressNo)) {
                return Resp.err("该快递单号已存在（express_no 唯一）");
            }
            repo.insert(expressNo, product, image);
            log.info("异常快递新增：expressNo={} product={} image={}", expressNo, product, image);
        }
        return Resp.ok();
    }

    @PostMapping("/api/lcms/miss-express/delete")
    public Map<String, Object> delete(@RequestBody Map<String, Object> body) {
        Long id = body == null ? null : toLong(body.get("id"));
        if (id == null) {
            return Resp.err("缺少 id");
        }
        // 走 service：删记录的同时按引用情况清理留证图（被订单/其它记录用着就不删文件）
        boolean ok = warehouseService.deleteMissExpress(id);
        log.info("异常快递删除：id={} 成功={}", id, ok);
        return ok ? Resp.ok(1) : Resp.err("记录不存在");
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o).trim();
    }

    private static Long toLong(Object o) {
        if (o == null) {
            return null;
        }
        try {
            return Long.parseLong(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
