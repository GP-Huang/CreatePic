package com.lcms.fudai;

import com.database.address.AddressText;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 猛中福袋业务：下单（校验 + 地址快照）、列表。
 *
 * <p>规则：
 * <ul>
 *   <li>手机编号为自由文本，允许与历史重复，但**同一编号 7 天内只能下一单**（按 order_time 倒推 7 天）；</li>
 *   <li>订单号全表唯一；</li>
 *   <li>下单地址在创建时由 {@link #getFuDaiAddress()} 取一次并快照入库，之后固定不变。</li>
 * </ul>
 */
@Service
public class FudaiService {

    private static final Logger log = LogManager.getLogger(FudaiService.class);

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /** 同编号下单间隔（天） */
    private static final int PHONE_INTERVAL_DAYS = 7;

    /** 订单号最小长度（去空白后必须**大于**该值） */
    private static final int ORDER_NO_MIN_LEN = 10;

    /** 产品下拉（顺序即页面顺序） */
    public static final List<String> PRODUCTS = Arrays.asList(
            "韩束", "Foyes鱼油", "赛霸鱼油", "花间颂", "兰芝唇膜(莓果味)", "其他");

    /** 福袋下单地址的 5 个基础地址（从地址库挑的） */
    public static final String[] ADDRESSES = {
            "浙江省杭州市西湖区 文一西路360号 香樟公寓",
            "浙江省杭州市西湖区 紫金花路188号 骆家庄西苑一区",
            "浙江省杭州市西湖区 文三西路472号 康乐新村",
            "浙江省杭州市西湖区 古墩路300号 中兴公寓",
            "浙江省杭州市西湖区 竞舟路220号 金成花园"};

    /** 栋：1-10 */
    private static final int BUILDING_MAX = 10;
    /** 楼：1-4 */
    private static final int FLOOR_MAX = 4;
    /** 地址后缀（驿站自取，不送门上） */
    public static final String ADDRESS_SUFFIX = "驿即站可, 不送门上";

    /** 收货人：百家姓前 50 个单字姓，随机取一个 */
    public static final String[] SURNAMES = {
            "赵", "钱", "孙", "李", "周", "吴", "郑", "王", "冯", "陈",
            "褚", "卫", "蒋", "沈", "韩", "杨", "朱", "秦", "尤", "许",
            "何", "吕", "施", "张", "孔", "曹", "严", "华", "金", "魏",
            "陶", "姜", "戚", "谢", "邹", "喻", "柏", "水", "窦", "章",
            "云", "苏", "潘", "葛", "奚", "范", "彭", "郎", "鲁", "韦"};

    private static final Random RANDOM = new Random();

    private final FudaiRepository repo;

    /**
     * 福袋页「当前待下单地址」缓存（按房间）。
     *
     * <p>目的：下单员在页面点「点击复制」拿到地址 → 去抖音填写 → 回来保存，
     * 这期间无论刷新多少次，地址都不能变。
     * <ul>
     *   <li>页面第一次拿地址：没有就生成一份放进来，有就直接返回；</li>
     *   <li>保存时：订单地址 = 这个缓存值（保证和下单员复制的完全一致），保存成功后清空；</li>
     *   <li>服务重启导致缓存丢失时，保存会兜底现生成一份（不影响正常使用）。</li>
     * </ul>
     */
    private final Map<String, String> pendingAddress = new ConcurrentHashMap<>();

    public FudaiService(FudaiRepository repo) {
        this.repo = repo;
    }

    /** 福袋页当前地址：没有则生成并缓存，有则原样返回（刷新不会变） */
    public String currentAddress(String room) {
        String key = room == null ? "" : room;
        String addr = pendingAddress.get(key);
        if (addr != null && !addr.isBlank()) {
            log.info("返回福袋当前待下单地址（缓存）：room={} address={}", key, addr);
            return addr;
        }
        String created = getFuDaiAddress();
        pendingAddress.put(key, created);
        log.info("生成并缓存福袋当前待下单地址：room={} address={}", key, created);
        return created;
    }

    /**
     * 下单地址：收货人（百家姓前 50 随机 1 字）+ 5 个基础地址随机 1 个
     * + 随机「1-10 幢 / 1-4 楼」+ 固定后缀「驿即站可, 不送门上」+ 手机号（复用地址库生成）。
     *
     * <p>例：{@code 收货人:赵 地址:浙江省杭州市西湖区 文一西路360号 香樟公寓 7幢3楼 驿即站可, 不送门上 电话:13612345678}
     *
     * <p>每次调用随机；下单时只调一次并存快照，所以每单固定、刷新不变。
     */
    public static String getFuDaiAddress() {
        String surname = randomSurname();
        String addr = ADDRESSES[RANDOM.nextInt(ADDRESSES.length)];
        int building = 1 + RANDOM.nextInt(BUILDING_MAX);
        int floor = 1 + RANDOM.nextInt(FLOOR_MAX);
        String phone = AddressText.randomPhone();
        String text = "收货人:" + surname
                + " 地址:" + addr
                + " " + building + "幢" + floor + "楼"
                + " " + ADDRESS_SUFFIX;
        String full = AddressText.render(text, phone);
        log.info("生成福袋下单地址：收货人={} 地址={} 幢={} 楼={} 电话={} 完整地址={}",
                surname, addr, building, floor, phone, full);
        return full;
    }

    /** 百家姓前 50 字里随机取一个（只要一个字） */
    public static String randomSurname() {
        return SURNAMES[RANDOM.nextInt(SURNAMES.length)];
    }

    public List<FudaiOrder> list() {
        return repo.findAll();
    }

    /**
     * 跟单：填快递单号 / 取件码，成功后**自动写入跟单信息保存时间**。
     *
     * <p>规则：
     * <ul>
     *   <li>两个字段至少填一个；</li>
     *   <li>快递单号全表唯一（排除自身）；</li>
     *   <li>两个都填 = 该单跟单完成（页面显示为绿色卡片）。</li>
     * </ul>
     */
    public Map<String, Object> saveFollow(Long id, String expressNo, String pickupCode) {
        String no = expressNo == null ? "" : expressNo.trim();
        String code = pickupCode == null ? "" : pickupCode.trim();

        if (id == null) {
            log.warn("福袋跟单失败：id 为空");
            throw new IllegalArgumentException("缺少订单编号");
        }
        FudaiOrder cur = repo.findById(id);
        if (cur == null) {
            log.warn("福袋跟单失败：订单不存在 id={}", id);
            throw new IllegalArgumentException("订单不存在：#" + id);
        }
        log.info("福袋跟单请求：id={} 订单号={} 快递单号=[{}] 取件码=[{}]（原值 快递单号=[{}] 取件码=[{}]）",
                id, cur.getOrderNo(), no, code, cur.getExpressNo(), cur.getPickupCode());

        if (no.isEmpty() && code.isEmpty()) {
            log.warn("福袋跟单失败：快递单号与取件码都为空 id={} 订单号={}", id, cur.getOrderNo());
            throw new IllegalArgumentException("请至少填写快递单号或取件码");
        }
        if (!no.isEmpty()) {
            Long dup = repo.findIdByExpressNoExcept(no, id);
            if (dup != null) {
                log.warn("福袋跟单失败：快递单号已存在 expressNo={} 已被 #{} 使用（当前 id={}）", no, dup, id);
                throw new IllegalArgumentException("快递单号已存在（#" + dup + "）");
            }
        }

        String now = LocalDateTime.now().format(FMT);
        repo.updateFollow(id, no.isEmpty() ? null : no, code.isEmpty() ? null : code, now);
        log.info("福袋跟单成功：id={} 订单号={} 快递单号={} 取件码={} 跟单信息保存时间={}",
                id, cur.getOrderNo(), no, code, now);

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("expressNo", no);
        m.put("pickupCode", code);
        m.put("followTime", now);
        return m;
    }

    /**
     * 保存一单。校验：手机编号必填、订单号必填且唯一、产品必须是下拉项。
     *
     * <p><b>同一手机编号 7 天内已下过单</b>：不再直接拒绝，而是返回 {@code {needConfirm:true, msg:...}}
     * 让页面提示下单员自行选择；下单员确认继续时带 {@code force=true} 再提交一次即可越过校验。
     */
    public Map<String, Object> save(String room, String phoneNo, String orderNo, String product, Integer isRebate) {
        return save(room, phoneNo, orderNo, product, isRebate, false);
    }

    /** @param force true = 下单员已确认忽略「7 天内同手机」提示，直接落库 */
    public Map<String, Object> save(String room, String phoneNo, String orderNo, String product, Integer isRebate,
                                    boolean force) {
        String phone = phoneNo == null ? "" : phoneNo.trim();
        String no = orderNo == null ? "" : orderNo.trim();
        String prod = product == null ? "" : product.trim();
        log.info("福袋下单请求：手机编号=[{}] 订单号=[{}] 产品=[{}] 是否返利={}", phone, no, prod, isRebate);
        if (phone.isEmpty()) {
            log.warn("福袋下单失败：手机编号为空（订单号={}）", no);
            throw new IllegalArgumentException("手机编号未填写");
        }
        if (no.isEmpty()) {
            log.warn("福袋下单失败：订单号为空（手机编号={}）", phone);
            throw new IllegalArgumentException("订单号未填写");
        }
        if (no.length() <= ORDER_NO_MIN_LEN) {
            log.warn("福袋下单失败：订单号长度不足 orderNo={} len={}（手机编号={}）", no, no.length(), phone);
            throw new IllegalArgumentException("订单号需大于 " + ORDER_NO_MIN_LEN + " 位（当前 " + no.length() + " 位）");
        }
        if (prod.isEmpty()) {
            log.warn("福袋下单失败：未选择产品（手机编号={} 订单号={}）", phone, no);
            throw new IllegalArgumentException("产品未选择");
        }
        if (!PRODUCTS.contains(prod)) {
            log.warn("福袋下单失败：产品不在可选范围 product={}（手机编号={} 订单号={}）", prod, phone, no);
            throw new IllegalArgumentException("产品不在可选范围内：" + prod);
        }
        if (repo.existsOrderNo(no)) {
            log.warn("福袋下单失败：订单号已存在 orderNo={}（手机编号={}）", no, phone);
            throw new IllegalArgumentException("订单号已存在：" + no);
        }

        String now = LocalDateTime.now().format(FMT);
        // 同一手机编号 7 天内已下过单：只提示、不拦截。force=true 表示下单员已确认继续
        if (!force) {
            String cutoff = LocalDateTime.now().minusDays(PHONE_INTERVAL_DAYS).format(FMT);
            FudaiOrder recent = repo.findLatestByPhoneSince(phone, cutoff);
            if (recent != null) {
                log.info("福袋下单：手机编号 {} 在 {} 天内已下过单（上次 id={} 订单号={} 下单时间={}），等待下单员确认",
                        phone, PHONE_INTERVAL_DAYS, recent.getId(), recent.getOrderNo(), recent.getOrderTime());
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("needConfirm", true);
                m.put("lastOrderNo", recent.getOrderNo());
                m.put("lastOrderTime", recent.getOrderTime());
                m.put("msg", "手机编号 " + phone + " 在 " + PHONE_INTERVAL_DAYS + " 天内已下过单（"
                        + recent.getOrderTime() + "），仍要继续保存吗？");
                return m;
            }
        } else {
            log.info("福袋下单：下单员确认忽略「{} 天内同手机」提示，强制保存（手机编号={}）", PHONE_INTERVAL_DAYS, phone);
        }

        FudaiOrder o = new FudaiOrder();
        o.setPhoneNo(phone);
        o.setOrderNo(no);
        o.setProduct(prod);
        // 地址优先用页面当前缓存（=下单员点复制拿到的那条）；缓存丢了才现生成
        String cached = pendingAddress.get(room == null ? "" : room);
        String addr = (cached == null || cached.isBlank()) ? getFuDaiAddress() : cached;
        if (cached == null || cached.isBlank()) {
            log.warn("福袋下单时未取到缓存地址（可能服务刚重启），已现场生成：room={} address={}", room, addr);
        } else {
            log.info("福袋下单使用缓存地址：room={} address={}", room, addr);
        }
        o.setOrderAddress(addr);   // 快照：该单从此固定
        o.setOrderTime(now);
        o.setIsRebate(isRebate == null ? 0 : isRebate);
        repo.insert(o);

        // 下单成功 → 清空该房间的待下单地址，下次进页面重新生成
        pendingAddress.remove(room == null ? "" : room, addr);

        Long id = repo.findIdByOrderNo(no);
        log.info("福袋下单成功：id={} 手机编号={} 订单号={} 产品={} 是否返利={} 下单时间={} 下单地址={}",
                id, phone, no, prod, o.getIsRebate(), o.getOrderTime(), o.getOrderAddress());

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("orderAddress", o.getOrderAddress());
        m.put("orderTime", o.getOrderTime());
        return m;
    }
}
