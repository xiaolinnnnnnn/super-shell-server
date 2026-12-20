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

- **用户与登录态**：基于 Sa-Token 的用户名 + 密码注册 / 登录 / 登出 / 改密；角色分 `admin` / `user`，管理员可创建、禁用 / 启用、重置密码、删除用户；登录 token 持久化到本地 H2 数据库，后端重启不掉线；所有业务接口需登录，资源按当前登录用户隔离。
- **用户级模型配置**：每个用户维护自己的模型渠道（名称、API 地址、密钥、模型 ID、补全路径、推理强度），密钥 AES-256-GCM 加密存储、接口只回显掩码；支持连通性测试；未配置模型时智能体不可用。
- **动态模型装配**：启动只登记 `agent/*.yml` 模板，运行时按「模板 + 当前用户绑定的模型配置」深拷贝并重跑装配链，以 `模板agentId::model::模型配置ID` 注册运行时智能体；改模型配置 / 切换绑定后下一轮对话生效，无需重启。
- **SSH 连接管理**：连接信息与高级配置（超时 / keepalive / 启动命令 / 压缩 / 主机指纹校验）的增删改查；支持密码与私钥两种认证方式（私钥支持粘贴内容、本机绝对路径、口令）；凭据经 AES-256-GCM 加密后入库；提供不改变连接状态、不落库的连通性探测。
- **交互式终端**：基于 JSch `ChannelShell` 的 PTY 会话，支持打开、写入、增量读取、调整尺寸、单条命令执行与关闭；前端轮询与 AI 执行输出使用独立缓冲，互不干扰；输出清洗（ANSI 控制符、回显、prompt）与闲置会话回收。
- **AI 对话**：智能体列表查询、会话创建 / 列表 / 重命名 / 删除、消息分页查询、同步对话与 SSE 流式对话、终止当前轮次；流式事件覆盖思考过程、子智能体派发、文本增量、工具调用与结果、轮次结束与异常。
- **智能体编排**：支持单 Agent、Loop / Parallel / Sequential 工作流、子智能体派发与动态任务规划；MCP 工具、Skills 技能书、多级 Agent 与指令在 YAML 模板中声明。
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
| 认证框架 | Sa-Token | 1.46.0（`sa-token-spring-boot4-starter`） | 登录认证、路由拦截、注解鉴权、踢人下线；自定义 `SaTokenDao` 持久化到 H2 |
| 密码哈希 | spring-security-crypto | Boot 托管 | `BCryptPasswordEncoder`（只引加密工具，不引 Spring Security 过滤链） |
| 设计模式脚手架 | xfg-wrench-starter-design-framework | 3.0.0-thin | 树形路由：装配链与 ReAct 引擎（瘦包，仅保留 `cn.bugstack.wrench.**`） |
| 持久层 | MyBatis Spring Boot Starter | 4.0.1 | DAO / Mapper XML（SQL 已适配 H2） |
| 数据库 | H2 | 2.4.240（嵌入式文件库，`MODE=MySQL`） | 本地持久化存储：连接、会话、消息、记忆；随应用打包分发，无需安装数据库 |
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
| `super-shell-server-api` | 对外接口契约 | `IAgentApi`、`ISshConnectionApi`、`ISshTerminalApi`、`IAuthApi`、`IUserApi`、`IModelConfigApi`、`IAgentConfigApi`、DTO、统一响应 `Response<T>` |
| `super-shell-server-types` | 最底层公共类型 | `ResponseCode`、`AppException`、`Constants` |
| `super-shell-server-domain` | 领域层（`shell` + `agent` + `business/admin`） | 实体 / 值对象 / 领域服务 / 端口与仓储接口；用户管理（`domain/business/admin`）；模型配置与运行时智能体装配（`domain/agent/service/model`）；智能体装配（Armory）、工具、上下文、记忆、意图、Prompt、轮次控制 |
| `super-shell-server-case` | 业务编排层 | 自研 ReAct 引擎（`IAgentReActServiceCase` / `AgentReActServiceCase`、5 个编排节点、事件消费与会话恢复工具） |
| `super-shell-server-infrastructure` | 基础设施层 | JSch 端口实现、终端会话端口（双缓冲）、Repository、DAO / PO、密码与密钥加解密及登录态持久化（`security/admin`）、私钥解析 |
| `super-shell-server-trigger` | 触发器层 | `AgentController`、`SshConnectionController`、`SshTerminalController`、`AuthController`、`UserController`、`ModelConfigController`、`AgentConfigController`、`GlobalExceptionHandler` |
| `super-shell-server-app` | 启动与装配 | `Application`、`AiAgentAutoConfig`（模板登记与校验）、`SaTokenConfigure`、`UserBootstrapConfig`、线程池与 Guava 配置、`application*.yml`、`mybatis/mapper/*.xml`、`agent/*.yml`、`skills/` |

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
└── docs/                                # dev-ops（H2 建表脚本 / docker / nginx）、draw.io 设计图、prompt
```

## 4. 接口概览

所有接口返回统一结构，错误码见 `ResponseCode`：

```json
{ "code": "0000", "info": "成功", "data": {} }
```

常用错误码：`0000` 成功、`0001` 未知失败、`0002` 非法参数、`E0001` 智能体不可用、`E0004` 尚未配置模型、`E0401` 登录已失效、`E0403` 无权限 / 账号已禁用、`E0404` 资源不存在或无权访问、`E0405` 用户名已存在、`E0406` 原密码不正确。

> 除 `/api/v1/auth/login`、`/api/v1/auth/register` 外，所有接口都需要在请求头携带 `Authorization: Bearer <token>`；未登录或过期返回 HTTP 401，账号禁用 / 无权限返回 HTTP 403，其余业务错误为 HTTP 200 + `Response` 体。

### 4.0 认证与用户（`/api/v1/auth`、`/api/v1/user`）

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/api/v1/auth/login` | 登录，返回 `{token, user}` |
| POST | `/api/v1/auth/register` | 注册（仅 `super-shell.auth.allow-register=true` 时可用） |
| POST | `/api/v1/auth/logout` | 退出登录 |
| GET | `/api/v1/auth/me` | 当前登录用户信息 |
| POST | `/api/v1/auth/change_password` | 修改密码（成功后需重新登录） |
| GET | `/api/v1/user/list` | 用户列表（仅管理员） |
| POST | `/api/v1/user/create` | 创建用户（仅管理员） |
| POST | `/api/v1/user/disable` / `/enable` | 禁用 / 启用用户（仅管理员） |
| POST | `/api/v1/user/reset_password` | 重置密码（仅管理员） |
| POST | `/api/v1/user/delete` | 删除用户并级联清理其数据（仅管理员） |

