package com.example.shop.cart;

public record CartItemResponse(Long id, long memberId, String productCode, int quantity) {

    public static CartItemResponse from(CartItem c) {
        return new CartItemResponse(c.getId(), c.getMemberId(), c.getProductCode(), c.getQuantity());
    }
}
