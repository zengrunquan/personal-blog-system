package com.blog.media;

import com.blog.entity.Article;
import com.blog.entity.User;
import com.blog.mapper.ArticleMapper;
import com.blog.mapper.MediaMapper;
import com.blog.mapper.UserMapper;
import com.blog.media.maintenance.MediaBackfillService;
import com.blog.media.maintenance.MediaBackfillServiceImpl;
import com.blog.media.maintenance.MediaBackfillTransactionServiceImpl;
import com.blog.media.model.ManagedMediaKey;
import com.blog.media.model.MediaAsset;
import com.blog.media.model.MediaReference;
import com.blog.media.model.MediaReferenceType;
import com.blog.media.model.MediaStatus;
import com.blog.media.model.MediaType;
import com.blog.media.service.MediaReferenceServiceImpl;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.springframework.dao.DataAccessResourceFailureException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 历史媒体回填服务测试（已切换至 MyBatis Mapper + Spring 事务协作 + 10.12 query/fragment 兼容）。
 */
public class MediaBackfillServiceTest {

    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void dryRunShouldScanReferencesWithoutWritingDatabaseOrFiles() throws Exception {
        Path root = prepareFiles();
        UserMapper userMapper = mock(UserMapper.class);
        ArticleMapper articleMapper = mock(ArticleMapper.class);
        when(userMapper.selectAllForBackfill()).thenReturn(Collections.singletonList(userWithMissingAvatar()));
        when(articleMapper.selectAllForBackfill()).thenReturn(Collections.singletonList(articleWithReferences()));
        FakeMediaMapper mediaMapper = new FakeMediaMapper();

        MediaBackfillService service = service(root, userMapper, articleMapper, mediaMapper);
        MediaBackfillService.BackfillReport report = service.run(false);

        assertEquals(2, report.getFilesScanned());
        assertEquals(2, report.getActiveAssets());
        assertEquals(1, report.getMissingBinary());
        assertEquals(0, report.getProtectedAssets());
        assertEquals(3, report.getReferencesCreated());
        assertEquals(1, report.getManualReview());
        assertEquals(0, mediaMapper.insertCalls);
        assertEquals(0, mediaMapper.referenceInsertCalls);
        assertTrue(Files.exists(root.resolve("image/image_image-a.png")));
    }

    @Test
    public void applyShouldCreateMetadataAndReferencesWithoutMovingFiles() throws Exception {
        Path root = prepareFiles();
        UserMapper userMapper = mock(UserMapper.class);
        ArticleMapper articleMapper = mock(ArticleMapper.class);
        when(userMapper.selectAllForBackfill()).thenReturn(Collections.singletonList(userWithMissingAvatar()));
        when(articleMapper.selectAllForBackfill()).thenReturn(Collections.singletonList(articleWithReferences()));
        FakeMediaMapper mediaMapper = new FakeMediaMapper();

        MediaBackfillService.BackfillReport report = service(
                root, userMapper, articleMapper, mediaMapper
        ).run(true);

        assertEquals(3, mediaMapper.insertCalls);
        assertEquals(2, mediaMapper.referenceInsertCalls);
        assertEquals(3, report.getReferencesCreated());
        assertEquals(1, report.getManualReview());
        assertTrue(Files.exists(root.resolve("file/file_doc.pdf")));
        assertEquals(MediaStatus.ACTIVE, mediaMapper.statuses.get("image-a.png"));
        assertEquals(MediaStatus.ACTIVE, mediaMapper.statuses.get("doc.pdf"));
        assertEquals(MediaStatus.MISSING_BINARY, mediaMapper.statuses.get("avatar-missing.png"));
    }

