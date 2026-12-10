package com.kuaidi;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 快递表列映射（每个房间一份，存 {@code <kuaidiDir>/columns.json}）。
 *
 * <p>以前列位置是写死的 F/G/H，客户表列不一样就用不了。现在：上传后由
 * {@link KuaidiColumnDetector} 自动识别，用户确认一次后落盘，之后列表与扫码都按这里的列走。</p>
 *
 * <p>2026-11 简化：<b>只配置快递单号列</b>。状态列不再要求用户预置——扫码命中时由
 * {@link KuaidiScanService} 在单号列<b>右侧</b>插入「取件状态」列（已存在则复用）；也没有「扫码值列」了。</p>
 *
 * <p>兼容：没有 columns.json 时（老数据 / 刚上传），用识别结果临时跑，并在接口里返回
 * {@code detect} 让页面弹确认卡；确认后 {@link #confirmed} = true，不再打扰。</p>
 */
public class KuaidiColumnConfig {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    public static final String FILE_NAME = "columns.json";

    /** 工作表名（空 = 第一个 sheet） */
    public String sheetName = "";
    /** 表头所在行（0 起）；-1 = 没有表头 */
    public int headerRow = -1;
    /** 数据从第几行开始（0 起） */
    public int dataStartRow = 0;
    /** 快递单号列（0 起，-1 = 未识别） */
    public int codeCol = -1;
    /** @deprecated 状态列改为扫码时动态插入（单号列右侧），此字段仅为兼容旧 columns.json */
    @Deprecated
    public int statusCol = -1;
    /** @deprecated 已取消「扫码值列」，此字段仅为兼容旧 columns.json */
    @Deprecated
    public int scanCol = -1;
    /** 用户是否已确认过（false = 还在用识别结果） */
    public boolean confirmed = false;
    /** 宽松匹配：忽略字母前缀/空格，只比数字串（默认关，避免误匹配） */
    public boolean looseMatch = false;
    /** 表头文字快照：列索引 → 列名（确认时存一份，弹窗下拉显示「B · 快递单号」用） */
    public Map<String, String> headers = new LinkedHashMap<>();
    public String updatedAt = "";

    public boolean valid() {
        return codeCol >= 0;
    }

    /** 读配置；文件不存在 / 解析失败 / 列非法 → null（调用方退回识别结果） */
    public static KuaidiColumnConfig load(Path kuaidiDir) {
        if (kuaidiDir == null) {
            return null;
        }
        Path f = kuaidiDir.resolve(FILE_NAME);
        if (!Files.exists(f)) {
            return null;
        }
        try {
            KuaidiColumnConfig c = JSON.readValue(Files.readAllBytes(f), KuaidiColumnConfig.class);
            return c != null && c.valid() ? c : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** 写配置（自动补 updatedAt） */
    public void save(Path kuaidiDir) throws Exception {
        if (kuaidiDir == null) {
            throw new IllegalArgumentException("目录不存在");
        }
        if (!valid()) {
            throw new IllegalArgumentException("列配置不完整");
        }
        Files.createDirectories(kuaidiDir);
        updatedAt = LocalDateTime.now().format(FMT);
        Files.write(kuaidiDir.resolve(FILE_NAME), JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(this));
    }

    /** 用识别结果构造（未确认） */
    public static KuaidiColumnConfig fromDetect(KuaidiColumnDetector.Result d) {
        KuaidiColumnConfig c = new KuaidiColumnConfig();
        if (d == null) {
            return c;
        }
        c.sheetName = d.sheetName == null ? "" : d.sheetName;
        c.headerRow = d.headerRow;
        c.dataStartRow = d.dataStartRow;
        c.codeCol = d.codeCol;
        c.statusCol = -1;
        c.scanCol = -1;
        c.confirmed = false;
        return c;
    }

    /** 识别不出来时的兜底：老表单号在 F 列（0 起的 5） */
    public static KuaidiColumnConfig legacy() {
        KuaidiColumnConfig c = new KuaidiColumnConfig();
        c.headerRow = -1;
        c.dataStartRow = 0;
        c.codeCol = KuaidiScanService.COL_F;
        c.confirmed = false;
        return c;
    }
}
