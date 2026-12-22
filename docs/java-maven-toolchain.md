# Java / Maven 工具链指南

本指南用于从仓库源码配置开发环境、运行自动化测试、打包 SpringBoot 可执行 JAR 及启动前后端应用。命令示例以 Windows PowerShell 为准，默认从克隆得到的 `personal-blog-system` 根目录执行。

## 环境与配置职责

| 项目 | 约定 |
| --- | --- |
| 运行 JDK | 推荐 JDK 21（同时兼容 JDK 11/17/21 运行） |
| 编译目标 | Java 11（`pom.xml` 配置 `maven.compiler.release=11`） |
| 构建工具 | Maven Wrapper `3.9.16`（`backend/mvnw.cmd`） |
| Web 框架与容器 | SpringBoot `2.7.18`（内嵌 Tomcat，根路径 `/`、端口 `8080`） |
| 测试框架 | SpringBoot Test（JUnit 5 + JUnit Vintage 兼容 JUnit 4）、Mockito `5.14.2`、Surefire `3.5.4` |
| 日志与编码 | SLF4J + Logback（`backend/src/main/resources/logback-spring.xml`，统一 UTF-8） |
| JDBC 驱动与连接池 | `mysql-connector-j:8.0.33` + `druid-spring-boot-starter:1.2.20` |
| 前端工具链 | Node.js + pnpm `11.19.0`（见 `frontend/package.json` 的 `packageManager`） |

核心工具链文件：

| 文件 | 作用 |
| --- | --- |
| `backend/pom.xml` | Java 11 编译目标、SpringBoot/MyBatis/POI/SpringDoc 依赖及 Surefire Mockito agent 与 UTF-8 参数 |
| `backend/.mvn/jvm.config` | Maven 主 JVM 的 UTF-8 编码参数 |
| `backend/src/main/resources/application*.yml` | 主配置（环境变量外部化）与 `dev`/`prod` Profile；`dev` 自动可选加载被忽略的 `application-local.yml` |
| `backend/src/main/resources/logback-spring.xml` | SLF4J 控制台日志编码与格式 |
| `backend/src/test/java/com/blog/ToolchainEnvironmentTest.java` | 测试 JVM 版本、UTF-8 编码与 Mockito agent 预加载验证 |

上述配置与测试源码纳入 Git；生成的 `backend/target/`、`frontend/dist/`、日志及本机敏感配置（`application-local.yml`、`db.properties`、`.env`）均由 `.gitignore` 排除。

## 准备当前终端

先安装 JDK 21、MySQL 8.0（或 MariaDB 10.4+）、Node.js 与 pnpm（可选安装 Redis 7；本机无 Redis 时后端会自动平滑降级至本地内存缓存、黑名单与在线用户统计，无需额外安装即可零报错启动）。

如需在当前 PowerShell 会话临时指定 JDK 21：

```powershell
$env:JAVA_HOME = Read-Host '请输入 JDK 21 安装目录'
$env:Path = "$env:JAVA_HOME\bin;$env:Path"

& "$env:JAVA_HOME\bin\java.exe" -version
Push-Location backend
try {
    .\mvnw.cmd -version
    if ($LASTEXITCODE -ne 0) { throw 'Maven 环境检查失败。' }
} finally {
    Pop-Location
}
```

输出应显示 Java 21 与 Apache Maven 3.9.16。数据库初始化与环境变量配置参见 [README](../README.md)。

## 本地敏感配置方式

切勿将真实数据库密码写入已跟踪的 `application.yml`，可通过以下任一方式在本地注入：

1. **推荐（环境变量）**：在当前终端设置 `DB_URL`、`DB_USERNAME`、`DB_PASSWORD`（以及可选的 `JWT_SECRET`、`REDIS_HOST`、`BLOG_UPLOAD_DIR`）。
2. **本地覆盖文件**：在 `backend/src/main/resources/` 下新建被 `.gitignore` 忽略的 `application-local.yml`（`application-dev.yml` 已通过 `optional:classpath:application-local.yml` 自动加载）。

## 构建与启动

### 方式一：本地前后端分离运行

```powershell
# 1. 启动 SpringBoot 后端（默认监听 http://localhost:8080，后台媒体清理默认关闭）
Push-Location backend
try {
    .\mvnw.cmd spring-boot:run
} finally {
    Pop-Location
}
```

