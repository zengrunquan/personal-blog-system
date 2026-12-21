package com.blog.media.service;

import com.blog.api.upload.UploadStorage;
import com.blog.media.model.MediaType;
import org.springframework.web.multipart.MultipartFile;

import javax.servlet.http.Part;
import java.io.IOException;
import java.util.List;

/**
 * 媒体上传应用服务接口。
 * <p>
 * 完整支持头像单文件上传、文章图片/附件单文件上传以及多文件批量上传，
 * 并在数据库元数据写入失败时负责自动补偿删除已落盘物理文件。
 */
public interface MediaUploadService {

    /** 单次批量上传允许的最大文件数量 */
    int MAX_BATCH_FILES = 10;

    /**
     * 使用 Spring {@link MultipartFile} 上传单个文章图片或附件，初始状态登记为 {@code TEMP}。
     *
     * @param file        上传文件
     * @param type        媒体类型（仅支持 {@link MediaType#ARTICLE_IMAGE} 或 {@link MediaType#ATTACHMENT}）
     * @param userId      上传用户 ID
     * @param contextPath 应用上下文路径（前后端分离 JAR 部署为空字符串）
     * @return 上传结果元数据
     * @throws IOException 落盘或元数据写入失败
     */
    UploadStorage.UploadResult upload(
            MultipartFile file,
            MediaType type,
            Integer userId,
            String contextPath
    ) throws IOException;

    /**
     * 使用 Spring {@link MultipartFile} 批量上传多个文章图片或附件。
     * <p>
     * 前置校验全部文件合法性；任一文件写入或批量元数据事务失败时，自动补偿删除已写入的全部物理文件。
     *
     * @param files       上传文件数组
     * @param type        媒体类型（仅支持 {@link MediaType#ARTICLE_IMAGE} 或 {@link MediaType#ATTACHMENT}）
     * @param userId      上传用户 ID
     * @param contextPath 应用上下文路径
     * @return 按入参顺序排列的上传结果列表
     * @throws IOException 落盘或元数据写入失败
     */
    List<UploadStorage.UploadResult> uploadBatch(
            MultipartFile[] files,
            MediaType type,
            Integer userId,
            String contextPath
    ) throws IOException;

    /**
     * 使用 Spring {@link MultipartFile} 上传并替换当前用户头像，原子更新媒体资产、用户头像与媒体引用。
     *
     * @param file        头像图片文件
     * @param userId      用户 ID
     * @param contextPath 应用上下文路径
     * @return 头像上传结果元数据
     * @throws IOException 落盘或元数据写入失败
     */
    UploadStorage.UploadResult replaceAvatar(
            MultipartFile file,
            Integer userId,
            String contextPath
    ) throws IOException;

    /**
     * 过渡期兼容旧 Servlet {@link Part} 上传，将于阶段 5 迁移全部 Controller 后移除。
     *
     * @deprecated 请使用 {@link #upload(MultipartFile, MediaType, Integer, String)}
     */
    @Deprecated
    UploadStorage.UploadResult upload(
            Part part,
            MediaType type,
            Integer userId,
            String contextPath
    ) throws IOException;

    /**
     * 过渡期兼容旧 Servlet {@link Part} 头像替换，将于阶段 5 迁移全部 Controller 后移除。
     *
     * @deprecated 请使用 {@link #replaceAvatar(MultipartFile, Integer, String)}
     */
    @Deprecated
    UploadStorage.UploadResult replaceAvatar(
            Part part,
            Integer userId,
            String contextPath
    ) throws IOException;
}
