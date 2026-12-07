package com.example.shop.review;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReviewServiceImpl implements ReviewService {

    private static final Logger log = LoggerFactory.getLogger(ReviewServiceImpl.class);

    private final ReviewMapper reviewMapper;

    public ReviewServiceImpl(ReviewMapper reviewMapper) {
        this.reviewMapper = reviewMapper;
    }

    @Override
    @Transactional
    public Review create(ReviewRequest request) {
        Review review = new Review();
        review.setProductCode(request.productCode());
        review.setRating(request.rating());
        review.setContent(request.content());
        reviewMapper.insert(review);
        log.info("review created id={}", review.getId());
        return review;
    }

    @Override
    @Transactional(readOnly = true)
    public Review findById(long id) {
        Review review = reviewMapper.findById(id);
        if (review == null) {
            throw new ReviewNotFoundException(id);
        }
        return review;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Review> findAll(int page, int size) {
        return reviewMapper.findAll(size, page * size);
    }
}
