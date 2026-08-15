package com.pathayam.driver.ws;

import com.pathayam.driver.domain.DriverLocation;
import com.pathayam.driver.service.LocationBroadcaster;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Component
public class StompLocationBroadcaster implements LocationBroadcaster {

    private final SimpMessagingTemplate messagingTemplate;

    public StompLocationBroadcaster(SimpMessagingTemplate messagingTemplate) {
        this.messagingTemplate = messagingTemplate;
    }

    @Override
    public void broadcast(UUID tripId, DriverLocation location) {
        DriverLocationBroadcastMessage message = new DriverLocationBroadcastMessage(
                location.getDriverId(), location.getLatitude(), location.getLongitude(),
                location.getHeadingDegrees(), location.getSpeedKph(), location.getRecordedAt());
        messagingTemplate.convertAndSend("/topic/trip/" + tripId + "/driver-location", message);
    }
}
