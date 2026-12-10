package com.lcms.config;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 跟单页三个 Tab 的「时间门槛」配置：读表 {@code lcms_follower_delay}，**启动后读一次**。
 *
 * <p>改库后需要<b>重启项目</b>才生效（不做热更新）。
 *
 * <p>表结构：{@code id, config_key(启用位置), config_name(启用说明), hours(时间间隔·整数小时),
 * created_at(插入时间), updated_at(更新时间)}。缺行 / 非法值 → 回落代码里的默认值并打 WARN。
 */
@Component
public class FollowerDelayConfig {

    private static final Logger log = LogManager.getLogger(FollowerDelayConfig.class);

    /** 配置键（启用位置）：需改地址·没有快递单号，等多久进待办 */
    public static final String KEY_ADDRESS_FIRST = "address_first";
    /** 配置键：需要跟踪·首次（填完单号后） */
    public static final String KEY_TRACK_FIRST = "track_first";
    /** 配置键：未到货·派送中 / 改地址失败，多久再次提醒（同时是"再次提醒"的通用阈值） */
    public static final String KEY_TRACK_RETRY = "track_retry";
    /** 配置键：未到货·隔日达，多久再次提醒 */
    public static final String KEY_TRACK_NEXTDAY = "track_retry_nextday";
    /** 配置键：未到货·48 小时档，多久再次提醒 */
    public static final String KEY_TRACK_48H = "track_retry_48h";
    /** 配置键：商城下单·下单后多少小时仍未跟上 → 判为「商城跟单失败」 */
    public static final String KEY_MALL_EXPIRE = "mall_expire";
    /** 配置键：漏单（lcms_miss_express）自动匹配入库的间隔小时 */
    public static final String KEY_MISS_MATCH = "miss_match";

    /** 默认值（与配置化之前的硬编码一致） */
    private static final int DEF_ADDRESS_FIRST = 4;
    private static final int DEF_TRACK_FIRST = 24;
    private static final int DEF_TRACK_RETRY = 8;
    private static final int DEF_TRACK_NEXTDAY = 24;
    private static final int DEF_TRACK_48H = 48;
    /** 商城下单判失败：默认 24 小时 */
    private static final int DEF_MALL_EXPIRE = 24;
    /** 漏单匹配：默认 1 小时 */
    private static final int DEF_MISS_MATCH = 1;
    /** 商城下单判失败：**下限 1 小时**（库里写 0 也按 1 小时算，避免 0 小时把所有单立刻判失败） */
    private static final int MIN_MALL_EXPIRE = 1;
    /** 漏单匹配：**下限 1 小时**（写 0 也按 1 小时算，避免每分钟扫全表） */
    private static final int MIN_MISS_MATCH = 1;

    /** 允许范围：0 ~ 8760 小时（0 = 立即进入；上限一年，防止写出离谱值） */
    private static final int MAX_HOURS = 8760;

    private volatile int addressFirstHours = DEF_ADDRESS_FIRST;
    private volatile int trackFirstHours = DEF_TRACK_FIRST;
    private volatile int trackRetryHours = DEF_TRACK_RETRY;
    private volatile int trackNextdayHours = DEF_TRACK_NEXTDAY;
    private volatile int track48hHours = DEF_TRACK_48H;
    private volatile int mallExpireHours = DEF_MALL_EXPIRE;
    private volatile int missMatchHours = DEF_MISS_MATCH;

    private final JdbcTemplate jdbc;

