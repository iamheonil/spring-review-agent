package com.example.shop.coupon;

public class CouponNotFoundException extends RuntimeException {

    public CouponNotFoundException(long id) {
        super("coupon not found: " + id);
    }
}
