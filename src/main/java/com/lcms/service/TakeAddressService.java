package com.lcms.service;

import com.database.address.Address;
import com.database.address.AddressRepository;
import com.database.address.AddressText;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lcms.model.Account;
import com.lcms.repository.AccountRepository;
import com.lcms.repository.AddrSlotRepository;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * 取号地址：随机地址 / 附近地址（都= 地址库随机取一条，输出与地址页「使用该地址」完全相同）
 * + 小区地址（固定前缀 + 四段随机组合）。
 *
 * <p>存储格式：{@code 随机地址||||附近地址||||小区地址}，三段都是**原样文本**，
 * 不再对地址库内容做任何姓名/电话/地址的重组或包装。
 *
 * <p>绑定 {@code lcms_account.take_address}：
 * <ul>
 *   <li>首次生成后<b>永久固定</b>：刷新页面、切回该账号、修改重存都不会变；</li>
 *   <li>换到另一个账号 → 用那个账号自己的地址；它没有就新生成一份（所以「换号 = 换地址」）。</li>
 * </ul>
 */
@Service
public class TakeAddressService {

    private static final Logger log = LogManager.getLogger(TakeAddressService.class);

    /** 三段地址分隔符 */
    public static final String SEP = "||||";

    /** 小区名（前缀与「只拼小区」两处共用，改这里两处同步） */
    private static final String COMMUNITY_NAME = "湖畔莲花港家园";
    /**
     * 小区地址：姓名/电话固定，地址段四部分**随机组合**
     * （区 6 选 1 × 栋 1-30 × 楼 1-4 × 房号 0-999，共 719,280 种）。
     *
     * <p>小区名不在这里写死，统一由 {@link #COMMUNITY_NAME} 拼，避免两处不一致。
     */
    public static final String COMMUNITY_PREFIX =
            "姓名:迪 电话:19883177569 地址:浙江省杭州市西湖区古荡街道" + COMMUNITY_NAME;
    /** 区：一~六 */
    private static final String[] COMMUNITY_AREAS = {"一", "二", "三", "四", "五", "六"};
    /** 栋：1-30 */
    private static final int COMMUNITY_BUILDING_MAX = 30;
    /** 楼：1-4 */
    private static final int COMMUNITY_FLOOR_MAX = 4;
    /** 房号：0-999（含两端） */
    private static final int COMMUNITY_ROOM_MAX = 999;

    private static final Random RANDOM = new Random();

    /** 附近地址尽量与随机地址不同：最多重抽次数 */
    private static final int NEARBY_RETRY = 5;

    // ==================== 随机地址（全国省市区随机）专用 ====================

    /**
     * 收货人姓氏：百家姓前 100 个单字姓（与福袋页同一套思路，此处独立维护一份，不调用其它类）
     */
    private static final String[] SURNAMES = {
            "赵", "钱", "孙", "李", "周", "吴", "郑", "王", "冯", "陈",
            "褚", "卫", "蒋", "沈", "韩", "杨", "朱", "秦", "尤", "许",
            "何", "吕", "施", "张", "孔", "曹", "严", "华", "金", "魏",
            "陶", "姜", "戚", "谢", "邹", "喻", "柏", "水", "窦", "章",
            "云", "苏", "潘", "葛", "奚", "范", "彭", "郎", "鲁", "韦",
            "昌", "马", "苗", "凤", "花", "方", "俞", "任", "袁", "柳",
            "酆", "鲍", "史", "唐", "费", "廉", "岑", "薛", "雷", "贺",
            "倪", "汤", "滕", "殷", "罗", "毕", "郝", "邬", "安", "常",
            "乐", "于", "时", "傅", "皮", "卞", "齐", "康", "伍", "余",
            "元", "卜", "顾", "孟", "平", "黄", "和", "穆", "萧", "尹"};

