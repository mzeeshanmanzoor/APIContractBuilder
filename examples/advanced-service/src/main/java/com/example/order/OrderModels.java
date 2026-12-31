package com.example.order;

import java.util.List;
import java.math.BigDecimal;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.*;

record Envelope<T>(@NotNull T data,List<String> warnings) {}
record OrderDto(@JsonProperty(access=JsonProperty.Access.READ_ONLY) Long id,
                @NotBlank String reference,
                @JsonProperty(access=JsonProperty.Access.WRITE_ONLY) String privateNote) {}
record OrderRequest(@NotBlank @Size(max=30) String reference,
                    @NotBlank @Email String customerEmail,
                    @DecimalMin(value="0.01") BigDecimal amount,
                    List<@NotBlank String> tags) {}
record Problem(String message) {}