### 4.1 AI 对话（`/api/v1/`）

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/query_ai_agent_config_list` | 查询智能体列表（含当前用户 `modelReady` / `modelConfigId`） |
| POST / GET | `/create_session` | 创建会话（未绑定模型返回 `E0004`） |
| POST | `/chat` | 同步对话 |
| POST | `/chat_stream` | SSE 流式对话 |
| GET | `/session_list` | 历史会话列表 |
| GET | `/session_messages` | 会话消息列表（支持游标分页） |
| POST | `/chat_cancel` | 终止当前轮次（幂等） |
| POST | `/delete_session` | 删除会话（级联消息与里程碑） |
| POST | `/rename_session` | 重命名会话 |

`chat_stream` 事件类型：`thinking`、`sub_agent`、`text`、`tool_call`、`tool_result`、`round_end`、`done`、`error`，另有 15 秒心跳注释帧。

### 4.1.1 模型配置与智能体绑定（`/api/v1/model`、`/api/v1/agent`）

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/v1/model/list` | 当前用户的模型配置列表（密钥掩码返回） |
| POST | `/api/v1/model/save` | 新增 / 更新模型配置（更新时 `apiKey` 留空保留原值） |
| POST | `/api/v1/model/delete` | 删除模型配置（被绑定则自动改绑或置空） |
| POST | `/api/v1/model/reveal` | 查看明文密钥（编辑弹窗回显） |
| POST | `/api/v1/model/test` | 连通性测试（真实发一次补全请求） |
| GET | `/api/v1/agent/config` | 当前用户内置智能体 `100000` 的配置与模型就绪状态 |
| POST | `/api/v1/agent/model` | 切换智能体绑定的模型 |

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
| 数据库 | 无需安装：内置嵌入式 H2（文件库落在 `./data/db/super_shell.mv.db`） |
| 大模型网关 | 兼容 OpenAI Chat Completions 协议（由用户在「模型配置」中维护） |

