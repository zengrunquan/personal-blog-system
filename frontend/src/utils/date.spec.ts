import { describe, expect, it } from 'vitest'
import { formatServerDate, formatServerDateTime, parseServerDate } from './date'

describe('date utils', () => {
  it('兼容 ISO-8601 与空格分隔时间字符串', () => {
    const iso = parseServerDate('2026-12-22T14:30:00+08:00')
    expect(iso).not.toBeNull()
    expect(iso?.getFullYear()).toBe(2026)

    const space = parseServerDate('2026-12-22 14:30:00')
    expect(space).not.toBeNull()
    expect(space?.getFullYear()).toBe(2026)
  })

  it('对空值与非法时间返回安全占位而非 Invalid Date', () => {
    expect(parseServerDate(undefined)).toBeNull()
    expect(parseServerDate('')).toBeNull()
    expect(parseServerDate('not-a-date')).toBeNull()
    expect(formatServerDate('')).toBe('—')
    expect(formatServerDateTime(null)).toBe('—')
    expect(formatServerDate('invalid', '')).toBe('')
  })
})
