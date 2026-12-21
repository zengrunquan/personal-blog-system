# 媒体文件生命周期运行手册

本手册用于头像、文章图片和附件的媒体元数据、业务引用、历史回填和延迟回收运维。二进制文件保存在持久化上传根目录的 `image/` 与 `file/` 子目录（本地源码目录默认 `docs/uploads/`，Docker 部署默认卷挂载 `/app/uploads`），回填与清理流程绝不移动或重命名历史业务文件。

## 状态和边界

```text
上传文件
   │
   ▼
TEMP ──被文章/头像引用──> ACTIVE ──零引用──> DELETE_PENDING
  │                                            │
  └─超过保留缓冲期──────────────────────────────┘
                                               ▼
                                           DELETING
                                      ┌────────┴────────┐
                                      ▼                 ▼
                                  DELETED       DELETE_FAILED（隔离，不可再引用）→ 退避重试
                                                    ▲
                                                    └── 认领超时恢复（10.13 竞态隔离）
```

- `LEGACY_PROTECTED` 表示历史上没有可确认业务引用的文件，`MISSING_BINARY` 表示数据库引用存在但物理文件缺失。这两个状态与未知文件都必须人工处理，清理器永不自动删除。
- **超时隔离规则（10.13）**：`DELETING` 认领超时后由下一轮恢复为 `DELETE_FAILED`（不再回到 `DELETE_PENDING`），且 `DELETING`、`DELETE_FAILED`、`DELETED` 永久禁止被重新引用或激活，防止慢清理线程恢复后误删已重新绑定的物理文件。
- 文章正文仅识别服务端清洗后的 `img[src]` 与 `a[href]`（规范化处理合法 `?query`/`#fragment`）；封面单独识别。头像、正文、封面引用分别记为 `USER_AVATAR`、`ARTICLE_CONTENT`、`ARTICLE_COVER`。`ARTICLE_CONTENT` 可引用头像、文章图片和附件，`ARTICLE_COVER` 仅允许文章图片，`USER_AVATAR` 仅允许头像；同一资产可被多篇文章或多个用户共享。

## 清理配置

SpringBoot 通过 `MediaConfig` 读取 `application.yml` 中的配置并由 `MediaCleanupConfig` 校验范围，支持命令行参数 / JVM `-D` 属性覆盖环境变量。**默认强制关闭自动清理（`blog.media.cleanup-enabled=false`）**，防止本地开发或未完成回填核验时误删上传文件。

| SpringBoot 属性 / JVM `-D` 参数 | 环境变量 | 当前默认值 | 允许范围 |
| --- | --- | --- | --- |
| `blog.media.cleanup-enabled` | `BLOG_MEDIA_CLEANUP_ENABLED` | `false` | `true` / `false` |
| `blog.media.retention-hours` | `BLOG_MEDIA_RETENTION_HOURS` | `24` | `1..8760` |
| `blog.media.interval-minutes` | `BLOG_MEDIA_CLEANUP_INTERVAL_MINUTES` | `30` | `1..1440` |
| `blog.media.batch-size` | `BLOG_MEDIA_CLEANUP_BATCH_SIZE` | `20` | `1..10000` |
| `blog.media.claim-timeout-minutes` | `BLOG_MEDIA_CLAIM_TIMEOUT_MINUTES` | `15` | `1..1440` |

> 说明：后台清理任务由 `PersonalBlogApplication` 上的 `@EnableScheduling` 与 `MediaCleanupServiceImpl#scheduledCleanup()` 的 `@Scheduled` 调度执行。配置非法值（如超出范围）会在 Spring 容器启动装配 `MediaCleanupConfig` Bean 时直接失败并记录错误，不会静默降级为危险默认值。

备份与维护报告包含真实业务数据，以下示例写入已被 `.gitignore` 排除的 `database/backups/`，运维时应另行保存异地或独立副本。

## 首次上线门禁

以下步骤必须在停止应用、已获明确授权的独立维护窗口内执行。是否需要建表迁移取决于目标库当前结构。示例以 Windows PowerShell 为准，从 `personal-blog-system` 仓库根目录执行；先按[工具链指南](java-maven-toolchain.md)准备 JDK 21 与 MySQL 客户端，核对数据库连接信息与实际上传根目录，绝不把密码写入脚本。各步骤应分段执行并核对输出，不要整段盲跑。

### 1. 停止应用并建立可验证备份

在迁移、回填和人工核对完成前必须保持清理器关闭。数据库备份与上传目录备份必须全部校验通过，才允许执行迁移 SQL：

