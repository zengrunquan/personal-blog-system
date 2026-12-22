package com.blog.util;

import org.springframework.web.util.HtmlUtils;

/**
 * 纯文本归一化与 HTML 文本转义工具。
 * <p>
 * 后端 JSON API 与 Vue 3 SPA 配合时，纯文本字段（标题、摘要、昵称、简介、分类、评论）以原文入库，
 * 展示层依靠 Vue 文本节点自动防 XSS，避免页面渲染、编辑框回填、模糊搜索与表格导出出现实体乱码；
 * 面向 HTML 上下文输出时提供基于 Spring {@link HtmlUtils#htmlEscape(String)} 的幂等转义方法，
 * 以及从已清洗 HTML 片段还原纯文本摘要的反转义方法。
 */
public final class HtmlEscapeUtil {

    private HtmlEscapeUtil() {
    }

    /**
     * 对非空纯文本做去首尾空白归一化（保留原始字符，不向数据库写入 HTML 实体）。
     *
     * @param input 原始输入字符串
     * @return 去首尾空白后的原文；入参为 {@code null} 时返回 {@code null}
     */
    public static String normalizePlainText(String input) {
        if (input == null) {
            return null;
        }
        return input.trim();
    }

    /**
     * 对可选纯文本做去首尾空白归一化；纯空白归一为 {@code null}。
     *
     * @param input 可选纯文本
     * @return 去首尾空白后的非空原文，空白时返回 {@code null}
     */
    public static String normalizeNullablePlainText(String input) {
        if (input == null) {
            return null;
        }
        String trimmed = input.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * 将已由 HTML 清洗器编码的文本片段还原为纯文本（用于自动提取文章摘要）。
     *
     * @param htmlText 含 HTML 实体的文本
     * @return 还原后的纯文本，入参为空时返回空串
     */
    public static String unescapeToPlainText(String htmlText) {
        if (htmlText == null || htmlText.isEmpty()) {
            return "";
        }
        return HtmlUtils.htmlUnescape(htmlText).trim();
    }

    /**
     * 面向 HTML 输出上下文的幂等 XSS 转义（基于 Spring {@link HtmlUtils#htmlEscape(String)}）。
     *
     * @param input 原始输入字符串
     * @return 转义后的 HTML 安全文本；入参为 {@code null} 时返回 {@code null}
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
     * 面向 HTML 输出上下文的可选文本幂等 XSS 转义；空白输入归一化为 {@code null}。
     *
     * @param input 可选文本
     * @return 转义后的非空 HTML 安全文本，空白时返回 {@code null}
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
