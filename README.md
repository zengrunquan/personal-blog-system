# 个人博客系统（Personal Blog System）

基于 **SpringBoot 2.7 + MyBatis + Vue 3 + TypeScript** 构建的前后端分离个人博客系统（JavaEE 课程期末项目）。后端仅提供 RESTful JSON API（不返回任何 JSP/HTML 视图），前端采用 Vue 3 单页应用并通过 Axios 统一封装请求与 JWT Bearer 鉴权，完整实现双角色权限控制、文章创作与富文本管理、分类与评论互动、三场景媒体文件上传、受保护附件登录下载、CSV/Excel 双报表导出、前后端联动列表排序及 Docker Compose 一键部署。

## 技术路线

- **后端**：SpringBoot 路线（SpringBoot 2.7.18 + Spring MVC + MyBatis 2.3.2 + PageHelper 1.4.7 + Druid 1.2.20 + Redis 缓存与降级 + Apache POI 5.2.5 + SpringDoc OpenAPI 1.7.0，编译目标 Java 11）
- **前端**：Vue.js（Vue 3 + TypeScript + Vite 6 + Pinia + Vue Router 4 + Axios + TipTap + DOMPurify）
- **认证方式**：Token 认证（JWT 标准库 `jjwt 0.11.5`，通过 `Authorization: Bearer <token>` 请求头鉴权 + 注销黑名单 + 数据库 `user.auth_version` 实时撤权）
- **数据库**：MySQL 8.0（同时兼容 MariaDB 10.4+）

## 运行方式

- **项目端口**：后端 `8080`、前端开发服务器 `5173`、Docker Compose 统一入口 `80`
- **后端启动命令**：
  ```powershell
  cd backend
  .\mvnw.cmd spring-boot:run
  # 或使用已安装的 Maven：mvn spring-boot:run
  # 或打包可执行 JAR 运行：
  .\mvnw.cmd clean package -DskipTests
  java -jar target/personal-blog-backend.jar
  ```
- **前端启动命令**：
  ```powershell
  cd frontend
  pnpm install --frozen-lockfile && pnpm dev
  # 也可使用 npm：npm install && npm run dev
  ```
- **Docker Compose 一键部署**（自动拉起 MySQL 8 + Redis 7 + SpringBoot 后端 + Vue/Nginx 前端）：
  ```powershell
  # 可选：先复制环境变量示例按需修改密码与 JWT_SECRET
  Copy-Item .env.example .env
  docker compose up -d --build
  ```
  - 前端入口：`http://localhost`（Nginx 自动反代 `/api/`、`/uploads/`、`/swagger-ui`、`/v3/api-docs` 至后端）
  - 后端直连：`http://localhost:8080`
  - 在线接口文档（Swagger UI）：`http://localhost:8080/swagger-ui.html`（OpenAPI JSON：`/v3/api-docs`）
  - Postman 接口集合：[docs/postman-collection.json](docs/postman-collection.json)

## 小组成员

| 姓名 | 学号 | 角色 | 贡献比例 |
| --- | --- | --- | --- |
| 曾润权 | 231124081 | 个人独立完成（组长） | 100% |

## 核心功能与架构亮点

```text
Vue 3 / TypeScript / Pinia / Axios (Vite 5173 / Nginx 80)
        │  HTTP + JSON / Authorization: Bearer <JWT>
        ▼
SpringBoot 2.7.18 (内嵌 Tomcat :8080)
  ├── RequestLoggingFilter（全局请求日志 + X-Request-Id MDC）
  ├── AuthInterceptor（JWT 验签 + 黑名单校验 + DB auth_version 实时撤权 + 双角色 RBAC）
  ├── 8 个 @RestController（Auth / Home / Article / Category / Comment / Me / Media / Admin）
  ├── Service 接口 + Impl（@Transactional 声明式事务 + Redis 缓存/在线统计与无 Redis 自动降级）
  └── MyBatis Mapper + XML（LEFT JOIN + ResultMap + 动态 SQL + 白名单列排序 + PageHelper）
        ▼
MySQL 8.0 / MariaDB 10.4+（6 张表 + 完整外键约束） & 本地持久化上传目录
```

