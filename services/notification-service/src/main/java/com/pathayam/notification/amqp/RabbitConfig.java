package com.pathayam.notification.amqp;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Declares the shared topic exchange, the dead-letter exchange, and the six durable, exclusive
 * queues the Notification Service binds with the routing keys it needs (contract §7.2). A consumed
 * queue is exclusive to this instance so a restart discards stale state rather than replaying it;
 * the dead-letter queues remain non-exclusive so they persist for inspection.
 */
@Configuration
public class RabbitConfig {

    public static final String EXCHANGE = "pathayam.events";
    public static final String DLX = "pathayam.events.dlx";

    public record QueueSpec(String queue, String routingKey) {
    }

    public static final QueueSpec[] QUEUES = {
            new QueueSpec("pathayam.notification.ride.matched", "pathayam.ride.matched"),
            new QueueSpec("pathayam.notification.ride.no_driver_found", "pathayam.ride.no_driver_found"),
            new QueueSpec("pathayam.notification.ride.cancelled", "pathayam.ride.cancelled"),
            new QueueSpec("pathayam.notification.trip.status.changed", "pathayam.trip.status.changed"),
            new QueueSpec("pathayam.notification.payment.settled", "pathayam.payment.settled"),
            new QueueSpec("pathayam.notification.notification.requested", "pathayam.notification.requested"),
    };

    @Bean
    public TopicExchange pathayamEventsExchange() {
        return new TopicExchange(EXCHANGE, true, false);
    }

    @Bean
    public TopicExchange pathayamDlx() {
        return new TopicExchange(DLX, true, false);
    }

    @Bean
    public Queue notificationDlqRideMatched() {
        return dlq("pathayam.notification.ride.matched");
    }

    @Bean
    public Queue notificationDlqNoDriverFound() {
        return dlq("pathayam.notification.ride.no_driver_found");
    }

    @Bean
    public Queue notificationDlqRideCancelled() {
        return dlq("pathayam.notification.ride.cancelled");
    }

    @Bean
    public Queue notificationDlqTripStatusChanged() {
        return dlq("pathayam.notification.trip.status.changed");
    }

    @Bean
    public Queue notificationDlqPaymentSettled() {
        return dlq("pathayam.notification.payment.settled");
    }

    @Bean
    public Queue notificationDlqNotificationRequested() {
        return dlq("pathayam.notification.notification.requested");
    }

    private static Queue dlq(String base) {
        return QueueBuilder.durable(base + ".dlq").build();
    }

    @Bean
    public Binding bindRideMatchedDlq(TopicExchange pathayamDlx, Queue notificationDlqRideMatched) {
        return BindingBuilder.bind(notificationDlqRideMatched).to(pathayamDlx).with("pathayam.ride.matched");
    }

    @Bean
    public Binding bindNoDriverFoundDlq(TopicExchange pathayamDlx, Queue notificationDlqNoDriverFound) {
        return BindingBuilder.bind(notificationDlqNoDriverFound).to(pathayamDlx).with("pathayam.ride.no_driver_found");
    }

    @Bean
    public Binding bindRideCancelledDlq(TopicExchange pathayamDlx, Queue notificationDlqRideCancelled) {
        return BindingBuilder.bind(notificationDlqRideCancelled).to(pathayamDlx).with("pathayam.ride.cancelled");
    }

    @Bean
    public Binding bindTripStatusChangedDlq(TopicExchange pathayamDlx, Queue notificationDlqTripStatusChanged) {
        return BindingBuilder.bind(notificationDlqTripStatusChanged).to(pathayamDlx).with("pathayam.trip.status.changed");
    }

    @Bean
    public Binding bindPaymentSettledDlq(TopicExchange pathayamDlx, Queue notificationDlqPaymentSettled) {
        return BindingBuilder.bind(notificationDlqPaymentSettled).to(pathayamDlx).with("pathayam.payment.settled");
    }

    @Bean
    public Binding bindNotificationRequestedDlq(TopicExchange pathayamDlx, Queue notificationDlqNotificationRequested) {
        return BindingBuilder.bind(notificationDlqNotificationRequested).to(pathayamDlx).with("pathayam.notification.requested");
    }

    @Bean
    public Queue notificationRideMatched() {
        return QueueBuilder.durable("pathayam.notification.ride.matched")
                .exclusive()
                .deadLetterExchange(DLX)
                .deadLetterRoutingKey("pathayam.notification.ride.matched")
                .build();
    }

    @Bean
    public Queue notificationRideNoDriverFound() {
        return QueueBuilder.durable("pathayam.notification.ride.no_driver_found")
                .exclusive()
                .deadLetterExchange(DLX)
                .deadLetterRoutingKey("pathayam.notification.ride.no_driver_found")
                .build();
    }

    @Bean
    public Queue notificationRideCancelled() {
        return QueueBuilder.durable("pathayam.notification.ride.cancelled")
                .exclusive()
                .deadLetterExchange(DLX)
                .deadLetterRoutingKey("pathayam.notification.ride.cancelled")
                .build();
    }

    @Bean
    public Queue notificationTripStatusChanged() {
        return QueueBuilder.durable("pathayam.notification.trip.status.changed")
                .exclusive()
                .deadLetterExchange(DLX)
                .deadLetterRoutingKey("pathayam.notification.trip.status.changed")
                .build();
    }

    @Bean
    public Queue notificationPaymentSettled() {
        return QueueBuilder.durable("pathayam.notification.payment.settled")
                .exclusive()
                .deadLetterExchange(DLX)
                .deadLetterRoutingKey("pathayam.notification.payment.settled")
                .build();
    }

    @Bean
    public Queue notificationNotificationRequested() {
        return QueueBuilder.durable("pathayam.notification.notification.requested")
                .exclusive()
                .deadLetterExchange(DLX)
                .deadLetterRoutingKey("pathayam.notification.notification.requested")
                .build();
    }

    @Bean
    public Binding bindRideMatched(Queue notificationRideMatched, TopicExchange pathayamEventsExchange) {
        return BindingBuilder.bind(notificationRideMatched).to(pathayamEventsExchange)
                .with("pathayam.ride.matched");
    }

    @Bean
    public Binding bindRideNoDriverFound(Queue notificationRideNoDriverFound, TopicExchange pathayamEventsExchange) {
        return BindingBuilder.bind(notificationRideNoDriverFound).to(pathayamEventsExchange)
                .with("pathayam.ride.no_driver_found");
    }

    @Bean
    public Binding bindRideCancelled(Queue notificationRideCancelled, TopicExchange pathayamEventsExchange) {
        return BindingBuilder.bind(notificationRideCancelled).to(pathayamEventsExchange)
                .with("pathayam.ride.cancelled");
    }

    @Bean
    public Binding bindTripStatusChanged(Queue notificationTripStatusChanged, TopicExchange pathayamEventsExchange) {
        return BindingBuilder.bind(notificationTripStatusChanged).to(pathayamEventsExchange)
                .with("pathayam.trip.status.changed");
    }

    @Bean
    public Binding bindPaymentSettled(Queue notificationPaymentSettled, TopicExchange pathayamEventsExchange) {
        return BindingBuilder.bind(notificationPaymentSettled).to(pathayamEventsExchange)
                .with("pathayam.payment.settled");
    }

    @Bean
    public Binding bindNotificationRequested(Queue notificationNotificationRequested, TopicExchange pathayamEventsExchange) {
        return BindingBuilder.bind(notificationNotificationRequested).to(pathayamEventsExchange)
                .with("pathayam.notification.requested");
    }
}
