package com.example.customer;

import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.annotation.Id;
import java.time.Instant;

@Document("customer_audits")
public class CustomerAuditDocument {
    @Id
    private String id;
    private Long customerId;
    private Instant createdAt;
}
