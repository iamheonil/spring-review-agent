package com.example.shop.order;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PriceCalculatorTest {

    private final PriceCalculator calculator = new PriceCalculator();

    @Test
    void vipGetsTenPercentDiscount() {
        assertThat(calculator.total(2, 10_000, "VIP")).isEqualTo(18_000);
    }

    @Test
    void goldGetsFivePercentDiscount() {
        assertThat(calculator.total(2, 10_000, "GOLD")).isEqualTo(19_000);
    }

    @Test
    void normalMemberPaysFullPrice() {
        assertThat(calculator.total(3, 1_000, null)).isEqualTo(3_000);
    }
}
