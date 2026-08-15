package com.pathayam.driver.web;

import com.pathayam.driver.dto.VehicleRequest;
import com.pathayam.driver.dto.VehicleResponse;
import com.pathayam.driver.security.AuthContext;
import com.pathayam.driver.service.VehicleService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/drivers/me/vehicles")
public class VehicleController {

    private final VehicleService vehicleService;
    private final AuthContext authContext;

    public VehicleController(VehicleService vehicleService, AuthContext authContext) {
        this.vehicleService = vehicleService;
        this.authContext = authContext;
    }

    @PostMapping
    public ResponseEntity<VehicleResponse> create(@Valid @RequestBody VehicleRequest request) {
        authContext.requireRole("DRIVER");
        VehicleResponse response = vehicleService.create(authContext.currentUserId(), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping
    public List<VehicleResponse> list() {
        authContext.requireRole("DRIVER");
        return vehicleService.list(authContext.currentUserId());
    }

    @PatchMapping("/{id}/primary")
    public VehicleResponse makePrimary(@PathVariable UUID id) {
        authContext.requireRole("DRIVER");
        return vehicleService.makePrimary(authContext.currentUserId(), id);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        authContext.requireRole("DRIVER");
        vehicleService.delete(authContext.currentUserId(), id);
        return ResponseEntity.noContent().build();
    }
}