### 5.2 外部配置

敏感配置不写入配置文件，统一通过 `SUPER_SHELL_*` 外部注入（本地可在 IDEA 的 VM options 写 `-DSUPER_SHELL_XXX=值`，部署使用环境变量）：

| 变量 | 必填 | 说明 |
| --- | --- | --- |
| `SUPER_SHELL_SECRET_KEY` | 是 | 凭据加密密钥（SSH 凭据与模型 API Key 共用；缺失时启动即报错，无内置兜底） |
| `SUPER_SHELL_ADMIN_INIT_PASSWORD` | 否 | 首次启动创建 `admin` 账号时的初始密码；不配则随机生成并在启动日志打印一次 |
| `SUPER_SHELL_H2_PATH` | 否 | H2 数据文件路径（不含 `.mv.db` 后缀），默认 `./data/db/super_shell` |
| `SUPER_SHELL_H2_USERNAME` / `SUPER_SHELL_H2_PASSWORD` | 否 | H2 账号密码，默认 `sa` / 空 |

> - `SUPER_SHELL_SECRET_KEY` 直接读取环境变量或 JVM 系统属性（`-D`），更换密钥会导致已入库的密文无法解密。
> - 模型渠道（API 地址 / 密钥 / 模型名 / 推理强度）不再通过环境变量或 yml 配置，改由用户在登录后的「模型配置」中维护；未配置模型时智能体不可用。
> - 数据库已由 MySQL 替换为嵌入式 H2 文件库，不再需要数据库地址、账号、密码等外部配置。

### 5.3 数据库初始化与持久化

- 后端启动时自动执行幂等建表脚本 `super-shell-server-app/src/main/resources/db/h2/schema.sql`（与 `docs/dev-ops/h2/schema.sql` 一致），新环境首次启动自动建好 12 张表与索引。
- 运行数据持久化在 `./data/db/super_shell.mv.db`（H2 MVStore 文件库，进程退出后数据保留；重启后登录态、连接、会话、记忆等全部仍在）。
- 如需指定其他数据目录，可用 `SUPER_SHELL_H2_PATH` 覆盖；打包发放时建议指向用户可写目录。
- 原 MySQL 备份脚本保留在 `docs/dev-ops/mysql/sql/super_shell_v1.sql`（仅作历史备份，运行不再依赖 MySQL）。

### 5.4 启动

```bash
mvn clean package -Dmaven.test.skip=true
java -jar super-shell-server-app/target/super-shell-server.jar
```

或在 IDE 中运行 `com.xiaolin.Application`。启动日志出现 `Ai Agent 模板登记完成` 表示智能体模板已就绪；首次启动会创建管理员账号 `admin`（密码见 `SUPER_SHELL_ADMIN_INIT_PASSWORD` 或启动日志）并把存量 `user_id='default'` 数据迁移到该账号。服务地址：`http://127.0.0.1:8091`。

> 打包使用 `-Dmaven.test.skip=true`：`app` 模块的 surefire 配置会执行全部测试（含需手工触发的 `@Ignore` 集成测试）。自动化测试默认使用内存 H2（见 `src/test/resources/application-test.yml`），不依赖外部数据库。

### 5.5 Docker

```bash
cd super-shell-server-app
sh build.sh
docker run -p 8091:8091 \
  -v /your/data/path:/app/data \
  -e SUPER_SHELL_H2_PATH=./data/db/super_shell \
  -e SUPER_SHELL_SECRET_KEY=*** \
  -e SUPER_SHELL_ADMIN_INIT_PASSWORD=*** \
  system/super-shell-server:1.0
```

镜像基于 `openjdk:17-jdk-slim`，时区 `PRC`；H2 数据文件位于容器内 `./data/db/`，部署时需挂载卷持久化。编排文件：`docs/dev-ops/docker-compose-app.yml`（应用 + nginx）。

## 6. 配置说明

