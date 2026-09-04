package com.jihuapic.store;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jihuapic.model.JihuaTask;
import com.jihuapic.model.PointsAccount;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/**
 * 极画模块的本地存储：任务记录 + 积分账户，JSON 文件持久化到 ./data/jihua
 */
@Component
public class JihuaStore {

    private final ObjectMapper mapper = new ObjectMapper();
    private final Path dir;
    private final File tasksFile;
    private final File accountFile;

    private final List<JihuaTask> tasks = new ArrayList<>();
    private PointsAccount account = new PointsAccount();

    public JihuaStore(@Value("${jihua.work-dir:./data/jihua}") String workDir) {
        this.dir = Paths.get(workDir).toAbsolutePath().normalize();
        this.tasksFile = dir.resolve("tasks.json").toFile();
        this.accountFile = dir.resolve("account.json").toFile();
    }

    @PostConstruct
    public void init() throws Exception {
        Files.createDirectories(dir);
        Files.createDirectories(dir.resolve("images"));
        if (tasksFile.exists()) {
            List<JihuaTask> loaded = mapper.readValue(tasksFile, new TypeReference<List<JihuaTask>>() {});
            tasks.addAll(loaded);
        }
        if (accountFile.exists()) {
            account = mapper.readValue(accountFile, PointsAccount.class);
        }
    }

    public Path getImagesDir() {
        return dir.resolve("images");
    }

    public synchronized List<JihuaTask> getTasks() {
        return new ArrayList<>(tasks);
    }

    public synchronized JihuaTask getTask(String id) {
        return tasks.stream().filter(t -> t.getId().equals(id)).findFirst().orElse(null);
    }

    public synchronized void addTask(JihuaTask task) {
        tasks.add(0, task);
        saveTasks();
    }

    public synchronized PointsAccount getAccount() {
        return account;
    }

    public synchronized void saveAccount() {
        try {
            mapper.writerWithDefaultPrettyPrinter().writeValue(accountFile, account);
        } catch (Exception e) {
            throw new RuntimeException("保存积分账户失败: " + e.getMessage(), e);
        }
    }

    private void saveTasks() {
        try {
            mapper.writerWithDefaultPrettyPrinter().writeValue(tasksFile, tasks);
        } catch (Exception e) {
            throw new RuntimeException("保存任务记录失败: " + e.getMessage(), e);
        }
    }
}
