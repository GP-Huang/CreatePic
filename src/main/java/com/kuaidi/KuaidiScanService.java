package com.kuaidi;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 快递扫码入库核心逻辑：扫码值匹配「快递单号列」（列由 {@link KuaidiColumnConfig} 决定，默认自动识别）；
 * 命中后确保单号列 <b>右侧</b>有一列「取件状态」，写「已取件 / 部分取件」。
 * 不再有独立的「状态列 / 扫码值列」：状态列在第一次命中时才插入，未命中不写文件。
 */
@Component
public class KuaidiScanService {

    private static final Logger log = LogManager.getLogger(KuaidiScanService.class);

    /** 取件状态列的表头文字 */
    public static final String STATUS_HEADER = "取件状态";

    // 兼容老表：默认单号列 F=5
    public static final int COL_A = 0;
    public static final int COL_B = 1;
    public static final int COL_C = 2;
    public static final int COL_F = 5;
    public static final int COL_G = 6;
    public static final int COL_H = 7;

    /** 扫码入库（默认列：老表 F/G/H）；带列配置的重载见 {@link #scan(Path, Map, String, KuaidiColumnConfig)} */
    public synchronized Map<String, Object> scan(Path xlsx, Map<String, String> body, String room) throws Exception {
        return scan(xlsx, body, room, null);
    }

