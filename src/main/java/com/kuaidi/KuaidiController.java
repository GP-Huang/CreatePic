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
        Path dir = xlsx == null ? null : xlsx.getParent();
        KuaidiColumnConfig saved = KuaidiColumnConfig.load(dir);
        KuaidiColumnConfig cfg = saved;
        Map<String, Object> detectMap = null;
        Map<String, String> headers = null;

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("file", currentFileName(xlsx, nameFile));
        m.put("exists", Files.exists(xlsx));
        m.put("showHideDone", room == null || roomStore.showHideDone(room));
        List<Map<String, Object>> rows = new ArrayList<>();
        int total = 0, done = 0;
        int maxCol = 0;
        int cStatus = -1;   // 取件状态列（单号列右侧，表头为「取件状态/状态」时才算）
        if (Files.exists(xlsx)) {
            try (InputStream in = Files.newInputStream(xlsx);
                 Workbook wb = WorkbookFactory.create(in)) {
                Sheet sheet = wb.getSheetAt(0);
                if (cfg == null) {
                    // 还没确认过列：先识别一份临时配置，并把结果带给前端弹确认卡
                    KuaidiColumnDetector.Result d = KuaidiColumnDetector.detect(sheet);
                    detectMap = d.toMap();
                    cfg = d.codeCol >= 0 ? KuaidiColumnConfig.fromDetect(d) : KuaidiColumnConfig.legacy();
                }
                final int cCode = cfg.codeCol;
                cStatus = statusColOf(sheet, cfg);
                Map<Integer, List<Integer>> rowImgs = pictureRows(sheet);
                for (int r = sheet.getFirstRowNum(); r <= sheet.getLastRowNum(); r++) {
                    Row row = sheet.getRow(r);
                    if (row == null) {
                        continue;
                    }
                    maxCol = Math.max(maxCol, row.getLastCellNum());
                    String f = cellString(row.getCell(cCode));
                    if (f.isEmpty()) {
                        continue;
                    }
                    if (isHeaderRow(row, cCode)) {
                        continue;
                    }
                    // 状态列是扫码时才插入的，没有就是未取件
                    String g = cStatus >= 0 ? cellString(row.getCell(cStatus)) : "";
                    int rowTotal = splitCodes(f).size();
                    boolean isDone = g.startsWith("已取件") || g.contains("已入库");
                    boolean isPartial = g.startsWith("部分取件");
                    int rowScanned = isDone ? rowTotal : scannedOf(g);
                    total += rowTotal;
                    done += isDone ? rowTotal : rowScanned;
                    Map<String, Object> rm = new LinkedHashMap<>();
                    rm.put("row", r + 1);
                    rm.put("f", f);
                    rm.put("g", g);
                    rm.put("done", isDone);
                    rm.put("partial", isPartial);
                    rm.put("scanned", rowScanned);
                    rm.put("total", rowTotal);
                    // 整行所有列的值（前端「显示所有列」用）
                    List<String> cells = new ArrayList<>();
                    int cellCount = Math.max(0, (int) row.getLastCellNum());
                    for (int c = 0; c < cellCount; c++) {
                        cells.add(cellString(row.getCell(c)));
                    }
                    rm.put("cells", cells);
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
                // 表头文字（前端「⚙ 列」下拉显示「F · 快递单号」，列已确认时也能显示）
                if (cfg.headerRow >= 0 && cfg.headerRow <= sheet.getLastRowNum()) {
                    Row hr = sheet.getRow(cfg.headerRow);
                    Map<String, String> hs = new LinkedHashMap<>();
                    for (int c = 0; c < maxCol; c++) {
                        String hv = cellString(hr == null ? null : hr.getCell(c)).trim();
                        if (!hv.isEmpty()) {
                            hs.put(String.valueOf(c), hv);
                        }
                    }
                    headers = hs;
                }
                // 当前表头读不到（如 headerRow = -1）时，用确认时存下的快照
                if ((headers == null || headers.isEmpty()) && cfg.headers != null && !cfg.headers.isEmpty()) {
                    headers = cfg.headers;
                }
            }
        }
        m.put("total", total);
        m.put("done", done);
        m.put("rows", rows);
        m.put("colCount", maxCol);
        m.put("mtime", Files.exists(xlsx) ? Files.getLastModifiedTime(xlsx).toMillis() : 0);
        m.put("headers", headers);
        m.put("columns", columnsMap(cfg, cStatus));
        if (detectMap != null) {
            m.put("detect", detectMap);
        }
        return m;
    }

    /** 当前生效的列（前端表头 / 设置卡用） */
    private static Map<String, Object> columnsMap(KuaidiColumnConfig c, int statusCol) {
        KuaidiColumnConfig v = c == null ? KuaidiColumnConfig.legacy() : c;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("sheetName", v.sheetName);
        m.put("headerRow", v.headerRow);
        m.put("dataStartRow", v.dataStartRow);
        m.put("codeCol", v.codeCol);
        m.put("codeName", KuaidiScanService.colName(v.codeCol));
        m.put("statusCol", statusCol);
        m.put("statusName", statusCol >= 0 ? KuaidiScanService.colName(statusCol) : "");
        Map<String, String> hd = v.headers == null ? new LinkedHashMap<>() : v.headers;
        m.put("headers", hd);
        m.put("confirmed", v.confirmed);
        m.put("looseMatch", v.looseMatch);
        return m;
    }

    /** 状态列 = 单号列右侧、表头为「取件状态 / 状态」的那一列（扫码时才会插入）；没有则 -1 */
    private static int statusColOf(Sheet sheet, KuaidiColumnConfig cfg) {
        int cand = cfg.codeCol + 1;
        if (cfg.headerRow < 0) {
            return cand;   // 没有表头（老表）：默认单号列右侧就是状态列
        }
        Row hr = sheet.getRow(cfg.headerRow);
        String h = cellString(hr == null ? null : hr.getCell(cand)).trim();
        return (h.contains(KuaidiScanService.STATUS_HEADER) || h.equals("状态")) ? cand : -1;
    }

    /** 从「部分取件 1/2」里取已扫数；取不到返回 0 */
    private static int scannedOf(String g) {
        if (g == null || g.isEmpty()) {
            return 0;
        }
        java.util.regex.Matcher mt = java.util.regex.Pattern.compile("部分取件\\s*(\\d+)").matcher(g);
        if (mt.find()) {
            try {
                return Integer.parseInt(mt.group(1));
            } catch (NumberFormatException ignore) {
                return 0;
            }
        }
        return 0;
    }

    /** 列确认：识别结果让用户核对后落盘（每个房间一次，之后不再问） */
    @PostMapping("/{room}/api/kuaidi/columns/confirm")
    public synchronized Object roomConfirmColumns(@PathVariable String room,
                                                 @RequestBody(required = false) Map<String, Object> body) throws Exception {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        KuaidiColumnConfig cfg = new KuaidiColumnConfig();
        cfg.sheetName = str(body, "sheetName");
        cfg.headerRow = intOf(body, "headerRow", -1);
        cfg.dataStartRow = intOf(body, "dataStartRow", cfg.headerRow + 1);
        cfg.codeCol = intOf(body, "codeCol", -1);
        cfg.looseMatch = "true".equalsIgnoreCase(str(body, "looseMatch"));
        cfg.confirmed = true;
        if (!cfg.valid()) {
            throw new IllegalArgumentException("请指定哪一列是快递单号列");
        }
        cfg.headers = readHeaderText(roomStore.kuaidiDir(room), cfg.headerRow);
        cfg.save(roomStore.kuaidiDir(room));
        log.info("{}列配置已确认：单号={} 宽松匹配={}", r(room),
                KuaidiScanService.colName(cfg.codeCol), cfg.looseMatch);
        return dataFor(currentXlsx(roomStore.kuaidiDir(room)), roomNameFile(room), room);
    }

    /** 读表头那一行的文字（列索引 → 列名），存进 columns.json 供弹窗显示 */
    private Map<String, String> readHeaderText(Path dir, int headerRow) {
        Map<String, String> hs = new LinkedHashMap<>();
        if (dir == null || headerRow < 0) {
            return hs;
        }
        Path xlsx = currentXlsx(dir);
        if (xlsx == null || !Files.exists(xlsx)) {
            return hs;
        }
        try (InputStream in = Files.newInputStream(xlsx);
             Workbook wb = WorkbookFactory.create(in)) {
            Row hr = wb.getSheetAt(0).getRow(headerRow);
            if (hr == null) {
                return hs;
            }
            for (int c = 0; c < Math.max(0, (int) hr.getLastCellNum()); c++) {
                String v = cellString(hr.getCell(c)).trim();
                if (!v.isEmpty()) {
                    hs.put(String.valueOf(c), v);
                }
            }
        } catch (Exception e) {
            log.warn("读表头失败：{}", e.getMessage());
        }
        return hs;
    }

    /** 老：扫码入库 */
    @PostMapping("/api/kuaidi/scan")
    public synchronized Map<String, Object> scan(@RequestBody Map<String, String> body) throws Exception {
        Path xlsx = currentXlsx(dataDir);
        return scanService.scan(xlsx, body, null, configFor(dataDir, xlsx));
    }

    /** 房间：扫码入库 */
    @PostMapping("/{room}/api/kuaidi/scan")
    public synchronized Object roomScan(@PathVariable String room,
                                        @RequestBody Map<String, String> body) throws Exception {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        Path dir = roomStore.kuaidiDir(room);
        Path xlsx = currentXlsx(dir);
        return scanService.scan(xlsx, body, room, configFor(dir, xlsx));
    }

    /** 房间：批量写单元格（编辑模式保存） */
    @SuppressWarnings("unchecked")
    @PostMapping("/{room}/api/kuaidi/cells")
    public synchronized Object roomSaveCells(@PathVariable String room,
                                            @RequestBody(required = false) Map<String, Object> body) throws Exception {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        Path xlsx = currentXlsx(roomStore.kuaidiDir(room));
        Object conflict = conflictCheck(xlsx, body);
        if (conflict != null) {
            return conflict;
        }
        List<Map<String, Object>> cells = body == null ? null : (List<Map<String, Object>>) body.get("cells");
        return scanService.setCells(xlsx, room, cells);
    }

    /** 老：批量写单元格 */
    @SuppressWarnings("unchecked")
    @PostMapping("/api/kuaidi/cells")
    public synchronized Map<String, Object> saveCells(@RequestBody(required = false) Map<String, Object> body) throws Exception {
        Path xlsx = currentXlsx(dataDir);
        Object conflict = conflictCheck(xlsx, body);
        if (conflict != null) {
            return (Map<String, Object>) conflict;
        }
        List<Map<String, Object>> cells = body == null ? null : (List<Map<String, Object>>) body.get("cells");
        return scanService.setCells(xlsx, null, cells);
    }

    /** 保存前校验文件修改时间：对不上说明别人改了，不能覆盖 */
    private static Object conflictCheck(Path xlsx, Map<String, Object> body) throws Exception {
        if (xlsx == null || !Files.exists(xlsx) || body == null) {
            return null;
        }
        long client = Math.round(Double.parseDouble(String.valueOf(body.getOrDefault("mtime", 0))));
        if (client <= 0) {
            return null;
        }
        long now = Files.getLastModifiedTime(xlsx).toMillis();
        if (now == client) {
            return null;
        }
        Map<String, Object> err = new LinkedHashMap<>();
        err.put("ok", false);
        err.put("conflict", true);
        err.put("message", "文件刚被其他人/其他页面改过，请刷新后再改（避免覆盖别人的修改）");
        return err;
    }

    /** 房间：手动改取件状态（点页面状态格 → 选 已取件 / 未取件） */
    @PostMapping("/{room}/api/kuaidi/status")
    public synchronized Object roomSetStatus(@PathVariable String room,
                                            @RequestBody(required = false) Map<String, Object> body) throws Exception {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        Path dir = roomStore.kuaidiDir(room);
        Path xlsx = currentXlsx(dir);
        return scanService.setStatus(xlsx, room, intOf(body, "row", -1), str(body, "value"),
                configFor(dir, xlsx));
    }

    /** 老：手动改取件状态 */
    @PostMapping("/api/kuaidi/status")
    public synchronized Map<String, Object> setStatus(@RequestBody(required = false) Map<String, Object> body) throws Exception {
        Path xlsx = currentXlsx(dataDir);
        return scanService.setStatus(xlsx, null, intOf(body, "row", -1), str(body, "value"),
                configFor(dataDir, xlsx));
    }

    /** 已确认过就用配置；否则临时识别（保证上传后立即能扫，不用等用户确认） */
    private KuaidiColumnConfig configFor(Path dir, Path xlsx) {
        KuaidiColumnConfig cfg = KuaidiColumnConfig.load(dir);
        if (cfg != null) {
            return cfg;
        }
        if (xlsx == null || !Files.exists(xlsx)) {
            return KuaidiColumnConfig.legacy();
        }
        try (InputStream in = Files.newInputStream(xlsx);
             Workbook wb = WorkbookFactory.create(in)) {
            KuaidiColumnDetector.Result d = KuaidiColumnDetector.detect(wb.getSheetAt(0));
            return d.codeCol >= 0
                    ? KuaidiColumnConfig.fromDetect(d) : KuaidiColumnConfig.legacy();
        } catch (Exception e) {
            log.warn("识别列失败，退回老表 F/G/H：{}", e.getMessage());
            return KuaidiColumnConfig.legacy();
        }
    }

    private static String str(Map<String, Object> body, String key) {
        Object v = body == null ? null : body.get(key);
        return v == null ? "" : v.toString().trim();
    }

    private static int intOf(Map<String, Object> body, String key, int def) {
        Object v = body == null ? null : body.get(key);
        if (v == null) {
            return def;
        }
        try {
            return Integer.parseInt(v.toString().trim());
        } catch (NumberFormatException e) {
            return def;
        }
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

    /** 表头行判断：单号列为中文说明文字且不含数字（如「快递单号」）时视为表头，不计入统计 */
    private boolean isHeaderRow(Row row, int codeCol) {
        String f = cellString(row.getCell(codeCol));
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
