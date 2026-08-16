package com.pathayam.identity.service;

import com.pathayam.identity.domain.RefreshToken;
import com.pathayam.identity.domain.Role;
import com.pathayam.identity.domain.User;
import com.pathayam.identity.repository.RefreshTokenRepository;
import com.pathayam.identity.repository.RoleRepository;
import com.pathayam.identity.repository.UserRepository;
import com.pathayam.identity.security.EmailNormalizer;
import com.pathayam.identity.security.JwtService;
import com.pathayam.identity.security.PasswordPolicyValidator;
import com.pathayam.identity.security.SecurityConstants;
import com.pathayam.identity.web.dto.AuthResponse;
import com.pathayam.identity.web.dto.MeResponse;
import com.pathayam.identity.web.dto.RegisterRequest;
import com.pathayam.identity.web.dto.RegisterResponse;
import com.pathayam.identity.web.dto.UpdateProfileRequest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Orchestrates registration, login (with lockout and timing-attack defence), refresh
 * rotation with reuse detection, logout, profile, password change, and JWKS.
 */
@Service
public class AuthService {

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final RefreshTokenFactory refreshTokenFactory;
    private final JwtService jwtService;
    private final PasswordEncoder passwordEncoder;
    private final TokenRevoker tokenRevoker;
    private final TransactionTemplate transactionTemplate;
    private final RefreshTokenService refreshTokenService;

    public AuthService(UserRepository userRepository,
                       RoleRepository roleRepository,
                       RefreshTokenRepository refreshTokenRepository,
                       RefreshTokenFactory refreshTokenFactory,
                       JwtService jwtService,
                       PasswordEncoder passwordEncoder,
                       TokenRevoker tokenRevoker,
                       RefreshTokenService refreshTokenService,
                       PlatformTransactionManager transactionManager) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.refreshTokenFactory = refreshTokenFactory;
        this.jwtService = jwtService;
        this.passwordEncoder = passwordEncoder;
        this.tokenRevoker = tokenRevoker;
        this.refreshTokenService = refreshTokenService;
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        // The attempt audit and failed-attempt counter must survive the outer login
        // transaction rolling back on a 401, so they run in their own new transactions.
        template.setPropagationBehavior(
                TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.transactionTemplate = template;
    }

    @Transactional
    public RegisterResponse register(RegisterRequest request) {
        if (request.getRoles().contains("ADMIN")) {
            throw new AdminSelfAssignmentException();
        }
        String emailNorm = EmailNormalizer.normalize(request.getEmail());
        if (userRepository.existsByEmailNormalized(emailNorm)
                || userRepository.existsByPhone(request.getPhone())) {
            throw new DuplicateAccountException();
        }
        if (!PasswordPolicyValidator.isValid(request.getPassword())) {
            throw new PasswordPolicyException();
        }
        UUID id = UUID.randomUUID();
        User user = new User(id, request.getEmail().trim(), emailNorm,
                passwordEncoder.encode(request.getPassword()),
                request.getFullName(), request.getPhone());
        Set<Role> roles = resolveRoles(request.getRoles());
        try {
            user = userRepository.save(user);
            userRepository.flush();
        } catch (DataIntegrityViolationException e) {
            // race on unique constraint
            throw new DuplicateAccountException();
        }
        persistUserRoles(user.getId(), roles);
        return new RegisterResponse(user.getId(), request.getEmail().trim(),
                roles.stream().map(Role::getName).sorted().toList(),
                DateTimeFormatter.ISO_INSTANT.format(user.getCreatedAt()));
    }

    private void persistUserRoles(UUID userId, Set<Role> roles) {
        for (Role role : roles) {
            userRoleRepositoryInsert(userId, role.getId());
        }
    }

    private void userRoleRepositoryInsert(UUID userId, Short roleId) {
        userRepository.insertUserRole(userId, roleId);
    }

    /**
     * Login. Records every attempt; locks the account after 5 consecutive failures for
     * 15 minutes; performs a BCrypt comparison against a dummy hash when the user does
     * not exist so the response time does not reveal account existence (timing defence).
     *
     * The attempt audit and the failed-attempt counter are persisted in their own
     * transactions (TransactionTemplate) so they are NOT rolled back when the caller
     * receives a 401 — otherwise a failed login would never be recorded and the
     * lockout would never trigger.
     */
    @Transactional
    public AuthResponse login(String email, String password) {
        String emailNorm = EmailNormalizer.normalize(email);
        Optional<User> maybe = userRepository.findByEmailNormalized(emailNorm);
        if (maybe.isEmpty()) {
            // timing-attack defence: burn BCrypt time and return the same error
            passwordEncoder.matches(password, DUMMY_HASH);
            recordLogin(emailNorm, false);
            throw new BadCredentialsException();
        }
        User user = maybe.get();
        if (user.isLocked()) {
            recordLogin(emailNorm, false);
            throw new AccountLockedException();
        }
        boolean ok = passwordEncoder.matches(password, user.getPasswordHash());
        recordLogin(emailNorm, ok);
        if (!ok) {
            recordFailedAttempt(user.getId());
            throw new BadCredentialsException();
        }
        user.resetFailedAttempts();
        userRepository.save(user);
        return issueResponse(user);
    }