    @Test
    public void shouldReviewRecognizedPrefixWhenItIsInTheWrongDirectory() throws Exception {
        Path root = prepareFiles();
        Files.write(root.resolve("file/image-in-file.png"), new byte[]{7, 8, 9});
        UserMapper userMapper = emptyUsers();
        ArticleMapper articleMapper = emptyArticles();

        MediaBackfillService.BackfillReport report = service(
                root, userMapper, articleMapper, new FakeMediaMapper()
        ).run(false);

        assertEquals(3, report.getFilesScanned());
        assertEquals(2, report.getProtectedAssets());
        assertEquals(1, report.getManualReview());
    }

    @Test
    public void applyShouldKeepAvatarReferencedByArticleContentAndNormalizeQueryUrls() throws Exception {
        Path root = prepareFiles();
        Files.write(root.resolve("image/avatar_avatar-a.png"), new byte[]{10, 11, 12});
        ArticleMapper articleMapper = singleArticle(
                article(10, "<img src=\"/uploads/avatars/avatar-a.png?v=1#top\">", null)
        );
        FakeMediaMapper mediaMapper = new FakeMediaMapper();

        MediaBackfillService.BackfillReport report = service(
                root, emptyUsers(), articleMapper, mediaMapper
        ).run(true);

        assertEquals(0, report.getManualReview());
        assertEquals(1, report.getReferencesCreated());
        assertEquals(1, mediaMapper.referenceInsertCalls);
        assertTrue(mediaMapper.insertedArticleTypes.contains(MediaReferenceType.ARTICLE_CONTENT));
    }

    @Test
    public void applyShouldReactivateMissingBinaryWhenPhysicalFileReturns() throws Exception {
        Path root = prepareFiles();
        ArticleMapper articleMapper = singleArticle(
                article(10, "<img src=\"/uploads/images/image-a.png?cache=1\">", null)
        );
        FakeMediaMapper mediaMapper = new FakeMediaMapper();
        MediaAsset missing = existingAsset(
                100L, MediaStatus.MISSING_BINARY, MediaType.ARTICLE_IMAGE, "image-a.png"
        );
        missing.setOriginalName(null);
        missing.setContentType(null);
        missing.setSizeBytes(null);
        missing.setSha256(null);
        mediaMapper.putExisting(missing);

        service(root, emptyUsers(), articleMapper, mediaMapper).run(true);

        assertEquals(1, mediaMapper.insertCalls);
        assertEquals(1, mediaMapper.reconcileCalls);
        assertEquals(MediaStatus.ACTIVE, missing.getStatus());
        assertTrue(missing.getSha256() != null && !missing.getSha256().isEmpty());
        assertEquals(1, mediaMapper.referenceInsertCalls);
    }

    @Test
    public void applyShouldKeepLegacyProtectedStateWhileFillingMissingMetadata() throws Exception {
        Path root = prepareFiles();
        FakeMediaMapper mediaMapper = new FakeMediaMapper();
        MediaAsset protectedAsset = existingAsset(
                101L, MediaStatus.LEGACY_PROTECTED, MediaType.ARTICLE_IMAGE, "image-a.png"
        );
        protectedAsset.setOriginalName(null);
        protectedAsset.setContentType(null);
        protectedAsset.setSizeBytes(null);
        protectedAsset.setSha256(null);
        mediaMapper.putExisting(protectedAsset);

        service(root, emptyUsers(), emptyArticles(), mediaMapper).run(true);

        assertEquals(MediaStatus.LEGACY_PROTECTED, protectedAsset.getStatus());
        assertEquals(1, mediaMapper.reconcileCalls);
        assertTrue(mediaMapper.lastFillOnlyMissing);
        assertTrue(protectedAsset.getSha256() != null && !protectedAsset.getSha256().isEmpty());
    }

    @Test
    public void applyShouldStopOnStorageNameConflictInsteadOfRepointingAsset() throws Exception {
        Path root = prepareFiles();
        FakeMediaMapper mediaMapper = new FakeMediaMapper();
        MediaAsset existing = existingAsset(
                102L, MediaStatus.MISSING_BINARY, MediaType.ARTICLE_IMAGE, "image-a.png"
        );
        existing.setStorageName("image_legacy-name.png");
        mediaMapper.putExisting(existing);

        assertThrows(
                IllegalStateException.class,
                () -> service(root, emptyUsers(), emptyArticles(), mediaMapper).run(true)
        );
        assertEquals(0, mediaMapper.reconcileCalls);
    }

