package com.pathayam.driver.service;

import com.pathayam.driver.dto.EarningsResponse;
import com.pathayam.driver.repo.DriverTripHistoryRepository;
import com.pathayam.driver.web.ValidationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

class EarningsServiceTest {

    @Mock
    private DriverTripHistoryRepository driverTripHistoryRepository;

    private EarningsService service;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        service = new EarningsService(driverTripHistoryRepository);
    }

    @Test
    void fromAfterToIsRejected() {
        // edge case B54
        UUID driverId = UUID.randomUUID();
        assertThatThrownBy(() -> service.getEarnings(driverId, LocalDate.of(2026, 3, 10), LocalDate.of(2026, 3, 1)))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    void rangeOverThreeSixtySixDaysIsRejected() {
        // edge case B55
        UUID driverId = UUID.randomUUID();
        assertThatThrownBy(() -> service.getEarnings(driverId, LocalDate.of(2024, 1, 1), LocalDate.of(2026, 1, 1)))
                .isInstanceOf(ValidationException.class);
    }

    @Test
    void driverWithNoTripsGetsZeroedNotNullBigDecimals() {
        // edge case B56
        UUID driverId = UUID.randomUUID();
        when(driverTripHistoryRepository.countCompletedTrips(any(), any(), any(), any())).thenReturn(0L);
        when(driverTripHistoryRepository.sumGrossFare(any(), any(), any(), any())).thenReturn(BigDecimal.ZERO);
        when(driverTripHistoryRepository.sumEarnings(any(), any(), any(), any())).thenReturn(BigDecimal.ZERO);

        EarningsResponse response = service.getEarnings(driverId, LocalDate.of(2026, 1, 1),
                LocalDate.of(2026, 2, 1));

        assertThat(response.tripCount()).isEqualTo(0);
        assertThat(response.grossFare()).isEqualByComparingTo("0.00");
        assertThat(response.earnings()).isEqualByComparingTo("0.00");
    }
}
