package com.pathayam.matching.infra;

import com.pathayam.matching.service.MatchingService;
import com.rabbitmq.client.Channel;
import java.nio.charset.StandardCharsets;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

@Component
public class MatchingListeners {

    final MatchingService s;

    public MatchingListeners(MatchingService s) {
        this.s = s;
    }

    @RabbitListener(queues = {
            "pathayam.matching.ride.requested",
            "pathayam.matching.ride.cancelled",
            "pathayam.matching.driver.availability.changed",
            "pathayam.matching.driver.location.updated"
    })
    public void on(Message m, Channel c,
            @Header(AmqpHeaders.DELIVERY_TAG) long tag) throws Exception {
        try {
            s.event(new String(m.getBody(), StandardCharsets.UTF_8));
            c.basicAck(tag, false);
        } catch (Exception e) {
            c.basicNack(tag, false, false);
            throw e;
        }
    }
}
