package com.pathayam.driver.web;

import com.pathayam.driver.config.JacksonConfig;
import com.pathayam.driver.config.SecurityConfig;
import com.pathayam.driver.security.AuthContext;
import com.pathayam.driver.security.RestAccessDeniedHandler;
import com.pathayam.driver.security.RestAuthenticationEntryPoint;
import com.pathayam.driver.service.LocationIngestService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(LocationController.class)
@Import({SecurityConfig.class, GlobalExceptionHandler.class, RestAuthenticationEntryPoint.class,
        RestAccessDeniedHandler.class, CorrelationIdFilter.class, AuthContext.class, JacksonConfig.class})
@TestPropertySource(properties = "pathayam.security.mode=dev")
class LocationControllerTest {

    @Autowired
    private MockMvc mockMvc;
    @MockBean
    private LocationIngestService locationIngestService;

    private static final String DRIVER_ID = "22222222-2222-4222-8222-222222222222";

    @Test
    void speedOutOfRangeIsBadRequest() throws Exception {
        // edge case B38
        String body = """
                {"latitude":23.780636,"longitude":90.419325,"headingDegrees":100.0,"speedKph":-5,
                 "recordedAt":"2026-08-14T10:15:30.123Z"}
                """;
        mockMvc.perform(post("/drivers/me/location")
                        .header("X-User-Id", DRIVER_ID)
                        .header("X-User-Roles", "DRIVER")
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
    }

    @Test
    void headingOutOfRangeIsBadRequest() throws Exception {
        // edge case B38
        String body = """
                {"latitude":23.780636,"longitude":90.419325,"headingDegrees":400.0,"speedKph":30,
                 "recordedAt":"2026-08-14T10:15:30.123Z"}
                """;
        mockMvc.perform(post("/drivers/me/location")
                        .header("X-User-Id", DRIVER_ID)
                        .header("X-User-Roles", "DRIVER")
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isBadRequest());
    }

    @Test
    void validPingReturnsNoContent() throws Exception {
        String body = """
                {"latitude":23.780636,"longitude":90.419325,"headingDegrees":100.0,"speedKph":30,
                 "recordedAt":"2026-08-14T10:15:30.123Z"}
                """;
        mockMvc.perform(post("/drivers/me/location")
                        .header("X-User-Id", DRIVER_ID)
                        .header("X-User-Roles", "DRIVER")
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isNoContent());
    }
}
