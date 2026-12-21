package com.blog.media.service;

import com.blog.mapper.MediaMapper;
import com.blog.media.model.MediaType;
import com.blog.util.UploadFileDownloadUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Objects;

/**
 * 附件下载名查询服务实现；只读取元数据，避免文件流写出期间持有数据库事务。
 */
@Service
public class AttachmentDownloadNameServiceImpl implements AttachmentDownloadNameService {

    private final MediaMapper mediaMapper;

    @Autowired
    public AttachmentDownloadNameServiceImpl(MediaMapper mediaMapper) {
        this.mediaMapper = Objects.requireNonNull(mediaMapper, "mediaMapper 不能为空");
    }

    @Override
    public String resolveDownloadName(String canonicalUrlFileName) {
        String originalName = mediaMapper.selectOriginalName(
                MediaType.ATTACHMENT,
                canonicalUrlFileName
        );
        return UploadFileDownloadUtil.sanitizeDownloadName(
                originalName,
                canonicalUrlFileName
        );
    }
}
