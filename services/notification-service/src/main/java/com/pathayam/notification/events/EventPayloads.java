package com.pathayam.notification.events;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.UUID;

/**
 * Typed payloads for the events the Notification Service consumes. Fields follow the
 * frozen contract in CONTRACTS.md §7.3.
 */
public final class EventPayloads {

    public record RideMatched(
            @JsonProperty("rideRequestId") UUID rideRequestId,
            @JsonProperty("riderId") UUID riderId,
            @JsonProperty("driverId") UUID driverId,
            @JsonProperty("tripId") UUID tripId,
            @JsonProperty("vehicleType") String vehicleType,
            @JsonProperty("matchedAt") String matchedAt,
            @JsonProperty("pickupLatitude") double pickupLatitude,
            @JsonProperty("pickupLongitude") double pickupLongitude,
            @JsonProperty("dropoffLatitude") double dropoffLatitude,
            @JsonProperty("dropoffLongitude") double dropoffLongitude,
            @JsonProperty("estimatedDistanceKm") double estimatedDistanceKm,
            @JsonProperty("estimatedFare") String estimatedFare) {
    }

    public record RideNoDriverFound(
            @JsonProperty("rideRequestId") UUID rideRequestId,
            @JsonProperty("riderId") UUID riderId,
            @JsonProperty("attempts") int attempts,
            @JsonProperty("decidedAt") String decidedAt) {
    }

    public record RideCancelled(
            @JsonProperty("rideRequestId") UUID rideRequestId,
            @JsonProperty("riderId") UUID riderId,
            @JsonProperty("reason") String reason,
            @JsonProperty("cancelledAt") String cancelledAt) {
    }

    public record TripStatusChanged(
            @JsonProperty("tripId") UUID tripId,
            @JsonProperty("rideRequestId") UUID rideRequestId,
            @JsonProperty("riderId") UUID riderId,
            @JsonProperty("driverId") UUID driverId,
            @JsonProperty("previousStatus") String previousStatus,
            @JsonProperty("status") String status,
            @JsonProperty("distanceKm") double distanceKm,
            @JsonProperty("durationSeconds") long durationSeconds,
            @JsonProperty("fare") String fare,
            @JsonProperty("cancellationFee") String cancellationFee,
            @JsonProperty("changedAt") String changedAt) {
    }

    public record PaymentSettled(
            @JsonProperty("paymentId") UUID paymentId,
            @JsonProperty("tripId") UUID tripId,
            @JsonProperty("riderId") UUID riderId,
            @JsonProperty("driverId") UUID driverId,
            @JsonProperty("amount") String amount,
            @JsonProperty("currency") String currency,
            @JsonProperty("status") String status,
            @JsonProperty("method") String method,
            @JsonProperty("settledAt") String settledAt) {
    }

    public record NotificationRequested(
            @JsonProperty("userId") UUID userId,
            @JsonProperty("channel") String channel,
            @JsonProperty("template") String template,
            @JsonProperty("title") String title,
            @JsonProperty("body") String body,
            @JsonProperty("data") Object data,
            @JsonProperty("requestedAt") String requestedAt) {
    }

    private EventPayloads() {
    }
}
