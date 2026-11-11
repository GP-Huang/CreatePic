package com.lcms.service;

import com.lcms.model.Account;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 账号导出 + 服务端筛选（与前端筛选逻辑保持一致）。
 * 导出当前筛选条件下的全部账号为 xlsx；导出的列由前端勾选，表头用中文映射。
 */
@Service
public class AccountExportService {

    /** 默认导出列（未指定字段时使用；比旧版多了 id / 账号编号 / 账号登陆方式） */
    private static final List<String> DEFAULT_COLUMNS = List.of(
            "id", "account_no", "douyin_no", "phone", "email", "verify_link", "password", "login_method",
            "account_source", "user", "teen_password", "available", "unavailable_reason",
            "unavailable_image", "ins_date", "mod_date");

    /**
     * 按指定字段导出（列顺序 = 传入顺序；表头取 labels 里的中文名，缺失则回退字段名）。
     *
     * @param accounts 已筛选的账号
     * @param columns  要导出的字段（调用方需先经 ExportMetaService.sanitizeColumns 白名单过滤）
     * @param labels   字段 → 中文名
     */
    public byte[] exportExcel(List<Account> accounts, List<String> columns, Map<String, String> labels) throws Exception {
        List<String> cols = (columns == null || columns.isEmpty()) ? DEFAULT_COLUMNS : columns;
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sh = wb.createSheet("账号");
            Row head = sh.createRow(0);
            for (int i = 0; i < cols.size(); i++) {
                String label = labels == null ? null : labels.get(cols.get(i));
                head.createCell(i).setCellValue(label == null || label.isBlank() ? cols.get(i) : label);
            }
            int r = 1;
            for (Account a : accounts) {
                Row row = sh.createRow(r++);
                for (int i = 0; i < cols.size(); i++) {
                    String v = valueOf(a, cols.get(i));
                    if (v != null) {
                        row.createCell(i).setCellValue(v);
                    }
                }
            }
            for (int i = 0; i < cols.size(); i++) {
                sh.setColumnWidth(i, 16 * 256);
            }
            wb.write(out);
            return out.toByteArray();
        }
    }

    /** 字段 → 单元格值（空值返回 null → 空单元格） */
    private static String valueOf(Account a, String col) {
        if (a == null || col == null) {
            return null;
        }
        switch (col) {
            case "id":
                return a.getId() == null ? null : String.valueOf(a.getId());
            case "douyin_no":
                return a.getDouyinNo();
            case "phone":
                return a.getPhone();
            case "email":
                return a.getEmail();
            case "verify_link":
                return a.getVerifyLink();
            case "password":
                return a.getPassword();
            case "login_method":
                return a.getLoginMethod();
            case "user":
                return a.getUser();
            case "teen_password":
                return a.getTeenPassword();
            case "available":
                return a.getAvailable();
            case "unavailable_reason":
                return a.getUnavailableReason();
            case "unavailable_image":
                return a.getUnavailableImage();
            case "account_source":
                return a.getAccountSource();
            case "account_no":
                return a.getAccountNo();
            case "take_address":
                return a.getTakeAddress();
            case "ins_date":
                return a.getInsDate();
            case "mod_date":
                return a.getModDate();
            default:
                return null;
        }
    }

    /** 按筛选条件过滤（字段名与前端 COLS key 一致） */
    public List<Account> filter(List<Account> all, Map<String, String> f) {
        if (f == null || f.isEmpty()) {
            return all;
        }
        List<Account> result = new ArrayList<>();
        for (Account a : all) {
            if (matches(a, f)) {
                result.add(a);
            }
        }
        return result;
    }

    private boolean matches(Account a, Map<String, String> f) {
        return textMatch(a.getDouyinNo(), f.get("douyinNo"))
                && textMatch(a.getPhone(), f.get("phone"))
                && textMatch(a.getEmail(), f.get("email"))
                && textMatch(a.getVerifyLink(), f.get("verifyLink"))
                && textMatch(a.getPassword(), f.get("password"))
                && textMatch(a.getAccountSource(), f.get("accountSource"))
                && textMatch(a.getUser(), f.get("user"))
                && textMatch(a.getTeenPassword(), f.get("teenPassword"))
                && availMatch(a.getAvailable(), f.get("available"))
                && textMatch(a.getUnavailableReason(), f.get("unavailableReason"))
                && imgMatch(a.getUnavailableImage(), f.get("unavailableImage"))
                && textMatch(a.getInsDate(), f.get("insDate"))
                && textMatch(a.getModDate(), f.get("modDate"));
    }

    private boolean textMatch(String val, String kw) {
        if (kw == null || kw.isBlank()) {
            return true;
        }
        return val != null && val.toLowerCase().contains(kw.toLowerCase());
    }

    private boolean availMatch(String val, String kw) {
        if (kw == null || kw.isBlank()) {
            return true;
        }
        if ("_empty_".equals(kw)) {
            return val == null || val.isBlank();
        }
        return kw.equals(val);
    }

    private boolean imgMatch(String val, String kw) {
        if (kw == null || kw.isBlank()) {
            return true;
        }
        boolean has = val != null && !val.isBlank();
        if ("有".equals(kw)) {
            return has;
        }
        if ("无".equals(kw)) {
            return !has;
        }
        return true;
    }
}
