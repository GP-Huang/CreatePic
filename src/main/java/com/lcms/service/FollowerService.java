package com.lcms.service;

import com.lcms.config.FollowerDelayConfig;
import com.lcms.model.Account;
import com.lcms.model.Order;
import com.lcms.model.Person;
import com.lcms.repository.AccountRepository;
import com.lcms.repository.OrderRepository;
import com.lcms.repository.PersonRepository;
import com.lcms.repository.StatusRepository;
import com.zzz.RoomStore;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 跟单员页面：只看/只改自己关联的下单员的订单。
 *
 * 规则：
 *  - 房间人员在 lcms_person 里必须 position=跟单员（short_name=房间号）；
 *  - 跟单员的 relations 里只能是下单员（lcms_person 保存时已校验）；
 *  - Tab①需退款：status ∈ {被退款, 商城跟单失败} 且 is_refunded 为空，只能填 is_refunded；
 *  - Tab②需改地址：status ∈ {已跟单, 直下商品} 且快递单号为空，填快递单号（必填）+ 快递地址；
 *  - 两个 Tab 保存时都不碰 status，只写白名单字段，并把 follower 写成当前跟单员姓名。
 */
@Service
public class FollowerService {

    private static final Logger log = LogManager.getLogger(FollowerService.class);

    public static final String TAB_REFUND = "refund";
    public static final String TAB_ADDRESS = "address";
    public static final String TAB_TRACK = "track";

    /** 需退款状态名（兼容旧名「被退货」） */
    private static final List<String> REFUND_STATUS_NAMES = List.of("被退款", "被退货", "商城跟单失败");
    /** 需改地址状态名 */
    private static final List<String> ADDRESS_STATUS_NAMES = List.of("已跟单", "直下商品");

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    /** 人工申请退款时置为的状态名 */
    private static final String STATUS_REFUNDED = "被退款";
    /** 撤销人工申请时恢复的状态名 */
    private static final String STATUS_FOLLOWED = "已跟单";
    private static final String STATUS_DIRECT = "直下商品";

    /**
     * 「需要跟踪」「需改地址」的时间门槛不再写死，统一由表 {@code lcms_follower_delay}
     * 配置（启动时由 {@link FollowerDelayConfig} 读一次，改库后重启生效）：
     *  - address_first：无快递单号时等多少小时进「需改地址」；
     *  - track_first：填完单号后多少小时首次进「需要跟踪」；
     *  - track_retry：选「未到货」后多少小时再次提醒（派送中 / 改地址失败）；
     *  - track_retry_nextday / track_retry_48h：另外两档的「再次提醒」小时数。
     */

    /** 待办条件（内部拼接，不接收外部输入；时长取自配置且已限定为 0~8760 的整数） */
    /** 需退款待办：只要不是「已确认退款(1)」就算未处理（NULL 与历史默认 0 都算） */
    private static final String PENDING_REFUND = "(o.is_refunded IS NULL OR o.is_refunded <> 1)";
    private final RoomStore roomStore;
    private final PersonRepository personRepository;
    private final AccountRepository accountRepository;
    private final OrderRepository orderRepository;
    private final StatusRepository statusRepository;
    private final FollowerDelayConfig delayConfig;

    public FollowerService(RoomStore roomStore,
                           PersonRepository personRepository,
                           AccountRepository accountRepository,
                           OrderRepository orderRepository,
                           StatusRepository statusRepository,
                           FollowerDelayConfig delayConfig) {
        this.roomStore = roomStore;
        this.personRepository = personRepository;
        this.accountRepository = accountRepository;
        this.orderRepository = orderRepository;
        this.statusRepository = statusRepository;
        this.delayConfig = delayConfig;
    }

    /**
     * 需改地址待办：
     *  - 还没快递单号，且距「下单时间 / 最近一次填无单号原因时间」已超过配置的 address_first 小时；
     *  - 或已有快递单号、还没填是否改地址、**且还没入库**（无时间门槛，立即）。
     * 已入库（{@code scan_express_no} 有值 = 货已到库房）的单不再要求填是否改地址：
     * 异常快递自动匹配入库的订单，跟单员从没填过 address_changed，否则会永远留在本 Tab。
     */
    private String pendingAddressCond() {
        int h = delayConfig.getAddressFirstHours();
        return "(((o.express_no IS NULL OR TRIM(o.express_no) = '') " +
                "AND datetime(COALESCE(NULLIF(o.no_express_time, ''), o.order_time)) " +
                "<= datetime('now', 'localtime', '-" + h + " hours')) " +
                "OR ((o.express_no IS NOT NULL AND TRIM(o.express_no) <> '') " +
                "AND (o.address_changed IS NULL OR TRIM(o.address_changed) = '') " +
                "AND (o.scan_express_no IS NULL OR TRIM(o.scan_express_no) = '')))";
    }

