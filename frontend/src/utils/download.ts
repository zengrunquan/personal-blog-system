function stripControlChars(value: string): string {
  let result = ''
  for (const ch of value) {
    const code = ch.codePointAt(0) ?? 0
    if (code >= 0x20 && code !== 0x7f) {
      result += ch
    }
  }
  return result
}

function sanitizeFilename(raw: string, fallback: string): string {
  const normalized = stripControlChars(raw).replace(/\\/g, '/')
  const baseName = (normalized.split('/').pop() ?? '').trim()
  if (!baseName || baseName === '.' || baseName === '..') {
    return fallback
  }
  return baseName
}

/**
 * 解析 HTTP Content-Disposition 响应头中的下载文件名。
 * 优先解析 RFC 5987 的 UTF-8 `filename*`（承载中文原名），缺失或解码失败时回退到 ASCII `filename`。
 */
export function parseContentDispositionFilename(
  header: string | null | undefined,
  fallback = 'download',
): string {
  if (!header) return fallback

  const utf8Match = /filename\*\s*=\s*(?:UTF-8|utf-8)''([^;]+)/i.exec(header)
  if (utf8Match?.[1]) {
    const rawEncoded = utf8Match[1].trim().replace(/^"(.*)"$/, '$1')
    try {
      const decoded = decodeURIComponent(rawEncoded)
      const sanitized = sanitizeFilename(decoded, '')
      if (sanitized) return sanitized
    } catch {
      // 非法百分号编码时回退到普通 filename 参数或默认文件名。
    }
  }

  const quotedMatch = /filename\s*=\s*"([^"]+)"/i.exec(header)
  if (quotedMatch?.[1]) {
    return sanitizeFilename(quotedMatch[1], fallback)
  }

  const plainMatch = /filename\s*=\s*([^;\s]+)/i.exec(header)
  if (plainMatch?.[1]) {
    return sanitizeFilename(plainMatch[1], fallback)
  }

  return fallback
}

/**
 * 识别正文中的站内受管附件下载链接并提取规范 URL 文件名（兼容历史 WAR 上下文前缀）。
 * 外链或非受管附件路径返回 null，交由浏览器默认行为处理。
 */
export function extractManagedAttachmentFileName(
  rawHref: string | null | undefined,
): string | null {
  if (!rawHref || typeof window === 'undefined') return null
  const trimmed = rawHref.trim()
  if (!trimmed) return null

  let parsed: URL
  try {
    parsed = new URL(trimmed, window.location.origin)
  } catch {
    return null
  }

  if (parsed.origin !== window.location.origin) return null

  const match = /^(?:\/personal_blog_system_war_exploded)?\/api\/files\/([^/]+)\/download\/?$/.exec(
    parsed.pathname,
  )
  if (!match?.[1]) return null

  try {
    return decodeURIComponent(match[1])
  } catch {
    return match[1]
  }
}

/**
 * 在浏览器中通过临时 Object URL 触发 Blob 文件保存，并延时释放内存引用。
 */
export function triggerBlobDownload(blob: Blob, filename: string): void {
  const objectUrl = window.URL.createObjectURL(blob)
  const anchor = document.createElement('a')
  anchor.href = objectUrl
  anchor.download = filename
  anchor.style.display = 'none'
  document.body.appendChild(anchor)
  anchor.click()
  anchor.remove()
  window.setTimeout(() => {
    window.URL.revokeObjectURL(objectUrl)
  }, 1000)
}
