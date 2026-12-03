package com.lcms.service;

import com.lcms.model.Person;
import com.lcms.model.WcAccount;
import com.lcms.repository.PersonRepository;
import com.lcms.repository.WcAccountRepository;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * WC 取号：分配账号 → 可用/不可用判定 → 写账号编号（无报单）。
 */
@Service
public class WcTakeNumberService {

    private static final Logger log = LogManager.getLogger(WcTakeNumberService.class);
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final WcAccountRepository repo;
    private final PersonRepository personRepository;

    public WcTakeNumberService(WcAccountRepository repo, PersonRepository personRepository) {
        this.repo = repo;
        this.personRepository = personRepository;
    }

    /** 当前账号 + 状态（none=未取号 / pending=已取号待判定 / done=已判定）。 */
    public Map<String, Object> current(String room) {
        WcAccount a = repo.findCurrent(room);
        Map<String, Object> m = new LinkedHashMap<>();
        if (a == null || !room.equals(a.getUser())) {
            m.put("phase", "none");
            m.put("account", null);
            return m;
        }
        boolean pending = a.getAvailable() == null || a.getAvailable().isBlank();
        m.put("phase", pending ? "pending" : "done");
        m.put("account", toMap(a, pending ? previewAccountNo(room) : a.getAccountNo()));
        return m;
    }

    /** 原子取号：id 最小、user 为空的账号写入 user=房间名。 */
    public Map<String, Object> take(String room) {
        String now = LocalDateTime.now().format(FMT);
        int n = repo.takeFirstFree(room, now);
        if (n == 0) {
            log.warn("WC 取号失败：无空闲账号 room={}", room);
            throw new IllegalArgumentException("没有空闲账号，请联系管理员补充 WC 账号池");
        }
        log.info("WC 取号成功：room={}", room);
        return current(room);
    }

    /** 保存判定：available=1/0；不可用时原因必填；可用时写账号编号。 */
    public Map<String, Object> save(String room, String available, String reason, String useMethod) {
        WcAccount a = requirePending(room);
        if (!"1".equals(available) && !"0".equals(available)) {
            throw new IllegalArgumentException("请选择是否可用");
        }
        if ("0".equals(available) && (reason == null || reason.isBlank())) {
            throw new IllegalArgumentException("不可用时必须填写不可用原因");
        }
        String method = (useMethod == null || useMethod.isBlank()) ? a.getUseMethod() : useMethod.trim();
        repo.markAvailable(a.getId(), available, "0".equals(available) ? reason.trim() : null, method);
        if ("1".equals(available)) {
            WcAccount updated = repo.findById(a.getId());
            if (updated != null && (updated.getAccountNo() == null || updated.getAccountNo().isBlank())) {
                assignAccountNo(room, a.getId());
            }
        }
        WcAccount updated = repo.findById(a.getId());
        log.info("WC 账号判定：room={} id={} available={} accountNo={}",
                room, a.getId(), available, updated == null ? null : updated.getAccountNo());
        return toMap(updated, null);
    }

    private WcAccount requirePending(String room) {
        WcAccount a = repo.findCurrent(room);
        if (a == null || !room.equals(a.getUser())) {
            throw new IllegalArgumentException("请先取号");
        }
        if (a.getAvailable() != null && !a.getAvailable().isBlank()) {
            throw new IllegalArgumentException("当前账号已流转完成，请取下一个号");
        }
        return a;
    }

    private Map<String, Object> toMap(WcAccount a, String accountNoOverride) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (a == null) {
            return m;
        }
        m.put("id", a.getId());
        m.put("wechatNo", a.getWechatNo());
        m.put("wechatPassword", a.getWechatPassword());
        m.put("a16Key", a.getA16Key());
        m.put("phone", a.getPhone());
        m.put("verifyCode", a.getVerifyCode());
        m.put("available", a.getAvailable());
        m.put("unavailableReason", a.getUnavailableReason());
        m.put("user", a.getUser());
        m.put("useMethod", a.getUseMethod());
        m.put("accountNo", accountNoOverride != null ? accountNoOverride : a.getAccountNo());
        return m;
    }

    /**
     * 下一个账号编号：人员代号 + (该代号<b>全局</b>已用最大序号 + 1)。
     * 口径与 LCMS 的 {@code TakeNumberService.nextAccountNo} 完全一致（2026-12-04 对齐）。
     */
    private String nextAccountNo(String room) {
        Person p = personRepository.findByShortName(room);
        if (p == null || p.getCode() == null || p.getCode().isBlank()) {
            return null;
        }
        String code = p.getCode().trim();
        return code + (repo.maxSeqByCode(code) + 1);
    }

    private String previewAccountNo(String room) {
        return nextAccountNo(room);
    }

    /**
     * 写账号编号：只在为空时写（幂等，重复保存不改已有编号）。
     * 并发撞唯一索引时重新算号重试，最多 3 次。
     */
    private void assignAccountNo(String room, Long id) {
        for (int attempt = 1; attempt <= 3; attempt++) {
            String accountNo = nextAccountNo(room);
            if (accountNo == null) {
                log.warn("未配置人员代号，跳过 WC 账号编号：room={} id={}", room, id);
                return;
            }
            try {
                if (repo.updateAccountNoIfBlank(id, accountNo) > 0) {
                    log.info("分配 WC 账号编号：room={} id={} accountNo={}", room, id, accountNo);
                }
                return;
            } catch (Exception e) {
                log.warn("写 WC 账号编号失败（第{}/3次，重算重试）：room={} id={} accountNo={} {}",
                        attempt, room, id, accountNo, e.getMessage());
            }
        }
        log.error("WC 账号编号连续 3 次写入失败，需人工处理：id={} room={}", id, room);
    }
}
