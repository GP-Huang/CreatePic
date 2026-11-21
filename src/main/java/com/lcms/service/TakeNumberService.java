package com.lcms.service;

import com.database.shangcheng.OrderRecord;
import com.database.shangcheng.OrderRecordRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lcms.model.Account;
import com.lcms.model.Order;
import com.lcms.model.Person;
import com.lcms.repository.AccountRepository;
import com.lcms.repository.OrderRepository;
import com.lcms.repository.PersonRepository;
import com.lcms.repository.StatusRepository;
import com.shangcheng.service.ReportService;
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
 * 取号业务：取号（原子分配账号）→ 可用/不可用判定 → 可用时录入订单号并报单落库。
 *
 * 关键约定（见 docs/取号功能设计.md）：
 *  - 使用人 = 房间名，一次性写入，不可改；
 *  - available：1=可用，0=不可用；
 *  - 付款人：[默认]→hgp，[下单员]→房间名；
 *  - 已跟单 → 写 order_record + lcms_order；跟单失败 → 按选择状态（直下商品/商城下单）+ 产品只写 lcms_order；
 *  - 保存前每个订单号查 lcms_order.order_no 唯一，重复则阻止保存。
 */
@Service
public class TakeNumberService {

    private static final Logger log = LogManager.getLogger(TakeNumberService.class);

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /** 跟单状态常量（与 lcms_status 种子一致） */
    public static final String STATUS_FOLLOWED = "已跟单";
    public static final String STATUS_DIRECT = "直下商品";
    public static final String STATUS_MALL = "商城下单";

    private final AccountRepository accountRepository;
    private final OrderRepository orderRepository;
    private final OrderRecordRepository orderRecordRepository;
    private final ReportService reportService;
    private final PersonRepository personRepository;
    private final StatusRepository statusRepository;
    private final TakeAddressService takeAddressService;
    private final ObjectMapper mapper = new ObjectMapper();

    public TakeNumberService(AccountRepository accountRepository,
                             OrderRepository orderRepository,
                             OrderRecordRepository orderRecordRepository,
                             ReportService reportService,
                             PersonRepository personRepository,
                             StatusRepository statusRepository,
                             TakeAddressService takeAddressService) {
        this.accountRepository = accountRepository;
        this.orderRepository = orderRepository;
        this.orderRecordRepository = orderRecordRepository;
        this.reportService = reportService;
        this.personRepository = personRepository;
        this.statusRepository = statusRepository;
        this.takeAddressService = takeAddressService;
    }

    // ==================== 当前账号 ====================

    /** 当前账号 + 状态（none=未取号 / pending=已取号待判定 / done=已流转完） */
    public Map<String, Object> current(String room) {
        Account a = accountRepository.findCurrent(room);
        Map<String, Object> m = new LinkedHashMap<>();
        if (a == null || !room.equals(a.getUser())) {
            m.put("phase", "none");
            m.put("account", null);
            m.put("orders", new ArrayList<>());
            return m;
        }
        boolean pending = a.getAvailable() == null || a.getAvailable().isBlank();
        m.put("phase", pending ? "pending" : "done");
        m.put("account", toAccountMap(a, room));
        if (!pending) {
            m.put("orders", orderList(a.getId()));
        } else {
            m.put("orders", new ArrayList<>());
        }
        return m;
    }

    // ==================== 取号 ====================

    /** 原子取号：id 最小、user 为空的账号写入 user=房间名 */
    public Map<String, Object> take(String room) {
        String now = LocalDateTime.now().format(FMT);
        int n = accountRepository.takeFirstFree(room, now);
        if (n == 0) {
            log.warn("取号失败：无空闲账号 room={}", room);
            throw new IllegalArgumentException("没有空闲账号，请联系管理员补充账号池");
        }
        Account a = accountRepository.findCurrent(room);
        log.info("取号成功：room={} accountId={}", room, a == null ? null : a.getId());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("account", toAccountMap(a, room));
        return m;
    }

    // ==================== 主动搜索账号 ====================

    /** 搜索关键字最小长度 */
    private static final int SEARCH_MIN_LEN = 6;

    /** 抖音号最小长度：去空白后必须**大于**该值 */
    private static final int DOUYIN_MIN_LEN = 6;