    /** 名字用字池（常用名用字，用于拼单字名 / 双字名） */
    private static final String[] GIVEN_CHARS = {
            "伟", "芳", "娜", "敏", "静", "丽", "强", "磊", "军", "洋",
            "勇", "艳", "杰", "娟", "涛", "明", "超", "霞", "平", "刚",
            "桂", "英", "玉", "兰", "萍", "红", "玲", "燕", "斌", "鹏",
            "辉", "建", "国", "志", "海", "峰", "亮", "凯", "鑫", "悦",
            "欣", "怡", "佳", "嘉", "慧", "文", "武", "浩", "宇", "轩",
            "然", "宁", "健", "春", "晨", "辰", "思", "琪", "琳", "雨"};

    /** 路名池（全国通用，避免内置 4 万条真实街道数据） */
    private static final String[] ROADS = {
            "人民路", "解放路", "建设路", "中山路", "文化路", "新华路", "长江路", "前进路",
            "光明路", "学府路", "振兴路", "民主路", "和平路", "友谊路", "幸福路", "育才路",
            "朝阳路", "滨河路", "康宁路", "望江路", "平安路", "育英路", "青年路", "团结路"};

    /** 小区名池（100 个通用小区名） */
    private static final String[] COMMUNITIES = {
            "阳光花园", "金桂苑", "翠竹园", "锦绣家园", "银河小区", "明珠花园", "和平小区", "东方家园", "幸福里", "绿景苑",
            "龙湖苑", "馨苑小区", "怡景花园", "盛世家园", "康乐新村", "文苑小区", "翠湖天地", "金域华府", "香榭丽都", "碧水云天",
            "锦绣江南", "金色家园", "紫荆花园", "玫瑰园", "银杏苑", "百合园", "翠微园", "清雅苑", "风景里", "依水苑",
            "绿洲家园", "荷塘月色", "枫林绿洲", "梧桐苑", "紫竹苑", "兰亭序", "御景华庭", "东方明珠苑", "海韵苑", "江畔人家",
            "山语城", "书香苑", "学院小区", "府苑新村", "文昌苑", "兴隆家园", "加州花园", "锦绣花园", "翠屏苑", "金桥花园",
            "文化小区", "体育花园", "公园里", "湖畔嘉苑", "水岸花城", "蓝湾国际", "田园小区", "牧歌苑", "春晓苑", "秋实苑",
            "冬悦苑", "夏雨苑", "迎宾花园", "向阳小区", "红星小区", "劳动小区", "建设小区", "和平里", "友谊花园", "团结小区",
            "先锋小区", "新城花园", "老城小区", "中华苑", "长虹小区", "光明小区", "幸福花园", "康居苑", "安居小区", "乐居苑",
            "宜居苑", "雅居苑", "雅致苑", "雅园", "润泽苑", "润景苑", "嘉禾苑", "嘉园", "丰泽苑", "泰和苑",
            "祥和苑", "瑞景苑", "盛世华庭", "锦绣东方", "天骄苑", "名城花园", "佳苑", "金岸世家", "滨江花园", "锦绣中华"};

    /** 楼栋号上限（拼「N 幢」） */
    private static final int BUILDING_MAX = 20;

    /**
     * 随机地址**不取**的省级行政区：随机时直接从省份池里过滤掉，保证永不生成。
     *
     * <p>两类：
     * <ul>
     *   <li>港澳台 —— 快递通常不发/需清关；</li>
     *   <li>西部偏远（新疆、西藏、青海、内蒙古、宁夏、甘肃、海南）—— 东部发货普遍<b>不包邮</b>。</li>
     * </ul>
     */
    private static final List<String> EXCLUDED_PROVINCES = List.of(
            "香港特别行政区", "澳门特别行政区", "台湾省",
            "新疆维吾尔自治区", "西藏自治区", "青海省", "内蒙古自治区", "宁夏回族自治区", "甘肃省", "海南省");

    /**
     * 随机地址**不取**的地级市（省份本身仍可用，只是把这些市从城市池里过滤掉）。
     *
     * <p>目前：杭州市（省内发货，远程单不取本地地址）。写法需与 {@code data/china-regions.txt} 一致。
     */
    private static final List<String> EXCLUDED_CITIES = List.of("杭州市", "郑州市");

