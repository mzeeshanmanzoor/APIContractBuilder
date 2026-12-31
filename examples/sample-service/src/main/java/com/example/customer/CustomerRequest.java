package com.example.customer;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.*;
import java.util.List;

public record CustomerRequest(
        @NotBlank @Size(max = 100) String name,
        @NotBlank @Email String email,
        @JsonProperty("phone_number") String phone,
        @NotNull CustomerStatus status,
        List<String> tags
) {}
