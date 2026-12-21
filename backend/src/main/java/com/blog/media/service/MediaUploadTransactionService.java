package com.blog.media.service;

import com.blog.media.model.MediaAsset;

import java.util.List;

/**
 * 媒体上传持久化事务协作接口。
 * <p>
 * 将数据库事务边界与磁盘文件 I/O 解耦，确保写文件期间不占用数据库连接，
 * 且数据库持久化失败时能可靠回滚并由外层服务执行物理文件补偿删除。
 */
public interface MediaUploadTransactionService {

    /**
     * 在事务内持久化单个媒体资产元数据。
     *
     * @param asset 媒体资产实体
     */
    void persistAsset(MediaAsset asset);

    /**
     * 在同一事务内原子持久化批量上传的全部媒体资产元数据。
     *
     * @param assets 媒体资产列表
     */
    void persistAssets(List<MediaAsset> assets);

    /**
     * 在同一事务内完成头像资产插入、用户头像字段更新与头像媒体引用替换。
     *
     * @param asset     头像媒体资产
     * @param userId    用户 ID
     * @param avatarUrl 头像访问 URL
     */
    void persistAvatarReplacement(MediaAsset asset, Integer userId, String avatarUrl);
}