- **双角色与全链路鉴权**：区分普通用户（`role = 0`）与管理员（`role = 1`）。未登录可浏览公开文章与分类；登录用户可发文章、管理草稿与个人资料、发表与删除本人评论、上传头像/图片/附件并下载受保护附件；管理员可访问 `/api/admin/**` 管理全部用户、文章、分类与报表导出，禁用或删除账号会递增 `auth_version` 使旧 JWT 即时失效。
- **完整业务与列表能力**：涵盖首页、文章、分类、评论、个人中心、媒体管理与管理后台；公开文章支持分类与关键词组合筛选；公开文章、后台文章、后台用户三页均支持前后端联动按列升序/降序切换（后端 `<choose>` 白名单映射防 SQL 注入）；分页统一使用 PageHelper 并带边界校验。
- **三场景文件上传与双格式报表导出**：基于 Spring `MultipartFile` + `@RequestParam` 实现（1）头像单文件上传、（2）单图片/单附件上传、（3）多图片/多附件批量上传（最多 10 个，支持失败补偿）；受保护附件通过 JWT + Axios Blob 登录下载并返回 RFC 5987 中文原始文件名；管理后台支持 **CSV（UTF-8 BOM + 公式首字符防护）** 与 **Excel（`.xlsx`，Apache POI `XSSFWorkbook`）** 双格式导出。
- **安全与工程规范**：全量 MyBatis `#{} ` 参数绑定（零 `${}`）、Spring `BCryptPasswordEncoder` 密码加密、纯文本原文归一化存储并由前端 Vue 文本插值自动防 XSS（工具层保留 `HtmlUtils.htmlEscape` 供 HTML 上下文转义）、富文本服务端 OWASP Sanitizer + 前端 `DOMPurify` 双重 XSS 防护、JWT Bearer 天然防 CSRF、CORS 显式白名单、`ErrorCode` 全局错误码、SLF4J 分级日志、无 Redis 自动降级回退（缓存、黑名单与活跃在线统计在无本地 Redis 环境下均可零报错运行）；全部业务服务采用 **Service 构造器依赖注入** 与接口/实现分离，便于单测替换与容器托管。
- **仓库洁净规范**：`.gitignore` 明确排除 `node_modules/`、`target/`、`dist/`、`frontend/dist/`、`.idea/`、`*.iml`、`*.class`、`*.log`、`*.docx`、本地敏感配置（`application-local.yml`、`db.properties`、`.env`）及运行时上传目录 `docs/uploads/`，确保仅提交源码、SQL 脚本与工程文档。

## 数据库说明

根目录提供规范化初始化脚本 [database.sql](database.sql)，兼容 **MySQL 8.0** 与 **MariaDB 10.4+**：

1. **建库与 6 张表（含完整外键与约束）**：`user`、`category`、`article`、`comment`、`media_asset`、`media_reference`。
2. **初始测试数据**：共 **17 条**（3 名用户、4 个分类、5 篇文章、5 条评论），用户密码全部经 BCrypt（成本因子 12）加密存储。
3. **导入方式**：
   ```powershell
   mysql -u root -p < database.sql
   # 或进入 MySQL 客户端执行：SOURCE database.sql;
   ```
   > 若通过 `docker compose up -d --build` 启动，MySQL 容器首次初始化时会自动执行根目录 `database.sql`，无需手动导入。已有生产/历史数据库升级请勿重新执行初始化脚本，先查阅 [docs/migration-review.md](docs/migration-review.md)。

初始化测试账号（仅限本地学习与评审，部署前请修改默认密码）：

| 角色 | `role` 值 | 用户名 | 测试密码 |
| --- | :---: | --- | --- |
| 管理员 | `1` | `admin` | `admin123` |
| 普通用户 | `0` | `zhangsan` | `user123` |
| 普通用户 | `0` | `lisi` | `user123` |

## 项目目录结构

