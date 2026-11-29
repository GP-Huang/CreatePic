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

    /** 原子取号：id 最小、user 为空且尚未判定可用性的账号，写入 user=房间名 */
    public Map<String, Object> take(String room) {
        String now = LocalDateTime.now().format(FMT);
        Long accountId = accountRepository.takeFirstFree(room, now);
        if (accountId == null) {
            log.warn("取号失败：无空闲账号 room={}", room);
            throw new IllegalArgumentException("没有空闲账号，请联系管理员补充账号池");
        }
        // 直接用刚分配到的那条，不再用 findCurrent 兜底：
        // findCurrent 的兜底是「user=房间 里 id 最大者」，房间里有更晚的已判定账号时会返回那一条，
        // 表现为「提示取号成功但页面还是上一个账号」。
        Account a = accountRepository.findById(accountId);
        if (a == null) {
            throw new IllegalArgumentException("取号失败：账号不存在（id=" + accountId + "）");
        }
        log.info("取号成功：room={} accountId={}", room, accountId);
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
     *
     * <p><b>例外：已录过单的账号不释放</b>——只把它补标记为「可用」并保留 {@code user}。
     * 因为跟单页是按 {@code lcms_account.user = 下单员简称} 过滤的，一旦置空，
     * 该账号下的订单在跟单页三个 Tab 和搜索里都会消失。</p>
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
        // 释放本房间其他待判定账号（**已经录过单的账号不释放**，否则跟单员会看不到该账号的订单）
        for (Account old : accountRepository.findPendingByUser(room)) {
            if (old.getId().equals(id)) {
                continue;
            }
            if (accountRepository.hasOrders(old.getId())) {
                // 有订单：保留 user（跟单页还要按它查），只把「待判定」补成「可用」，不再参与后续释放
                accountRepository.markAvailable(old.getId(), "1", null, null);
                log.info("账号切换保留：room={} accountId={}（已有订单，不释放）", room, old.getId());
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

    /** 补录抖音号（账号没有抖音号时，填完立即保存）；accountId 用于校验页面未过期 */
    public Map<String, Object> saveDouyinNo(String room, Long accountId, String douyinNo) {
        Account a = requireEditableAccount(room, accountId);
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
    public void markUnavailable(String room, Long accountId, String reason, List<String> images, String douyinNo) {
        Account a = requirePendingAccount(room, accountId);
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
    public Map<String, Object> save(String room, Long accountId, String payer, String douyinNo, List<Map<String, Object>> orderRows) {
        Account a = requireEditableAccount(room, accountId);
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

        // 全部完成后标记账号可用；账号编号幂等补写（已有编号不覆盖，所以重存分支也安全）
        accountRepository.markAvailable(a.getId(), "1", null, null);
        assignAccountNo(room, a.getId());
        log.info("账号保存完成：room={} accountId={} 共{}单", room, a.getId(), normalized.size());

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("accountId", a.getId());
        m.put("payer", payerValue);
        m.put("orders", results);
        return m;
    }

    // ==================== 内部工具 ====================

    /**
     * 校验前端页面上的账号与本房间「当前账号」一致。
     *
     * <p>页面停留过久、或在别处（另一个标签页 / 别人）换了号，前端就会拿旧的
     * {@code accountId} 提交；这里直接拒绝，避免把抖音号 / 订单 / 可用性判定
     * 写到**另一个账号**上（2026-11-26 C15 错录事故就是这个原因）。</p>
     */
    private Account requireAccount(String room, Long accountId) {
        Account a = accountRepository.findCurrent(room);
        if (a == null || !room.equals(a.getUser())) {
            throw new IllegalArgumentException("请先取号");
        }
        if (accountId == null) {
            throw new IllegalArgumentException("页面已过期（缺少账号标识），请刷新后重试");
        }
        if (!accountId.equals(a.getId())) {
            throw new IllegalArgumentException("页面已过期（当前账号已变更），请刷新后重试");
        }
        return a;
    }

    private Account requirePendingAccount(String room, Long accountId) {
        Account a = requireAccount(room, accountId);
        if (a.getAvailable() != null && !a.getAvailable().isBlank()) {
            throw new IllegalArgumentException("当前账号已流转完成，请重新取号");
        }
        return a;
    }

    /** 取号录入/修改订单的账号（不校验页面 accountId，供不写库的预览使用）：available 为空或 1 均可，0 则拒绝。 */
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

    /** 写库用的校验：先校验页面 accountId，再判断可用性。 */
    private Account requireEditableAccount(String room, Long accountId) {
        Account a = requireAccount(room, accountId);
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

    /**
     * 预显示账号编号 = {@link #nextAccountNo}（与真正落库同一个公式，预览值就是保存后会写进去的值）。
     */
    private String previewAccountNo(String room) {
        return nextAccountNo(room);
    }

    /**
     * 下一个账号编号：人员代号 + (该代号<b>全局</b>已用最大序号 + 1)。
     *
     * <p>序号必须<b>全局</b>统计（{@link AccountRepository#maxSeqByCode}），不能按房间统计：
     * {@code account_no} 是全局唯一索引，而账号被 release 后会被别的房间取走、编号跟着人走，
     * 按房间统计的旧房间就会重新算出已经用过的号 → 撞唯一索引 → 编号写不进去。</p>
     *
     * <p>同时用 MAX+1 而不是 COUNT：不可用 / 待判定 / 已删除的账号不计数会导致号回退。</p>
     */
    private String nextAccountNo(String room) {
        Person p = personRepository.findByShortName(room);
        if (p == null || p.getCode() == null || p.getCode().isBlank()) {
            return null;
        }
        String code = p.getCode().trim();
        return code + (accountRepository.maxSeqByCode(code) + 1);
    }

    /**
     * 保存成功后补写账号编号：只在为空时写（幂等，修改重存不会改已有编号）。
     *
     * <p><b>以账号实际归属房间为准</b>（不是请求里的 {@code room}）：账号被 release 后可能已被
     * 别的房间取走，用旧 room 会取到错误的人员代号，编号就串了房间。</p>
     *
     * <p>写失败（并发撞唯一索引）会<b>重新算号并重试</b>，最多 3 次；仍失败则记 error 等启动时
     * {@code backfillAccountNo} 兜底。<b>不再静默吞掉</b>——2026-11-30 之前就是只 warn 一句，
     * 导致「有订单却没编号」的账号长期没被发现（订单页显示成抖音号）。</p>
     */
    private void assignAccountNo(String room, Long accountId) {
        Account self = accountRepository.findById(accountId);
        String actualRoom = (self != null && self.getUser() != null && !self.getUser().isBlank())
                ? self.getUser().trim()
                : room;
        for (int attempt = 1; attempt <= 3; attempt++) {
            String accountNo = nextAccountNo(actualRoom);
            if (accountNo == null) {
                log.warn("未配置人员代号，跳过账号编号：room={} accountId={}", actualRoom, accountId);
                return;
            }
            try {
                if (accountRepository.updateAccountNoIfBlank(accountId, accountNo) > 0) {
                    log.info("分配账号编号：room={} accountId={} accountNo={}", actualRoom, accountId, accountNo);
                }
                return;
            } catch (Exception e) {
                log.warn("写账号编号失败（第{}/3次，重算重试）：room={} accountId={} accountNo={} {}",
                        attempt, actualRoom, accountId, accountNo, e.getMessage());
            }
        }
        log.error("账号编号连续 3 次写入失败，需人工处理（重启会自动补齐）：accountId={} room={}",
                accountId, actualRoom);
    }
}
