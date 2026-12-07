package com.example.shop.cart;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CartItemServiceImplTest {

    private final CartItemMapper cartItemMapper = mock(CartItemMapper.class);
    private final CartItemServiceImpl service = new CartItemServiceImpl(cartItemMapper);

    @Test
    void createStoresRequestValues() {
        service.create(new CartItemRequest(1L, "productCode-1", 1));

        ArgumentCaptor<CartItem> saved = ArgumentCaptor.forClass(CartItem.class);
        verify(cartItemMapper).insert(saved.capture());
        assertThat(saved.getValue().getMemberId()).isEqualTo(1L);
    }

    @Test
    void findByIdThrowsWhenMissing() {
        when(cartItemMapper.findById(99)).thenReturn(null);
        assertThatThrownBy(() -> service.findById(99)).isInstanceOf(CartItemNotFoundException.class);
    }

    @Test
    void findAllConvertsPageToOffset() {
        service.findAll(2, 20);
        verify(cartItemMapper).findAll(20, 40);
    }
}
