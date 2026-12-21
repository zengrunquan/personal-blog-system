package com.blog.media.service;

import com.blog.mapper.MediaMapper;
import com.blog.media.model.MediaAsset;
import com.blog.media.model.MediaStatus;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * 媒体清理短事务协作实现。
 */
@Service
public class MediaCleanupTransactionServiceImpl implements MediaCleanupTransactionService {

    private final MediaMapper mediaMapper;

    @Autowired
    public MediaCleanupTransactionServiceImpl(MediaMapper mediaMapper) {
        this.mediaMapper = Objects.requireNonNull(mediaMapper, "mediaMapper 不能为空");
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PreparationResult recoverAndMarkUnreferenced(
            Instant staleBefore,
            Instant retryAt,
            Instant deleteAfter
    ) {
        int recovered = mediaMapper.recoverStaleClaims(staleBefore, retryAt);
        int markedPending = mediaMapper.markUnreferencedAssets(deleteAfter);
        return new PreparationResult(recovered, markedPending);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Optional<MediaAsset> claimNextDueAsset(String claimToken, Instant now) {
        if (claimToken == null || claimToken.trim().isEmpty()) {
            throw new IllegalArgumentException("清理 claim token 不能为空");
        }
        MediaAsset candidate = mediaMapper.selectNextDueAssetForUpdate(now);
        if (candidate == null || candidate.getId() == null) {
            return Optional.empty();
        }
        int claimed = mediaMapper.claimAsset(candidate.getId(), claimToken, now);
        if (claimed != 1) {
            return Optional.empty();
        }
        candidate.setStatus(MediaStatus.DELETING);
        candidate.setClaimToken(claimToken);
        candidate.setClaimedAt(now);
        candidate.setDeleteAttempts(candidate.getDeleteAttempts() + 1);
        return Optional.of(candidate);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean markDeleted(long mediaId, String claimToken) {
        return mediaMapper.markDeleted(mediaId, claimToken) == 1;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean markDeleteFailed(long mediaId, String claimToken, Instant retryAt, String safeError) {
        return mediaMapper.markDeleteFailed(mediaId, claimToken, retryAt, safeError) == 1;
    }
}
