package com.pathayam.identity;

import com.pathayam.identity.domain.RefreshToken;
import com.pathayam.identity.domain.SigningKey;
import com.pathayam.identity.domain.User;
import com.pathayam.identity.repository.RefreshTokenRepository;
import com.pathayam.identity.repository.SigningKeyRepository;
import com.pathayam.identity.repository.UserRepository;
import com.pathayam.identity.service.RefreshTokenFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * @DataJpaTest slice test against a dedicated Testcontainers Postgres (spec §9.2): the
 * unique constraints behind edge cases A1 (email normalization), A6 (duplicate email)
 * and A23 (duplicate phone), the partial unique index on signing_keys, and the
 * refresh-token family queries. It uses its own container so it never shares state with
 * the full-context integration tests.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
class IdentityRepositoryDataJpaTest {

    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(
            DockerImageName.parse("postgres:16"))
            .withDatabaseName("pathayam_identity")
            .withUsername("identity_user")
            .withPassword("identity_pass");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "none");
        registry.add("spring.flyway.enabled", () -> "true");
    }

    @Autowired
    UserRepository userRepository;

    @Autowired
    SigningKeyRepository signingKeyRepository;

    @Autowired
    RefreshTokenRepository refreshTokenRepository;

    @PersistenceContext
    EntityManager entityManager;

    private final RefreshTokenFactory refreshTokenFactory = new RefreshTokenFactory();

    private User saveUser(String email, String phone) {
        User user = new User(UUID.randomUUID(), email,
                email.trim().toLowerCase(), "hash", "Test User", phone);
        return userRepository.saveAndFlush(user);
    }

    // ---- A1/A6: email_normalized is unique regardless of case/whitespace ----
    @Test
    void emailNormalizedUniqueConstraintRejectsDuplicateCaseVariant() {
        saveUser("Rider@Example.com", "+8801700000101");
        // Same email differing only by case/whitespace must collide on the unique index.
        assertThatThrownBy(() -> saveUser("  rider@example.com  ", "+8801700000102"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    // ---- A23: phone is unique ----
    @Test
    void phoneUniqueConstraintRejectsDuplicate() {
        saveUser("a@example.com", "+8801700000103");
        assertThatThrownBy(() -> saveUser("b@example.com", "+8801700000103"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    // ---- partial unique index: exactly one active signing key ----
    @Test
    void partialIndexRejectsSecondActiveSigningKey() {
        signingKeyRepository.saveAndFlush(new SigningKey("key-1", "pub", "priv", "RS256"));
        assertThatThrownBy(() ->
                signingKeyRepository.saveAndFlush(new SigningKey("key-2", "pub", "priv", "RS256")))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void retiringKeyAllowsNewActiveKey() {
        SigningKey first = signingKeyRepository.saveAndFlush(
                new SigningKey("key-1", "pub", "priv", "RS256"));
        first.retire();
        signingKeyRepository.saveAndFlush(first);
        // After the first is retired, a new active key is allowed.
        signingKeyRepository.saveAndFlush(new SigningKey("key-2", "pub", "priv", "RS256"));
        assertThat(signingKeyRepository.countActive()).isEqualTo(1);
    }

    // ---- refresh-token family queries ----
    @Test
    void revokeFamilyMarksEveryMemberRevoked() {
        User user = saveUser("fam@example.com", "+8801700000104");
        UUID familyId = UUID.randomUUID();
        RefreshToken t1 = refreshTokenFactory.create(user.getId(), familyId);
        RefreshToken t2 = refreshTokenFactory.create(user.getId(), familyId);
        refreshTokenRepository.save(t1);
        refreshTokenRepository.save(t2);

        refreshTokenRepository.revokeFamily(familyId);
        entityManager.flush();
        entityManager.clear();

        List<RefreshToken> family = refreshTokenRepository.findByUserId(user.getId());
        assertThat(family).hasSize(2);
        assertThat(family).allMatch(RefreshToken::isRevoked);
    }

    @Test
    void findByTokenHashLocatesStoredToken() {
        User user = saveUser("hash@example.com", "+8801700000105");
        RefreshToken token = refreshTokenFactory.create(user.getId(), UUID.randomUUID());
        refreshTokenRepository.save(token);

        assertThat(refreshTokenRepository.findByTokenHash(token.getTokenHash()))
                .isPresent()
                .get()
                .extracting(RefreshToken::getTokenHash)
                .isEqualTo(token.getTokenHash());
        assertThat(refreshTokenRepository.findByTokenHash("0000")).isEmpty();
    }

    @Test
    void revokeFamilyExceptLeavesExcludedTokenUsable() {
        User user = saveUser("except@example.com", "+8801700000106");
        UUID familyId = UUID.randomUUID();
        RefreshToken kept = refreshTokenFactory.create(user.getId(), familyId);
        RefreshToken revoked = refreshTokenFactory.create(user.getId(), familyId);
        refreshTokenRepository.save(kept);
        refreshTokenRepository.save(revoked);

        refreshTokenRepository.revokeFamilyExcept(familyId, kept.getId());
        entityManager.flush();
        entityManager.clear();

        assertThat(refreshTokenRepository.findById(revoked.getId()).orElseThrow().isRevoked()).isTrue();
        assertThat(refreshTokenRepository.findById(kept.getId()).orElseThrow().isRevoked()).isFalse();
    }
}
