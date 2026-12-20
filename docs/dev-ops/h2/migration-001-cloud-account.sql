-- 官网账号绑定迁移（H2，幂等；应用启动时由 schema.sql 末段自动执行，此文件供手动执行/留档）
ALTER TABLE `sys_user` ADD COLUMN IF NOT EXISTS `cloud_uid` varchar(64) DEFAULT NULL;
ALTER TABLE `sys_user` ADD COLUMN IF NOT EXISTS `cloud_bound_at` timestamp DEFAULT NULL;
CREATE UNIQUE INDEX IF NOT EXISTS `uk_sys_user_cloud_uid` ON `sys_user` (`cloud_uid`);
