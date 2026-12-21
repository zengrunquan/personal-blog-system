package com.blog.mapper;

import com.blog.media.model.ManagedMediaKey;
import com.blog.media.model.MediaAsset;
import com.blog.media.model.MediaReference;
import com.blog.media.model.MediaStatus;
import com.blog.media.model.MediaType;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;
import java.util.List;

/**
 * 媒体资产表（{@code media_asset}）与业务引用表（{@code media_reference}）MyBatis 数据访问接口。
 * <p>
 * 遵循以下核心不变量：
 * <ul>
 *     <li>双向兼容 MySQL 8 与 MariaDB 10.4：认领查询使用 {@code LIMIT 1 FOR UPDATE}，不使用不兼容锁子句；</li>
 *     <li>严格修复超时认领竞态（10.13）：超时认领一律恢复为 {@code DELETE_FAILED}，
 *         且永久禁止 {@code DELETING}/{@code DELETE_FAILED}/{@code DELETED} 被重新引用或激活；</li>
 *     <li>保护历史状态：{@code LEGACY_PROTECTED} 与 {@code MISSING_BINARY} 永不进入自动清理队列。</li>
 * </ul>
 */
@Mapper
public interface MediaMapper {

    /**
     * 插入媒体资产记录并回填自增主键 ID。
     *
     * @param asset 媒体资产实体
     * @return 受影响行数
     */
    int insertAsset(MediaAsset asset);

    /**
     * 按主键 ID 查询媒体资产（非加锁读）。
     *
     * @param id 媒体资产 ID
     * @return 媒体资产实体，不存在时返回 {@code null}
     */
    MediaAsset selectById(@Param("id") Long id);

    /**
     * 按主键 ID 加行锁查询媒体资产（{@code FOR UPDATE}），用于事务内校验可引用状态。
     *
     * @param id 媒体资产 ID
     * @return 媒体资产实体，不存在时返回 {@code null}
     */
    MediaAsset selectByIdForUpdate(@Param("id") Long id);

    /**
     * 按媒体类型与对外稳定 URL 文件名查询原始上传文件名（非加锁读，用于附件下载响应头）。
     *
     * @param mediaType   媒体类型
     * @param urlFileName 对外稳定 UUID 文件名
     * @return 原始文件名，记录不存在或字段为空时返回 {@code null}
     */
    String selectOriginalName(
            @Param("mediaType") MediaType mediaType,
            @Param("urlFileName") String urlFileName
    );

    /**
     * 批量按 {@code (media_type, url_file_name)} 加行锁查询媒体资产（按主键升序加锁避免死锁）。
     *
     * @param keys 站内媒体稳定键列表
     * @return 匹配的媒体资产列表；入参为空时安全返回空列表
     */
    List<MediaAsset> selectByKeysForUpdate(@Param("keys") List<ManagedMediaKey> keys);

    /**
     * 删除指定用户的旧头像媒体引用。
     *
     * @param userId 用户 ID
     * @return 实际删除的引用行数
     */
    int deleteAvatarReferencesByUserId(@Param("userId") Integer userId);

    /**
     * 删除指定文章的正文与封面媒体引用。
     *
     * @param articleId 文章 ID
     * @return 实际删除的引用行数
     */
    int deleteArticleReferencesByArticleId(@Param("articleId") Integer articleId);

    /**
     * 插入单条媒体业务引用记录。
     *
     * @param reference 媒体引用实体
     * @return 受影响行数
     */
    int insertReference(MediaReference reference);

    /**
     * 批量插入媒体业务引用记录（调用方须确保集合非空）。
     *
     * @param references 非空的媒体引用列表
     * @return 受影响行数
     */
    int batchInsertReferences(@Param("references") List<MediaReference> references);

    /**
     * 统计指定媒体资产当前的业务引用总数。
     *
     * @param mediaId 媒体资产 ID
     * @return 引用记录数
     */
    int countReferencesByMediaId(@Param("mediaId") Long mediaId);

    /**
     * 仅当资产处于可激活状态（{@code TEMP} 或 {@code DELETE_PENDING}）时将其激活为 {@code ACTIVE}。
     * <p>
     * 永久排除 {@code DELETING}、{@code DELETE_FAILED} 与 {@code DELETED}，防止已进入删除链路的资产被复活。
     *
     * @param id 媒体资产 ID
     * @return 受影响行数（0 表示无需变更或状态禁止激活）
     */
    int activateAssetIfAllowed(@Param("id") Long id);

