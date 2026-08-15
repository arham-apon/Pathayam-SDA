package com.pathayam.matching.infra;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class MatchingQueues {

    @Bean
    Queue q1() {
        return q("pathayam.matching.ride.requested");
    }

    @Bean
    Queue q2() {
        return q("pathayam.matching.ride.cancelled");
    }

    @Bean
    Queue q3() {
        return q("pathayam.matching.driver.availability.changed");
    }

    @Bean
    Queue q4() {
        return q("pathayam.matching.driver.location.updated");
    }

    Queue q(String n) {
        return QueueBuilder.durable(n).deadLetterExchange(RabbitConfig.DLX).build();
    }

    @Bean
    Binding b1(Queue q1, TopicExchange events) {
        return BindingBuilder.bind(q1).to(events).with("pathayam.ride.requested");
    }

    @Bean
    Binding b2(Queue q2, TopicExchange events) {
        return BindingBuilder.bind(q2).to(events).with("pathayam.ride.cancelled");
    }

    @Bean
    Binding b3(Queue q3, TopicExchange events) {
        return BindingBuilder.bind(q3).to(events).with("pathayam.driver.availability.changed");
    }

    @Bean
    Binding b4(Queue q4, TopicExchange events) {
        return BindingBuilder.bind(q4).to(events).with("pathayam.driver.location.updated");
    }
}
