package com.blog.media;

import com.blog.mapper.MediaMapper;
import com.blog.media.model.ManagedMediaKey;
import com.blog.media.model.MediaAsset;
import com.blog.media.model.MediaReference;
import com.blog.media.model.MediaStatus;
import com.blog.media.model.MediaType;
import com.blog.media.service.CleanupReport;
import com.blog.media.service.MediaCleanupConfig;
import com.blog.media.service.MediaCleanupService;
import com.blog.media.service.MediaCleanupServiceImpl;
import com.blog.media.service.MediaCleanupTransactionServiceImpl;
import com.blog.media.service.MediaReferenceServiceImpl;
import com.blog.media.storage.MediaFileStore;
import org.junit.Test;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * 媒体延迟清理服务与 10.13 超时认领并发竞态确定性回归测试。
 */
public class MediaCleanupServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-01T00:00:00Z");

    @Test
    public void claimFailureShouldFailRoundAndAllowNextRoundToRecover() {
        InMemoryMediaMapper mapper = new InMemoryMediaMapper();
        FakeFileStore files = new FakeFileStore();
        MediaCleanupService service = service(mapper, files, enabledConfig(), Clock.fixed(NOW, ZoneOffset.UTC));
        mapper.claimFailure = new IllegalStateException("认领 SQL 执行失败");

        IllegalStateException error = assertThrows(IllegalStateException.class, service::runOnce);
        assertSame(mapper.claimFailure, error);
        assertEquals(0, files.deleteCalls);

        mapper.claimFailure = null;
        assertEquals(0, service.runOnce().getAssetsClaimed());
    }

    @Test
    public void preparationFailureShouldAbortBeforeClaiming() {
        InMemoryMediaMapper mapper = new InMemoryMediaMapper(asset(5L));
        FakeFileStore files = new FakeFileStore();
        mapper.recoveryFailure = new IllegalStateException("恢复认领失败");

        assertThrows(
                IllegalStateException.class,
                () -> service(mapper, files, enabledConfig(), Clock.fixed(NOW, ZoneOffset.UTC)).runOnce()
        );
        assertEquals(0, mapper.claimCalls);
        assertEquals(0, files.deleteCalls);
    }

    @Test
    public void dueAssetShouldBeClaimedDeletedAndMarkedDeleted() {
        MediaAsset target = asset(1L);
        InMemoryMediaMapper mapper = new InMemoryMediaMapper(target);
        FakeFileStore files = new FakeFileStore();
        MediaCleanupService service = service(mapper, files, enabledConfig(), Clock.fixed(NOW, ZoneOffset.UTC));

        CleanupReport report = service.runOnce();
        assertEquals(1, report.getAssetsClaimed());
        assertEquals(1, report.getFilesDeleted());
        assertEquals(0, report.getFilesAlreadyMissing());
        assertEquals(0, report.getDeleteFailures());
        assertTrue(report.getElapsedMillis() >= 0);
        assertEquals(1, files.deleteCalls);
        assertEquals(1, mapper.markDeletedCalls);
        assertNotNull(mapper.lastClaimToken);
        assertEquals(MediaStatus.DELETED, mapper.assets.get(1L).getStatus());
    }

    @Test
    public void missingFileShouldStillBeMarkedDeleted() {
        InMemoryMediaMapper mapper = new InMemoryMediaMapper(asset(2L));
        FakeFileStore files = new FakeFileStore();
        files.deleteResult = false;

        CleanupReport report = service(mapper, files, enabledConfig(), Clock.fixed(NOW, ZoneOffset.UTC)).runOnce();
        assertEquals(1, report.getAssetsClaimed());
        assertEquals(0, report.getFilesDeleted());
        assertEquals(1, report.getFilesAlreadyMissing());
        assertEquals(0, report.getDeleteFailures());
        assertEquals(1, mapper.markDeletedCalls);
        assertEquals(0, mapper.markFailedCalls);
    }

    @Test
    public void ioFailureShouldScheduleBoundedRetryAndContinue() {
        InMemoryMediaMapper mapper = new InMemoryMediaMapper(asset(3L));
        FakeFileStore files = new FakeFileStore();
        files.failure = new IOException("disk is temporarily unavailable");

        CleanupReport report = service(mapper, files, enabledConfig(), Clock.fixed(NOW, ZoneOffset.UTC)).runOnce();
        assertEquals(1, report.getAssetsClaimed());
        assertEquals(0, report.getFilesDeleted());
        assertEquals(0, report.getFilesAlreadyMissing());
        assertEquals(1, report.getDeleteFailures());
        assertEquals(0, mapper.markDeletedCalls);
        assertEquals(1, mapper.markFailedCalls);
        assertEquals(NOW.plusSeconds(2 * 60 * 60), mapper.lastRetryAt);
        assertTrue(mapper.lastSafeError.length() <= 1000);
    }

    @Test
    public void disabledCleanupShouldNotTouchMapperOrFiles() {
        InMemoryMediaMapper mapper = new InMemoryMediaMapper(asset(4L));
        FakeFileStore files = new FakeFileStore();

        CleanupReport report = service(
                mapper,
                files,
                new MediaCleanupConfig(false, 24, 60, 100, 60),
                Clock.fixed(NOW, ZoneOffset.UTC)
        ).runOnce();
        assertEquals(0, report.getAssetsClaimed());
        assertEquals(0, report.getFilesDeleted());
        assertEquals(0, mapper.claimCalls);
        assertEquals(0, files.deleteCalls);
    }

    @Test
    public void cleanupRoundShouldRecoverClaimsAndMarkUnreferencedAssets() {
        InMemoryMediaMapper mapper = new InMemoryMediaMapper();
        FakeFileStore files = new FakeFileStore();

        CleanupReport report = service(mapper, files, enabledConfig(), Clock.fixed(NOW, ZoneOffset.UTC)).runOnce();
        assertEquals(0, report.getAssetsClaimed());
        assertEquals(0, report.getStaleClaimsRecovered());
        assertEquals(0, report.getAssetsMarkedPending());
        assertEquals(1, mapper.recoverCalls);
        assertEquals(1, mapper.markUnreferencedCalls);
        assertEquals(NOW.plusSeconds(24 * 60 * 60), mapper.lastDeleteAfter);
    }

    /**
     * 10.13 确定性并发竞态回归：
     * Worker A 认领为 DELETING 后暂停 -> 超时后 Worker B 恢复至 DELETE_FAILED 隔离态 ->
     * 业务请求尝试重新引用被永久拒绝 -> Worker A 恢复并删除物理文件 ->
     * Worker B 下一轮接管推进至 DELETED，绝不出现“ACTIVE + 有引用 + 文件已删”数据损坏态。
     */
    @Test
    public void staleClaimRecoveryMustPreventOldWorkerFromDeletingReReferencedFileFor1013() throws Exception {
        MediaAsset target = asset(99L);
        InMemoryMediaMapper mapper = new InMemoryMediaMapper(target);
        AtomicBoolean binaryExists = new AtomicBoolean(true);
        CountDownLatch workerAEnteredDelete = new CountDownLatch(1);
        CountDownLatch allowWorkerAResume = new CountDownLatch(1);

        MediaFileStore pausingStoreForWorkerA = new MediaFileStore() {
            @Override
            public com.blog.media.model.StoredMedia store(MultipartFile file, MediaType type) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Path resolve(MediaAsset asset) {
                return null;
            }

            @Override
            public boolean deleteIfExists(MediaAsset asset) {
                workerAEnteredDelete.countDown();
                try {
                    assertTrue("等待主线程唤醒 Worker A 超时", allowWorkerAResume.await(5, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
                return binaryExists.getAndSet(false);
            }
        };

        MediaFileStore normalStoreForWorkerB = new MediaFileStore() {
            @Override
            public com.blog.media.model.StoredMedia store(MultipartFile file, MediaType type) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Path resolve(MediaAsset asset) {
                return null;
            }

            @Override
            public boolean deleteIfExists(MediaAsset asset) {
                return binaryExists.getAndSet(false);
            }
        };

        MutableClock mutableClock = new MutableClock(NOW);
        MediaCleanupConfig config = new MediaCleanupConfig(true, 24, 60, 100, 15);
        MediaCleanupService workerA = service(mapper, pausingStoreForWorkerA, config, mutableClock);
        MediaCleanupService workerB = service(mapper, normalStoreForWorkerB, config, mutableClock);
        MediaReferenceServiceImpl referenceService = new MediaReferenceServiceImpl(mapper);

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            // 1. Worker A 认领资产（进入 DELETING）并在删文件前暂停
            Future<CleanupReport> workerAFuture = executor.submit(workerA::runOnce);
            assertTrue("Worker A 必须先认领并进入删文件阶段",
                    workerAEnteredDelete.await(5, TimeUnit.SECONDS));
            assertEquals(MediaStatus.DELETING, mapper.assets.get(99L).getStatus());

            // 2. 时钟推进超过 15 分钟超时阈值，Worker B 恢复超时认领为 DELETE_FAILED（不可重新引用隔离态）
            mutableClock.set(NOW.plusSeconds(16 * 60));
            int recovered = mapper.recoverStaleClaims(
                    mutableClock.instant().minus(config.claimTimeoutDuration()),
                    mutableClock.instant()
            );
            assertEquals(1, recovered);
            assertEquals(MediaStatus.DELETE_FAILED, mapper.assets.get(99L).getStatus());

            // 3. 并发业务请求尝试将同一媒体重新绑定到文章，必须被永久拒绝
            assertThrows(
                    IllegalStateException.class,
                    () -> referenceService.syncArticleReferences(
                            501,
                            "<p><img src=\"/uploads/images/asset-99.png\"></p>",
                            null
                    )
            );
            assertEquals(0, mapper.countReferencesByMediaId(99L));
            assertEquals(MediaStatus.DELETE_FAILED, mapper.assets.get(99L).getStatus());

            // 4. 唤醒暂停的旧 Worker A，它删除物理文件但旧 claimToken 已失效不会破坏状态机
            allowWorkerAResume.countDown();
            CleanupReport reportA = workerAFuture.get(5, TimeUnit.SECONDS);
            assertEquals(1, reportA.getAssetsClaimed());
            assertFalse(binaryExists.get());
            assertEquals(0, mapper.countReferencesByMediaId(99L));

            // 5. Worker B 下一轮接管 DELETE_FAILED，确认文件已不存在并推进至 DELETED 终态
            CleanupReport reportB = workerB.runOnce();
            assertEquals(1, reportB.getAssetsClaimed());
            assertEquals(1, reportB.getFilesAlreadyMissing());
            assertEquals(MediaStatus.DELETED, mapper.assets.get(99L).getStatus());
            assertEquals(0, mapper.countReferencesByMediaId(99L));
            assertFalse(binaryExists.get());
        } finally {
            executor.shutdownNow();
        }
    }

    private MediaCleanupService service(
            MediaMapper mapper,
            MediaFileStore files,
            MediaCleanupConfig config,
            Clock clock
    ) {
        return new MediaCleanupServiceImpl(
                new MediaCleanupTransactionServiceImpl(mapper),
                files,
                clock,
                config
        );
    }

    private MediaCleanupConfig enabledConfig() {
        return new MediaCleanupConfig(true, 24, 60, 100, 60);
    }

    private MediaAsset asset(long id) {
        MediaAsset asset = new MediaAsset();
        asset.setId(id);
        asset.setMediaType(MediaType.ARTICLE_IMAGE);
        asset.setStorageName("image_asset-" + id + ".png");
        asset.setUrlFileName("asset-" + id + ".png");
        asset.setOriginalName("asset.png");
        asset.setStatus(MediaStatus.DELETE_PENDING);
        asset.setDeleteAfter(NOW.minusSeconds(1));
        asset.setDeleteAttempts(0);
        return asset;
    }

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> current;

        private MutableClock(Instant initial) {
            this.current = new AtomicReference<>(initial);
        }

        private void set(Instant instant) {
            current.set(instant);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current.get();
        }
    }

    private static final class FakeFileStore implements MediaFileStore {
        private int deleteCalls;
        private boolean deleteResult = true;
        private IOException failure;

        @Override
        public com.blog.media.model.StoredMedia store(MultipartFile file, MediaType type) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Path resolve(MediaAsset asset) {
            return null;
        }

        @Override
        public boolean deleteIfExists(MediaAsset asset) throws IOException {
            deleteCalls++;
            if (failure != null) {
                throw failure;
            }
            return deleteResult;
        }
    }

    /**
     * 严格对齐 MediaMapper.xml SQL 谓词的内存线程安全替身，用于确定性状态机与并发竞态验证。
     */
    private static final class InMemoryMediaMapper implements MediaMapper {
        private final Map<Long, MediaAsset> assets = new ConcurrentHashMap<>();
        private final List<MediaReference> references = new ArrayList<>();
        private int claimCalls;
        private RuntimeException claimFailure;
        private RuntimeException recoveryFailure;
        private int recoverCalls;
        private int markUnreferencedCalls;
        private int markDeletedCalls;
        private int markFailedCalls;
        private String lastClaimToken;
        private Instant lastRetryAt;
        private Instant lastDeleteAfter;
        private String lastSafeError;

        private InMemoryMediaMapper(MediaAsset... initialAssets) {
            for (MediaAsset asset : initialAssets) {
                assets.put(asset.getId(), asset);
            }
        }

        @Override
        public synchronized int insertAsset(MediaAsset asset) {
            assets.put(asset.getId(), asset);
            return 1;
        }

        @Override
        public synchronized MediaAsset selectById(Long id) {
            return assets.get(id);
        }

        @Override
        public synchronized MediaAsset selectByIdForUpdate(Long id) {
            return assets.get(id);
        }

        @Override
        public synchronized String selectOriginalName(MediaType mediaType, String urlFileName) {
            return null;
        }

        @Override
        public synchronized List<MediaAsset> selectByKeysForUpdate(List<ManagedMediaKey> keys) {
            List<MediaAsset> result = new ArrayList<>();
            for (MediaAsset asset : assets.values()) {
                ManagedMediaKey key = new ManagedMediaKey(asset.getMediaType(), asset.getUrlFileName());
                if (keys.contains(key)) {
                    result.add(asset);
                }
            }
            return result;
        }

        @Override
        public synchronized int deleteAvatarReferencesByUserId(Integer userId) {
            int before = references.size();
            references.removeIf(r -> Objects.equals(r.getUserId(), userId));
            return before - references.size();
        }

        @Override
        public synchronized int deleteArticleReferencesByArticleId(Integer articleId) {
            int before = references.size();
            references.removeIf(r -> Objects.equals(r.getArticleId(), articleId));
            return before - references.size();
        }

        @Override
        public synchronized int insertReference(MediaReference reference) {
            references.add(reference);
            return 1;
        }

        @Override
        public synchronized int batchInsertReferences(List<MediaReference> refs) {
            references.addAll(refs);
            return refs.size();
        }

        @Override
        public synchronized int countReferencesByMediaId(Long mediaId) {
            int count = 0;
            for (MediaReference ref : references) {
                if (Objects.equals(ref.getMediaId(), mediaId)) {
                    count++;
                }
            }
            return count;
        }

        @Override
        public synchronized int activateAssetIfAllowed(Long id) {
            MediaAsset asset = assets.get(id);
            if (asset != null && (asset.getStatus() == MediaStatus.TEMP
                    || asset.getStatus() == MediaStatus.DELETE_PENDING)) {
                asset.setStatus(MediaStatus.ACTIVE);
                asset.setDeleteAfter(null);
                asset.setClaimToken(null);
                asset.setClaimedAt(null);
                asset.setLastError(null);
                return 1;
            }
            return 0;
        }

        @Override
        public synchronized int markUnreferencedAssets(Instant deleteAfter) {
            markUnreferencedCalls++;
            lastDeleteAfter = deleteAfter;
            int updated = 0;
            for (MediaAsset asset : assets.values()) {
                if (asset.getStatus() == MediaStatus.ACTIVE && countReferencesByMediaId(asset.getId()) == 0) {
                    asset.setStatus(MediaStatus.DELETE_PENDING);
                    asset.setDeleteAfter(deleteAfter);
                    asset.setClaimToken(null);
                    asset.setClaimedAt(null);
                    updated++;
                }
            }
            return updated;
        }

        @Override
        public synchronized MediaAsset selectNextDueAssetForUpdate(Instant now) {
            claimCalls++;
            if (claimFailure != null) {
                throw claimFailure;
            }
            for (MediaAsset asset : assets.values()) {
                if ((asset.getStatus() == MediaStatus.TEMP
                        || asset.getStatus() == MediaStatus.DELETE_PENDING
                        || asset.getStatus() == MediaStatus.DELETE_FAILED)
                        && asset.getDeleteAfter() != null
                        && !asset.getDeleteAfter().isAfter(now)
                        && countReferencesByMediaId(asset.getId()) == 0) {
                    return copy(asset);
                }
            }
            return null;
        }

        @Override
        public synchronized int claimAsset(Long id, String claimToken, Instant claimedAt) {
            MediaAsset asset = assets.get(id);
            if (asset == null) {
                return 0;
            }
            if ((asset.getStatus() == MediaStatus.TEMP
                    || asset.getStatus() == MediaStatus.DELETE_PENDING
                    || asset.getStatus() == MediaStatus.DELETE_FAILED)
                    && countReferencesByMediaId(id) == 0) {
                lastClaimToken = claimToken;
                asset.setStatus(MediaStatus.DELETING);
                asset.setClaimToken(claimToken);
                asset.setClaimedAt(claimedAt);
                asset.setDeleteAttempts(asset.getDeleteAttempts() + 1);
                return 1;
            }
            return 0;
        }

        @Override
        public synchronized int markDeleted(Long id, String claimToken) {
            MediaAsset asset = assets.get(id);
            if (asset != null
                    && asset.getStatus() == MediaStatus.DELETING
                    && Objects.equals(asset.getClaimToken(), claimToken)) {
                markDeletedCalls++;
                asset.setStatus(MediaStatus.DELETED);
                asset.setDeleteAfter(null);
                asset.setClaimToken(null);
                asset.setClaimedAt(null);
                asset.setLastError(null);
                return 1;
            }
            return 0;
        }

        @Override
        public synchronized int markDeleteFailed(Long id, String claimToken, Instant retryAt, String lastError) {
            MediaAsset asset = assets.get(id);
            if (asset != null
                    && asset.getStatus() == MediaStatus.DELETING
                    && Objects.equals(asset.getClaimToken(), claimToken)) {
                markFailedCalls++;
                lastRetryAt = retryAt;
                lastSafeError = lastError;
                asset.setStatus(MediaStatus.DELETE_FAILED);
                asset.setDeleteAfter(retryAt);
                asset.setClaimToken(null);
                asset.setClaimedAt(null);
                asset.setLastError(lastError);
                return 1;
            }
            return 0;
        }

        @Override
        public synchronized int recoverStaleClaims(Instant staleBefore, Instant retryAt) {
            recoverCalls++;
            if (recoveryFailure != null) {
                throw recoveryFailure;
            }
            int recovered = 0;
            for (MediaAsset asset : assets.values()) {
                if (asset.getStatus() == MediaStatus.DELETING
                        && asset.getClaimedAt() != null
                        && asset.getClaimedAt().isBefore(staleBefore)) {
                    asset.setStatus(MediaStatus.DELETE_FAILED);
                    asset.setDeleteAfter(retryAt);
                    asset.setClaimToken(null);
                    asset.setClaimedAt(null);
                    recovered++;
                }
            }
            return recovered;
        }

        @Override
        public synchronized int reconcileBackfillAsset(
                MediaAsset asset, MediaStatus expectedStatus, boolean fillOnlyMissing
        ) {
            return 0;
        }

        private MediaAsset copy(MediaAsset src) {
            MediaAsset clone = new MediaAsset();
            clone.setId(src.getId());
            clone.setMediaType(src.getMediaType());
            clone.setStorageName(src.getStorageName());
            clone.setUrlFileName(src.getUrlFileName());
            clone.setOriginalName(src.getOriginalName());
            clone.setStatus(src.getStatus());
            clone.setDeleteAfter(src.getDeleteAfter());
            clone.setClaimToken(src.getClaimToken());
            clone.setClaimedAt(src.getClaimedAt());
            clone.setDeleteAttempts(src.getDeleteAttempts());
            clone.setLastError(src.getLastError());
            return clone;
        }
    }
}
