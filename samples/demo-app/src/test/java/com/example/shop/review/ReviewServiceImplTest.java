package com.example.shop.review;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReviewServiceImplTest {

    private final ReviewMapper reviewMapper = mock(ReviewMapper.class);
    private final ReviewServiceImpl service = new ReviewServiceImpl(reviewMapper);

    @Test
    void createStoresRequestValues() {
        service.create(new ReviewRequest("productCode-1", 1, "content-1"));

        ArgumentCaptor<Review> saved = ArgumentCaptor.forClass(Review.class);
        verify(reviewMapper).insert(saved.capture());
        assertThat(saved.getValue().getProductCode()).isEqualTo("productCode-1");
    }

    @Test
    void findByIdThrowsWhenMissing() {
        when(reviewMapper.findById(99)).thenReturn(null);
        assertThatThrownBy(() -> service.findById(99)).isInstanceOf(ReviewNotFoundException.class);
    }

    @Test
    void findAllConvertsPageToOffset() {
        service.findAll(2, 20);
        verify(reviewMapper).findAll(20, 40);
    }
}
