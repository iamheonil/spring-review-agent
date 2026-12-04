package com.example.shop.order;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OrderServiceImplTest {

    private final OrderMapper orderMapper = mock(OrderMapper.class);
    private final OrderServiceImpl service = new OrderServiceImpl(orderMapper, new PriceCalculator());

    @Test
    void createStoresDiscountedTotal() {
        service.create(new OrderRequest("P-1", 2, 10_000, "VIP"));

        ArgumentCaptor<Order> saved = ArgumentCaptor.forClass(Order.class);
        verify(orderMapper).insert(saved.capture());
        assertThat(saved.getValue().getTotalPrice()).isEqualTo(18_000);
    }

    @Test
    void findByIdThrowsWhenMissing() {
        when(orderMapper.findById(99)).thenReturn(null);
        assertThatThrownBy(() -> service.findById(99)).isInstanceOf(OrderNotFoundException.class);
    }

    @Test
    void findAllConvertsPageToOffset() {
        service.findAll(2, 20);
        verify(orderMapper).findAll(20, 40);
    }
}
