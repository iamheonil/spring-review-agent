package com.example.shop.order;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface OrderMapper {

    void insert(Order order);

    Order findById(@Param("id") long id);

    List<Order> findAll(@Param("limit") int limit, @Param("offset") int offset);
}
