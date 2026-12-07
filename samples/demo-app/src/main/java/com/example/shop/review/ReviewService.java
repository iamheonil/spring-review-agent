package com.example.shop.review;

import java.util.List;

public interface ReviewService {

    Review create(ReviewRequest request);

    Review findById(long id);

    List<Review> findAll(int page, int size);
}
