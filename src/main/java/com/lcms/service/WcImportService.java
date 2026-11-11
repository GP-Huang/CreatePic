package com.lcms.service;

import com.lcms.model.WcAccount;
import com.lcms.repository.WcAccountRepository;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * WC 账号 Excel 导入：按表头识别字段，校验后原子入库。
 * 模板列：微信号 / 微信密码 / A16缓存密钥 / 手机号 / 验证码 / 使用方式。
 */
@Service
public class WcImportService {

    private final WcAccountRepository repo;

    public WcImportService(WcAccountRepository repo) {
        this.repo = repo;
    }

    public Map<String, Object> importExcel(InputStream in) throws Exception {
        Map<String, Object> result = new LinkedHashMap<>();
        try (Workbook wb = WorkbookFactory.create(in)) {
            Sheet sheet = wb.getSheetAt(0);
            if (sheet == null || sheet.getLastRowNum() < 0) {
                result.put("imported", 0);
                result.put("skipped", 0);
                result.put("errors", List.of("表格为空"));
                return result;
            }

            DataFormatter fmt = new DataFormatter();
            Map<String, Integer> cols = new HashMap<>();
            Row header = sheet.getRow(sheet.getFirstRowNum());
            if (header != null) {
                for (Cell c : header) {
                    String field = fieldOf(fmt.formatCellValue(c));
                    if (field != null) {
                        cols.put(field, c.getColumnIndex());
                    }
                }
            }

            List<WcAccount> rows = new ArrayList<>();
            List<Integer> rowNums = new ArrayList<>();
            int skipped = 0;

            if (cols.isEmpty()) {
                result.put("imported", 0);
                result.put("skipped", 0);
                result.put("errors", List.of("未识别到表头，请使用模板列名（微信号 / 微信密码 / A16缓存密钥 / 手机号 / 验证码 / 使用方式 / 微信来源）"));
                return result;
            }

            for (int r = sheet.getFirstRowNum() + 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null) {
                    continue;
                }
                WcAccount a = parseRow(fmt, row, cols);
                if (isEmpty(a)) {
                    skipped++;
                    continue;
                }
                rows.add(a);
                rowNums.add(r + 1);
            }

            Set<String> existing = new HashSet<>();
            for (WcAccount a : repo.findAll()) {
                if (!blank(a.getWechatNo())) {
                    existing.add(a.getWechatNo().trim());
                }
            }

            Map<String, Integer> first = new HashMap<>();
            List<String> errors = new ArrayList<>();
            for (int i = 0; i < rows.size(); i++) {
                WcAccount a = rows.get(i);
                List<String> rowErrors = new ArrayList<>();
                int filled = 0;
                for (String v : new String[]{a.getWechatNo(), a.getWechatPassword(), a.getA16Key(),
                        a.getPhone(), a.getVerifyCode()}) {
                    if (!blank(v)) {
                        filled++;
                    }
                }
                if (filled < 2) {
                    rowErrors.add("微信号/微信密码/A16缓存密钥/手机号/验证码 至少需要 2 个字段有值（当前 " + filled + " 个）");
                }
                String no = a.getWechatNo();
                if (blank(no)) {
                    rowErrors.add("微信号必须填写");
                } else {
                    no = no.trim();
                    if (existing.contains(no)) {
                        rowErrors.add("微信号「" + no + "」已存在于数据库中");
                    } else if (first.containsKey(no)) {
                        rowErrors.add("微信号「" + no + "」与第 " + rowNums.get(first.get(no)) + " 行重复");
                    } else {
                        first.put(no, i);
                    }
                }
                for (String e : rowErrors) {
                    errors.add("第 " + rowNums.get(i) + " 行：" + e);
                }
            }

            if (!errors.isEmpty()) {
                result.put("imported", 0);
                result.put("skipped", skipped);
                result.put("errors", errors);
                return result;
            }

            for (WcAccount a : rows) {
                repo.insert(a);
            }
            result.put("imported", rows.size());
            result.put("skipped", skipped);
            result.put("errors", List.of());
            return result;
        }
    }

    private static WcAccount parseRow(DataFormatter fmt, Row row, Map<String, Integer> cols) {
        WcAccount a = new WcAccount();
        a.setWechatNo(v(fmt, row, cols, "wechatNo"));
        a.setWechatPassword(v(fmt, row, cols, "wechatPassword"));
        a.setA16Key(v(fmt, row, cols, "a16Key"));
        a.setPhone(v(fmt, row, cols, "phone"));
        a.setVerifyCode(v(fmt, row, cols, "verifyCode"));
        a.setUseMethod(v(fmt, row, cols, "useMethod"));
        a.setWechatSource(v(fmt, row, cols, "wechatSource"));
        return a;
    }

    /** 表头 → 字段名；识别不了的列忽略。 */
    private static String fieldOf(String h) {
        if (h == null) {
            return null;
        }
        String s = h.trim();
        if (s.isEmpty()) {
            return null;
        }
        if (s.contains("A16") || s.contains("密钥")) return "a16Key";
        if (s.contains("来源")) return "wechatSource";
        if (s.contains("微信") && s.contains("密码")) return "wechatPassword";
        if (s.contains("微信")) return "wechatNo";
        if (s.contains("手机")) return "phone";
        if (s.contains("验证码")) return "verifyCode";
        if (s.contains("使用方式")) return "useMethod";
        if (s.contains("密码")) return "wechatPassword";
        return null;
    }

    private static String v(DataFormatter fmt, Row row, Map<String, Integer> cols, String field) {
        Integer i = cols.get(field);
        if (i == null) {
            return null;
        }
        String s = fmt.formatCellValue(row.getCell(i));
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static boolean isEmpty(WcAccount a) {
        return blank(a.getWechatNo()) && blank(a.getWechatPassword()) && blank(a.getA16Key())
                && blank(a.getPhone()) && blank(a.getVerifyCode()) && blank(a.getUseMethod());
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
