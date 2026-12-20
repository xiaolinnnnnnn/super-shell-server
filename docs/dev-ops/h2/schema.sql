-- ============================================================
-- SuperShell H2 数据库建表脚本（幂等，可重复执行）
--
-- 运行方式：后端启动时由 spring.sql.init 自动执行；
-- 也可手动执行：java -cp h2-2.4.240.jar org.h2.tools.RunScript \
--   -url "jdbc:h2:file:./data/db/super_shell;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE" \
--   -user sa -script docs/dev-ops/h2/schema.sql
--
-- 说明：
--   1. 原 MySQL 表结构、索引、默认值、注释全部保留；H2 约束/索引名要求 schema 内全局唯一，
--      因此跨表重名的索引统一加表名前缀（如 uk_connection_id -> uk_ssh_connection_connection_id）。
--   2. TEXT/LONGTEXT 统一使用 VARCHAR(4000000)，避免 CLOB 在多处映射上的额外处理。
--   3. 保留 ON UPDATE CURRENT_TIMESTAMP 的更新时间自动维护语义。
-- ============================================================


-- ------------------------------------------------------------
-- SSH 连接配置表
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `ssh_connection` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `connection_id` varchar(64) NOT NULL COMMENT '连接唯一标识(UUID)',
  `connection_name` varchar(128) NOT NULL COMMENT '连接名称',
  `host` varchar(255) NOT NULL COMMENT '主机地址',
  `port` int NOT NULL DEFAULT '22' COMMENT '端口号',
  `username` varchar(128) NOT NULL COMMENT '用户名',
  `auth_type` tinyint NOT NULL DEFAULT '1' COMMENT '认证方式:1-密码,2-私钥',
  `password` varchar(512) DEFAULT NULL COMMENT '密码(加密存储)',
  `private_key` varchar(4000000) DEFAULT NULL COMMENT '私钥内容(加密存储)',
  `encrypted` tinyint NOT NULL DEFAULT '1' COMMENT '是否加密:0-否,1-是',
  `status` tinyint NOT NULL DEFAULT '0' COMMENT '连接状态:0-未连接,1-已连接,2-连接中,3-连接失败',
  `user_id` varchar(64) NOT NULL DEFAULT 'default' COMMENT '用户ID',
  `created_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除:0-未删除,1-已删除',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ssh_connection_connection_id` (`connection_id`),
  KEY `idx_ssh_connection_user_id` (`user_id`),
  KEY `idx_ssh_connection_status` (`status`),
  KEY `idx_ssh_connection_created_at` (`created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='SSH连接配置表';


-- ------------------------------------------------------------
-- SSH 连接扩展配置表
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `ssh_connection_config` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `connection_id` varchar(64) NOT NULL COMMENT '关联连接ID',
  `connect_timeout` int NOT NULL DEFAULT '10' COMMENT '连接超时时间(秒)',
  `keepalive_interval` int NOT NULL DEFAULT '60' COMMENT '心跳间隔(秒)',
  `startup_command` varchar(512) DEFAULT NULL COMMENT '连接后执行的启动命令',
  `compression` tinyint NOT NULL DEFAULT '0' COMMENT '是否压缩:0-否,1-是',
  `strict_host_key_check` tinyint NOT NULL DEFAULT '1' COMMENT '严格主机密钥检查:0-否,1-是',
  `known_hosts` varchar(4000000) DEFAULT NULL COMMENT '已知主机密钥列表',
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ssh_connection_config_connection_id` (`connection_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='SSH连接高级配置表';


-- ------------------------------------------------------------
-- 对话会话表
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `chat_session` (
  `id` varchar(64) NOT NULL COMMENT '会话ID',
  `agent_id` varchar(64) NOT NULL COMMENT '智能体ID',
  `user_id` varchar(64) NOT NULL COMMENT '用户ID',
  `title` varchar(200) DEFAULT NULL COMMENT '会话标题',
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  `message_count` int DEFAULT '0' COMMENT '消息数量',
  PRIMARY KEY (`id`),
  KEY `idx_chat_session_user_agent` (`user_id`, `agent_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='对话会话';


-- ------------------------------------------------------------
-- 对话消息表
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `chat_message` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `session_id` varchar(64) NOT NULL COMMENT '会话ID',
  `role` varchar(20) NOT NULL COMMENT '角色: user/assistant/tool/system',
  `content` varchar(4000000) DEFAULT NULL COMMENT '消息内容',
  `tool_name` varchar(100) DEFAULT NULL COMMENT '工具名称',
  `tool_call_id` varchar(100) DEFAULT NULL COMMENT '工具调用ID',
  `priority` varchar(20) DEFAULT 'MEDIUM' COMMENT '优先级: CRITICAL/HIGH/MEDIUM/LOW',
  `token_count` int DEFAULT '0' COMMENT '预估 token 数',
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_chat_message_session_time` (`session_id`, `created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='对话消息';


-- ------------------------------------------------------------
-- 对话里程碑表
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `chat_milestone` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `session_id` varchar(64) NOT NULL COMMENT '会话ID',
  `type` varchar(30) NOT NULL COMMENT '类型: TASK_CHANGE/ERROR/DECISION/...',
  `content` varchar(4000000) DEFAULT NULL COMMENT '内容摘要',
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_chat_milestone_session_time` (`session_id`, `created_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='对话里程碑';


-- ------------------------------------------------------------
-- 长期记忆表
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `long_term_memory` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` varchar(64) NOT NULL COMMENT '用户ID',
  `session_id` varchar(64) DEFAULT NULL COMMENT '来源会话ID',
  `memory_type` varchar(50) NOT NULL COMMENT '记忆类型',
  `memory_key` varchar(128) NOT NULL COMMENT '记忆去重键',
  `content` varchar(4000000) NOT NULL COMMENT '记忆内容',
  `keywords` varchar(512) DEFAULT NULL COMMENT '关键词集合',
  `source_role` varchar(20) DEFAULT NULL COMMENT '来源角色',
  `confidence` decimal(5,2) DEFAULT '0.50' COMMENT '置信度',
  `hit_count` int DEFAULT '1' COMMENT '命中/更新次数',
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `updated_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_long_term_memory_user_type_key` (`user_id`, `memory_type`, `memory_key`),
  KEY `idx_long_term_memory_user_time` (`user_id`, `updated_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='长期记忆';


-- ------------------------------------------------------------
-- 核心记忆表（预留）
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `core_memory` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `user_id` varchar(64) NOT NULL DEFAULT 'default' COMMENT '用户ID',
  `scope` varchar(20) NOT NULL COMMENT '作用域: user/session',
  `category` varchar(30) NOT NULL COMMENT '分类: Rule/Preference/Decision/Correction/Fact',
  `title` varchar(200) NOT NULL COMMENT '记忆标题',
  `keywords` varchar(500) DEFAULT NULL COMMENT '关键词(逗号分隔)',
  `content` varchar(4000000) DEFAULT NULL COMMENT '记忆内容',
  `priority` int NOT NULL DEFAULT '3' COMMENT '优先级1-5(越大越重要)',
  `source_session_id` varchar(64) DEFAULT NULL COMMENT '来源会话ID',
  `use_count` int NOT NULL DEFAULT '1' COMMENT '使用次数',
  `created_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  `last_used_at` timestamp NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_core_memory_user_priority` (`user_id`, `priority`),
  KEY `idx_core_memory_user_last_used` (`user_id`, `last_used_at`),
  KEY `idx_core_memory_keywords` (`keywords`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='核心记忆(对话中学习+跨会话沉淀)';


-- ------------------------------------------------------------
-- SSH 会话日志表（预留）
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `ssh_session_log` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `session_id` varchar(64) NOT NULL COMMENT '会话唯一标识(UUID)',
  `connection_id` varchar(64) NOT NULL COMMENT '关联连接ID',
  `user_id` varchar(64) NOT NULL DEFAULT 'default' COMMENT '用户ID',
  `status` tinyint NOT NULL DEFAULT '0' COMMENT '会话状态:0-开,1-关闭',
  `remote_addr` varchar(64) DEFAULT NULL COMMENT '远程地址',
  `start_time` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '会话开始时间',
  `end_time` timestamp DEFAULT NULL COMMENT '会话结束时间',
  `error_msg` varchar(512) DEFAULT NULL COMMENT '错误信息',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ssh_session_log_session_id` (`session_id`),
  KEY `idx_ssh_session_log_connection_id` (`connection_id`),
  KEY `idx_ssh_session_log_user_id` (`user_id`),
  KEY `idx_ssh_session_log_start_time` (`start_time`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='SSH会话记录表';


-- ------------------------------------------------------------
-- 系统用户表
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `sys_user` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `user_id` varchar(64) NOT NULL COMMENT '用户业务ID（32位UUID，不可变；各业务表 user_id 存此值）',
  `username` varchar(64) NOT NULL COMMENT '登录用户名',
  `password` varchar(128) NOT NULL COMMENT 'BCrypt 密码哈希',
  `nickname` varchar(64) DEFAULT NULL COMMENT '昵称',
  `role` varchar(16) NOT NULL DEFAULT 'user' COMMENT '角色：admin / user',
  `status` tinyint NOT NULL DEFAULT '1' COMMENT '状态：1 启用，0 禁用',
  `cloud_uid` varchar(64) DEFAULT NULL COMMENT '官网账号 uid（绑定后写入）',
  `cloud_bound_at` timestamp DEFAULT NULL COMMENT '绑定官网账号时间',
  `created_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sys_user_user_id` (`user_id`),
  UNIQUE KEY `uk_sys_user_username` (`username`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='系统用户';


-- ------------------------------------------------------------
-- 登录态 token 持久化表（Sa-Token）
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `sys_auth_token` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `token_key` varchar(255) NOT NULL COMMENT 'Sa-Token 键（satoken:login:token:<token> / satoken:login:session:<userId> 等）',
  `token_value` varchar(4000000) NOT NULL COMMENT '值（字符串或 JSON 序列化后的对象）',
  `expire_at` timestamp DEFAULT NULL COMMENT '过期时间；NULL 表示永不过期',
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_sys_auth_token_key` (`token_key`),
  KEY `idx_sys_auth_token_expire_at` (`expire_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='登录态 token 持久化（SaTokenDao）';


-- ------------------------------------------------------------
-- 用户模型配置表
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `model_config` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `user_id` varchar(64) NOT NULL COMMENT '所属用户ID',
  `name` varchar(255) NOT NULL COMMENT '配置名称',
  `base_url` varchar(255) NOT NULL COMMENT 'API 基础地址（统一以 / 结尾）',
  `api_key` varchar(512) NOT NULL COMMENT 'API 密钥（AES-256-GCM 密文，库内不存明文）',
  `model_name` varchar(128) NOT NULL COMMENT '模型ID，如 gpt-4.1 / deepseek-flash',
  `completions_path` varchar(255) NOT NULL DEFAULT 'v1/chat/completions' COMMENT '补全路径，兼容非标准网关',
  `reasoning_effort` varchar(16) DEFAULT NULL COMMENT '推理强度：minimal / low / medium / high（可空）',
  `deleted` tinyint NOT NULL DEFAULT '0' COMMENT '逻辑删除：0 正常，1 已删除',
  `created_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_model_config_user_deleted` (`user_id`, `deleted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户模型渠道配置';


-- ------------------------------------------------------------
-- 用户智能体配置表
-- ------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `agent_config` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `user_id` varchar(64) NOT NULL COMMENT '所属用户ID',
  `agent_id` varchar(64) NOT NULL COMMENT '智能体ID（本期固定 100000，为后续自定义 Agent 预留）',
  `name` varchar(255) NOT NULL COMMENT '智能体名称（初始取内置模板）',
  `description` varchar(512) DEFAULT NULL COMMENT '智能体描述',
  `model_config_id` bigint DEFAULT NULL COMMENT '绑定的模型配置ID（model_config.id），NULL 表示未配置模型',
  `enabled` tinyint NOT NULL DEFAULT '1' COMMENT '是否启用：1 启用 0 停用',
  `created_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  `updated_at` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_agent_config_user_agent` (`user_id`, `agent_id`),
  KEY `idx_agent_config_model_config` (`model_config_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户智能体配置';

-- ------------------------------------------------------------
-- 官网账号绑定（存量 H2 文件库幂等迁移）
-- ------------------------------------------------------------
ALTER TABLE `sys_user` ADD COLUMN IF NOT EXISTS `cloud_uid` varchar(64) DEFAULT NULL;
ALTER TABLE `sys_user` ADD COLUMN IF NOT EXISTS `cloud_bound_at` timestamp DEFAULT NULL;
CREATE UNIQUE INDEX IF NOT EXISTS `uk_sys_user_cloud_uid` ON `sys_user` (`cloud_uid`);
