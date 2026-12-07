package com.example.shop.coupon;

import org.springframework.stereotype.Component;

/** 쿠폰 할인 금액: 결제 금액의 percent% 이되 maxDiscount 를 넘지 않는다. */
@Component
public class CouponPolicy {

    public long discount(long amount, Coupon coupon) {
        long byPercent = amount * coupon.getPercent() / 100;
        return Math.min(byPercent, coupon.getMaxDiscount());
    }
}