    /**
     * 需要跟踪待办：已填快递单号、已填是否改地址、未扫码入库、**还没确认到货**，且时间已到：
     *  - 确认过「未到货」（arrived_check_time 有值）→ 距该时间超过配置的 track_retry；
     *  - 没确认过（arrived_check_time 为空）→ 距填单号时间（无则下单时间）超过配置的 track_first。
     * 注意：arrived_check_time 可能被写成「未来时间」（见 saveArrived 的三档未到货），
     * 未来时间必然大于 now - track_retry，于是表现为「延后提醒」，这正是档位所依赖的机制。
     */
    private String pendingTrackCond() {
        int first = delayConfig.getTrackFirstHours();
        int retry = delayConfig.getTrackRetryHours();
        return "((o.express_no IS NOT NULL AND TRIM(o.express_no) <> '') " +
                "AND (o.address_changed IS NOT NULL AND TRIM(o.address_changed) <> '') " +
                "AND (o.scan_express_no IS NULL OR TRIM(o.scan_express_no) = '') " +
                "AND (o.arrived IS NULL OR TRIM(o.arrived) <> '是') " +
                "AND (((o.arrived_check_time IS NOT NULL AND TRIM(o.arrived_check_time) <> '') " +
                "AND datetime(o.arrived_check_time) <= datetime('now', 'localtime', '-" + retry + " hours')) " +
                "OR ((o.arrived_check_time IS NULL OR TRIM(o.arrived_check_time) = '') " +
                "AND datetime(COALESCE(NULLIF(o.express_time, ''), o.order_time)) " +
                "<= datetime('now', 'localtime', '-" + first + " hours'))))";
    }

    /** 入口是否可见：房间开关打开 + 该房间人员是跟单员 */
    public boolean enabled(String room) {
        return roomStore.showFollower(room) && personRepository.findByShortNameAndPosition(room, "跟单员") != null;
    }

    /** 当前房间对应的跟单员；不是跟单员直接抛错 */
    public Person requireFollower(String room) {
        Person f = personRepository.findByShortNameAndPosition(room, "跟单员");
        if (f == null) {
            throw new IllegalArgumentException("当前房间不是跟单员，无权访问");
        }
        return f;
    }

    /** 该跟单员关联的下单员（有简称才算，简称=下单员房间号） */
    public List<Person> subordinates(Person follower) {
        List<Person> list = new ArrayList<>();
        String relations = follower.getRelations();
        if (relations == null || relations.isBlank()) {
            return list;
        }
        for (String part : relations.split("\\|")) {
            if (part == null || part.isBlank()) {
                continue;
            }
            try {
                Person p = personRepository.findById(Long.parseLong(part.trim()));
                if (p != null && "下单员".equals(p.getPosition())
                        && p.getShortName() != null && !p.getShortName().isBlank()) {
                    list.add(p);
                }
            } catch (NumberFormatException e) {
                log.warn("跟单员关联 id 非法：follower={} id={}", follower.getName(), part);
            }
        }
        return list;
    }

    /** 顶部统计 + 下单员下拉 */
    public Map<String, Object> summary(String room) {
        Person f = requireFollower(room);
        List<Person> subs = subordinates(f);
        List<String> rooms = roomsOf(subs);

        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("refund", orderRepository.countFollowerPending(rooms, REFUND_STATUS_NAMES, PENDING_REFUND));
        counts.put("address", orderRepository.countFollowerPending(rooms, ADDRESS_STATUS_NAMES, pendingAddressCond()));
        counts.put("track", orderRepository.countFollowerPending(rooms, ADDRESS_STATUS_NAMES, pendingTrackCond()));

        List<Map<String, Object>> persons = new ArrayList<>();
        for (Person p : subs) {
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("id", p.getId());
            e.put("name", p.getName());
            e.put("shortName", p.getShortName());
            persons.add(e);
        }

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", true);
        m.put("follower", f.getName());
        m.put("counts", counts);
        m.put("persons", persons);
        log.info("跟单员统计：room={} follower={} 下单员={} counts={}", room, f.getName(), rooms, counts);
        return m;
    }

    /** 指定下单员的待办，按账号分组（前端逐个账号处理）；personId <= 0 = 全部下单员 */
    public Map<String, Object> orders(String room, Long personId, String tab) {
        Person f = requireFollower(room);
        List<Person> subs = subordinates(f);
        List<String> targetRooms;
        if (personId == null || personId <= 0) {
            targetRooms = roomsOf(subs);
        } else {
            Person sub = subs.stream()
                    .filter(p -> p.getId().equals(personId))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("只能查看自己关联的下单员"));
            targetRooms = List.of(sub.getShortName().trim());
        }

