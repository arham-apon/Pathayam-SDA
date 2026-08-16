package com.pathayam.identity.security;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class EmailNormalizerTest {

    @Test
    void trimsAndLowercases() {
        assertThat(EmailNormalizer.normalize("  Rider@Example.com ")).isEqualTo("rider@example.com");
    }

    @Test
    void preservesCaseOfDomainOutsideRootLocale() {
        assertThat(EmailNormalizer.normalize("ALLCAPS@EXAMPLE.COM")).isEqualTo("allcaps@example.com");
    }

    @Test
    void isIdempotent() {
        String once = EmailNormalizer.normalize("  FoO@Bar.COM  ");
        assertThat(EmailNormalizer.normalize(once)).isEqualTo(once);
    }
}
