package com.pathayam.rider.web;

import com.pathayam.rider.dto.FareEstimateRequest;
import com.pathayam.rider.dto.FareEstimateResponse;
import com.pathayam.rider.security.AuthContext;
import com.pathayam.rider.service.FareEstimateService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/riders/me/fare-estimate")
public class FareEstimateController {

    private final FareEstimateService fareEstimateService;
    private final AuthContext authContext;

    public FareEstimateController(FareEstimateService fareEstimateService, AuthContext authContext) {
        this.fareEstimateService = fareEstimateService;
        this.authContext = authContext;
    }

    @PostMapping
    public FareEstimateResponse estimate(@Valid @RequestBody FareEstimateRequest request) {
        authContext.requireRole("RIDER");
        return fareEstimateService.estimate(request);
    }
}
