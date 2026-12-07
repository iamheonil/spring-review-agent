package com.example.shop.product;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

public record ProductRequest(
        @NotBlank String code,
        @NotBlank String name,
        @Min(0) long price,
        @Min(0) int stock) {
}
