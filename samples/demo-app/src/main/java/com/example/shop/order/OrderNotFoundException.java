package com.example.shop.order;

public class OrderNotFoundException extends RuntimeException {

    public OrderNotFoundException(long id) {
        super("order not found: " + id);
    }
}
