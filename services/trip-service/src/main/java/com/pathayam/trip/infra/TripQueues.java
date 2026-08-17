package com.pathayam.trip.infra;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class TripQueues {

    @Bean
    Queue matched() {
        return q("pathayam.trip.ride.matched");
    }

    @Bean
    Queue cancel() {
        return q("pathayam.trip.ride.cancelled");
    }

    @Bean
    Queue payment() {
        return q("pathayam.trip.payment.settled");
    }

    Queue q(String n) {
        return QueueBuilder.durable(n).deadLetterExchange(RabbitConfig.DLX).build();
    }

    @Bean
    Binding bm(Queue matched, TopicExchange e) {
        return BindingBuilder.bind(matched).to(e).with("pathayam.ride.matched");
    }

    @Bean
    Binding bc(Queue cancel, TopicExchange e) {
        return BindingBuilder.bind(cancel).to(e).with("pathayam.ride.cancelled");
    }

    @Bean
    Binding bp(Queue payment, TopicExchange e) {
        return BindingBuilder.bind(payment).to(e).with("pathayam.payment.settled");
    }
}
