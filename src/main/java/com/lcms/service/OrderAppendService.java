package com.lcms.service;

import com.database.shangcheng.OrderRecord;
import com.database.shangcheng.OrderRecordRepository;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 后台「补单」：只向 lcms_order / order_record **追加**新增订单。
 *
 * <p>与 {@link TakeNumberService#save} 的关键区别（务必保持）：
 * <ul>
 *   <li>取号页对「已可用」账号是「先删光旧单再重报」= 覆盖语义；本类<b>绝不删除、绝不更新</b>任何既有订单。</li>
 *   <li>本类<b>不写 lcms_account</b>（不 markAvailable、不 assignAccountNo、不 updateDouyinNo）。</li>
 *   <li>报单判定、字段口径与取号页完全一致：{@link ReportService#report(String)} →
 *       order_record.upsert + lcms_order.insert。</li>
 * </ul>
 *
 * <p>执行分两阶段：先对全部单号做平台预查（不落库），全部通过后在事务内统一插入，
 * 任何一条失败则整批不写，避免半截数据。
 */
@Service
public class OrderAppendService {

    private static final Logger log = LogManager.getLogger(OrderAppendService.class);
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static final String STATUS_FOLLOWED = "已跟单";
    private static final String STATUS_DIRECT = "直下商品";
    private static final String STATUS_MALL = "商城下单";
    /** 付款人「默认」落库值（与取号页一致） */
    private static final String DEFAULT_PAYER = "hgp";

    private final AccountRepository accountRepository;
    private final OrderRepository orderRepository;
    private final OrderRecordRepository orderRecordRepository;
    private final ReportService reportService;
    private final StatusRepository statusRepository;
    private final PersonRepository personRepository;
    private final TakeAddressService takeAddressService;
    private final TransactionTemplate transactionTemplate;

    public OrderAppendService(AccountRepository accountRepository,
                              OrderRepository orderRepository,
                              OrderRecordRepository orderRecordRepository,
                              ReportService reportService,
                              StatusRepository statusRepository,
                              PersonRepository personRepository,
                              TakeAddressService takeAddressService,
                              PlatformTransactionManager transactionManager) {
        this.accountRepository = accountRepository;
        this.orderRepository = orderRepository;
        this.orderRecordRepository = orderRecordRepository;
        this.reportService = reportService;
        this.statusRepository = statusRepository;
        this.personRepository = personRepository;
        this.takeAddressService = takeAddressService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    // ==================== ① 账号现有订单 + 默认下单员 ====================

    /** 返回：账号信息 + 现有订单（只读）+ 状态统计 + 历史下单员统计 + 默认下单员 + 人员列表 */
    public Map<String, Object> hint(Long accountId) {
        Account a = requireAccount(accountId);
        List<Order> orders = orderRepository.findByAccountId(accountId);

        Map<String, Object> account = new LinkedHashMap<>();
        account.put("id", a.getId());
        account.put("douyinNo", a.getDouyinNo());
        account.put("phone", a.getPhone());
        account.put("email", a.getEmail());
        account.put("accountNo", a.getAccountNo());
        account.put("user", a.getUser());
        account.put("available", a.getAvailable());

        List<Map<String, Object>> existing = new ArrayList<>();
        Map<String, Integer> byStatus = new LinkedHashMap<>();
        Map<String, Integer> payerCount = new LinkedHashMap<>();
        int refunded = 0;
        for (Order o : orders) {
            String st = trim(o.getStatus());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", o.getId());
            m.put("orderNo", o.getOrderNo());
            m.put("status", st);
            m.put("product", o.getProduct());
            m.put("followSystem", o.getFollowSystem());
            m.put("expressNo", o.getExpressNo());
            m.put("isRefunded", o.getIsRefunded());
            m.put("orderTime", o.getOrderTime());
            existing.add(m);

            if (!st.isEmpty()) {
                byStatus.merge(st, 1, Integer::sum);
            }
            if (o.getIsRefunded() != null && o.getIsRefunded() == 1) {
                refunded++;
            }
            String p = trim(o.getPayer());
            if (!p.isEmpty()) {
                payerCount.merge(p, 1, Integer::sum);
            }
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("total", orders.size());
        summary.put("byStatus", byStatus);
        summary.put("refunded", refunded);

        // 默认下单员：该账号历史 lcms_order.payer 出现次数最多的那个；没有则 hgp
        String defaultPayer = DEFAULT_PAYER;
        int best = 0;
        for (Map.Entry<String, Integer> e : payerCount.entrySet()) {
            if (e.getValue() > best) {
                best = e.getValue();
                defaultPayer = e.getKey();
            }
        }

        List<Map<String, Object>> persons = new ArrayList<>();
        for (Person p : personRepository.findAll(null)) {
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("id", p.getId());
            e.put("name", p.getName());
            e.put("shortName", p.getShortName());
            e.put("position", p.getPosition());
            persons.add(e);
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("account", account);
        data.put("existingOrders", existing);
        data.put("statusSummary", summary);
        data.put("payerCount", payerCount);
        data.put("defaultPayer", defaultPayer);
        data.put("persons", persons);
        return data;
    }

    // ==================== ② 单号预查（不落库） ====================

    public Map<String, Object> preview(Long accountId, String orderNo) {
        requireAccount(accountId);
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
            m.put("commissionRate", r.getCommissionRate());
            m.put("payAmount", r.getPayAmount());
        }
        return m;
    }

    // ==================== ③ 追加保存（唯一写库入口） ====================

    /**
     * 只追加本次新增订单。不删旧单、不改 lcms_account。
     *
     * @param accountId 账号 id
     * @param follower  下单员名字（必填）
     * @param payer     "self"=下单员 / 其他=默认(hgp)
     * @param orderRows [{orderNo, status, product}]，跟单失败的行必须带 status 与 product
     */
    public Map<String, Object> append(Long accountId, String follower, String payer,
                                      List<Map<String, Object>> orderRows) {
        Account a = requireAccount(accountId);
        if ("0".equals(a.getAvailable())) {
            throw new IllegalArgumentException("账号不可用，无法补单");
        }
        if (orderRows == null || orderRows.isEmpty()) {
            throw new IllegalArgumentException("请至少填写一个订单号");
        }
        String followerName = trim(follower);
        if (followerName.isEmpty()) {
            throw new IllegalArgumentException("请选择下单员");
        }
        String payerValue = "self".equals(trim(payer)) ? followerName : DEFAULT_PAYER;
        // 下单地址：取该账号已固定的地址（无则生成），与取号页口径一致
        final String orderAddress = takeAddressService.ensure(a);
        final String orderAddrCodes = a.getAddrCodes();   // 与地址同序的段编号（快照到订单）

        // 1) 格式校验 + 本批去重
        List<String> normalized = new ArrayList<>();
        for (Map<String, Object> raw : orderRows) {
            String no = validateOrderNo(str(raw, "orderNo"));
            if (normalized.contains(no)) {
                throw new IllegalArgumentException("订单号 " + no + " 重复");
            }
            normalized.add(no);
        }
        // 2) 全局查重：任一重复即整体拦下，一条都不落
        for (String no : normalized) {
            if (orderRepository.existsByOrderNo(no)) {
                throw new IllegalArgumentException("订单号 " + no + " 已被填写，无法保存");
            }
        }

        // 3) 阶段一：逐条平台预查（不落库）
        String now = LocalDateTime.now().format(FMT);
        List<Prepared> prepared = new ArrayList<>();
        for (int i = 0; i < normalized.size(); i++) {
            String no = normalized.get(i);
            Map<String, Object> src = orderRows.get(i);
            OrderRecord r;
            try {
                r = reportService.report(no);
            } catch (Exception e) {
                log.error("补单预查失败：accountId={} orderNo={} {}", accountId, no, e.getMessage(), e);
                throw new IllegalArgumentException("订单号 " + no + " 预查失败：" + e.getMessage());
            }
            if (r != null) {
                r.setAccountId(accountId);
                r.setCreatedAt(now);
                r.setUpdatedAt(now);
                prepared.add(new Prepared(no, r, STATUS_FOLLOWED, r.getMarket(), r.getProductName()));
            } else {
                String chosen = trim(str(src, "status"));
                String product = trim(str(src, "product"));
                if (!STATUS_DIRECT.equals(chosen) && !STATUS_MALL.equals(chosen)) {
                    throw new IllegalArgumentException("订单号 " + no + " 跟单失败，请选择状态（直下商品/商城下单）");
                }
                if (product.isEmpty()) {
                    throw new IllegalArgumentException("订单号 " + no + " 跟单失败，请填写产品");
                }
                prepared.add(new Prepared(no, null, chosen, null, product));
            }
        }

        // 4) 阶段二：事务内只做 INSERT（绝不 delete / update 既有订单）
        final String followerFinal = followerName;
        final String payerFinal = payerValue;
        transactionTemplate.executeWithoutResult(status -> {
            for (Prepared p : prepared) {
                if (p.record() != null) {
                    orderRecordRepository.upsert(p.record());
                }
                insertOrder(accountId, p.orderNo(), p.status(), p.followSystem(), p.product(),
                        followerFinal, payerFinal,
                        p.record() == null ? null : p.record().getPayAmount(),
                        p.record() == null ? null : p.record().getCommission(),
                        p.record() == null ? null : p.record().getCommissionRate(),
                        orderAddress, orderAddrCodes);
            }
        });

        List<Map<String, Object>> results = new ArrayList<>();
        for (Prepared p : prepared) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("orderNo", p.orderNo());
            row.put("status", p.status());
            row.put("market", p.followSystem());
            row.put("product", p.product());
            results.add(row);
        }
        log.info("后台补单完成：accountId={} 订单号={} 共{}单（未改动任何既有订单与 lcms_account）",
                accountId, normalized, results.size());

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("accountId", accountId);
        data.put("follower", followerFinal);
        data.put("payer", payerFinal);
        data.put("savedCount", results.size());
        data.put("orders", results);
        return data;
    }

    // ==================== 内部工具 ====================

    /** 预查+校验后的待插入行；record 非空表示平台已跟单 */
    private record Prepared(String orderNo, OrderRecord record, String status,
                            String followSystem, String product) {
    }

    private Account requireAccount(Long accountId) {
        if (accountId == null) {
            throw new IllegalArgumentException("缺少 accountId");
        }
        Account a = accountRepository.findById(accountId);
        if (a == null) {
            throw new IllegalArgumentException("账号不存在：" + accountId);
        }
        return a;
    }

    /** 只插 lcms_order，字段口径与取号页/改单页完全一致；is_refunded 一律不写（NULL=未填，留给跟单员待办） */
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

    private String validateOrderNo(String orderNo) {
        if (orderNo == null || orderNo.isBlank()) {
            throw new IllegalArgumentException("订单号不能为空");
        }
        String s = orderNo.trim();
        if (!s.matches("\\d{10,21}")) {
            throw new IllegalArgumentException("订单号需为 10~21 位纯数字：" + s);
        }
        return s;
    }

    private static String str(Map<String, Object> m, String key) {
        Object v = m == null ? null : m.get(key);
        return v == null ? null : v.toString();
    }

    private static String trim(String v) {
        return v == null ? "" : v.trim();
    }
}
