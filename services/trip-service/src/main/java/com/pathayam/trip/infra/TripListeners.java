package com.pathayam.trip.infra;

import com.pathayam.trip.service.TripService;
import com.rabbitmq.client.Channel;
import java.nio.charset.StandardCharsets;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

@Component
public class TripListeners {

    final TripService s;

    public TripListeners(TripService s) {
        this.s = s;
    }

    @RabbitListener(queues = {
            "pathayam.trip.ride.matched",
            "pathayam.trip.ride.cancelled",
            "pathayam.trip.payment.settled"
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
