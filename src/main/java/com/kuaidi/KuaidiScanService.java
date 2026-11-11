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
 * 快递扫码入库核心逻辑：扫码值匹配 Excel 的 F 列单号，
 * 命中后在 G 列写状态、H 列写扫码值；未命中则追加到 H 列末尾空行。
 */
@Component
public class KuaidiScanService {

    private static final Logger log = LogManager.getLogger(KuaidiScanService.class);

    // 列索引（0 起）：A=0, B=1, C=2, F=5, G=6, H=7
    public static final int COL_A = 0;
    public static final int COL_B = 1;
    public static final int COL_C = 2;
    public static final int COL_F = 5;
    public static final int COL_G = 6;
    public static final int COL_H = 7;

    /** 扫码入库：F 列单个单号 → H 覆盖、G 写「已取件」；多个单号（换行分隔）→ H 追加、G 按完成度标记 */
    public synchronized Map<String, Object> scan(Path xlsx, Map<String, String> body, String room) throws Exception {
        String code = body == null ? null : body.get("code");
        Map<String, Object> m = new LinkedHashMap<>();
        if (code == null || (code = code.trim()).isEmpty()) {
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
                String f = cellString(row.getCell(COL_F));
                if (f.isEmpty()) {
                    continue;
                }
                // F 列按换行拆成多个单号，扫码值命中其中任意一个即匹配
                if (splitCodes(f).contains(code)) {
                    hit = row;
                    hitF = f;
                    break;
                }
            }
            if (hit == null) {
                // 未找到：先查重（该单号是否已在 H 列的“未找到记录行”里）
                boolean exists = false;
                for (int r = sheet.getFirstRowNum(); r <= sheet.getLastRowNum(); r++) {
                    Row row = sheet.getRow(r);
                    if (row == null || !cellString(row.getCell(COL_F)).isEmpty()) {
                        continue;
                    }
                    if (splitCodes(cellString(row.getCell(COL_H))).contains(code)) {
                        exists = true;
                        break;
                    }
                }
                if (exists) {
                    log.warn("{}扫码未匹配且已存在（不重复追加）：code={}", r(room), code);
                    m.put("ok", true);
                    m.put("code", code);
                    m.put("duplicate", true);
                    m.put("message", "该单号已记录过（未找到）：" + code);
                    return m;
                }
                // record=false：只探测匹配结果，不写库（页面据此弹窗让用户选是否记录）
                boolean record = body == null || !"false".equalsIgnoreCase(String.valueOf(body.get("record")));
                if (!record) {
                    log.info("{}扫码未匹配（待确认是否记录）：code={}", r(room), code);
                    m.put("ok", true);
                    m.put("code", code);
                    m.put("unmatched", true);
                    m.put("needConfirm", true);
                    m.put("message", "未找到匹配单号：" + code);
                    return m;
                }
                // 追加到 H 列末尾第一个 A/B/C/H 全空的行
                int appendRow = findEmptyAppendRow(sheet);
                Row newRow = sheet.getRow(appendRow);
                if (newRow == null) {
                    newRow = sheet.createRow(appendRow);
                }
                Cell hCell = newRow.getCell(COL_H);
                if (hCell == null) {
                    hCell = newRow.createCell(COL_H);
                }
                hCell.setCellValue(code);
                try (OutputStream out = Files.newOutputStream(xlsx)) {
                    wb.write(out);
                }
                log.warn("{}扫码未匹配：code={} 已追加到 H{}", r(room), code, appendRow + 1);
                m.put("ok", true);
                m.put("code", code);
                m.put("row", appendRow + 1);
                m.put("appended", true);
                m.put("message", "未找到匹配单号，已记录到 H" + (appendRow + 1) + "：" + code);
                return m;
            }
            int rowNo = hit.getRowNum() + 1;
            List<String> fList = splitCodes(hitF);
            int total = fList.size();

            String oldG = cellString(hit.getCell(COL_G));
            String oldH = cellString(hit.getCell(COL_H));
            List<String> hList = splitCodes(oldH);

            Cell g = hit.getCell(COL_G);
            if (g == null) {
                g = hit.createCell(COL_G);
            }
            Cell h = hit.getCell(COL_H);
            if (h == null) {
                h = hit.createCell(COL_H);
            }

            boolean already;
            int scanned;
            if (total <= 1) {
                // 单个单号：H 直接覆盖，G 固定「已取件」
                already = oldG.contains("已取件") || hList.contains(code);
                h.setCellValue(code);
                g.setCellValue("已取件");
                scanned = 1;
            } else {
                // 多个单号：H 追加去重（保留原内容），计数只统计 F 里已扫到的单号
                already = hList.contains(code);
                if (!already) {
                    hList.add(code);
                }
                h.setCellValue(String.join("\n", hList));
                scanned = 0;
                for (String fc : fList) {
                    if (hList.contains(fc)) {
                        scanned++;
                    }
                }
                g.setCellValue(scanned >= total ? "已取件" : "部分取件");
            }

            try (OutputStream out = Files.newOutputStream(xlsx)) {
                wb.write(out);
            }

            log.info("{}扫码写表：code={} 第{}行 G[{}→{}] H[{}→{}] 进度={}/{} 重复={}",
                    r(room), code, rowNo, oldG, g.getStringCellValue(), oldH, h.getStringCellValue(),
                    scanned, total, already);

            m.put("ok", true);
            m.put("code", code);
            m.put("row", rowNo);
            m.put("f", hitF);
            m.put("scanned", scanned);
            m.put("total", total);
            m.put("duplicate", already);
            if (already) {
                m.put("message", "第 " + rowNo + " 行该单号已取件过（重复扫码）");
            } else if (total <= 1) {
                m.put("message", "第 " + rowNo + " 行取件成功：" + code);
            } else if (scanned >= total) {
                m.put("message", "第 " + rowNo + " 行取件成功，已全部取件（" + scanned + "/" + total + "）：" + code);
            } else {
                m.put("message", "第 " + rowNo + " 行取件成功（" + scanned + "/" + total + "）：" + code);
            }
        }
        return m;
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

