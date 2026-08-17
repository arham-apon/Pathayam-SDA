package com.pathayam.identity.repository;

import com.pathayam.identity.domain.RefreshToken;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {

    Optional<RefreshToken> findByTokenHash(String tokenHash);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select rt from RefreshToken rt where rt.tokenHash = :tokenHash")
    Optional<RefreshToken> findByTokenHashForUpdate(@Param("tokenHash") String tokenHash);

    List<RefreshToken> findByUserId(UUID userId);

    @Modifying
    @Query("update RefreshToken rt set rt.revokedAt = current_timestamp " +
            "where rt.familyId = :familyId and rt.revokedAt is null")
    int revokeFamily(@Param("familyId") UUID familyId);

    @Modifying
    @Query("update RefreshToken rt set rt.revokedAt = current_timestamp " +
            "where rt.familyId = :familyId and rt.id <> :excludeId and rt.revokedAt is null")
    int revokeFamilyExcept(@Param("familyId") UUID familyId, @Param("excludeId") UUID excludeId);

    @Modifying
    @Query("update RefreshToken rt set rt.revokedAt = current_timestamp " +
            "where rt.userId = :userId and rt.revokedAt is null")
    int revokeAllForUserId(@Param("userId") UUID userId);
}
