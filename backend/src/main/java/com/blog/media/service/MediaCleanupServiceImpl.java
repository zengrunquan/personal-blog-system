package com.blog.media.service;

import com.blog.media.model.MediaAsset;
import com.blog.media.storage.MediaFileStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * 延迟媒体回收服务实现；数据库认领和物理删除分离，支持多实例并发、超时隔离（10.13）与崩溃恢复。
 */
@Service
public class MediaCleanupServiceImpl implements MediaCleanupService {

    private static final Logger LOGGER = LoggerFactory.getLogger(MediaCleanupServiceImpl.class);
    private static final long MAX_RETRY_HOURS = 24L;

    private final MediaCleanupTransactionService transactionService;
    private final MediaFileStore fileStore;
    private final Clock clock;
    private final MediaCleanupConfig config;

    @Autowired
    public MediaCleanupServiceImpl(
            MediaCleanupTransactionService transactionService,
            MediaFileStore fileStore,
            Clock clock,
            MediaCleanupConfig config
    ) {
        this.transactionService = Objects.requireNonNull(
                transactionService, "transactionService 不能为空"
        );
        this.fileStore = Objects.requireNonNull(fileStore, "fileStore 不能为空");
        this.clock = Objects.requireNonNull(clock, "clock 不能为空");
        this.config = Objects.requireNonNull(config, "config 不能为空");
    }

    /**
     * Spring 定时调度入口；仅当 {@code blog.media.cleanup-enabled=true} 时才会执行清理。
     */
    @Scheduled(fixedDelayString = "#{@mediaCleanupConfig.intervalDuration().toMillis()}")
    public void scheduledCleanup() {
        if (!config.isEnabled()) {
            return;
        }
        try {
            CleanupReport report = runOnce();
            if (report.getAssetsClaimed() > 0 || report.getStaleClaimsRecovered() > 0
                    || report.getAssetsMarkedPending() > 0) {
                LOGGER.info(
                        "[MediaCleanupServiceImpl#scheduledCleanup] 媒体清理轮次完成，claimed={}，deleted={}，missing={}，failed={}，recovered={}，markedPending={}，elapsedMs={}",
                        report.getAssetsClaimed(),
                        report.getFilesDeleted(),
                        report.getFilesAlreadyMissing(),
                        report.getDeleteFailures(),
                        report.getStaleClaimsRecovered(),
                        report.getAssetsMarkedPending(),
                        report.getElapsedMillis()
                );
            }
        } catch (RuntimeException error) {
            LOGGER.error("[MediaCleanupServiceImpl#scheduledCleanup] 定时媒体清理轮次异常", error);
        }
    }

    @Override
    public CleanupReport runOnce() {
        long startedNanos = System.nanoTime();
        CleanupReport.Builder report = CleanupReport.builder();
        if (!config.isEnabled()) {
            return report.elapsedMillis(elapsedMillis(startedNanos)).build();
        }
        Instant now = clock.instant();
        try {
            MediaCleanupTransactionService.PreparationResult preparation =
                    recoverAndMarkUnreferenced(now);
            report.addStaleClaimsRecovered(preparation.getStaleClaimsRecovered())
                    .addAssetsMarkedPending(preparation.getAssetsMarkedPending());

            int processed = 0;
            while (processed < config.getBatchSize()) {
                Optional<MediaAsset> claimed = claim(now);
                if (claimed.isEmpty()) {
                    break;
                }
                MediaAsset asset = claimed.get();
                processed++;
                report.incrementAssetsClaimed();
                deleteClaimedAsset(asset, now, report);
            }
        } finally {
            report.elapsedMillis(elapsedMillis(startedNanos));
        }
        return report.build();
    }

