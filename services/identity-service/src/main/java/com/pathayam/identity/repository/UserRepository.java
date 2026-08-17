package com.pathayam.identity.repository;

import com.pathayam.identity.domain.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserRepository extends JpaRepository<User, UUID> {

    Optional<User> findByEmailNormalized(String emailNormalized);

    boolean existsByEmailNormalized(String emailNormalized);

    boolean existsByPhone(String phone);

    @Query(value = "select r.name from roles r join user_roles ur on ur.role_id = r.id " +
            "where ur.user_id = :userId order by r.name", nativeQuery = true)
    List<String> findRoleNames(@Param("userId") UUID userId);

    @Modifying
    @Query(value = "insert into user_roles (user_id, role_id) values (:userId, :roleId)",
            nativeQuery = true)
    void insertUserRole(@Param("userId") UUID userId, @Param("roleId") Short roleId);

    @Modifying
    @Query(value = "insert into login_attempts (email_norm, successful) values (:email, :successful)",
            nativeQuery = true)
    void insertLoginAttempt(@Param("email") String email, @Param("successful") boolean successful);
}
