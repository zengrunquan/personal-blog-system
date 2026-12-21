# 数据库兼容性说明：MySQL / MariaDB

XAMPP 等本地集成套件提供的数据库可能是 MariaDB，不能仅凭安装目录名判断实际服务端版本。请先连接目标库执行只读查询 `SELECT VERSION();` 确认版本。

项目根目录 [database.sql](../database.sql) 与全部 MyBatis XML 映射均已保持 **MySQL 8.0** 与 **MariaDB 10.4+** 双向兼容。

## 媒体清理的锁行为

MariaDB 10.4 不支持 `FOR UPDATE SKIP LOCKED`。因此 [MediaMapper.xml](../backend/src/main/resources/mapper/MediaMapper.xml) 中的 `selectNextDueAssetForUpdate` 认领查询统一使用普通 `LIMIT 1 FOR UPDATE`，配合 `MediaCleanupTransactionServiceImpl` 的 `@Transactional` 短事务、条件更新、零引用复查与 claim token 保护；多实例并发时会等待行锁，不能假定自动跳过锁。

- 锁等待超时或认领失败会触发事务回滚并向调度器记录异常日志，不影响后续轮次继续运行。
- 物理文件删除在认领事务提交后执行，避免删盘 I/O 期间长时间占用数据库行锁。
- 后台清理任务由 `PersonalBlogApplication`（`@EnableScheduling`）与 `MediaCleanupServiceImpl#scheduledCleanup()`（`@Scheduled`）调度，与登录接口无直接耦合；**默认关闭**（`blog.media.cleanup-enabled=false`），启用后默认轮询间隔 `30` 分钟（可通过 `blog.media.interval-minutes` 或 `BLOG_MEDIA_CLEANUP_INTERVAL_MINUTES` 调整）。

这项兼容设计不代表 MariaDB 所有版本和全部运维场景均已实测通过；正式部署前仍应在目标数据库上验证建表约束、外键级联与双连接并发认领行为。

## 真库兼容测试

默认后端单元测试不连接真实数据库。`blog.test.media.database` 是显式启用开关；开启后，`MediaDaoCompatibilityTest` 会读取本地被 `.gitignore` 忽略的 `backend/src/main/resources/db.properties`（格式同历史 Druid 配置键 `druid.url` / `druid.username` / `druid.password`），要求目标库已有 `media_asset` 与 `media_reference` 表且具备 `CREATE TEMPORARY TABLE` 权限。

如需运行该兼容测试，请先准备可丢弃的独立测试库、做好备份并核对连接目标，然后按[工具链指南](java-maven-toolchain.md)在 `backend/` 目录执行：

```powershell
.\mvnw.cmd test "-Dblog.test.media.database=true"
```

该测试使用连接级临时表遮蔽同名业务表并在结束前显式回滚，重点验证真实 MyBatis `MediaMapper` 与 `MediaCleanupTransactionServiceImpl` 的锁语法、到期和引用筛选、同事务内不重复认领与事务回滚行为，不触发物理文件删除。它不能替代双独立连接的并发锁等待验收，完整并发验收步骤见[媒体运行手册](media-lifecycle-runbook.md)。

修改后端代码后需重新打包并重启 SpringBoot 后端服务（或重建 Docker 镜像）以加载新代码；若目标库尚缺少媒体表结构，请按[升级与兼容说明](migration-review.md)逐项核对并执行增量迁移。
