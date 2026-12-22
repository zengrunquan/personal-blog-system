# 架构说明

本系统采用 **SpringBoot 2.7.18 + MyBatis 2.3.2 + Vue 3 + TypeScript** 前后端分离架构。后端以可执行 JAR 方式运行内嵌 Tomcat（默认根路径 `/`、端口 `8080`），仅提供 RESTful JSON API 与受管媒体流接口；前端独立构建为单页应用（开发期由 Vite 代理，容器部署由 Nginx 静态托管并反向代理后端接口）。

## 模块边界

```text
frontend/src/
├── api/          # Axios 实例、JWT 拦截器、Blob 下载与业务 API 模块
├── components/   # 公共组件、文章卡片、用户中心、管理后台与 TipTap 富文本编辑器
├── config/       # 类型化站点配置
├── router/       # Vue Router 4 与双角色权限守卫
├── stores/       # Pinia 会话状态（含多标签页同步与 401 恢复）与消息提示
├── styles/       # 设计令牌（tokens.css）与全局样式
├── utils/        # Content-Disposition 文件名解析、历史附件链接兼容、统一日期解析、分页辅助
└── views/        # 公共端、认证页、用户中心与管理后台页面

backend/src/main/java/com/blog/
├── PersonalBlogApplication.java  # SpringBoot 启动类（@MapperScan + @EnableScheduling）
├── common/       # 全局统一错误码枚举（ErrorCode）
├── config/       # MVC/CORS/拦截器、Redis、Media、BCrypt 与 OpenAPI 配置
├── controller/   # 8 个 RESTful @RestController
├── dto/          # @Valid 请求参数校验对象
├── vo/           # 对外脱敏视图对象与 VoMapper（禁止直接暴露 Entity）
├── entity/       # 数据库实体类（仅后端内部使用）
├── exception/    # BusinessException 与 @RestControllerAdvice 全局异常处理
├── filter/       # RequestLoggingFilter（javax.servlet.Filter，X-Request-Id 与 MDC）
├── interceptor/  # AuthInterceptor（JWT 验签、黑名单与 DB auth_version 实时核验）
├── security/     # JwtTokenProvider 与 JwtPrincipal
├── service/      # 业务 Service 接口与 impl 实现类（@Transactional + 构造器注入）
├── mapper/       # 5 个 MyBatis @Mapper 接口（对应 resources/mapper/*.xml）
├── media/        # 媒体上传、引用同步、延迟清理、历史回填与本地存储解析
├── api/          # ApiResponse/PageResult、CurrentPrincipal、HTML 清洗与上传策略
└── util/         # 密码工具与下载响应头编码工具
```

## 请求链路

```text
Vue View / Pinia Session
  │  Authorization: Bearer <JWT>（写接口无需 CSRF Token）
  ▼
Vite Dev Proxy (:5173) / Nginx (:80)
  │  反代 /api/*、/uploads/*、/v3/api-docs、/swagger-ui（禁止落入 SPA fallback）
  ▼
RequestLoggingFilter（注入 X-Request-Id 与 SLF4J MDC，分级记录耗时与状态）
  ▼
WebMvcConfig CORS 白名单校验（禁用通配符 *，暴露 Content-Disposition）
  ▼
AuthInterceptor（JWT 验签 → 黑名单检查 → DB 实时核验 status/role/auth_version → 刷新在线心跳）
  ▼
@RestController → @Valid 参数校验 → Service (@Transactional + Redis/降级缓存) → MyBatis Mapper XML → MySQL
  ▼
VoMapper → ApiResponse<T> → JSON（异常统一由 GlobalExceptionHandler 转换）
```

## 部署与路由边界

- **本地开发**：后端运行在 `http://localhost:8080`，前端 Vite 运行在 `http://localhost:5173` 并代理后端路径。
- **容器部署（Docker Compose）**：由 `frontend/nginx.conf` 统一监听 `80` 端口：
  - `/api/`、`/uploads/`、`/v3/api-docs`、`/swagger-ui` 显式反向代理至后端 `http://backend:8080`，绝不回退到 `index.html`；`client_max_body_size` 与后端 `spring.servlet.multipart.max-request-size=50MB` 对齐。
  - `/assets/` 启用带哈希静态资源长期缓存；其余前端 History 路由回退至 `index.html`。
- **可执行 JAR**：Maven 打包产物为 `backend/target/personal-blog-backend.jar`，不再合并前端产物为 WAR，也不再使用外部 Tomcat 9 或 `/personal_blog_system_war_exploded` 上下文路径。

## 上传存储与媒体生命周期

```text
POST /api/me/avatar ────────────┐
POST /api/uploads/images ───────┤
POST /api/uploads/files ────────┼─→ MediaUploadService (MultipartFile)
POST /api/uploads/images/batch ─┤         │
POST /api/uploads/files/batch ──┘         ├─ 原子写入 <上传根目录>（默认 docs/uploads）
                                          ├─ 事务插入 media_asset（失败补偿删文件）
                                          └─ TEMP / 24h → 引用后 ACTIVE
                                                   │
                                                   ├─ image/avatar_<UUID>.jpg
                                                   ├─ image/image_<UUID>.webp
                                                   └─ file/file_<UUID>.pdf
```

