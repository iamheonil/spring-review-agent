package com.example.shop.review;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

public record ReviewRequest(
        @NotBlank String productCode,
        @Min(1) @Max(5) int rating,
        @NotBlank String content) {
}
