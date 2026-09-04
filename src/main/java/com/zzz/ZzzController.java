package com.zzz;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseBody;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 剪贴板中转模块：
 * 电脑端打开 /zzz 输入文字 → 自动保存到本地文件 → 手机端打开同一页面一键复制。
 */
@Controller
public class ZzzController {

    private final Path textFile;

    public ZzzController(@Value("${zzz.work-dir:./data/zzz}") String workDir) throws Exception {
        Path dir = Paths.get(workDir).toAbsolutePath().normalize();
        Files.createDirectories(dir);
        this.textFile = dir.resolve("text.txt");
        if (!Files.exists(textFile)) {
            Files.writeString(textFile, "", StandardCharsets.UTF_8);
        }
    }

    /** 页面入口 */
    @GetMapping({"/zzz", "/zzz/"})
    public String page() {
        return "forward:/zzz/index.html";
    }

    /** 读取当前文字 */
    @GetMapping("/api/zzz/text")
    @ResponseBody
    public Map<String, Object> getText() throws Exception {
        return textInfo(Files.readString(textFile, StandardCharsets.UTF_8));
    }

    /** 保存文字（输入变化时前端自动调用） */
    @PostMapping("/api/zzz/text")
    @ResponseBody
    public synchronized Map<String, Object> saveText(@RequestBody Map<String, String> body) throws Exception {
        String text = body == null ? "" : body.getOrDefault("text", "");
        Files.writeString(textFile, text, StandardCharsets.UTF_8);
        return textInfo(text);
    }

    private Map<String, Object> textInfo(String text) throws Exception {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("text", text);
        m.put("updatedAt", Files.getLastModifiedTime(textFile).toMillis());
        m.put("saved", true);
        return m;
    }
}
