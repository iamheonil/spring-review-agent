package com.example.shop.product;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProductServiceImplTest {

    private final ProductMapper productMapper = mock(ProductMapper.class);
    private final ProductServiceImpl service = new ProductServiceImpl(productMapper);

    @Test
    void createStoresRequestValues() {
        service.create(new ProductRequest("code-1", "name-1", 1L, 1));

        ArgumentCaptor<Product> saved = ArgumentCaptor.forClass(Product.class);
        verify(productMapper).insert(saved.capture());
        assertThat(saved.getValue().getCode()).isEqualTo("code-1");
    }

    @Test
    void findByIdThrowsWhenMissing() {
        when(productMapper.findById(99)).thenReturn(null);
        assertThatThrownBy(() -> service.findById(99)).isInstanceOf(ProductNotFoundException.class);
    }

    @Test
    void findAllConvertsPageToOffset() {
        service.findAll(2, 20);
        verify(productMapper).findAll(20, 40);
    }
}
