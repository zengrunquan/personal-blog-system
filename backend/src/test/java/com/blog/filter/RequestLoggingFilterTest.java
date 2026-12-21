package com.blog.filter;

import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import javax.servlet.Filter;
import javax.servlet.ServletException;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link RequestLoggingFilter} 单元测试：
 * 覆盖 {@link javax.servlet.Filter} 契约、安全 {@code X-Request-Id} 透传/生成、SLF4J MDC 清理与异常透传。
 */
class RequestLoggingFilterTest {

    @Test
    void filterShouldImplementServletFilterAttachRequestIdAndCleanMdc() throws Exception {
        RequestLoggingFilter filter = new RequestLoggingFilter();
        assertTrue(filter instanceof Filter);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/articles");
        request.addHeader("X-Forwarded-For", "203.0.113.10, 10.0.0.1");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> capturedMdcId = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) -> {
            capturedMdcId.set(MDC.get(RequestLoggingFilter.MDC_REQUEST_ID_KEY));
            ((MockHttpServletResponse) res).setStatus(200);
        });

        String headerId = response.getHeader(RequestLoggingFilter.REQUEST_ID_HEADER);
        assertNotNull(headerId);
        assertFalse(headerId.isBlank());
        assertEquals(headerId, capturedMdcId.get());
        assertNull(MDC.get(RequestLoggingFilter.MDC_REQUEST_ID_KEY), "请求结束后必须清理 SLF4J MDC");
    }

    @Test
    void filterShouldReuseSafeIncomingRequestIdAndRejectUnsafeHeaderValues() throws Exception {
        RequestLoggingFilter filter = new RequestLoggingFilter();

        MockHttpServletRequest safeReq = new MockHttpServletRequest("GET", "/uploads/images/a.png");
        safeReq.addHeader(RequestLoggingFilter.REQUEST_ID_HEADER, "trace_2026-ok-01");
        MockHttpServletResponse safeRes = new MockHttpServletResponse();
        filter.doFilter(safeReq, safeRes, (req, res) -> ((MockHttpServletResponse) res).setStatus(200));
        assertEquals("trace_2026-ok-01", safeRes.getHeader(RequestLoggingFilter.REQUEST_ID_HEADER));

        MockHttpServletRequest unsafeReq = new MockHttpServletRequest("POST", "/api/articles");
        unsafeReq.addHeader(RequestLoggingFilter.REQUEST_ID_HEADER, "bad\r\nid with space");
        MockHttpServletResponse unsafeRes = new MockHttpServletResponse();
        filter.doFilter(unsafeReq, unsafeRes, (req, res) -> ((MockHttpServletResponse) res).setStatus(400));

        String generatedId = unsafeRes.getHeader(RequestLoggingFilter.REQUEST_ID_HEADER);
        assertNotNull(generatedId);
        assertNotEquals("bad\r\nid with space", generatedId);
        assertTrue(generatedId.matches("^[a-zA-Z0-9_-]{1,64}$"));
        assertNull(MDC.get(RequestLoggingFilter.MDC_REQUEST_ID_KEY));
    }

    @Test
    void filterShouldPropagateUncaughtExceptionAndStillClearMdc() {
        RequestLoggingFilter filter = new RequestLoggingFilter();
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/fail");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThrows(ServletException.class, () ->
                filter.doFilter(request, response, (req, res) -> {
                    assertNotNull(MDC.get(RequestLoggingFilter.MDC_REQUEST_ID_KEY));
                    throw new ServletException("boom");
                })
        );

        assertNull(MDC.get(RequestLoggingFilter.MDC_REQUEST_ID_KEY), "异常场景下也必须清理 MDC");
    }
}
