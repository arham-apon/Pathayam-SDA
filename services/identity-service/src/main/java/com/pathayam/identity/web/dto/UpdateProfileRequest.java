package com.pathayam.identity.web.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public class UpdateProfileRequest {

    @jakarta.validation.constraints.Size(min = 2, max = 120)
    private String fullName;

    @Pattern(regexp = "^\\+?[1-9]\\d{7,14}$", message = "phone must be E.164")
    private String phone;

    public String getFullName() {
        return fullName;
    }

    public void setFullName(String fullName) {
        this.fullName = fullName;
    }

    public String getPhone() {
        return phone;
    }

    public void setPhone(String phone) {
        this.phone = phone;
    }
}
