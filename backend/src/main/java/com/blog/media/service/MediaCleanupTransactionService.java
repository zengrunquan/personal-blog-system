package com.blog.media.service;

import com.blog.media.model.MediaAsset;

import java.time.Instant;
import java.util.Optional;

/**
 * 媒体清理短事务协作接口。
 * <p>
 * 保证认领、超时恢复、标记无引用与终态回写各自在独立的 Spring 声明式事务中提交，
 * 避免在删除磁盘物理文件期间长时间持有数据库行锁或事务连接。
 */
public interface MediaCleanupTransactionService {

    /**
     * 恢复超时的 {@code DELETING} 认领记录（转入删除隔离态 {@code DELETE_FAILED}，修复 10.13），
     * 并将当前无业务引用的 {@code ACTIVE} 资产标记为 {@code DELETE_PENDING}。
     *
     * @param staleBefore 认领超时截止时间
     * @param retryAt     超时资产下次重试时间
     * @param deleteAfter 新标记无引用资产的缓冲截止时间
     * @return 本轮准备统计结果
     */
    PreparationResult recoverAndMarkUnreferenced(
            Instant staleBefore,
            Instant retryAt,
            Instant deleteAfter
    );

    /**
     * 锁定并认领下一条到期且无引用的待清理资产。
     *
     * @param claimToken 本次清理唯一认领令牌
     * @param now        当前时间
     * @return 认领成功的媒体资产，无到期记录返回 {@link Optional#empty()}
     */
    Optional<MediaAsset> claimNextDueAsset(String claimToken, Instant now);

    /**
     * 按认领令牌将已删除物理文件的资产推进至终态 {@code DELETED}。
     *
     * @param mediaId    媒体资产 ID
     * @param claimToken 认领令牌
     * @return 令牌匹配并推进成功返回 {@code true}，令牌已过期失效返回 {@code false}
     */
    boolean markDeleted(long mediaId, String claimToken);

    /**
     * 按认领令牌将物理文件删除失败的资产回写为 {@code DELETE_FAILED} 与退避重试时间。
     *
     * @param mediaId    媒体资产 ID
     * @param claimToken 认领令牌
     * @param retryAt    下次允许重试时间
     * @param safeError  安全截断后的错误摘要
     * @return 令牌匹配并回写成功返回 {@code true}，令牌已过期失效返回 {@code false}
     */
    boolean markDeleteFailed(long mediaId, String claimToken, Instant retryAt, String safeError);

    /**
     * 清理轮次准备阶段统计结果。
     */
    final class PreparationResult {
        public static final PreparationResult EMPTY = new PreparationResult(0, 0);

        private final int staleClaimsRecovered;
        private final int assetsMarkedPending;

        public PreparationResult(int staleClaimsRecovered, int assetsMarkedPending) {
            this.staleClaimsRecovered = staleClaimsRecovered;
            this.assetsMarkedPending = assetsMarkedPending;
        }

        public int getStaleClaimsRecovered() {
            return staleClaimsRecovered;
        }

        public int getAssetsMarkedPending() {
            return assetsMarkedPending;
        }
    }
}