    /** 抖音号有效长度（去空白） */
    private static int douyinLen(String douyinNo) {
        return douyinNo == null ? 0 : douyinNo.replaceAll("\\s+", "").length();
    }

    /** 抖音号校验：必填且去空白后大于 6 位 */
    private static void validateDouyinNo(String douyinNo) {
        int len = douyinLen(douyinNo);
        if (len == 0) {
            throw new IllegalArgumentException("该账号没有抖音号，请先填写抖音号");
        }
        if (len <= DOUYIN_MIN_LEN) {
            throw new IllegalArgumentException("抖音号需大于 " + DOUYIN_MIN_LEN + " 位");
        }
    }

    /** 模糊搜索空闲账号（user 为空），关键字至少 6 位；只返回可使用的展示字段 */
    public List<Map<String, Object>> searchFreeAccounts(String keyword) {
        String kw = keyword == null ? "" : keyword.trim();
        if (kw.length() < SEARCH_MIN_LEN) {
            throw new IllegalArgumentException("搜索关键字至少 " + SEARCH_MIN_LEN + " 位");
        }
        List<Map<String, Object>> list = new ArrayList<>();
        for (Account a : accountRepository.searchFree(kw)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", a.getId());
            m.put("douyinNo", a.getDouyinNo());
            m.put("phone", a.getPhone());
            m.put("email", a.getEmail());
            m.put("loginMethod", a.getLoginMethod());
            m.put("accountNo", a.getAccountNo());
            list.add(m);
        }
        return list;
    }

    /**
     * 主动使用指定空闲账号：分配 user = 房间名（一次性写入），并重置为「待判定」；
     * 本房间原先待判定（available 空）的账号释放回账号池，保证一个房间同一时刻只有一个当前号。
     */
    public Map<String, Object> useAccount(String room, Object accountId) {
        Long id;
        try {
            id = Long.parseLong(String.valueOf(accountId == null ? "" : accountId).trim());
        } catch (Exception e) {
            throw new IllegalArgumentException("账号 id 无效");
        }
        if (accountRepository.findById(id) == null) {
            throw new IllegalArgumentException("账号不存在：" + id);
        }
        // 先分配（仅 user 为空时生效），失败则不动本房间原账号
        if (accountRepository.assignTo(id, room) == 0) {
            Account cur = accountRepository.findById(id);
            if (cur == null || !room.equals(cur.getUser())) {
                throw new IllegalArgumentException("该账号已被使用，请重新搜索");
            }
        }
        // 释放本房间其他待判定账号
        for (Account old : accountRepository.findPendingByUser(room)) {
            if (old.getId().equals(id)) {
                continue;
            }
            accountRepository.release(old.getId());
            log.info("账号切换释放：room={} accountId={}", room, old.getId());
        }
        Account a = accountRepository.findById(id);
        log.info("搜索使用账号：room={} accountId={}", room, id);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("account", toAccountMap(a, room));
        return m;
    }

    // ==================== 不可用分支 ====================

    /** 补录抖音号（界面上填完立即保存，保存后该行变回普通账号字段） */
    public Map<String, Object> saveDouyinNo(String room, String douyinNo) {
        Account a = requireEditableAccount(room);
        validateDouyinNo(douyinNo);
        String dy = douyinNo.trim();
        accountRepository.updateDouyinNo(a.getId(), dy);
        a.setDouyinNo(dy);
        log.info("补录抖音号：room={} accountId={} douyinNo={}", room, a.getId(), dy);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("account", toAccountMap(a, room));
        return m;
    }