    public FollowerDelayConfig(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 启动后加载一次（此时 LcmsSchema 已建表） */
    @EventListener(ApplicationReadyEvent.class)
    public void load() {
        Map<String, Integer> values = new HashMap<>();
        try {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT config_key, hours FROM lcms_follower_delay");
            for (Map<String, Object> r : rows) {
                Object k = r.get("config_key");
                if (k == null) {
                    continue;
                }
                Integer h = toHours(r.get("hours"));
                if (h != null) {
                    values.put(String.valueOf(k).trim(), h);
                }
            }
        } catch (Exception e) {
            log.warn("读取跟单时间配置失败，全部使用默认值 4/24/8/24/48：{}", e.getMessage());
        }
        addressFirstHours = pick(values, KEY_ADDRESS_FIRST, DEF_ADDRESS_FIRST);
        trackFirstHours = pick(values, KEY_TRACK_FIRST, DEF_TRACK_FIRST);
        trackRetryHours = pick(values, KEY_TRACK_RETRY, DEF_TRACK_RETRY);
        trackNextdayHours = pick(values, KEY_TRACK_NEXTDAY, DEF_TRACK_NEXTDAY);
        track48hHours = pick(values, KEY_TRACK_48H, DEF_TRACK_48H);
        mallExpireHours = pick(values, KEY_MALL_EXPIRE, DEF_MALL_EXPIRE);
        missMatchHours = pick(values, KEY_MISS_MATCH, DEF_MISS_MATCH);
        if (mallExpireHours < MIN_MALL_EXPIRE) {
            log.warn("商城下单判失败时长 {}= {}h 小于下限，按 {}h 处理", KEY_MALL_EXPIRE, mallExpireHours, MIN_MALL_EXPIRE);
            mallExpireHours = MIN_MALL_EXPIRE;
        }
        if (missMatchHours < MIN_MISS_MATCH) {
            log.warn("漏单匹配间隔 {}= {}h 小于下限，按 {}h 处理", KEY_MISS_MATCH, missMatchHours, MIN_MISS_MATCH);
            missMatchHours = MIN_MISS_MATCH;
        }
        log.info("跟单时间配置加载完成：需改地址(无单号)={}h 需要跟踪(首次)={}h 未到货(派送中/改地址失败)={}h "
                        + "未到货(隔日达)={}h 未到货(48小时)={}h 商城下单判失败={}h 漏单匹配间隔={}h",
                addressFirstHours, trackFirstHours, trackRetryHours, trackNextdayHours, track48hHours, mallExpireHours,
                missMatchHours);
    }

    private static int pick(Map<String, Integer> values, String key, int def) {
        Integer v = values.get(key);
        if (v == null) {
            log.warn("跟单时间配置缺少 {}，使用默认值 {}h", key, def);
            return def;
        }
        if (v < 0) {
            log.warn("跟单时间配置 {}={} 非法（不能为负数），使用默认值 {}h", key, v, def);
            return def;
        }
        if (v > MAX_HOURS) {
            log.warn("跟单时间配置 {}={} 超过上限，按 {}h 处理", key, v, MAX_HOURS);
            return MAX_HOURS;
        }
        return v;
    }

    private static Integer toHours(Object v) {
        if (v instanceof Number) {
            return ((Number) v).intValue();
        }
        if (v == null) {
            return null;
        }
        try {
            return Integer.parseInt(String.valueOf(v).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 需改地址：没有快递单号时等多久（小时） */
    public int getAddressFirstHours() {
        return addressFirstHours;
    }

    /** 需要跟踪：首次进待办（填完单号后）等多久（小时） */
    public int getTrackFirstHours() {
        return trackFirstHours;
    }

    /** 未到货：再次提醒的通用阈值（派送中 / 改地址失败） */
    public int getTrackRetryHours() {
        return trackRetryHours;
    }

    /** 未到货·隔日达：再次提醒（小时） */
    public int getTrackNextdayHours() {
        return trackNextdayHours;
    }

    /** 未到货·48 小时档：再次提醒（小时） */
    public int getTrack48hHours() {
        return track48hHours;
    }

    /**
     * 商城下单：下单后多少小时仍未跟上 → 判为「商城跟单失败」。
     * <b>下限 1 小时</b>（库里配 0 也返回 1，避免 0 小时把刚下的单立刻判失败）。
     */
    public int getMallExpireHours() {
        return Math.max(MIN_MALL_EXPIRE, mallExpireHours);
    }

    /**
     * 漏单（{@code lcms_miss_express}）自动匹配入库的间隔小时数。
     * <b>下限 1 小时</b>（库里配 0 也返回 1，避免每分钟扫全表）。
     */
    public int getMissMatchHours() {
        return Math.max(MIN_MISS_MATCH, missMatchHours);
    }
}
