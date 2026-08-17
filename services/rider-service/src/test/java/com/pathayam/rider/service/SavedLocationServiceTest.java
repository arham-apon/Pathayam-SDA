package com.pathayam.rider.service;

import com.pathayam.rider.config.RiderProperties;
import com.pathayam.rider.dto.SavedLocationRequest;
import com.pathayam.rider.repo.SavedLocationRepository;
import com.pathayam.rider.web.ConflictException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

class SavedLocationServiceTest {

    @Mock
    private SavedLocationRepository savedLocationRepository;

    private SavedLocationService service;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        RiderProperties properties = new RiderProperties();
        properties.setMaxSavedLocations(20);
        service = new SavedLocationService(savedLocationRepository, properties);
    }

    @Test
    void twentyFirstSavedLocationIsRejected() {
        // edge case B18
        UUID riderId = UUID.randomUUID();
        when(savedLocationRepository.countByRiderId(riderId)).thenReturn(20L);

        assertThatThrownBy(() -> service.create(riderId,
                new SavedLocationRequest("WORK", "House 5, Road 2", 23.78, 90.42)))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void duplicateLabelIsRejected() {
        // edge case B19
        UUID riderId = UUID.randomUUID();
        when(savedLocationRepository.countByRiderId(riderId)).thenReturn(1L);
        when(savedLocationRepository.existsByRiderIdAndLabelIgnoreCase(riderId, "HOME")).thenReturn(true);

        assertThatThrownBy(() -> service.create(riderId,
                new SavedLocationRequest("HOME", "House 12, Road 5", 23.78, 90.42)))
                .isInstanceOf(ConflictException.class);
    }
}