    /**
     * 扫码入库。
     *
     * @param cfg 列映射（null / 非法 → 退回老表 F/G/H）
     */
    public synchronized Map<String, Object> scan(Path xlsx, Map<String, String> body, String room,
                                                 KuaidiColumnConfig cfg) throws Exception {
        if (cfg == null || !cfg.valid()) {
            cfg = KuaidiColumnConfig.legacy();
        }
        final int cCode = cfg.codeCol;
        final int headerRow = cfg.headerRow;
        final boolean loose = cfg.looseMatch;

        String raw = body == null ? null : body.get("code");
        String code = normalize(raw);
        Map<String, Object> m = new LinkedHashMap<>();
        if (code.isEmpty()) {
            m.put("ok", false);
            m.put("message", "扫码内容为空");
            return m;
        }
        log.info("{}收到扫码：code={}", r(room), code);
        if (!Files.exists(xlsx)) {
            m.put("ok", false);
            m.put("message", "Excel 文件不存在，请先上传");
            return m;
        }
        byte[] bytes = Files.readAllBytes(xlsx);
        try (InputStream in = new ByteArrayInputStream(bytes);
             Workbook wb = WorkbookFactory.create(in)) {
            Sheet sheet = wb.getSheetAt(0);
            Row hit = null;
            String hitF = null;
            for (int r = sheet.getFirstRowNum(); r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null) {
                    continue;
                }
                String f = cellString(row.getCell(cCode));
                if (f.isEmpty()) {
                    continue;
                }
                // 单号列可按换行拆成多个单号，扫码值命中其中任意一个即匹配
                if (containsCode(splitCodes(f), code, loose)) {
                    hit = row;
                    hitF = f;
                    break;
                }
            }
            if (hit == null) {
                // 未匹配：不写文件（现在没有独立的「扫码值列」可记录了）
                log.info("{}扫码未匹配：code={}", r(room), code);
                m.put("ok", true);
                m.put("code", code);
                m.put("unmatched", true);
                m.put("message", "未找到匹配单号：" + code + "（表里没有这条，请核对）");
                return m;
            }
            int rowNo = hit.getRowNum() + 1;
            List<String> fList = splitCodes(hitF);
            int total = Math.max(1, fList.size());

            // 取件状态列：单号列右侧；第一次命中时才插入，之后复用
            int cStatus = ensureStatusColumn(sheet, cCode, headerRow);
            if (cStatus < 0) {
                m.put("ok", false);
                m.put("code", code);
                m.put("message", "无法在单号列右侧插入「" + STATUS_HEADER + "」列（.xls 请另存为 .xlsx 再上传）");
                return m;
            }
            String oldSt = cellString(hit.getCell(cStatus));
            List<String> done = parseScanned(oldSt);
            boolean already = total <= 1 ? oldSt.startsWith("已取件") : containsCode(done, code, loose);
            if (!already) {
                done.add(code);
            }
            int scanned = 0;
            for (String fc : fList) {
                if (containsCode(done, normalize(fc), loose)) {
                    scanned++;
                }
            }
            if (total <= 1) {
                scanned = 1;
            }
            String newSt = scanned >= total ? "已取件"
                    : "部分取件 " + scanned + "/" + total + " (" + String.join(",", done) + ")";
            Cell st = hit.getCell(cStatus);
            if (st == null) {
                st = hit.createCell(cStatus);
            }
            st.setCellValue(newSt);

            try (OutputStream out = Files.newOutputStream(xlsx)) {
                wb.write(out);
            }

            log.info("{}扫码写表：code={} 第{}行 {}[{}→{}] 进度={}/{} 重复={}",
                    r(room), code, rowNo, colName(cStatus), oldSt, newSt, scanned, total, already);

            m.put("ok", true);
            m.put("code", code);
            m.put("row", rowNo);
            m.put("f", hitF);
            m.put("status", newSt);
            m.put("statusCol", colName(cStatus));
            m.put("scanned", scanned);
            m.put("total", total);
            m.put("duplicate", already);
            if (already) {
                m.put("message", "第 " + rowNo + " 行该单号已取件过（重复扫码）");
            } else if (scanned >= total) {
                m.put("message", "第 " + rowNo + " 行取件成功：" + code);
            } else {
                m.put("message", "第 " + rowNo + " 行已扫 " + scanned + "/" + total + "（部分取件）：" + code);
            }
        }
        return m;
    }

    /**
     * 手动修改某一行的「取件状态」（页面点状态格 → 选 已取件 / 未取件）。
     * 状态列不存在时会自动插入（同扫码逻辑），所以从没扫过的表也能手动标。
     *
     * @param rowNo Excel 行号（1 基，与页面显示一致）
     * @param value 「已取件」/「未取件」（=清空）/ 其他以「已取件/部分取件」开头的文本
     */
    public synchronized Map<String, Object> setStatus(Path xlsx, String room, int rowNo, String value,
                                                     KuaidiColumnConfig cfg) throws Exception {
        if (cfg == null || !cfg.valid()) {
            cfg = KuaidiColumnConfig.legacy();
        }
        Map<String, Object> m = new LinkedHashMap<>();
        if (!Files.exists(xlsx)) {
            m.put("ok", false);
            m.put("message", "Excel 文件不存在，请先上传");
            return m;
        }
        String v = value == null ? "" : value.trim();
        if ("未取件".equals(v)) {
            v = "";
        }
        if (!v.isEmpty() && !v.startsWith("已取件") && !v.startsWith("部分取件")) {
            m.put("ok", false);
            m.put("message", "状态只能是「已取件」或「未取件」");
            return m;
        }
        try (InputStream in = Files.newInputStream(xlsx);
             Workbook wb = WorkbookFactory.create(in)) {
            Sheet sheet = wb.getSheetAt(0);
            int r = rowNo - 1;
            if (r < 0 || r > sheet.getLastRowNum()) {
                m.put("ok", false);
                m.put("message", "第 " + rowNo + " 行不存在");
                return m;
            }
            int cStatus = ensureStatusColumn(sheet, cfg.codeCol, cfg.headerRow);
            if (cStatus < 0) {
                m.put("ok", false);
                m.put("message", "无法在单号列右侧插入「" + STATUS_HEADER + "」列（.xls 请另存为 .xlsx）");
                return m;
            }
            Row row = sheet.getRow(r);
            if (row == null) {
                row = sheet.createRow(r);
            }
            Cell c = row.getCell(cStatus);
            if (c == null) {
                c = row.createCell(cStatus);
            }
            c.setCellValue(v);
            try (OutputStream out = Files.newOutputStream(xlsx)) {
                wb.write(out);
            }
            log.info("{}手动改取件状态：第{}行 {}「{}」", r(room), rowNo, colName(cStatus), v);
            m.put("ok", true);
            m.put("row", rowNo);
            m.put("status", v);
            m.put("message", v.isEmpty()
                    ? ("第 " + rowNo + " 行已标记为未取件")
                    : ("第 " + rowNo + " 行已标记为「" + v + "」"));
        }
        return m;
    }

    /**
     * 批量写单元格（页面「编辑模式」保存用）。
     *
     * @param cells 每项 {@code {row: Excel 行号(1 基), col: 列(0 基), value: 文本}}
     */
    public synchronized Map<String, Object> setCells(Path xlsx, String room, List<Map<String, Object>> cells) throws Exception {
        Map<String, Object> m = new LinkedHashMap<>();
        if (xlsx == null || !Files.exists(xlsx)) {
            m.put("ok", false);
            m.put("message", "Excel 文件不存在，请先上传");
            return m;
        }
        if (cells == null || cells.isEmpty()) {
            m.put("ok", false);
            m.put("message", "没有要保存的修改");
            return m;
        }
        int n = 0;
        try (InputStream in = Files.newInputStream(xlsx);
             Workbook wb = WorkbookFactory.create(in)) {
            Sheet sheet = wb.getSheetAt(0);
            for (Map<String, Object> item : cells) {
                if (item == null) {
                    continue;
                }
                int rowNo = toInt(item.get("row"), -1);
                int col = toInt(item.get("col"), -1);
                if (rowNo <= 0 || col < 0) {
                    continue;
                }
                String val = item.get("value") == null ? "" : String.valueOf(item.get("value")).trim();
                Row row = sheet.getRow(rowNo - 1);
                if (row == null) {
                    row = sheet.createRow(rowNo - 1);
                }
                Cell c = row.getCell(col);
                if (c == null) {
                    c = row.createCell(col);
                }
                if (val.isEmpty()) {
                    c.setBlank();
                } else if (isPlainNumber(val)) {
                    c.setCellValue(Double.parseDouble(val));
                } else {
                    c.setCellValue(val);
                }
                n++;
            }
            try (OutputStream out = Files.newOutputStream(xlsx)) {
                wb.write(out);
            }
        }
        log.info("{}批量写单元格：{} 个", r(room), n);
        m.put("ok", true);
        m.put("updated", n);
        m.put("mtime", Files.getLastModifiedTime(xlsx).toMillis());
        m.put("message", "已保存 " + n + " 处修改");
        return m;
    }

    /** 纯数字且不太长（≤15 位，超过按文本存，避免被 Excel 截断精度） */
    private static boolean isPlainNumber(String v) {
        if (v == null || v.isEmpty() || v.length() > 15) {
            return false;
        }
        return v.matches("-?\\d+(\\.\\d+)?");
    }

    private static int toInt(Object o, int def) {
        if (o == null) {
            return def;
        }
        try {
            return (int) Math.round(Double.parseDouble(String.valueOf(o)));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    /** 列号（0 起）→ Excel 列名：0→A、5→F、26→AA */
    public static String colName(int c) {
        if (c < 0) {
            return "?";
        }
        StringBuilder sb = new StringBuilder();
        int n = c;
        while (true) {
            sb.insert(0, (char) ('A' + n % 26));
            n = n / 26 - 1;
            if (n < 0) {
                break;
            }
        }
        return sb.toString();
    }

    /** 归一化扫码值 / 单号：全角→半角、去空白、转大写（不改数字，只用于比较） */
    public static String normalize(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == 0x3000 || Character.isWhitespace(c)) {
                continue;
            }
            if (c > 0xFF00 && c <= 0xFF5E) {   // 全角字符 → 半角
                c = (char) (c - 0xFEE0);
            }
            sb.append(Character.toUpperCase(c));
        }
        return sb.toString();
    }

    private static String digitsOf(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /**
     * 单号列里任意一项是否与扫码值匹配。
     * 严格：归一化后完全相等；宽松（cfg.looseMatch）：只比 ≥10 位的数字串。
     */
    private static boolean containsCode(List<String> list, String code, boolean loose) {
        String target = normalize(code);
        if (target.isEmpty()) {
            return false;
        }
        for (String it : list) {
            String v = normalize(it);
            if (v.equals(target)) {
                return true;
            }
            if (loose) {
                String a = digitsOf(v);
                String b = digitsOf(target);
                if (a.length() >= 10 && a.equals(b)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 单元格 → 文本：数字转整数、去掉首尾空格，保证与扫码值精确比对 */
    public static String cellString(Cell cell) {
        if (cell == null) {
            return "";
        }
        switch (cell.getCellType()) {
            case STRING:
                return cell.getStringCellValue().trim();
            case NUMERIC:
                if (DateUtil.isCellDateFormatted(cell)) {
                    return cell.getLocalDateTimeCellValue().toString();
                }
                double v = cell.getNumericCellValue();
                if (v == Math.floor(v) && !Double.isInfinite(v)) {
                    return String.valueOf((long) v);
                }
                return String.valueOf(v);
            case BOOLEAN:
                return String.valueOf(cell.getBooleanCellValue());
            case FORMULA:
                try {
                    CellType t = cell.getCachedFormulaResultType();
                    if (t == CellType.STRING) {
                        return cell.getStringCellValue().trim();
                    }
                    if (t == CellType.NUMERIC) {
                        double fv = cell.getNumericCellValue();
                        if (fv == Math.floor(fv) && !Double.isInfinite(fv)) {
                            return String.valueOf((long) fv);
                        }
                        return String.valueOf(fv);
                    }
                    return "";
                } catch (Exception e) {
                    return "";
                }
            default:
                return "";
        }
    }

    /** 把单元格值按换行拆成多个单号（去空白、去空行） */
    public static List<String> splitCodes(String s) {
        List<String> list = new ArrayList<>();
        if (s == null || s.isEmpty()) {
            return list;
        }
        for (String part : s.split("\\r?\\n")) {
            String p = part.trim();
            if (!p.isEmpty()) {
                list.add(p);
            }
        }
        return list;
    }

    /**
     * 确保「取件状态」列存在：单号列右侧那一列，表头已是「取件状态 / 状态」就直接复用；
     * 否则在单号列右侧插入一列并写表头（.xls 不支持插列，右侧整列为空时才用）。
     *
     * @return 状态列索引；无法创建返回 -1
     */
    private int ensureStatusColumn(Sheet sheet, int codeCol, int headerRow) {
        int cand = codeCol + 1;
        Row hr = headerRow >= 0 ? sheet.getRow(headerRow) : null;
        String h = cellString(hr == null ? null : hr.getCell(cand));
        if (h.contains(STATUS_HEADER) || h.equals("状态")) {
            return cand;   // 已经是状态列（含老表的「状态」列）
        }
        if (sheet instanceof XSSFSheet) {
            int last = 0;
            for (int r = sheet.getFirstRowNum(); r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row != null && row.getLastCellNum() > last) {
                    last = row.getLastCellNum();
                }
            }
            ((XSSFSheet) sheet).shiftColumns(cand, Math.max(last, cand), 1);
        } else if (!isColumnEmpty(sheet, cand)) {
            return -1;
        }
        if (hr == null) {
            hr = sheet.createRow(headerRow >= 0 ? headerRow : 0);
        }
        Cell hc = hr.getCell(cand);
        if (hc == null) {
            hc = hr.createCell(cand);
        }
        hc.setCellValue(STATUS_HEADER);
        log.info("单号列 {} 右侧已插入「{}」列（{}）", colName(codeCol), STATUS_HEADER, colName(cand));
        return cand;
    }

    /** 某列是否整列为空 */
    private static boolean isColumnEmpty(Sheet sheet, int col) {
        for (int r = sheet.getFirstRowNum(); r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            if (row != null && !cellString(row.getCell(col)).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    /** 从状态文本里取出已扫单号：`部分取件 1/2 (SF123,SF124)` → [SF123, SF124] */
    private static List<String> parseScanned(String st) {
        List<String> out = new ArrayList<>();
        if (st == null || st.isEmpty()) {
            return out;
        }
        int i = st.indexOf('(');
        int j = st.lastIndexOf(')');
        if (i < 0 || j <= i) {
            return out;
        }
        for (String s : st.substring(i + 1, j).split("[,，;；\\s]+")) {
            if (!s.isEmpty()) {
                out.add(s);
            }
        }
        return out;
    }

    /** 房间号 → 日志前缀；非房间返回空串 */
    private String r(String room) {
        return room == null ? "" : "[房间 " + room + "] ";
    }
}
