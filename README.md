# CreatePic — 多 AI 生图服务

> 原图 + 你的需求 → 拆分需求 → 生成提示词 → 调用 4 套 AI 生图 → 返回图片

## 架构

```
[用户上传原图 + 文字需求]
        ↓
[需求拆分模块]  —— 把"我想怎么干"拆成结构化步骤
        ↓
[提示词生成模块] —— 按步骤生成各 AI 的提示词（含风格/光影/构图/负面词）
        ↓
[4 套 AI Provider]（可插拔）
   ├─ Provider A
   ├─ Provider B
   ├─ Provider C
   └─ Provider D
        ↓
[返回生成的图片（本地存储/直传）]
```

## 技术栈

- Spring Boot 3.3 + Java 17 + Maven
- WebFlux（异步调用 AI API）
- Thumbnailator（图片处理）

## 快速开始（本地）

```powershell
cd CreatePic
mvn spring-boot:run
# 或打包
mvn clean package -DskipTests
java -jar target/createpic-0.1.0.jar
```

## 接口

见 `docs/api.md`（TODO：随开发补充）

## 配置

见 `src/main/resources/application.yml`，4 套 AI 的 key 用环境变量注入。
