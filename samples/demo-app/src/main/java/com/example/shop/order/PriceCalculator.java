package com.example.shop.order;

import org.springframework.stereotype.Component;

/** 회원 등급별 할인을 적용한 주문 금액. */
@Component
public class PriceCalculator {

    public long total(int quantity, long unitPrice, String memberGrade) {
        long base = quantity * unitPrice;
        return base - discount(base, memberGrade);
    }

    long discount(long base, String memberGrade) {
        if ("VIP".equals(memberGrade)) {
            return base * 10 / 100;
        }
        if ("GOLD".equals(memberGrade)) {
            return base * 5 / 100;
        }
        return 0;
    }
}