    private MediaCleanupTransactionService.PreparationResult recoverAndMarkUnreferenced(Instant now) {
        try {
            Instant staleBefore = now.minus(config.claimTimeoutDuration());
            MediaCleanupTransactionService.PreparationResult result =
                    transactionService.recoverAndMarkUnreferenced(
                            staleBefore,
                            now,
                            now.plus(config.retentionDuration())
                    );
            return result == null ? MediaCleanupTransactionService.PreparationResult.EMPTY : result;
        } catch (RuntimeException error) {
            LOGGER.error(
                    "[MediaCleanupServiceImpl#recoverAndMarkUnreferenced] 恢复认领或标记无引用资产失败，now={}",
                    now,
                    error
            );
            throw error;
        }
    }

    private Optional<MediaAsset> claim(Instant now) {
        String token = UUID.randomUUID().toString();
        try {
            Optional<MediaAsset> result = transactionService.claimNextDueAsset(token, now);
            return result == null ? Optional.empty() : result;
        } catch (RuntimeException error) {
            LOGGER.error(
                    "[MediaCleanupServiceImpl#claim] 认领媒体资产失败，claimToken={}",
                    token,
                    error
            );
            throw error;
        }
    }

    private void deleteClaimedAsset(
            MediaAsset asset,
            Instant now,
            CleanupReport.Builder report
    ) {
        String token = asset.getClaimToken();
        try {
            if (fileStore.deleteIfExists(asset)) {
                report.incrementFilesDeleted();
            } else {
                report.incrementFilesAlreadyMissing();
            }
            boolean marked = transactionService.markDeleted(asset.getId(), token);
            if (!marked) {
                // 超时后资产已被其他实例回收至 DELETE_FAILED 隔离状态（10.13），
                // 不可再被业务引用；后续清理轮次会检测到文件已缺失并安全推进至 DELETED。
                LOGGER.warn(
                        "[MediaCleanupServiceImpl#deleteClaimedAsset] 认领令牌已过期失效，等待下一轮接管收尾，mediaId={}，claimToken={}",
                        asset.getId(),
                        token
                );
            }
        } catch (Exception deleteError) {
            report.incrementDeleteFailures();
            LOGGER.error(
                    "[MediaCleanupServiceImpl#deleteClaimedAsset] 删除媒体物理文件失败，mediaId={}，storageName={}，claimToken={}",
                    asset.getId(),
                    asset.getStorageName(),
                    token,
                    deleteError
            );
            markDeleteFailed(asset, token, now, deleteError);
        }
    }

    private void markDeleteFailed(
            MediaAsset asset,
            String token,
            Instant now,
            Exception deleteError
    ) {
        Instant retryAt = now.plus(retryDelay(asset.getDeleteAttempts()));
        String safeError = safeError(deleteError);
        try {
            boolean updated = transactionService.markDeleteFailed(
                    asset.getId(),
                    token,
                    retryAt,
                    safeError
            );
            if (!updated) {
                LOGGER.warn(
                        "[MediaCleanupServiceImpl#markDeleteFailed] 写入删除失败状态时令牌已过期，mediaId={}，claimToken={}",
                        asset.getId(),
                        token
                );
            }
        } catch (RuntimeException markError) {
            markError.addSuppressed(deleteError);
            LOGGER.error(
                    "[MediaCleanupServiceImpl#markDeleteFailed] 写入删除失败状态也失败，mediaId={}，retryAt={}",
                    asset.getId(),
                    retryAt,
                    markError
            );
        }
    }

    private Duration retryDelay(int deleteAttempts) {
        int exponent = Math.max(0, Math.min(deleteAttempts, 5));
        long hours = Math.min(MAX_RETRY_HOURS, 1L << exponent);
        return Duration.ofHours(hours);
    }

    private String safeError(Throwable error) {
        String message = error.getClass().getSimpleName() + ": "
                + (error.getMessage() == null ? "无错误消息" : error.getMessage());
        return message.length() <= 1000 ? message : message.substring(0, 1000);
    }

    private long elapsedMillis(long startedNanos) {
        return Math.max(0L, (System.nanoTime() - startedNanos) / 1_000_000L);
    }
}
