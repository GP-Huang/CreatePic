package com.lcms.controller;

import com.lcms.model.Person;
import com.lcms.repository.PersonRepository;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 人员管理接口。
 */
@RestController
public class PersonController {

    private static final Logger log = LogManager.getLogger(PersonController.class);

    private final PersonRepository repo;

    public PersonController(PersonRepository repo) {
        this.repo = repo;
    }

    @GetMapping("/api/lcms/person/list")
    public Map<String, Object> list(@RequestParam(value = "keyword", required = false) String keyword) {
        return Resp.ok(repo.findAll(keyword));
    }

    @PostMapping("/api/lcms/person/save")
    public Map<String, Object> save(@RequestBody Person p) {
        if (p.getName() == null || p.getName().isBlank()) {
            log.warn("人员保存失败：姓名为空");
            return Resp.err("姓名不能为空");
        }
        if (p.getPosition() == null || p.getPosition().isBlank()) {
            log.warn("人员保存失败：岗位为空 name={}", p.getName());
            return Resp.err("岗位名称不能为空");
        }
        String pos = p.getPosition().trim();
        p.setName(p.getName().trim());
        p.setShortName(p.getShortName() == null || p.getShortName().isBlank() ? null : p.getShortName().trim());
        p.setPosition(pos);

        // 关联上下级：跟单员 ↔ 下单员，双向只能互相关联；其它岗位不允许关联
        String expected = "跟单员".equals(pos) ? "下单员" : ("下单员".equals(pos) ? "跟单员" : null);
        LinkedHashSet<Long> ids = new LinkedHashSet<>();
        if (p.getRelations() != null) {
            for (String s : p.getRelations().split("\\|")) {
                if (s == null || s.isBlank()) {
                    continue;
                }
                long id;
                try {
                    id = Long.parseLong(s.trim());
                } catch (NumberFormatException e) {
                    return Resp.err("关联人员 id 非法：" + s);
                }
                if (p.getId() != null && p.getId() == id) {
                    return Resp.err("不能关联自己");
                }
                ids.add(id);
            }
        }
        if (expected == null && !ids.isEmpty()) {
            return Resp.err("岗位「" + pos + "」不需要关联上下级");
        }
        for (Long id : ids) {
            Person r = repo.findById(id);
            if (r == null) {
                return Resp.err("关联人员不存在：#" + id);
            }
            if (!expected.equals(r.getPosition())) {
                return Resp.err("岗位「" + pos + "」只能关联" + expected
                        + "，而「" + r.getName() + "」是" + (r.getPosition() == null ? "未设岗位" : r.getPosition()));
            }
        }
        p.setRelations(ids.isEmpty() ? "" : ids.stream().map(String::valueOf).collect(Collectors.joining("|")));

        if (p.getId() != null) {
            repo.update(p);
            log.info("修改人员：id={}, 姓名={}, 岗位={}, 关联={}", p.getId(), p.getName(), p.getPosition(), p.getRelations());
        } else {
            p.setCode(repo.nextCode()); // 自动分配短代号（A/B/.../AA）
            repo.insert(p);
            log.info("新增人员：姓名={}, 岗位={}, 代号={}, 关联={}", p.getName(), p.getPosition(), p.getCode(), p.getRelations());
        }
        return Resp.ok();
    }

    @PostMapping("/api/lcms/person/delete")
    public Map<String, Object> delete(@RequestParam("id") Long id) {
        repo.delete(id);
        log.info("删除人员：id={}", id);
        return Resp.ok();
    }
}
