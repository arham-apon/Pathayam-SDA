package com.pathayam.payment.domain;

import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class MockPaymentProvider implements PaymentProvider {

    @Value("${pathayam.payment.mock.failure-rate-percent:0}")
    int failure;

    @Value("${pathayam.payment.mock.latency-ms:50}")
    long latency;

    @Override
    public ProviderResult charge(UUID id, Money a) {
        try {
            Thread.sleep(latency);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        int bucket = Math.floorMod(id.hashCode(), 100);
        if (bucket < failure) {
            return new ProviderResult(false, "MOCK-" + id.toString().substring(0, 8), "simulated failure");
        }
        return new ProviderResult(true, "MOCK-" + id.toString().substring(0, 8), null);
    }
}