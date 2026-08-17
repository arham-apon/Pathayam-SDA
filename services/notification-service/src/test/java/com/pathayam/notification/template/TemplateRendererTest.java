package com.pathayam.notification.template;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class TemplateRendererTest {

    @Test
    void substitutesPlaceholders() {
        assertThat(TemplateRenderer.render("Your {vehicleType} has been assigned. Estimated fare BDT {estimatedFare}.",
                Map.of("vehicleType", "CAR", "estimatedFare", "222.60")))
                .isEqualTo("Your CAR has been assigned. Estimated fare BDT 222.60.");
    }

    @Test
    void missingOptionalPlaceholderDoesNotThrow() {
        String out = TemplateRenderer.render("Fare BDT {fare}. Tap to rate your driver.",
                Map.of("fare", ""));
        assertThat(out).isEqualTo("Fare BDT . Tap to rate your driver.");
    }

    @Test
    void nullValueRendersEmpty() {
        assertThat(TemplateRenderer.render("Fare BDT {fare}.", Map.of("fare", "2"))).isEqualTo("Fare BDT 2.");
    }

    @Test
    void noPlaceholderReturnsTemplateUnchanged() {
        assertThat(TemplateRenderer.render("Enjoy your ride.", Map.of("fare", "2")))
                .isEqualTo("Enjoy your ride.");
    }

    @Test
    void nullTemplateReturnsNull() {
        assertThat(TemplateRenderer.render(null, Map.of())).isNull();
    }
}