```powershell
Set-StrictMode -Version Latest

$repoRoot = (Get-Location).Path
if (-not (Test-Path -LiteralPath (Join-Path $repoRoot 'backend\pom.xml')) -or
    -not (Test-Path -LiteralPath (Join-Path $repoRoot 'frontend\package.json'))) {
    throw '请从 personal-blog-system 仓库根目录执行维护步骤。'
}
$timestamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$backupRoot = Join-Path $repoRoot "database\backups\media-lifecycle\$timestamp"
$reportRoot = Join-Path $backupRoot 'reports'
New-Item -ItemType Directory -Path $backupRoot -Force | Out-Null
New-Item -ItemType Directory -Path $reportRoot -Force | Out-Null

$dbUser = 'root'
$dbName = 'personal_blog'
# 若部署环境使用自定义目录，把下一行改为与应用 BLOG_UPLOAD_DIR 或 -Dblog.upload.dir 一致的绝对路径。
$uploadRoot = Join-Path $repoRoot 'docs\uploads'
if (-not [IO.Path]::IsPathRooted($uploadRoot)) {
    throw "上传根目录必须是绝对路径：$uploadRoot"
}
if (-not (Test-Path -LiteralPath $uploadRoot -PathType Container)) {
    throw "上传根目录不存在：$uploadRoot"
}
$uploadRoot = (Resolve-Path -LiteralPath $uploadRoot).Path.TrimEnd('\')

$env:BLOG_UPLOAD_DIR = $uploadRoot
$env:BLOG_MEDIA_CLEANUP_ENABLED = 'false'
Write-Host "本次维护使用上传根目录：$uploadRoot"

$dumpFile = Join-Path $backupRoot "$dbName.sql"
& mysqldump --single-transaction --routines --triggers "-u$dbUser" '-p' $dbName "--result-file=$dumpFile"
$dumpExitCode = $LASTEXITCODE
if ($dumpExitCode -ne 0 -or -not (Test-Path -LiteralPath $dumpFile)) {
    throw "mysqldump 失败，exitCode=$dumpExitCode，文件=$dumpFile"
}
if ((Get-Item -LiteralPath $dumpFile).Length -le 0) {
    throw "mysqldump 生成了空文件：$dumpFile"
}

$uploadBackup = Join-Path $backupRoot 'uploads'
New-Item -ItemType Directory -Path $uploadBackup -Force | Out-Null
robocopy $uploadRoot $uploadBackup /E /COPY:DAT /DCOPY:DAT /R:1 /W:1 /XJ /NFL /NDL
$copyExitCode = $LASTEXITCODE
# robocopy 的 0..7 都表示成功或可接受的复制差异，8 及以上才是失败。
if ($copyExitCode -gt 7) {
    throw "上传目录备份失败，robocopy exitCode=$copyExitCode"
}

function Get-MediaManifest {
    param([Parameter(Mandatory = $true)][string]$Root)

    $base = (Resolve-Path -LiteralPath $Root).Path.TrimEnd('\')
    @(Get-ChildItem -LiteralPath $Root -File -Recurse | ForEach-Object {
        $relative = $_.FullName.Substring($base.Length).TrimStart('\', '/')
        [PSCustomObject]@{
            RelativePath = $relative
            Length       = $_.Length
            SHA256       = (Get-FileHash -LiteralPath $_.FullName -Algorithm SHA256).Hash
        }
    }) | Sort-Object RelativePath
}

$sourceManifest = @(Get-MediaManifest -Root $uploadRoot)
$backupManifest = @(Get-MediaManifest -Root $uploadBackup)
$sourceManifestFile = Join-Path $backupRoot 'uploads-source-manifest.csv'
$backupManifestFile = Join-Path $backupRoot 'uploads-backup-manifest.csv'
$sourceManifest | Export-Csv -LiteralPath $sourceManifestFile -NoTypeInformation -Encoding UTF8
$backupManifest | Export-Csv -LiteralPath $backupManifestFile -NoTypeInformation -Encoding UTF8

$sourceEntries = @($sourceManifest | ForEach-Object { "$($_.RelativePath)|$($_.Length)|$($_.SHA256)" })
$backupEntries = @($backupManifest | ForEach-Object { "$($_.RelativePath)|$($_.Length)|$($_.SHA256)" })
$manifestDiff = Compare-Object -ReferenceObject $sourceEntries -DifferenceObject $backupEntries
if ($null -ne $manifestDiff) {
    $manifestDiff | Format-Table -AutoSize | Out-String | Write-Error
    throw '上传目录源与备份的相对路径、大小或 SHA-256 不一致'
}
Write-Host "数据库备份：$dumpFile"
Write-Host "上传目录备份：$uploadBackup"
Write-Host "上传文件清单：$sourceManifestFile、$backupManifestFile"
```

`mysqldump` 的 `-p` 会交互提示密码，命令行、PowerShell 历史与报告中都不应出现明文密码。

### 2. 执行迁移并构造回填运行时 Classpath

