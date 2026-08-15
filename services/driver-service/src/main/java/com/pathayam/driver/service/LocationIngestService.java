package com.pathayam.driver.service;

import com.pathayam.driver.domain.Availability;
import com.pathayam.driver.domain.Driver;
import com.pathayam.driver.domain.DriverLocation;
import com.pathayam.driver.dto.LocationPingRequest;
import com.pathayam.driver.messaging.RoutingKeys;
import com.pathayam.driver.messaging.payload.DriverLocationUpdatedPayload;
import com.pathayam.driver.repo.DriverLocationRepository;
import com.pathayam.driver.repo.DriverRepository;
import com.pathayam.driver.util.LocationFreshnessValidator;
import com.pathayam.driver.util.PublishThrottle;
import com.pathayam.driver.web.ConflictException;
import com.pathayam.driver.web.NotFoundException;
import com.pathayam.driver.web.ValidationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

/**
 * POST /drivers/me/location (arham_apon_utsho.md §3.5). Deliberately does
 * NOT use the transactional outbox for driver.location.updated: every ping
 * is persisted, but the event is inherently superseded by the next ping
 * ~3 seconds later, so losing one publish on a crash is an acceptable
 * trade-off the spec itself makes explicit ("the read model does not need
 * sub-3-second freshness"). Publishing straight through RabbitTemplate here
 * avoids doubling the throttle logic between this service and the outbox
 * poller. Every other event this service produces (driver.availability.changed)
 * still goes through the outbox for durability.
 */
@Service
public class LocationIngestService {

    private static final Logger log = LoggerFactory.getLogger(LocationIngestService.class);

    private final DriverRepository driverRepository;
    private final DriverLocationRepository driverLocationRepository;
    private final PublishThrottle publishThrottle;
    private final RabbitTemplate rabbitTemplate;
    private final LocationBroadcaster locationBroadcaster;

    public LocationIngestService(DriverRepository driverRepository, DriverLocationRepository driverLocationRepository,
                                  PublishThrottle publishThrottle, RabbitTemplate rabbitTemplate,
                                  LocationBroadcaster locationBroadcaster) {
        this.driverRepository = driverRepository;
        this.driverLocationRepository = driverLocationRepository;
        this.publishThrottle = publishThrottle;
        this.rabbitTemplate = rabbitTemplate;
        this.locationBroadcaster = locationBroadcaster;
    }

    @Transactional
    public void ingest(UUID driverId, LocationPingRequest request) {
        Driver driver = driverRepository.findById(driverId)
                .orElseThrow(() -> new NotFoundException("Driver profile not found"));

        if (driver.getAvailability() == Availability.OFFLINE) {
            // edge case B35
            throw new ConflictException("Cannot ping location while OFFLINE");
        }

        Instant now = Instant.now();
        if (LocationFreshnessValidator.isTooFarInFuture(request.recordedAt(), now)) {
            // edge case B37
            throw new ValidationException("recordedAt cannot be more than 30 seconds in the future");
        }

        DriverLocation existing = driverLocationRepository.findByDriverId(driverId).orElse(null);
        if (existing != null && LocationFreshnessValidator.isStale(request.recordedAt(), existing.getRecordedAt())) {
            // edge case B36: drop stale pings, change nothing
            return;
        }

        DriverLocation location;
        if (existing == null) {
            location = new DriverLocation(driverId, request.latitude(), request.longitude(),
                    request.headingDegrees(), request.speedKph(), request.recordedAt());
        } else {
            existing.update(request.latitude(), request.longitude(), request.headingDegrees(), request.speedKph(),
                    request.recordedAt());
            location = existing;
        }
        driverLocationRepository.save(location);

        if (publishThrottle.tryAcquire(driverId)) {
            // edge case B39: persisted every time, published at most once per throttle window
            publishLocationUpdated(location);
        }

        if (driver.getActiveTripId() != null) {
            locationBroadcaster.broadcast(driver.getActiveTripId(), location);
        }
        // else: idle driver's position is not broadcast (edge case B53)
    }

    private void publishLocationUpdated(DriverLocation location) {
        try {
            DriverLocationUpdatedPayload payload = new DriverLocationUpdatedPayload(location.getDriverId(),
                    location.getLatitude(), location.getLongitude(), location.getHeadingDegrees(),
                    location.getSpeedKph(), location.getRecordedAt());
            rabbitTemplate.convertAndSend(RoutingKeys.EXCHANGE, RoutingKeys.DRIVER_LOCATION_UPDATED, wrap(payload));
        } catch (Exception e) {
            log.warn("Failed to publish driver.location.updated for driverId={}", location.getDriverId(), e);
        }
    }

    private com.pathayam.driver.messaging.OutgoingEnvelope<DriverLocationUpdatedPayload> wrap(
            DriverLocationUpdatedPayload payload) {
        return new com.pathayam.driver.messaging.OutgoingEnvelope<>(UUID.randomUUID(), "driver.location.updated",
                com.pathayam.driver.util.TimeUtil.format(Instant.now()), 1, UUID.randomUUID(), payload);
    }
}
