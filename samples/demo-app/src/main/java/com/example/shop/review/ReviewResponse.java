package com.example.shop.review;

public record ReviewResponse(Long id, String productCode, int rating, String content) {

    public static ReviewResponse from(Review r) {
        return new ReviewResponse(r.getId(), r.getProductCode(), r.getRating(), r.getContent());
    }
}