    /**
     * 将已无任何业务引用的 {@code ACTIVE} 资产转入 {@code DELETE_PENDING} 并设置清理缓冲截止时间。
     *
     * @param deleteAfter 允许物理删除的截止时间
     * @return 转入待删除状态的资产数量
     */
    int markUnreferencedAssets(@Param("deleteAfter") Instant deleteAfter);

    /**
     * 加行锁选取下一条到期且无业务引用的待清理媒体资产（兼容 MySQL 8 与 MariaDB 10.4）。
     * <p>
     * 仅选取 {@code TEMP}、{@code DELETE_PENDING}、{@code DELETE_FAILED} 且 {@code delete_after <= now} 的记录，
     * 显式排除 {@code ACTIVE}、{@code DELETING}、{@code DELETED}、{@code LEGACY_PROTECTED} 与 {@code MISSING_BINARY}。
     *
     * @param now 当前判定时间
     * @return 下一条可认领资产，若无到期资产返回 {@code null}
     */
    MediaAsset selectNextDueAssetForUpdate(@Param("now") Instant now);

    /**
     * 在同一事务内将已锁定的待清理资产原子认领为 {@code DELETING}，写入认领令牌并递增重试计数。
     *
     * @param id         媒体资产 ID
     * @param claimToken 本次清理唯一认领令牌
     * @param claimedAt  认领时间戳
     * @return 受影响行数（1 表示认领成功，0 表示已被其他并发操作改变状态或新增引用）
     */
    int claimAsset(
            @Param("id") Long id,
            @Param("claimToken") String claimToken,
            @Param("claimedAt") Instant claimedAt
    );

    /**
     * 物理文件删除成功后，按认领令牌原子推进状态至终态 {@code DELETED}。
     *
     * @param id         媒体资产 ID
     * @param claimToken 本次清理认领令牌
     * @return 受影响行数（1 表示成功，0 表示令牌不匹配或状态已迁移）
     */
    int markDeleted(@Param("id") Long id, @Param("claimToken") String claimToken);

    /**
     * 物理文件删除失败后，按认领令牌原子回写 {@code DELETE_FAILED} 状态与退避重试时间。
     *
     * @param id         媒体资产 ID
     * @param claimToken 本次清理认领令牌
     * @param retryAt    下次允许重试时间
     * @param lastError  已截断的安全错误摘要
     * @return 受影响行数（1 表示成功，0 表示令牌不匹配或状态已迁移）
     */
    int markDeleteFailed(
            @Param("id") Long id,
            @Param("claimToken") String claimToken,
            @Param("retryAt") Instant retryAt,
            @Param("lastError") String lastError
    );

    /**
     * 恢复超时的 {@code DELETING} 认领记录至删除隔离状态 {@code DELETE_FAILED}。
     * <p>
     * 修复历史问题 10.13：不再恢复为 {@code DELETE_PENDING}，使超时资产仅可由清理线程接管重试，
     * 绝不允许再被业务请求重新引用或激活，避免旧清理线程苏醒后误删已重新引用的物理文件。
     *
     * @param staleBefore 认领超时截止时间（{@code claimed_at < staleBefore} 视为超时）
     * @param retryAt     接管重试时间
     * @return 恢复的超时认领记录数
     */
    int recoverStaleClaims(
            @Param("staleBefore") Instant staleBefore,
            @Param("retryAt") Instant retryAt
    );

    /**
     * 协调回填已存在的媒体资产元数据与状态，带预期旧状态并发保护，且禁止覆盖删除隔离/终态记录。
     *
     * @param asset           目标元数据与状态
     * @param expectedStatus  预期当前状态（乐观锁条件）
     * @param fillOnlyMissing 为 {@code true} 时仅补齐原值为空的元数据列，为 {@code false} 时直接覆盖
     * @return 受影响行数（1 表示更新成功，0 表示状态冲突或记录不存在）
     */
    int reconcileBackfillAsset(
            @Param("asset") MediaAsset asset,
            @Param("expectedStatus") MediaStatus expectedStatus,
            @Param("fillOnlyMissing") boolean fillOnlyMissing
    );
}
