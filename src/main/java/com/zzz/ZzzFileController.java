package com.zzz;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.ModelAndView;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 文件中转站：
 * 上传文件 → 保存到 data/zzz/files/ → 手机端打开同一页面下载。
 * （文字中转站见 {@link ZzzTextController}）
 */
@RestController
public class ZzzFileController {

    private static final Logger log = LogManager.getLogger(ZzzFileController.class);

    private final Path filesDir;
    private final RoomStore roomStore;

    public ZzzFileController(@Value("${zzz.work-dir:./data/zzz}") String workDir,
                             RoomStore roomStore) throws Exception {
        Path dir = Paths.get(workDir).toAbsolutePath().normalize();
        this.filesDir = dir.resolve("files");
        Files.createDirectories(filesDir);
        this.roomStore = roomStore;
        log.info("文件中转站初始化，目录：{}", this.filesDir);
    }

    /** 上传文件（multipart，老入口） */
    @PostMapping("/api/zzz/files")
    public synchronized Map<String, Object> upload(@RequestParam("file") MultipartFile file) throws Exception {
        return uploadTo(filesDir, file, "/api/zzz/files", null);
    }

    /** 列出所有文件（老入口） */
    @GetMapping("/api/zzz/files")
    public List<Map<String, Object>> list() throws Exception {
        return listFrom(filesDir, "/api/zzz/files", null);
    }

    /** 下载 / 预览文件（老入口） */
    @GetMapping("/api/zzz/files/{name}")
    public ResponseEntity<Resource> download(
            @PathVariable String name,
            @RequestParam(name = "preview", defaultValue = "0") int preview) throws Exception {
        return downloadFrom(filesDir, name, preview, null);
    }

    /** 删除文件（老入口） */
    @DeleteMapping("/api/zzz/files/{name}")
    public synchronized Map<String, Object> delete(@PathVariable String name) throws Exception {
        return deleteFrom(filesDir, name, null);
    }

    /** 一键清空所有文件（老入口） */
    @DeleteMapping("/api/zzz/files")
    public synchronized Map<String, Object> clearAll() throws Exception {
        return clearFrom(filesDir, null);
    }

    // ==================== 房间版 ====================