    /** 省 → 市 → 区县（首次使用时从 classpath 加载；加载失败则为空 → 回退地址库） */
    private static volatile Map<String, Map<String, List<String>>> REGIONS = null;
    private static final Object REGION_LOCK = new Object();

    private final AddressRepository addressRepository;
    private final AccountRepository accountRepository;
    private final AddrSlotRepository addrSlotRepository;

    public TakeAddressService(AddressRepository addressRepository, AccountRepository accountRepository,
                              AddrSlotRepository addrSlotRepository) {
        this.addressRepository = addressRepository;
        this.accountRepository = accountRepository;
        this.addrSlotRepository = addrSlotRepository;
    }

    /**
     * 取该账号的下单地址：已有则原样返回，没有才生成并落库。
     * 生成后写 {@code lcms_account.take_address}，之后任何刷新都不会再变。
     */
    public String ensure(Account a) {
        if (a == null || a.getId() == null) {
            return "";
        }
        String cur = a.getTakeAddress();
        if (cur != null && !cur.isBlank()) {
            return cur;
        }
        Generated g = generateBySlots();
        // 地址与段编号必须一次写入（同一条 UPDATE），否则页面无法按编号定位「小区地址」等段
        accountRepository.fillTakeAddressAndCodes(a.getId(), g.text(), g.codes());
        // 并发兜底：以库里已有的为准（同一账号只允许第一次生成成功）
        Account fresh = accountRepository.findById(a.getId());
        String saved = fresh == null ? null : fresh.getTakeAddress();
        String savedCodes = fresh == null ? null : fresh.getAddrCodes();
        String result = (saved == null || saved.isBlank()) ? g.text() : saved;
        a.setTakeAddress(result);
        a.setAddrCodes((savedCodes == null || savedCodes.isBlank()) ? g.codes() : savedCodes);
        log.info("生成取号地址：accountId={} codes={} address={}", a.getId(), a.getAddrCodes(), result);
        return result;
    }

    /**
     * 随机地址 + 附近地址（各调一次地址库）+ 小区地址（四段随机组合）。
     *
     * <p><b>第一段（2026-11 改）</b>：不再是全国随机地址，而是
     * {@link #randomDistrictFullAddress()} = 杭州随机区 + 详细地址 组合成一条完整收货地址
     * （形如 {@code 收货人:王伟 电话:13601892596 地址:浙江省杭州市西湖区 详细地址:杭州市 西湖区 丰潭路 西斗门 湖畔莲花港家园7幢3楼}）。
     * 旧 {@link #randomNationwide()} 仍保留，只是不再参与生成。
     */
    private String generate() {
        String random = randomDistrictFullAddress();   // 随机区 + 详细地址（落库后固定）
        String nearby = randomFromLibrary();
        for (int i = 0; i < NEARBY_RETRY && !random.isEmpty() && addressOnly(nearby).equals(addressOnly(random)); i++) {
            nearby = randomFromLibrary();
        }
        return random + SEP + nearby + SEP + randomCommunityAddress();
    }

    // ==================== 配置化地址（lcms_addr_slot） ====================

    private static final ObjectMapper JSON = new ObjectMapper();

    /** 生成结果：整串 + 段编号清单（与段严格同序同长度） */
    public record Generated(String text, String codes) {
    }

    /**
     * 按配置生成账号地址：按 sort_no 顺序逐段生成，**空段直接跳过**（编号也不占位），
     * 段之间用 {@link #SEP}，编号用英文逗号。
     *
     * <p>配置为空（异常情况）时回退到老的三段规则，并写老格式编号 {@code random,nearby,community}
     * （页面按老格式解析，不会串）。
     */
    private Generated generateBySlots() {
        return buildFromSlots(addrSlotRepository.listEnabled());
    }

    /**
     * 配置页「按当前表单预览」：用**传入的按钮配置**（可能还没保存）生成一份，不读库、不落库。
     * 规则与真实生成完全相同（同样空段跳过），方便先看地址对不对再保存。
     */
    public Generated previewOf(List<Map<String, Object>> slots) {
        return buildFromSlots(slots == null ? List.of() : slots);
    }

