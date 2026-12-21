package com.blog.media.storage;

import com.blog.media.model.MediaAsset;
import com.blog.media.model.MediaType;
import com.blog.media.model.StoredMedia;
import org.springframework.web.multipart.MultipartFile;

import javax.servlet.http.Part;
import java.io.IOException;
import java.nio.file.Path;

/**
 * 媒体物理文件存储抽象接口。
 * <p>
 * 优先支持 Spring {@link MultipartFile} 上传写入、安全路径解析与幂等删除。
 */
public interface MediaFileStore {

    /**
     * 将 Spring {@link MultipartFile} 原子落盘至对应媒体类型目录并返回校验后的文件元数据。
     *
     * @param file 上传文件对象
     * @param type 媒体类型
     * @return 已落盘文件描述信息
     * @throws IOException 文件写入失败
     */
    StoredMedia store(MultipartFile file, MediaType type) throws IOException;

    /**
     * 过渡期兼容旧 Servlet {@link Part} 上传；阶段 5 迁移全部 Controller 后移除。
     *
     * @param part Servlet 上传分片
     * @param type 媒体类型
     * @return 已落盘文件描述信息
     * @throws IOException 文件写入失败
     * @deprecated 请使用 {@link #store(MultipartFile, MediaType)}
     */
    @Deprecated
    default StoredMedia store(Part part, MediaType type) throws IOException {
        throw new UnsupportedOperationException("当前存储实现仅支持 MultipartFile 上传");
    }

    /**
     * 解析受管媒体资产对应的绝对物理路径，拒绝路径穿越与非法前缀。
     *
     * @param asset 媒体资产实体
     * @return 校验后的物理文件路径
     * @throws IOException 根目录不可用
     */
    Path resolve(MediaAsset asset) throws IOException;

    /**
     * 幂等删除物理文件。
     *
     * @param asset 媒体资产实体
     * @return 实际删除返回 {@code true}，文件本就不存在返回 {@code false}
     * @throws IOException 删除失败
     */
    boolean deleteIfExists(MediaAsset asset) throws IOException;
}