    @Test
    public void applyShouldStopOnActiveHashConflict() throws Exception {
        Path root = prepareFiles();
        ArticleMapper articleMapper = singleArticle(
                article(10, "<img src=\"/uploads/images/image-a.png\">", null)
        );
        FakeMediaMapper mediaMapper = new FakeMediaMapper();
        MediaAsset active = existingAsset(
                102L, MediaStatus.ACTIVE, MediaType.ARTICLE_IMAGE, "image-a.png"
        );
        active.setSha256("hash-from-another-file");
        mediaMapper.putExisting(active);

        assertThrows(
                IllegalStateException.class,
                () -> service(root, emptyUsers(), articleMapper, mediaMapper).run(true)
        );
        assertEquals(0, mediaMapper.reconcileCalls);
        assertEquals(0, mediaMapper.referenceInsertCalls);
    }

    @Test
    public void applyShouldStopWhenDeletedAssetReappears() throws Exception {
        Path root = prepareFiles();
        FakeMediaMapper mediaMapper = new FakeMediaMapper();
        MediaAsset deleted = existingAsset(
                103L, MediaStatus.DELETED, MediaType.ARTICLE_IMAGE, "image-a.png"
        );
        mediaMapper.putExisting(deleted);

        assertThrows(
                IllegalStateException.class,
                () -> service(root, emptyUsers(), emptyArticles(), mediaMapper).run(true)
        );
        assertEquals(0, mediaMapper.reconcileCalls);
        assertEquals(0, mediaMapper.insertCalls);
    }

    @Test
    public void applyShouldLockExistingAssetsInStableBatches() throws Exception {
        Path root = temporaryFolder.newFolder("large-uploads").toPath();
        Files.createDirectories(root.resolve("image"));
        Files.createDirectories(root.resolve("file"));
        for (int i = 0; i < 301; i++) {
            Files.write(
                    root.resolve("image/image_asset-" + String.format("%03d", i) + ".png"),
                    new byte[]{1}
            );
        }
        FakeMediaMapper mediaMapper = new FakeMediaMapper();

        service(root, emptyUsers(), emptyArticles(), mediaMapper).run(true);

        assertEquals(2, mediaMapper.findByKeysCalls);
        assertEquals(301, mediaMapper.insertCalls);
    }

    @Test
    public void repeatedApplyShouldNotCreateDuplicateAssets() throws Exception {
        Path root = prepareFiles();
        FakeMediaMapper mediaMapper = new FakeMediaMapper();
        MediaBackfillService service = service(root, emptyUsers(), emptyArticles(), mediaMapper);

        service.run(true);
        int firstInsertCalls = mediaMapper.insertCalls;
        service.run(true);

        assertEquals(2, firstInsertCalls);
        assertEquals(2, mediaMapper.insertCalls);
    }

    @Test
    public void userSourceFailureShouldFailBeforeAnyMediaWrite() throws Exception {
        Path root = prepareFiles();
        UserMapper userMapper = mock(UserMapper.class);
        when(userMapper.selectAllForBackfill())
                .thenThrow(new DataAccessResourceFailureException("user query failed"));
        FakeMediaMapper mediaMapper = new FakeMediaMapper();

        assertThrows(IOException.class, () -> service(root, userMapper, emptyArticles(), mediaMapper).run(false));
        assertEquals(0, mediaMapper.insertCalls);
        assertEquals(0, mediaMapper.referenceInsertCalls);
    }

