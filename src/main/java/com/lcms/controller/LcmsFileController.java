package com.lcms.controller;

import com.zzz.RoomStore;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 文件上传/读取：账号不可用截图等。文件存 ./data/lcms/uploads。
 * 另提供缩略图接口（列表里只加载小图，点开才看原图）。
 */
@RestController
public class LcmsFileController {

    private static final Logger log = LogManager.getLogger(LcmsFileController.class);

    /** 缩略图默认宽度（px） */
    private static final int DEFAULT_THUMB_WIDTH = 80;
    /** 最大宽度上限，防止被人当图片处理服务用（预览图要求 1200，留余量） */
    private static final int MAX_THUMB_WIDTH = 1600;
    /** max 参数（体积上限 KB）的最大值，防止被滥用 */
    private static final int MAX_BYTES_LIMIT_KB = 2000;

    /** 账号页上传：/api/lcms/file/{name} */
    private static final Pattern P_LCMS_FILE = Pattern.compile("^/api/lcms/file/(.+)$");
    /** 取号页上传：/{room}/api/zzz/take-number/images/{name} */
    private static final Pattern P_ROOM_IMAGE = Pattern.compile("^/([A-Za-z0-9]{1,32})/api/zzz/take-number/images/(.+)$");

    private final Path uploadDir;
    private final Path thumbDir;
    private final RoomStore roomStore;

    public LcmsFileController(@Value("${lcms.work-dir:./data/lcms}") String workDir,
                              RoomStore roomStore) throws Exception {
        Path base = Paths.get(workDir).toAbsolutePath().normalize();
        Path dir = base.resolve("uploads");
        Files.createDirectories(dir);
        this.uploadDir = dir;
        this.thumbDir = base.resolve("thumbs");
        Files.createDirectories(this.thumbDir);
        this.roomStore = roomStore;
    }

    /** 通用上传：返回保存后的文件名 */
    @PostMapping("/api/lcms/upload")
    public Map<String, Object> upload(@RequestParam("file") MultipartFile file) throws Exception {
        if (file == null || file.isEmpty()) {
            log.warn("文件上传：未选择文件");
            return Resp.err("未选择文件");
        }
        String original = file.getOriginalFilename();
        String ext = "";
        if (original != null && original.contains(".")) {
            ext = original.substring(original.lastIndexOf('.'));
        }
        String name = UUID.randomUUID().toString().replace("-", "") + ext;
        file.transferTo(uploadDir.resolve(name).toFile());
        log.info("文件上传：原名={}, 大小={}B, 保存为={}", original, file.getSize(), name);
        return Resp.ok(name);
    }

