package com.example.shop.coupon;

public record CouponResponse(Long id, String code, int percent, long maxDiscount) {

    public static CouponResponse from(Coupon c) {
        return new CouponResponse(c.getId(), c.getCode(), c.getPercent(), c.getMaxDiscount());
    }
}
