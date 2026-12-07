package com.example.shop.product;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface ProductMapper {

    void insert(Product product);

    Product findById(@Param("id") long id);

    List<Product> findAll(@Param("limit") int limit, @Param("offset") int offset);
}