    /** 读取上传文件 */
    @GetMapping("/api/lcms/file/{name:.+}")
    public ResponseEntity<Resource> file(@PathVariable String name) throws Exception {
        String safe = Paths.get(name).getFileName().toString();
        Path p = uploadDir.resolve(safe).normalize();
        if (!p.startsWith(uploadDir) || !Files.exists(p)) {
            return ResponseEntity.notFound().build();
        }
        String contentType = Files.probeContentType(p);
        if (contentType == null) {
            contentType = "application/octet-stream";
        }
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(contentType))
                .body(new FileSystemResource(p));
    }

    /**
     * 缩略图：{@code GET /api/lcms/thumb?src=<原图地址>&w=80[&max=100]}
     *
     * <p>{@code src} 支持两种来源：
     * <ul>
     *   <li>{@code /api/lcms/file/xxx.png}（账号页上传的文件名）</li>
     *   <li>{@code /{room}/api/zzz/take-number/images/xxx.png}（取号页上传的截图）</li>
     * </ul>
     * <b>max（KB）</b>：体积上限。带这个参数时输出 JPEG，并自动降质量/缩尺寸直到 ≤ max；
     * 用于「点击看大图但不超过 100KB」的预览。不带则输出 PNG。
     * 首次访问时生成并缓存到 {@code data/lcms/thumbs/}，之后直接读缓存。
     * 无法识别的地址（外链 / 非法路径）返回 404，前端会自动回退到原图。
     */
    @GetMapping("/api/lcms/thumb")
    public ResponseEntity<Resource> thumb(@RequestParam("src") String src,
                                          @RequestParam(value = "w", required = false) Integer w,
                                          @RequestParam(value = "max", required = false) Integer maxKb) {
        int width = (w == null || w <= 0) ? DEFAULT_THUMB_WIDTH : Math.min(w, MAX_THUMB_WIDTH);
        int maxBytes = (maxKb == null || maxKb <= 0) ? 0 : Math.min(maxKb, MAX_BYTES_LIMIT_KB) * 1024;
        Path source = resolveSource(src);
        if (source == null || !Files.exists(source)) {
            return ResponseEntity.notFound().build();
        }
        try {
            String key = Integer.toHexString(src.hashCode()) + "_" + width
                    + (maxBytes > 0 ? "_m" + maxBytes : "") + (maxBytes > 0 ? ".jpg" : ".png");
            Path cached = thumbDir.resolve(key).normalize();
            if (!Files.exists(cached)) {
                BufferedImage image = ImageIO.read(source.toFile());
                if (image == null) {
                    return ResponseEntity.notFound().build();
                }
                BufferedImage out = resize(image, width);
                if (maxBytes > 0) {
                    Files.write(cached, compressUnder(out, maxBytes));
                } else {
                    ImageIO.write(out, "png", cached.toFile());
                }
            }
            return ResponseEntity.ok()
                    .contentType(maxBytes > 0 ? MediaType.IMAGE_JPEG : MediaType.IMAGE_PNG)
                    .cacheControl(CacheControl.maxAge(7, TimeUnit.DAYS).cachePublic())
                    .body(new FileSystemResource(cached));
        } catch (Exception e) {
            log.warn("生成缩略图失败：src={} {}", src, e.getMessage());
            return ResponseEntity.notFound().build();
        }
    }

    /** 按目标宽度等比缩放（不放大） */
    private static BufferedImage resize(BufferedImage image, int width) {
        int tw = Math.min(width, image.getWidth());
        int th = Math.max(1, (int) Math.round(image.getHeight() * (tw / (double) image.getWidth())));
        BufferedImage out = new BufferedImage(tw, th,
                image.getColorModel().hasAlpha() ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(image, 0, 0, tw, th, null);
        g.dispose();
        return out;
    }

    /** JPEG 不支持透明：带 alpha 的先铺白底转 RGB */
    private static BufferedImage toRgb(BufferedImage img) {
        if (!img.getColorModel().hasAlpha()) {
            return img;
        }
        BufferedImage rgb = new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = rgb.createGraphics();
        g.setColor(java.awt.Color.WHITE);
        g.fillRect(0, 0, img.getWidth(), img.getHeight());
        g.drawImage(img, 0, 0, null);
        g.dispose();
        return rgb;
    }

    /** 用 JPEG 编码（可指定质量） */
    private static byte[] encodeJpeg(BufferedImage img, float quality) throws Exception {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ImageWriteParam p = writer.getDefaultWriteParam();
        p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        p.setCompressionQuality(quality);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ImageOutputStream ios = ImageIO.createImageOutputStream(bos)) {
            writer.setOutput(ios);
            writer.write(null, new IIOImage(toRgb(img), null, null), p);
        } finally {
            writer.dispose();
        }
        return bos.toByteArray();
    }

    /** 压到不超过 maxBytes：先降质量（5 档），还不够就缩到 80% 再来一轮 */
    private static byte[] compressUnder(BufferedImage src, int maxBytes) throws Exception {
        float[] qualities = {0.85f, 0.75f, 0.65f, 0.55f, 0.45f};
        BufferedImage cur = src;
        byte[] best = null;
        for (int round = 0; round < 5; round++) {
            for (float q : qualities) {
                byte[] bytes = encodeJpeg(cur, q);
                if (best == null || bytes.length < best.length) {
                    best = bytes;
                }
                if (bytes.length <= maxBytes) {
                    return bytes;
                }
            }
            if (cur.getWidth() <= 320) {
                break;
            }
            cur = resize(cur, Math.max(320, Math.round(cur.getWidth() * 0.8f)));
        }
        return best;   // 实在压不下来就用最小的那份
    }

    /** 把页面上的图片地址解析成磁盘路径；非法/不支持返回 null */
    private Path resolveSource(String src) {
        if (src == null) {
            return null;
        }
        String s = src.trim();
        if (s.isEmpty() || s.startsWith("http://") || s.startsWith("https://")) {
            return null;
        }
        Matcher m = P_LCMS_FILE.matcher(s);
        if (m.matches()) {
            return inside(uploadDir, m.group(1));
        }
        m = P_ROOM_IMAGE.matcher(s);
        if (m.matches()) {
            Path dir = roomStore.zzzImagesDir(m.group(1));
            return dir == null ? null : inside(dir, m.group(2));
        }
        return null;
    }

    /** 防穿越：只取文件名，并确认结果仍在目标目录内 */
    private static Path inside(Path dir, String rawName) {
        try {
            String safe = Paths.get(rawName).getFileName().toString();
            if (safe.isEmpty() || ".".equals(safe) || "..".equals(safe)) {
                return null;
            }
            Path p = dir.resolve(safe).normalize();
            return p.startsWith(dir) ? p : null;
        } catch (Exception e) {
            return null;
        }
    }
}
