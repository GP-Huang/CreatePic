package com.kuaidi;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFClientAnchor;
import org.apache.poi.xssf.usermodel.XSSFDrawing;
import org.apache.poi.xssf.usermodel.XSSFPicture;
import org.apache.poi.xssf.usermodel.XSSFPictureData;
import org.apache.poi.xssf.usermodel.XSSFShape;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.ModelAndView;

import com.zzz.RoomStore;

import static com.kuaidi.KuaidiScanService.COL_F;
import static com.kuaidi.KuaidiScanService.COL_G;
import static com.kuaidi.KuaidiScanService.COL_H;
import static com.kuaidi.KuaidiScanService.cellString;
import static com.kuaidi.KuaidiScanService.splitCodes;

import java.io.InputStream;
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
public class KuaidiController {

    private static final Logger log = LogManager.getLogger(KuaidiController.class);

    /** 没有上传过文件时的哨兵文件名（实际不存在，仅用于 exists 判断） */
    private static final String NO_FILE = ".no-file";

    private final Path dataDir;
    /** 记录最近一次上传的原始文件名（下载时用） */
    private final Path nameFile;
    private final RoomStore roomStore;
    private final KuaidiScanService scanService;

    public KuaidiController(@Value("${kuaidi.work-dir:./data/kuaidi}") String workDir,
                            RoomStore roomStore,
                            KuaidiScanService scanService) throws Exception {
        Path dir = Paths.get(workDir).toAbsolutePath().normalize();
        Files.createDirectories(dir);
        this.dataDir = dir;
        this.nameFile = dir.resolve(".upload-name");
        this.roomStore = roomStore;
        this.scanService = scanService;
        log.info("快递入库模块初始化，目录：{}", this.dataDir.toAbsolutePath());
    }

