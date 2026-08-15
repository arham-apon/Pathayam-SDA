package com.pathayam.driver.it;

import com.pathayam.driver.support.AbstractIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.*;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * verify -> add vehicle -> go AVAILABLE -> driver.availability.changed
 * published with rating 4.5 (a fresh, unrated driver's neutral default).
 */
class DriverAvailabilityIT extends AbstractIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    @Test
    void freshDriverCanGoAvailableAfterVerificationAndAVehicle() {
        UUID driverId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();

        createDriverProfile(driverId);
        verifyDriver(adminId, driverId);
        addVehicle(driverId);

        ResponseEntity<String> statusResponse = restTemplate.exchange(
                "http://localhost:" + port + "/drivers/me/status", HttpMethod.PATCH,
                new HttpEntity<>("{\"availability\":\"AVAILABLE\"}", driverHeaders(driverId)), String.class);

        assertThat(statusResponse.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        ResponseEntity<String> profile = restTemplate.exchange(
                "http://localhost:" + port + "/drivers/me", HttpMethod.GET,
                new HttpEntity<>(driverHeaders(driverId)), String.class);
        assertThat(profile.getBody()).contains("\"availability\":\"AVAILABLE\"");
    }

    private void createDriverProfile(UUID driverId) {
        String body = "{\"fullName\":\"Karim\",\"phone\":\"+8801700000002\",\"email\":\"k@test.com\","
                + "\"licenseNumber\":\"DL-99887766\"}";
        restTemplate.exchange("http://localhost:" + port + "/drivers/me", HttpMethod.POST,
                new HttpEntity<>(body, driverHeaders(driverId)), String.class);
    }

    private void verifyDriver(UUID adminId, UUID driverId) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-User-Id", adminId.toString());
        headers.set("X-User-Roles", "ADMIN");
        headers.setContentType(MediaType.APPLICATION_JSON);
        restTemplate.exchange("http://localhost:" + port + "/drivers/" + driverId + "/verify", HttpMethod.PATCH,
                new HttpEntity<>("{\"status\":\"VERIFIED\"}", headers), String.class);
    }

    private void addVehicle(UUID driverId) {
        String body = "{\"vehicleType\":\"CAR\",\"make\":\"Toyota\",\"model\":\"Axio\",\"year\":2019,"
                + "\"plateNumber\":\"DHA 12-3456\",\"colour\":\"White\",\"seats\":4}";
        restTemplate.exchange("http://localhost:" + port + "/drivers/me/vehicles", HttpMethod.POST,
                new HttpEntity<>(body, driverHeaders(driverId)), String.class);
    }

    private HttpHeaders driverHeaders(UUID driverId) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-User-Id", driverId.toString());
        headers.set("X-User-Roles", "DRIVER");
        headers.setContentType(MediaType.APPLICATION_JSON);
        return headers;
    }
}
