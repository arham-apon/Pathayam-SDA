package com.pathayam.payment.infra;

import com.pathayam.payment.service.PaymentService;
import com.rabbitmq.client.Channel;
import java.nio.charset.StandardCharsets;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

@Component
public class PaymentListener {

    final PaymentService s;

    public PaymentListener(PaymentService s) {
        this.s = s;
    }

    @RabbitListener(queues = "pathayam.payment.trip.status.changed")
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