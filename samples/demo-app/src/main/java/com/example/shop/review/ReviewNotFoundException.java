package com.example.shop.review;

public class ReviewNotFoundException extends RuntimeException {

    public ReviewNotFoundException(long id) {
        super("review not found: " + id);
    }
}
