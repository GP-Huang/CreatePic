package com.kuaidi;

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

    // 列索引（0 起）：F=5, G=6, H=7
    private static final int COL_F = 5;
    private static final int COL_G = 6;
    private static final int COL_H = 7;

    private final Path xlsxFile;

    public KuaidiController(@Value("${kuaidi.work-dir:./data/kuaidi}") String workDir,
                            @Value("${kuaidi.file:快递入库.xlsx}") String fileName) throws Exception {
        Path dir = Paths.get(workDir).toAbsolutePath().normalize();
        this.xlsxFile = dir.resolve(fileName);
        Files.createDirectories(dir);
    }

    /** 页面数据：文件状态 + 全部行 */
    @GetMapping("/data")
    public synchronized Map<String, Object> data() throws Exception {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("file", xlsxFile.getFileName().toString());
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
                    if (f.isEmpty()) {
                        continue;
                    }
                    total++;
                    String g = cellString(row.getCell(COL_G));
                    String h = cellString(row.getCell(COL_H));
                    boolean isDone = g.contains("已取件");
                    if (isDone) {
                        done++;
                    }
                    Map<String, Object> rm = new LinkedHashMap<>();
                    rm.put("row", r + 1);
                    rm.put("f", f);
                    rm.put("g", g);
                    rm.put("h", h);
                    rm.put("done", isDone);
                    rows.add(rm);
                }
            }
        }
        m.put("total", total);
        m.put("done", done);
        m.put("rows", rows);
        return m;
    }

    /** 扫码入库 */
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
            boolean already = false;
            for (int r = sheet.getFirstRowNum(); r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null) {
                    continue;
                }
                String f = cellString(row.getCell(COL_F));
                if (f.isEmpty()) {
                    continue;
                }
                if (f.equals(code)) {
                    hit = row;
                    hitF = f;
                    already = cellString(row.getCell(COL_G)).contains("已取件");
                    break;
                }
            }
            if (hit == null) {
                m.put("ok", false);
                m.put("code", code);
                m.put("message", "未找到匹配的快递单号：" + code);
                return m;
            }
            Cell g = hit.getCell(COL_G);
            if (g == null) {
                g = hit.createCell(COL_G);
            }
            g.setCellValue("已取件");
            Cell h = hit.getCell(COL_H);
            if (h == null) {
                h = hit.createCell(COL_H);
            }
            h.setCellValue(hitF);
            try (OutputStream out = Files.newOutputStream(xlsxFile)) {
                wb.write(out);
            }
            int rowNo = hit.getRowNum() + 1;
            m.put("ok", true);
            m.put("code", code);
            m.put("row", rowNo);
            m.put("f", hitF);
            m.put("duplicate", already);
            m.put("message", already
                    ? "第 " + rowNo + " 行已取件过（重复扫码）"
                    : "第 " + rowNo + " 行取件成功：" + hitF);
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
        String lower = (original == null ? "" : original).toLowerCase();
        if (!(lower.endsWith(".xlsx") || lower.endsWith(".xls"))) {
            throw new IllegalArgumentException("只支持 .xlsx / .xls 文件");
        }
        try (InputStream in = file.getInputStream()) {
            Files.copy(in, xlsxFile, StandardCopyOption.REPLACE_EXISTING);
        }
        return data();
    }

    /** 下载当前 Excel */
    @GetMapping("/download")
    public ResponseEntity<Resource> download() throws Exception {
        if (!Files.exists(xlsxFile)) {
            return ResponseEntity.notFound().build();
        }
        ContentDisposition cd = ContentDisposition.attachment()
                .filename(xlsxFile.getFileName().toString(), StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .header(HttpHeaders.CONTENT_DISPOSITION, cd.toString())
                .body(new FileSystemResource(xlsxFile));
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
