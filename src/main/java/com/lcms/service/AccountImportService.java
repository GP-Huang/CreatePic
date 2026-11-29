package com.lcms.service;

import com.lcms.model.Account;
import com.lcms.repository.AccountRepository;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DateUtil;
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
 * 账号 Excel 导入：读取「账号导入模板.xlsx」，按表头列名映射字段，跳过表头行，
 * 空行自动跳过，邮箱做 @ 校验。返回导入/跳过数量与错误信息。
 */
@Service
public class AccountImportService {

    private final AccountRepository repo;

    public AccountImportService(AccountRepository repo) {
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
            // 表头 → 字段映射（按列名识别，不依赖列顺序）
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

            // 收集所有数据行（跳过表头与完全空行）
            List<Account> dataRows = new ArrayList<>();
            List<Integer> dataRowNums = new ArrayList<>(); // 1 起算的 Excel 行号，用于提示
            int emptySkipped = 0;
            for (int r = sheet.getFirstRowNum() + 1; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null) {
                    continue;
                }
                Account a = parseRow(fmt, row, cols);
                if (isEmpty(a)) {
                    emptySkipped++;
                    continue;
                }
                dataRows.add(a);
                dataRowNums.add(r + 1);
            }

            List<List<String>> rowErrors = new ArrayList<>();
            for (int i = 0; i < dataRows.size(); i++) {
                rowErrors.add(new ArrayList<>());
            }

            // ① 逐行字段校验（一行可能有多个问题，全部指出）
            for (int i = 0; i < dataRows.size(); i++) {
                Account a = dataRows.get(i);
                int filled = requiredFilled(a);
                if (filled < 2) {
                    rowErrors.get(i).add("抖音号/手机号/邮箱号/验证码链接/密码 至少需要 2 个字段有值（当前 " + filled + " 个）");
                }
                if (!blank(a.getEmail()) && !a.getEmail().contains("@")) {
                    rowErrors.get(i).add("邮箱号必须包含 @");
                }
                if (blank(a.getAccountSource())) {
                    rowErrors.get(i).add("账号来源必须填写");
                }
            }

            // ② 唯一性校验：抖音号、邮箱号（文件内重复 + 数据库已有）
            Set<String> existingDouyin = new HashSet<>();
            Set<String> existingEmail = new HashSet<>();
            for (Account a : repo.findAll(null)) {
                if (!blank(a.getDouyinNo())) {
                    existingDouyin.add(a.getDouyinNo());
                }
                if (!blank(a.getEmail())) {
                    existingEmail.add(a.getEmail());
                }
            }
            Map<String, Integer> firstDouyin = new HashMap<>();
            Map<String, Integer> firstEmail = new HashMap<>();
            for (int i = 0; i < dataRows.size(); i++) {
                Account a = dataRows.get(i);
                String dn = a.getDouyinNo();
                if (!blank(dn)) {
                    if (existingDouyin.contains(dn)) {
                        rowErrors.get(i).add("抖音号「" + dn + "」已存在于数据库中");
                    } else if (firstDouyin.containsKey(dn)) {
                        rowErrors.get(i).add("抖音号「" + dn + "」与第 " + dataRowNums.get(firstDouyin.get(dn)) + " 行重复");
                    } else {
                        firstDouyin.put(dn, i);
                    }
                }
                String em = a.getEmail();
                if (!blank(em)) {
                    if (existingEmail.contains(em)) {
                        rowErrors.get(i).add("邮箱号「" + em + "」已存在于数据库中");
                    } else if (firstEmail.containsKey(em)) {
                        rowErrors.get(i).add("邮箱号「" + em + "」与第 " + dataRowNums.get(firstEmail.get(em)) + " 行重复");
                    } else {
                        firstEmail.put(em, i);
                    }
                }
            }

            // 汇总所有行的所有错误
            List<String> errors = new ArrayList<>();
            for (int i = 0; i < dataRows.size(); i++) {
                if (!rowErrors.get(i).isEmpty()) {
                    for (String e : rowErrors.get(i)) {
                        errors.add("第 " + dataRowNums.get(i) + " 行：" + e);
                    }
                }
            }

            // ③ 原子性：只要有任何错误，整个模板都不入库
            if (!errors.isEmpty()) {
                result.put("imported", 0);
                result.put("skipped", 0);
                result.put("errors", errors);
                return result;
            }

