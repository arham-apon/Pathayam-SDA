package com.pathayam.rider.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pathayam.rider.config.JacksonConfig;
import com.pathayam.rider.config.SecurityConfig;
import com.pathayam.rider.dto.RideRequestCreateResponse;
import com.pathayam.rider.security.AuthContext;
import com.pathayam.rider.security.RestAccessDeniedHandler;
import com.pathayam.rider.security.RestAuthenticationEntryPoint;
import com.pathayam.rider.service.RideRequestService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(RideRequestController.class)
@Import({SecurityConfig.class, GlobalExceptionHandler.class, RestAuthenticationEntryPoint.class,
        RestAccessDeniedHandler.class, CorrelationIdFilter.class, AuthContext.class, JacksonConfig.class})
@TestPropertySource(properties = "pathayam.security.mode=dev")
class RideRequestControllerTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @MockBean
    private RideRequestService rideRequestService;

    private static final String RIDER_ID = "11111111-1111-4111-8111-111111111111";

    @Test
    void missingUserIdHeaderIsUnauthenticated() throws Exception {
        mockMvc.perform(post("/riders/me/requests")
                        .contentType("application/json")
                        .content(validRequestJson()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("UNAUTHENTICATED"));
    }

    @Test
    void invalidUserIdHeaderIsUnauthenticated() throws Exception {
        mockMvc.perform(post("/riders/me/requests")
                        .header("X-User-Id", "not-a-uuid")
                        .header("X-User-Roles", "RIDER")
                        .contentType("application/json")
                        .content(validRequestJson()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void missingLatitudeIsBadRequestNotServerError() throws Exception {
        // edge case B6: latitude absent -> 400, not a NullPointerException
        String body = """
                {"pickupLongitude":90.419325,"pickupAddress":"Gulshan 1",
                 "dropoffLatitude":23.750890,"dropoffLongitude":90.393500,"dropoffAddress":"Dhanmondi 27",
                 "vehicleType":"CAR"}
                """;
        mockMvc.perform(post("/riders/me/requests")
                        .header("X-User-Id", RIDER_ID)
                        .header("X-User-Roles", "RIDER")
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
    }

    @Test
    void latitudeOutOfRangeIsBadRequest() throws Exception {
        // edge case B5: latitude = 91 -> 400 via bean validation, before it reaches the DB constraint
        String body = """
                {"pickupLatitude":91,"pickupLongitude":90.419325,"pickupAddress":"Gulshan 1",
                 "dropoffLatitude":23.750890,"dropoffLongitude":90.393500,"dropoffAddress":"Dhanmondi 27",
                 "vehicleType":"CAR"}
                """;
        mockMvc.perform(post("/riders/me/requests")
                        .header("X-User-Id", RIDER_ID)
                        .header("X-User-Roles", "RIDER")
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
    }

    @Test
    void validRequestIsCreated() throws Exception {
        when(rideRequestService.create(any(), any())).thenReturn(new RideRequestCreateResponse(
                UUID.randomUUID(), "PENDING", 6.482, new BigDecimal("224.60"), Instant.now()));

        mockMvc.perform(post("/riders/me/requests")
                        .header("X-User-Id", RIDER_ID)
                        .header("X-User-Roles", "RIDER")
                        .contentType("application/json")
                        .content(validRequestJson()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.estimatedFare").value("224.60"));
    }

    private String validRequestJson() {
        return """
                {"pickupLatitude":23.780636,"pickupLongitude":90.419325,"pickupAddress":"Gulshan 1",
                 "dropoffLatitude":23.750890,"dropoffLongitude":90.393500,"dropoffAddress":"Dhanmondi 27",
                 "vehicleType":"CAR"}
                """;
    }
}
