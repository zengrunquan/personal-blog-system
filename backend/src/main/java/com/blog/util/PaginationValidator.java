package com.blog.util;

/**
 * 分页边界校验工具。
 * <p>
 * 统一限制页码（1–100000）与每页条数（1–100），从源头消除传统 {@code (page - 1) * pageSize}
 * 整型溢出导致回绕第 1 页或负偏移量的历史隐患（10.15）。
 */
public final class PaginationValidator {

    /** 最小页码 */
    public static final int MIN_PAGE = 1;

    /** 最大允许页码 */
    public static final int MAX_PAGE = 100_000;

    /** 最小每页条数 */
    public static final int MIN_PAGE_SIZE = 1;

    /** 最大允许每页条数 */
    public static final int MAX_PAGE_SIZE = 100;

    private PaginationValidator() {
    }

    /**
     * 校验分页参数是否在安全范围内，超界时显式抛出 {@link IllegalArgumentException}。
     *
     * @param page     页码
     * @param pageSize 每页条数
     */
    public static void validate(int page, int pageSize) {
        if (page < MIN_PAGE || page > MAX_PAGE) {
            throw new IllegalArgumentException(
                    "页码 page 必须在 " + MIN_PAGE + " 到 " + MAX_PAGE + " 之间，实际值=" + page
            );
        }
        if (pageSize < MIN_PAGE_SIZE || pageSize > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException(
                    "每页条数 pageSize 必须在 " + MIN_PAGE_SIZE + " 到 " + MAX_PAGE_SIZE
                            + " 之间，实际值=" + pageSize
            );
        }
    }
}
