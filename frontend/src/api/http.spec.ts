import { describe, expect, it, vi } from 'vitest'
import { unwrap } from './http'
import { AppError, type ApiResponse } from './types'

describe('unwrap', () => {
  it('返回成功响应中的 data', async () => {
    const payload: ApiResponse<{ id: number }> = { success: true, data: { id: 7 } }
    const request = Promise.resolve({ data: payload })
    await expect(unwrap(request)).resolves.toEqual({ id: 7 })
  })

  it('保留后端业务错误码与字段错误，并记录错误上下文', async () => {
    const errorSpy = vi.spyOn(console, 'error').mockImplementation(() => {
      // 此用例主动触发业务错误，捕获预期日志并在下方验证，避免堆栈干扰测试输出。
    })

    try {
      const payload: ApiResponse<never> = {
        success: false,
        error: {
          code: 'VALIDATION_ERROR',
          message: '参数校验失败',
          fieldErrors: { title: '标题不能为空' },
        },
      }
      const request = Promise.resolve({ data: payload })
      const result = unwrap(request)

      await expect(result).rejects.toBeInstanceOf(AppError)
      await expect(result).rejects.toMatchObject({
        code: 'VALIDATION_ERROR',
        message: '参数校验失败',
        fieldErrors: { title: '标题不能为空' },
      } satisfies Partial<AppError>)

      expect(errorSpy).toHaveBeenCalledTimes(1)
      expect(errorSpy).toHaveBeenCalledWith(
        expect.stringMatching(
          /^\[DEBUG\] \d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}Z \[unwrap\] 请求失败$/,
        ),
        expect.any(AppError),
      )

      const loggedError = errorSpy.mock.calls[0]?.[1] as unknown
      await expect(result).rejects.toBe(loggedError)
    } finally {
      errorSpy.mockRestore()
    }
  })
})
