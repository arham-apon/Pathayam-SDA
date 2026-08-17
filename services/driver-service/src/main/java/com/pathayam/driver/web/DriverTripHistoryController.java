package com.pathayam.driver.web;

import com.pathayam.driver.dto.DriverTripHistoryResponse;
import com.pathayam.driver.dto.PageResponse;
import com.pathayam.driver.security.AuthContext;
import com.pathayam.driver.service.DriverTripHistoryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/drivers/me/trips")
public class DriverTripHistoryController {

    private final DriverTripHistoryService driverTripHistoryService;
    private final AuthContext authContext;

    public DriverTripHistoryController(DriverTripHistoryService driverTripHistoryService, AuthContext authContext) {
        this.driverTripHistoryService = driverTripHistoryService;
        this.authContext = authContext;
    }

    @GetMapping
    public PageResponse<DriverTripHistoryResponse> list(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        authContext.requireRole("DRIVER");
        return driverTripHistoryService.list(authContext.currentUserId(), page, size);
    }
}
