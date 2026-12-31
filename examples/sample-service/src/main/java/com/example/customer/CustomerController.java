package com.example.customer;

import java.util.List;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/customers")
public class CustomerController {
    @GetMapping
    public List<CustomerResponse> list(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String name) {
        throw new UnsupportedOperationException("Source-scanning example only");
    }

    @GetMapping("/{id}")
    public CustomerResponse get(@PathVariable Long id) {
        throw new UnsupportedOperationException("Source-scanning example only");
    }

    @PostMapping(consumes = "application/json", produces = "application/json")
    @ResponseStatus(HttpStatus.CREATED)
    public CustomerResponse create(@Valid @RequestBody CustomerRequest request) {
        throw new UnsupportedOperationException("Source-scanning example only");
    }

    @PutMapping("/{id}")
    public ResponseEntity<CustomerResponse> update(
            @PathVariable("id") Long customerId,
            @RequestHeader(value = "X-Request-Id", required = false) String requestId,
            @Valid @RequestBody CustomerRequest request) {
        throw new UnsupportedOperationException("Source-scanning example only");
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id) {
        throw new UnsupportedOperationException("Source-scanning example only");
    }
}
