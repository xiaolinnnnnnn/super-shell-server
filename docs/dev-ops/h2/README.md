# H2 数据库说明

SuperShell 已从 MySQL 完全切换为 H2 嵌入式文件库（`MODE=MySQL`），随 Java 后端一起分发，无需单独安装或启动数据库服务。

## 文件与路径

| 项 | 说明 |
| --- | --- |
| 建表脚本 | `docs/dev-ops/h2/schema.sql`（应用内同步一份：`super-shell-server-app/src/main/resources/db/h2/schema.sql`） |
| 数据文件 | 默认 `./data/db/super_shell.mv.db`（相对启动进程工作目录），可用 `SUPER_SHELL_H2_PATH` 覆盖路径（不含 `.mv.db` 后缀） |
| 驱动 | `com.h2database:h2`（2.4.240，由 Spring Boot 4.0.5 托管） |
| 连接 URL | `jdbc:h2:file:./data/db/super_shell;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE` |
| 账号密码 | 默认 `sa` / 空，可用 `SUPER_SHELL_H2_USERNAME` / `SUPER_SHELL_H2_PASSWORD` 覆盖 |

### 启动时自动建表

后端启动时通过 `spring.sql.init` 自动执行 `classpath:db/h2/schema.sql`：

- 脚本全部是 `CREATE TABLE IF NOT EXISTS`，幂等可重复执行；
- 新环境首次启动自动创建 12 张表与索引；
- 已有数据的 H2 文件不会受影响。

### 表结构与索引约定

- 12 张表与 MySQL 原结构一一对应（字段、默认值、注释、索引列全部保留）。
- H2 要求约束/索引名在 schema 内全局唯一，跨表重名的索引已统一加表名前缀：
  - `ssh_connection` 的 `uk_connection_id` → `uk_ssh_connection_connection_id`
  - `ssh_connection_config` 的 `uk_connection_id` → `uk_ssh_connection_config_connection_id`
  - `chat_session` / `chat_message` / `chat_milestone`、`long_term_memory`、`core_memory`、`ssh_session_log`、`sys_user`、`sys_auth_token`、`model_config`、`agent_config` 的索引同样按 `idx_<表名>_<原索引名>` / `uk_<表名>_<原索引名>` 命名。
- `core_memory.keywords` 原 MySQL 前缀索引 `keywords(191)` 改为普通索引（H2 不支持前缀长度）。
- `TEXT` / `LONGTEXT` 统一使用 `VARCHAR(4000000)`，避免 CLOB 映射差异。
- 保留 `ON UPDATE CURRENT_TIMESTAMP` 自动更新时间语义。

### MyBatis SQL 适配

两处 MySQL 专属的 upsert 已改为 H2 标准 `MERGE INTO ... KEY(...)`：

| Mapper | 语句 | 改法 |
| --- | --- | --- |
| `ssh_connection_config_mapper.xml` | `insertOrUpdate` | `MERGE INTO ssh_connection_config (...) KEY (connection_id) VALUES (...)` |
| `sys_auth_token_mapper.xml` | `upsert` | `MERGE INTO sys_auth_token (...) KEY (token_key) VALUES (...)` |

其余 `LIMIT`、`CURRENT_TIMESTAMP`、`useGeneratedKeys`、`IF` 动态 SQL 在 H2 下原生支持，无需改动。

## 手动操作（H2 Shell）

```bash
java -cp D:/Maven/apache-maven-3.9.4/mvn_repo/com/h2database/h2/2.4.240/h2-2.4.240.jar \
  org.h2.tools.Shell \
  -url "jdbc:h2:file:./data/db/super_shell;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE" \
  -user sa -password ""
```

> 应用运行期间 H2 文件默认为单进程独占访问；排查数据时请先停掉后端，或临时用 `;AUTO_SERVER=TRUE` 启动（仅调试用）。

## 从旧 MySQL 迁移

仓库里保留了原 MySQL 备份脚本 `docs/dev-ops/mysql/sql/super_shell_v1.sql` 仅作历史参考，运行不再依赖 MySQL。当前开发机的存量数据（全部 12 张表，含逻辑删除行、BCrypt 密码哈希、AES 密文、登录 token、自增 id）已迁移至本地 `./data/db/super_shell.mv.db`，迁移时保留原 id 并把各表自增起点重置为当前最大 id + 1。
