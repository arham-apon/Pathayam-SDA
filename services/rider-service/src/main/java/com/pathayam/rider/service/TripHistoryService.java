package com.pathayam.rider.service;

import com.pathayam.rider.domain.RiderTripHistory;
import com.pathayam.rider.dto.PageResponse;
import com.pathayam.rider.dto.TripHistoryResponse;
import com.pathayam.rider.repo.RiderTripHistoryRepository;
import com.pathayam.rider.web.ValidationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class TripHistoryService {

    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;

    private final RiderTripHistoryRepository riderTripHistoryRepository;

    public TripHistoryService(RiderTripHistoryRepository riderTripHistoryRepository) {
        this.riderTripHistoryRepository = riderTripHistoryRepository;
    }

    @Transactional(readOnly = true)
    public PageResponse<TripHistoryResponse> list(UUID riderId, int page, int size, String status) {
        int safePage = Math.max(page, 0);
        int safeSize = clampPageSize(size);
        // Sort is applied by the repository's derived-query method name (updated_at desc, trip_id desc as
        // tie-breaker) so pagination stays stable even when two rows share the same updated_at (edge case B21).
        PageRequest pageRequest = PageRequest.of(safePage, safeSize);

        Page<RiderTripHistory> result;
        if (status != null && !status.isBlank()) {
            result = riderTripHistoryRepository.findByRiderIdAndStatusOrderByUpdatedAtDescTripIdDesc(
                    riderId, validateStatus(status), pageRequest);
        } else {
            result = riderTripHistoryRepository.findByRiderIdOrderByUpdatedAtDescTripIdDesc(riderId, pageRequest);
        }
        return PageResponse.of(result.map(TripHistoryService::toResponse));
    }

    private String validateStatus(String status) {
        try {
            return com.pathayam.rider.domain.TripHistoryStatus.fromWire(status).name();
        } catch (IllegalArgumentException e) {
            throw new ValidationException("Unknown trip status filter: " + status);
        }
    }

    private static int clampPageSize(int size) {
        if (size <= 0) {
            return DEFAULT_PAGE_SIZE;
        }
        return Math.min(size, MAX_PAGE_SIZE);
    }

    private static TripHistoryResponse toResponse(RiderTripHistory h) {
        return new TripHistoryResponse(h.getTripId(), h.getStatus().name(), h.getPickupAddress(),
                h.getDropoffAddress(), h.getDistanceKm(), h.getDurationSeconds(), h.getFare(), h.getPaymentStatus(),
                h.getDriverRatingGiven(), h.getStartedAt(), h.getEndedAt());
    }
}