        Map<String, Object> m = new LinkedHashMap<>();
        List<String> statusNames;
        String cond;
        if (TAB_REFUND.equals(tab)) {
            statusNames = REFUND_STATUS_NAMES;
            cond = PENDING_REFUND;
        } else if (TAB_ADDRESS.equals(tab)) {
            statusNames = ADDRESS_STATUS_NAMES;
            cond = pendingAddressCond();
        } else if (TAB_TRACK.equals(tab)) {
            statusNames = ADDRESS_STATUS_NAMES;
            cond = pendingTrackCond();
        } else {
            throw new IllegalArgumentException("未知的 Tab：" + tab);
        }

        List<Map<String, Object>> rows = targetRooms.isEmpty()
                ? new ArrayList<>()
                : orderRepository.listFollowerPending(targetRooms, statusNames, cond);

        Map<Long, Map<String, Object>> meta = new LinkedHashMap<>();
        Map<Long, List<Map<String, Object>>> grouped = new LinkedHashMap<>();
        for (Map<String, Object> r : rows) {
            Object accId = r.get("account_id");
            if (!(accId instanceof Number)) {
                continue;
            }
            Long id = ((Number) accId).longValue();
            Map<String, Object> acc = meta.get(id);
            if (acc == null) {
                acc = new LinkedHashMap<>();
                acc.put("accountId", id);
                acc.put("douyinNo", r.get("douyin_no"));
                acc.put("user", r.get("room"));
                acc.put("accountNo", r.get("account_no"));
                acc.put("phone", r.get("phone"));
                acc.put("email", r.get("email"));
                acc.put("verifyLink", r.get("verify_link"));
                acc.put("password", r.get("password"));
                acc.put("loginMethod", r.get("login_method"));
                acc.put("takeAddress", r.get("take_address"));
                meta.put(id, acc);
            }
            grouped.computeIfAbsent(id, k -> new ArrayList<>()).add(toOrderDto(r));
        }
        List<Map<String, Object>> accounts = new ArrayList<>();
        for (Map.Entry<Long, Map<String, Object>> e : meta.entrySet()) {
            e.getValue().put("orders", grouped.get(e.getKey()));
            accounts.add(e.getValue());
        }
        m.put("accounts", accounts);
        return m;
    }

    /**
     * 随机生成一条小区地址（纯调用，**不落库、不跟账号**）：
     * 跟单页「需改地址」Tab 的「小区地址」按钮每点一次就拿一条新的。
     *
     * <p>返回与 {@code lcms_account.take_address} 第三段<b>完全同格式</b>的整行地址：
     * {@code 姓名:迪 电话:19883177569 地址:浙江省杭州市西湖区丰潭路益乐新村北三区5栋2楼302}
     * （固定姓名/电话/省市区前缀 + 四段随机组合），方便跟单员直接拿去申请改地址。
     */
    public String randomCommunityAddress() {
        return TakeAddressService.randomCommunityAddress();
    }

    /**
     * 「小区地址」按钮的内容：优先取该账号地址里 code=community 的那一段（连暗号一起），
     * 没有（老账号不足 3 段 / 配置里没启用 / 未传 accountId）则回退到现随机一条（与以前一致，不落库）。
     */
    public String communityAddress(Long accountId) {
        if (accountId != null) {
            Account a = accountRepository.findById(accountId);
            if (a != null) {
                String fromAccount = TakeAddressService.communityOf(a);
                if (fromAccount != null && !fromAccount.isBlank()) {
                    return fromAccount;
                }
            }
        }
        return randomCommunityAddress();
    }

    /** Tab①：填「是否已退款」——只能填是（1）；否 的情况让用户联系管理员。退款备注必填 */
    public void saveRefund(String room, Long orderId, Integer isRefunded, String remark) {
        Person f = requireFollower(room);
        assertOwned(f, orderId, REFUND_STATUS_NAMES);
        if (isRefunded == null) {
            throw new IllegalArgumentException("请选择是否已退款");
        }
        if (isRefunded != 1) {
            throw new IllegalArgumentException("「否」的情况请联系管理员处理");
        }
        String r = requireRemark(remark);
        orderRepository.updateRefund(orderId, 1, r, f.getName());
        orderRepository.insertExpressLog(orderId, "确认已退款", r, f.getName());
        log.info("跟单员确认已退款：room={} orderId={} follower={} remark={}", room, orderId, f.getName(), r);
    }

    /** 退款备注必填校验（三种退款动作共用） */
    private static String requireRemark(String remark) {
        String r = remark == null ? "" : remark.trim();
        if (r.isEmpty()) {
            throw new IllegalArgumentException("退款备注必填");
        }
        if (r.length() > 500) {
            throw new IllegalArgumentException("退款备注最多 500 字");
        }
        return r;
    }

    /** Tab② 第 1 步：填快递单号（必填）+ 快递地址 */
    public Map<String, Object> saveExpress(String room, Long orderId, String expressNo, String expressAddress) {
        Person f = requireFollower(room);
        Order o = assertOwned(f, orderId, ADDRESS_STATUS_NAMES);
        if (o.getExpressNo() != null && !o.getExpressNo().isBlank()) {
            throw new IllegalArgumentException("该订单已填写快递单号");
        }
        String no = expressNo == null ? "" : expressNo.trim();
        if (no.isEmpty()) {
            throw new IllegalArgumentException("快递单号必填");
        }
        String addr = expressAddress == null || expressAddress.isBlank() ? null : expressAddress.trim();
        orderRepository.updateExpressNo(orderId, no, addr, f.getName());
        orderRepository.insertExpressLog(orderId, "填写快递单号", no, f.getName());
        log.info("跟单员填写快递单号：room={} orderId={} expressNo={} follower={}", room, orderId, no, f.getName());
        // 仅供前端提示（同账号/跨账号重复），不改任何数据
        return expressDupInfo(o.getAccountId(), orderId, no);
    }

    /**
     * 同号重复提醒数据（<b>只读</b>）：按「本单账号」把命中行拆成 sameAccount / crossAccount。
     */
    private Map<String, Object> expressDupInfo(Long accountId, Long orderId, String expressNo) {
        List<Map<String, Object>> same = new ArrayList<>();
        List<Map<String, Object>> cross = new ArrayList<>();
        for (Map<String, Object> r : orderRepository.findExpressHits(expressNo, orderId)) {
            Object acc = r.get("accountId");
            boolean isSame = acc != null && accountId != null
                    && String.valueOf(accountId).equals(String.valueOf(acc));
            (isSame ? same : cross).add(r);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("sameAccount", same);
        m.put("crossAccount", cross);
        return m;
    }

    /**
     * Tab③「需要跟踪」：修改快递单号（商家换单）。
     *
     * <p>换号后按新单号重新走跟踪：{@code express_time} 重置为当前时间，并清空到货判断
     * （arrived / pickup_code / arrived_check_time，到货备注与图片保留），
     * 因此该单会离开 Tab③，**24 小时后按新单号重新进入**。
     * 旧单号写入 {@code lcms_order_express_history}（卡片上可查），同时记一条快递流水。
     */
    /**
     * 修改快递单号（客服填错 / 商家换单）。
     *
     * <p><b>只改单号</b>：不动 {@code express_time}（不重新计时）、不动 {@code arrived / pickup_code / arrived_check_time}，
     * 也不动 {@code status / address_changed} → 单据留在原 Tab、原状态不变。旧号进历史表 + 流水。
     */
    public Map<String, Object> changeExpressNo(String room, Long orderId, String newExpressNo, String reason) {
        Person f = requireFollower(room);
        Order o = assertOwned(f, orderId, ADDRESS_STATUS_NAMES);
        String oldNo = o.getExpressNo() == null ? "" : o.getExpressNo().trim();
        if (oldNo.isEmpty()) {
            throw new IllegalArgumentException("该订单还没有快递单号，请在「需改地址」填写");
        }
        if (o.getScanExpressNo() != null && !o.getScanExpressNo().isBlank()) {
            throw new IllegalArgumentException("该订单已入库，不能修改快递单号");
        }
        String no = normalizeExpressNo(newExpressNo);
        if (no.equalsIgnoreCase(oldNo.replaceAll("\\s+", ""))) {
            throw new IllegalArgumentException("新快递单号与原单号相同");
        }
        String r = reason == null ? "" : reason.trim();
        if (r.length() > 200) {
            throw new IllegalArgumentException("修改原因最多 200 字");
        }
        orderRepository.changeExpressNo(orderId, no, f.getName());
        orderRepository.insertExpressHistory(orderId, oldNo, no, r.isEmpty() ? null : r, f.getName());
        orderRepository.insertExpressLog(orderId, "修改快递单号",
                oldNo + " → " + no + (r.isEmpty() ? "" : "（" + r + "）"), f.getName());
        log.info("跟单员修改快递单号：room={} orderId={} orderNo={} {} → {} reason={} follower={}",
                room, orderId, o.getOrderNo(), oldNo, no, r, f.getName());
        // 仅供前端提示（同账号/跨账号重复），不改任何数据
        return expressDupInfo(o.getAccountId(), orderId, no);
    }

    /** 快递单号归一化：去全部空白 + 格式校验（6~40 位，只允许字母/数字/短横线） */
    private static String normalizeExpressNo(String expressNo) {
        String s = expressNo == null ? "" : expressNo.replaceAll("\\s+", "");
        if (s.isEmpty()) {
            throw new IllegalArgumentException("新快递单号必填");
        }
        if (!s.matches("[A-Za-z0-9-]+")) {
            throw new IllegalArgumentException("快递单号只能是数字、字母或短横线（-）");
        }
        if (s.length() < 6 || s.length() > 40) {
            throw new IllegalArgumentException("快递单号长度应为 6~40 位");
        }
        return s;
    }

    /** Tab③：某个订单的历史快递单号（改号记录，新的在前） */
    public List<Map<String, Object>> expressHistory(String room, Long orderId) {
        Person f = requireFollower(room);
        assertOwned(f, orderId, ADDRESS_STATUS_NAMES);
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

    /** Tab② 第 1 步（替代）：没有快递单号，必须说明原因，然后该单当日流程结束 */
    public void saveNoExpressReason(String room, Long orderId, String reason) {
        Person f = requireFollower(room);
        Order o = assertOwned(f, orderId, ADDRESS_STATUS_NAMES);
        if (o.getExpressNo() != null && !o.getExpressNo().isBlank()) {
            throw new IllegalArgumentException("该订单已有快递单号，请填写是否改地址");
        }
        String r = reason == null ? "" : reason.trim();
        if (r.isEmpty()) {
            throw new IllegalArgumentException("没有快递单号时必须填写原因");
        }
        orderRepository.updateNoExpressReason(orderId, r, f.getName());
        log.info("跟单员填写无快递单号原因：room={} orderId={} follower={}", room, orderId, f.getName());
    }

    /** Tab② 第 2 步：已有快递单号 → 必填是否改地址；选「是」必填改地址处理方式，选「否」必填未改地址原因 */
    public void saveAddressChanged(String room, Long orderId, String addressChanged, String addressChangeResult, String noChangeAddressReason) {
        Person f = requireFollower(room);
        Order o = assertOwned(f, orderId, ADDRESS_STATUS_NAMES);
        if (o.getExpressNo() == null || o.getExpressNo().isBlank()) {
            throw new IllegalArgumentException("请先填写快递单号");
        }
        String v = addressChanged == null ? "" : addressChanged.trim();
        if (!"是".equals(v) && !"否".equals(v)) {
            throw new IllegalArgumentException("是否改地址只能选「是」或「否」");
        }
        String result = addressChangeResult == null ? "" : addressChangeResult.trim();
        if ("是".equals(v) && result.isEmpty()) {
            throw new IllegalArgumentException("选「是」时必须选择改地址处理方式");
        }
        String reason = noChangeAddressReason == null ? "" : noChangeAddressReason.trim();
        if ("否".equals(v) && reason.isEmpty()) {
            throw new IllegalArgumentException("未改地址时必须填写原因");
        }
        orderRepository.updateAddressChanged(orderId, v,
                "是".equals(v) ? result : null, "否".equals(v) ? reason : null, f.getName());
        orderRepository.insertExpressLog(orderId, "是否改地址", v, f.getName());
        if ("是".equals(v)) {
            orderRepository.insertExpressLog(orderId, "改地址处理方式", result, f.getName());
        } else {
            orderRepository.insertExpressLog(orderId, "未改地址原因", reason, f.getName());
        }
        log.info("跟单员填写是否改地址：room={} orderId={} addressChanged={} result={} follower={}",
                room, orderId, v, result, f.getName());
    }

    /**
     * Tab③：填写是否到货 + 取件码 + 备注 + 图片。
     * arrivedType：yes_code=已到货并有取件码、yes_nocode=已到货没有取件码；
     * no_delivering=未到货（派送中，8 小时后提醒）、no_nextday=未到货（隔日达，24 小时后提醒）、
     * no_48h=未到货（48 小时后提醒）；addr_fail=改地址失败（与 no_delivering 完全一致，仅文案不同）；
     * no=旧值，等同 no_delivering。
     * 只有「取件码」在 yes_code 时必填，备注与图片都是选填。
     * 三档未到货的 arrived 都写「否」，靠 arrived_check_time 的偏移区分提醒时间：
     * 判定条件是 arrived_check_time &lt;= now - track_retry，所以写入值 = now + (目标小时 - track_retry)，
     * 目标小时来自配置表 lcms_follower_delay（默认为派送中 8 / 隔日达 24 / 48 小时档 48）。
     */
    public void saveArrived(String room, Long orderId, String arrivedType, String pickupCode,
                            String arrivedRemark, String arrivedImage) {
        Person f = requireFollower(room);
        Order o = assertOwned(f, orderId, ADDRESS_STATUS_NAMES);
        if (o.getExpressNo() == null || o.getExpressNo().isBlank()) {
            throw new IllegalArgumentException("该订单还没有快递单号");
        }
        String type = arrivedType == null ? "" : arrivedType.trim();
        String code = pickupCode == null ? "" : pickupCode.trim();
        String remark = arrivedRemark == null ? "" : arrivedRemark.trim();
        String image = arrivedImage == null ? "" : arrivedImage.trim();
        String arrived;
        String checkTime = null;
        if ("yes_code".equals(type)) {
            if (code.isEmpty()) {
                throw new IllegalArgumentException("选「已到货，并有取件码」时必须填写取件码");
            }
            arrived = "是";
        } else if ("yes_nocode".equals(type)) {
            code = "";
            arrived = "是";
        } else if ("no_delivering".equals(type) || "no".equals(type)) {
            code = "";
            arrived = "否";
            checkTime = retryCheckTime(delayConfig.getTrackRetryHours());
        } else if ("addr_fail".equals(type)) {
            // 改地址失败：逻辑与「未到货·派送中」完全一致，只是多一个文字描述（arrived 仍写「否」）
            code = "";
            arrived = "否";
            checkTime = retryCheckTime(delayConfig.getTrackRetryHours());
        } else if ("no_nextday".equals(type)) {
            code = "";
            arrived = "否";
            checkTime = retryCheckTime(delayConfig.getTrackNextdayHours());
        } else if ("no_48h".equals(type)) {
            code = "";
            arrived = "否";
            checkTime = retryCheckTime(delayConfig.getTrack48hHours());
        } else {
            throw new IllegalArgumentException("请选择是否到货");
        }
        orderRepository.updateArrived(orderId, arrived, code.isEmpty() ? null : code,
                remark.isEmpty() ? null : remark, image.isEmpty() ? null : image, checkTime, f.getName());
        orderRepository.insertExpressLog(orderId, "是否到货", arrived, f.getName());
        if (!code.isEmpty()) {
            orderRepository.insertExpressLog(orderId, "取件码", code, f.getName());
        }
        if (!remark.isEmpty()) {
            orderRepository.insertExpressLog(orderId, "到货备注", remark, f.getName());
        }
        if (!image.isEmpty()) {
            orderRepository.insertExpressLog(orderId, "到货图片", image, f.getName());
        }
        log.info("跟单员填写到货：room={} orderId={} type={} arrived={} pickupCode={} image={} follower={}",
                room, orderId, type, arrived, code, image, f.getName());
    }

    /**
     * 把「希望 N 小时后再次出现」换算成 arrived_check_time。
     * 条件是比较 {@code arrived_check_time <= now - track_retry}，所以写入值 = now + (N - track_retry)；
     * 若 N 比 track_retry 还小（配置不当时）按 track_retry 处理，避免写出过去时间。
     */
    private String retryCheckTime(int targetHours) {
        int retry = delayConfig.getTrackRetryHours();
        int offset = Math.max(targetHours, retry) - retry;
        return LocalDateTime.now().plusHours(offset).format(FMT);
    }

    /**
     * Tab②/③ 人工申请退款：把 status 置为「被退款」，订单随即进入 Tab①。
     *
     * <p>与系统退款反查写成的是<b>同一个结果</b>（status=被退款），区别只在记录：
     * 人工申请会写 {@code refund_requested_at}（审计时间）；系统反查只写
     * {@code order_record.refundDetected / refundDetectedAt}。
     * 因此「是不是人工申请」以 {@code refund_requested_at} 判断，
     * 「是不是系统发现」以联表 {@code order_record.refundDetected=1} 判断。
     *
     * @param from 来源标记（no-express / arrived），仅写入流水便于追溯
     */
    public void requestRefund(String room, Long orderId, String from, String remark) {
        Person f = requireFollower(room);
        Order o = assertOwned(f, orderId, ADDRESS_STATUS_NAMES);
        if (o.getIsRefunded() != null && o.getIsRefunded() == 1) {
            throw new IllegalArgumentException("该订单已确认退款，不能再申请");
        }
        if (orderRepository.isRefundDetected(o.getOrderNo())) {
            throw new IllegalArgumentException("该订单已由系统判定为被退款，无需重复申请");
        }
        Long refundStatusId = statusRepository.findIdByName(STATUS_REFUNDED);
        if (refundStatusId == null) {
            throw new IllegalArgumentException("状态字典里没有「" + STATUS_REFUNDED + "」，请先在「状态管理」添加");
        }
        String r = requireRemark(remark);
        String src = normalizeFrom(from);
        String now = LocalDateTime.now().format(FMT);
        orderRepository.requestRefund(orderId, refundStatusId.intValue(), now, r, f.getName());
        orderRepository.insertExpressLog(orderId, "申请退款", src + "：" + r, f.getName());
        log.info("跟单员申请退款：room={} orderId={} orderNo={} from={} remark={} follower={}",
                room, orderId, o.getOrderNo(), src, r, f.getName());
    }

    /** 申请退款来源归一化（仅用于流水记录，不落库字段）：no-express=需改地址 / arrived=需要跟踪 */
    private static String normalizeFrom(String from) {
        String s = from == null ? "" : from.trim();
        if ("no-express".equals(s) || "arrived".equals(s)) {
            return s;
        }
        return "manual";
    }

    /**
     * 推导「人工申请退款的单原来在哪个 Tab」（不存字段，按回退后会落到哪里反推）：
     * <ul>
     *   <li>没有快递单号 → Tab② 需改地址（Tab② 的「没有快递单号」入口）</li>
     *   <li>有快递单号但还没填是否改地址 → Tab② 需改地址</li>
     *   <li>有快递单号且已填是否改地址 → Tab③ 需要跟踪</li>
     * </ul>
     * 非人工申请（refund_requested_at 为空）返回 null。
     */
    private static String resolveRefundFromTab(Map<String, Object> r) {
        Object at = r.get("refund_requested_at");
        if (at == null || String.valueOf(at).isBlank()) {
            return null;
        }
        String expressNo = objStr(r.get("express_no"));
        if (expressNo.isEmpty()) {
            return "需改地址";
        }
        String addressChanged = objStr(r.get("address_changed"));
        if (addressChanged.isEmpty()) {
            return "需改地址";
        }
        return "需要跟踪";
    }

    /** 取字段并去空白，null 安全（返回空串而不是 null，便于 isBlank 判断） */
    private static String objStr(Object v) {
        return v == null ? "" : String.valueOf(v).trim();
    }

    /**
     * Tab① 撤销人工退款申请（回退）：仅限「人工申请」的单。
     *
     * <p>恢复的原状态按 {@code follow_system} 反推：
     * Tab②/③ 只收「已跟单 / 直下商品」，而「已跟单」在报单时必然写入 follow_system，
     * 「直下商品」必然为空，所以可靠。
     */
    public void cancelRefund(String room, Long orderId) {
        Person f = requireFollower(room);
        Order o = assertOwned(f, orderId, REFUND_STATUS_NAMES);
        if (o.getIsRefunded() != null && o.getIsRefunded() == 1) {
            throw new IllegalArgumentException("该订单已确认退款，不能撤销");
        }
        if (orderRepository.isRefundDetected(o.getOrderNo())) {
            throw new IllegalArgumentException("该订单由系统退款反查判定，不能撤销");
        }
        if (o.getRefundRequestedAt() == null || o.getRefundRequestedAt().isBlank()) {
            throw new IllegalArgumentException("该订单不是人工申请，不能撤销");
        }
        boolean followed = o.getFollowSystem() != null && !o.getFollowSystem().isBlank();
        String restoreName = followed ? STATUS_FOLLOWED : STATUS_DIRECT;
        Long restoreId = statusRepository.findIdByName(restoreName);
        if (restoreId == null) {
            throw new IllegalArgumentException("状态字典里没有「" + restoreName + "」");
        }
        orderRepository.cancelRefund(orderId, restoreId.intValue(), f.getName());
        orderRepository.insertExpressLog(orderId, "撤销退款申请", restoreName, f.getName());
        log.info("跟单员撤销退款申请：room={} orderId={} orderNo={} 恢复状态={} follower={}",
                room, orderId, o.getOrderNo(), restoreName, f.getName());
    }

    /**
     * Tab①「无需退款」→ 流转到「需改地址」。
     *
     * <p>业务含义：这类单不走返利平台也能赚钱，所以按「直下商品」继续走发货流程。
     * 流转后：
     * <ul>
     *   <li>{@code status} = 直下商品 → 自然落进 Tab②（需改地址）的 {@code status IN (已跟单,直下商品)} 门槛</li>
     *   <li>{@code is_refunded} = 0（不退款）</li>
     *   <li>{@code refund_requested_at} 清空 → 流转后不可再撤销</li>
     *   <li>{@code follow_system} <b>保持原值</b>：商城跟单失败本来就是空；原来是已跟单的保留原平台</li>
     * </ul>
     * 之后仍走原有链路：Tab② 填快递单号（写 express_time）→ 4 小时后进 Tab③ 需要跟踪。
     */
    public void refundToDirect(String room, Long orderId, String remark) {
        Person f = requireFollower(room);
        Order o = assertOwned(f, orderId, REFUND_STATUS_NAMES);
        if (o.getIsRefunded() != null && o.getIsRefunded() == 1) {
            throw new IllegalArgumentException("该订单已确认退款，不能流转");
        }
        Long directStatusId = statusRepository.findIdByName(STATUS_DIRECT);
        if (directStatusId == null) {
            throw new IllegalArgumentException("状态字典里没有「" + STATUS_DIRECT + "」");
        }
        String r = requireRemark(remark);
        String fromStatus = o.getStatus() == null ? "" : o.getStatus().trim();
        orderRepository.refundToDirect(orderId, directStatusId.intValue(), r, f.getName());
        orderRepository.insertExpressLog(orderId, "无需退款转直下商品",
                "原状态=" + fromStatus + ", 原跟单系统=" + (o.getFollowSystem() == null ? "NULL" : o.getFollowSystem())
                        + "，备注：" + r,
                f.getName());
        log.info("跟单员标记无需退款 → 转直下商品：room={} orderId={} orderNo={} 原状态={} 跟单系统={} remark={} follower={}",
                room, orderId, o.getOrderNo(), fromStatus, o.getFollowSystem(), r, f.getName());
    }

    /** 订单必须：存在、属于该跟单员的下单员、状态在允许范围内 */
    private Order assertOwned(Person follower, Long orderId, List<String> allowedStatusNames) {
        if (orderId == null) {
            throw new IllegalArgumentException("缺少订单 id");
        }
        Order o = orderRepository.findById(orderId);
        if (o == null) {
            throw new IllegalArgumentException("订单不存在");
        }
        Account a = o.getAccountId() == null ? null : accountRepository.findById(o.getAccountId());
        if (a == null || a.getUser() == null || a.getUser().isBlank()) {
            throw new IllegalArgumentException("订单未关联下单员账号");
        }
        if (!roomsOf(subordinates(follower)).contains(a.getUser().trim())) {
            throw new IllegalArgumentException("无权操作该订单（不属于你的下单员）");
        }
        String statusName = o.getStatus() == null ? "" : o.getStatus().trim();
        if (!allowedStatusNames.contains(statusName)) {
            throw new IllegalArgumentException("该订单当前状态不允许此操作");
        }
        return o;
    }

    private static List<String> roomsOf(List<Person> subs) {
        List<String> rooms = new ArrayList<>();
        for (Person p : subs) {
            String s = p.getShortName() == null ? "" : p.getShortName().trim();
            if (!s.isEmpty() && !rooms.contains(s)) {
                rooms.add(s);
            }
        }
        return rooms;
    }

    private static Map<String, Object> toOrderDto(Map<String, Object> r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", r.get("id"));
        m.put("orderNo", r.get("order_no"));
        m.put("statusId", r.get("status"));
        m.put("status", r.get("status_name"));
        m.put("product", r.get("product"));
        m.put("expressNo", r.get("express_no"));
        m.put("expressAddress", r.get("express_address"));
        m.put("expressHistoryCount", r.get("express_history_count"));
        m.put("noExpressReason", r.get("no_express_reason"));
        m.put("addressChanged", r.get("address_changed"));
        m.put("noChangeAddressReason", r.get("no_change_address_reason"));
        m.put("isRefunded", r.get("is_refunded"));
        m.put("refundRequestedAt", r.get("refund_requested_at"));
        m.put("refundFromTab", resolveRefundFromTab(r));
        m.put("refundDetected", r.get("refund_detected"));
        m.put("refundRemark", r.get("refund_remark"));
        m.put("orderTime", r.get("order_time"));
        m.put("follower", r.get("follower"));
        m.put("pickedUp", r.get("picked_up"));
        m.put("expressStatus", r.get("express_status"));
        m.put("arrived", r.get("arrived"));
        m.put("pickupCode", r.get("pickup_code"));
        m.put("arrivedRemark", r.get("arrived_remark"));
        m.put("arrivedImage", r.get("arrived_image"));
        m.put("arrivedCheckTime", r.get("arrived_check_time"));
        m.put("rebateAmount", r.get("rebate_amount"));
        m.put("rebateRate", r.get("rebate_rate"));
        return m;
    }
}