            // 全部通过才入库
            for (Account a : dataRows) {
                repo.insert(a);
            }
            result.put("imported", dataRows.size());
            result.put("skipped", emptySkipped);
            result.put("errors", List.of());
            return result;
        }
    }

    private static Account parseRow(DataFormatter fmt, Row row, Map<String, Integer> cols) {
        Account a = new Account();
        a.setDouyinNo(v(fmt, row, cols, "douyinNo"));
        a.setPhone(v(fmt, row, cols, "phone"));
        a.setEmail(v(fmt, row, cols, "email"));
        a.setVerifyLink(v(fmt, row, cols, "verifyLink"));
        a.setPassword(v(fmt, row, cols, "password"));
        a.setLoginMethod(v(fmt, row, cols, "loginMethod"));
        a.setUser(v(fmt, row, cols, "user"));
        a.setTeenPassword(v(fmt, row, cols, "teenPassword"));
        a.setAvailable(Account.normAvailable(v(fmt, row, cols, "available")));   // 是/否 → 1/0
        a.setUnavailableReason(v(fmt, row, cols, "unavailableReason"));
        a.setUnavailableImage(v(fmt, row, cols, "unavailableImage"));
        a.setAccountSource(v(fmt, row, cols, "accountSource"));
        return a;
    }

    /** 表头文字 → 字段名；Account_ID 列不导入，返回 null */
    private static String fieldOf(String h) {
        if (h == null) {
            return null;
        }
        String s = h.trim();
        if (s.isEmpty() || s.contains("Account") || s.equalsIgnoreCase("ID")) {
            return null;
        }
        if (s.contains("抖音")) return "douyinNo";
        if (s.contains("手机")) return "phone";
        if (s.contains("邮箱")) return "email";
        if (s.contains("验证码")) return "verifyLink";
        if (s.contains("登陆") || s.contains("登录")) return "loginMethod";
        if (s.contains("来源")) return "accountSource";
        if (s.contains("青少年")) return "teenPassword";
        if (s.contains("密码")) return "password";
        if (s.contains("使用人")) return "user";
        if (s.contains("可用")) return "available";
        if (s.contains("截图")) return "unavailableImage";
        if (s.contains("原因")) return "unavailableReason";
        return null;
    }

    private static String v(DataFormatter fmt, Row row, Map<String, Integer> cols, String field) {
        Integer i = cols.get(field);
        if (i == null) {
            return null;
        }
        Cell cell = row.getCell(i);
        String s;
        // 数值单元格按整数读取：手机号/抖音号这类长数字不丢精度、不出现科学计数法；
        // 文本单元格原样保留（含手机号前的 + 号等）
        if (cell != null && cell.getCellType() == CellType.NUMERIC && !DateUtil.isCellDateFormatted(cell)) {
            double d = cell.getNumericCellValue();
            if (d == Math.rint(d) && Math.abs(d) < 9007199254740992.0) {
                s = String.valueOf((long) d);
            } else {
                s = fmt.formatCellValue(cell);
            }
        } else {
            s = fmt.formatCellValue(cell);
        }
        if (s == null) {
            return null;
        }
        s = s.trim();
        return s.isEmpty() ? null : s;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    /** 该行所有字段是否都为空（用于跳过真正的空行） */
    private static boolean isEmpty(Account a) {
        return blank(a.getDouyinNo()) && blank(a.getPhone()) && blank(a.getEmail())
                && blank(a.getVerifyLink()) && blank(a.getPassword()) && blank(a.getLoginMethod())
                && blank(a.getUser())
                && blank(a.getTeenPassword()) && blank(a.getAvailable())
                && blank(a.getUnavailableReason()) && blank(a.getUnavailableImage())
                && blank(a.getAccountSource());
    }

    /** 关键字段中有值的数量：抖音号/手机号/邮箱号/验证码链接/密码 */
    private static int requiredFilled(Account a) {
        int n = 0;
        if (!blank(a.getDouyinNo())) n++;
        if (!blank(a.getPhone())) n++;
        if (!blank(a.getEmail())) n++;
        if (!blank(a.getVerifyLink())) n++;
        if (!blank(a.getPassword())) n++;
        return n;
    }
}
