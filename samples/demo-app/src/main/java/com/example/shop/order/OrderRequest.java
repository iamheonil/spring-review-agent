package com.example.shop.order;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

public record OrderRequest(
        @NotBlank String productCode,
        @Min(1) int quantity,
        @Min(0) long unitPrice,
        String memberGrade) {
}