    /** 标记不可用：available=0 + 原因 + 截图（最多 5 张）；账号缺抖音号时若有传入则顺便补写 */
    public void markUnavailable(String room, String reason, List<String> images, String douyinNo) {
        Account a = requirePendingAccount(room);
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("不可用原因不能为空");
        }
        if (images != null && images.size() > 5) {
            throw new IllegalArgumentException("截图最多 5 张");
        }
        String dy = douyinNo == null ? "" : douyinNo.trim();
        if (!dy.isEmpty() && douyinLen(a.getDouyinNo()) == 0) {
            validateDouyinNo(dy);
            accountRepository.updateDouyinNo(a.getId(), dy);
            log.info("账号补录抖音号（不可用分支）：room={} accountId={} douyinNo={}", room, a.getId(), dy);
        }
        String imgJson = "[]";
        try {
            imgJson = mapper.writeValueAsString(images == null ? List.of() : images);
        } catch (Exception e) {
            log.warn("序列化截图失败，按空处理：{}", e.getMessage());
        }
        accountRepository.markAvailable(a.getId(), "0", reason.trim(), imgJson);
        log.info("账号判定不可用：room={} accountId={} reason={}", room, a.getId(), reason.trim());
    }

    // ==================== 可用分支（报单） ====================

    /** 点「+」：查唯一 + 首次报单预览。返回 {followed, market, productName, shopName, commission} */
    public Map<String, Object> preview(String room, String orderNo) {
        requireEditableAccount(room);
        String no = validateOrderNo(orderNo);
        if (orderRepository.existsByOrderNo(no)) {
            throw new IllegalArgumentException("订单号 " + no + " 已被填写，请勿重复");
        }
        OrderRecord r = reportService.report(no);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("orderNo", no);
        m.put("followed", r != null);
        if (r != null) {
            m.put("market", r.getMarket());
            m.put("productName", r.getProductName());
            m.put("shopName", r.getShopName());
            m.put("commission", r.getCommission());
        }
        return m;
    }

    /** 保存：查唯一 + 重试报单 + 查单落库。返回每行回显。
     *  跟单失败的行必须由前端选择状态（直下商品/商城下单）并填写产品。
     *  账号缺抖音号时必须由前端传入 douyinNo 并补写到 lcms_account。 */
    public Map<String, Object> save(String room, String payer, String douyinNo, List<Map<String, Object>> orderRows) {
        Account a = requireEditableAccount(room);
        if (orderRows == null || orderRows.isEmpty()) {
            throw new IllegalArgumentException("请至少填写一个订单号");
        }
        // 账号抖音号校验（先校验再做后续清空/落库，避免半途破坏数据）
        String dy = douyinNo == null ? "" : douyinNo.trim();
        if (douyinLen(a.getDouyinNo()) == 0) {
            validateDouyinNo(dy);
            accountRepository.updateDouyinNo(a.getId(), dy);
            a.setDouyinNo(dy);
            log.info("账号补录抖音号：room={} accountId={} douyinNo={}", room, a.getId(), dy);
        }
        boolean reSave = "1".equals(a.getAvailable());
        String payerValue = resolvePayer(room, payer);
        String follower = room; // 下单员 = 房间名
        // 下单地址：取自本账号（生成后永久固定，修改重存也不会变）
        String orderAddress = takeAddressService.ensure(a);
        String orderAddrCodes = a.getAddrCodes();   // 与地址同序的段编号（快照到订单）

        List<Map<String, Object>> results = new ArrayList<>();
        List<String> normalized = new ArrayList<>();
        for (Map<String, Object> raw : orderRows) {
            String no = validateOrderNo(str(raw, "orderNo"));
            if (normalized.contains(no)) {
                throw new IllegalArgumentException("订单号 " + no + " 重复");
            }
            normalized.add(no);
        }
        // 修改后重存：先清空本账号旧订单与报单记录，再重新落库
        if (reSave) {
            orderRepository.deleteByAccountId(a.getId());
            orderRecordRepository.deleteByAccountId(a.getId());
        }
        // 先统一查唯一，任一重复即阻止保存（避免半途落库）
        for (String no : normalized) {
            if (orderRepository.existsByOrderNo(no)) {
                throw new IllegalArgumentException("订单号 " + no + " 已被填写，无法保存");
            }
        }

        String now = LocalDateTime.now().format(FMT);
        for (int i = 0; i < normalized.size(); i++) {
            String no = normalized.get(i);
            Map<String, Object> src = orderRows.get(i);
            try {
                OrderRecord r = reportService.report(no);
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("orderNo", no);
                if (r != null) {
                    r.setAccountId(a.getId());
                    r.setCreatedAt(now);
                    r.setUpdatedAt(now);
                    orderRecordRepository.upsert(r);
                    insertOrder(a.getId(), no, STATUS_FOLLOWED, r.getMarket(), r.getProductName(),
                            follower, payerValue, r.getPayAmount(), r.getCommission(), r.getCommissionRate(),
                            orderAddress, orderAddrCodes);
                    row.put("status", STATUS_FOLLOWED);
                    row.put("market", r.getMarket());
                    row.put("product", r.getProductName());
                    log.info("订单已跟单：room={} accountId={} orderNo={} market={}",
                            room, a.getId(), no, r.getMarket());
                } else {
                    // 跟单失败：必须显式选择状态（直下商品/商城下单）并填写产品
                    String chosen = str(src, "status");
                    String product = str(src, "product");
                    if (!STATUS_DIRECT.equals(chosen) && !STATUS_MALL.equals(chosen)) {
                        throw new IllegalArgumentException("订单号 " + no + " 跟单失败，请选择状态（直下商品/商城下单）");
                    }
                    if (product == null || product.isBlank()) {
                        throw new IllegalArgumentException("订单号 " + no + " 跟单失败，请填写产品");
                    }
                    // 价格（选填）→ lcms_order.pay_amount，用于后续算利润；不填则留空
                    Double price = parsePrice(str(src, "payAmount"), no);
                    insertOrder(a.getId(), no, chosen, null, product,
                            follower, payerValue, price, null, null, orderAddress, orderAddrCodes);
                    row.put("status", chosen);
                    row.put("product", product);
                    if (price != null) {
                        row.put("price", price);
                    }
                    log.info("订单跟单失败，按「{}」保存：room={} accountId={} orderNo={} product={} price={}",
                            chosen, room, a.getId(), no, product, price);
                }
                results.add(row);
            } catch (Exception e) {
                log.error("保存订单失败：room={} orderNo={} {}", room, no, e.getMessage(), e);
                throw new IllegalArgumentException("保存失败（订单号 " + no + "）：" + e.getMessage());
            }
        }

        // 全部完成后标记账号可用；首次保存才写账号编号（修改重存保持原编号）
        accountRepository.markAvailable(a.getId(), "1", null, null);
        if (!reSave) {
            assignAccountNo(room, a.getId());
        }
        log.info("账号保存完成：room={} accountId={} 共{}单", room, a.getId(), normalized.size());

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("accountId", a.getId());
        m.put("payer", payerValue);
        m.put("orders", results);
        return m;
    }

    // ==================== 内部工具 ====================

    private Account requirePendingAccount(String room) {
        Account a = accountRepository.findCurrent(room);
        if (a == null || !room.equals(a.getUser())) {
            throw new IllegalArgumentException("请先取号");
        }
        if (a.getAvailable() != null && !a.getAvailable().isBlank()) {
            throw new IllegalArgumentException("当前账号已流转完成，请重新取号");
        }
        return a;
    }

    /** 可取号录入/修改订单的账号：available 为空或 1 均可；不可用 0 则拒绝。 */
    private Account requireEditableAccount(String room) {
        Account a = accountRepository.findCurrent(room);
        if (a == null || !room.equals(a.getUser())) {
            throw new IllegalArgumentException("请先取号");
        }
        if ("0".equals(a.getAvailable())) {
            throw new IllegalArgumentException("当前账号不可用，无法录入订单");
        }
        return a;
    }

    private String validateOrderNo(String orderNo) {
        if (orderNo == null) {
            throw new IllegalArgumentException("订单号不能为空");
        }
        String s = orderNo.trim();
        if (!s.matches("\\d{10,21}")) {
            throw new IllegalArgumentException("订单号需为 10~21 位纯数字：" + s);
        }
        return s;
    }

    private String resolvePayer(String room, String payer) {
        if ("self".equals(payer)) {
            return room;
        }
        return "hgp"; // [默认] → hgp
    }

    private static String str(Map<String, Object> m, String key) {
        Object v = m == null ? null : m.get(key);
        return v == null ? null : v.toString().trim();
    }

    /** 价格（选填）：空 → null；非法/负数 → 抛错。允许带全角/半角人民币符号 */
    private static Double parsePrice(String raw, String orderNo) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String s = raw.replace("¥", "").replace("￥", "").replace(",", "").trim();
        try {
            double v = Double.parseDouble(s);
            if (v < 0) {
                throw new IllegalArgumentException("订单号 " + orderNo + " 的价格不能为负数");
            }
            return v;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("订单号 " + orderNo + " 的价格格式不正确：" + raw);
        }
    }

    private void insertOrder(Long accountId, String orderNo, String status, String followSystem,
                             String product, String follower, String payer,
                             Double payAmount, Double commission, Double commissionRate,
                             String orderAddress, String addrCodes) {
        Long statusId = statusRepository.findIdByName(status);
        if (statusId == null) {
            throw new IllegalArgumentException("跟单状态不存在：" + status);
        }
        Order o = new Order();
        o.setAccountId(accountId);
        o.setOrderNo(orderNo);
        o.setStatus(status);
        o.setStatusId(statusId.intValue());
        o.setFollowSystem(followSystem);
        o.setProduct(product);
        o.setFollower(follower);
        o.setPayer(payer);
        o.setOrderAddress(orderAddress);
        o.setAddrCodes(addrCodes);
        // 不写默认 is_refunded：NULL = 未填（跟单员「需退款」Tab 的待办），0 = 不退款，1 = 已退款
        if (payAmount != null) {
            o.setPayAmount(String.valueOf(payAmount));
        }
        if (commission != null) {
            o.setRebateAmount(String.valueOf(commission));
        }
        if (commissionRate != null) {
            o.setRebateRate(String.valueOf(commissionRate));
        }
        orderRepository.insert(o);
    }

    private List<Map<String, Object>> orderList(Long accountId) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Order o : orderRepository.findByAccountId(accountId)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("orderNo", o.getOrderNo());
            m.put("status", o.getStatus());
            m.put("followSystem", o.getFollowSystem());
            m.put("product", o.getProduct());
            m.put("payer", o.getPayer());
            m.put("rebateAmount", o.getRebateAmount());
            m.put("rebateRate", o.getRebateRate());
            list.add(m);
        }
        return list;
    }

    /** 只暴露展示字段 + 判定字段，隐藏 teenPassword；顺带保证取号地址已生成（首次生成后永久固定） */
    private Map<String, Object> toAccountMap(Account a, String room) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", a.getId());
        m.put("douyinNo", a.getDouyinNo());
        m.put("phone", a.getPhone());
        m.put("email", a.getEmail());
        m.put("verifyLink", a.getVerifyLink());
        m.put("password", a.getPassword());
        m.put("loginMethod", a.getLoginMethod());
        m.put("available", a.getAvailable());
        m.put("unavailableReason", a.getUnavailableReason());
        m.put("unavailableImage", a.getUnavailableImage());
        boolean pending = a.getAvailable() == null || a.getAvailable().isBlank();
        m.put("accountNo", pending ? previewAccountNo(room) : a.getAccountNo());
        // 下单地址：随机地址||||附近地址||||小区地址（绑定账号，生成后刷新/切回都不变）
        String orderAddress = takeAddressService.ensure(a);
        Map<String, String> addr = TakeAddressService.describe(orderAddress);
        m.put("orderAddress", orderAddress);
        m.put("addrCodes", a.getAddrCodes());
        m.put("addrSlots", TakeAddressService.slotsOf(a));
        m.put("addrRandom", addr.get("random"));
        m.put("addrNearby", addr.get("nearby"));
        m.put("addrCommunity", addr.get("community"));
        return m;
    }

    /** 预显示账号编号：人员代号 + (当前有效账号数 + 1)，仅在可用且保存成功后真正落库 */
    private String previewAccountNo(String room) {
        Person p = personRepository.findByShortName(room);
        if (p == null || p.getCode() == null || p.getCode().isBlank()) {
            return null;
        }
        return p.getCode() + (accountRepository.countValidByUser(room) + 1);
    }

    /** 保存成功后写账号编号：人员代号 + 该人当前有效账号数量（保证数字值 = 真实有效账号数） */
    private void assignAccountNo(String room, Long accountId) {
        Person p = personRepository.findByShortName(room);
        if (p == null || p.getCode() == null || p.getCode().isBlank()) {
            return;
        }
        int n = accountRepository.countValidByUser(room);
        String accountNo = p.getCode() + n;
        accountRepository.updateAccountNo(accountId, accountNo);
        log.info("分配账号编号：room={} accountId={} accountNo={}", room, accountId, accountNo);
    }
}
