package com.lcms.service;

import com.lcms.model.WcAccount;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;

/**
 * WC 账号导出 + 导入模板生成。
 */
@Service
public class WcExportService {

    /** 默认导出列（未指定字段时使用） */
    private static final List<String> DEFAULT_COLUMNS = List.of(
            "wechat_no", "wechat_password", "a16_key", "phone", "verify_code", "available",
            "unavailable_reason", "user", "use_method", "wechat_source", "account_no", "ins_date", "mod_date");

    /** 按指定字段导出：列顺序 = 传入顺序，表头用 labels 里的中文名（缺失回退字段名） */
    public byte[] exportExcel(List<WcAccount> accounts, List<String> columns, Map<String, String> labels) throws Exception {
        List<String> cols = (columns == null || columns.isEmpty()) ? DEFAULT_COLUMNS : columns;
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sh = wb.createSheet("WC账号");
            Row head = sh.createRow(0);
            for (int i = 0; i < cols.size(); i++) {
                String label = labels == null ? null : labels.get(cols.get(i));
                head.createCell(i).setCellValue(label == null || label.isBlank() ? cols.get(i) : label);
            }
            int r = 1;
            for (WcAccount a : accounts) {
                Row row = sh.createRow(r++);
                for (int i = 0; i < cols.size(); i++) {
                    String v = valueOf(a, cols.get(i));
                    if (v != null) {
                        row.createCell(i).setCellValue(v);
                    }
                }
            }
            for (int i = 0; i < cols.size(); i++) {
                sh.setColumnWidth(i, 18 * 256);
            }
            wb.write(out);
            return out.toByteArray();
        }
    }

    /** 字段 → 单元格值（available 沿用 1/0 → 可用/不可用） */
    private String valueOf(WcAccount a, String col) {
        switch (col) {
            case "id":
                return a.getId() == null ? null : String.valueOf(a.getId());
            case "wechat_no":
                return a.getWechatNo();
            case "wechat_password":
                return a.getWechatPassword();
            case "a16_key":
                return a.getA16Key();
            case "phone":
                return a.getPhone();
            case "verify_code":
                return a.getVerifyCode();
            case "available":
                return availableText(a.getAvailable());
            case "unavailable_reason":
                return a.getUnavailableReason();
            case "user":
                return a.getUser();
            case "use_method":
                return a.getUseMethod();
            case "wechat_source":
                return a.getWechatSource();
            case "account_no":
                return a.getAccountNo();
            case "ins_date":
                return a.getInsDate();
            case "mod_date":
                return a.getModDate();
            default:
                return null;
        }
    }

    /** 导入模板：只写表头。 */
    public byte[] template() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sh = wb.createSheet("WC账号导入");
            Row head = sh.createRow(0);
            String[] importHeaders = {"微信号", "微信密码", "A16缓存密钥", "手机号", "验证码", "使用方式", "微信来源"};
            for (int i = 0; i < importHeaders.length; i++) {
                head.createCell(i).setCellValue(importHeaders[i]);
            }
            for (int i = 0; i < importHeaders.length; i++) {
                sh.setColumnWidth(i, 18 * 256);
            }
            wb.write(out);
            return out.toByteArray();
        }
    }

    private static String availableText(String available) {
        if ("1".equals(available)) {
            return "可用";
        }
        if ("0".equals(available)) {
            return "不可用";
        }
        return "";
    }
}
