package com.pathayam.driver.web;

import com.pathayam.driver.dto.NearbyDriverResponse;
import com.pathayam.driver.security.AuthContext;
import com.pathayam.driver.service.NearbyDriverService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/drivers/nearby")
public class NearbyDriverController {

    private final NearbyDriverService nearbyDriverService;
    private final AuthContext authContext;

    public NearbyDriverController(NearbyDriverService nearbyDriverService, AuthContext authContext) {
        this.nearbyDriverService = nearbyDriverService;
        this.authContext = authContext;
    }

    @GetMapping
    public List<NearbyDriverResponse> nearby(
            @RequestParam double latitude,
            @RequestParam double longitude,
            @RequestParam(required = false) Double radiusKm,
            @RequestParam(required = false) String vehicleType,
            @RequestParam(required = false) Integer limit) {
        authContext.requireRole("ADMIN");
        return nearbyDriverService.findNearby(latitude, longitude, radiusKm, vehicleType, limit);
    }
}
