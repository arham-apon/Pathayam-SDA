package com.pathayam.identity.service;

import com.pathayam.identity.domain.RefreshToken;
import com.pathayam.identity.domain.User;
import com.pathayam.identity.repository.RefreshTokenRepository;
import com.pathayam.identity.repository.UserRepository;
import com.pathayam.identity.security.JwtService;
import com.pathayam.identity.security.SecurityConstants;
import com.pathayam.identity.web.dto.AuthResponse;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Owns refresh-token rotation with reuse detection. A refresh token is redeemable
 * exactly once: a second use of the same token (or of any token in a family whose
 * member has been replayed) is treated as theft and revokes the entire family. The
 * whole rotation happens inside a single transaction with a pessimistic row lock so
 * two concurrent refreshes of the same token cannot both succeed.
 */
@Service
public class RefreshTokenService {

    private final RefreshTokenRepository refreshTokenRepository;
    private final RefreshTokenFactory refreshTokenFactory;
    private final TokenRevoker tokenRevoker;
    private final UserRepository userRepository;
    private final JwtService jwtService;

    public RefreshTokenService(RefreshTokenRepository refreshTokenRepository,
                               RefreshTokenFactory refreshTokenFactory,
                               TokenRevoker tokenRevoker,
                               UserRepository userRepository,
                               JwtService jwtService) {
        this.refreshTokenRepository = refreshTokenRepository;
        this.refreshTokenFactory = refreshTokenFactory;
        this.tokenRevoker = tokenRevoker;
        this.userRepository = userRepository;
        this.jwtService = jwtService;
    }

    @Transactional
    public AuthResponse refresh(String presentedToken) {
        String hash = RefreshTokenFactory.sha256(presentedToken);
        Optional<RefreshToken> found = refreshTokenRepository.findByTokenHashForUpdate(hash);
        if (found.isEmpty()) {
            throw new AuthService.AuthException("Invalid refresh token");
        }
        RefreshToken token = found.get();
        if (token.isRevoked() || token.isUsed()) {
            // Reuse detection: revoke the whole family in its own transaction. The
            // presented token's row is excluded because it is already unusable and is
            // still locked by this rotation transaction; updating it from a second
            // connection would self-deadlock.
            tokenRevoker.revokeFamily(token.getFamilyId(), token.getId());
            throw new AuthService.AuthException("Refresh token reuse detected");
        }
        if (token.isExpired()) {
            throw new AuthService.AuthException("Refresh token expired");
        }
        token.markUsed();
        refreshTokenRepository.save(token);
        RefreshToken successor = refreshTokenFactory.create(token.getUserId(), token.getFamilyId());
        refreshTokenRepository.save(successor);
        User user = userRepository.findById(token.getUserId())
                .orElseThrow(() -> new AuthService.AuthException("Invalid refresh token"));
        List<String> roles = userRepository.findRoleNames(user.getId());
        String access = jwtService.issueAccessToken(user.getId(), user.getEmail(),
                roles, UUID.randomUUID().toString());
        return new AuthResponse(access, successor.getRawToken(), "Bearer",
                SecurityConstants.ACCESS_TTL_SECONDS, user.getId(), roles);
    }
}
