package com.pathayam.rider.messaging.consumer;

import com.pathayam.rider.config.AmqpConfig;
import com.pathayam.rider.messaging.EventParser;
import com.pathayam.rider.messaging.payload.NoDriverFoundPayload;
import com.pathayam.rider.service.RiderEventConsumerService;
import com.rabbitmq.client.Channel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

import java.io.IOException;

@Component
public class NoDriverFoundConsumer {

    private static final Logger log = LoggerFactory.getLogger(NoDriverFoundConsumer.class);

    private final EventParser eventParser;
    private final RiderEventConsumerService consumerService;

    public NoDriverFoundConsumer(EventParser eventParser, RiderEventConsumerService consumerService) {
        this.eventParser = eventParser;
        this.consumerService = consumerService;
    }

    @RabbitListener(queues = AmqpConfig.Q_NO_DRIVER_FOUND, containerFactory = "pathayamRabbitListenerContainerFactory")
    public void onMessage(Message message, Channel channel, @Header(AmqpHeaders.DELIVERY_TAG) long tag)
            throws IOException {
        EventParser.ParsedEvent<NoDriverFoundPayload> event = eventParser.parse(message.getBody(),
                NoDriverFoundPayload.class);
        try {
            consumerService.applyNoDriverFound(event.eventId(), event.payload());
        } catch (DataIntegrityViolationException duplicate) {
            log.debug("Duplicate ride.no_driver_found eventId={} ignored", event.eventId());
        }
        channel.basicAck(tag, false);
    }
}
