package com.pathayam.rider.web;

import com.pathayam.rider.dto.*;
import com.pathayam.rider.security.AuthContext;
import com.pathayam.rider.service.RideRequestService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/riders/me/requests")
public class RideRequestController {

    private final RideRequestService rideRequestService;
    private final AuthContext authContext;

    public RideRequestController(RideRequestService rideRequestService, AuthContext authContext) {
        this.rideRequestService = rideRequestService;
        this.authContext = authContext;
    }

    @PostMapping
    public ResponseEntity<RideRequestCreateResponse> create(@Valid @RequestBody RideRequestCreateRequest request) {
        authContext.requireRole("RIDER");
        RideRequestCreateResponse response = rideRequestService.create(authContext.currentUserId(), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping("/{id}")
    public RideRequestDetailResponse get(@PathVariable UUID id) {
        authContext.requireRole("RIDER");
        return rideRequestService.get(authContext.currentUserId(), id);
    }

    @GetMapping
    public PageResponse<RideRequestDetailResponse> list(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String status) {
        authContext.requireRole("RIDER");
        return rideRequestService.list(authContext.currentUserId(), page, size, status);
    }

    @PostMapping("/{id}/cancel")
    public ResponseEntity<Void> cancel(@PathVariable UUID id, @Valid @RequestBody CancelRideRequest request) {
        authContext.requireRole("RIDER");
        rideRequestService.cancel(authContext.currentUserId(), id, request);
        return ResponseEntity.noContent().build();
    }
}
