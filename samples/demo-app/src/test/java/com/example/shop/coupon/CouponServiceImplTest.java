package com.example.shop.coupon;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CouponServiceImplTest {

    private final CouponMapper couponMapper = mock(CouponMapper.class);
    private final CouponServiceImpl service = new CouponServiceImpl(couponMapper);

    @Test
    void createStoresRequestValues() {
        service.create(new CouponRequest("code-1", 1, 1L));

        ArgumentCaptor<Coupon> saved = ArgumentCaptor.forClass(Coupon.class);
        verify(couponMapper).insert(saved.capture());
        assertThat(saved.getValue().getCode()).isEqualTo("code-1");
    }

    @Test
    void findByIdThrowsWhenMissing() {
        when(couponMapper.findById(99)).thenReturn(null);
        assertThatThrownBy(() -> service.findById(99)).isInstanceOf(CouponNotFoundException.class);
    }

    @Test
    void findAllConvertsPageToOffset() {
        service.findAll(2, 20);
        verify(couponMapper).findAll(20, 40);
    }
}
