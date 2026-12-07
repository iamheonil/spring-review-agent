package com.example.shop.review;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface ReviewMapper {

    void insert(Review review);

    Review findById(@Param("id") long id);

    List<Review> findAll(@Param("limit") int limit, @Param("offset") int offset);
}
