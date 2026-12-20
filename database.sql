-- ================================================
-- 个人博客系统（SpringBoot + MyBatis）- 数据库初始化脚本
-- 兼容 MySQL 8.0 与 MariaDB 10.4+
-- ================================================

-- 1. 创建数据库
CREATE DATABASE IF NOT EXISTS `personal_blog` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;

USE `personal_blog`;

-- ================================================
-- 2. 表结构定义（6 张表，包含完整外键关联）
-- ================================================
DROP TABLE IF EXISTS `comment`;
DROP TABLE IF EXISTS `media_reference`;
DROP TABLE IF EXISTS `media_asset`;
DROP TABLE IF EXISTS `article`;
DROP TABLE IF EXISTS `category`;
DROP TABLE IF EXISTS `user`;

-- 用户表
CREATE TABLE `user` (
    `id` INT PRIMARY KEY AUTO_INCREMENT COMMENT '用户ID',
    `username` VARCHAR(50) NOT NULL UNIQUE COMMENT '用户名（唯一）',
    `password` VARCHAR(64) NOT NULL COMMENT '密码哈希（BCrypt）',
    `nickname` VARCHAR(50) NOT NULL COMMENT '昵称',
    `email` VARCHAR(100) DEFAULT NULL COMMENT '邮箱',
    `avatar` VARCHAR(255) DEFAULT NULL COMMENT '头像路径',
    `bio` VARCHAR(200) DEFAULT NULL COMMENT '个人寄语',
    `role` TINYINT NOT NULL DEFAULT 0 COMMENT '角色：0-普通用户，1-管理员',
    `status` TINYINT NOT NULL DEFAULT 1 COMMENT '状态：0-禁用，1-正常',
    `auth_version` BIGINT NOT NULL DEFAULT 0 COMMENT '账号状态变更时递增的认证版本（用于旧令牌即时撤权）',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户表';

-- 文章分类表
CREATE TABLE `category` (
    `id` INT PRIMARY KEY AUTO_INCREMENT COMMENT '分类ID',
    `name` VARCHAR(50) NOT NULL UNIQUE COMMENT '分类名称（唯一）',
    `description` VARCHAR(200) DEFAULT NULL COMMENT '分类描述',
    `sort_order` INT DEFAULT 0 COMMENT '排序顺序',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间'
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='文章分类表';

-- 文章表
CREATE TABLE `article` (
    `id` INT PRIMARY KEY AUTO_INCREMENT COMMENT '文章ID',
    `title` VARCHAR(200) NOT NULL COMMENT '文章标题',
    `content` TEXT NOT NULL COMMENT '文章内容',
    `summary` VARCHAR(500) DEFAULT NULL COMMENT '文章摘要',
    `cover_image` VARCHAR(255) DEFAULT NULL COMMENT '封面图片路径',
    `user_id` INT NOT NULL COMMENT '作者ID',
    `category_id` INT NOT NULL COMMENT '分类ID',
    `view_count` INT DEFAULT 0 COMMENT '浏览次数',
    `status` TINYINT NOT NULL DEFAULT 1 COMMENT '状态：0-草稿，1-已发布',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    CONSTRAINT `fk_article_user` FOREIGN KEY (`user_id`) REFERENCES `user`(`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_article_category` FOREIGN KEY (`category_id`) REFERENCES `category`(`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='文章表';

-- 评论表
CREATE TABLE `comment` (
    `id` INT PRIMARY KEY AUTO_INCREMENT COMMENT '评论ID',
    `content` TEXT NOT NULL COMMENT '评论内容',
    `user_id` INT NOT NULL COMMENT '评论用户ID',
    `article_id` INT NOT NULL COMMENT '文章ID',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    CONSTRAINT `fk_comment_user` FOREIGN KEY (`user_id`) REFERENCES `user`(`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_comment_article` FOREIGN KEY (`article_id`) REFERENCES `article`(`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='评论表';

-- 媒体资产表（支持上传元数据管理、原始下载文件名、事务补偿与延迟清理）
CREATE TABLE `media_asset` (
    `id` BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '媒体资产ID',
    `media_type` VARCHAR(32) NOT NULL COMMENT '媒体类型：AVATAR/ARTICLE_IMAGE/ATTACHMENT',
    `storage_name` VARCHAR(255) NOT NULL COMMENT '物理存储文件名',
    `url_file_name` VARCHAR(255) NOT NULL COMMENT '对外稳定UUID文件名',
    `original_name` VARCHAR(255) NOT NULL COMMENT '原始文件名',
    `content_type` VARCHAR(127) DEFAULT NULL COMMENT 'MIME类型',
    `size_bytes` BIGINT DEFAULT NULL COMMENT '文件大小（字节）',
    `sha256` CHAR(64) DEFAULT NULL COMMENT '文件SHA-256摘要',
    `uploaded_by` INT DEFAULT NULL COMMENT '上传用户ID',
    `status` VARCHAR(32) NOT NULL COMMENT '生命周期状态',
    `delete_after` DATETIME DEFAULT NULL COMMENT '允许清理时间',
    `claim_token` CHAR(36) DEFAULT NULL COMMENT '清理认领令牌',
    `claimed_at` DATETIME DEFAULT NULL COMMENT '认领时间',
    `delete_attempts` INT NOT NULL DEFAULT 0 COMMENT '删除重试次数',
    `last_error` VARCHAR(1000) DEFAULT NULL COMMENT '最近一次清理错误',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    UNIQUE KEY `uq_media_storage_name` (`storage_name`),
    UNIQUE KEY `uq_media_url_key` (`media_type`, `url_file_name`),
    KEY `idx_media_cleanup` (`status`, `delete_after`),
    CONSTRAINT `fk_media_uploader`
        FOREIGN KEY (`uploaded_by`) REFERENCES `user` (`id`) ON DELETE SET NULL,
    CONSTRAINT `chk_media_type`
        CHECK (`media_type` IN ('AVATAR', 'ARTICLE_IMAGE', 'ATTACHMENT')),
    CONSTRAINT `chk_media_status`
        CHECK (`status` IN (
            'TEMP', 'ACTIVE', 'DELETE_PENDING', 'DELETING',
            'DELETE_FAILED', 'DELETED', 'LEGACY_PROTECTED', 'MISSING_BINARY'
        ))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='媒体资产表';

-- 媒体业务引用表
CREATE TABLE `media_reference` (
    `id` BIGINT PRIMARY KEY AUTO_INCREMENT COMMENT '引用记录ID',
    `media_id` BIGINT NOT NULL COMMENT '媒体资产ID',
    `reference_type` VARCHAR(32) NOT NULL COMMENT '引用类型：USER_AVATAR/ARTICLE_CONTENT/ARTICLE_COVER',
    `user_id` INT DEFAULT NULL COMMENT '关联用户ID',
    `article_id` INT DEFAULT NULL COMMENT '关联文章ID',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    UNIQUE KEY `uq_avatar_reference` (`reference_type`, `user_id`),
    UNIQUE KEY `uq_article_media_reference` (`media_id`, `reference_type`, `article_id`),
    KEY `idx_media_reference_media` (`media_id`),
    KEY `idx_media_reference_article` (`article_id`),
    CONSTRAINT `fk_media_reference_asset`
        FOREIGN KEY (`media_id`) REFERENCES `media_asset` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_media_reference_user`
        FOREIGN KEY (`user_id`) REFERENCES `user` (`id`) ON DELETE CASCADE,
    CONSTRAINT `fk_media_reference_article`
        FOREIGN KEY (`article_id`) REFERENCES `article` (`id`) ON DELETE CASCADE,
    CONSTRAINT `chk_media_reference_type`
        CHECK (
            (`reference_type` = 'USER_AVATAR'
                AND `user_id` IS NOT NULL AND `article_id` IS NULL)
            OR
            (`reference_type` IN ('ARTICLE_CONTENT', 'ARTICLE_COVER')
                AND `article_id` IS NOT NULL AND `user_id` IS NULL)
        )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='媒体引用表';

-- ================================================
-- 3. 初始测试数据（共 17 条，含管理员与普通用户，密码均采用 BCrypt 加密）
-- ================================================

-- 管理员账号（用户名：admin，默认测试密码：admin123，BCrypt 成本因子 12）
INSERT INTO `user` (`username`, `password`, `nickname`, `email`, `bio`, `role`) VALUES
('admin', '$2a$12$g2ivDWxFKea55aGmQffsi.sTnD./uqurLvCdqP6OL6FIMydoQGW/i', '管理员', 'admin@example.com', '站点管理员与内容维护者', 1);

-- 普通用户账号（用户名：zhangsan / lisi，默认测试密码：user123，BCrypt 成本因子 12）
INSERT INTO `user` (`username`, `password`, `nickname`, `email`, `bio`, `role`) VALUES
('zhangsan', '$2a$12$LKhJgLIqjwkCOlwh5CgfBenV1lGplPWRuJ4JrBTNZSSkxlHyJcFVi', '张三', 'zhangsan@example.com', '记录日常编码与读书心得', 0),
('lisi', '$2a$12$zhk2OPoOE3tZZejlX9W5oubWwEQBAM6pvWu5eR/eMkkHbOjh0A/8a', '李四', 'lisi@example.com', '探索后端架构与前端交互', 0);

-- 文章分类
INSERT INTO `category` (`name`, `description`, `sort_order`) VALUES
('技术分享', '编程技术与框架实践文章', 1),
('生活随笔', '日常生活感悟与随记', 2),
('学习笔记', '课程学习过程中的笔记和总结', 3),
('项目实战', '实际工程项目开发与重构经验', 4);

-- 文章数据
INSERT INTO `article` (`title`, `content`, `summary`, `user_id`, `category_id`, `view_count`, `status`) VALUES
('SpringBoot 与 MyBatis 实战指南', '<p>本文介绍如何基于 SpringBoot 与 MyBatis 构建前后端分离的 RESTful Web 应用，包括统一响应、拦截器鉴权与声明式事务。</p>', 'SpringBoot 与 MyBatis 构建前后端分离 Web 应用的核心实践', 1, 1, 128, 1),
('MySQL 数据库优化技巧', '<p>数据库索引设计与查询优化是提升应用性能的关键。本文结合实际案例总结常见执行计划调优方法。</p>', 'MySQL 索引设计与查询优化的实用技巧分享', 1, 1, 256, 1),
('我的 2026 年学习与成长总结', '<p>回顾这一年的工程实践，从原生 Servlet 到 SpringBoot + Vue 3，对分层架构与可维护性有了更深的体会。</p>', '2026 年个人学习与项目重构总结', 2, 2, 89, 1),
('JWT 认证与权限拦截器笔记', '<p>在前后端分离场景下，通过 Authorization Bearer 请求头携带签名 JWT，并配合黑名单和版本号机制实现即时撤权。</p>', 'JWT 无状态认证与实时撤权机制学习笔记', 2, 3, 167, 1),
('个人博客系统架构演进记录', '<p>本文记录个人博客系统从早期 Servlet + JDBC 重构为 SpringBoot + MyBatis + Vue 3 的完整演进过程与踩坑总结。</p>', '个人博客系统向 SpringBoot 架构演进的全过程记录', 3, 4, 203, 1);

-- 评论数据
INSERT INTO `comment` (`content`, `user_id`, `article_id`) VALUES
('写得非常清晰，结构很有参考价值！', 2, 1),
('请问拦截器里如何处理账号被禁用后的旧 Token？', 3, 1),
('这些索引优化技巧很实用，已收藏。', 2, 2),
('总结得很扎实，继续加油！', 1, 3),
('JWT 结合黑名单和 auth_version 的思路很稳妥，谢谢分享！', 3, 4);

-- ================================================
-- 4. 索引定义
-- ================================================
CREATE INDEX `idx_article_user` ON `article`(`user_id`);
CREATE INDEX `idx_article_category` ON `article`(`category_id`);
CREATE INDEX `idx_article_status` ON `article`(`status`);
CREATE INDEX `idx_article_create_time` ON `article`(`create_time`);
CREATE INDEX `idx_comment_article` ON `comment`(`article_id`);
CREATE INDEX `idx_comment_user` ON `comment`(`user_id`);
