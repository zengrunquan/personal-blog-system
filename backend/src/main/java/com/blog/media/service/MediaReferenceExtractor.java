package com.blog.media.service;

import com.blog.media.model.ManagedMediaKey;
import com.blog.media.model.MediaReferenceType;
import com.blog.media.model.MediaType;

import javax.swing.text.MutableAttributeSet;
import javax.swing.text.html.HTML;
import javax.swing.text.html.HTMLEditorKit.ParserCallback;
import javax.swing.text.html.parser.ParserDelegator;
import java.io.IOException;
import java.io.StringReader;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 文章媒体引用提取器。
 * <p>
 * 使用容错 HTML 解析器提取正文与封面中的受管媒体引用，避免正则在嵌套或转义 HTML 上误判；
 * 同时显式收集无法安全解析的疑似站内媒体路径，防止在线保存静默漏记引用（修复 10.12）。
 */
public final class MediaReferenceExtractor {

    private MediaReferenceExtractor() {
    }

    /**
     * 提取正文与封面中的全部有效站内媒体引用（已自动规范化合法 query/fragment 并去重）。
     *
     * @param sanitizedHtml 已清洗的文章正文 HTML
     * @param coverImage    文章封面图片 URL
     * @return 站内媒体键到引用类型集合的映射
     */
    public static Map<ManagedMediaKey, Set<MediaReferenceType>> extract(
            String sanitizedHtml,
            String coverImage
    ) {
        return extractDetailed(sanitizedHtml, coverImage).getReferences();
    }

    /**
     * 提取文章媒体引用并同时报告所有无法安全解析的站内伪路径或非法封面类型。
     * <p>
     * 在线保存接口应检查 {@link ExtractionResult#hasInvalidManagedUrls()} 并在非空时显式报错；
     * 历史回填服务可将无效项计入人工复核队列。
     *
     * @param sanitizedHtml 已清洗的文章正文 HTML
     * @param coverImage    文章封面图片 URL
     * @return 包含有效引用与非法站内路径集合的提取结果
     */
    public static ExtractionResult extractDetailed(String sanitizedHtml, String coverImage) {
        Map<ManagedMediaKey, Set<MediaReferenceType>> references = new LinkedHashMap<>();
        Set<String> invalidManagedUrls = new LinkedHashSet<>();
        try {
            new ParserDelegator().parse(
                    new StringReader(sanitizedHtml == null ? "" : sanitizedHtml),
                    new ParserCallback() {
                        @Override
                        public void handleStartTag(
                                HTML.Tag tag,
                                MutableAttributeSet attributes,
                                int position
                        ) {
                            if (HTML.Tag.A.equals(tag)) {
                                inspect(attributes, HTML.Attribute.HREF);
                            } else if (HTML.Tag.IMG.equals(tag)) {
                                inspect(attributes, HTML.Attribute.SRC);
                            }
                        }

                        @Override
                        public void handleSimpleTag(
                                HTML.Tag tag,
                                MutableAttributeSet attributes,
                                int position
                        ) {
                            if (HTML.Tag.IMG.equals(tag)) {
                                inspect(attributes, HTML.Attribute.SRC);
                            }
                        }

                        private void inspect(MutableAttributeSet attributes, HTML.Attribute attribute) {
                            Object raw = attributes.getAttribute(attribute);
                            if (raw == null) {
                                return;
                            }
                            String url = raw.toString().trim();
                            if (url.isEmpty()) {
                                return;
                            }
                            Optional<ManagedMediaKey> parsed = ManagedMediaUrlParser.tryParse(url);
                            if (parsed.isPresent()) {
                                references.computeIfAbsent(
                                        parsed.get(),
                                        ignored -> EnumSet.noneOf(MediaReferenceType.class)
                                ).add(MediaReferenceType.ARTICLE_CONTENT);
                            } else if (ManagedMediaUrlParser.isPotentialManagedUrl(url)) {
                                invalidManagedUrls.add(url);
                            }
                        }
                    },
                    true
            );
        } catch (IOException e) {
            throw new IllegalArgumentException("解析文章媒体引用失败", e);
        }

        if (coverImage != null && !coverImage.trim().isEmpty()) {
            String trimmedCover = coverImage.trim();
            Optional<ManagedMediaKey> parsedCover = ManagedMediaUrlParser.tryParse(trimmedCover);
            if (parsedCover.isPresent()) {
                if (parsedCover.get().getMediaType() == MediaType.ARTICLE_IMAGE) {
                    references.computeIfAbsent(
                            parsedCover.get(),
                            ignored -> EnumSet.noneOf(MediaReferenceType.class)
                    ).add(MediaReferenceType.ARTICLE_COVER);
                } else {
                    invalidManagedUrls.add(trimmedCover);
                }
            } else if (ManagedMediaUrlParser.isPotentialManagedUrl(trimmedCover)) {
                invalidManagedUrls.add(trimmedCover);
            }
        }
        return new ExtractionResult(references, invalidManagedUrls);
    }

    /**
     * 统计历史数据中疑似站内媒体、但无法安全解析的 URL 数量，供回填报告人工复核。
     *
     * @param sanitizedHtml 文章正文 HTML
     * @param coverImage    文章封面 URL
     * @return 待人工复核的疑似站内媒体路径数量
     */
    public static int countManualReviewCandidates(String sanitizedHtml, String coverImage) {
        return extractDetailed(sanitizedHtml, coverImage).getInvalidManagedUrls().size();
    }

    /**
     * 文章媒体提取结果，同时保留有效引用与无法安全确认的站内疑似媒体路径。
     */
    public static final class ExtractionResult {
        private final Map<ManagedMediaKey, Set<MediaReferenceType>> references;
        private final Set<String> invalidManagedUrls;

        public ExtractionResult(
                Map<ManagedMediaKey, Set<MediaReferenceType>> references,
                Set<String> invalidManagedUrls
        ) {
            this.references = Collections.unmodifiableMap(references);
            this.invalidManagedUrls = Collections.unmodifiableSet(invalidManagedUrls);
        }

        public Map<ManagedMediaKey, Set<MediaReferenceType>> getReferences() {
            return references;
        }

        public Set<String> getInvalidManagedUrls() {
            return invalidManagedUrls;
        }

        public boolean hasInvalidManagedUrls() {
            return !invalidManagedUrls.isEmpty();
        }
    }
}
