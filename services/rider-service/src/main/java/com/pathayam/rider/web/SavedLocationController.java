package com.pathayam.rider.web;

import com.pathayam.rider.dto.SavedLocationRequest;
import com.pathayam.rider.dto.SavedLocationResponse;
import com.pathayam.rider.security.AuthContext;
import com.pathayam.rider.service.SavedLocationService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/riders/me/locations")
public class SavedLocationController {

    private final SavedLocationService savedLocationService;
    private final AuthContext authContext;

    public SavedLocationController(SavedLocationService savedLocationService, AuthContext authContext) {
        this.savedLocationService = savedLocationService;
        this.authContext = authContext;
    }

    @PostMapping
    public ResponseEntity<SavedLocationResponse> create(@Valid @RequestBody SavedLocationRequest request) {
        authContext.requireRole("RIDER");
        SavedLocationResponse response =
                savedLocationService.create(authContext.currentUserId(), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping
    public List<SavedLocationResponse> list() {
        authContext.requireRole("RIDER");
        return savedLocationService.list(authContext.currentUserId());
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        authContext.requireRole("RIDER");
        savedLocationService.delete(authContext.currentUserId(), id);
        return ResponseEntity.noContent().build();
    }
}
