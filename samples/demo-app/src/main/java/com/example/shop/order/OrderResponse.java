package com.example.shop.order;

public record OrderResponse(Long id, String productCode, int quantity, long totalPrice) {

    public static OrderResponse from(Order order) {
        return new OrderResponse(order.getId(), order.getProductCode(), order.getQuantity(), order.getTotalPrice());
    }
}
