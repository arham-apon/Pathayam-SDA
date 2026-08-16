package com.pathayam.identity.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RefreshTokenFactoryTest {

    @Test
    void sha256IsDeterministicHex() {
        String a = RefreshTokenFactory.sha256("hello");
        String b = RefreshTokenFactory.sha256("hello");
        assertThat(a).isEqualTo(b);
        assertThat(a.matches("[0-9a-f]{64}")).isTrue();
    }

    @Test
    void differentInputsHashDifferently() {
        assertThat(RefreshTokenFactory.sha256("a")).isNotEqualTo(RefreshTokenFactory.sha256("b"));
    }
}
