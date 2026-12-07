package com.example.shop.coupon;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

public record CouponRequest(
        @NotBlank String code,
        @Min(1) @Max(90) int percent,
        @Min(0) long maxDiscount) {
}
