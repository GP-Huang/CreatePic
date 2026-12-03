package com.lcms.controller;

import com.lcms.model.Person;
import com.lcms.repository.PersonRepository;
import com.zzz.RoomStore;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 人员管理接口。
 */
@RestController
public class PersonController {

    private static final Logger log = LogManager.getLogger(PersonController.class);

    /** 房间功能开关字段（与 RoomStore.settings() 的 14 个键一一对应） */
    private static final String[] ROOM_SWITCH_FIELDS = {
            "showHideDone", "showMerchant", "showAddress", "showFile", "showTakeNumber", "showWc",
            "showBrandSummary", "showFollower", "showWarehouse", "showFudai",
            "showDxt", "showFsg", "showZds", "showBps"
    };

    private final PersonRepository repo;
    private final RoomStore roomStore;

    public PersonController(PersonRepository repo, RoomStore roomStore) {
        this.repo = repo;
        this.roomStore = roomStore;
    }

    @GetMapping("/api/lcms/person/list")
    public Map<String, Object> list(@RequestParam(value = "keyword", required = false) String keyword) {
        List<Person> people = repo.findAll(keyword);
        for (Person p : people) {
            attachRoomSettings(p);   // 房间功能开关（从 data/room/{简称}/settings.json 读）
        }
        return Resp.ok(people);
    }

    /** 给人员附上其房间的功能开关；房间不存在则置 null（前端显示「未建房」） */
    private void attachRoomSettings(Person p) {
        String sn = p.getShortName();
        if (sn == null || sn.isBlank() || !roomStore.exists(sn)) {
            p.setRoomSettings(null);
            return;
        }
        p.setRoomSettings(roomStore.settings(sn));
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

        // 简称 = 房间地址（新增时自动建房间）；前端校验只为体验，这里才是兜底
        if (p.getId() == null) {
            if (p.getShortName() == null) {
                log.warn("人员保存失败：简称为空 name={}", p.getName());
                return Resp.err("请填写简称（将作为房间地址）");
            }
            String shortName = RoomStore.validate(p.getShortName());
            if (shortName == null) {
                return Resp.err("简称只能包含大小写字母和数字（1~32 位）");
            }
            // Windows 目录不区分大小写，统一转小写避免 CXD / cxd 撞同一个目录
            shortName = shortName.toLowerCase(Locale.ROOT);
            if (repo.existsByShortName(shortName)) {
                return Resp.err("简称已被使用：" + shortName);
            }
            if (roomStore.exists(shortName)) {
                return Resp.err("地址已被占用：" + shortName);
            }
            p.setShortName(shortName);
        } else {
            Person old = repo.findById(p.getId());
            if (old == null) {
                return Resp.err("人员不存在：#" + p.getId());
            }
            String oldSn = old.getShortName() == null ? "" : old.getShortName().trim();
            String newSn = p.getShortName() == null ? "" : p.getShortName().trim();
            if (!oldSn.equalsIgnoreCase(newSn)) {
                return Resp.err("简称创建后不可修改（房间地址已生效）");
            }
            p.setShortName(oldSn.isEmpty() ? null : oldSn);
        }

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
            // 简称即房间号：先建目录，再入库；入库失败把目录删掉，不留空房间
            try {
                roomStore.create(p.getShortName());
            } catch (Exception e) {
                // 半成品目录（kuaidi/zzz 已建、text.txt 没写成）会占住这个简称，
                // 下次重试会被 exists() 判成「地址已被占用」，这里一并清掉
                roomStore.deleteQuietly(p.getShortName());
                log.error("新增人员失败：创建房间目录出错 shortName={} {}", p.getShortName(), e.getMessage(), e);
                return Resp.err("创建房间目录失败：" + e.getMessage());
            }
            try {
                repo.insert(p);
            } catch (RuntimeException e) {
                roomStore.deleteQuietly(p.getShortName());
                log.error("新增人员失败：入库出错 shortName={} {}", p.getShortName(), e.getMessage(), e);
                return Resp.err("人员保存失败：" + e.getMessage());
            }
            log.info("新增人员：姓名={}, 岗位={}, 代号={}, 简称/房间={}, 关联={}",
                    p.getName(), p.getPosition(), p.getCode(), p.getShortName(), p.getRelations());
        }

        applyRoomSettings(p);
        return Resp.ok();
    }

    /**
     * 房间功能开关：只覆盖前端传上来的字段，其余保持原值。
     * <p>写失败<b>不回滚也不返回错误</b>——人员本身已保存成功，若这里返回 err，前端弹窗不会关、
     * {@code editId} 仍是 null，用户再点一次「保存」就会重复建人。所以只记 error 日志，重编辑可重试。</p>
     */
    private void applyRoomSettings(Person p) {
        if (p.getRoomSettings() == null || p.getShortName() == null) {
            return;
        }
        try {
            Map<String, Object> cur = roomStore.settings(p.getShortName());
            for (String f : ROOM_SWITCH_FIELDS) {
                if (p.getRoomSettings().containsKey(f)) {
                    cur.put(f, Boolean.TRUE.equals(p.getRoomSettings().get(f)));
                }
            }
            roomStore.saveSettings(p.getShortName(), cur);
            log.info("更新房间开关：room={} {}", p.getShortName(), cur);
        } catch (Exception e) {
            log.error("更新房间开关失败：room={} {}", p.getShortName(), e.getMessage(), e);
        }
    }

    @PostMapping("/api/lcms/person/delete")
    public Map<String, Object> delete(@RequestParam("id") Long id) {
        repo.delete(id);
        log.info("删除人员：id={}", id);
        return Resp.ok();
    }

    /**
     * 单独切换某个人员的房间功能开关（列表页勾一下即时保存，不动人员本身）。
     *
     * <p>body：{@code {id, field, value}}；{@code field} 必须是 14 个已知开关之一。</p>
     */
    @PostMapping("/api/lcms/person/room-settings")
    public Map<String, Object> saveRoomSetting(@RequestBody Map<String, Object> body) {
        Object idObj = body == null ? null : body.get("id");
        Object fieldObj = body == null ? null : body.get("field");
        if (idObj == null || fieldObj == null) {
            return Resp.err("参数不完整");
        }
        Long id;
        try {
            id = Long.valueOf(String.valueOf(idObj));
        } catch (NumberFormatException e) {
            return Resp.err("人员 id 非法：" + idObj);
        }
        String field = String.valueOf(fieldObj).trim();
        if (!isRoomSwitchField(field)) {
            return Resp.err("未知开关：" + field);
        }
        Person p = repo.findById(id);
        if (p == null) {
            return Resp.err("人员不存在：#" + id);
        }
        if (p.getShortName() == null || p.getShortName().isBlank()) {
            return Resp.err("该人员没有简称，无法配置房间开关");
        }
        if (!roomStore.exists(p.getShortName())) {
            return Resp.err("房间不存在：" + p.getShortName());
        }
        boolean val = Boolean.TRUE.equals(body.get("value"));
        try {
            Map<String, Object> cur = roomStore.settings(p.getShortName());
            cur.put(field, val);
            roomStore.saveSettings(p.getShortName(), cur);
            log.info("切换房间开关：room={} {}={}", p.getShortName(), field, val);
            return Resp.ok();
        } catch (Exception e) {
            log.error("切换房间开关失败：room={} {} {}", p.getShortName(), field, e.getMessage(), e);
            return Resp.err("保存失败：" + e.getMessage());
        }
    }

    private static boolean isRoomSwitchField(String f) {
        for (String s : ROOM_SWITCH_FIELDS) {
            if (s.equals(f)) {
                return true;
            }
        }
        return false;
    }
}