    /** 统一的段生成逻辑：遍历按钮配置 → 生成 → 空段跳过 → 拼整串 + 编号 */
    private Generated buildFromSlots(List<Map<String, Object>> slots) {
        List<String> segs = new ArrayList<>();
        List<String> codes = new ArrayList<>();
        for (Map<String, Object> slot : slots) {
            String code = str(slot.get("code"));
            if (code.isEmpty()) {
                continue;
            }
            String text = generateOne(code, str(slot.get("rule")));
            if (text == null || text.isBlank()) {
                continue;   // 空段跳过
            }
            segs.add(text.trim());
            codes.add(code);
        }
        if (segs.isEmpty()) {
            log.warn("地址按钮配置为空或全部生成失败，回退老三段规则");
            return new Generated(generate(), "random,nearby,community");
        }
        return new Generated(String.join(SEP, segs), String.join(",", codes));
    }

    /** 单个按钮生成一段地址；返回空串表示这一段不生成（调用方会跳过） */
    private String generateOne(String code, String ruleJson) {
        JsonNode rule = parseRule(ruleJson);
        if (code.startsWith("rand")) {
            String kind = rule.path("rule").asText("hz");
            if ("nation".equals(kind)) {
                return randomNationwide();
            }
            if ("lib".equals(kind)) {
                return randomFromLibrary();
            }
            return randomDistrictFullAddress();
        }
        return switch (code) {
            case "fq" -> fqAddress(rule);
            case "fd" -> fdAddress(rule);
            case "nearby" -> randomFromLibrary();
            case "community" -> communityAddress(rule);
            default -> "";
        };
    }

    /** 飞区：收货人/电话（留空则随机）+ 省 + 市 + **区县随机**，末尾固定留「详细地址:」交给飞区详细 */
    private String fqAddress(JsonNode rule) {
        String name = rule.path("name").asText("").trim();
        String phone = rule.path("phone").asText("").trim();
        String province = rule.path("province").asText("").trim();
        String city = rule.path("city").asText("").trim();
        if (city.isEmpty()) {
            city = defaultCityOf(province);
        }
        if (province.isEmpty()) {
            province = "浙江省";
            city = "杭州市";
        }
        List<String> districts = districtsOf(province, city);
        String district = districts.isEmpty() ? "" : districts.get(RANDOM.nextInt(districts.size()));
        String prefix = province.equals(city) ? province : province + city;   // 直辖市不重复
        return "收货人:" + (name.isEmpty() ? randomName() : name)
                + " 电话:" + (phone.isEmpty() ? AddressText.randomPhone() : phone)
                + " 地址:" + prefix + district + " 详细地址:";
    }

    /** 飞区详细：人工输入的前缀 + 区/幢/楼/号（N=0 不生成）+ 暗号 */
    private String fdAddress(JsonNode rule) {
        String prefix = rule.path("prefix").asText("").trim();
        String code = rule.path("code").asText("").trim();
        String s = prefix + numberTail(rule);
        if (!code.isEmpty()) {
            s += " " + code;
        }
        return s;
    }

    /** 小区地址：姓名/电话/地区/详细地址可填 + 区/幢/楼/号（N=0 不生成）+ 暗号 */
    private String communityAddress(JsonNode rule) {
        String name = rule.path("name").asText("").trim();
        String phone = rule.path("phone").asText("").trim();
        String region = rule.path("region").asText("").trim();
        String detail = rule.path("detail").asText("").trim();
        String code = rule.path("code").asText("").trim();
        StringBuilder sb = new StringBuilder();
        if (!name.isEmpty()) {
            sb.append("姓名:").append(name).append(' ');
        }
        if (!phone.isEmpty()) {
            sb.append("电话:").append(phone).append(' ');
        }
        sb.append("地址:").append(region).append(detail).append(numberTail(rule));
        if (!code.isEmpty()) {
            sb.append(' ').append(code);
        }
        return sb.toString();
    }

