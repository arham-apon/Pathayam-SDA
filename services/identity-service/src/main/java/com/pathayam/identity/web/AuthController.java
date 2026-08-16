package com.pathayam.identity.web;

import com.pathayam.identity.security.CurrentUser;
import com.pathayam.identity.security.JwtService;
import com.pathayam.identity.service.AuthService;
import com.pathayam.identity.web.dto.AuthResponse;
import com.pathayam.identity.web.dto.ChangePasswordRequest;
import com.pathayam.identity.web.dto.LoginRequest;
import com.pathayam.identity.web.dto.LogoutRequest;
import com.pathayam.identity.web.dto.MeResponse;
import com.pathayam.identity.web.dto.RefreshRequest;
import com.pathayam.identity.web.dto.RegisterRequest;
import com.pathayam.identity.web.dto.RegisterResponse;
import com.pathayam.identity.web.dto.UpdateProfileRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/auth")
public class AuthController {

    private final AuthService authService;
    private final JwtService jwtService;
    private final CurrentUser currentUser;

    public AuthController(AuthService authService, JwtService jwtService,
                          CurrentUser currentUser) {
        this.authService = authService;
        this.jwtService = jwtService;
        this.currentUser = currentUser;
    }

    @PostMapping("/register")
    public ResponseEntity<RegisterResponse> register(@Valid @RequestBody RegisterRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(authService.register(request));
    }

    @PostMapping("/login")
    public ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginRequest request) {
        return ResponseEntity.ok(authService.login(request.getEmail(), request.getPassword()));
    }

    @PostMapping("/refresh")
    public ResponseEntity<AuthResponse> refresh(@Valid @RequestBody RefreshRequest request) {
        return ResponseEntity.ok(authService.refresh(request.getRefreshToken()));
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@Valid @RequestBody LogoutRequest request) {
        authService.logout(request.getRefreshToken());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/me")
    public ResponseEntity<MeResponse> me() {
        return ResponseEntity.ok(authService.me(currentUser.id()));
    }

    @PatchMapping("/me")
    public ResponseEntity<Void> updateMe(@Valid @RequestBody UpdateProfileRequest request) {
        authService.updateProfile(currentUser.id(), request);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/change-password")
    public ResponseEntity<Void> changePassword(@Valid @RequestBody ChangePasswordRequest request) {
        authService.changePassword(currentUser.id(), request.getCurrentPassword(),
                request.getNewPassword());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/keys/rotate")
    public ResponseEntity<String> rotateKey() {
        return ResponseEntity.ok("{\"kid\":\"" + jwtService.rotateKey() + "\"}");
    }
}
