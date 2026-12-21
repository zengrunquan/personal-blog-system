package com.blog.media;

import com.blog.mapper.MediaMapper;
import com.blog.media.model.MediaType;
import com.blog.media.service.AttachmentDownloadNameService;
import com.blog.media.service.AttachmentDownloadNameServiceImpl;
import org.junit.Test;
import org.springframework.dao.DataAccessResourceFailureException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 附件下载文件名解析服务测试（基于 MyBatis MediaMapper）。
 */
public class AttachmentDownloadNameServiceTest {

    @Test
    public void resolveDownloadNameShouldUsePersistedOriginalName() {
        MediaMapper mediaMapper = mock(MediaMapper.class);
        when(mediaMapper.selectOriginalName(MediaType.ATTACHMENT, "12345678.pdf"))
                .thenReturn("课程笔记.pdf");

        AttachmentDownloadNameService service = new AttachmentDownloadNameServiceImpl(mediaMapper);

        assertEquals("课程笔记.pdf", service.resolveDownloadName("12345678.pdf"));
        verify(mediaMapper).selectOriginalName(MediaType.ATTACHMENT, "12345678.pdf");
    }

    @Test
    public void resolveDownloadNameShouldFallbackToUrlNameWhenMetadataMissing() {
        MediaMapper mediaMapper = mock(MediaMapper.class);
        when(mediaMapper.selectOriginalName(MediaType.ATTACHMENT, "12345678.pdf"))
                .thenReturn(null);

        AttachmentDownloadNameService service = new AttachmentDownloadNameServiceImpl(mediaMapper);

        assertEquals("12345678.pdf", service.resolveDownloadName("12345678.pdf"));
    }

    @Test
    public void resolveDownloadNameShouldFallbackForBlankOrUnsafeMetadata() {
        MediaMapper mediaMapper = mock(MediaMapper.class);
        when(mediaMapper.selectOriginalName(MediaType.ATTACHMENT, "12345678.pdf"))
                .thenReturn("C:\\fakepath\\   ");

        AttachmentDownloadNameService service = new AttachmentDownloadNameServiceImpl(mediaMapper);

        assertEquals("12345678.pdf", service.resolveDownloadName("12345678.pdf"));
    }

    @Test
    public void resolveDownloadNameShouldPreserveUuidAndLegalFilePrefixInOriginalName() {
        MediaMapper mediaMapper = mock(MediaMapper.class);
        when(mediaMapper.selectOriginalName(MediaType.ATTACHMENT, "12345678.pdf"))
                .thenReturn("file_学习资料.pdf");

        AttachmentDownloadNameService service = new AttachmentDownloadNameServiceImpl(mediaMapper);

        assertEquals("file_学习资料.pdf", service.resolveDownloadName("12345678.pdf"));
    }

    @Test
    public void resolveDownloadNameShouldPropagateDatabaseFailure() {
        MediaMapper mediaMapper = mock(MediaMapper.class);
        when(mediaMapper.selectOriginalName(MediaType.ATTACHMENT, "12345678.pdf"))
                .thenThrow(new DataAccessResourceFailureException("media query failed"));

        AttachmentDownloadNameService service = new AttachmentDownloadNameServiceImpl(mediaMapper);

        DataAccessResourceFailureException error = assertThrows(
                DataAccessResourceFailureException.class,
                () -> service.resolveDownloadName("12345678.pdf")
        );
        assertEquals("media query failed", error.getMessage());
    }
}
