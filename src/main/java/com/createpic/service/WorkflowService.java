package com.createpic.service;

import com.createpic.config.AppProperties;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Agent/工作流 Markdown 文档管理：独立文件 {work-dir}/workflow.md
 */
@Service
public class WorkflowService {

    private final Path file;

    public WorkflowService(AppProperties props) {
        this.file = Path.of(props.getWorkDir(), "workflow.md");
    }

    public String get() {
        try {
            if (!Files.exists(file)) {
                return defaultMd();
            }
            return Files.readString(file);
        } catch (IOException e) {
            return defaultMd();
        }
    }

    public void save(String md) {
        try {
            if (file.getParent() != null) {
                Files.createDirectories(file.getParent());
            }
            Files.writeString(file, md == null ? "" : md);
        } catch (IOException e) {
            throw new RuntimeException("保存工作流文档失败: " + e.getMessage(), e);
        }
    }

    private String defaultMd() {
        return "# CreatePic 图片生成工作流（完整版）\n"
             + "\n"
             + "> 目标：根据「商品信息 + 参考图（可多张）」用 DeepSeek 视觉模型自动生成电商生图提示词（中/英），\n"
             + "> 再喂给多个生图 API 出图，图片直接下载到本地，服务器不留文件。\n"
             + "\n"
             + "## 一、整体流程\n"
             + "1. 配置商品基本信息（大类别，限定生成范围）\n"
             + "2. 上传参考图（可多张：选择/拖拽/Ctrl+V）\n"
             + "3. DeepSeek 视觉模型分析（商品信息 + 需求 + 参考图 + Agent规则）\n"
             + "4. 生成 中文+英文 提示词（对照展示、自动展开、等高）\n"
             + "5. 可修改中文 → 点「翻译」→ DeepSeek 翻译成英文\n"
             + "6. 英文提示词 + 第一张参考图 → 各生图API（图生图）→ 并发出图\n"
             + "7. 图片以 base64 直接返回浏览器下载，服务器不落盘\n"
             + "\n"
             + "## 二、后台喂给 DeepSeek 的数据\n"
             + "\n"
             + "### System（分析指令，三部分拼成）\n"
             + "1. 用户 Agent 规则（data/agent.json）\n"
             + "2. 图片分析指引（有图时自动追加：先分析图片外观/颜色/构图/光影/背景，再围绕图片创作，商品信息仅限定范围）\n"
             + "3. 基础任务指令（中文/英文各一套：要求含主体/背景/光线/材质/风格/构图/画质，只输出提示词）\n"
             + "\n"
             + "### User（商品信息 + 需求）\n"
             + "名称/品类/核心卖点/目标人群/背景偏好/期望风格/图片比例 + 用户本次需求（可空，空则提示重点分析参考图）\n"
             + "\n"
             + "### 参考图（多张，OpenAI 多模态格式）\n"
             + "content = [ {type:text,text:信息}, {type:image_url,url:data:...}, ... ]\n"
             + "支持 jpg/png/gif/webp，单图≤32MiB，单请求最多600张\n"
             + "\n"
             + "### DeepSeek 调用\n"
             + "POST /v1/chat/completions  |  https://api.deepseek.com\n"
             + "model: deepseek-v4-flash-vision-exp（视觉，支持看图）\n"
             + "temperature: 0.7（生成）0.3（翻译） | max_tokens: 500/800\n"
             + "\n"
             + "## 三、输出\n"
             + "- 中文提示词（左，可修改）+ 英文提示词（右，用于生图），两框等高\n"
             + "- 翻译：中文→英文（DeepSeek）\n"
             + "- 生图：英文提示词 + 第一张参考图（图生图）→ 并发生图API\n"
             + "\n"
             + "## 四、数据文件\n"
             + "- data/apis.json      API配置（分析+生图，脱敏，一个模型只启用一个）\n"
             + "- data/profiles.json  多商品基本信息（名称必填）\n"
             + "- data/agent.json     Agent分析规则\n"
             + "- data/workflow.md    本文档\n"
             + "\n"
             + "## 五、失败兜底\n"
             + "- 分析API未配/失败 → 退回规则版提示词\n"
             + "- 单个生图API失败 → 不影响其他\n"
             + "- 无启用生图API → 提示去API配置添加\n";
    }
}