    private void recordFailedAttempt(UUID userId) {
        transactionTemplate.executeWithoutResult(status -> {
            userRepository.findById(userId).ifPresent(u -> {
                u.recordFailedAttempt();
                userRepository.save(u);
            });
        });
    }

    // A valid BCrypt hash used only as a dummy comparison target. This is not a real
    // account password.
    private static final String DUMMY_HASH =
            "$2a$10$7EqJtq98hPqEX7fNZaFWoOhi8WpS4OYxrF3Z9j9ZQyHwY5u5Y5Y5a";

    @Transactional
    public AuthResponse refresh(String presentedToken) {
        return refreshTokenService.refresh(presentedToken);
    }

    @Transactional
    public void logout(String presentedToken) {
        refreshTokenRepository.findByTokenHashForUpdate(RefreshTokenFactory.sha256(presentedToken))
                .ifPresent(token -> refreshTokenRepository.revokeFamily(token.getFamilyId()));
    }

    @Transactional
    public void changePassword(UUID userId, String current, String newPassword) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new AuthException("user not found"));
        if (!passwordEncoder.matches(current, user.getPasswordHash())) {
            throw new BadCredentialsException();
        }
        if (!PasswordPolicyValidator.isValid(newPassword)) {
            throw new PasswordPolicyException();
        }
        user.changePassword(passwordEncoder.encode(newPassword));
        userRepository.save(user);
        refreshTokenRepository.revokeAllForUserId(userId);
    }

    @Transactional
    public MeResponse me(UUID userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new AuthException("user not found"));
        return new MeResponse(user.getId().toString(), user.getEmail(),
                user.getFullName(), user.getPhone(),
                rolesFor(user.getId()), user.getStatus(),
                DateTimeFormatter.ISO_INSTANT.format(user.getCreatedAt()));
    }

    @Transactional
    public void updateProfile(UUID userId, UpdateProfileRequest request) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new AuthException("user not found"));
        if (request.getPhone() != null && !request.getPhone().equals(user.getPhone())
                && userRepository.existsByPhone(request.getPhone())) {
            throw new DuplicateAccountException();
        }
        user.updateProfile(request.getFullName(), request.getPhone());
        userRepository.save(user);
    }

    @Transactional
    public AuthResponse issueResponse(User user) {
        List<String> roles = rolesFor(user.getId());
        String access = jwtService.issueAccessToken(user.getId(), user.getEmail(),
                roles, UUID.randomUUID().toString());
        RefreshToken refresh = refreshTokenFactory.create(user.getId(), null);
        refreshTokenRepository.save(refresh);
        return new AuthResponse(access, refresh.getRawToken(), "Bearer",
                SecurityConstants.ACCESS_TTL_SECONDS, user.getId(), roles);
    }

    List<String> rolesFor(UUID userId) {
        return userRepository.findRoleNames(userId);
    }

    private Set<Role> resolveRoles(List<String> roleNames) {
        Set<Role> roles = new HashSet<>();
        for (String name : roleNames) {
            if (!"RIDER".equals(name) && !"DRIVER".equals(name) && !"ADMIN".equals(name)) {
                throw new AuthException("unknown role " + name);
            }
            roleRepository.findByName(name)
                    .orElseThrow(() -> new AuthException("role not found " + name));
            roles.add(new Role(nameToId(name), name));
        }
        return roles;
    }

    private static Short nameToId(String name) {
        return switch (name) {
            case "RIDER" -> (short) 1;
            case "DRIVER" -> (short) 2;
            case "ADMIN" -> (short) 3;
            default -> throw new IllegalArgumentException(name);
        };
    }

    private void recordLogin(String emailNorm, boolean successful) {
        transactionTemplate.executeWithoutResult(status ->
                userRepository.insertLoginAttempt(emailNorm, successful));
    }

    public static class BadCredentialsException extends RuntimeException {
        public BadCredentialsException() {
            super("Invalid email or password");
        }
    }

    public static class AccountLockedException extends RuntimeException {
        public AccountLockedException() {
            super("Account temporarily locked");
        }
    }

    public static class DuplicateAccountException extends RuntimeException {
        public DuplicateAccountException() {
            super("email or phone already registered");
        }
    }

    public static class PasswordPolicyException extends RuntimeException {
        public PasswordPolicyException() {
            super("password does not meet the policy");
        }
    }

    public static class AdminSelfAssignmentException extends RuntimeException {
        public AdminSelfAssignmentException() {
            super("ADMIN role cannot be self-assigned");
        }
    }

    public static class AuthException extends RuntimeException {
        public AuthException(String message) {
            super(message);
        }
    }
}
