package com.example.shop.cart;

public class CartItemNotFoundException extends RuntimeException {

    public CartItemNotFoundException(long id) {
        super("cart not found: " + id);
    }
}