    @Test
    public void articleSourceFailureShouldFailBeforeAnyMediaWrite() throws Exception {
        Path root = prepareFiles();
        ArticleMapper articleMapper = mock(ArticleMapper.class);
        when(articleMapper.selectAllForBackfill())
                .thenThrow(new DataAccessResourceFailureException("article query failed"));
        FakeMediaMapper mediaMapper = new FakeMediaMapper();

        assertThrows(IOException.class, () -> service(root, emptyUsers(), articleMapper, mediaMapper).run(true));
        assertEquals(0, mediaMapper.insertCalls);
        assertEquals(0, mediaMapper.referenceInsertCalls);
    }

    private Path prepareFiles() throws Exception {
        Path root = temporaryFolder.newFolder("uploads").toPath();
        Files.createDirectories(root.resolve("image"));
        Files.createDirectories(root.resolve("file"));
        Files.write(root.resolve("image/image_image-a.png"), new byte[]{1, 2, 3});
        Files.write(root.resolve("file/file_doc.pdf"), new byte[]{4, 5, 6});
        return root;
    }

    private User userWithMissingAvatar() {
        User user = new User();
        user.setId(7);
        user.setAvatar("/uploads/avatars/avatar-missing.png");
        return user;
    }

    private Article articleWithReferences() {
        String content = "<p>正文</p><img src=\"/uploads/images/image-a.png?v=1\">"
                + "<a href=\"/api/files/doc.pdf/download#p=1\">附件</a>"
                + "<img src=\"/uploads/images/bad%20name.png\">";
        return article(9, content, null);
    }

    private Article article(int id, String content, String cover) {
        Article article = new Article();
        article.setId(id);
        article.setContent(content);
        article.setCoverImage(cover);
        return article;
    }

    private UserMapper emptyUsers() {
        UserMapper mapper = mock(UserMapper.class);
        when(mapper.selectAllForBackfill()).thenReturn(Collections.emptyList());
        return mapper;
    }

    private ArticleMapper emptyArticles() {
        ArticleMapper mapper = mock(ArticleMapper.class);
        when(mapper.selectAllForBackfill()).thenReturn(Collections.emptyList());
        return mapper;
    }

    private ArticleMapper singleArticle(Article article) {
        ArticleMapper mapper = mock(ArticleMapper.class);
        when(mapper.selectAllForBackfill()).thenReturn(Collections.singletonList(article));
        return mapper;
    }

    private MediaAsset existingAsset(
            long id,
            MediaStatus status,
            MediaType type,
            String urlFileName
    ) {
        MediaAsset asset = new MediaAsset();
        asset.setId(id);
        asset.setMediaType(type);
        asset.setStorageName(type.getStoragePrefix() + urlFileName);
        asset.setUrlFileName(urlFileName);
        asset.setOriginalName(urlFileName);
        asset.setContentType("image/png");
        asset.setSizeBytes(3L);
        asset.setSha256("existing-hash");
        asset.setStatus(status);
        return asset;
    }

    private MediaBackfillService service(
            Path root,
            UserMapper userMapper,
            ArticleMapper articleMapper,
            FakeMediaMapper mediaMapper
    ) {
        MediaReferenceServiceImpl referenceService = new MediaReferenceServiceImpl(mediaMapper);
        MediaBackfillTransactionServiceImpl txService = new MediaBackfillTransactionServiceImpl(
                userMapper, articleMapper, mediaMapper, referenceService
        );
        return new MediaBackfillServiceImpl(
                txService,
                root,
                Clock.fixed(Instant.parse("2026-09-01T00:00:00Z"), ZoneOffset.UTC)
        );
    }

    private static final class FakeMediaMapper implements MediaMapper {
        private int insertCalls;
        private int referenceInsertCalls;
        private int reconcileCalls;
        private int findByKeysCalls;
        private long nextId = 1;
        private final Map<String, MediaStatus> statuses = new HashMap<>();
        private final List<MediaReferenceType> insertedArticleTypes = new ArrayList<>();
        private final Map<ManagedMediaKey, MediaAsset> existingByKey = new HashMap<>();
        private final Map<Long, MediaAsset> existingById = new HashMap<>();
        private boolean lastFillOnlyMissing;

