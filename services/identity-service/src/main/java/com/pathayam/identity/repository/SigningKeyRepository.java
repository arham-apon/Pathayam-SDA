package com.pathayam.identity.repository;

import com.pathayam.identity.domain.SigningKey;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

import java.util.List;
import java.util.Optional;

public interface SigningKeyRepository extends JpaRepository<SigningKey, String> {

    Optional<SigningKey> findByKid(String kid);

    List<SigningKey> findByActiveTrue();

    List<SigningKey> findByActiveFalseAndRetiredAtNotNull();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select k from SigningKey k where k.active = true ")
    List<SigningKey> findActiveForUpdate();

    @Query("select count(k) from SigningKey k where k.active = true")
    long countActive();
}
