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
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 快递入库：扫码比对 Excel 的 F 列快递单号，精确命中后
 * 在 G 列写「已入库」、H 列写单号。
 * Excel 放固定目录（data/kuaidi/），支持网页上传 / 下载。
 */
@RestController
@RequestMapping("/api/kuaidi")
public class KuaidiController {

    // 列索引（0 起）：A=0, B=1, C=2, F=5, G=6, H=7
    private static final int COL_A = 0;
    private static final int COL_B = 1;
    private static final int COL_C = 2;
    private static final int COL_F = 5;
    private static final int COL_G = 6;
    private static final int COL_H = 7;

    private static final Logger log = LogManager.getLogger(KuaidiController.class);

    private final Path xlsxFile;
    /** 记录最近一次上传的原始文件名（下载时用） */
    private final Path nameFile;

    public KuaidiController(@Value("${kuaidi.work-dir:./data/kuaidi}") String workDir,
                            @Value("${kuaidi.file:快递入库.xlsx}") String fileName) throws Exception {
        Path dir = Paths.get(workDir).toAbsolutePath().normalize();
        this.xlsxFile = dir.resolve(fileName);
        this.nameFile = dir.resolve(".upload-name");
        Files.createDirectories(dir);
        log.info("快递入库模块初始化，Excel 文件：{}", this.xlsxFile.toAbsolutePath());
    }

    /** 页面数据：文件状态 + 全部行 */
    @GetMapping("/data")
    public synchronized Map<String, Object> data() throws Exception {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("file", currentFileName());
        m.put("exists", Files.exists(xlsxFile));
        List<Map<String, Object>> rows = new ArrayList<>();
        int total = 0, done = 0;
        if (Files.exists(xlsxFile)) {
            try (InputStream in = Files.newInputStream(xlsxFile);
                 Workbook wb = WorkbookFactory.create(in)) {
                Sheet sheet = wb.getSheetAt(0);
                for (int r = sheet.getFirstRowNum(); r <= sheet.getLastRowNum(); r++) {
                    Row row = sheet.getRow(r);
                    if (row == null) {
                        continue;
                    }
                    String f = cellString(row.getCell(COL_F));
                    String h = cellString(row.getCell(COL_H));
                    if (f.isEmpty() && h.isEmpty()) {
                        continue;
                    }
                    String g = cellString(row.getCell(COL_G));
                    boolean isDone = g.contains("已取件");
                    boolean isPartial = g.contains("部分取件");
                    boolean unmatched = f.isEmpty();
                    if (!unmatched) {
                        total++;
                        if (isDone) {
                            done++;
                        }
                    }
                    Map<String, Object> rm = new LinkedHashMap<>();
                    rm.put("row", r + 1);
                    rm.put("f", f);
                    rm.put("g", g);
                    rm.put("h", h);
                    rm.put("done", isDone);
                    rm.put("partial", isPartial);
                    rm.put("unmatched", unmatched);
                    rows.add(rm);
                }
            }
        }
        m.put("total", total);
        m.put("done", done);
        m.put("rows", rows);
        return m;
    }

