package com.database.address;

import java.util.Random;

/**
 * 地址库文本渲染：与客户侧地址页（{@code /{room}/zzz/address.html}）的
 * 「换一个地址 / 使用该地址」输出**完全一致**。
 *
 * <p>地址表里只存 {@code address}（形如 {@code 收货人:笛, 地址:浙江省…}），
 * 手机号是每次取用时随机生成的，两者拼成页面看到的两行文本：
 * <pre>
 * 收货人:笛, 地址:浙江省杭州市西湖区…
 * 电话:13601892596
 * </pre>
 *
 * <p>取号地址复用同一套渲染，避免各处各拼一套导致格式不一致。
 */
public final class AddressText {

    /** 手机号前三位号段 */
    private static final String[] PHONE_PREFIXES = {"131", "155", "157", "136", "196", "156", "137", "148", "169"};

    private static final Random RANDOM = new Random();

    private AddressText() {
    }

    /** 生成手机号：前三位从固定号段随机，后 8 位随机 */
    public static String randomPhone() {
        String prefix = PHONE_PREFIXES[RANDOM.nextInt(PHONE_PREFIXES.length)];
        StringBuilder sb = new StringBuilder(11);
        sb.append(prefix);
        for (int i = 0; i < 8; i++) {
            sb.append(RANDOM.nextInt(10));
        }
        return sb.toString();
    }

    /**
     * 按地址页格式拼文本：{@code 地址 电话:xxx}（**单行**，地址为空返回空串）。
     *
     * <p>故意不用换行：多行文本粘到单行输入框时会把「电话:」那行丢掉，导出 Excel 也会变成单元格内多行。
     */
    public static String render(String address, String phone) {
        if (address == null || address.isBlank()) {
            return "";
        }
        String text = address.trim().replaceAll("\\s*\\R\\s*", " ");
        return (phone == null || phone.isBlank()) ? text : text + " 电话:" + phone.trim();
    }

    /** 随机取一条地址的同款文本（已生成新手机号） */
    public static String render(Address a) {
        return a == null ? "" : render(a.getAddress(), randomPhone());
    }
}
