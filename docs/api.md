# RESTful API 文档

后端基于 **SpringBoot 2.7.18 + MyBatis 2.3.2** 提供纯前后端分离 JSON API，默认监听 `http://localhost:8080`（根路径 `/`）。在线交互式文档可通过 Swagger UI 访问：`http://localhost:8080/swagger-ui.html`（OpenAPI JSON：`http://localhost:8080/v3/api-docs`）；本地导入测试可使用同目录 [postman-collection.json](postman-collection.json)。

## 统一响应格式

```ts
type ApiResponse<T> =
  | { success: true; data: T; message?: string }
  | {
      success: false
      error: {
        code: string
        message: string
        fieldErrors?: Record<string, string>
      }
    }
```

全局错误码集中定义于 `com.blog.common.ErrorCode`（共 21 项）：`BAD_REQUEST`、`INVALID_JSON`、`VALIDATION_ERROR`、`INVALID_FILE_NAME`、`DRAFT_COMMENT_FORBIDDEN`、`UPDATE_FAILED`、`DELETE_FAILED`、`AUTH_REQUIRED`、`INVALID_CREDENTIALS`、`TOKEN_INVALID`、`TOKEN_EXPIRED`、`FORBIDDEN`、`ADMIN_REQUIRED`、`NOT_FOUND`、`METHOD_NOT_ALLOWED`、`CONFLICT`、`FILE_TOO_LARGE`、`INTERNAL_ERROR`、`DATABASE_ERROR`、`SERVICE_UNAVAILABLE`、`AUTH_CHECK_UNAVAILABLE`。

- 响应时间字段统一采用带时区偏移的 ISO-8601 格式（`yyyy-MM-dd'T'HH:mm:ssXXX`，`Asia/Shanghai`）。
- 参数校验失败返回 `400 VALIDATION_ERROR`，同时在顶层 `error.message` 与 `error.fieldErrors` 中返回具体失败原因。

## JWT 认证与权限控制

- 登录接口签发标准 **JWT（`jjwt 0.11.5`）** 访问令牌，客户端通过请求头 `Authorization: Bearer <token>` 传递（天然防 CSRF）。
- `AuthInterceptor` 在每次受保护请求时依次执行：JWT 验签与过期校验 → 注销黑名单检查（优先 Redis，无 Redis 自动降级本地内存黑名单）→ 实时查询数据库核验账号 `status`、`role` 与 `auth_version` → 刷新活跃在线心跳（30 分钟滑动窗口，优先 Redis ZSet，无 Redis 自动降级本地内存）。
- 账号被禁用、删除或状态变更导致 `auth_version` 递增后，旧令牌立即返回 `401 AUTH_REQUIRED`；公开读接口携带失效令牌时安全降级为访客身份。核验期间数据库不可用时返回 `503 AUTH_CHECK_UNAVAILABLE`。
- 写接口、个人中心、文件上传与附件下载要求登录；`/api/admin/**` 要求管理员角色（`role = 1`），普通用户访问返回 `403 ADMIN_REQUIRED`。

## 认证接口（`/api/auth`）

| 方法 | 路径 | 权限 | 说明 |
| --- | --- | --- | --- |
| GET | `/api/auth/session` | 公开（可选令牌） | 查询当前登录态，匿名访问固定返回 `{ authenticated: false, user: null }` |
| GET | `/api/auth/check-username` | 公开 | 无副作用检查 `username` 是否可注册 |
| POST | `/api/auth/register` | 公开 | 注册新普通用户（BCrypt 加密密码），返回 HTTP `201` |
| POST | `/api/auth/login` | 公开 | 校验凭据并签发 JWT（`token`、`expiresIn`、`user`） |
| POST | `/api/auth/logout` | 登录用户 | 将当前 JWT 按剩余 TTL 加入黑名单并即时移出活跃在线列表，后续复用立即 `401` |

## 首页、公开分类、文章与评论

