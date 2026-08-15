package com.pathayam.rider.web;

import com.pathayam.rider.dto.RiderProfileRequest;
import com.pathayam.rider.dto.RiderProfileResponse;
import com.pathayam.rider.security.AuthContext;
import com.pathayam.rider.service.RiderService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/riders")
public class RiderController {

    private final RiderService riderService;
    private final AuthContext authContext;

    public RiderController(RiderService riderService, AuthContext authContext) {
        this.riderService = riderService;
        this.authContext = authContext;
    }

    @PostMapping("/me")
    public ResponseEntity<RiderProfileResponse> upsertMe(@Valid @RequestBody RiderProfileRequest request) {
        authContext.requireRole("RIDER");
        UUID riderId = authContext.currentUserId();
        boolean created = riderService.upsertProfile(riderId, request);
        RiderProfileResponse response = riderService.getProfile(riderId);
        return ResponseEntity.status(created ? HttpStatus.CREATED : HttpStatus.OK).body(response);
    }

    @GetMapping("/me")
    public RiderProfileResponse getMe() {
        authContext.requireRole("RIDER");
        return riderService.getProfile(authContext.currentUserId());
    }

    @GetMapping("/{riderId}")
    public RiderProfileResponse getById(@PathVariable UUID riderId) {
        authContext.requireRole("ADMIN");
        return riderService.getProfile(riderId);
    }
}
