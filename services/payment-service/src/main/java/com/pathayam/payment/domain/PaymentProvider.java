package com.pathayam.payment.domain;

import java.util.UUID;

public interface PaymentProvider {

    ProviderResult charge(UUID paymentId, Money amount);

    record ProviderResult(boolean success, String providerRef, String reason) {}
}