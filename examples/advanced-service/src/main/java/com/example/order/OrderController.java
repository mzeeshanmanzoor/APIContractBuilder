package com.example.order;

import java.util.List;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.security.access.prepost.PreAuthorize;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.*;
import io.swagger.v3.oas.annotations.media.*;
import io.swagger.v3.oas.annotations.security.*;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import jakarta.validation.Valid;

@SecurityScheme(name="bearerAuth", type=SecuritySchemeType.HTTP, scheme="bearer", bearerFormat="JWT")
@SecurityScheme(name="orderOAuth", type=SecuritySchemeType.OAUTH2,
    flows=@OAuthFlows(authorizationCode=@OAuthFlow(
        authorizationUrl="https://example.test/authorize", tokenUrl="https://example.test/token",
        scopes=@OAuthScope(name="orders:read", description="Read orders"))))
@SecurityRequirement(name="bearerAuth")
@RestController
@RequestMapping("/api/orders")
public class OrderController {
    @GetMapping("/{id}")
    @PreAuthorize("hasRole('ORDER_READER')")
    @Operation(summary="Find an order")
    public ResponseEntity<Envelope<OrderDto>> find(@PathVariable Long id) {
        if(id < 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        if(id == 0) return ResponseEntity.notFound().build();
        if(id == 2) throw new OrderConflictException();
        if(id == 3) throw new OrderDeniedException();
        return ResponseEntity.ok(new Envelope<>(new OrderDto(id,"ORD-1","example"),List.of()));
    }

    @PostMapping
    @ApiResponses({
        @ApiResponse(responseCode="201", description="Order created", content=@Content(
            mediaType="application/json", schema=@Schema(implementation=OrderDto.class))),
        @ApiResponse(responseCode="400", description="Invalid request", content=@Content())
    })
    public ResponseEntity<OrderDto> create(@Valid @RequestBody OrderRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(new OrderDto(1L,request.reference(),request.customerEmail()));
    }

    @GetMapping
    @SecurityRequirement(name="orderOAuth", scopes="orders:read")
    public Envelope<List<OrderDto>> list() {
        return new Envelope<>(List.of(),List.of());
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('orders:delete')")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/health")
    @SecurityRequirements
    public String health() { return "ok"; }
}
