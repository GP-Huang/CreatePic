package com.lcms.controller;

import com.lcms.model.Status;
import com.lcms.repository.StatusRepository;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 跟单状态管理接口。
 */
@RestController
public class StatusController {

    private static final Logger log = LogManager.getLogger(StatusController.class);

    private final StatusRepository repo;

    public StatusController(StatusRepository repo) {
        this.repo = repo;
    }

    @GetMapping("/api/lcms/status/list")
    public Map<String, Object> list() {
        return Resp.ok(repo.findAll());
    }

    @PostMapping("/api/lcms/status/save")
    public Map<String, Object> save(@RequestBody Status s) {
        if (s.getName() == null || s.getName().isBlank()) {
            log.warn("状态保存失败：状态名为空");
            return Resp.err("状态名不能为空");
        }
        if (s.getId() != null) {
            repo.update(s);
            log.info("修改状态：id={}, 名称={}", s.getId(), s.getName());
        } else {
            repo.insert(s);
            log.info("新增状态：名称={}", s.getName());
        }
        return Resp.ok();
    }

    @PostMapping("/api/lcms/status/delete")
    public Map<String, Object> delete(@RequestParam("id") Long id) {
        repo.delete(id);
        log.info("删除状态：id={}", id);
        return Resp.ok();
    }
}
