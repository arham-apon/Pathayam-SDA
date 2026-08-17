package com.pathayam.driver.web;

import com.pathayam.driver.dto.EarningsResponse;
import com.pathayam.driver.security.AuthContext;
import com.pathayam.driver.service.EarningsService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

@RestController
@RequestMapping("/drivers/me/earnings")
public class EarningsController {

    private final EarningsService earningsService;
    private final AuthContext authContext;

    public EarningsController(EarningsService earningsService, AuthContext authContext) {
        this.earningsService = earningsService;
        this.authContext = authContext;
    }

    @GetMapping
    public EarningsResponse getEarnings(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        authContext.requireRole("DRIVER");
        return earningsService.getEarnings(authContext.currentUserId(), from, to);
    }
}
