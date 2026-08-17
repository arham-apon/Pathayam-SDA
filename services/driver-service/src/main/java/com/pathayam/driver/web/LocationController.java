package com.pathayam.driver.web;

import com.pathayam.driver.dto.LocationPingRequest;
import com.pathayam.driver.security.AuthContext;
import com.pathayam.driver.service.LocationIngestService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/drivers/me/location")
public class LocationController {

    private final LocationIngestService locationIngestService;
    private final AuthContext authContext;

    public LocationController(LocationIngestService locationIngestService, AuthContext authContext) {
        this.locationIngestService = locationIngestService;
        this.authContext = authContext;
    }

    @PostMapping
    public ResponseEntity<Void> ping(@Valid @RequestBody LocationPingRequest request) {
        authContext.requireRole("DRIVER");
        locationIngestService.ingest(authContext.currentUserId(), request);
        // Never returns a body - this endpoint fires every few seconds.
        return ResponseEntity.noContent().build();
    }
}
