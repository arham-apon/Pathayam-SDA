package com.pathayam.driver.service;

import com.pathayam.driver.domain.DriverLocation;

import java.util.UUID;

/** Implemented by the WebSocket layer (see com.pathayam.driver.ws.StompLocationBroadcaster). */
public interface LocationBroadcaster {

    void broadcast(UUID tripId, DriverLocation location);
}
