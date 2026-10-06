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

    public ZzzFileController(@Value("${zzz.work-dir:./data/zzz}") String workDir) throws Exception {
        Path dir = Paths.get(workDir).toAbsolutePath().normalize();
        this.filesDir = dir.resolve("files");
        Files.createDirectories(filesDir);
        log.info("文件中转站初始化，目录：{}", this.filesDir);
    }

    /** 上传文件（multipart） */
    @PostMapping("/api/zzz/files")
    public synchronized Map<String, Object> upload(@RequestParam("file") MultipartFile file) throws Exception {
        String original = file == null ? null : file.getOriginalFilename();
        log.info("开始上传：{}（{} 字节）", original, file == null ? 0 : file.getSize());
        try {
            if (file == null || file.isEmpty()) {
                throw new IllegalArgumentException("文件为空");
            }
            String base = (original == null || original.trim().isEmpty())
                    ? "file" : Paths.get(original).getFileName().toString();
            if (base == null || base.isEmpty() || ".".equals(base) || "..".equals(base)) {
                base = "file";
            }
            String name = uniqueName(base);
            try (InputStream in = file.getInputStream()) {
                Files.copy(in, filesDir.resolve(name), StandardCopyOption.REPLACE_EXISTING);
            }
            log.info("上传文件成功：{} -> {}（{} 字节）", original, name, Files.size(filesDir.resolve(name)));
            return fileInfo(filesDir.resolve(name));
        } catch (Exception e) {
            log.error("上传文件失败：原始文件名={}", original, e);
            throw e;
        }
    }

    /** 列出所有文件 */
    @GetMapping("/api/zzz/files")
    public List<Map<String, Object>> list() throws Exception {
        List<Map<String, Object>> list = new ArrayList<>();
        try (Stream<Path> stream = Files.list(filesDir)) {
            List<Path> paths = stream.filter(Files::isRegularFile)
                    .sorted(Comparator.comparingLong(this::lastModified).reversed())
                    .collect(Collectors.toList());
            for (Path p : paths) {
                list.add(fileInfo(p));
            }
            log.info("列出文件：共 {} 个", paths.size());
        } catch (Exception e) {
            log.error("列出文件失败", e);
            throw e;
        }
        return list;
    }

    /** 下载 / 预览文件 */
    @GetMapping("/api/zzz/files/{name}")
    public ResponseEntity<Resource> download(
            @PathVariable String name,
            @RequestParam(name = "preview", defaultValue = "0") int preview) throws Exception {
        try {
            Path file = resolveFile(name);
            if (file == null || !Files.exists(file)) {
                log.warn("下载文件不存在：name={}", name);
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
            log.info("下载文件：{}（{}）", file.getFileName(), inline ? "预览" : "附件");
            return ResponseEntity.ok()
                    .contentType(MediaType.parseMediaType(contentType))
                    .header(HttpHeaders.CONTENT_DISPOSITION, cd.toString())
                    .body(resource);
        } catch (Exception e) {
            log.error("下载文件失败：name={}", name, e);
            throw e;
        }
    }

    /** 删除文件 */
    @DeleteMapping("/api/zzz/files/{name}")
    public synchronized Map<String, Object> delete(@PathVariable String name) throws Exception {
        try {
            Path file = resolveFile(name);
            Map<String, Object> m = new LinkedHashMap<>();
            if (file != null && Files.exists(file)) {
                Files.delete(file);
                m.put("deleted", true);
                log.info("删除文件：{}", name);
            } else {
                m.put("deleted", false);
                log.warn("删除文件不存在：{}", name);
            }
            m.put("name", name);
            return m;
        } catch (Exception e) {
            log.error("删除文件失败：name={}", name, e);
            throw e;
        }
    }

    /** 一键清空所有文件 */
    @DeleteMapping("/api/zzz/files")
    public synchronized Map<String, Object> clearAll() throws Exception {
        int count = 0;
        try (Stream<Path> stream = Files.list(filesDir)) {
            List<Path> paths = stream.filter(Files::isRegularFile).collect(Collectors.toList());
            for (Path p : paths) {
                Files.delete(p);
                count++;
            }
            log.warn("清空全部文件：共 {} 个", count);
        } catch (Exception e) {
            log.error("清空文件失败", e);
            throw e;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("deleted", true);
        m.put("count", count);
        return m;
    }

    // ==================== 内部工具 ====================

    /** 重名时自动加 (1)(2)… 后缀 */
    private String uniqueName(String base) {
        int idx = base.lastIndexOf('.');
        String stem = idx > 0 ? base.substring(0, idx) : base;
        String ext = idx > 0 ? base.substring(idx) : "";
        String name = base;
        int n = 1;
        while (Files.exists(filesDir.resolve(name))) {
            name = stem + "(" + n + ")" + ext;
            n++;
        }
        return name;
    }

    /** 安全解析文件路径：只允许 filesDir 下的单个文件名，防目录穿越 */
    private Path resolveFile(String name) {
        if (name == null || name.isEmpty()) {
            return null;
        }
        String safe = Paths.get(name).getFileName().toString();
        if (safe == null || safe.isEmpty() || ".".equals(safe) || "..".equals(safe)) {
            return null;
        }
        Path p = filesDir.resolve(safe).normalize();
        if (!p.startsWith(filesDir)) {
            return null;
        }
        return p;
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

    private Map<String, Object> fileInfo(Path file) throws Exception {
        String name = file.getFileName().toString();
        String encoded = URLEncoder.encode(name, StandardCharsets.UTF_8.name()).replace("+", "%20");
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("size", Files.size(file));
        m.put("lastModified", lastModified(file));
        m.put("isImage", isImage(name));
        m.put("url", "/api/zzz/files/" + encoded);
        m.put("previewUrl", "/api/zzz/files/" + encoded + "?preview=1");
        return m;
    }
}
