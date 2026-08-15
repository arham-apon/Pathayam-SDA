package com.pathayam.driver.service;

import com.pathayam.driver.domain.Availability;
import com.pathayam.driver.domain.Driver;
import com.pathayam.driver.domain.DriverLocation;
import com.pathayam.driver.domain.VerificationStatus;
import com.pathayam.driver.dto.LocationPingRequest;
import com.pathayam.driver.repo.DriverLocationRepository;
import com.pathayam.driver.repo.DriverRepository;
import com.pathayam.driver.util.PublishThrottle;
import com.pathayam.driver.web.ConflictException;
import com.pathayam.driver.web.ValidationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class LocationIngestServiceTest {

    @Mock
    private DriverRepository driverRepository;
    @Mock
    private DriverLocationRepository driverLocationRepository;
    @Mock
    private RabbitTemplate rabbitTemplate;
    @Mock
    private LocationBroadcaster locationBroadcaster;

    private LocationIngestService service;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        PublishThrottle throttle = new PublishThrottle(3);
        service = new LocationIngestService(driverRepository, driverLocationRepository, throttle, rabbitTemplate,
                locationBroadcaster);
        when(driverLocationRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private Driver availableDriver(UUID id) {
        Driver d = new Driver(id, "Karim", "+880171", "k@test.com", "DL-1");
        d.verify(VerificationStatus.VERIFIED);
        d.goAvailable();
        return d;
    }

    @Test
    void pingWhileOfflineIsRejected() {
        // edge case B35
        UUID driverId = UUID.randomUUID();
        Driver driver = new Driver(driverId, "Karim", "+880171", "k@test.com", "DL-1"); // OFFLINE by default
        when(driverRepository.findById(driverId)).thenReturn(Optional.of(driver));

        LocationPingRequest ping = new LocationPingRequest(23.78, 90.42, 145.0, 32.4, Instant.now());
        assertThatThrownBy(() -> service.ingest(driverId, ping)).isInstanceOf(ConflictException.class);
    }

    @Test
    void secondPingWithOlderRecordedAtIsDroppedSilently() {
        // edge case B36
        UUID driverId = UUID.randomUUID();
        Driver driver = availableDriver(driverId);
        when(driverRepository.findById(driverId)).thenReturn(Optional.of(driver));

        Instant stored = Instant.now();
        DriverLocation existing = new DriverLocation(driverId, 23.78, 90.42, 100.0, 20.0, stored);
        when(driverLocationRepository.findByDriverId(driverId)).thenReturn(Optional.of(existing));

        LocationPingRequest olderPing = new LocationPingRequest(23.79, 90.43, 100.0, 20.0, stored.minusSeconds(5));
        service.ingest(driverId, olderPing);

        verify(driverLocationRepository, never()).save(any());
    }

    @Test
    void pingFiveMinutesInFutureIsRejected() {
        // edge case B37
        UUID driverId = UUID.randomUUID();
        Driver driver = availableDriver(driverId);
        when(driverRepository.findById(driverId)).thenReturn(Optional.of(driver));

        LocationPingRequest futurePing = new LocationPingRequest(23.78, 90.42, 100.0, 20.0,
                Instant.now().plus(5, ChronoUnit.MINUTES));
        assertThatThrownBy(() -> service.ingest(driverId, futurePing)).isInstanceOf(ValidationException.class);
    }

    @Test
    void pingWithNullActiveTripDoesNotBroadcast() {
        // edge case B53: persisted, no WebSocket broadcast
        UUID driverId = UUID.randomUUID();
        Driver driver = availableDriver(driverId); // AVAILABLE, no active trip
        when(driverRepository.findById(driverId)).thenReturn(Optional.of(driver));
        when(driverLocationRepository.findByDriverId(driverId)).thenReturn(Optional.empty());

        LocationPingRequest ping = new LocationPingRequest(23.78, 90.42, 100.0, 20.0, Instant.now());
        service.ingest(driverId, ping);

        verify(driverLocationRepository).save(any());
        verifyNoInteractions(locationBroadcaster);
    }

    @Test
    void pingWithActiveTripBroadcasts() {
        UUID driverId = UUID.randomUUID();
        UUID tripId = UUID.randomUUID();
        Driver driver = availableDriver(driverId);
        driver.assignTrip(tripId);
        when(driverRepository.findById(driverId)).thenReturn(Optional.of(driver));
        when(driverLocationRepository.findByDriverId(driverId)).thenReturn(Optional.empty());

        LocationPingRequest ping = new LocationPingRequest(23.78, 90.42, 100.0, 20.0, Instant.now());
        service.ingest(driverId, ping);

        verify(locationBroadcaster).broadcast(eq(tripId), any());
    }

    @Test
    void tenPingsInQuickSuccessionYieldTenWritesButAtMostOnePublish() {
        // edge case B39
        UUID driverId = UUID.randomUUID();
        Driver driver = availableDriver(driverId);
        when(driverRepository.findById(driverId)).thenReturn(Optional.of(driver));

        DriverLocation[] stored = new DriverLocation[1];
        when(driverLocationRepository.findByDriverId(driverId)).thenAnswer(inv -> Optional.ofNullable(stored[0]));
        when(driverLocationRepository.save(any())).thenAnswer(inv -> {
            stored[0] = inv.getArgument(0);
            return stored[0];
        });

        Instant base = Instant.now();
        for (int i = 0; i < 10; i++) {
            LocationPingRequest ping = new LocationPingRequest(23.78 + i * 0.0001, 90.42, 100.0, 20.0,
                    base.plusMillis(i * 100L));
            service.ingest(driverId, ping);
        }

        verify(driverLocationRepository, times(10)).save(any());
        verify(rabbitTemplate, times(1)).convertAndSend(anyString(), anyString(), any(Object.class));
    }
}
