package com.blog.media.service;

import com.blog.mapper.MediaMapper;
import com.blog.mapper.UserMapper;
import com.blog.media.model.MediaAsset;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

/**
 * 媒体上传声明式事务协作实现。
 */
@Service
public class MediaUploadTransactionServiceImpl implements MediaUploadTransactionService {

    private final MediaMapper mediaMapper;
    private final UserMapper userMapper;
    private final MediaReferenceService mediaReferenceService;

    @Autowired
    public MediaUploadTransactionServiceImpl(
            MediaMapper mediaMapper,
            UserMapper userMapper,
            MediaReferenceService mediaReferenceService
    ) {
        this.mediaMapper = Objects.requireNonNull(mediaMapper, "mediaMapper 不能为空");
        this.userMapper = Objects.requireNonNull(userMapper, "userMapper 不能为空");
        this.mediaReferenceService = Objects.requireNonNull(
                mediaReferenceService, "mediaReferenceService 不能为空"
        );
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void persistAsset(MediaAsset asset) {
        Objects.requireNonNull(asset, "媒体资产不能为空");
        int inserted = mediaMapper.insertAsset(asset);
        if (inserted <= 0 || asset.getId() == null) {
            throw new IllegalStateException("媒体资产未生成有效 ID");
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void persistAssets(List<MediaAsset> assets) {
        if (assets == null || assets.isEmpty()) {
            throw new IllegalArgumentException("批量持久化的媒体资产列表不能为空");
        }
        for (MediaAsset asset : assets) {
            persistAsset(asset);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void persistAvatarReplacement(MediaAsset asset, Integer userId, String avatarUrl) {
        Objects.requireNonNull(asset, "头像媒体资产不能为空");
        int inserted = mediaMapper.insertAsset(asset);
        if (inserted <= 0 || asset.getId() == null) {
            throw new IllegalStateException("头像媒体资产未生成有效 ID");
        }
        int updated = userMapper.updateAvatar(userId, avatarUrl);
        if (updated <= 0) {
            throw new IllegalStateException("用户头像更新没有影响任何行，userId=" + userId);
        }
        mediaReferenceService.replaceAvatarReference(userId, asset.getId());
    }
}
