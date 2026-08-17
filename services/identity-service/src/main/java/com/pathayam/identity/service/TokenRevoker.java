package com.pathayam.identity.service;

import com.pathayam.identity.repository.RefreshTokenRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * Revokes a refresh-token family in its own transaction. Needed because reuse
 * detection happens inside an (eventually rollback-only) rotation transaction; the
 * revocation must commit regardless of what happens to that transaction.
 *
 * The presented token (the one locked by the rotation transaction) is excluded from
 * the revocation so a second connection does not block on the row the caller still
 * holds a pessimistic lock on; that token is already unusable anyway.
 */
@Component
public class TokenRevoker {

    private final RefreshTokenRepository refreshTokenRepository;

    public TokenRevoker(RefreshTokenRepository refreshTokenRepository) {
        this.refreshTokenRepository = refreshTokenRepository;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void revokeFamily(UUID familyId, UUID excludeTokenId) {
        refreshTokenRepository.revokeFamilyExcept(familyId, excludeTokenId);
    }
}
