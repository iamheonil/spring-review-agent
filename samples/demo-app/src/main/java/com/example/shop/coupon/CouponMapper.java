package com.example.shop.coupon;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface CouponMapper {

    void insert(Coupon coupon);

    Coupon findById(@Param("id") long id);

    List<Coupon> findAll(@Param("limit") int limit, @Param("offset") int offset);
}
