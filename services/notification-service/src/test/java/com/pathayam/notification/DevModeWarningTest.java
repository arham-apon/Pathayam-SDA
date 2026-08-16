package com.pathayam.notification;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Proves that in dev mode the SecurityConfig emits a startup WARN that JWT
 * validation is disabled (CONTRACTS.md §4.3). The warning is logged during Spring
 * context startup, so System.out is redirected in a static initializer (which runs
 * before the context is created) and a fresh context is forced via a marker property
 * so the WARN is re-emitted for this class.
 */
@SpringBootTest(properties = {
        "dev.warning.marker=notification-devmode-warning-test",
        "pathayam.events.auto-startup=false"
})
@ActiveProfiles("test")
@ContextConfiguration(initializers = NotificationTestInitializer.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DevModeWarningTest {

    private static final ByteArrayOutputStream CAPTURE = new ByteArrayOutputStream();

    static {
        System.setOut(new PrintStream(CAPTURE, true, StandardCharsets.UTF_8));
    }

    @Test
    void warnsThatJwtValidationIsDisabled() {
        assertThat(CAPTURE.toString(StandardCharsets.UTF_8))
                .contains("pathayam.security.mode=dev — JWT validation is DISABLED");
    }
}
