package com.blog.media.service;

/**
 * 附件下载文件名解析服务接口。
 * <p>
 * 仅查询媒体元数据表并对原始上传文件名做响应头安全清洗，不参与物理路径解析。
 */
public interface AttachmentDownloadNameService {

    /**
     * 按规范化 URL 文件名解析安全的附件下载建议名。
     *
     * @param canonicalUrlFileName 去除物理前缀后的对外 UUID 文件名
     * @return 已清洗的安全下载文件名（元数据缺失时回退为 {@code canonicalUrlFileName}）
     */
    String resolveDownloadName(String canonicalUrlFileName);
}
