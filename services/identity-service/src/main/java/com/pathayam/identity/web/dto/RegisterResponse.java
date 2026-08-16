package com.pathayam.identity.web.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;
import java.util.UUID;

public record RegisterResponse(
        @JsonProperty("userId") UUID userId,
        @JsonProperty("email") String email,
        @JsonProperty("roles") List<String> roles,
        @JsonProperty("createdAt") String createdAt) {
}
