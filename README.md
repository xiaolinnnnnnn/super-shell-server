# SuperShell Server

> AI 驱动的 SSH 智能运维后端 —— 在同一个 SSH 会话上，既给人一个可交互的 Web 终端，也给大模型一双真正能敲命令的手。

SuperShell 把「SSH 连接管理 + 交互式 PTY 终端 + 大模型 Agent」三条能力打通：用户在网页终端里敲命令，也可以在聊天框里用自然语言说「帮我看下 nginx 为什么 502」，由后端 Agent 自主决定执行哪些命令、边执行边以 SSE 流把过程和结论推回前端。

---

## 目录

1. [核心能力](#1-核心能力)
2. [技术栈](#2-技术栈)
3. [工程结构](#3-工程结构)
4. [核心链路](#4-核心链路)
5. [接口清单](#5-接口清单)
6. [快速开始](#6-快速开始)
7. [配置说明](#7-配置说明)
8. [数据模型](#8-数据模型)
9. [测试](#9-测试)
10. [已知限制](#10-已知限制)

---

## 1. 核心能力

### 1.1 SSH 连接管理

- 连接配置的增删改查（`host / port / username / 密码或私钥 / 超时 / keepalive / 启动命令`）
- 密码经 `AES-256-GCM`（`infrastructure/security/PasswordEncryptor`）加密后入库，`encrypted` 字段标记加密状态
- 独立的 `connect / disconnect` 接口，维护 JSch `Session` 生命周期

### 1.2 交互式终端

- 基于 JSch `ChannelShell` 打开 PTY，支持 `cols/rows` 尺寸协商与 `resize`
- **双缓冲区**设计：前端轮询走 `frontBuffer`，AI 执行命令走 `aiCommandBuffer`，由 `aiCommandMode` 开关切换，互不吞数据
- 输出清洗：去除 ANSI 控制符、命令回显与 shell prompt，`wait/notifyAll` 唤醒等待方

### 1.3 AI 对话（Agent）

- 智能体配置列表、会话创建、同步对话、**SSE 流式对话**
- 流式事件包含 `text / tool_call / tool_result / done / error` 与心跳，前端可逐帧渲染「模型思考 → 执行命令 → 输出结果」
- 唯一注册给模型的执行入口是 `SshExecuteAdkTool.executeCommand`，带危险命令正则拦截

### 1.4 Agent 装配与多 Agent 派发

- **军械库（Armory）**：应用启动完成（`ApplicationReadyEvent`）后，把 `agent/*.yml` 中的声明装配成 ADK `LlmAgent` + `Runner`，并按 `agentId` 注册为 Spring Bean
- 单 Agent 编排节点链 + 多 Agent 协同：`SubAgentDispatchTool`（单点）、`BatchSubAgentDispatchTool`（批量）、`DynamicPlanDispatchTool`（先规划再派发）

### 1.5 上下文工程

- 会话历史（`ChatContextService` + 多个 `ContextProvider` / `MessageReducer`）
- 长期记忆两阶段召回（`LongTermMemoryService`）、规则 + LLM 双路意图识别（`IntentService`）
- 动态 Prompt 组装与里程碑识别（`PromptService` / `MilestoneTracker`）

### 1.6 自研 ReAct 引擎（`case` 模块）

自主掌控循环的 `RootNode → AiCallNode → ToolCallNode → LoopDecisionNode → UserFeedbackNode` 责任链，用于需要外部可见「调了哪个工具、参数是什么」的场景。**当前仅在测试中驱动，没有对外 HTTP 入口。**

---

## 2. 技术栈

| 分类 | 技术 | 版本 | 用途 |
| --- | --- | --- | --- |
| 语言 / 运行时 | Java | 17 | 语言与虚拟机 |
| 基础框架 | Spring Boot | 3.4.3 | Web、配置、启动 |
| 模型抽象 | Spring AI | 1.1.8（BOM） | `OpenAiChatModel`、`ToolCallback` |
| Agent 框架 | Google ADK | 1.2.0 | `Runner`、`LlmAgent`、`Session`、`Event`、`BaseTool` |
| Agent 扩展 | google-adk-spring-ai / contrib-langchain4j | 1.2.0 / 0.2.0 | ADK 与 Spring AI、LangChain4j 的桥接 |
| LLM 工具链 | LangChain4j | 1.4.0（BOM） | 由 ADK 扩展间接使用 |
| 技能书 | spring-ai-agent-utils | 0.4.2 | `SkillsTool`，把 `SKILL.md` 目录变成模型工具 |
| 设计模式脚手架 | xfg-wrench-starter-design-framework | 3.0.0 | 树形路由：装配链与 ReAct 引擎 |
| 持久层 | MyBatis Spring Boot Starter | 3.0.4 | DAO / Mapper XML |
| 数据库 | MySQL | 8.x（驱动 8.0.28） | 连接、会话、消息、记忆 |
| 连接池 | HikariCP | Spring Boot 托管 | `maximum-pool-size=25` |
| SSH | JSch | 0.1.54 | `Session` / `ChannelShell` |
| 工具库 | Guava / Fastjson / commons-lang3 / Lombok | 32.1.3-jre / 2.0.28 / 3.9 / 1.18.38 | 通用能力 |

> JSch 0.1.54 上游已停更，不支持 `rsa-sha2-*`，连接 OpenSSH ≥ 8.8 的机器可能只表现为 `connect()` 返回 false。升级路径见 `docs/source-walkthrough/08-配置启动与部署工作流.md`。

---

## 3. 工程结构

### 3.1 模块与职责

根 `pom.xml` 聚合 7 个 module：

| 模块 | 职责 | 关键内容 |
| --- | --- | --- |
| `super-shell-server-api` | 对外接口契约 | `IAgentService`、`ISshConnectionService`、`ISshTerminalService`、16 个 DTO、`Response<T>` |
| `super-shell-server-types` | 最底层公共类型 | `ResponseCode`、`AppException`、`Constants` |
| `super-shell-server-domain` | 领域层（`shell` + `agent` 两大域） | 实体/值对象/领域服务/端口接口/军械库装配链；`business` 为脚手架预留空域 |
| `super-shell-server-case` | 业务编排组件层 | 自研 ReAct 引擎（`IAIAgentReActServiceCase` + 5 个节点） |
| `super-shell-server-infrastructure` | 基础设施层 | JSch 端口实现、`TerminalSessionPort`（双缓冲）、Repository、DAO/PO/Mapper、`PasswordEncryptor` |
| `super-shell-server-trigger` | 触发器层 | `AgentServiceController`、`SshConnectionController`、`SshTerminalController` |
| `super-shell-server-app` | 启动器与装配 | `Application`、`AiAgentAutoConfig`、`ThreadPoolConfig`、`application*.yml`、`agent/*.yml` |

### 3.2 依赖方向

```
        app ──→ trigger ──→ api
         │         │
         │         v
         ├──────→ case ──→ domain ──→ types
         │                     ▲
         └──────→ infrastructure ┘  (实现 domain 的 adapter 接口)
```

- `domain` 只依赖 `types` 与框架库，**不依赖 `api`**，因此 DTO ↔ Entity 的转换发生在 Controller 层
- `trigger` 显式依赖 `domain`，HTTP 层直接调用领域服务（本工程把经典四层压成三层）
- `infrastructure` 反向实现 `domain` 的 `ISshSessionPort` / `ITerminalSessionPort` / Repository 接口（依赖倒置），换 SSH 实现或换数据库只动这一层

### 3.3 源码目录

```
super-shell-server/
├── super-shell-server-api/              # 接口契约 + DTO + Response
├── super-shell-server-types/            # 枚举 / 异常 / 常量
├── super-shell-server-domain/
│   └── src/main/java/com/xiaolin/domain/
│       ├── shell/                       # SSH 连接与终端域
│       │   ├── adapter/{port,repository}
│       │   ├── model/{entity,valobj}
│       │   └── service/{connection,terminal}
│       ├── agent/                       # Agent 域：chat/context/memory/intent/prompt + armory
│       └── business/                    # 预留空域（仅 package-info）
├── super-shell-server-case/             # ReAct 编排引擎
├── super-shell-server-infrastructure/   # 端口实现 / 仓储 / DAO / 加密
├── super-shell-server-trigger/          # HTTP 入口
├── super-shell-server-app/              # 启动模块（含 Dockerfile 与部署脚本）
└── docs/                                # 全链路源码讲解、SQL、dev-ops、prompt
```

---

## 4. 核心链路

一次「AI 帮我排查 nginx 502」的完整旅程：

```
[前端]  POST /api/v1/chat_stream  {agentId, userId, sessionId, message, terminalSessionId}
   │
[trigger] AgentServiceController.chatStream
   │  ① new ResponseBodyEmitter(10min) + 15s 心跳线程
   │  ② 绑定 terminalSessionId 到聊天会话
   │  ③ 设置 ThreadLocal / 静态注册表，供工具线程取用
   ▼
[domain] ChatService.handleMessageStream
   │  ① DefaultArmoryFactory 取出该 agentId 的 Runner
   │  ② 取/建 ADK Session，并写入 state["terminalSessionId"]
   │  ③ runner.runAsync(...) → Flowable<Event>
   ▼
[ADK] Runner → LlmAgent(sshOperator) → OpenAiChatModel.stream(...)
   │  模型返回 tool_call: executeCommand("tail -n 200 /var/log/nginx/error.log")
   ▼
[domain] SshExecuteAdkTool.executeCommand
   │  ① 解析终端会话（ThreadLocal → 注册表 → session.state 三级兜底）
   │  ② 危险命令校验 → ③ 执行 → ④ 发布工具事件
   ▼
[infrastructure] TerminalSessionPort → JSch ChannelShell → 远端执行
   ▼
[SSE] text / tool_call / tool_result / done 逐帧回推前端
```

三个「都叫 sessionId」的概念，先钉牢：

| 概念 | 创建方式 | 存储 | 用途 |
| --- | --- | --- | --- |
| SSH Connection（`connectionId`） | `POST /api/v1/ssh/create_connection` | MySQL `ssh_connection` + `ssh_connection_config` | 一台服务器的登录信息 |
| SSH Terminal Session（`sessionId`） | `POST /api/v1/ssh/terminal/open` | 内存 `ConcurrentHashMap` | 一个真实 PTY 通道 |
| Chat Session（`sessionId`） | `POST /api/v1/create_session` | ADK SessionService + MySQL `chat_session` | 一轮对话的事件容器 |

---

## 5. 接口清单

所有接口返回统一结构：

```json
{ "code": "0000", "info": "成功", "data": {} }
```

错误码：`0000` 成功、`0001` 未知失败、`0002` 非法参数、`0003` 不存在的方法、`E0001` 智能体 ID 不存在、`E0002` 智能体 MCP 配置不在可加载范围。

### 5.1 AI 对话（`/api/v1/`）

| 方法 | 路径 | 说明 | 入参 |
| --- | --- | --- | --- |
| GET | `/api/v1/query_ai_agent_config_list` | 查询已装配智能体列表 | - |
| POST | `/api/v1/create_session` | 创建会话 | `CreateSessionRequestDTO{agentId,userId}` |
| GET | `/api/v1/create_session` | 创建会话（GET 便捷版） | `agentId`、`userId` |
| POST | `/api/v1/chat` | 同步对话 | `ChatRequestDTO{agentId,userId,sessionId,message}` |
| POST | `/api/v1/chat_stream` | **SSE 流式对话** | `ChatRequestDTO{...,terminalSessionId}` |

`chat_stream` 事件协议（每帧一行 JSON）：

| event | 载荷 | 含义 |
| --- | --- | --- |
| `text` | `content`、`fullText` | 模型增量文本 |
| `tool_call` | `toolCallId`、`toolName`、`status` | 模型决定执行命令 |
| `tool_result` | `toolCallId`、`content`、`status` | 命令输出 |
| `round_end` | `stepInfo{currentStep,maxSteps,shouldContinue,totalToolCalls}` | 一轮 ReAct 循环结束 |
| `done` | `content`（纯文本回复）、`result`（步数/工具调用数等统计） | 本轮结束 |
| `error` | `content` | 异常信息 |
| （注释帧） | `: heartbeat` | 每 15 秒保活 |

`chat` / `chat_stream` 均由 case 层的 ReAct 引擎承载（`IAIAgentReActServiceCase`），trigger 只做入参补全与异常封装。

### 5.2 SSH 连接（`/api/v1/ssh`）

| 方法 | 路径 | 说明 | 入参 |
| --- | --- | --- | --- |
| POST | `/create_connection` | 新增连接 | `SshConnectionRequestDTO` |
| POST | `/update_connection` | 修改连接 | `SshConnectionRequestDTO{connectionId,...}` |
| POST | `/delete_connection` | 删除连接 | `connectionId` |
| GET | `/get_connection` | 查询详情 | `connectionId` |
| GET | `/connection_list` | 查询列表 | `userId`（默认 `default`） |
| POST | `/connect` | 建立 SSH 连接 | `connectionId` |
| POST | `/disconnect` | 断开 SSH 连接 | `connectionId` |

`SshConnectionRequestDTO` 字段：`connectionId`、`connectionName`、`host`、`port`、`username`、`authType`、`password`、`privateKey`、`userId`、`connectTimeout`、`keepaliveInterval`、`startupCommand`、`compression`、`strictHostKeyCheck`。

### 5.3 交互终端（`/api/v1/ssh/terminal`）

| 方法 | 路径 | 说明 | 入参 | 出参 |
| --- | --- | --- | --- | --- |
| POST | `/open` | 打开 PTY 终端 | `{connectionId,cols,rows}` | `{sessionId,connectionId,initialOutput}` |
| POST | `/exec` | 执行一条命令并等待结束 | `{sessionId,command}` | `{output}` |
| POST | `/write` | 写入原始按键 | `{sessionId,input}` | - |
| GET | `/read` | 轮询增量输出 | `sessionId` | `{output}` |
| POST | `/resize` | 调整终端尺寸 | `{sessionId,cols,rows}` | - |
| POST | `/close` | 关闭终端 | `sessionId` | - |

---

## 6. 快速开始

### 6.1 环境要求

| 依赖 | 版本 |
| --- | --- |
| JDK | 17 |
| Maven | 3.6+ |
| MySQL | 8.x |
| 大模型网关 | 兼容 OpenAI Chat Completions 协议（默认 DeepSeek） |

### 6.2 外部配置

数据库账号、模型密钥等敏感项不写入配置文件，统一通过 `SUPER_SHELL_*` 外部注入（本地用 IDEA 的 VM options 写 `-DSUPER_SHELL_XXX=值`，部署用环境变量）

### 6.3 建库

```bash
mysql -uroot -p < docs/dev-ops/mysql/sql/super_shell.sql
```

脚本会建库 `super_shell`（utf8mb4）并创建 8 张表。本地已有旧库可参考 `docs/dev-ops/mysql/bak/` 下的演进脚本。

### 6.4 启动

```bash
mvn clean package -Dmaven.test.skip=true
java -jar super-shell-server-app/target/super-shell-server.jar
```

或直接在 IDE 运行 `com.xiaolin.Application`。启动日志出现 `Ai Agent 智能体装配 ...` 表示智能体已装配完成。服务地址：`http://127.0.0.1:8091`。

### 6.5 打包注意事项

`super-shell-server-app/pom.xml` 的 surefire 配置为 `includes=**/*Test.java` + `skipTests=false` + `testFailureIgnore=false`，意味着 **`mvn package` 会执行全部测试**，其中：

- `SshAgentMvpTest` / `SshAgentReActTest` 需要 `src/test/resources/ssh-config.local`（从 `ssh-config.local_bak` 复制并填真实服务器）与可用的模型密钥
- `SshSessionPortManualTest` 会读控制台输入并连真机，在无人值守构建中会挂起

因此打包统一使用 `-Dmaven.test.skip=true`（连编译一起跳过），而不是 `-DskipTests`。

### 6.6 Docker

```bash
cd super-shell-server-app
sh build.sh                                   # docker build -t system/super-shell-server:1.0 .
docker run -p 8091:8091 \
  -e SUPER_SHELL_DB_HOST=host.docker.internal \
  -e SUPER_SHELL_DB_PASSWORD=*** \
  -e SUPER_SHELL_AI_API_KEY=*** \
  system/super-shell-server:1.0
```

镜像基于 `openjdk:17-jdk-slim`，时区 `PRC`，入口 `java -jar $JAVA_OPTS /super-shell-server.jar $PARAMS`。编排文件：`docs/dev-ops/docker-compose-app.yml`（应用 + nginx 静态页）、`docs/dev-ops/docker-compose-environment.yml`（MySQL / Redis / phpMyAdmin 本地环境）。

---

## 7. 配置说明

### 7.1 Profile

`application.yml` 默认激活 `dev`：

| 文件 | 端口 | 用途 |
| --- | --- | --- |
| `application-dev.yml` | 8091 | 本地开发，导入 `agent/ssh-agent.yml` |
| `application-test.yml` | 8091 | 测试环境 |
| `application-prod.yml` | 8091 | 生产环境 |

关键项：数据源（Hikari，`minimum-idle=15`、`maximum-pool-size=25`）、MyBatis（`mapper-locations=classpath:/mybatis/mapper/*.xml`）、日志（`logback-spring.xml`，输出到 `./data/log/`）、线程池（核心 20 / 最大 50 / 队列 5000 / `CallerRunsPolicy`）。

### 7.2 智能体配置

智能体的全部「灵魂」都在 `super-shell-server-app/src/main/resources/agent/*.yml`：

| 文件 | 说明 |
| --- | --- |
| `ssh-agent.yml` | **SSH 运维主智能体**（`agentId=100000`），父 Agent `sshOperator` + 子 Agent `sshDiagnosisAgent`、`sshChangeAgent` |
| `only-one-agent.yml` / `test-agent.yml` / `demo.yml` / `parallel_research_app.yml` | 单 Agent、测试、并行示例 |

通过 `spring.config.import` 选择要加载的 agent 配置（dev 默认加载 `ssh-agent.yml`）。YAML 中可配项：模型网关（`base-url`、`api-key`、`completions-path`）、模型与 `reasoning-effort`、MCP 工具（`local` / `sse` / `stdio`）、Skills 技能书、多级 Agent 与 `instruction`、`output-key`、Runner 与插件。

---

## 8. 数据模型

`docs/dev-ops/mysql/sql/super_shell.sql` 定义 8 张表：

| 表 | 说明 | 有 DAO |
| --- | --- | --- |
| `ssh_connection` | SSH 连接主表 | ✅ |
| `ssh_connection_config` | 连接扩展配置（超时 / keepalive / 启动命令等） | ✅ |
| `chat_session` | 聊天会话 | ✅ |
| `chat_message` | 会话消息 | ✅ |
| `chat_milestone` | 关键事件（里程碑） | ✅ |
| `long_term_memory` | 长期记忆 | ✅ |
| `core_memory` | 核心记忆 | ⬜ 预留 |
| `ssh_session_log` | 终端会话日志 | ⬜ 预留 |

表结构设计图：`docs/draw.io/super_shell-table-design.drawio`。

---

## 9. 测试

| 位置 | 内容 | 运行要求 |
| --- | --- | --- |
| `super-shell-server-domain/src/test` | 4 个纯单元测试（`PlanParserTest`、`PlanValidatorTest`、`SubAgentDispatchServiceTest`、`DynamicAgentOrchestratorTest`） | 无需外部依赖，可直接跑绿 |
| `super-shell-server-app/src/test` | 18 个类：ADK 编排示例、领域服务集成测试、DAO 测试、端到端 harness、手工测试 | 多数需 DB + 模型密钥 |

推荐命令：

```bash
# 纯单元测试（推荐日常使用）
mvn -q -am -pl super-shell-server-domain test

# 全量测试（需先准备 ssh-config.local 与真实服务器）
mvn test
```

测试类逐个方法的讲解见 `docs/source-walkthrough/09-测试与验证.md`。

---

## 10. 已知限制

1. **只能单进程运行**：终端会话、SSH `Session`、ADK Session、事件监听器全部是内存态 `ConcurrentHashMap`，多副本会因会话不共享而错乱。要做水平扩展需先把会话外置到 Redis。
2. **ReAct 引擎无 HTTP 入口**：`case` 模块当前只被测试驱动，意图识别 / 长期记忆 / 里程碑在线上主链路中尚未接入。
3. **JSch 版本陈旧**：0.1.54 不支持 `rsa-sha2-*`，连接较新 OpenSSH 服务器可能失败。
4. **敏感配置强依赖外部注入**：未提供 `SUPER_SHELL_*`（VM options 或环境变量）时，启动或调用会失败，属预期行为。

---

## License

Apache License 2.0