确认备份脚本退出码为 0、SQL dump 非空且两个上传清单一致后，评审并执行 [database/migrations/2026-08-31-add-media-lifecycle.sql](../database/migrations/2026-08-31-add-media-lifecycle.sql)。**不要用根目录 `database.sql` 覆盖已有数据库**。

`MediaBackfillCommand` 会以 `WebApplicationType.NONE` 启动非 Web SpringBoot 上下文并自动读取当前环境的 `DB_URL`、`DB_USERNAME`、`DB_PASSWORD`（或本地被忽略的 `application-local.yml`），同时强制锁定 `blog.media.cleanup-enabled=false`。

```powershell
$migrationFile = Join-Path $repoRoot 'database\migrations\2026-08-31-add-media-lifecycle.sql'
Get-Content -LiteralPath $migrationFile -Raw | & mysql "-u$dbUser" '-p' $dbName
if ($LASTEXITCODE -ne 0) {
    throw "媒体生命周期迁移失败，exitCode=$LASTEXITCODE"
}

Push-Location (Join-Path $repoRoot 'backend')
try {
    & .\mvnw.cmd -DskipTests compile
    if ($LASTEXITCODE -ne 0) { throw 'Maven 编译失败，停止回填' }

    & .\mvnw.cmd dependency:build-classpath "-Dmdep.outputFile=target\runtime-classpath.txt"
    if ($LASTEXITCODE -ne 0) { throw 'Maven 依赖 classpath 生成失败，停止回填' }

    $classesPath = (Resolve-Path -LiteralPath 'target\classes').Path
    $dependencyClasspath = (Get-Content -LiteralPath 'target\runtime-classpath.txt' -Raw).Trim()
    $mediaRuntimeClasspath = "$classesPath;$dependencyClasspath"
    $javaCommand = @(
        '-Dfile.encoding=UTF-8',
        '-Dstdout.encoding=UTF-8',
        '-Dstderr.encoding=UTF-8',
        '-cp', $mediaRuntimeClasspath,
        'com.blog.media.maintenance.MediaBackfillCommand'
    )
} finally {
    Pop-Location
}
```

### 3. dry-run、人工核对、apply 与幂等复核

下面脚本同时保存完整控制台输出与独立 JSON 报告，通过匹配单行 JSON 提取结构化结果，避免被 SpringBoot 启动日志干扰：

```powershell
Push-Location (Join-Path $repoRoot 'backend')
try {
    function Invoke-MediaBackfill {
        param(
            [Parameter(Mandatory = $true)][string]$Mode,
            [Parameter(Mandatory = $true)][string]$RawOutputPath,
            [Parameter(Mandatory = $true)][string]$JsonReportPath
        )

        $output = @(& java @javaCommand $Mode)
        $exitCode = $LASTEXITCODE
        $output | Set-Content -LiteralPath $RawOutputPath -Encoding UTF8
        if ($exitCode -ne 0) {
            throw "历史媒体回填 $Mode 失败，exitCode=$exitCode；详见 $RawOutputPath"
        }
        $jsonLines = @($output | Where-Object { $_ -match '^\s*\{.*\}\s*$' })
        if ($jsonLines.Count -ne 1) {
            throw "回填 $Mode 未产生唯一 JSON 报告；详见 $RawOutputPath"
        }
        $jsonLines[0] | Set-Content -LiteralPath $JsonReportPath -Encoding UTF8
        return ($jsonLines[0] | ConvertFrom-Json)
    }

    $dryRunBefore = Invoke-MediaBackfill `
        -Mode '--dry-run' `
        -RawOutputPath (Join-Path $reportRoot 'dry-run-before.raw.log') `
        -JsonReportPath (Join-Path $reportRoot 'dry-run-before.json')

    if ([IO.Path]::GetFullPath([string]$dryRunBefore.storageRoot) -ne $uploadRoot) {
        throw "回填实际使用的 storageRoot 与备份根目录不一致：$($dryRunBefore.storageRoot)"
    }
    $dryRunBefore | Format-List
    Write-Host '人工审查 manualReview、duplicateKeys、hashFailures、missingBinary 与 sourceSummary；未批准前不要执行 --apply。'

    # 仅在人工审查通过后再执行 --apply；--apply 只写媒体元数据和引用，不改动物理文件。
    $applyOutput = @(& java @javaCommand '--apply')
    $applyExitCode = $LASTEXITCODE
    $applyOutput | Set-Content -LiteralPath (Join-Path $reportRoot 'apply.raw.log') -Encoding UTF8
    if ($applyExitCode -ne 0) {
        throw "历史媒体回填 --apply 失败，exitCode=$applyExitCode"
    }

    $dryRunAfter = Invoke-MediaBackfill `
        -Mode '--dry-run' `
        -RawOutputPath (Join-Path $reportRoot 'dry-run-after.raw.log') `
        -JsonReportPath (Join-Path $reportRoot 'dry-run-after.json')

    $stableFields = @(
        'storageRoot', 'sourceSummary', 'usersScanned', 'articlesScanned', 'filesScanned',
        'activeAssets', 'protectedAssets', 'missingBinary', 'referencesCreated',
        'manualReview', 'duplicateKeys', 'hashFailures'
    )
    foreach ($field in $stableFields) {
        if ([string]$dryRunBefore.$field -ne [string]$dryRunAfter.$field) {
            throw "apply 后 dry-run 字段发生变化：$field，before=$($dryRunBefore.$field)，after=$($dryRunAfter.$field)"
        }
    }
    Write-Host '第二次 dry-run 与首次报告一致，回填结果满足幂等核对。'
} finally {
    Pop-Location
}
```