- **上传根目录解析**：按 `blog.upload.dir`（Spring 属性 / JVM 参数）→ `BLOG_UPLOAD_DIR` 环境变量 → 自动定位项目根目录下的 `docs/uploads/` 优先级解析。容器或源码目录外部署必须显式指定持久化目录。
- **目录与命名边界**：头像与文章图片存入 `image/`，私有附件存入 `file/`，物理文件统一带 `avatar_`、`image_`、`file_` 前缀。数据库只存无物理前缀的公开 URL 或受管路径，不存二进制；公开媒体接口与附件下载接口按前缀隔离映射。
- **元数据与引用**：`media_asset` 记录类型、物理名、URL 文件名、原始名、MIME、大小、SHA-256、上传人与生命周期状态；`media_reference` 记录 `USER_AVATAR`、`ARTICLE_CONTENT`、`ARTICLE_COVER` 引用。`ARTICLE_CONTENT` 允许头像、图片与附件，`ARTICLE_COVER` 仅允许文章图片，`USER_AVATAR` 仅允许头像。批量上传单次最多 10 个文件，任一环节失败时自动补偿清理本次新落盘文件。
- **受保护附件下载**：`GET /api/files/{fileName}/download` 先在打开 `OutputStream` 前校验登录态、定位受管物理文件并通过 `AttachmentDownloadNameService` 反查 `media_asset.original_name`（非加锁读，流输出期间不持有事务）。原名缺失或清洗后不可用时回退为稳定 UUID 文件名；若查库阶段发生故障，由 `GlobalExceptionHandler` 返回 `503 / SERVICE_UNAVAILABLE`（瞬时连接/超时故障）或 `500 / DATABASE_ERROR`（持久层错误），不会输出半截文件流。
- **下载响应头**：`Content-Disposition` 同时提供 ASCII 备用 `filename` 与 RFC 5987 UTF-8 `filename*`，且 `WebMvcConfig` 显式暴露该响应头供前端 Axios Blob 解析；原始文件名只用于响应头，不参与物理路径解析。
- **延迟回收与隔离**：文章、用户、分类删除仅在事务内解除引用，绝不在请求线程直接删物理文件；零引用资产经缓冲期由 Spring `@Scheduled` 后台清理器（`blog.media.cleanup-enabled` 默认 `false`）认领并在事务外删盘。超时未完成的 `DELETING` 认领会恢复为不可再引用的 `DELETE_FAILED` 隔离状态，杜绝旧清理线程误删重新引用的文件；`LEGACY_PROTECTED`、`MISSING_BINARY` 与未知文件永不自动清理。详见[媒体运行手册](media-lifecycle-runbook.md)。

## 安全边界

- **无状态 JWT + 实时撤权与活跃在线统计**：登录签发 `jjwt 0.11.5` 令牌，客户端通过 `Authorization: Bearer <token>` 传递（天然防 CSRF）。注销后按剩余 TTL 写入黑名单（优先 Redis，无 Redis 自动降级本地内存黑名单）；`AuthInterceptor` 每次受保护请求均实时查库校验 `status = 1`、当前 `role` 与 `auth_version`，禁号、删号或降权即时生效；核验查库失败返回 `503 AUTH_CHECK_UNAVAILABLE`。通过 `OnlineUserService` 维护 30 分钟滑动窗口活跃在线用户统计（优先 Redis ZSet，无 Redis 自动降级本地内存），注销、禁号或删号时即时下线。
- **双角色 RBAC 与归属校验**：`/api/admin/**` 由拦截器与控制器双重限制为管理员（`role = 1`），普通用户访问返回 `403 ADMIN_REQUIRED`；文章与评论修改/删除在服务端校验作者或管理员身份；他人草稿详情与评论探测统一返回 `404`。
- **输入校验与防注入**：全量 MyBatis XML 使用 `#{}` 绑定参数（零 `${}`），列表列排序通过 `<choose>` 白名单映射防 SQL 注入；请求体统一启用 Hibernate Validator（`@Valid`）与分页边界保护。
- **密码与 XSS 防护**：密码统一使用 Spring `BCryptPasswordEncoder`（成本因子 12）；纯文本字段原文归一化存储，前端展示由 Vue 文本插值自动防 XSS（工具层保留 `HtmlUtils.htmlEscape` 供 HTML 上下文转义），避免数据库与导出报表出现 HTML 实体乱码；富文本在服务端经 OWASP Java HTML Sanitizer 白名单清洗，前端展示前再经 `DOMPurify` 过滤。
- **脱敏与配置外部化**：控制器只返回 `com.blog.vo.*`，绝不暴露密码哈希或内部实体；数据库、Redis、JWT 密钥与 CORS 白名单全部支持环境变量外部化，本地敏感覆盖文件（`application-local.yml`、`db.properties`、`.env`）、备份与 `docs/uploads/` 均由 `.gitignore` 排除。

## 设计系统

- 暖白纸张背景、墨黑正文、朱红强调与细分隔线（集中定义于 `frontend/src/styles/tokens.css`）。
- 中文衬线字体用于标题，系统无衬线字体用于正文与高密度后台。
- 公共端保持编辑排版阅读布局；管理后台采用侧栏、筛选条、可排序数据表格与明确操作层级。
- 不使用渐变、玻璃拟态、CSS 假插画或重复卡片墙。
