-- 状态变更递增版本，使禁用后重新启用也不会恢复旧会话。
-- 仅对已备份的既有库执行一次；新库使用更新后的 init-database.sql。
ALTER TABLE `user`
    ADD COLUMN `auth_version` BIGINT NOT NULL DEFAULT 0
        COMMENT '账号状态变更时递增的会话版本' AFTER `status`;
