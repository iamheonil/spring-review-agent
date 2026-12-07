package com.example.shop.cart;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

public record CartItemRequest(
        @Min(1) long memberId,
        @NotBlank String productCode,
        @Min(1) int quantity) {
}
