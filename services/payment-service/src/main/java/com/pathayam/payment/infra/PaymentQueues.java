package com.pathayam.payment.infra;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class PaymentQueues {

    @Bean
    Queue q() {
        return QueueBuilder.durable("pathayam.payment.trip.status.changed")
                .deadLetterExchange(RabbitConfig.DLX)
                .build();
    }

    @Bean
    Binding b(Queue q, TopicExchange events) {
        return BindingBuilder.bind(q).to(events).with("pathayam.trip.status.changed");
    }
}