    /** 扫码入库：F 列单个单号 → H 覆盖、G 写「已取件」；多个单号（换行分隔）→ H 追加、G 按完成度标记 */
    @PostMapping("/scan")
    public synchronized Map<String, Object> scan(@RequestBody Map<String, String> body) throws Exception {
        String code = body == null ? null : body.get("code");
        Map<String, Object> m = new LinkedHashMap<>();
        if (code == null || (code = code.trim()).isEmpty()) {
            m.put("ok", false);
            m.put("message", "扫码内容为空");
            return m;
        }
        if (!Files.exists(xlsxFile)) {
            m.put("ok", false);
            m.put("message", "Excel 文件不存在，请先上传");
            return m;
        }
        byte[] bytes = Files.readAllBytes(xlsxFile);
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
                    log.warn("扫码未匹配且已存在（不重复追加）：code={}", code);
                    m.put("ok", true);
                    m.put("code", code);
                    m.put("duplicate", true);
                    m.put("message", "该单号已记录过（未找到）：" + code);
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
                try (OutputStream out = Files.newOutputStream(xlsxFile)) {
                    wb.write(out);
                }
                log.warn("扫码未匹配：code={} 已追加到 H{}", code, appendRow + 1);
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
            List<String> hList = splitCodes(cellString(hit.getCell(COL_H)));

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

            try (OutputStream out = Files.newOutputStream(xlsxFile)) {
                wb.write(out);
            }

            log.info("扫码命中：code={} 第{}行 进度={}/{} 重复={}", code, rowNo, scanned, total, already);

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

    /** 上传 Excel（覆盖固定文件） */
    @PostMapping("/upload")
    public synchronized Map<String, Object> upload(@RequestParam("file") MultipartFile file) throws Exception {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("文件为空");
        }
        String original = file.getOriginalFilename();
        String base = (original == null || original.trim().isEmpty())
                ? xlsxFile.getFileName().toString()
                : Paths.get(original).getFileName().toString();
        String lower = base.toLowerCase();
        if (!(lower.endsWith(".xlsx") || lower.endsWith(".xls"))) {
            throw new IllegalArgumentException("只支持 .xlsx / .xls 文件");
        }
        try (InputStream in = file.getInputStream()) {
            Files.copy(in, xlsxFile, StandardCopyOption.REPLACE_EXISTING);
        }
        Files.write(nameFile, base.getBytes(StandardCharsets.UTF_8));
        log.info("上传 Excel：{}", base);
        return data();
    }

    /** 下载当前 Excel */
    @GetMapping("/download")
    public ResponseEntity<Resource> download() throws Exception {
        if (!Files.exists(xlsxFile)) {
            return ResponseEntity.notFound().build();
        }
        log.info("下载 Excel：{}", currentFileName());
        ContentDisposition cd = ContentDisposition.attachment()
                .filename(currentFileName(), StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .header(HttpHeaders.CONTENT_DISPOSITION, cd.toString())
                .body(new FileSystemResource(xlsxFile));
    }

    /** 把单元格值按换行拆成多个单号（去空白、去空行） */
    private List<String> splitCodes(String s) {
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

    /** 找 H 列末尾第一个可追加的空行：从 H 列最后一个有值的行之后，找 A/B/C/H 全空的行 */
    private int findEmptyAppendRow(Sheet sheet) {
        int firstRow = sheet.getFirstRowNum();
        int lastHRow = firstRow - 1;
        for (int r = firstRow; r <= sheet.getLastRowNum(); r++) {
            Row row = sheet.getRow(r);
            if (row != null && !cellString(row.getCell(COL_H)).isEmpty()) {
                lastHRow = r;
            }
        }
        int start = Math.max(firstRow, lastHRow + 1);
        int limit = Math.max(sheet.getLastRowNum(), lastHRow) + 101;
        for (int r = start; r <= limit; r++) {
            Row row = sheet.getRow(r);
            boolean aBlank = row == null || cellString(row.getCell(COL_A)).isEmpty();
            boolean bBlank = row == null || cellString(row.getCell(COL_B)).isEmpty();
            boolean cBlank = row == null || cellString(row.getCell(COL_C)).isEmpty();
            boolean hBlank = row == null || cellString(row.getCell(COL_H)).isEmpty();
            if (aBlank && bBlank && cBlank && hBlank) {
                return r;
            }
        }
        return Math.max(lastHRow + 1, firstRow);
    }

    /** 返回下载/展示用的文件名：优先用最近一次上传的原始文件名，否则用配置文件名 */
    private String currentFileName() {
        try {
            if (Files.exists(nameFile)) {
                String s = new String(Files.readAllBytes(nameFile), StandardCharsets.UTF_8).trim();
                if (!s.isEmpty()) {
                    return s;
                }
            }
        } catch (Exception ignored) {
        }
        return xlsxFile.getFileName().toString();
    }

    /** 单元格 → 文本：数字转整数、去掉首尾空格，保证与扫码值精确比对 */
    private String cellString(Cell cell) {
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
}
