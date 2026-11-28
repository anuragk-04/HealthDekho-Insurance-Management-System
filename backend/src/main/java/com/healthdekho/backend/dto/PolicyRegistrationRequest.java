
package com.healthdekho.backend.dto;

import jakarta.validation.constraints.NotNull;

public record PolicyRegistrationRequest(

        @NotNull(message = "Product ID is required")
        Long productId

) {
}