    /** 区/幢/楼/号 四段随机（对应 N 为 0 时该段不生成），返回如 {@code 3区12幢2楼501号} */
    private static String numberTail(JsonNode rule) {
        int area = clamp(rule.path("areaMax").asInt(0));
        int building = clamp(rule.path("buildingMax").asInt(0));
        int floor = clamp(rule.path("floorMax").asInt(0));
        int room = clamp(rule.path("roomMax").asInt(0));
        StringBuilder sb = new StringBuilder();
        if (area > 0) {
            sb.append(1 + RANDOM.nextInt(area)).append('区');
        }
        if (building > 0) {
            sb.append(1 + RANDOM.nextInt(building)).append('幢');
        }
        if (floor > 0) {
            sb.append(1 + RANDOM.nextInt(floor)).append('楼');
        }
        if (room > 0) {
            sb.append(1 + RANDOM.nextInt(room)).append('号');
        }
        return sb.toString();
    }

    private static int clamp(int v) {
        return Math.max(0, Math.min(9999, v));
    }

    /** 该省该市下的区县列表（内置行政区划缺失时退回杭州各区） */
    private static List<String> districtsOf(String province, String city) {
        Map<String, List<String>> cities = regions().get(province);
        List<String> list = cities == null ? null : cities.get(city);
        if (list == null || list.isEmpty()) {
            return hangzhouDistricts();
        }
        return list;
    }

    /** 省里第一个市（rule 只配了省没配市时用） */
    private static String defaultCityOf(String province) {
        Map<String, List<String>> cities = regions().get(province);
        if (cities == null || cities.isEmpty()) {
            return "";
        }
        return cities.keySet().iterator().next();
    }

    private static JsonNode parseRule(String json) {
        if (json == null || json.isBlank()) {
            return JSON.createObjectNode();
        }
        try {
            JsonNode node = JSON.readTree(json);
            return node == null ? JSON.createObjectNode() : node;
        } catch (Exception e) {
            log.warn("地址按钮规则 JSON 解析失败，按默认处理：{}", json);
            return JSON.createObjectNode();
        }
    }

    private static String str(Object v) {
        return v == null ? "" : v.toString().trim();
    }

    /**
     * 页面展示用：把账号地址拆成 [{code, label, text}]。
     *
     * <p>有 {@code addr_codes} → 严格按编号与段一一对应；
     * 没有（老数据）→ 按老格式出 4 格：随机区 / 详细地址（从第 1 段的「详细地址:」切）/ 附近地址 / 小区地址。
     */
    public static List<Map<String, String>> slotsOf(Account a) {
        List<Map<String, String>> out = new ArrayList<>();
        if (a == null) {
            return out;
        }
        String text = a.getTakeAddress();
        if (text == null || text.isBlank()) {
            return out;
        }
        String[] segs = text.split("\\|\\|\\|\\|", -1);
        String codes = a.getAddrCodes();
        if (codes != null && !codes.isBlank()) {
            String[] cs = codes.split(",");
            for (int i = 0; i < cs.length && i < segs.length; i++) {
                String code = cs[i].trim();
                if (code.isEmpty()) {
                    continue;
                }
                out.add(slotOf(code, labelOf(code), segs[i].trim()));
            }
            return out;
        }
        String first = segs.length > 0 ? segs[0] : "";
        int at = first.indexOf("详细地址:");
        if (at < 0) {
            out.add(slotOf("random", "随机区", first.trim()));
            out.add(slotOf("detail", "详细地址", ""));
        } else {
            out.add(slotOf("random", "随机区", first.substring(0, at).trim()));
            out.add(slotOf("detail", "详细地址", first.substring(at + 5).trim()));
        }
        out.add(slotOf("nearby", "附近地址", segs.length > 1 ? segs[1].trim() : ""));
        out.add(slotOf("community", "小区地址", segs.length > 2 ? segs[2].trim() : ""));
        return out;
    }

    /** 配置页预览：按**当前配置**生成一份（不落库、不绑定账号），返回整串 + 段编号 */
    public Generated previewBySlots() {
        return generateBySlots();
    }

    /** 省 → 市 → 区县（配置页「飞区」省市下拉用；只读，来自内置 china-regions.txt） */
    public static Map<String, Map<String, List<String>>> regionTree() {
        return regions();
    }

