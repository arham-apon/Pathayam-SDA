package com.pathayam.notification.amqp;

import com.fasterxml.jackson.core.JacksonException;
import com.fasterxml.jackson.databind.JsonMappingException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.config.RetryInterceptorBuilder;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.retry.MessageKeyGenerator;
import org.springframework.amqp.rabbit.retry.MessageRecoverer;
import org.springframework.amqp.rabbit.retry.RepublishMessageRecoverer;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.amqp.support.converter.SimpleMessageConverter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.retry.backoff.ExponentialBackOffPolicy;
import org.springframework.retry.interceptor.StatefulRetryOperationsInterceptor;
import org.springframework.retry.policy.SimpleRetryPolicy;
import org.springframework.retry.support.RetryTemplate;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * Builds the consumer container factory with a <b>stateful</b> retry interceptor (exponential
 * backoff 1 s, 2 s, 4 s; max 3 attempts) and a recoverer that republishes exhausted messages to
 * the dead-letter exchange. Deserialization failures (JsonParseException/JsonMappingException) and
 * IllegalArgumentException are non-retryable and are routed straight to the DLQ without consuming
 * retry slots.
 */
@Configuration
public class RabbitContainerConfig {

    @Bean
    public MessageConverter messageConverter() {
        return new SimpleMessageConverter();
    }

    /**
     * Stateful retry keys a message by its publisher-supplied {@code messageId} when present,
     * otherwise by the raw body bytes (stable across redelivery since the body is unchanged).
     * This keeps a single logical message's retry budget across RabbitMQ redeliveries.
     */
    @Bean
    public MessageKeyGenerator messageKeyGenerator() {
        return message -> {
            String messageId = message.getMessageProperties().getMessageId();
            if (messageId != null && !messageId.isBlank()) {
                return messageId;
            }
            byte[] body = message.getBody();
            StringBuilder key = new StringBuilder(body.length * 2);
            for (byte b : body) {
                key.append(Character.forDigit((b >> 4) & 0xF, 16))
                        .append(Character.forDigit(b & 0xF, 16));
            }
            return key.toString();
        };
    }

    @Bean
    public MessageRecoverer messageRecoverer(RabbitTemplate rabbitTemplate,
                                             @Value("${pathayam.events.dlx:pathayam.events.dlx}") String dlx) {
        return new RepublishMessageRecoverer(rabbitTemplate, dlx, "");
    }

    @Bean
    public StatefulRetryOperationsInterceptor retryInterceptor(
            MessageKeyGenerator messageKeyGenerator, MessageRecoverer messageRecoverer,
            @Value("${spring.rabbitmq.listener.simple.retry.initial-interval:1000ms}") Duration initialInterval,
            @Value("${spring.rabbitmq.listener.simple.retry.multiplier:2.0}") double multiplier,
            @Value("${spring.rabbitmq.listener.simple.retry.max-attempts:3}") int maxAttempts) {
        Map<Class<? extends Throwable>, Boolean> retryable = new HashMap<>();
        retryable.put(JacksonException.class, false);
        retryable.put(JsonMappingException.class, false);
        retryable.put(IllegalArgumentException.class, false);

        SimpleRetryPolicy policy = new SimpleRetryPolicy(maxAttempts, retryable, true, true);

        ExponentialBackOffPolicy backOff = new ExponentialBackOffPolicy();
        backOff.setInitialInterval(initialInterval.toMillis());
        backOff.setMultiplier(multiplier);

        RetryTemplate retryTemplate = new RetryTemplate();
        retryTemplate.setRetryPolicy(policy);
        retryTemplate.setBackOffPolicy(backOff);

        return RetryInterceptorBuilder.stateful()
                .retryOperations(retryTemplate)
                .recoverer(messageRecoverer)
                .messageKeyGenerator(messageKeyGenerator)
                .build();
    }

    @Bean
    public SimpleRabbitListenerContainerFactory rabbitListenerContainerFactory(
            ConnectionFactory connectionFactory, StatefulRetryOperationsInterceptor retryInterceptor,
            @Value("${pathayam.events.auto-startup:true}") boolean autoStartup) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connectionFactory);
        factory.setAcknowledgeMode(org.springframework.amqp.core.AcknowledgeMode.MANUAL);
        factory.setAdviceChain(retryInterceptor);
        factory.setAutoStartup(autoStartup);
        return factory;
    }
}
