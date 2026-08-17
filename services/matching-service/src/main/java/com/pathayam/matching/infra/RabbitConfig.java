package com.pathayam.matching.infra;

import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.support.converter.SimpleMessageConverter;
import org.springframework.boot.autoconfigure.amqp.SimpleRabbitListenerContainerFactoryConfigurer;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitConfig {

    public static final String EX = "pathayam.events";
    public static final String DLX = "pathayam.events.dlx";

    @Bean
    TopicExchange events() {
        return new TopicExchange(EX, true, false);
    }

    @Bean
    TopicExchange dlx() {
        // Topic, matching rider, driver and notification. A dead-lettered message
        // keeps its original routing key, and whichever service declares the
        // exchange first wins — a type clash fails every other service's channel,
        // which is how three services lost every queue they own.
        return new TopicExchange(DLX, true, false);
    }

    @Bean
    MessageConverter converter() {
        return new Jackson2JsonMessageConverter();
    }

    @Bean
    RabbitTemplate rabbitTemplate(ConnectionFactory cf, MessageConverter mc) {
        RabbitTemplate t = new RabbitTemplate(cf);
        t.setMessageConverter(mc);
        t.setMandatory(true);
        return t;
    }

    /**
     * The listeners in this service read the raw body and parse it themselves. Left on
     * the Jackson converter, the adapter honours the producer's __TypeId__ header and
     * tries to load a class that exists only in the producing service —
     * ClassNotFoundException: com.pathayam.rider.messaging.EventEnvelope, and every
     * ride.requested piled up unconsumed.
     */
    @Bean
    SimpleRabbitListenerContainerFactory rabbitListenerContainerFactory(
            ConnectionFactory cf, SimpleRabbitListenerContainerFactoryConfigurer configurer) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        configurer.configure(factory, cf);
        factory.setMessageConverter(new SimpleMessageConverter());
        return factory;
    }
}