只有在第二次 `--dry-run` 与首次报告完全一致、人工复核项已确认处理、且上传根目录仍与备份一致后，才允许按需启用后台清理器。首次开启建议保持 24 小时缓冲并观察至少一轮：

```text
-Dblog.media.cleanup-enabled=true
-Dblog.media.retention-hours=24
-Dblog.media.interval-minutes=30
-Dblog.media.batch-size=20
-Dblog.media.claim-timeout-minutes=15
```

（或通过对应环境变量 `BLOG_MEDIA_CLEANUP_ENABLED=true` 等传入。）

## 独立 MySQL 8 / MariaDB 验收门禁

以下验收必须使用可丢弃的独立测试 schema、临时上传根目录与两个独立数据库连接，绝不连接真实业务库，也不能以单元测试替代真实数据库并发验收：

1. 备份或新建测试 schema 后执行迁移脚本，核对 `CHECK`、唯一索引与全部外键。
2. 构造多篇文章共享同一媒体、头像与正文共享同一媒体的测试数据；分别删除文章、分类与用户，确认 `media_reference` 按外键级联删除，而 `media_asset` 与物理文件不会被请求线程直接删除。
3. 使用两个连接同时执行认领流程（设置 `SET SESSION innodb_lock_wait_timeout = 5`），确认同一 `DELETE_PENDING` 资产只被一个连接锁定认领。认领查询使用普通 `LIMIT 1 FOR UPDATE` 以兼容 MariaDB 10.4（见[数据库兼容性说明](xampp-media-cleanup-fix.md)）；验证锁等待超时能正常回滚并记录异常，且不影响后续轮次。
4. 构造 `delete_after` 分别为当前时间前 1 秒、后 1 秒与恰好相等的资产，确认到期条件为 `<=`：未到期不清理，恰好到期允许认领。
5. 构造过期 `DELETING` 且 `claimed_at` 早于认领超时的记录，模拟进程退出后确认下一轮 `recoverStaleClaims` 将其恢复为隔离状态 `DELETE_FAILED` 且无法再被业务引用；同时验证 claim token 不匹配时无法标记 `DELETED` 或 `DELETE_FAILED`。
6. 验收结束后仅清理本次创建的临时测试 schema 与临时上传目录，清理前再次核对具体路径。

## 日常观测

- 上传成功后（单文件与批量上传均同）应看到 `media_asset.status=TEMP`，`delete_after` 为当前时间后 `retention-hours` 小时。
- 文章保存或头像替换提交后，应看到对应 `media_reference`，资产转为 `ACTIVE`。
- 文章移除资源、删除文章、分类级联或删除用户后，只检查引用解除；物理文件不应在请求线程立即删除。
- 清理器 SLF4J 日志包含 `mediaId`、`storageName`、`claimToken` 与异常堆栈。物理文件已不存在视为幂等成功；删除 I/O 失败进入 `DELETE_FAILED`，指数退避重试间隔为 `min(2^attempt 小时, 24 小时)`。
- `DELETING` 超过 `claim-timeout-minutes` 未结束时，下一轮自动恢复为 `DELETE_FAILED` 隔离重试状态。

## 故障处理和回退

- **数据库事务失败**：上传服务（含批量上传）自动补偿删除本次新落盘文件；若补偿删盘也失败，会同时记录原异常与删除异常，先保留文件并人工核查。
- **清理器参数非法**：Spring 容器启动初始化 `MediaCleanupConfig` 时直接抛出 `IllegalArgumentException` 并记录错误，不会回退到危险默认值。修正参数后重启即可。
- **回填失败**：保持 `blog.media.cleanup-enabled=false`，保留原表与原上传目录，查看 SLF4J 错误日志排查后重试 `--dry-run`，切勿手动删除或移动历史文件。
- **应用版本回退**：可直接回退后端可执行 JAR 或 Docker 镜像，但不要因应用回退删除上传持久化目录或 Docker `uploads_data` 数据卷。仅在确认库表结构受损且重新获得授权时，才从完整备份恢复数据库。
