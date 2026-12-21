package com.blog.util;

import org.springframework.web.util.HtmlUtils;

/**
 * 纯文本 HTML 转义工具。
 * <p>
 * 基于 Spring {@link HtmlUtils#htmlEscape(String)} 对非富文本字段（标题、摘要、昵称、简介、分类、评论）
 * 执行幂等转义，避免 XSS 注入并防止多次编辑导致重复实体编码（如 {@code &amp;amp;}）。
 */
public final class HtmlEscapeUtil {

    private HtmlEscapeUtil() {
    }

    /**
     * 对纯文本执行去首尾空白与幂等 HTML 转义。
     *
     * @param input 原始输入字符串
     * @return 转义后的字符串；入参为 {@code null} 时返回 {@code null}
     */
    public static String escapePlainText(String input) {
        if (input == null) {
            return null;
        }
        String trimmed = input.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        return HtmlUtils.htmlEscape(HtmlUtils.htmlUnescape(trimmed));
    }

    /**
     * 对非空可选纯文本执行转义；空白输入归一化为 {@code null}。
     *
     * @param input 可选纯文本
     * @return 转义后的非空字符串，空白时返回 {@code null}
     */
    public static String escapeNullablePlainText(String input) {
        if (input == null) {
            return null;
        }
        String trimmed = input.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return HtmlUtils.htmlEscape(HtmlUtils.htmlUnescape(trimmed));
    }
}
