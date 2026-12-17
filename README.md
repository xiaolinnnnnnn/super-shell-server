# SuperShell Server

> AI 驱动的 SSH 智能运维后端 —— 在同一个 SSH 会话上，既给人一个可交互的终端，也给大模型一双真正能敲命令的手。

SuperShell 是面向 SSH 运维场景的后端服务：管理 SSH 连接、提供可交互的 PTY 终端，并把大模型 Agent 接到同一个 SSH 会话上。用户既可以在终端里手动敲命令，也可以用自然语言描述诉求（如「排查 nginx 为什么 502」），由 Agent 自主决定执行哪些命令，并通过 SSE 流把执行过程与结论实时推回前端。

---

## 目录

1. [核心能力](#1-核心能力)
2. [技术栈](#2-技术栈)
3. [工程结构](#3-工程结构)
4. [接口概览](#4-接口概览)
5. [快速开始](#5-快速开始)
6. [配置说明](#6-配置说明)
7. [数据模型](#7-数据模型)
8. [已知限制](#8-已知限制)

---

## 1. 核心能力

- **SSH 连接管理**：连接信息与高级配置（超时 / keepalive / 启动命令 / 压缩 / 主机指纹校验）的增删改查；支持密码与私钥两种认证方式（私钥支持粘贴内容、本机绝对路径、口令）；凭据经 AES-256-GCM 加密后入库；提供不改变连接状态、不落库的连通性探测。
- **交互式终端**：基于 JSch `ChannelShell` 的 PTY 会话，支持打开、写入、增量读取、调整尺寸、单条命令执行与关闭；前端轮询与 AI 执行输出使用独立缓冲，互不干扰；输出清洗（ANSI 控制符、回显、prompt）与闲置会话回收。
- **AI 对话**：智能体列表查询、会话创建 / 列表 / 重命名 / 删除、消息分页查询、同步对话与 SSE 流式对话、终止当前轮次；流式事件覆盖思考过程、子智能体派发、文本增量、工具调用与结果、轮次结束与异常。
- **智能体装配与编排**：应用启动时将 `agent/*.yml` 中的声明装配为 ADK `LlmAgent` + `Runner`，以 `agentId` 为 Bean 名注册；支持单 Agent、Loop / Parallel / Sequential 工作流、子智能体派发与动态任务规划；模型、MCP 工具、Skills 技能书均在 YAML 中声明。
- **上下文与记忆**：会话历史组装与裁剪、长期记忆召回、规则 + LLM 双路意图识别、动态 Prompt 与里程碑。
- **自研 ReAct 引擎**：`case` 层以责任链（根节点 → 模型调用 → 工具调用 → 循环判定 → 用户反馈）驱动对话，`/chat` 与 `/chat_stream` 统一由它承载，并带步数、工具调用数、取消信号等护栏。

## 2. 技术栈

| 分类 | 技术 | 版本 | 用途 |
| --- | --- | --- | --- |
| 语言 / 运行时 | Java | 17 | 语言与虚拟机 |
| 基础框架 | Spring Boot | 4.0.5 | Web、配置、启动（Jakarta EE 10 / Spring Framework 7） |
| 模型抽象 | Spring AI | 2.0.1（BOM） | `OpenAiChatModel`、`ToolCallback`、MCP 客户端 |
| Agent 框架 | Google ADK | 1.15.0 | `Runner`、`LlmAgent`、`Session`、`Event`、`BaseTool` |
| Agent 扩展 | google-adk-spring-ai / google-adk-contrib-langchain4j | 1.15.0 / 0.2.0 | ADK 与 Spring AI、LangChain4j 的桥接 |
| LLM 工具链 | LangChain4j | 1.4.0（BOM） | 由 ADK 扩展间接使用 |
| 技能书 | spring-ai-agent-utils | 0.4.2 | `SkillsTool`，把 `SKILL.md` 目录变成模型工具 |
| 设计模式脚手架 | xfg-wrench-starter-design-framework | 3.0.0-thin | 树形路由：装配链与 ReAct 引擎（瘦包，仅保留 `cn.bugstack.wrench.**`） |
| 持久层 | MyBatis Spring Boot Starter | 4.0.1 | DAO / Mapper XML |
| 数据库 | MySQL | 8.x（驱动 8.0.28） | 连接、会话、消息、记忆 |
| 连接池 | HikariCP | Spring Boot 托管 | 默认最大 25 连接 |
| SSH | JSch（mwiede 维护版） | 0.2.21 | `Session` / `ChannelShell`，支持 OpenSSH 新格式与 ed25519 |
| 工具库 | Guava / Fastjson / commons-lang3 / Lombok | 32.1.3-jre / 2.0.28 / 3.9 / Boot 托管 | 通用能力 |

> 说明：
> - 使用 `xfg-wrench-starter-design-framework:3.0.0-thin` 而非 `3.0.0`：后者是内嵌整套依赖的 uber jar，在 Spring Boot 4 下会因 `EnvironmentPostProcessor` 类冲突启动失败。
> - JSch 使用 mwiede 维护版 `com.github.mwiede:jsch:0.2.21`（与原 `com.jcraft:jsch` 同包名），否则无法识别 OpenSSH 新格式私钥与 `rsa-sha2-*`。
> - Spring Framework 7 不再识别 `javax.annotation.Resource`，全仓库统一使用 `jakarta.annotation.Resource`。

## 3. 工程结构

### 3.1 模块与职责

根 `pom.xml` 聚合 7 个模块：

| 模块 | 职责 | 主要内容 |
| --- | --- | --- |
| `super-shell-server-api` | 对外接口契约 | `IAgentApi`、`ISshConnectionApi`、`ISshTerminalApi`、16 个 DTO、统一响应 `Response<T>` |
| `super-shell-server-types` | 最底层公共类型 | `ResponseCode`、`AppException`、`Constants` |
| `super-shell-server-domain` | 领域层（`shell` + `agent` 两个域） | 实体 / 值对象 / 领域服务 / 端口与仓储接口；智能体装配（Armory）、工具、上下文、记忆、意图、Prompt、轮次控制 |
| `super-shell-server-case` | 业务编排层 | 自研 ReAct 引擎（`IAgentReActServiceCase` / `AgentReActServiceCase`、5 个编排节点、事件消费与会话恢复工具） |
| `super-shell-server-infrastructure` | 基础设施层 | JSch 端口实现、终端会话端口（双缓冲）、Repository、DAO / PO / Mapper、密码加解密、私钥解析 |
| `super-shell-server-trigger` | 触发器层 | `AgentController`、`SshConnectionController`、`SshTerminalController` |
| `super-shell-server-app` | 启动与装配 | `Application`、`AiAgentAutoConfig`、线程池与 Guava 配置、`application*.yml`、`agent/*.yml`、`skills/` |

### 3.2 依赖方向

```
        app ──→ trigger ──→ case ──→ domain ──→ types
         │         │          │        ▲
         │         └──→ api ←─┘        │
         └──→ infrastructure ──────────┘
```

- `domain` 只依赖 `types` 与框架库，不依赖 `api`；DTO ↔ Entity 的转换发生在 Controller 层
- `trigger` 直接依赖 `domain` 与 `case`，HTTP 层负责参数补全与异常封装，对话链路委托 `case`
- `infrastructure` 反向实现 `domain` 的端口与仓储接口（依赖倒置），替换 SSH 实现或数据库只动这一层
- `case` 依赖 `api` / `domain` / `types`，不依赖 `infrastructure`

### 3.3 源码目录

```
super-shell-server/
├── super-shell-server-api/              # 接口契约 + DTO + Response
├── super-shell-server-types/            # 响应码 / 异常 / 常量
├── super-shell-server-domain/
│   └── src/main/java/com/xiaolin/domain/
│       ├── shell/                       # SSH 连接与终端域
│       │   ├── adapter/{port,repository}
│       │   ├── model/{entity,valobj}
│       │   └── service/{connection,terminal}
│       └── agent/                       # Agent 域
│           ├── adapter/{port,repository}
│           ├── model/{entity,valobj}
│           └── service/                 # chat / context / memory / intent / prompt / turn
│               └── armory/              # 装配链：node / matter（llm、mcp、skills、tools）/ factory / catalog
├── super-shell-server-case/             # ReAct 编排引擎
│   └── src/main/java/com/xiaolin/cases/
│       ├── IAgentReActServiceCase.java
│       └── react/                       # 引擎实现、节点、工厂、模型与工具
├── super-shell-server-infrastructure/   # 端口实现 / 仓储 / DAO / 安全
├── super-shell-server-trigger/          # HTTP 入口
├── super-shell-server-app/              # 启动模块（含 Dockerfile 与部署脚本）
└── docs/                                # dev-ops（SQL / docker / nginx）、draw.io 设计图、prompt
```

## 4. 接口概览

所有接口返回统一结构，错误码见 `ResponseCode`：

```json
{ "code": "0000", "info": "成功", "data": {} }
```

常用错误码：`0000` 成功、`0001` 未知失败、`0002` 非法参数、`E0001` 智能体 ID 不存在、`E0002` 智能体 MCP 配置不在可加载范围。

### 4.1 AI 对话（`/api/v1/`）

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/query_ai_agent_config_list` | 查询已装配的智能体列表 |
| POST / GET | `/create_session` | 创建会话 |
| POST | `/chat` | 同步对话 |
| POST | `/chat_stream` | SSE 流式对话 |
| GET | `/session_list` | 历史会话列表 |
| GET | `/session_messages` | 会话消息列表（支持游标分页） |
| POST | `/chat_cancel` | 终止当前轮次（幂等） |
| POST | `/delete_session` | 删除会话（级联消息与里程碑） |
| POST | `/rename_session` | 重命名会话 |

`chat_stream` 事件类型：`thinking`、`sub_agent`、`text`、`tool_call`、`tool_result`、`round_end`、`done`、`error`，另有 15 秒心跳注释帧。

### 4.2 SSH 连接（`/api/v1/ssh`）

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/create_connection` | 新增连接 |
| POST | `/update_connection` | 修改连接 |
| POST | `/delete_connection` | 删除连接 |
| GET | `/get_connection` | 查询连接详情 |
| GET | `/connection_list` | 查询连接列表 |
| POST | `/test` | 连通性探测（不落库、不留会话） |
| POST | `/connect` | 建立 SSH 连接 |
| POST | `/disconnect` | 断开 SSH 连接 |

### 4.3 交互终端（`/api/v1/ssh/terminal`）

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/open` | 打开 PTY 终端 |
| POST | `/exec` | 执行单条命令并返回输出 |
| POST | `/write` | 写入原始按键 |
| GET | `/read` | 轮询增量输出（支持游标） |
| POST | `/resize` | 调整终端尺寸 |
| POST | `/close` | 关闭终端 |
| GET | `/sessions` | 查看存活终端会话 |

## 5. 快速开始

### 5.1 环境要求

| 依赖 | 版本 |
| --- | --- |
| JDK | 17 |
| Maven | 3.6+ |
| MySQL | 8.x |
| 大模型网关 | 兼容 OpenAI Chat Completions 协议（默认 DeepSeek） |

### 5.2 外部配置

敏感配置不写入配置文件，统一通过 `SUPER_SHELL_*` 外部注入（本地可在 IDEA 的 VM options 写 `-DSUPER_SHELL_XXX=值`，部署使用环境变量）：

| 变量 | 必填 | 说明 |
| --- | --- | --- |
| `SUPER_SHELL_DB_PASSWORD` | 是 | 数据库密码 |
| `SUPER_SHELL_AI_API_KEY` | 是 | 模型 API Key |
| `SUPER_SHELL_SECRET_KEY` | 是 | 凭据加密密钥（缺失时启动即报错，无内置兜底） |
| `SUPER_SHELL_DB_USERNAME` | 否 | 数据库用户名，默认 `root` |
| `SUPER_SHELL_DB_HOST` / `SUPER_SHELL_DB_PORT` / `SUPER_SHELL_DB_NAME` | 否 | 默认 `127.0.0.1` / `3306` / `super_shell` |
| `SUPER_SHELL_AI_BASE_URL` | 否 | 模型网关地址，默认 `https://api.deepseek.com` |

> `SUPER_SHELL_SECRET_KEY` 直接读取环境变量或 JVM 系统属性（`-D`），更换密钥会导致已入库的密文无法解密。

### 5.3 建库

```bash
mysql -uroot -p < docs/dev-ops/mysql/sql/super_shell.sql
```

脚本创建库 `super_shell`（utf8mb4）及 8 张表。

### 5.4 启动

```bash
mvn clean package -Dmaven.test.skip=true
java -jar super-shell-server-app/target/super-shell-server.jar
```

或在 IDE 中运行 `com.xiaolin.Application`。启动日志出现 `Ai Agent 智能体装配 ...` 表示智能体装配完成。服务地址：`http://127.0.0.1:8091`。

> 打包使用 `-Dmaven.test.skip=true`：`app` 模块的 surefire 配置会执行全部测试，其中包含需要真实数据库、模型密钥或手工输入密码的集成测试。

### 5.5 Docker

```bash
cd super-shell-server-app
sh build.sh
docker run -p 8091:8091 \
  -e SUPER_SHELL_DB_HOST=host.docker.internal \
  -e SUPER_SHELL_DB_PASSWORD=*** \
  -e SUPER_SHELL_AI_API_KEY=*** \
  -e SUPER_SHELL_SECRET_KEY=*** \
  system/super-shell-server:1.0
```

镜像基于 `openjdk:17-jdk-slim`，时区 `PRC`。编排文件：`docs/dev-ops/docker-compose-app.yml`（应用 + nginx）、`docs/dev-ops/docker-compose-environment.yml`（MySQL / Redis / phpMyAdmin 本地环境）。

## 6. 配置说明

### 6.1 Profile

`application.yml` 默认激活 `dev`：

| 文件 | 端口 | 用途 |
| --- | --- | --- |
| `application-dev.yml` | 8091 | 本地开发，导入 `agent/ssh-agent.yml` |
| `application-test.yml` | 8091 | 测试环境 |
| `application-prod.yml` | 8091 | 生产环境 |

关键项：数据源（Hikari，`minimum-idle=15`、`maximum-pool-size=25`）、MyBatis（`classpath:/mybatis/mapper/*.xml`）、日志（`logback-spring.xml`，输出到 `./data/log/`）、业务线程池（核心 20 / 最大 50 / 队列 5000 / `CallerRunsPolicy`）。

### 6.2 智能体配置

智能体声明位于 `super-shell-server-app/src/main/resources/agent/*.yml`，通过 `spring.config.import` 选择加载：

| 文件 | 说明 |
| --- | --- |
| `ssh-agent.yml` | **SSH 运维主智能体**（`agentId=100000`，同时是装配后的 Bean 名，对话接口传入的 agentId 必须与之一致），父 Agent `sshOperator` + 子 Agent `sshDiagnosisAgent`、`sshChangeAgent` |
| `only-one-agent.yml` / `test-agent.yml` / `demo.yml` / `parallel_research_app.yml` | 单 Agent、测试与并行示例 |

YAML 可配项：模型网关（`base-url`、`api-key`、`completions-path`）、模型与 `reasoning-effort`、MCP 工具（`local` / `sse` / `stdio`）、Skills 技能书、多级 Agent 与 `instruction`、`output-key`、Runner 与插件。

### 6.3 凭据加密

- 算法：AES-256-GCM，密文格式为 `Base64(IV + 密文 + Tag)`
- 密钥来源优先级：构造参数 > 环境变量 `SUPER_SHELL_SECRET_KEY` > JVM 系统属性 `-DSUPER_SHELL_SECRET_KEY`
- 三处均未提供时**启动即抛异常**，不再提供内置兜底密钥
- 私钥的「路径 + 口令 + 内容」会打包后整体加密存储，读取时兼容旧数据

## 7. 数据模型

`docs/dev-ops/mysql/sql/super_shell.sql` 定义 8 张表：

| 表 | 说明 |
| --- | --- |
| `ssh_connection` | SSH 连接主表（凭据加密存储） |
| `ssh_connection_config` | 连接扩展配置（超时 / keepalive / 启动命令 / 压缩 / 主机指纹校验） |
| `chat_session` | 对话会话 |
| `chat_message` | 对话消息 |
| `chat_milestone` | 对话里程碑 |
| `long_term_memory` | 长期记忆 |
| `core_memory` | 核心记忆（预留） |
| `ssh_session_log` | 终端会话日志（预留） |

表结构设计图：`docs/draw.io/super_shell-table-design.drawio`。

## 8. 已知限制

1. **只能单进程运行**：终端会话、SSH `Session`、对话运行态全部保存在内存中，多副本部署会因会话不共享而错乱；水平扩展需先把会话外置到 Redis。
2. **接口未内置鉴权**：服务默认面向本机或受信内网使用，暴露到公网前需自行增加认证与访问控制。
3. **私钥路径由服务端读取**：密钥认证支持填写本机绝对路径（支持 `~`），服务端会读取该文件；请仅在受信环境使用，或改为只接受上传的私钥内容。
4. **敏感配置强依赖外部注入**：未提供 `SUPER_SHELL_*`（尤其是数据库密码、模型 Key、加密密钥）时启动或调用会失败，属预期行为。

## License

Apache License 2.0
