package com.pathayam.driver.service;

import com.pathayam.driver.domain.DriverTripHistory;
import com.pathayam.driver.dto.DriverTripHistoryResponse;
import com.pathayam.driver.dto.PageResponse;
import com.pathayam.driver.repo.DriverTripHistoryRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class DriverTripHistoryService {

    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;

    private final DriverTripHistoryRepository driverTripHistoryRepository;

    public DriverTripHistoryService(DriverTripHistoryRepository driverTripHistoryRepository) {
        this.driverTripHistoryRepository = driverTripHistoryRepository;
    }

    @Transactional(readOnly = true)
    public PageResponse<DriverTripHistoryResponse> list(UUID driverId, int page, int size) {
        int safePage = Math.max(page, 0);
        int safeSize = size <= 0 ? DEFAULT_PAGE_SIZE : Math.min(size, MAX_PAGE_SIZE);
        PageRequest pageRequest = PageRequest.of(safePage, safeSize);
        Page<DriverTripHistory> result =
                driverTripHistoryRepository.findByDriverIdOrderByUpdatedAtDescTripIdDesc(driverId, pageRequest);
        return PageResponse.of(result.map(DriverTripHistoryService::toResponse));
    }

    private static DriverTripHistoryResponse toResponse(DriverTripHistory h) {
        return new DriverTripHistoryResponse(h.getTripId(), h.getStatus().name(), h.getDistanceKm(),
                h.getDurationSeconds(), h.getFare(), h.getDriverEarnings(), h.getCancellationFee(),
                h.getRiderRatingGiven(), h.getStartedAt(), h.getEndedAt());
    }
}
