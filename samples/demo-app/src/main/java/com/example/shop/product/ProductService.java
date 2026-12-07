package com.example.shop.product;

import java.util.List;

public interface ProductService {

    Product create(ProductRequest request);

    Product findById(long id);

    List<Product> findAll(int page, int size);
}