    /** 房间快递页 */
    @GetMapping("/{room}/kuaidi")
    public Object roomPage(@PathVariable String room) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        return new ModelAndView("forward:/kuaidi/index.html");
    }

    @GetMapping("/{room}/kuaidi/")
    public Object roomPageSlash(@PathVariable String room) {
        return roomPage(room);
    }

    @GetMapping("/{room}/kuaidi/index.html")
    public Object roomPageIndex(@PathVariable String room) {
        return roomPage(room);
    }

    /** 老：页面数据 */
    @GetMapping("/api/kuaidi/data")
    public synchronized Map<String, Object> data() throws Exception {
        return dataFor(currentXlsx(dataDir), nameFile, null);
    }

    /** 房间：页面数据 */
    @GetMapping("/{room}/api/kuaidi/data")
    public synchronized Object roomData(@PathVariable String room) throws Exception {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        return dataFor(currentXlsx(roomStore.kuaidiDir(room)), roomNameFile(room), room);
    }

    private Map<String, Object> dataFor(Path xlsx, Path nameFile, String room) throws Exception {
        String apiBase = room == null ? "/api/kuaidi" : "/" + room + "/api/kuaidi";
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("file", currentFileName(xlsx, nameFile));
        m.put("exists", Files.exists(xlsx));
        m.put("showHideDone", room == null || roomStore.showHideDone(room));
        List<Map<String, Object>> rows = new ArrayList<>();
        int total = 0, done = 0;
        if (Files.exists(xlsx)) {
            try (InputStream in = Files.newInputStream(xlsx);
                 Workbook wb = WorkbookFactory.create(in)) {
                Sheet sheet = wb.getSheetAt(0);
                Map<Integer, List<Integer>> rowImgs = pictureRows(sheet);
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
                    if (isHeaderRow(row)) {
                        continue;
                    }
                    String g = cellString(row.getCell(COL_G));
                    boolean unmatched = f.isEmpty();
                    // 一票多件：按 F 列单号个数统计件数，按 H 列已扫到的单号统计已入库件数
                    int rowTotal = unmatched ? 0 : splitCodes(f).size();
                    int rowScanned = 0;
                    if (rowTotal > 0) {
                        List<String> hList = splitCodes(h);
                        for (String fc : splitCodes(f)) {
                            if (hList.contains(fc)) {
                                rowScanned++;
                            }
                        }
                        total += rowTotal;
                        done += rowScanned;
                    }
                    boolean isDone = g.contains("已取件");
                    boolean isPartial = g.contains("部分取件");
                    Map<String, Object> rm = new LinkedHashMap<>();
                    rm.put("row", r + 1);
                    rm.put("f", f);
                    rm.put("g", g);
                    rm.put("h", h);
                    rm.put("done", isDone);
                    rm.put("partial", isPartial);
                    rm.put("unmatched", unmatched);
                    rm.put("scanned", rowScanned);
                    rm.put("total", rowTotal);
                    List<Integer> idxs = rowImgs.get(r);
                    if (idxs != null && !idxs.isEmpty()) {
                        List<String> urls = new ArrayList<>();
                        for (Integer idx : idxs) {
                            urls.add(apiBase + "/image/" + idx);
                        }
                        rm.put("images", urls);
                    }
                    rows.add(rm);
                }
            }
        }
        m.put("total", total);
        m.put("done", done);
        m.put("rows", rows);
        return m;
    }

    /** 老：扫码入库 */
    @PostMapping("/api/kuaidi/scan")
    public synchronized Map<String, Object> scan(@RequestBody Map<String, String> body) throws Exception {
        return scanService.scan(currentXlsx(dataDir), body, null);
    }

    /** 房间：扫码入库 */
    @PostMapping("/{room}/api/kuaidi/scan")
    public synchronized Object roomScan(@PathVariable String room,
                                        @RequestBody Map<String, String> body) throws Exception {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        return scanService.scan(currentXlsx(roomStore.kuaidiDir(room)), body, room);
    }

    /** 老：上传 Excel */
    @PostMapping("/api/kuaidi/upload")
    public synchronized Map<String, Object> upload(@RequestParam("file") MultipartFile file) throws Exception {
        return uploadTo(dataDir, nameFile, file, null);
    }

    /** 房间：上传 Excel */
    @PostMapping("/{room}/api/kuaidi/upload")
    public synchronized Object roomUpload(@PathVariable String room, @RequestParam("file") MultipartFile file) throws Exception {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        return uploadTo(roomStore.kuaidiDir(room), roomNameFile(room), file, room);
    }

    private Map<String, Object> uploadTo(Path dir, Path nameFile, MultipartFile file, String room) throws Exception {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("文件为空");
        }
        String original = file.getOriginalFilename();
        String base = (original == null || original.trim().isEmpty())
                ? "快递记录.xlsx"
                : Paths.get(original).getFileName().toString();
        if (base == null || base.isEmpty() || ".".equals(base) || "..".equals(base)) {
            base = "快递记录.xlsx";
        }
        String lower = base.toLowerCase();
        if (!(lower.endsWith(".xlsx") || lower.endsWith(".xls"))) {
            throw new IllegalArgumentException("只支持 .xlsx / .xls 文件");
        }
        // 备份当前文件（按当前文件自身的原名滚动）
        backupXlsx(currentXlsx(dir));
        // 以原文件名写入
        Path target = dir.resolve(base);
        try (InputStream in = file.getInputStream()) {
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
        }
        Files.write(nameFile, base.getBytes(StandardCharsets.UTF_8));
        log.info("{}上传 Excel：{}", r(room), base);
        return dataFor(target, nameFile, room);
    }

    /** 上传前备份：旧文件滚成 快递记录1..5.xlsx，最多保留 5 个，最老的删掉 */
    private void backupXlsx(Path xlsx) throws Exception {
        if (!Files.exists(xlsx)) {
            return;
        }
        Files.deleteIfExists(sibling(xlsx, 5));
        for (int i = 4; i >= 1; i--) {
            Path from = sibling(xlsx, i);
            if (Files.exists(from)) {
                Files.move(from, sibling(xlsx, i + 1), StandardCopyOption.REPLACE_EXISTING);
            }
        }
        Files.move(xlsx, sibling(xlsx, 1), StandardCopyOption.REPLACE_EXISTING);
    }

    /** 生成备份文件名：xxx.xlsx → xxx{n}.xlsx */
    private Path sibling(Path xlsx, int n) {
        String name = xlsx.getFileName().toString();
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        return xlsx.resolveSibling(stem + n + ext);
    }

    /** 老：下载 Excel */
    @GetMapping("/api/kuaidi/download")
    public ResponseEntity<Resource> download() throws Exception {
        return downloadFile(currentXlsx(dataDir), nameFile, null);
    }

    /** 房间：下载 Excel */
    @GetMapping("/{room}/api/kuaidi/download")
    public Object roomDownload(@PathVariable String room) throws Exception {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        return downloadFile(currentXlsx(roomStore.kuaidiDir(room)), roomNameFile(room), room);
    }

    private ResponseEntity<Resource> downloadFile(Path xlsx, Path nameFile, String room) throws Exception {
        if (!Files.exists(xlsx)) {
            return ResponseEntity.notFound().build();
        }
        String name = currentFileName(xlsx, nameFile);
        log.info("{}下载 Excel：{}", r(room), name);
        ContentDisposition cd = ContentDisposition.attachment()
                .filename(name, StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .header(HttpHeaders.CONTENT_DISPOSITION, cd.toString())
                .body(new FileSystemResource(xlsx));
    }

    /** 老：取 Excel 内嵌图片（index 为图片序号） */
    @GetMapping("/api/kuaidi/image/{index}")
    public ResponseEntity<byte[]> image(@PathVariable int index) throws Exception {
        return imageFor(currentXlsx(dataDir), index);
    }

    /** 房间：取 Excel 内嵌图片 */
    @GetMapping("/{room}/api/kuaidi/image/{index}")
    public Object roomImage(@PathVariable String room, @PathVariable int index) throws Exception {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        return imageFor(currentXlsx(roomStore.kuaidiDir(room)), index);
    }

    private ResponseEntity<byte[]> imageFor(Path xlsx, int index) throws Exception {
        if (!Files.exists(xlsx)) {
            return ResponseEntity.notFound().build();
        }
        try (InputStream in = Files.newInputStream(xlsx);
             Workbook wb = WorkbookFactory.create(in)) {
            XSSFPictureData data = findPicture(wb, index);
            if (data == null) {
                return ResponseEntity.notFound().build();
            }
            MediaType mt;
            try {
                mt = MediaType.parseMediaType(data.getMimeType());
            } catch (Exception e) {
                mt = MediaType.APPLICATION_OCTET_STREAM;
            }
            return ResponseEntity.ok().contentType(mt).body(data.getData());
        }
    }

    private XSSFPictureData findPicture(Workbook wb, int index) {
        if (!(wb instanceof XSSFWorkbook xwb)) {
            return null;
        }
        for (int s = 0; s < xwb.getNumberOfSheets(); s++) {
            XSSFSheet sheet = xwb.getSheetAt(s);
            XSSFDrawing drawing = sheet.getDrawingPatriarch();
            if (drawing == null) {
                continue;
            }
            int i = 0;
            for (XSSFShape shape : drawing.getShapes()) {
                if (shape instanceof XSSFPicture pic) {
                    if (i == index) {
                        return pic.getPictureData();
                    }
                    i++;
                }
            }
        }
        return null;
    }

    /** 统计每个 0 起行号上有哪些图片（按「主要落在该行」归属，一行多图都保留） */
    private Map<Integer, List<Integer>> pictureRows(Sheet sheet) {
        Map<Integer, List<Integer>> map = new LinkedHashMap<>();
        if (!(sheet instanceof XSSFSheet xs)) {
            return map;
        }
        XSSFDrawing drawing = xs.getDrawingPatriarch();
        if (drawing == null) {
            return map;
        }
        int index = 0;
        for (XSSFShape shape : drawing.getShapes()) {
            if (shape instanceof XSSFPicture pic && pic.getAnchor() instanceof XSSFClientAnchor ca) {
                int row = majorityRow(xs, ca);
                map.computeIfAbsent(row, k -> new ArrayList<>()).add(index);
                index++;
            }
        }
        return map;
    }

    /** 图片跨多行时，按垂直方向占比最大的行归属 */
    private int majorityRow(XSSFSheet sheet, XSSFClientAnchor ca) {
        int fromRow = ca.getRow1();
        int toRow = ca.getRow2();
        if (fromRow == toRow) {
            return fromRow;
        }
        long fromOff = ca.getDy1();
        long toOff = ca.getDy2();
        int bestRow = fromRow;
        long best = -1;
        for (int r = fromRow; r <= toRow; r++) {
            long top = (r == fromRow) ? fromOff : 0;
            long bottom = (r == toRow) ? toOff : rowHeightEmu(sheet, r);
            long portion = Math.max(0, bottom - top);
            if (portion > best) {
                best = portion;
                bestRow = r;
            }
        }
        return bestRow;
    }

    private long rowHeightEmu(XSSFSheet sheet, int r) {
        Row row = sheet.getRow(r);
        float pts;
        if (row != null && row.getHeight() >= 0) {
            pts = row.getHeightInPoints();
        } else {
            pts = sheet.getDefaultRowHeightInPoints();
        }
        return Math.round(pts * 12700f);
    }

    /** 房间号 → 日志前缀；非房间返回空串 */
    private String r(String room) {
        return room == null ? "" : "[房间 " + room + "] ";
    }

    /** 表头行判断：F 列为中文说明文字且不含数字（如「快递单号」）时视为表头，不计入统计 */
    private boolean isHeaderRow(Row row) {
        String f = cellString(row.getCell(COL_F));
        if (f.isEmpty()) {
            return false;
        }
        boolean hasCjk = false;
        boolean hasDigit = false;
        for (int i = 0; i < f.length(); i++) {
            char c = f.charAt(i);
            if (Character.isDigit(c)) {
                hasDigit = true;
            } else if (c >= 0x4e00 && c <= 0x9fa5) {
                hasCjk = true;
            }
        }
        return hasCjk && !hasDigit;
    }

    /** 目录里当前 Excel 文件路径：优先用 .upload-name 里的原始名；没有则返回不存在的哨兵 */
    private Path currentXlsx(Path dir) {
        String name = uploadedName(dir);
        return dir.resolve(name == null ? NO_FILE : name);
    }

    private String uploadedName(Path dir) {
        Path nf = dir.resolve(".upload-name");
        try {
            if (Files.exists(nf)) {
                String s = new String(Files.readAllBytes(nf), StandardCharsets.UTF_8).trim();
                if (!s.isEmpty()) {
                    String safe = Paths.get(s).getFileName().toString();
                    if (safe != null && !safe.isEmpty() && !".".equals(safe) && !"..".equals(safe)) {
                        return safe;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private Path roomNameFile(String room) {
        return roomStore.kuaidiDir(room).resolve(".upload-name");
    }

    /** 返回下载/展示用的文件名：优先用最近一次上传的原始文件名，否则用当前文件名 */
    private String currentFileName(Path xlsx, Path nameFile) {
        try {
            if (Files.exists(nameFile)) {
                String s = new String(Files.readAllBytes(nameFile), StandardCharsets.UTF_8).trim();
                if (!s.isEmpty()) {
                    return s;
                }
            }
        } catch (Exception ignored) {
        }
        return xlsx.getFileName().toString();
    }

}
