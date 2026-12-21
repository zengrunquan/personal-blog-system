package com.blog.filter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

import javax.servlet.Filter;
import javax.servlet.FilterChain;
import javax.servlet.FilterConfig;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * HTTP 请求访问日志与链路追踪过滤器。
 * <p>
 * 通过 {@link org.springframework.boot.web.servlet.FilterRegistrationBean} 在
 * {@link com.blog.config.WebMvcConfig} 中显式注册，避免同时加注解导致的重复执行；
 * 为每次请求分配或透传安全的 {@code X-Request-Id} 写入 SLF4J {@link MDC}，
 * 并在请求结束时按响应状态码使用合适的日志级别（debug/info/warn/error）输出耗时与状态，
 * 绝不记录 {@code Authorization}、{@code Cookie} 等敏感凭据。
 */
public class RequestLoggingFilter implements Filter {

    /** 请求追踪号响应头与请求头名称 */
    public static final String REQUEST_ID_HEADER = "X-Request-Id";

    /** 写入 SLF4J MDC 的请求追踪号键名 */
    public static final String MDC_REQUEST_ID_KEY = "requestId";

    private static final Logger LOGGER = LoggerFactory.getLogger(RequestLoggingFilter.class);
    private static final Pattern SAFE_REQUEST_ID = Pattern.compile("^[a-zA-Z0-9_-]{1,64}$");

    @Override
    public void init(FilterConfig filterConfig) {
        LOGGER.debug("[RequestLoggingFilter] 请求日志过滤器初始化完成");
    }

    @Override
    public void doFilter(ServletRequest servletRequest, ServletResponse servletResponse, FilterChain chain)
            throws IOException, ServletException {
        if (!(servletRequest instanceof HttpServletRequest)
                || !(servletResponse instanceof HttpServletResponse)) {
            chain.doFilter(servletRequest, servletResponse);
            return;
        }

        HttpServletRequest request = (HttpServletRequest) servletRequest;
        HttpServletResponse response = (HttpServletResponse) servletResponse;

        String requestId = resolveRequestId(request.getHeader(REQUEST_ID_HEADER));
        MDC.put(MDC_REQUEST_ID_KEY, requestId);
        response.setHeader(REQUEST_ID_HEADER, requestId);

        long startNanos = System.nanoTime();
        String method = request.getMethod();
        String uri = request.getRequestURI();
        String clientIp = resolveClientIp(request);
        Throwable uncaught = null;

        try {
            chain.doFilter(request, response);
        } catch (IOException | ServletException | RuntimeException e) {
            uncaught = e;
            throw e;
        } finally {
            long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
            int status = uncaught != null && response.getStatus() < 400
                    ? HttpServletResponse.SC_INTERNAL_SERVER_ERROR
                    : response.getStatus();
            logCompletion(requestId, method, uri, status, elapsedMs, clientIp, uncaught);
            MDC.remove(MDC_REQUEST_ID_KEY);
        }
    }

    @Override
    public void destroy() {
        LOGGER.debug("[RequestLoggingFilter] 请求日志过滤器已销毁");
    }

    private void logCompletion(
            String requestId,
            String method,
            String uri,
            int status,
            long elapsedMs,
            String clientIp,
            Throwable uncaught
    ) {
        if (uncaught != null || status >= HttpServletResponse.SC_INTERNAL_SERVER_ERROR) {
            LOGGER.error(
                    "[HTTP] requestId={} method={} uri={} status={} elapsedMs={} ip={}",
                    requestId,
                    method,
                    uri,
                    status,
                    elapsedMs,
                    clientIp,
                    uncaught
            );
            return;
        }
        if (status >= HttpServletResponse.SC_BAD_REQUEST) {
            LOGGER.warn(
                    "[HTTP] requestId={} method={} uri={} status={} elapsedMs={} ip={}",
                    requestId,
                    method,
                    uri,
                    status,
                    elapsedMs,
                    clientIp
            );
            return;
        }
        if (isQuietAssetPath(uri)) {
            LOGGER.debug(
                    "[HTTP] requestId={} method={} uri={} status={} elapsedMs={} ip={}",
                    requestId,
                    method,
                    uri,
                    status,
                    elapsedMs,
                    clientIp
            );
            return;
        }
        LOGGER.info(
                "[HTTP] requestId={} method={} uri={} status={} elapsedMs={} ip={}",
                requestId,
                method,
                uri,
                status,
                elapsedMs,
                clientIp
        );
    }

    private static String resolveRequestId(String incoming) {
        if (incoming != null) {
            String trimmed = incoming.trim();
            if (SAFE_REQUEST_ID.matcher(trimmed).matches()) {
                return trimmed;
            }
        }
        return UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }

    private static String resolveClientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            int commaIndex = forwarded.indexOf(',');
            String first = (commaIndex >= 0 ? forwarded.substring(0, commaIndex) : forwarded).trim();
            if (!first.isEmpty()) {
                return first;
            }
        }
        String remoteAddr = request.getRemoteAddr();
        return remoteAddr == null || remoteAddr.isBlank() ? "unknown" : remoteAddr;
    }

    private static boolean isQuietAssetPath(String uri) {
        if (uri == null) {
            return false;
        }
        return uri.startsWith("/uploads/")
                || uri.startsWith("/swagger-ui")
                || uri.startsWith("/v3/api-docs")
                || "/favicon.ico".equals(uri);
    }
}
