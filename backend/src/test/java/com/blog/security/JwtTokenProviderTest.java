package com.blog.security;

import com.blog.common.ErrorCode;
import com.blog.entity.User;
import com.blog.exception.BusinessException;
import org.junit.jupiter.api.Test;

import javax.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link JwtTokenProvider} 单元测试：
 * 覆盖密钥强度校验、签发解析、过期判定、剩余 TTL 计算、auth_version 实时撤权核验与 Bearer 头提取。
 */
class JwtTokenProviderTest {

    private static final String TEST_SECRET =
            "unit-test-jwt-signing-secret-key-at-least-32-bytes-2026";
    private static final String OTHER_SECRET =
            "another-different-jwt-signing-secret-key-32-bytes-2026";

    @Test
    void constructorShouldRejectWeakSecretOrInvalidExpireSeconds() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-21T00:00:00Z"), ZoneOffset.UTC);

        assertThrows(IllegalArgumentException.class, () -> new JwtTokenProvider("", 3600, clock));
        assertThrows(IllegalArgumentException.class, () -> new JwtTokenProvider("too-short-secret", 3600, clock));
        assertThrows(IllegalArgumentException.class, () -> new JwtTokenProvider(TEST_SECRET, 0, clock));
        assertThrows(IllegalArgumentException.class, () -> new JwtTokenProvider(TEST_SECRET, -10, clock));
    }

    @Test
    void generateAndParseTokenShouldRoundTripClaimsAndProduceUniqueJti() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-21T08:00:00Z"));
        JwtTokenProvider provider = new JwtTokenProvider(TEST_SECRET, 3600, clock);
        User user = activeUser(7, "writer", 1, 4L);

        String token1 = provider.generateToken(user);
        String token2 = provider.generateToken(user);

        assertNotNull(token1);
        assertNotEquals(token1, token2, "同一秒内签发的两枚令牌应包含不同 jti");
        assertTrue(provider.validateToken(token1));

        JwtPrincipal principal = provider.parseToken(token1);
        assertEquals(7, principal.getUserId());
        assertEquals("writer", principal.getUsername());
        assertEquals(1, principal.getRole());
        assertEquals(4L, principal.getAuthVersion());
        assertNotNull(principal.getTokenId());
        assertEquals(Instant.parse("2026-12-21T08:00:00Z"), principal.getIssuedAt());
        assertEquals(Instant.parse("2026-12-21T09:00:00Z"), principal.getExpiresAt());
    }

    @Test
    void generateTokenShouldRejectIncompleteUserIdentity() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-21T08:00:00Z"), ZoneOffset.UTC);
        JwtTokenProvider provider = new JwtTokenProvider(TEST_SECRET, 3600, clock);

        User noVersion = activeUser(7, "writer", 0, null);
        assertThrows(IllegalArgumentException.class, () -> provider.generateToken(noVersion));

        User badId = activeUser(0, "writer", 0, 1L);
        assertThrows(IllegalArgumentException.class, () -> provider.generateToken(badId));

        User blankUsername = activeUser(7, "   ", 0, 1L);
        assertThrows(IllegalArgumentException.class, () -> provider.generateToken(blankUsername));
    }

    @Test
    void remainingTtlAndExpirationShouldFollowClockDeterministically() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-21T08:00:00Z"));
        JwtTokenProvider provider = new JwtTokenProvider(TEST_SECRET, 120, clock);
        String token = provider.generateToken(activeUser(7, "writer", 0, 2L));

        assertEquals(Duration.ofSeconds(120), provider.getRemainingTtl(token));

        clock.advanceSeconds(45);
        assertEquals(Duration.ofSeconds(75), provider.getRemainingTtl(token));
        assertTrue(provider.validateToken(token));

        clock.advanceSeconds(76);
        assertFalse(provider.validateToken(token));
        assertEquals(Duration.ZERO, provider.getRemainingTtl(token));

        BusinessException expiredEx = assertThrows(BusinessException.class, () -> provider.parseToken(token));
        assertEquals(ErrorCode.TOKEN_EXPIRED, expiredEx.getErrorCode());
    }

    @Test
    void parseTokenShouldRejectTamperedWrongKeyOrMalformedTokens() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-21T08:00:00Z"), ZoneOffset.UTC);
        JwtTokenProvider provider = new JwtTokenProvider(TEST_SECRET, 3600, clock);
        JwtTokenProvider otherKeyProvider = new JwtTokenProvider(OTHER_SECRET, 3600, clock);

        String valid = provider.generateToken(activeUser(7, "writer", 0, 1L));
        String tampered = valid.substring(0, valid.length() - 2) + (valid.endsWith("AA") ? "BB" : "AA");
        String wrongKeyToken = otherKeyProvider.generateToken(activeUser(7, "writer", 0, 1L));

        for (String bad : new String[]{null, "", "not-a-jwt", "a.b.c", tampered, wrongKeyToken}) {
            BusinessException ex = assertThrows(BusinessException.class, () -> provider.parseToken(bad));
            assertEquals(ErrorCode.TOKEN_INVALID, ex.getErrorCode());
            assertFalse(provider.validateToken(bad));
            assertEquals(Duration.ZERO, provider.getRemainingTtl(bad));
        }
    }

    @Test
    void matchesUserAuthVersionShouldFailClosedOnDisabledDeletedOrVersionChangedUser() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-21T08:00:00Z"), ZoneOffset.UTC);
        JwtTokenProvider provider = new JwtTokenProvider(TEST_SECRET, 3600, clock);
        String token = provider.generateToken(activeUser(7, "writer", 0, 4L));
        JwtPrincipal principal = provider.parseToken(token);

        assertTrue(provider.matchesUserAuthVersion(principal, activeUser(7, "writer", 0, 4L)));
        assertFalse(provider.matchesUserAuthVersion(principal, null));

        User disabled = activeUser(7, "writer", 0, 4L);
        disabled.setStatus(0);
        assertFalse(provider.matchesUserAuthVersion(principal, disabled));

        assertFalse(provider.matchesUserAuthVersion(principal, activeUser(7, "writer", 0, 5L)));
        assertFalse(provider.matchesUserAuthVersion(principal, activeUser(7, "writer", 0, null)));
        assertFalse(provider.matchesUserAuthVersion(principal, activeUser(8, "other", 0, 4L)));
    }

    @Test
    void resolveBearerTokenShouldHandleCaseInsensitiveHeaderAndRejectInvalidSchemes() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-21T08:00:00Z"), ZoneOffset.UTC);
        JwtTokenProvider provider = new JwtTokenProvider(TEST_SECRET, 3600, clock);

        assertEquals("abc.def.ghi", provider.resolveBearerToken("Bearer abc.def.ghi"));
        assertEquals("abc.def.ghi", provider.resolveBearerToken("bearer   abc.def.ghi  "));
        assertNull(provider.resolveBearerToken((String) null));
        assertNull(provider.resolveBearerToken(""));
        assertNull(provider.resolveBearerToken("Bearer "));
        assertNull(provider.resolveBearerToken("Basic dXNlcjpwYXNz"));

        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("Authorization")).thenReturn("Bearer token-123");
        assertEquals("token-123", provider.resolveBearerToken(request));
    }

    private static User activeUser(int id, String username, int role, Long authVersion) {
        User user = new User();
        user.setId(id);
        user.setUsername(username);
        user.setRole(role);
        user.setStatus(1);
        user.setAuthVersion(authVersion);
        return user;
    }

    private static final class MutableClock extends Clock {
        private Instant current;

        private MutableClock(Instant initial) {
            this.current = initial;
        }

        private void advanceSeconds(long seconds) {
            this.current = this.current.plusSeconds(seconds);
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
            return current;
        }
    }
}
