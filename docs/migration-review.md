# 升级与兼容说明

本指南面向从早期 JavaWeb（Servlet + JDBC + Session/CSRF + 外部 Tomcat 9 WAR）版本升级到当前 **SpringBoot 2.7 + MyBatis + JWT** 版本的维护者。新建开发或评审环境请直接从 [README](../README.md) 开始；已有数据库是否需要增量迁移取决于目标库当前表结构，切勿凭文档假设已执行。

## 数据库升级

维护前务必先停止应用、确认媒体清理器保持关闭（`blog.media.cleanup-enabled=false`），并完成数据库与上传目录的可验证备份。**已有业务库严禁重新执行根目录带 `DROP TABLE` 的 `database.sql`**。

| 目标结构 | 增量迁移脚本 |
| --- | --- |
| 用户个人寄语 `user.bio` | [新增 bio 字段](../database/migrations/2026-08-25-add-user-bio.sql) |
| 账号认证版本 `user.auth_version` | [新增认证版本字段](../database/migrations/2026-09-25-add-user-auth-version.sql) |
| 媒体资产与引用表（`media_asset`、`media_reference`） | [媒体生命周期结构](../database/migrations/2026-08-31-add-media-lifecycle.sql) |

执行顺序与注意事项：

- 先只读核对目标库当前列和表结构，再按需执行缺失的增量脚本，不要重复盲跑。
- `user.auth_version` 迁移必须在启动新版 SpringBoot 后端之前完成。新版后端基于 JWT 中的 `auth_version` 声明实时核验数据库版本号；管理员每次启用/禁用用户都会原子递增 `auth_version`，使旧令牌立即失效。
- 媒体历史回填、人工核对与启用清理的完整门禁见[媒体运行手册](media-lifecycle-runbook.md)。数据库备份与迁移报告请保存在被 `.gitignore` 忽略的 `database/backups/` 或仓库外目录，绝不提交真实数据。

## 认证、接口与路由变更说明

从旧 JavaWeb 版本升级至当前 SpringBoot 架构的主要变化：

- **认证方式切换为 JWT Bearer**：旧版同域 `JSESSIONID` + `X-CSRF-Token` 会话认证已移除。升级后所有已登录用户需重新通过 `POST /api/auth/login` 获取访问令牌，并在后续受保护请求中携带 `Authorization: Bearer <token>`；注销通过 `POST /api/auth/logout` 将令牌加入黑名单（Redis 优先，无 Redis 自动降级本地内存）。
- **应用上下文与部署形态变化**：旧版 WAR 部署上下文 `/personal_blog_system_war_exploded`、外部 Tomcat 9、`web.xml`、`SpaRoutingFilter` 及旧 `.jsp` 页面跳转均已移除。当前后端以 SpringBoot 可执行 JAR 运行在根路径 `/`（端口 `8080`），前端独立构建并由 Vite（开发）或 Nginx（Docker Compose，端口 `80`）托管与反向代理。
- **接口契约与新增能力**：统一沿用 `/api/**` RESTful JSON 契约（详见 [API 文档](api.md)），并新增多文件批量上传（`/api/uploads/images/batch`、`/api/uploads/files/batch`）、Excel（`.xlsx`）报表导出及公开/后台列表列排序。
- **历史文章内旧附件链接兼容**：前端 [download.ts](../frontend/src/utils/download.ts) 仍兼容识别历史文章正文中残留的 `/personal_blog_system_war_exploded/api/files/{fileName}/download` 链接并自动提取文件名通过 JWT Blob 方式下载；后端 `ManagedMediaUrlParser` 亦在引用提取时规范化解析带查询参数、锚点或旧上下文前缀的站内媒体 URL。
- **密码存储升级**：已全面切换为 Spring `BCryptPasswordEncoder`（旧 `MD5Util` 已删除）。初始化脚本与新增账号均使用 BCrypt（成本因子 12）；若历史库中仍残留未迁移的旧格式密码哈希，应在维护窗口内先验证登录或重置密码后再正式切换。

## 历史上传文件迁移

持久化上传根目录默认位于项目根下的 `docs/uploads/`，可通过 Spring 属性 / JVM 参数 `blog.upload.dir` 或环境变量 `BLOG_UPLOAD_DIR` 覆盖（前者优先）。容器部署或源码目录外部署必须显式指定持久化路径（如 Docker Compose 挂载的 `/app/uploads` 独立卷），切勿把业务上传文件放进构建输出目录。

若需从更早期的 WAR 目录结构迁移历史文件，在停服并备份后按类型复制到当前上传根目录：

```text
旧 uploads/avatars/<name>               → <upload-root>/image/avatar_<name>
旧 uploads/images/<name>                → <upload-root>/image/image_<name>
旧 WEB-INF/private-uploads/files/<name> → <upload-root>/file/file_<name>
旧 uploads/files/<name>                 → <upload-root>/file/file_<name>
```

- 仅物理文件名增加类型前缀，数据库中的公开 URL 仍保留原稳定 UUID 文件名。
- 迁移后核对文件数量、字节长度与 SHA-256 哈希；目标位置若已有同名文件先比对内容，禁止盲目覆盖。仅有数据库记录无法恢复已丢失的二进制文件。
- 附件下载展示名来自 `media_asset.original_name`，仅影响响应头，不改变 UUID 路径与登录下载权限；具体验证步骤见[附件下载验证指南](attachment-download-verification.md)。

## 升级后验证

1. 先按[工具链指南](java-maven-toolchain.md)运行前后端单元测试并打包可执行 JAR / 前端产物（或启动 Docker Compose 栈）。
2. 在独立测试库与临时上传目录中验证登录/注销、角色权限隔离、已有头像与图片读取、受保护附件下载（含历史前缀链接）、文章编辑媒体引用同步以及 CSV/Excel 导出。
3. 写入型端到端测试、迁移演练及媒体清理验收必须在独立测试环境中执行；单元测试不能替代真实数据库外键、并发认领与物理文件核验。
