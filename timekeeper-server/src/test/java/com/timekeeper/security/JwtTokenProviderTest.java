package com.timekeeper.security;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.*;

/**
 * JwtTokenProvider 单元测试
 */
class JwtTokenProviderTest {

    // 测试专用 256-bit 以上密钥（与生产配置隔离）
    private static final String TEST_SECRET = Base64.getEncoder().encodeToString(
            "timekeeper-unit-test-secret-key-at-least-32-bytes".getBytes(StandardCharsets.UTF_8)
    );
    private static final String OTHER_SECRET = Base64.getEncoder().encodeToString(
            "another-different-test-secret-key-at-least-32-bytes".getBytes(StandardCharsets.UTF_8)
    );

    @Test
    @DisplayName("正常签发的 token 应通过校验并正确提取 userId 与 email")
    void generateAndParseValidToken() {
        JwtTokenProvider provider = new JwtTokenProvider(TEST_SECRET, 60_000L);

        String token = provider.generateToken(42L, "alice@example.com");

        assertTrue(provider.validateToken(token));
        assertEquals(42L, provider.getUserIdFromToken(token));
        assertEquals("alice@example.com", provider.getEmailFromToken(token));
    }

    @Test
    @DisplayName("已过期的 token 应校验失败")
    void expiredTokenShouldBeInvalid() {
        JwtTokenProvider provider = new JwtTokenProvider(TEST_SECRET, -1_000L);

        String expiredToken = provider.generateToken(1L, "expired@example.com");

        assertFalse(provider.validateToken(expiredToken));
    }

    @Test
    @DisplayName("使用不同密钥签发的 token 应校验失败")
    void tokenSignedWithDifferentKeyShouldBeInvalid() {
        JwtTokenProvider validProvider = new JwtTokenProvider(TEST_SECRET, 60_000L);
        JwtTokenProvider otherProvider = new JwtTokenProvider(OTHER_SECRET, 60_000L);

        String tokenFromOtherKey = otherProvider.generateToken(1L, "bob@example.com");

        assertFalse(validProvider.validateToken(tokenFromOtherKey));
    }

    @Test
    @DisplayName("篡改签名后的 token 应校验失败")
    void tamperedTokenShouldBeInvalid() {
        JwtTokenProvider provider = new JwtTokenProvider(TEST_SECRET, 60_000L);
        String token = provider.generateToken(7L, "user@example.com");

        String[] parts = token.split("\\.");
        // 修改 payload 段落末尾字符，破坏完整性
        String tamperedPayload = parts[1].substring(0, parts[1].length() - 1)
                + (parts[1].endsWith("a") ? "b" : "a");
        String tamperedToken = parts[0] + "." + tamperedPayload + "." + parts[2];

        assertFalse(provider.validateToken(tamperedToken));
    }

    @Test
    @DisplayName("空值、空字符串或非法格式 token 应校验失败")
    void malformedOrBlankTokenShouldBeInvalid() {
        JwtTokenProvider provider = new JwtTokenProvider(TEST_SECRET, 60_000L);

        assertFalse(provider.validateToken(null));
        assertFalse(provider.validateToken(""));
        assertFalse(provider.validateToken("not.a.valid.jwt"));
    }

    @Test
    @DisplayName("缺少 userId claim 的合法签名 token 提取 userId 返回 null")
    void tokenWithoutUserIdClaimShouldReturnNullUserId() {
        SecretKey key = Keys.hmacShaKeyFor(Base64.getDecoder().decode(TEST_SECRET));
        String token = Jwts.builder()
                .subject("nouserid@example.com")
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 60_000L))
                .signWith(key)
                .compact();

        JwtTokenProvider provider = new JwtTokenProvider(TEST_SECRET, 60_000L);
        assertTrue(provider.validateToken(token));
        assertNull(provider.getUserIdFromToken(token));
        assertEquals("nouserid@example.com", provider.getEmailFromToken(token));
    }
}
