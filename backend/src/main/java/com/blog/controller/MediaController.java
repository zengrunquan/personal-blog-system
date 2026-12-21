package com.blog.controller;

import com.blog.api.response.ApiResponse;
import com.blog.api.security.CurrentPrincipal;
import com.blog.api.upload.PublicMediaResolver;
import com.blog.api.upload.UploadPolicy;
import com.blog.api.upload.UploadStorage;
import com.blog.common.ErrorCode;
import com.blog.entity.User;
import com.blog.exception.BusinessException;
import com.blog.media.model.MediaType;
import com.blog.media.service.AttachmentDownloadNameService;
import com.blog.media.service.MediaUploadService;
import com.blog.media.storage.StorageRootResolver;
import com.blog.util.UploadFileDownloadUtil;
import com.blog.vo.UploadVo;
import com.blog.vo.VoMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/**
 * 媒体上传、附件登录下载与公开图片读取控制器。
 * <p>
 * 完整覆盖文章图片/附件单文件上传、多文件批量上传（Spring {@link MultipartFile} + {@code @RequestParam}）、
 * 登录后附件下载（{@code OutputStream} + RFC 5987 {@code Content-Disposition}）与公开图片防路径穿越读取。
 */
@RestController
@Tag(name = "媒体与文件接口", description = "单文件/多文件批量上传、附件登录下载与公开图片访问")
public class MediaController {

    private static final Logger LOGGER = LoggerFactory.getLogger(MediaController.class);
    private static final String ATTACHMENT_PREFIX = "file_";

    private final MediaUploadService mediaUploadService;
    private final AttachmentDownloadNameService downloadNameService;
    private final String configuredUploadDir;

    @Autowired
    public MediaController(
            MediaUploadService mediaUploadService,
            AttachmentDownloadNameService downloadNameService,
            @Value("${blog.upload.dir:}") String configuredUploadDir
    ) {
        this.mediaUploadService = Objects.requireNonNull(mediaUploadService, "mediaUploadService 不能为空");
        this.downloadNameService = Objects.requireNonNull(
                downloadNameService, "downloadNameService 不能为空"
        );
        this.configuredUploadDir = configuredUploadDir == null ? "" : configuredUploadDir.trim();
    }

    /**
     * 单张文章图片上传。
     *
     * @param file    图片文件（JPG/PNG/GIF/WebP，≤ 5MB）
     * @param request 当前 HTTP 请求
     * @return 上传结果视图对象
     * @throws IOException 磁盘写入或元数据登记失败
     */
    @PostMapping(value = "/api/uploads/images", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "上传单张文章图片")
    public ApiResponse<UploadVo> uploadImage(
            @RequestParam("file") MultipartFile file,
            HttpServletRequest request
    ) throws IOException {
        User user = CurrentPrincipal.require(request);
        try {
            UploadStorage.UploadResult uploaded = mediaUploadService.upload(
                    file,
                    MediaType.ARTICLE_IMAGE,
                    user.getId(),
                    request.getContextPath()
            );
            LOGGER.info("[MediaController#uploadImage] 图片上传成功，userId={}，storedName={}",
                    user.getId(), uploaded.storedName);
            return ApiResponse.success(VoMapper.toUploadVo(uploaded), "图片上传成功");
        } catch (IllegalArgumentException e) {
            throw BusinessException.validation("file", e.getMessage());
        }
    }

    /**
     * 单个附件文件上传。
     *
     * @param file    附件文件（≤ 10MB）
     * @param request 当前 HTTP 请求
     * @return 上传结果视图对象
     * @throws IOException 磁盘写入或元数据登记失败
     */
    @PostMapping(value = "/api/uploads/files", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "上传单个附件文件")
    public ApiResponse<UploadVo> uploadFile(
            @RequestParam("file") MultipartFile file,
            HttpServletRequest request
    ) throws IOException {
        User user = CurrentPrincipal.require(request);
        try {
            UploadStorage.UploadResult uploaded = mediaUploadService.upload(
                    file,
                    MediaType.ATTACHMENT,
                    user.getId(),
                    request.getContextPath()
            );
            LOGGER.info("[MediaController#uploadFile] 附件上传成功，userId={}，storedName={}",
                    user.getId(), uploaded.storedName);
            return ApiResponse.success(VoMapper.toUploadVo(uploaded), "附件上传成功");
        } catch (IllegalArgumentException e) {
            throw BusinessException.validation("file", e.getMessage());
        }
    }

    /**
     * 多张文章图片批量上传（原子校验与失败补偿）。
     *
     * @param files   图片文件数组（单次最多 10 个）
     * @param request 当前 HTTP 请求
     * @return 上传结果列表
     * @throws IOException 磁盘写入或批量元数据登记失败
     */
    @PostMapping(value = "/api/uploads/images/batch", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "批量上传多张文章图片")
    public ApiResponse<List<UploadVo>> uploadImagesBatch(
            @RequestParam("files") MultipartFile[] files,
            HttpServletRequest request
    ) throws IOException {
        User user = CurrentPrincipal.require(request);
        try {
            List<UploadStorage.UploadResult> results = mediaUploadService.uploadBatch(
                    files,
                    MediaType.ARTICLE_IMAGE,
                    user.getId(),
                    request.getContextPath()
            );
            LOGGER.info("[MediaController#uploadImagesBatch] 图片批量上传成功，userId={}，count={}",
                    user.getId(), results.size());
            return ApiResponse.success(VoMapper.toUploadVos(results), "图片批量上传成功");
        } catch (IllegalArgumentException e) {
            throw BusinessException.validation("files", e.getMessage());
        }
    }

