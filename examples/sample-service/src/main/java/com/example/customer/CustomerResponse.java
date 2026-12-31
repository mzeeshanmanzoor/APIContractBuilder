package com.example.customer;

import java.time.Instant;

public record CustomerResponse(Long id, String name, String email,
                               CustomerStatus status, Instant lastUpdated) {}
