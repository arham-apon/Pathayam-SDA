package com.pathayam.rider.config;

import com.fasterxml.jackson.core.JsonParseException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pathayam.rider.messaging.RoutingKeys;
import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.config.RetryInterceptorBuilder;
import org.springframework.amqp.rabbit.retry.RejectAndDontRequeueRecoverer;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.retry.backoff.ExponentialBackOffPolicy;
import org.springframework.retry.interceptor.RetryOperationsInterceptor;
import org.springframework.retry.policy.SimpleRetryPolicy;
import org.springframework.retry.support.RetryTemplate;

import java.util.HashMap;
import java.util.Map;

/**
 * Declares the shared pathayam.events topic exchange, this service's own
 * durable queues (never shared with another consumer service), their DLQ
 * bindings on pathayam.events.dlx, and a listener container factory wired
 * for manual acknowledgement with a retry policy that treats malformed
 * messages as non-retryable (edge case: DLT test).
 */
@Configuration
public class AmqpConfig {

    public static final String Q_RIDE_MATCHED = "pathayam.rider.ride.matched";
    public static final String Q_NO_DRIVER_FOUND = "pathayam.rider.ride.no_driver_found";
    public static final String Q_TRIP_STATUS_CHANGED = "pathayam.rider.trip.status.changed";
    public static final String Q_TRIP_RATED = "pathayam.rider.trip.rated";
    public static final String Q_PAYMENT_SETTLED = "pathayam.rider.payment.settled";

    @Bean
    public TopicExchange eventsExchange() {
        return ExchangeBuilder.topicExchange(RoutingKeys.EXCHANGE).durable(true).build();
    }

    @Bean
    public TopicExchange deadLetterExchange() {
        return ExchangeBuilder.topicExchange(RoutingKeys.DEAD_LETTER_EXCHANGE).durable(true).build();
    }

    @Bean
    public Queue rideMatchedQueue() {
        return queueWithDlq(Q_RIDE_MATCHED);
    }

    @Bean
    public Queue rideMatchedDlq() {
        return dlq(Q_RIDE_MATCHED);
    }

    @Bean
    public Binding rideMatchedBinding() {
        return BindingBuilder.bind(rideMatchedQueue()).to(eventsExchange()).with(RoutingKeys.RIDE_MATCHED);
    }

    @Bean
    public Binding rideMatchedDlqBinding() {
        return BindingBuilder.bind(rideMatchedDlq()).to(deadLetterExchange()).with(Q_RIDE_MATCHED + ".dlq");
    }

    @Bean
    public Queue noDriverFoundQueue() {
        return queueWithDlq(Q_NO_DRIVER_FOUND);
    }

    @Bean
    public Queue noDriverFoundDlq() {
        return dlq(Q_NO_DRIVER_FOUND);
    }

    @Bean
    public Binding noDriverFoundBinding() {
        return BindingBuilder.bind(noDriverFoundQueue()).to(eventsExchange()).with(RoutingKeys.RIDE_NO_DRIVER_FOUND);
    }

    @Bean
    public Binding noDriverFoundDlqBinding() {
        return BindingBuilder.bind(noDriverFoundDlq()).to(deadLetterExchange()).with(Q_NO_DRIVER_FOUND + ".dlq");
    }

    @Bean
    public Queue tripStatusChangedQueue() {
        return queueWithDlq(Q_TRIP_STATUS_CHANGED);
    }

    @Bean
    public Queue tripStatusChangedDlq() {
        return dlq(Q_TRIP_STATUS_CHANGED);
    }

    @Bean
    public Binding tripStatusChangedBinding() {
        return BindingBuilder.bind(tripStatusChangedQueue()).to(eventsExchange()).with(RoutingKeys.TRIP_STATUS_CHANGED);
    }

    @Bean
    public Binding tripStatusChangedDlqBinding() {
        return BindingBuilder.bind(tripStatusChangedDlq()).to(deadLetterExchange()).with(Q_TRIP_STATUS_CHANGED + ".dlq");
    }

    @Bean
    public Queue tripRatedQueue() {
        return queueWithDlq(Q_TRIP_RATED);
    }

    @Bean
    public Queue tripRatedDlq() {
        return dlq(Q_TRIP_RATED);
    }

    @Bean
    public Binding tripRatedBinding() {
        return BindingBuilder.bind(tripRatedQueue()).to(eventsExchange()).with(RoutingKeys.TRIP_RATED);
    }

    @Bean
    public Binding tripRatedDlqBinding() {
        return BindingBuilder.bind(tripRatedDlq()).to(deadLetterExchange()).with(Q_TRIP_RATED + ".dlq");
    }

    @Bean
    public Queue paymentSettledQueue() {
        return queueWithDlq(Q_PAYMENT_SETTLED);
    }

    @Bean
    public Queue paymentSettledDlq() {
        return dlq(Q_PAYMENT_SETTLED);
    }

    @Bean
    public Binding paymentSettledBinding() {
        return BindingBuilder.bind(paymentSettledQueue()).to(eventsExchange()).with(RoutingKeys.PAYMENT_SETTLED);
    }

    @Bean
    public Binding paymentSettledDlqBinding() {
        return BindingBuilder.bind(paymentSettledDlq()).to(deadLetterExchange()).with(Q_PAYMENT_SETTLED + ".dlq");
    }

    @Bean
    public MessageConverter jsonMessageConverter(ObjectMapper objectMapper) {
        return new Jackson2JsonMessageConverter(objectMapper);
    }

    @Bean(name = "pathayamRabbitListenerContainerFactory")
    public SimpleRabbitListenerContainerFactory pathayamRabbitListenerContainerFactory(
            ConnectionFactory connectionFactory) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setAcknowledgeMode(AcknowledgeMode.MANUAL);
        factory.setAdviceChain(retryInterceptor());
        return factory;
    }

    private RetryOperationsInterceptor retryInterceptor() {
        Map<Class<? extends Throwable>, Boolean> retryable = new HashMap<>();
        retryable.put(JsonParseException.class, false);
        retryable.put(IllegalArgumentException.class, false);
        SimpleRetryPolicy retryPolicy = new SimpleRetryPolicy(3, retryable, true);

        ExponentialBackOffPolicy backOff = new ExponentialBackOffPolicy();
        backOff.setInitialInterval(1000L);
        backOff.setMultiplier(2.0);

        RetryTemplate retryTemplate = new RetryTemplate();
        retryTemplate.setRetryPolicy(retryPolicy);
        retryTemplate.setBackOffPolicy(backOff);

        return RetryInterceptorBuilder.stateless()
                .retryOperations(retryTemplate)
                .recoverer(new RejectAndDontRequeueRecoverer())
                .build();
    }

    private Queue queueWithDlq(String name) {
        return QueueBuilder.durable(name)
                .withArgument("x-dead-letter-exchange", RoutingKeys.DEAD_LETTER_EXCHANGE)
                .withArgument("x-dead-letter-routing-key", name + ".dlq")
                .build();
    }

    private Queue dlq(String name) {
        return QueueBuilder.durable(name + ".dlq").build();
    }
}
