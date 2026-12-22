# 附件下载验证指南

本指南说明如何验证受保护附件下载行为。测试结论应记录实际版本、环境与结果，不以历史测试结果替代当前验收。

## 行为约定

- 附件下载接口为 `GET /api/files/{fileName}/download`，需携带有效 JWT（`Authorization: Bearer <token>`）；未登录、令牌过期或已注销黑名单请求均返回 `401`。
- 前端通过 Axios 以 `responseType: 'blob'` 请求下载，由 `WebMvcConfig` 显式暴露 `Content-Disposition` 响应头，前端工具 [download.ts](../frontend/src/utils/download.ts) 优先解析 RFC 5987 `filename*` 触发浏览器保存。
- 服务端在写入响应头与打开 `OutputStream` 之前定位物理文件，并经 `AttachmentDownloadNameService` 反查 `media_asset.original_name`（非加锁读，流写出期间不持有数据库事务），安全清洗后同时写入 ASCII 备用 `filename` 与 UTF-8 `filename*`。
- UUID 仅用于稳定 URL 与物理存储映射（`file/file_<UUID>.<ext>`），原始文件名不参与物理路径解析。
- 旧附件无有效原名或清洗后不可用时，回退使用稳定 UUID 文件名；若查询元数据发生数据库故障，由 `GlobalExceptionHandler` 前置拦截并返回 JSON 错误（瞬时连接/超时故障返回 `503 / SERVICE_UNAVAILABLE`，持久层错误返回 `500 / DATABASE_ERROR`），绝不降级输出文件内容或半截流。

## 自动化验证

按[工具链指南](java-maven-toolchain.md)准备 JDK 21 环境，在 `backend/` 目录下执行：

```powershell
.\mvnw.cmd test "-Dtest=Stage5ControllerMvcIntegrationTest,AttachmentDownloadNameServiceTest,UploadFileDownloadUtilTest"
```

在 `frontend/` 目录下可执行前端下载与文件名解析回归测试：

```powershell
pnpm test src/api/http.spec.ts src/views/public/ArticleDetailView.spec.ts src/views/user/EditorView.spec.ts
```

上述测试覆盖 MockMvc 下载响应、权限拦截、原名解析、RFC 5987 编码、503 查库故障前置拦截与前端 Blob 下载解析，但不替代真实浏览器落盘保存与独立数据库全链路核对。完整后端回归可执行 `.\mvnw.cmd test "-Dblog.test.media.database=false"`。

## 浏览器与文件核对

优先使用已有测试附件；需要上传新样本时，请使用独立测试库与临时上传根目录。

| 场景 | 核对内容 |
| --- | --- |
| 管理员、普通用户下载已有附件 | 建议保存文件名正确，文件内容完整可读 |
| 未登录或已注销令牌访问 | 返回 `401`，不返回任何文件内容 |
| 中文、空格、特殊字符文件名 | `Content-Disposition` 编码正确，保存名经过预期安全清洗 |
| 原名缺失或无效的旧附件 | 回退为稳定 UUID 文件名，正常下载 |
| 同名不同内容附件 | 各自内容独立准确，URL 与物理存储名不冲突 |
| 正文含旧上下文前缀附件链接 | 前端自动识别 `/personal_blog_system_war_exploded/api/files/.../download` 并以 JWT Blob 下载 |
| 编辑器预览模式点击受管附件 | 预览区拦截点击并走 JWT Blob 下载，不裸跳接口返回 `401` JSON |
| 重启 JAR / 重建容器后下载 | 文件仍来自持久化目录或数据卷，字节内容一致 |

浏览器可能为本地已存在的同名文件追加序号或替换操作系统禁止字符，排查时应结合响应头区分浏览器行为与服务端行为。

下载完成后只读比对服务器原文件与下载副本的字节大小及 SHA-256：

```powershell
$sourceFile = Read-Host '请输入服务器原文件路径'
$downloadFile = Read-Host '请输入下载副本路径'
Get-Item -LiteralPath $sourceFile, $downloadFile | Select-Object Name, Length
Get-FileHash -LiteralPath $sourceFile, $downloadFile -Algorithm SHA256
```

记录实际保存名、字节长度及 SHA-256 是否完全一致；未执行的场景显式标记为未验证。

附件下载验证不替代[媒体生命周期运行手册](media-lifecycle-runbook.md)中的数据库迁移、历史回填与清理器并发验收。
