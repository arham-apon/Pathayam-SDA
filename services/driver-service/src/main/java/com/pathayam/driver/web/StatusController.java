package com.pathayam.driver.web;

import com.pathayam.driver.dto.StatusChangeRequest;
import com.pathayam.driver.security.AuthContext;
import com.pathayam.driver.service.DriverStatusService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/drivers/me/status")
public class StatusController {

    private final DriverStatusService driverStatusService;
    private final AuthContext authContext;

    public StatusController(DriverStatusService driverStatusService, AuthContext authContext) {
        this.driverStatusService = driverStatusService;
        this.authContext = authContext;
    }

    @PatchMapping
    public ResponseEntity<Void> changeStatus(@Valid @RequestBody StatusChangeRequest request) {
        authContext.requireRole("DRIVER");
        driverStatusService.changeStatus(authContext.currentUserId(), request);
        return ResponseEntity.noContent().build();
    }
}