    /** 跟单页「小区地址」：按编号找 community 段；老数据取第 3 段（空串表示没有，调用方可回退现随机） */
    public static String communityOf(Account a) {        List<Map<String, String>> slots = slotsOf(a);
        for (Map<String, String> s : slots) {
            if ("community".equals(s.get("code"))) {
                return s.get("text") == null ? "" : s.get("text");
            }
        }
        return "";
    }

    private static Map<String, String> slotOf(String code, String label, String text) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("code", code);
        m.put("label", label);
        m.put("text", text == null ? "" : text);
        return m;
    }

    /** 按钮编号 → 显示名（内置映射，配置改名不影响已生成账号） */
    public static String labelOf(String code) {
        if (code == null) {
            return "";
        }
        if (code.startsWith("rand")) {
            String n = code.substring(4);
            return n.isBlank() ? "随机地址" : "随机地址 " + n;
        }
        return switch (code) {
            case "fq" -> "飞区";
            case "fd" -> "飞区详细";
            case "nearby" -> "附近地址";
            case "community" -> "小区地址";
            case "random" -> "随机区";
            case "detail" -> "详细地址";
            default -> code;
        };
    }

    /**
     * 随机地址（全国）：省 / 市 / 区县 来自内置行政区划（data/china-regions.txt），
     * 街道门牌 / 小区 / 幢号 随机拼接；姓名取百家姓前 50 中的一个，电话用 {@link AddressText#randomPhone()}。
     *
     * <p><b>港澳台 + 西部偏远地区不生成</b>：{@link #EXCLUDED_PROVINCES} 里的省级行政区
     * （港澳台、新疆、西藏、青海、内蒙古、宁夏、甘肃、海南）在随机前就被过滤掉；
     * 城市级别再看 {@link #EXCLUDED_CITIES}（目前杭州市）。
     *
     * <p>输出与原来完全一致的单行格式：{@code 收货人:张, 地址:江苏省苏州市吴中区 人民路286号 阳光花园3幢放在代收点 电话:13xxxxxxxxx}
     *
     * <p>行政区划数据缺失/解析失败时，自动回退到地址库随机（保证不出空地址）。
     */
    private String randomNationwide() {
        Map<String, Map<String, List<String>>> regions = regions();
        if (regions.isEmpty()) {
            log.warn("内置行政区划数据为空，随机地址回退地址库");
            return randomFromLibrary();
        }
        List<String> provinces = new ArrayList<>();
        for (String p : regions.keySet()) {
            if (!EXCLUDED_PROVINCES.contains(p)) {
                provinces.add(p);   // 港澳台 + 西部偏远不生成（过滤省份池，永不随机到）
            }
        }
        if (provinces.isEmpty()) {
            provinces = new ArrayList<>(regions.keySet());   // 兜底：万一全被排除
        }
        // 先在候选里挑一个「省 + 可用市」的组合（某省城市被全部排除时换一个省，最多试 20 次）
        String province = null;
        String city = null;
        List<String> districts = null;
        for (int attempt = 0; attempt < 20; attempt++) {
            String p = provinces.get(RANDOM.nextInt(provinces.size()));
            Map<String, List<String>> cities = regions.get(p);
            if (cities == null || cities.isEmpty()) {
                continue;
            }
            List<String> cityNames = new ArrayList<>();
            for (String c : cities.keySet()) {
                if (!EXCLUDED_CITIES.contains(c)) {
                    cityNames.add(c);   // 排除指定城市（如杭州市）
                }
            }
            if (cityNames.isEmpty()) {
                continue;   // 该省城市全被排除 → 换下一个省
            }
            String c = cityNames.get(RANDOM.nextInt(cityNames.size()));
            List<String> ds = cities.get(c);
            if (ds == null || ds.isEmpty()) {
                continue;
            }
            province = p;
            city = c;
            districts = ds;
            break;
        }
        if (province == null || city == null || districts == null || districts.isEmpty()) {
            return randomFromLibrary();
        }
        String district = districts.get(RANDOM.nextInt(districts.size()));
        // 直辖市 / 特别行政区：省名与市名相同，只保留一个
        String region = province.equals(city) ? province + district : province + city + district;
        String name = randomName();
        String road = ROADS[RANDOM.nextInt(ROADS.length)];
        int no = 1 + RANDOM.nextInt(999);
        String community = COMMUNITIES[RANDOM.nextInt(COMMUNITIES.length)];
        int building = 1 + RANDOM.nextInt(BUILDING_MAX);
        String text = "收货人:" + name
                + ", 地址:" + region + " " + road + no + "号 " + community + building + "幢放在代收点";
        return AddressText.render(text, AddressText.randomPhone());
    }

    /** 随机姓名：百家姓前 100 取姓 + 常用字拼名（60% 双字名、40% 单字名；名字首字不与姓重复） */
    private static String randomName() {
        String surname = SURNAMES[RANDOM.nextInt(SURNAMES.length)];
        int len = RANDOM.nextInt(10) < 6 ? 2 : 1;
        StringBuilder sb = new StringBuilder(surname);
        for (int i = 0; i < len; i++) {
            String ch;
            int guard = 0;
            do {
                ch = GIVEN_CHARS[RANDOM.nextInt(GIVEN_CHARS.length)];
            } while (i == 0 && ch.equals(surname) && ++guard < 10);   // 避免「王王」这类重复
            sb.append(ch);
        }
        return sb.toString();
    }

    // ==================== 随机区（杭州市，取号页「随机区」按钮用） ====================

    /** 杭州市「区」兜底列表（内置行政区划缺失时用；只要区，不含桐庐县/淳安县/建德市） */
    private static final List<String> HANGZHOU_DISTRICTS_FALLBACK = List.of(
            "上城区", "拱墅区", "西湖区", "滨江区", "萧山区", "余杭区", "临平区", "钱塘区", "富阳区", "临安区");

    /** 杭州市所有「区」：优先从内置行政区划 data/china-regions.txt 取，取不到用兜底列表 */
    public static List<String> hangzhouDistricts() {
        List<String> out = new ArrayList<>();
        Map<String, List<String>> cities = regions().get("浙江省");
        List<String> ds = cities == null ? null : cities.get("杭州市");
        if (ds != null) {
            for (String d : ds) {
                if (d != null && d.trim().endsWith("区")) {   // 只要「区」，排除县 / 县级市
                    out.add(d.trim());
                }
            }
        }
        return out.isEmpty() ? HANGZHOU_DISTRICTS_FALLBACK : out;
    }

    /**
     * 随机区：浙江省杭州市里随机一个区，收货人 / 手机号随机，**详细地址留空**等下单时自己替换。
     *
     * <p>形如：{@code 收货人:王伟 电话:13601892596 地址:浙江省杭州市西湖区 详细地址:}
     *
     * <p>每次调用都重新随机，**不落库**（与 {@code lcms_account.take_address} 无关）。
     */
    public static String randomDistrictAddress() {
        List<String> districts = hangzhouDistricts();
        String district = districts.get(RANDOM.nextInt(districts.size()));
        return "收货人:" + randomName()
                + " 电话:" + AddressText.randomPhone()
                + " 地址:浙江省杭州市" + district
                + " 详细地址:";
    }

    /**
     * 随机区 + 详细地址 = 一条完整收货地址（**落库用**，存到 {@code take_address} 第一段）。
     *
     * <p>{@link #randomDistrictAddress()} 末尾正好是 {@code 详细地址:}，直接拼接
     * {@link #randomDetailAddress()} 即为完整地址：
     * {@code 收货人:王伟 电话:13601892596 地址:浙江省杭州市西湖区 详细地址:杭州市 西湖区 丰潭路 西斗门 湖畔莲花港家园7幢3楼}
     */
    public static String randomDistrictFullAddress() {
        return randomDistrictAddress() + randomDetailAddress();
    }

    /**
     * 详细地址（取号页「详细地址」按钮用）：固定前缀
     * {@code 杭州市 西湖区 丰潭路 西斗门 湖畔莲花港家园} + `1~18` 幢 + `1~6` 楼。
     *
     * <p>形如：{@code 杭州市 西湖区 丰潭路 西斗门 湖畔莲花港家园7幢3楼}
     * （不带姓名/电话，只补「详细地址」那一段；每次调用都重新随机，不落库）
     */
    public static String randomDetailAddress() {
        int building = 1 + RANDOM.nextInt(18);
        int floor = 1 + RANDOM.nextInt(6);
        return "杭州市 西湖区 丰潭路 西斗门 " + COMMUNITY_NAME + building + "幢" + floor + "楼";
    }

    /** 加载内置行政区划（省 → 市 → 区县），只加载一次；失败返回空表（调用方回退地址库） */
    private static Map<String, Map<String, List<String>>> regions() {
        Map<String, Map<String, List<String>>> cached = REGIONS;
        if (cached != null) {
            return cached;
        }
        synchronized (REGION_LOCK) {
            if (REGIONS != null) {
                return REGIONS;
            }
            Map<String, Map<String, List<String>>> out = new LinkedHashMap<>();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(
                    new ClassPathResource("data/china-regions.txt").getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    line = line.trim();
                    if (line.isEmpty() || line.startsWith("#")) {
                        continue;
                    }
                    String[] p = line.split("\\|");
                    if (p.length < 3) {
                        continue;
                    }
                    String province = p[0].trim();
                    String city = p[1].trim();
                    List<String> list = out
                            .computeIfAbsent(province, k -> new LinkedHashMap<>())
                            .computeIfAbsent(city, k -> new ArrayList<>());
                    for (String d : p[2].split(",")) {
                        String t = d.trim();
                        if (!t.isEmpty()) {
                            list.add(t);
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("加载内置行政区划失败，随机地址回退地址库：{}", e.getMessage());
                out = new LinkedHashMap<>();
            }
            REGIONS = out;
            return out;
        }
    }

    /** 只取地址行（去掉后面的「电话:」部分），用于判断两条地址是否是同一条 */
    private static String addressOnly(String text) {
        if (text == null) {
            return "";
        }
        String s = text;
        int i = s.indexOf("电话:");
        if (i > 0) {
            s = s.substring(0, i);
        }
        return s.trim();
    }

    /** 小区地址：北{一~六}区 {1-30}栋 {1-4}楼 {0-999}（每次调用都重新随机；含姓名/电话/省市区前缀，取号页/跟单页共用） */
    public static String randomCommunityAddress() {
        return COMMUNITY_PREFIX + communityTail();
    }

    /** 小区号段：{一~六}区{1-30}栋{1-4}楼{0-999} */
    private static String communityTail() {
        String area = COMMUNITY_AREAS[RANDOM.nextInt(COMMUNITY_AREAS.length)];
        int building = 1 + RANDOM.nextInt(COMMUNITY_BUILDING_MAX);
        int floor = 1 + RANDOM.nextInt(COMMUNITY_FLOOR_MAX);
        int room = 1 + RANDOM.nextInt(COMMUNITY_ROOM_MAX);
        return area + "区" + building + "栋" + floor + "楼" + room;
    }

    /**
     * 从地址库随机取一条，输出与地址页「使用该地址」**完全相同**的文本：
     * 地址原文 + 换行 + {@code 电话:随机号}（地址表本身不存手机号）。
     */
    private String randomFromLibrary() {
        try {
            Address a = addressRepository.findRandom();
            return AddressText.render(a);
        } catch (Exception e) {
            log.warn("读取地址库失败，按空地址处理：{}", e.getMessage());
            return "";
        }
    }

    /** 拆成三段给页面展示：random / nearby / community */
    public static Map<String, String> describe(String text) {
        String[] p = split(text);
        Map<String, String> m = new LinkedHashMap<>();
        m.put("random", p[0]);
        m.put("nearby", p[1]);
        m.put("community", p[2]);
        return m;
    }

    private static String[] split(String text) {
        String[] result = {"", "", ""};
        if (text == null || text.isBlank()) {
            return result;
        }
        String[] parts = text.split("\\|\\|\\|\\|", -1);
        for (int i = 0; i < 3 && i < parts.length; i++) {
            result[i] = parts[i] == null ? "" : parts[i].trim();
        }
        return result;
    }
}
