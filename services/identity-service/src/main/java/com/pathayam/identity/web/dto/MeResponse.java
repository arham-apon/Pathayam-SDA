package com.pathayam.identity.web.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record MeResponse(
        @JsonProperty("userId") String userId,
        @JsonProperty("email") String email,
        @JsonProperty("fullName") String fullName,
        @JsonProperty("phone") String phone,
        @JsonProperty("roles") List<String> roles,
        @JsonProperty("status") String status,
        @JsonProperty("createdAt") String createdAt) {
}
