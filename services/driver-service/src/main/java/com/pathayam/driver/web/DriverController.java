package com.pathayam.driver.web;

import com.pathayam.driver.dto.DriverProfileRequest;
import com.pathayam.driver.dto.DriverProfileResponse;
import com.pathayam.driver.dto.VerifyRequest;
import com.pathayam.driver.security.AuthContext;
import com.pathayam.driver.service.DriverService;
import com.pathayam.driver.service.DriverVerificationService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/drivers")
public class DriverController {

    private final DriverService driverService;
    private final DriverVerificationService driverVerificationService;
    private final AuthContext authContext;

    public DriverController(DriverService driverService, DriverVerificationService driverVerificationService,
                             AuthContext authContext) {
        this.driverService = driverService;
        this.driverVerificationService = driverVerificationService;
        this.authContext = authContext;
    }

    @PostMapping("/me")
    public ResponseEntity<DriverProfileResponse> upsertMe(@Valid @RequestBody DriverProfileRequest request) {
        authContext.requireRole("DRIVER");
        UUID driverId = authContext.currentUserId();
        boolean created = driverService.upsertProfile(driverId, request);
        DriverProfileResponse response = driverService.getProfile(driverId);
        return ResponseEntity.status(created ? HttpStatus.CREATED : HttpStatus.OK).body(response);
    }

    @GetMapping("/me")
    public DriverProfileResponse getMe() {
        authContext.requireRole("DRIVER");
        return driverService.getProfile(authContext.currentUserId());
    }

    @PatchMapping("/{id}/verify")
    public ResponseEntity<Void> verify(@PathVariable UUID id, @Valid @RequestBody VerifyRequest request) {
        authContext.requireRole("ADMIN");
        driverVerificationService.verify(id, request);
        return ResponseEntity.noContent().build();
    }
}
