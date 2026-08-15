package com.pathayam.rider.web;

import com.pathayam.rider.dto.PageResponse;
import com.pathayam.rider.dto.TripHistoryResponse;
import com.pathayam.rider.security.AuthContext;
import com.pathayam.rider.service.TripHistoryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/riders/me/trips")
public class TripHistoryController {

    private final TripHistoryService tripHistoryService;
    private final AuthContext authContext;

    public TripHistoryController(TripHistoryService tripHistoryService, AuthContext authContext) {
        this.tripHistoryService = tripHistoryService;
        this.authContext = authContext;
    }

    @GetMapping
    public PageResponse<TripHistoryResponse> list(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String status) {
        authContext.requireRole("RIDER");
        return tripHistoryService.list(authContext.currentUserId(), page, size, status);
    }
}
