package com.zzz;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Stream;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseBody;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * 文字中转站：
 * 电脑端打开 /zzz 输入文字 → 自动保存到本地文件 → 手机端打开同一页面一键复制。
 * （文件中转站见 {@link ZzzFileController}）
 */
@Controller
public class ZzzTextController {

    private static final Logger log = LogManager.getLogger(ZzzTextController.class);

    /** 纪念文字：文件超过 3 小时未更新时自动写回 */
    private static final String DEFAULT_TEXT = """
      ╔═══════════════════════╗
      ║         ☀ 阳光下的一张自拍 ☀          ║
      ║                                                      ║
      ║          ⌐—¬          ✿✿                   ║
      ║          (^▽^)        (^_^)                  ║
      ║        ╱███╲         ╱███╲              ║
      ║       █████           █████            ║
      ║       █████           █████            ║
      ║   橄榄绿厚外套     白衣红边汉服      ║
      ║      ═══╪═══          ═══╪═══     ║
      ║            ║║                 ║║                ║
      ╚═══════════════════════╝
        ⌐—¬ 面带微笑     ✿✿ 金发饰·红花
        ~~~~~~~~ 地面落叶 ~~~~~~~~
""";

    private final Path textFile;
    private final RoomStore roomStore;

    public ZzzTextController(@Value("${zzz.work-dir:./data/zzz}") String workDir,
                             RoomStore roomStore) throws Exception {
        Path dir = Paths.get(workDir).toAbsolutePath().normalize();
        Files.createDirectories(dir);
        this.textFile = dir.resolve("text.txt");
        this.roomStore = roomStore;
        // 首次启动或文件为空时，先写入纪念文字
        if (!Files.exists(textFile) || Files.size(textFile) == 0) {
            Files.writeString(textFile, DEFAULT_TEXT, StandardCharsets.UTF_8);
            log.info("文字中转站初始化：首次启动，已写入纪念文字，文件：{}", this.textFile);
        } else {
            log.info("文字中转站初始化，文件：{}", this.textFile);
        }
    }

    /** 首页直接进入老文字中转站 */
    @GetMapping({"/", "/zzz", "/zzz/"})
    public String page() {
        return "forward:/zzz/index.html";
    }

    /** 房间文字中转站页面 */
    @GetMapping("/{room}/zzz")
    public Object roomPage(@PathVariable String room) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        return "forward:/zzz/index.html";
    }

    @GetMapping("/{room}/zzz/")
    public Object roomPageSlash(@PathVariable String room) {
        return roomPage(room);
    }

    @GetMapping("/{room}/zzz/index.html")
    public Object roomPageIndex(@PathVariable String room) {
        return roomPage(room);
    }

    /** 房间商城页面 */
    @GetMapping("/{room}/zzz/merchant.html")
    public Object roomMerchantPage(@PathVariable String room) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        return "forward:/zzz/merchant.html";
    }

    /** 房间地址库页面 */
    @GetMapping("/{room}/zzz/address.html")
    public Object roomAddressPage(@PathVariable String room) {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        return "forward:/zzz/address.html";
    }

    /** 读取当前文字 */
    @GetMapping("/api/zzz/text")
    @ResponseBody
    public Map<String, Object> getText() throws Exception {
        try {
            String text = Files.readString(textFile, StandardCharsets.UTF_8);
            return textInfo(textFile, text);
        } catch (Exception e) {
            log.error("读取文字失败", e);
            throw e;
        }
    }

    /** 保存文字（输入变化时前端自动调用） */
    @PostMapping("/api/zzz/text")
    @ResponseBody
    public synchronized Map<String, Object> saveText(@RequestBody Map<String, String> body) throws Exception {
        try {
            String text = body == null ? "" : body.getOrDefault("text", "");
            Files.writeString(textFile, text, StandardCharsets.UTF_8);
            if (!text.isEmpty()) {
                log.info("保存文字：{}", text);
            }
            return textInfo(textFile, text);
        } catch (Exception e) {
            log.error("保存文字失败", e);
            throw e;
        }
    }

    /** 房间：读取文字 */
    @GetMapping("/{room}/api/zzz/text")
    @ResponseBody
    public Object roomGetText(@PathVariable String room) throws Exception {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        Path f = roomTextFile(room);
        if (!Files.exists(f)) {
            Files.writeString(f, "", StandardCharsets.UTF_8);
        }
        return textInfo(f, Files.readString(f, StandardCharsets.UTF_8));
    }

    /** 房间：保存文字 */
    @PostMapping("/{room}/api/zzz/text")
    @ResponseBody
    public synchronized Object roomSaveText(@PathVariable String room,
                                            @RequestBody Map<String, String> body) throws Exception {
        if (!roomStore.exists(room)) {
            return RoomStore.notFound(room);
        }
        String text = body == null ? "" : body.getOrDefault("text", "");
        Path f = roomTextFile(room);
        Files.writeString(f, text, StandardCharsets.UTF_8);
        if (!text.isEmpty()) {
            log.info("保存文字（房间 {}）：{}", room, text);
        }
        return textInfo(f, text);
    }

    private Path roomTextFile(String room) {
        return roomStore.zzzDir(room).resolve("text.txt");
    }

    /** 每 3 小时检查一次：老文件与各房间 text.txt 超过 3 小时未更新则写回纪念文字 */
    @Scheduled(fixedRate = 3 * 60 * 60 * 1000L)
    public synchronized void refreshDefaultText() {
        refreshOne(textFile);
        try (Stream<Path> stream = Files.list(roomStore.baseDir())) {
            stream.filter(Files::isDirectory).forEach(r -> refreshOne(r.resolve("zzz").resolve("text.txt")));
        } catch (Exception e) {
            log.warn("遍历房间失败（下次再试）", e);
        }
    }

    private void refreshOne(Path t) {
        try {
            if (!Files.exists(t) || Files.size(t) == 0) {
                return;
            }
            long age = System.currentTimeMillis() - Files.getLastModifiedTime(t).toMillis();
            if (age >= 3 * 60 * 60 * 1000L) {
                Files.writeString(t, DEFAULT_TEXT, StandardCharsets.UTF_8);
                log.info("文字超过 3 小时未更新，已写回纪念文字：{}", t);
            }
        } catch (Exception e) {
            log.warn("检查/写回纪念文字失败（下次再试）：{}", t, e);
        }
    }

    private Map<String, Object> textInfo(Path f, String text) throws Exception {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("text", text);
        m.put("updatedAt", Files.getLastModifiedTime(f).toMillis());
        m.put("saved", true);
        return m;
    }
}