| 方法 | 路径 | 权限 | 说明 |
| --- | --- | --- | --- |
| GET | `/api/home` | 公开 | 首页精选已发布文章、公开分类统计（仅已发布口径）与站点统计 |
| GET | `/api/categories` | 公开 | 全部分类及已发布文章数（走热点缓存，不含草稿） |
| GET | `/api/categories/{id}` | 公开 | 按 ID 查询公开分类详情 |
| GET | `/api/articles` | 公开 | 组合筛选（`category`/`q`）、白名单列排序（`sortBy`/`sortOrder`）与 PageHelper 分页（`page` 1–100000、`pageSize` 1–100） |
| GET | `/api/articles/{id}` | 公开/草稿限作者或管理员 | 查询文章详情与评论列表；他人不可见草稿统一返回 `404` |
| POST | `/api/articles` | 登录用户 | 发布新文章或保存草稿（校验分类存在性、封面 URL ≤255 字符及清洗后有效正文非空），返回 HTTP `201` |
| PUT | `/api/articles/{id}` | 作者或管理员 | 更新文章内容并同步媒体引用（同创建校验规则，文章不存在返回 `404`） |
| DELETE | `/api/articles/{id}` | 作者或管理员 | 删除文章并解除媒体引用（不阻塞直接删物理文件） |
| GET | `/api/articles/{articleId}/comments` | 公开/草稿限作者或管理员 | 查询可见文章的评论列表 |
| POST | `/api/articles/{articleId}/comments` | 登录用户 | 发表评论（成功返回 HTTP `201`）；他人草稿返回 `404`，本人/管理员草稿返回 `400 DRAFT_COMMENT_FORBIDDEN` |
| DELETE | `/api/comments/{id}` | 评论作者或管理员 | 删除指定评论 |

## 个人中心与媒体文件

| 方法 | 路径 | 权限 | 说明 |
| --- | --- | --- | --- |
| GET / PUT | `/api/me` | 登录用户 | 获取或更新当前用户昵称、邮箱与个人寄语（最多 200 字） |
| PUT | `/api/me/password` | 登录用户 | 校验原密码并修改登录密码 |
| GET | `/api/me/articles` | 登录用户 | 分页查询当前用户文章（支持 `status`、`category`、`q`、`sortBy`、`sortOrder`） |
| POST | `/api/me/avatar` | 登录用户 | `MultipartFile` 单文件头像上传并原子替换引用（≤5MB），返回 HTTP `201` |
| POST | `/api/uploads/images` | 登录用户 | 单张文章图片上传（JPG/PNG/GIF/WebP，≤5MB），返回 HTTP `201` |
| POST | `/api/uploads/files` | 登录用户 | 单个附件上传（≤10MB），返回 HTTP `201` |
| POST | `/api/uploads/images/batch` | 登录用户 | 多张文章图片批量上传（`files` 字段，单次最多 10 个，失败补偿），返回 HTTP `201` |
| POST | `/api/uploads/files/batch` | 登录用户 | 多个附件批量上传（`files` 字段，单次最多 10 个，失败补偿），返回 HTTP `201` |
| GET | `/api/files/{fileName}/download` | 登录用户 | 受保护附件下载，`OutputStream` 输出并返回 RFC 5987 `Content-Disposition` 原始文件名 |
| GET | `/uploads/{type}/{fileName}` | 公开 | 公开读取头像（`avatars`）与文章图片（`images`），防路径穿越与 MIME 嗅探 |

## 管理后台（`/api/admin`，仅 `role = 1` 管理员）

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/admin` 或 `/api/admin/dashboard` | 仪表盘核心统计（含 30 分钟滑动窗口真实活跃在线用户数 `onlineUsers`）与最新文章摘要 |
| GET | `/api/admin/users` | 用户动态筛选（`q`/`role`/`status`）、白名单列排序（`sortBy`/`sortOrder`）与分页 |
| PUT | `/api/admin/users/{id}/status` | 启用/禁用用户，同步递增 `auth_version` 撤权并在禁用时即时下线（禁止禁用当前管理员自身） |
| DELETE | `/api/admin/users/{id}` | 删除用户并即时移出活跃在线列表（禁止删除当前管理员自身） |
| GET | `/api/admin/articles` | 全量文章动态筛选（`status`/`category`/`userId`/`q`）、白名单列排序与分页 |
| DELETE | `/api/admin/articles/{id}` | 删除单篇文章 |
| POST | `/api/admin/articles/batch-delete` | 批量删除文章（入参去重校验，返回文章表真实受影响行数 `deleted`） |
| GET | `/api/admin/articles/export` | 全量文章导出，默认 `format=csv`（单流 UTF-8 BOM + 公式首字符防护），支持 `format=xlsx` |
| GET | `/api/admin/articles/export/excel` | 使用 Apache POI（`XSSFWorkbook`）导出全量文章为 `.xlsx` 报表 |
| GET / POST | `/api/admin/categories` | 获取全量口径分类列表（含草稿文章数）或创建新分类（`POST` 返回 HTTP `201`） |
| PUT / DELETE | `/api/admin/categories/{id}` | 更新分类或删除分类（级联清理下属文章与评论） |

## 统一分页结构

```ts
interface PageResult<T> {
  items: T[]
  page: number
  pageSize: number
  total: number
  totalPages: number
}
```