```text
personal-blog-system/
├── backend/                          # SpringBoot 2.7 后端工程（可执行 JAR）
│   ├── Dockerfile                    # 后端多阶段构建镜像
│   ├── pom.xml                       # Maven 依赖与 Java 11 编译目标配置
│   └── src/main/
│       ├── java/com/blog/
│       │   ├── PersonalBlogApplication.java
│       │   ├── common/               # 全局统一错误码（ErrorCode）
│       │   ├── config/               # MVC/CORS、Redis、Media、BCrypt、OpenAPI 配置
│       │   ├── controller/           # 8 个 RESTful @RestController
│       │   ├── dto/                  # @Valid 请求参数校验对象
│       │   ├── entity/               # 数据库实体类
│       │   ├── exception/            # BusinessException 与 GlobalExceptionHandler
│       │   ├── filter/               # RequestLoggingFilter（javax.servlet.Filter）
│       │   ├── interceptor/          # AuthInterceptor（HandlerInterceptor）
│       │   ├── mapper/               # 5 个 MyBatis @Mapper 接口
│       │   ├── media/                # 媒体上传、存储解析、延迟清理与回填服务
│       │   ├── security/             # JwtTokenProvider 与 JwtPrincipal
│       │   ├── service/              # 业务 Service 接口与 impl 实现类（@Transactional）
│       │   ├── util/                 # 导出/下载与辅助工具类
│       │   └── vo/                   # 脱敏返回视图对象与 VoMapper
│       └── resources/
│           ├── application.yml       # 主配置（环境变量外部化）
│           ├── application-dev.yml   # 开发环境 Profile
│           ├── application-prod.yml  # 生产/Docker 环境 Profile
│           ├── logback-spring.xml    # SLF4J + Logback 日志配置
│           └── mapper/*.xml          # 5 份 MyBatis XML 映射文件
├── frontend/                         # Vue 3 + TypeScript + Vite 前端工程
│   ├── Dockerfile                    # 前端构建 + Nginx 运行镜像
│   ├── nginx.conf                    # 静态资源托管与 /api、/uploads 反向代理
│   ├── package.json
│   ├── vite.config.ts
│   └── src/
│       ├── api/                      # Axios 封装、JWT 拦截器、Blob 下载与接口模块
│       ├── components/               # 公共组件与 TipTap 富文本编辑器
│       ├── router/                   # Vue Router 4 与双角色权限守卫
│       ├── stores/                   # Pinia 会话与 Toast 状态管理
│       ├── styles/                   # 全局与设计令牌样式（tokens.css）
│       ├── utils/                    # 下载文件名解析、日期格式化与分页辅助工具
│       └── views/                    # 公开页、认证页、用户中心与管理后台视图
├── database/migrations/              # 历史库增量迁移 SQL
├── docs/                             # API 文档、Postman 集合与运维手册
│   ├── api.md                        # RESTful API 接口说明
│   ├── postman-collection.json       # Postman v2.1 全量接口测试集合
│   ├── architecture.md               # 系统架构说明
│   └── media-lifecycle-runbook.md    # 媒体资产运维与清理手册
├── database.sql                      # 根目录标准建库与加密测试数据脚本
├── docker-compose.yml                # MySQL + Redis + Backend + Frontend 一键编排
├── .env.example                      # 脱敏环境变量模板
├── .gitignore                        # 排除构建产物、依赖、IDE 配置与上传目录
└── README.md
```

## 环境变量与本地校验

后端支持全部敏感配置环境变量外部化（详见 [application.yml](backend/src/main/resources/application.yml) 与 [.env.example](.env.example)）：

| 环境变量 | 默认值 | 说明 |
| --- | --- | --- |
| `DB_URL` | `jdbc:mysql://localhost:3306/personal_blog?...` | JDBC 数据库连接地址 |
| `DB_USERNAME` / `DB_PASSWORD` | `root` / 空 | 数据库账号与密码（严禁在代码中硬编码） |
| `REDIS_HOST` / `REDIS_PORT` | `localhost` / `6379` | Redis 地址（本地无 Redis 时自动降级至本地内存缓存、黑名单与在线统计） |
| `JWT_SECRET` | 开发占位密钥 | JWT 签名密钥（生产环境须替换为 ≥32 字节强密钥） |
| `CORS_ALLOWED_ORIGINS` | 本地前端白名单 | 允许跨域的 Origin 白名单（禁止使用 `*`） |
| `BLOG_UPLOAD_DIR` | 默认源码目录 `docs/uploads` | 上传持久化目录（容器/外部部署必须显式指定） |
| `BLOG_MEDIA_CLEANUP_ENABLED` | `false` | 后台孤立媒体清理开关（默认关闭保护真实数据） |

本地自动化校验命令：

```powershell
# 1. 后端单元测试与可执行 JAR 打包（在 backend/ 目录下，建议使用 JDK 21）
.\mvnw.cmd test "-Dblog.test.media.database=false"
.\mvnw.cmd clean package -DskipTests

# 2. 前端静态检查、类型检查、单元测试与生产构建（在 frontend/ 目录下）
pnpm lint
pnpm exec vue-tsc --noEmit -p tsconfig.app.json
pnpm test
pnpm build
```

## 许可证

[MIT License](LICENSE)
