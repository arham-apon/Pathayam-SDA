package com.pathayam.notification.template;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pathayam.notification.events.EventEnvelope;
import com.pathayam.notification.events.EventPayloads;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Maps consumed events to one or more rendered notifications (recipient, channel,
 * title, body, data). Unknown events produce no notifications (handled by the caller).
 */
@Service
public class NotificationTemplateService {

    private final ObjectMapper objectMapper;

    public NotificationTemplateService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public record RenderedNotification(UUID userId, String channel, String template,
                                       String title, String body, String data) {
    }

    public List<RenderedNotification> render(EventEnvelope envelope) {
        JsonNode payload = envelope.payload();
        return switch (envelope.eventType()) {
            case "ride.matched" -> renderRideMatched(payload);
            case "ride.no_driver_found" -> renderNoDriverFound(payload);
            case "ride.cancelled" -> renderRideCancelled(payload);
            case "trip.status.changed" -> renderTripStatusChanged(payload);
            case "payment.settled" -> renderPaymentSettled(payload);
            case "notification.requested" -> renderNotificationRequested(payload);
            default -> List.of();
        };
    }

    private List<RenderedNotification> renderRideMatched(JsonNode p) {
        EventPayloads.RideMatched m = objectMapper.convertValue(p, EventPayloads.RideMatched.class);
        Map<String, String> riderVals = Map.of(
                "vehicleType", safe(m.vehicleType()),
                "estimatedFare", safe(m.estimatedFare()));
        Map<String, String> driverVals = Map.of(
                "pickupAddress", "assigned location");
        String data = json(Map.of("tripId", m.tripId()));
        List<RenderedNotification> out = new ArrayList<>();
        out.add(new RenderedNotification(m.riderId(), "PUSH", "RIDE_MATCHED",
                "Driver on the way",
                render("Your {vehicleType} has been assigned. Estimated fare BDT {estimatedFare}.", riderVals),
                data));
        out.add(new RenderedNotification(m.driverId(), "PUSH", "RIDE_MATCHED_DRIVER",
                "New trip assigned",
                render("Pickup at {pickupAddress}. Head there now.", driverVals),
                data));
        return out;
    }

    private List<RenderedNotification> renderNoDriverFound(JsonNode p) {
        EventPayloads.RideNoDriverFound n = objectMapper.convertValue(p, EventPayloads.RideNoDriverFound.class);
        return List.of(new RenderedNotification(n.riderId(), "PUSH", "NO_DRIVER_FOUND",
                "No driver available",
                render("We could not find a driver after {attempts} attempts. Please try again.",
                        Map.of("attempts", String.valueOf(n.attempts()))),
                "{}"));
    }

    private List<RenderedNotification> renderRideCancelled(JsonNode p) {
        EventPayloads.RideCancelled c = objectMapper.convertValue(p, EventPayloads.RideCancelled.class);
        return List.of(new RenderedNotification(c.riderId(), "PUSH", "RIDE_CANCELLED",
                "Ride cancelled", "Your ride request was cancelled.", "{}"));
    }

    private List<RenderedNotification> renderTripStatusChanged(JsonNode p) {
        EventPayloads.TripStatusChanged t = objectMapper.convertValue(p, EventPayloads.TripStatusChanged.class);
        String status = t.status();
        String data = json(Map.of("tripId", t.tripId()));
        List<RenderedNotification> out = new ArrayList<>();
        switch (status) {
            case "DRIVER_ARRIVED" -> out.add(new RenderedNotification(t.riderId(), "PUSH", "DRIVER_ARRIVED",
                    "Driver has arrived", "Your driver is waiting at the pickup point.", data));
            case "ONGOING" -> out.add(new RenderedNotification(t.riderId(), "PUSH", "TRIP_STARTED",
                    "Trip started", "Enjoy your ride.", data));
            case "COMPLETED" -> out.add(new RenderedNotification(t.riderId(), "PUSH", "TRIP_COMPLETED",
                    "Trip completed",
                    render("Fare BDT {fare}. Tap to rate your driver.",
                            Map.of("fare", safe(t.fare()))), data));
            case "CANCELLED_BY_RIDER", "CANCELLED_BY_DRIVER", "CANCELLED_BY_SYSTEM" -> {
                String body = "The trip was cancelled.";
                if (t.cancellationFee() != null && !t.cancellationFee().isBlank()) {
                    body += " A fee of BDT " + t.cancellationFee() + " applies.";
                }
                out.add(new RenderedNotification(t.riderId(), "PUSH", "TRIP_CANCELLED",
                        "Trip cancelled", body, data));
                out.add(new RenderedNotification(t.driverId(), "PUSH", "TRIP_CANCELLED",
                        "Trip cancelled", body, data));
            }
            default -> {
                // status with no template: acked, no row
            }
        }
        return out;
    }

    private List<RenderedNotification> renderPaymentSettled(JsonNode p) {
        EventPayloads.PaymentSettled s = objectMapper.convertValue(p, EventPayloads.PaymentSettled.class);
        if ("SUCCEEDED".equals(s.status())) {
            return List.of(new RenderedNotification(s.riderId(), "PUSH", "PAYMENT_SUCCESS",
                    "Payment successful", render("BDT {amount} paid.", Map.of("amount", safe(s.amount()))),
                    "{}"));
        }
        if ("FAILED".equals(s.status())) {
            return List.of(new RenderedNotification(s.riderId(), "PUSH", "PAYMENT_FAILED",
                    "Payment failed",
                    render("We could not process BDT {amount}. Please update your payment method.",
                            Map.of("amount", safe(s.amount()))), "{}"));
        }
        return List.of();
    }

    private List<RenderedNotification> renderNotificationRequested(JsonNode p) {
        EventPayloads.NotificationRequested r = objectMapper.convertValue(p, EventPayloads.NotificationRequested.class);
        String data = r.data() == null ? "{}" : (r.data() instanceof String s ? s : safe(r.data().toString()));
        return List.of(new RenderedNotification(r.userId(), r.channel(), r.template(),
                r.title(), r.body(), data));
    }

    private String json(Map<String, Object> map) {
        try {
            return objectMapper.writeValueAsString(map);
        } catch (Exception e) {
            return "{}";
        }
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    private static String render(String template, Map<String, String> values) {
        return TemplateRenderer.render(template, values);
    }
}
