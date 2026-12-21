package com.blog.media.service;

import com.blog.media.model.ManagedMediaKey;
import com.blog.media.model.MediaType;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 站内受管媒体 URL 解析器。
 * <p>
 * 只解析站内媒体路径，防止将外链或任意用户输入误判为可清理的本地物理文件。
 * 修复历史问题 10.12：对可读取的站内媒体 URL 安全剥离合法 {@code ?query} / {@code #fragment}
 * 后规范化为同一 {@link ManagedMediaKey}，同时严格保留禁止 {@code %} 编码路径、路径穿越与物理前缀等安全边界。
 */
public class ManagedMediaUrlParser {

    private static final Pattern SAFE_SEGMENT = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]*");

    /**
     * 解析站内受管媒体 URL 为稳定的媒体键；非法或非受管路径抛出 {@link IllegalArgumentException}。
     *
     * @param url 待解析 URL（支持可选上下文路径前缀以及合法 query/fragment）
     * @return 规范化后的站内媒体键
     */
    public static ManagedMediaKey parse(String url) {
        if (url == null || url.isEmpty() || !url.startsWith("/") || url.startsWith("//")) {
            throw new IllegalArgumentException("媒体 URL 必须是站内绝对路径");
        }
        if (containsControlOrWhitespace(url)) {
            throw new IllegalArgumentException("媒体 URL 包含非法空白或控制字符");
        }

        String path = stripQueryAndFragment(url);
        if (path.indexOf('%') >= 0) {
            throw new IllegalArgumentException("媒体 URL 路径不允许百分号编码");
        }

        String[] segments = path.substring(1).split("/", -1);
        for (String segment : segments) {
            if (!SAFE_SEGMENT.matcher(segment).matches()) {
                throw new IllegalArgumentException("媒体 URL 包含不安全路径段");
            }
        }

        for (int offset = 0; offset < segments.length; offset++) {
            if ("uploads".equals(segments[offset]) && segments.length == offset + 3) {
                return parsePublicKey(segments, offset);
            }
            if ("api".equals(segments[offset])
                    && segments.length == offset + 4
                    && "files".equals(segments[offset + 1])
                    && "download".equals(segments[offset + 3])) {
                return keyWithoutPhysicalPrefix(MediaType.ATTACHMENT, segments[offset + 2]);
            }
        }
        throw new IllegalArgumentException("媒体 URL 路径不受支持");
    }

    /**
     * 判断 URL 是否看起来像本系统的站内媒体路径（用于识别无法安全解析的站内伪路径并拒绝或人工复核）。
     * 外链、普通锚点和非媒体站内路由不会误报。
     *
     * @param url 待检查 URL
     * @return 疑似站内受管媒体路径返回 {@code true}
     */
    public static boolean isPotentialManagedUrl(String url) {
        if (url == null || url.isEmpty() || !url.startsWith("/") || url.startsWith("//")) {
            return false;
        }
        String path = stripQueryAndFragment(url);
        String lowerPath = path.toLowerCase(Locale.ROOT);
        if (lowerPath.contains("/uploads%") || lowerPath.contains("/api%2ffiles")) {
            return true;
        }
        String[] segments = path.substring(1).split("/", -1);
        for (int index = 0; index < segments.length; index++) {
            if ("uploads".equals(segments[index])) {
                return true;
            }
            if ("api".equals(segments[index])
                    && index + 1 < segments.length
                    && "files".equals(segments[index + 1])) {
                return true;
            }
        }
        return false;
    }

    /**
     * 尝试解析站内受管媒体 URL，解析失败时返回 {@link Optional#empty()}。
     *
     * @param url 待解析 URL
     * @return 解析结果
     */
    public static Optional<ManagedMediaKey> tryParse(String url) {
        try {
            return Optional.of(parse(url));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static String stripQueryAndFragment(String url) {
        int queryIndex = url.indexOf('?');
        int fragmentIndex = url.indexOf('#');
        int cutIndex = -1;
        if (queryIndex >= 0 && fragmentIndex >= 0) {
            cutIndex = Math.min(queryIndex, fragmentIndex);
        } else if (queryIndex >= 0) {
            cutIndex = queryIndex;
        } else if (fragmentIndex >= 0) {
            cutIndex = fragmentIndex;
        }
        return cutIndex >= 0 ? url.substring(0, cutIndex) : url;
    }

    private static boolean containsControlOrWhitespace(String value) {
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (Character.isISOControl(ch) || Character.isWhitespace(ch)) {
                return true;
            }
        }
        return false;
    }

    private static ManagedMediaKey parsePublicKey(String[] segments, int offset) {
        MediaType type;
        if ("avatars".equals(segments[offset + 1])) {
            type = MediaType.AVATAR;
        } else if ("images".equals(segments[offset + 1])) {
            type = MediaType.ARTICLE_IMAGE;
        } else {
            throw new IllegalArgumentException("公共媒体类型不受支持");
        }
        return keyWithoutPhysicalPrefix(type, segments[offset + 2]);
    }

    private static ManagedMediaKey keyWithoutPhysicalPrefix(MediaType type, String urlFileName) {
        if (urlFileName.startsWith("avatar_")
                || urlFileName.startsWith("image_")
                || urlFileName.startsWith("file_")) {
            throw new IllegalArgumentException("媒体 URL 不应包含物理存储前缀");
        }
        return new ManagedMediaKey(type, urlFileName);
    }
}