### 6.1 Profile

`application.yml` 默认激活 `dev`：

| 文件 | 端口 | 用途 |
| --- | --- | --- |
| `application-dev.yml` | 8091 | 本地开发，导入 `agent/ssh-agent.yml` |
| `application-test.yml` | 8091 | 测试环境 |
| `application-prod.yml` | 8091 | 生产环境 |

关键项：数据源（嵌入式 H2 文件库，默认 `./data/db/super_shell`，启动自动执行 `db/h2/schema.sql` 建表；Hikari `minimum-idle=15`、`maximum-pool-size=25`）、MyBatis（`classpath:/mybatis/mapper/*.xml`）、日志（`logback-spring.xml`，输出到 `./data/log/`）、业务线程池（核心 20 / 最大 50 / 队列 5000 / `CallerRunsPolicy`）、Sa-Token（请求头 `Authorization: Bearer <token>`，token 有效期 30 天）、注册开关（`super-shell.auth.allow-register`，默认 `false`）。

### 6.2 智能体配置

智能体模板位于 `super-shell-server-app/src/main/resources/agent/*.yml`，通过 `spring.config.import` 选择加载：

| 文件 | 说明 |
| --- | --- |
| `ssh-agent.yml` | **SSH 运维主智能体模板**（`agentId=100000`），父 Agent `sshOperator` + 子 Agent `sshDiagnosisAgent`、`sshChangeAgent` |
| `only-one-agent.yml` / `test-agent.yml` / `demo.yml` / `parallel_research_app.yml` | 单 Agent、测试与并行示例 |

YAML 可配项：MCP 工具（`local` / `sse` / `stdio`）、Skills 技能书、多级 Agent 与 `instruction`、`output-key`、Runner 与插件。渠道配置（`base-url`、`api-key`、`model`、`reasoning-effort`）已从 YAML 移除，改由用户在「模型配置」中维护；启动时只做模板登记与校验，运行时按当前用户绑定的模型配置动态装配。

### 6.3 凭据加密

- 算法：AES-256-GCM，密文格式为 `Base64(IV + 密文 + Tag)`
- 密钥来源优先级：构造参数 > 环境变量 `SUPER_SHELL_SECRET_KEY` > JVM 系统属性 `-DSUPER_SHELL_SECRET_KEY`
- 三处均未提供时**启动即抛异常**，不再提供内置兜底密钥
- 加密对象：SSH 密码、SSH 私钥（「路径 + 口令 + 内容」打包后整体加密）、用户模型配置的 `api_key`
- 登录密码使用 BCrypt 哈希存储（`infrastructure/security/admin/BCryptPasswordHasher`），不可逆

## 7. 数据模型

`docs/dev-ops/h2/schema.sql`（应用内同步一份 `super-shell-server-app/src/main/resources/db/h2/schema.sql`）定义 12 张表（H2 兼容模式，索引与约束名在 schema 内全局唯一）：

| 表 | 说明 |
| --- | --- |
| `sys_user` | 系统用户（用户名、BCrypt 密码哈希、角色、状态） |
| `sys_auth_token` | 登录态 token 持久化（Sa-Token 自定义 DAO） |
| `model_config` | 用户模型渠道配置（API 地址、密钥密文、模型名、补全路径、推理强度） |
| `agent_config` | 用户智能体配置（本期固定 `agent_id=100000`，`model_config_id` 为模型绑定） |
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

1. **只能单进程运行**：终端会话、SSH `Session`、对话运行态、运行时智能体 Bean 全部保存在内存中，多副本部署会因会话不共享而错乱；且 H2 为嵌入式文件库，同一数据文件不要被多个进程同时打开（水平扩展需先外置会话与数据库）。
2. **模型必须由用户配置**：yml 模板不再携带渠道配置，未配置模型时智能体不可用（`E0004`）。
3. **私钥路径由服务端读取**：密钥认证支持填写本机绝对路径（支持 `~`），服务端会读取该文件；请仅在受信环境使用，或改为只接受上传的私钥内容。
4. **敏感配置强依赖外部注入**：未提供 `SUPER_SHELL_SECRET_KEY` 时启动即失败，属预期行为。

## License

Apache License 2.0
