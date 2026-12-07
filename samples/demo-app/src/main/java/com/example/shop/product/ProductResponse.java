package com.example.shop.product;

public record ProductResponse(Long id, String code, String name, long price, int stock) {

    public static ProductResponse from(Product p) {
        return new ProductResponse(p.getId(), p.getCode(), p.getName(), p.getPrice(), p.getStock());
    }
}