    /** 找可追加的空行：从最后一个有内容的行之后，找连续 4 行 A/B/C/F/G/H 全空的起点，写入该行 H 列 */
    private int findEmptyAppendRow(Sheet sheet) {
        int firstRow = sheet.getFirstRowNum();
        int lastRow = sheet.getLastRowNum();
        if (lastRow < firstRow) {
            return 0; // 空表兜底
        }

        // 1. 从下往上找最后一个有内容的行（A/B/C/F/G/H 任一非空）
        int lastDataRow = firstRow - 1;
        for (int r = lastRow; r >= firstRow; r--) {
            if (!isEmptyRow(sheet, r)) {
                lastDataRow = r;
                break;
            }
        }

        // 2. 从其后开始，找连续 4 行全空的起点（避免把分隔用的单个空行当成落点）
        int start = Math.max(firstRow, lastDataRow + 1);
        int limit = Math.max(lastRow, lastDataRow) + 200;
        for (int r = start; r <= limit; r++) {
            if (isEmptyRow(sheet, r)
                    && isEmptyRow(sheet, r + 1)
                    && isEmptyRow(sheet, r + 2)
                    && isEmptyRow(sheet, r + 3)) {
                return r;
            }
        }
        return start;
    }

    /** 某行是否 A/B/C/F/G/H 全空；先判断 H 快速失败 */
    private boolean isEmptyRow(Sheet sheet, int r) {
        Row row = sheet.getRow(r);
        if (row == null) {
            return true;
        }
        if (!cellString(row.getCell(COL_H)).isEmpty()) {
            return false;
        }
        if (!cellString(row.getCell(COL_F)).isEmpty()) {
            return false;
        }
        if (!cellString(row.getCell(COL_G)).isEmpty()) {
            return false;
        }
        if (!cellString(row.getCell(COL_A)).isEmpty()) {
            return false;
        }
        if (!cellString(row.getCell(COL_B)).isEmpty()) {
            return false;
        }
        if (!cellString(row.getCell(COL_C)).isEmpty()) {
            return false;
        }
        return true;
    }

    /** 房间号 → 日志前缀；非房间返回空串 */
    private String r(String room) {
        return room == null ? "" : "[房间 " + room + "] ";
    }
}