    /** 房间文件中转站页面 */
    @GetMapping("/{room}/zzz/file.html")
    public Object roomPage(@PathVariable String room) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        return new ModelAndView("forward:/zzz/file.html");
    }

    /** 文件中转站是否可见（外层恒可见；房间按 showFile 开关） */
    @GetMapping("/api/zzz/file-enabled")
    public Map<String, Object> outerFileEnabled() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", true);
        return m;
    }

    @GetMapping("/{room}/api/zzz/file-enabled")
    public Object roomFileEnabled(@PathVariable String room) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", roomStore.showFile(room));
        return m;
    }

    @PostMapping("/{room}/api/zzz/files")
    public synchronized Object roomUpload(@PathVariable String room, @RequestParam("file") MultipartFile file) throws Exception {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        return uploadTo(roomStore.zzzFilesDir(room), file, "/" + room + "/api/zzz/files", room);
    }

    @GetMapping("/{room}/api/zzz/files")
    public Object roomList(@PathVariable String room) throws Exception {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        return listFrom(roomStore.zzzFilesDir(room), "/" + room + "/api/zzz/files", room);
    }

    @GetMapping("/{room}/api/zzz/files/{name}")
    public Object roomDownload(@PathVariable String room, @PathVariable String name,
                               @RequestParam(name = "preview", defaultValue = "0") int preview) throws Exception {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        return downloadFrom(roomStore.zzzFilesDir(room), name, preview, room);
    }

    @DeleteMapping("/{room}/api/zzz/files/{name}")
    public synchronized Object roomDelete(@PathVariable String room, @PathVariable String name) throws Exception {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        return deleteFrom(roomStore.zzzFilesDir(room), name, room);
    }

    @DeleteMapping("/{room}/api/zzz/files")
    public synchronized Object roomClearAll(@PathVariable String room) throws Exception {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        return clearFrom(roomStore.zzzFilesDir(room), room);
    }

    // ==================== 内部工具 ====================

    private Map<String, Object> uploadTo(Path dir, MultipartFile file, String apiBase, String room) throws Exception {
        String original = file == null ? null : file.getOriginalFilename();
        log.info("{}开始上传：{}（{} 字节）", r(room), original, file == null ? 0 : file.getSize());
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("文件为空");
        }
        String base = (original == null || original.trim().isEmpty())
                ? "file" : Paths.get(original).getFileName().toString();
        if (base == null || base.isEmpty() || ".".equals(base) || "..".equals(base)) {
            base = "file";
        }
        String name = uniqueName(dir, base);
        try (InputStream in = file.getInputStream()) {
            Files.copy(in, dir.resolve(name), StandardCopyOption.REPLACE_EXISTING);
        }
        log.info("{}上传文件成功：{} -> {}（{} 字节）", r(room), original, name, Files.size(dir.resolve(name)));
        return fileInfo(dir.resolve(name), apiBase);
    }

    private List<Map<String, Object>> listFrom(Path dir, String apiBase, String room) throws Exception {
        List<Map<String, Object>> list = new ArrayList<>();
        try (Stream<Path> stream = Files.list(dir)) {
            List<Path> paths = stream.filter(Files::isRegularFile)
                    .sorted(Comparator.comparingLong(this::lastModified).reversed())
                    .collect(Collectors.toList());
            for (Path p : paths) {
                list.add(fileInfo(p, apiBase));
            }
            log.info("{}列出文件：共 {} 个", r(room), paths.size());
        }
        return list;
    }

    private ResponseEntity<Resource> downloadFrom(Path dir, String name, int preview, String room) throws Exception {
        Path file = resolveFile(dir, name);
        if (file == null || !Files.exists(file)) {
            log.warn("{}下载文件不存在：name={}", r(room), name);
            return ResponseEntity.notFound().build();
        }
        String contentType = Files.probeContentType(file);
        if (contentType == null) {
            contentType = MediaType.APPLICATION_OCTET_STREAM_VALUE;
        }
        boolean inline = preview == 1;
        ContentDisposition cd = (inline ? ContentDisposition.inline() : ContentDisposition.attachment())
                .filename(file.getFileName().toString(), StandardCharsets.UTF_8)
                .build();
        Resource resource = new FileSystemResource(file);
        log.info("{}下载文件：{}（{}）", r(room), file.getFileName(), inline ? "预览" : "附件");
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(contentType))
                .header(HttpHeaders.CONTENT_DISPOSITION, cd.toString())
                .body(resource);
    }

    private Map<String, Object> deleteFrom(Path dir, String name, String room) throws Exception {
        Path file = resolveFile(dir, name);
        Map<String, Object> m = new LinkedHashMap<>();
        if (file != null && Files.exists(file)) {
            Files.delete(file);
            m.put("deleted", true);
            log.info("{}删除文件：{}", r(room), name);
        } else {
            m.put("deleted", false);
            log.warn("{}删除文件不存在：{}", r(room), name);
        }
        m.put("name", name);
        return m;
    }

    private Map<String, Object> clearFrom(Path dir, String room) throws Exception {
        int count = 0;
        try (Stream<Path> stream = Files.list(dir)) {
            List<Path> paths = stream.filter(Files::isRegularFile).collect(Collectors.toList());
            for (Path p : paths) {
                Files.delete(p);
                count++;
            }
            log.warn("{}清空全部文件：共 {} 个", r(room), count);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("deleted", true);
        m.put("count", count);
        return m;
    }

    /** 房间号 → 日志前缀；非房间返回空串 */
    private String r(String room) {
        return room == null ? "" : "[房间 " + room + "] ";
    }

    /** 重名时自动加 (1)(2)… 后缀 */
    private String uniqueName(Path dir, String base) {
        int idx = base.lastIndexOf('.');
        String stem = idx > 0 ? base.substring(0, idx) : base;
        String ext = idx > 0 ? base.substring(idx) : "";
        String name = base;
        int n = 1;
        while (Files.exists(dir.resolve(name))) {
            name = stem + "(" + n + ")" + ext;
            n++;
        }
        return name;
    }

    /** 安全解析文件路径：只允许 dir 下的单个文件名，防目录穿越 */
    private Path resolveFile(Path dir, String name) {
        if (name == null || name.isEmpty()) {
            return null;
        }
        String safe = Paths.get(name).getFileName().toString();
        if (safe == null || safe.isEmpty() || ".".equals(safe) || "..".equals(safe)) {
            return null;
        }
        Path p = dir.resolve(safe).normalize();
        return p.startsWith(dir) ? p : null;
    }

    private long lastModified(Path p) {
        try {
            return Files.getLastModifiedTime(p).toMillis();
        } catch (Exception e) {
            return 0L;
        }
    }

    private boolean isImage(String name) {
        String lower = name.toLowerCase();
        return lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg")
                || lower.endsWith(".gif") || lower.endsWith(".webp") || lower.endsWith(".bmp")
                || lower.endsWith(".svg") || lower.endsWith(".ico");
    }

    private Map<String, Object> fileInfo(Path file, String apiBase) throws Exception {
        String name = file.getFileName().toString();
        String encoded = URLEncoder.encode(name, StandardCharsets.UTF_8.name()).replace("+", "%20");
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("size", Files.size(file));
        m.put("lastModified", lastModified(file));
        m.put("isImage", isImage(name));
        m.put("url", apiBase + "/" + encoded);
        m.put("previewUrl", apiBase + "/" + encoded + "?preview=1");
        return m;
    }
}
