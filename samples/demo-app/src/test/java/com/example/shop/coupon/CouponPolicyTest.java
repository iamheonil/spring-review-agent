package com.example.shop.coupon;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CouponPolicyTest {

    private final CouponPolicy policy = new CouponPolicy();

    private static Coupon coupon(int percent, long max) {
        Coupon c = new Coupon();
        c.setPercent(percent);
        c.setMaxDiscount(max);
        return c;
    }

    @Test
    void discountIsPercentOfAmount() {
        assertThat(policy.discount(20_000, coupon(10, 5_000))).isEqualTo(2_000);
    }

    @Test
    void discountIsCappedByMax() {
        assertThat(policy.discount(100_000, coupon(10, 5_000))).isEqualTo(5_000);
    }
}
