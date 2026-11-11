package com.lcms.service;

import com.lcms.model.Account;
import com.lcms.model.Order;
import com.lcms.repository.AccountRepository;
import com.lcms.repository.MissExpressRepository;
import com.lcms.repository.OrderRepository;
import com.lcms.repository.PersonRepository;
import com.zzz.RoomStore;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 库管入库：扫码/输入 10~40 位快递单号，匹配 lcms_order.express_no（还没入库的），
 * 命中则写 scan_express_no + picked_up=是（入库）；命中但缺产品 → 要求补产品后入库。
 */
@Service
public class WarehouseService {

    private static final Logger log = LogManager.getLogger(WarehouseService.class);

    private final OrderRepository orderRepository;
    private final PersonRepository personRepository;
    private final RoomStore roomStore;
    private final MissExpressRepository missExpressRepository;
    private final AccountRepository accountRepository;

    public WarehouseService(OrderRepository orderRepository, PersonRepository personRepository,
                            RoomStore roomStore, MissExpressRepository missExpressRepository,
                            AccountRepository accountRepository) {
        this.orderRepository = orderRepository;
        this.personRepository = personRepository;
        this.roomStore = roomStore;
        this.missExpressRepository = missExpressRepository;
        this.accountRepository = accountRepository;
    }

    /** 入口是否可见：房间开关 showWarehouse 打开，且该房间存在 position=库管 的人员 */
    public boolean enabled(String room) {
        return roomStore.showWarehouse(room) && personRepository.findByShortNameAndPosition(room, "库管") != null;
    }

    /** 要求当前房间是库管，否则抛错 */
    private void requireWarehouse(String room) {
        if (personRepository.findByShortNameAndPosition(room, "库管") == null) {
            throw new IllegalArgumentException("当前房间不是库管，无权访问");
        }
    }

    /** 扫码匹配：命中且不缺产品 → 直接入库（无留证图） */
    public Map<String, Object> scan(String room, String code) {
        return scan(room, code, null);
    }

    /**
     * 扫码匹配 + 留证图（imageName 为已保存到 uploads 的文件名，可为 null）。
     * 命中时：写 scan_express_no + picked_up=是 + scan_image（所有命中订单），记流水。
     */
    public Map<String, Object> scan(String room, String code, String imageName) {
        requireWarehouse(room);
        String c = validate(code);
        List<Order> matched = orderRepository.findPendingByExpressNo(c);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("matched", matched.size());
        if (!matched.isEmpty()) {
            markScanned(room, matched, c, "库管", imageName);
            if (imageName != null && !imageName.isBlank()) {
                m.put("image", imageName);
            }
            return m;
        }
        // 未匹配：已入库过 → 提示（并把入库时间刷成本次扫码时间）；已录过漏单 → 提示；否则 → 让前端弹窗填产品
        List<Order> scanned = orderRepository.findScannedByExpressNo(c);
        if (!scanned.isEmpty()) {
            String now = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
            int touched = orderRepository.touchScanExpressNoTime(c, now);
            m.put("already", true);
            m.put("scanExpressNoTime", now);
            log.info("库管重复入库：room={} code={} 刷新入库时间={} 订单数={}", room, c, now, touched);
        } else if (missExpressRepository.existsByExpressNo(c)) {
            m.put("missed", true);
        } else {
            m.put("unmatched", true);
        }
        return m;
    }

    /** 补产品并入库（无图） */
    public void confirm(String room, String code, String product) {
        confirm(room, code, product, null);
    }

    /** 补产品并入库（imageName 为留证图，可为 null） */
    public void confirm(String room, String code, String product, String imageName) {
        requireWarehouse(room);
        String c = validate(code);
        if (product == null || product.trim().isEmpty()) {
            throw new IllegalArgumentException("请填写产品");
        }
        List<Order> matched = orderRepository.findPendingByExpressNo(c);
        if (!matched.isEmpty()) {
            // 弹窗期间跟单员把单号补上了：直接入库，并把留证图一并写入
            markScanned(room, matched, c, "库管", imageName);
            return;
        }
        // 未匹配：记录到漏单表（快递单号唯一，重复会提示；图一并保存，等匹配时回填到订单）
        if (missExpressRepository.existsByExpressNo(c)) {
            throw new IllegalArgumentException("已经录该快递");
        }
        missExpressRepository.insert(c, product.trim(), imageName);
        log.info("库管记录漏单快递：room={} code={} product={} 留证图={}", room, c, product.trim(), imageName);
    }

    /** 对所有命中订单：写扫码单号 + 已取件（+ 留证图）→ 记流水（已入库的不重复计） */
    private void markScanned(String room, List<Order> matched, String code, String operator, String imageName) {
        int done = 0;
        for (Order o : matched) {
            int n = orderRepository.markScanned(o.getId(), code, imageName);
            if (n > 0) {
                orderRepository.insertExpressLog(o.getId(), "取件入库", code, operator);
                done++;
            }
        }
        log.info("库管入库：room={} code={} 单数={} 操作人={} 留证图={}", room, code, done, operator, imageName);
    }

