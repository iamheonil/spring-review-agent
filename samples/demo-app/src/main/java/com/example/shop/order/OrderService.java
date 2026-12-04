package com.example.shop.order;

import java.util.List;

public interface OrderService {

    Order create(OrderRequest request);

    Order findById(long id);

    List<Order> findAll(int page, int size);
}