    /**
     * 多个附件文件批量上传（原子校验与失败补偿）。
     *
     * @param files   附件文件数组（单次最多 10 个）
     * @param request 当前 HTTP 请求
     * @return 上传结果列表
     * @throws IOException 磁盘写入或批量元数据登记失败
     */
    @PostMapping(value = "/api/uploads/files/batch", consumes = org.springframework.http.MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "批量上传多个附件文件")
    public ApiResponse<List<UploadVo>> uploadFilesBatch(
            @RequestParam("files") MultipartFile[] files,
            HttpServletRequest request
    ) throws IOException {
        User user = CurrentPrincipal.require(request);
        try {
            List<UploadStorage.UploadResult> results = mediaUploadService.uploadBatch(
                    files,
                    MediaType.ATTACHMENT,
                    user.getId(),
                    request.getContextPath()
            );
            LOGGER.info("[MediaController#uploadFilesBatch] 附件批量上传成功，userId={}，count={}",
                    user.getId(), results.size());
            return ApiResponse.success(VoMapper.toUploadVos(results), "附件批量上传成功");
        } catch (IllegalArgumentException e) {
            throw BusinessException.validation("files", e.getMessage());
        }
    }

    /**
     * 登录下载已上传的受管附件。
     * <p>
     * 物理文件定位与服务端原始下载名查询均在写入响应头与打开 {@link OutputStream} 之前完成，
     * 确保数据库查询失败时可由全局异常处理器完整返回 JSON 错误而不会输出半截下载流。
     *
     * @param fileName 规范或兼容前缀的 URL 文件名
     * @param request  当前 HTTP 请求
     * @param response 当前 HTTP 响应
     * @throws IOException 文件读取或输出失败
     */
    @GetMapping("/api/files/{fileName}/download")
    @Operation(summary = "登录下载受管附件")
    public void downloadAttachment(
            @PathVariable String fileName,
            HttpServletRequest request,
            HttpServletResponse response
    ) throws IOException {
        CurrentPrincipal.require(request);

        Path file;
        try {
            file = UploadStorage.resolveAttachmentFile(resolveStorageRoot(), fileName);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ErrorCode.INVALID_FILE_NAME, e.getMessage());
        }
        if (!Files.isRegularFile(file)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "附件不存在");
        }

        String storedFileName = file.getFileName().toString();
        if (!storedFileName.startsWith(ATTACHMENT_PREFIX)
                || storedFileName.length() == ATTACHMENT_PREFIX.length()) {
            throw new IOException("附件物理文件名无效：" + storedFileName);
        }
        // 下载名始终从服务端已校验的物理路径反查，严禁使用请求参数拼装响应头。
        String canonicalUrlFileName = storedFileName.substring(ATTACHMENT_PREFIX.length());
        String downloadFileName = downloadNameService.resolveDownloadName(canonicalUrlFileName);

        String contentType = resolveAttachmentContentType(request, file, storedFileName);
        response.setContentType(contentType);
        response.setHeader("Content-Disposition", UploadFileDownloadUtil.buildContentDisposition(downloadFileName));
        response.setContentLengthLong(Files.size(file));

        OutputStream outputStream = response.getOutputStream();
        Files.copy(file, outputStream);
        outputStream.flush();
    }

    /**
     * 公开读取受管头像与文章图片（仅放行白名单图片扩展名，防路径穿越与嗅探）。
     *
     * @param type     媒体目录类型（{@code avatars} 或 {@code images}）
     * @param fileName 不含物理前缀的公开文件名
     * @param request  当前 HTTP 请求
     * @param response 当前 HTTP 响应
     * @throws IOException 文件读取或输出失败
     */
    @GetMapping("/uploads/{type}/{fileName}")
    @Operation(summary = "公开读取受管头像或文章图片")
    public void servePublicMedia(
            @PathVariable String type,
            @PathVariable String fileName,
            HttpServletRequest request,
            HttpServletResponse response
    ) throws IOException {
        Path file;
        try {
            file = PublicMediaResolver.resolve(resolveStorageRoot(), "/" + type + "/" + fileName);
        } catch (IllegalArgumentException e) {
            response.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        } catch (IOException e) {
            LOGGER.error("[MediaController#servePublicMedia] 无法访问上传存储目录，uri={}",
                    request.getRequestURI(), e);
            response.sendError(HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "上传存储目录不可用");
            return;
        }

        if (!Files.isRegularFile(file)) {
            response.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }

        String contentType = UploadPolicy.imageContentType(file.getFileName().toString());
        if (contentType == null) {
            response.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }

        response.setContentType(contentType);
        response.setHeader("X-Content-Type-Options", "nosniff");
        // UUID 文件名内容不可变，允许浏览器长期缓存，降低磁盘重复读取压力。
        response.setHeader("Cache-Control", "public, max-age=31536000, immutable");
        response.setContentLengthLong(Files.size(file));

        OutputStream outputStream = response.getOutputStream();
        Files.copy(file, outputStream);
        outputStream.flush();
    }

    private Path resolveStorageRoot() throws IOException {
        if (!configuredUploadDir.isEmpty()) {
            return Path.of(configuredUploadDir).toAbsolutePath().normalize();
        }
        return StorageRootResolver.resolve();
    }

    private static String resolveAttachmentContentType(
            HttpServletRequest request,
            Path file,
            String storedFileName
    ) {
        String contentType = request.getServletContext() == null
                ? null
                : request.getServletContext().getMimeType(storedFileName);
        if (contentType == null || contentType.isBlank()) {
            try {
                contentType = Files.probeContentType(file);
            } catch (IOException ignored) {
                contentType = null;
            }
        }
        return (contentType == null || contentType.isBlank())
                ? org.springframework.http.MediaType.APPLICATION_OCTET_STREAM_VALUE
                : contentType;
    }
}