        private void putExisting(MediaAsset asset) {
            existingByKey.put(new ManagedMediaKey(asset.getMediaType(), asset.getUrlFileName()), asset);
            existingById.put(asset.getId(), asset);
        }

        @Override
        public int insertAsset(MediaAsset asset) {
            insertCalls++;
            asset.setId(nextId++);
            statuses.put(asset.getUrlFileName(), asset.getStatus());
            putExisting(asset);
            return 1;
        }

        @Override
        public MediaAsset selectById(Long id) {
            return existingById.get(id);
        }

        @Override
        public MediaAsset selectByIdForUpdate(Long id) {
            return existingById.get(id);
        }

        @Override
        public String selectOriginalName(MediaType mediaType, String urlFileName) {
            return null;
        }

        @Override
        public List<MediaAsset> selectByKeysForUpdate(List<ManagedMediaKey> keys) {
            findByKeysCalls++;
            List<MediaAsset> result = new ArrayList<>();
            for (ManagedMediaKey key : keys) {
                if (existingByKey.containsKey(key)) {
                    result.add(existingByKey.get(key));
                }
            }
            return result;
        }

        @Override
        public int deleteAvatarReferencesByUserId(Integer userId) {
            return 0;
        }

        @Override
        public int deleteArticleReferencesByArticleId(Integer articleId) {
            return 0;
        }

        @Override
        public int insertReference(MediaReference reference) {
            referenceInsertCalls++;
            return 1;
        }

        @Override
        public int batchInsertReferences(List<MediaReference> references) {
            referenceInsertCalls++;
            for (MediaReference ref : references) {
                insertedArticleTypes.add(ref.getReferenceType());
            }
            return references.size();
        }

        @Override
        public int countReferencesByMediaId(Long mediaId) {
            return 0;
        }

        @Override
        public int activateAssetIfAllowed(Long id) {
            MediaAsset asset = existingById.get(id);
            if (asset != null && asset.getStatus().shouldActivateOnReference()) {
                asset.setStatus(MediaStatus.ACTIVE);
                return 1;
            }
            return 0;
        }

        @Override
        public int markUnreferencedAssets(Instant deleteAfter) {
            return 0;
        }

        @Override
        public MediaAsset selectNextDueAssetForUpdate(Instant now) {
            return null;
        }

        @Override
        public int claimAsset(Long id, String claimToken, Instant claimedAt) {
            return 0;
        }

        @Override
        public int markDeleted(Long id, String claimToken) {
            return 0;
        }

        @Override
        public int markDeleteFailed(Long id, String claimToken, Instant retryAt, String lastError) {
            return 0;
        }

        @Override
        public int recoverStaleClaims(Instant staleBefore, Instant retryAt) {
            return 0;
        }

        @Override
        public int reconcileBackfillAsset(
                MediaAsset asset,
                MediaStatus expectedStatus,
                boolean fillOnlyMissing
        ) {
            reconcileCalls++;
            lastFillOnlyMissing = fillOnlyMissing;
            MediaAsset current = existingByKey.get(
                    new ManagedMediaKey(asset.getMediaType(), asset.getUrlFileName())
            );
            if (current == null || current.getStatus() != expectedStatus || !current.getId().equals(asset.getId())) {
                return 0;
            }
            if (!fillOnlyMissing || current.getOriginalName() == null) {
                current.setOriginalName(asset.getOriginalName());
            }
            if (!fillOnlyMissing || current.getContentType() == null) {
                current.setContentType(asset.getContentType());
            }
            if (!fillOnlyMissing || current.getSizeBytes() == null) {
                current.setSizeBytes(asset.getSizeBytes());
            }
            if (!fillOnlyMissing || current.getSha256() == null) {
                current.setSha256(asset.getSha256());
            }
            current.setStatus(asset.getStatus());
            return 1;
        }
    }
}
