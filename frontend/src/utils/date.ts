/**
 * 安全解析服务端时间字符串（兼容 ISO-8601 与空格分隔的 `yyyy-MM-dd HH:mm:ss` 格式，避免 Safari 返回 Invalid Date）。
 */
export function parseServerDate(raw: string | null | undefined): Date | null {
  if (!raw || !raw.trim()) return null
  const trimmed = raw.trim()
  const normalized = /^\d{4}-\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2}/.test(trimmed)
    ? trimmed.replace(/\s+/, 'T')
    : trimmed
  const parsed = new Date(normalized)
  return Number.isNaN(parsed.getTime()) ? null : parsed
}

export function formatServerDate(raw: string | null | undefined, fallback = '—'): string {
  const parsed = parseServerDate(raw)
  return parsed ? parsed.toLocaleDateString('zh-CN') : fallback
}

export function formatServerDateTime(raw: string | null | undefined, fallback = '—'): string {
  const parsed = parseServerDate(raw)
  return parsed ? parsed.toLocaleString('zh-CN') : fallback
}