    /**
     * 漏单匹配入库（定时任务调用）：漏单表里还没匹配的快递单号，
     * 一旦出现在 {@code lcms_order.express_no}（跟单员后来补填了），
     * 就按“人工扫码入库”一样的逻辑处理：写 scan_express_no + picked_up=是 + 记流水，
     * 然后把该漏单标记为已匹配（updated_at = 入库时间）。
     *
     * @return 本次完成入库的漏单条数
     */
    public int matchMissExpress() {
        List<Map<String, Object>> rows = missExpressRepository.findUnmatched();
        int done = 0;
        for (Map<String, Object> r : rows) {
            Object codeObj = r.get("express_no");
            if (codeObj == null) {
                continue;
            }
            String code = codeObj.toString().trim();
            if (code.isEmpty()) {
                continue;
            }
            // 只处理“还没入库”的订单；已入库 / 还未出现 → 跳过，下轮再看
            List<Order> matched = orderRepository.findPendingByExpressNo(code);
            if (matched.isEmpty()) {
                continue;
            }
            // 漏单录入时存过留证图的，一并回填到订单 scan_image
            Object imgObj = r.get("image");
            String image = imgObj == null ? null : imgObj.toString();
            markScanned("漏单匹配", matched, code, "系统-漏单匹配", image);
            Object idObj = r.get("id");
            if (idObj instanceof Number num) {
                missExpressRepository.markMatched(num.longValue(),
                        LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
            }
            done++;
        }
        return done;
    }

    /** 长度校验：10~40 位字符 */
    private String validate(String code) {
        if (code == null || (code = code.trim()).isEmpty()) {
            throw new IllegalArgumentException("请输入快递单号");
        }
        if (code.length() < 10 || code.length() > 40) {
            throw new IllegalArgumentException("快递单号需为 10~40 位字符");
        }
        return code;
    }

    // ==================== 后台账号弹窗 ====================

    /**
     * 库管点「需入库」卡片右上角的账号编号 → 查看该账号的后台信息（只读）。
     * 返回跟单页那一套字段（不含下单地址），前端弹窗展示 + 点值复制。
     *
     * @return 未找到时仅含 found=false
     */
    public Map<String, Object> accountInfo(String room, String accountNo) {
        requireWarehouse(room);
        Map<String, Object> m = new LinkedHashMap<>();
        String no = accountNo == null ? "" : accountNo.trim();
        Account a = accountRepository.findByAccountNo(no);
        if (a == null) {
            m.put("found", false);
            log.info("库管查看后台账号：room={} accountNo={} 未找到", room, no);
            return m;
        }
        m.put("found", true);
        m.put("accountNo", a.getAccountNo());
        m.put("douyinNo", a.getDouyinNo());
        m.put("phone", a.getPhone());
        m.put("email", a.getEmail());
        m.put("password", a.getPassword());
        m.put("verifyLink", a.getVerifyLink());
        m.put("loginMethod", a.getLoginMethod());
        log.info("库管查看后台账号：room={} accountNo={}", room, no);
        return m;
    }

    // ==================== 需入库 Tab ====================

    /** 等待入库：跟单员已确认到货（arrived=是）但库管还没扫码入库（scan_express_no 为空） */
    private static final String PENDING_WAIT_INBOUND =
            "(TRIM(IFNULL(o.arrived, '')) = '是' " +
                    "AND (o.scan_express_no IS NULL OR TRIM(o.scan_express_no) = ''))";

    /** 需入库列表（库管看全局，不按下单员过滤） */
    public Map<String, Object> pending(String room) {
        requireWarehouse(room);
        List<Map<String, Object>> list = new ArrayList<>();
        for (Map<String, Object> r : orderRepository.listInboundPending(PENDING_WAIT_INBOUND)) {
            list.add(toPendingDto(r));
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("total", list.size());
        m.put("orders", list);
        log.info("库管需入库列表：room={} total={}", room, list.size());
        return m;
    }

    private static Map<String, Object> toPendingDto(Map<String, Object> r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.get("id"));
        m.put("orderNo", r.get("order_no"));
        m.put("status", r.get("status_name"));
        m.put("product", r.get("product"));
        m.put("expressNo", r.get("express_no"));
        m.put("expressTime", r.get("express_time"));
        m.put("arrivedTime", r.get("arrived_time"));
        m.put("pickupCode", r.get("pickup_code"));
        m.put("arrived", r.get("arrived"));
        m.put("arrivedRemark", r.get("arrived_remark"));
        m.put("arrivedImage", r.get("arrived_image"));
        m.put("addressChanged", r.get("address_changed"));
        m.put("addressChangeResult", r.get("address_change_result"));
        m.put("noChangeAddressReason", r.get("no_change_address_reason"));
        m.put("follower", r.get("follower"));
        m.put("orderTime", r.get("order_time"));
        m.put("accountNo", r.get("account_no"));
        m.put("douyinNo", r.get("douyin_no"));
        m.put("room", r.get("room"));
        m.put("expressHistoryCount", r.get("express_history_count"));
        return m;
    }

    /**
     * 需入库卡片：历史快递单号（商家换单留下的旧号，新的在前）。
     * 只读；库管看全局，不校验订单归属，只校验当前房间是库管。
     */
    public List<Map<String, Object>> expressHistory(String room, Long orderId) {
        requireWarehouse(room);
        if (orderId == null) {
            throw new IllegalArgumentException("缺少订单 id");
        }
        List<Map<String, Object>> list = new ArrayList<>();
        for (Map<String, Object> r : orderRepository.listExpressHistory(orderId)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("oldNo", r.get("old_no"));
            m.put("newNo", r.get("new_no"));
            m.put("reason", r.get("reason"));
            m.put("follower", r.get("follower"));
            m.put("createdAt", r.get("created_at"));
            list.add(m);
        }
        return list;
    }
}