或打包为可执行 JAR 启动：

```powershell
Push-Location backend
try {
    .\mvnw.cmd clean package -DskipTests
    java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -jar target\personal-blog-backend.jar
} finally {
    Pop-Location
}
```

```powershell
# 2. 另开终端启动 Vue 3 前端开发服务器（默认监听 http://localhost:5173，自动代理 /api 与 /uploads）
Push-Location frontend
try {
    pnpm install --frozen-lockfile
    pnpm dev
} finally {
    Pop-Location
}
```

启动后核对：
- 后端会话接口：`http://localhost:8080/api/auth/session` 返回 `{"success":true,"data":{"authenticated":false,"user":null}}`
- 在线接口文档：`http://localhost:8080/swagger-ui.html` 与 `http://localhost:8080/v3/api-docs`
- 前端页面：`http://localhost:5173/` 可正常浏览文章与分类

### 方式二：Docker Compose 一键启动

```powershell
# 可选：复制脱敏示例后按需修改密码与 JWT_SECRET
Copy-Item .env.example .env
docker compose up -d --build
```

容器拉起 MySQL 8.0、Redis 7、SpringBoot 后端与 Nginx 前端，统一访问 `http://localhost`。

### 端口占用排查

如 `8080` 或 `5173` 被占用，可只读查询监听进程：

```powershell
Get-NetTCPConnection -LocalPort 8080, 5173 -State Listen -ErrorAction SilentlyContinue |
    Select-Object LocalAddress, LocalPort, OwningProcess
```

如需临时更换后端端口，可通过 `$env:SERVER_PORT = '18080'` 或 `--server.port=18080` 指定（注意同步调整前端 Vite 代理目标）。

## IDEA 配置

在 IntelliJ IDEA 中逐项核对以下设置：

| 设置 | 推荐值 |
| --- | --- |
| Project SDK | 本机 JDK 21 |
| Language level / Target bytecode | Java 11 |
| Maven home | 项目 Maven Wrapper（`backend/mvnw.cmd`） |
| Maven Importer / Runner JDK | JDK 21 |
| 启动方式 | 直接运行 `com.blog.PersonalBlogApplication`（内嵌 Tomcat，无需配置外部 Tomcat 9） |
| 运行环境变量 / VM options | 按需注入 `DB_PASSWORD` 等环境变量；确认 `blog.media.cleanup-enabled=false` |
| 控制台编码 | UTF-8 |

本地 `.idea/` 与 `*.iml` 已被 `.gitignore` 忽略，不提交到仓库。

## 自动化测试与排错

### 后端校验（在 `backend/` 目录下）

```powershell
# 运行全量单元测试（默认跳过需显式开启的真库兼容测试）
.\mvnw.cmd test "-Dblog.test.media.database=false"

# 专项验证测试 JVM 版本、UTF-8 编码与 Mockito agent 预加载（无需动态加载 agent）
.\mvnw.cmd test "-Dtest=ToolchainEnvironmentTest" `
    "-Dtoolchain.test.jvmArgs=-XX:-EnableDynamicAgentLoading" `
    "-Dblog.test.requireNoDynamicAgentLoading=true"
```

Surefire 会自动解析 Mockito JAR 路径并附加 `-javaagent`，正常测试无需添加 `net.bytebuddy.experimental=true`。未显式开启 `-Dblog.test.media.database=true` 时，`MediaDaoCompatibilityTest` 会按设计跳过，切勿为消除跳过数而直接连接日常或生产数据库。

### 前端校验（在 `frontend/` 目录下）

```powershell
pnpm lint
pnpm exec vue-tsc --noEmit -p tsconfig.app.json
pnpm test
pnpm build
```

### 中文乱码排查

如 Windows 终端出现中文乱码，请逐层核对：源码 UTF-8 编码 → `backend/.mvn/jvm.config` 与 Surefire UTF-8 参数 → `logback-spring.xml` `<charset>UTF-8</charset>` → PowerShell 输出编码。必要时可在当前终端执行：

```powershell
[Console]::OutputEncoding = New-Object System.Text.UTF8Encoding($false)
$OutputEncoding = [Console]::OutputEncoding
```
