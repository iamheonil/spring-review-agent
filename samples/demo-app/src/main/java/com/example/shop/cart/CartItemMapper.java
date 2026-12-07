package com.example.shop.cart;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface CartItemMapper {

    void insert(CartItem cartItem);

    CartItem findById(@Param("id") long id);

    List<CartItem> findAll(@Param("limit") int limit, @Param("offset") int offset);
}
