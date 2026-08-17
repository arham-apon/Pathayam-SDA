package com.pathayam.identity.service;

import com.pathayam.identity.domain.RefreshToken;
import com.pathayam.identity.domain.User;
import com.pathayam.identity.repository.RefreshTokenRepository;
import com.pathayam.identity.repository.UserRepository;
import com.pathayam.identity.security.JwtService;
import com.pathayam.identity.security.SecurityConstants;
import com.pathayam.identity.web.dto.AuthResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Unit tests for RefreshTokenService rotation: a valid token rotates within the same
 * family, a replayed (used/revoked) token revokes the whole family, and an expired
 * token is rejected without any revocation.
 */
@ExtendWith(MockitoExtension.class)
class RefreshTokenServiceTest {

    @Mock
    RefreshTokenRepository refreshTokenRepository;

    @Mock
    RefreshTokenFactory refreshTokenFactory;

    @Mock
    TokenRevoker tokenRevoker;

    @Mock
    UserRepository userRepository;

    @Mock
    JwtService jwtService;

    private RefreshTokenService service;
    private UUID userId;
    private UUID familyId;

    @BeforeEach
    void setUp() {
        service = new RefreshTokenService(refreshTokenRepository, refreshTokenFactory,
                tokenRevoker, userRepository, jwtService);
        userId = UUID.randomUUID();
        familyId = UUID.randomUUID();
    }

    private RefreshToken validToken() {
        RefreshToken token = new RefreshToken(UUID.randomUUID(), userId,
                RefreshTokenFactory.sha256("presented"), familyId,
                Instant.now(), Instant.now().plusSeconds(60));
        token.setRawToken("presented");
        return token;
    }

    @Test
    void rotationIssuesSuccessorInSameFamily() {
        RefreshToken presented = validToken();
        when(refreshTokenRepository.findByTokenHashForUpdate(anyString()))
                .thenReturn(Optional.of(presented));
        RefreshToken successor = new RefreshToken(UUID.randomUUID(), userId,
                RefreshTokenFactory.sha256("successor"), familyId,
                Instant.now(), Instant.now().plusSeconds(60));
        successor.setRawToken("successor");
        when(refreshTokenFactory.create(userId, familyId)).thenReturn(successor);
        User user = new User(userId, "r@example.com", "r@example.com",
                "hash", "Rider", "+8801700000001");
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(userRepository.findRoleNames(userId)).thenReturn(List.of("RIDER"));
        when(jwtService.issueAccessToken(eq(userId), anyString(), any(), any()))
                .thenReturn("access-token");

        AuthResponse response = service.refresh("presented");

        assertThat(response.accessToken()).isEqualTo("access-token");
        assertThat(response.refreshToken()).isEqualTo("successor");
        assertThat(response.roles()).containsExactly("RIDER");
        assertThat(presented.isUsed()).isTrue();
        verify(refreshTokenRepository).save(presented);
        verify(refreshTokenRepository).save(successor);
        verify(tokenRevoker, never()).revokeFamily(any(), any());
    }

    @Test
    void reuseRevokesWholeFamily() {
        RefreshToken presented = validToken();
        presented.markUsed();
        when(refreshTokenRepository.findByTokenHashForUpdate(anyString()))
                .thenReturn(Optional.of(presented));

        assertThatThrownBy(() -> service.refresh("presented"))
                .isInstanceOf(AuthService.AuthException.class)
                .hasMessageContaining("reuse");
        verify(tokenRevoker).revokeFamily(familyId, presented.getId());
        verify(refreshTokenRepository, never()).save(any());
    }

    @Test
    void revokedTokenIsTreatedAsReuse() {
        RefreshToken presented = validToken();
        presented.revoke();
        when(refreshTokenRepository.findByTokenHashForUpdate(anyString()))
                .thenReturn(Optional.of(presented));

        assertThatThrownBy(() -> service.refresh("presented"))
                .isInstanceOf(AuthService.AuthException.class)
                .hasMessageContaining("reuse");
        verify(tokenRevoker).revokeFamily(familyId, presented.getId());
    }

    @Test
    void expiredTokenIsRejectedWithoutRevokingFamily() {
        RefreshToken presented = new RefreshToken(UUID.randomUUID(), userId,
                RefreshTokenFactory.sha256("presented"), familyId,
                Instant.now().minusSeconds(120), Instant.now().minusSeconds(60));
        when(refreshTokenRepository.findByTokenHashForUpdate(anyString()))
                .thenReturn(Optional.of(presented));

        assertThatThrownBy(() -> service.refresh("presented"))
                .isInstanceOf(AuthService.AuthException.class)
                .hasMessageContaining("expired");
        verify(tokenRevoker, never()).revokeFamily(any(), any());
        verify(refreshTokenRepository, never()).save(any());
    }

    @Test
    void unknownTokenIsRejected() {
        when(refreshTokenRepository.findByTokenHashForUpdate(anyString()))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.refresh("bogus"))
                .isInstanceOf(AuthService.AuthException.class);
        verify(tokenRevoker, never()).revokeFamily(any(), any());
    }

    @Test
    void accessTokenTtlAndTypeMatchContract() {
        RefreshToken presented = validToken();
        when(refreshTokenRepository.findByTokenHashForUpdate(anyString()))
                .thenReturn(Optional.of(presented));
        RefreshToken successor = new RefreshToken(UUID.randomUUID(), userId,
                RefreshTokenFactory.sha256("successor"), familyId,
                Instant.now(), Instant.now().plusSeconds(60));
        successor.setRawToken("successor");
        when(refreshTokenFactory.create(userId, familyId)).thenReturn(successor);
        User user = new User(userId, "r@example.com", "r@example.com",
                "hash", "Rider", "+8801700000001");
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(userRepository.findRoleNames(userId)).thenReturn(List.of("RIDER"));
        when(jwtService.issueAccessToken(eq(userId), anyString(), any(), any()))
                .thenReturn("access-token");

        AuthResponse response = service.refresh("presented");

        assertThat(response.tokenType()).isEqualTo("Bearer");
        assertThat(response.expiresIn()).isEqualTo(SecurityConstants.ACCESS_TTL_SECONDS);
        assertThat(response.userId()).isEqualTo(userId);
    }
}
