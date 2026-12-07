package com.example.shop.cart;

import java.util.List;

public interface CartItemService {

    CartItem create(CartItemRequest request);

    CartItem findById(long id);

    List<CartItem> findAll(int page, int size);
}
