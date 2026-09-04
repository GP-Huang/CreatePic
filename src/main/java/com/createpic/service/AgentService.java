package com.createpic.service;

import com.createpic.config.AppProperties;
import com.createpic.model.AgentConfig;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Agent 分析规则持久化：保存到 {work-dir}/agent.json
 */
@Service
public class AgentService {

    private final Path file;
    private final ObjectMapper mapper = new ObjectMapper();

    public AgentService(AppProperties props) {
        this.file = Path.of(props.getWorkDir(), "agent.json");
    }

    public AgentConfig get() {
        try {
            if (!Files.exists(file)) {
                return new AgentConfig();
            }
            return mapper.readValue(file.toFile(), AgentConfig.class);
        } catch (IOException e) {
            return new AgentConfig();
        }
    }

    public AgentConfig save(AgentConfig c) {
        try {
            if (file.getParent() != null) {
                Files.createDirectories(file.getParent());
            }
            mapper.writerWithDefaultPrettyPrinter().writeValue(file.toFile(), c);
            return c;
        } catch (IOException e) {
            throw new RuntimeException("保存规则失败: " + e.getMessage(), e);
        }
    }
}
