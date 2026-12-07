package com.example.shop.coupon;

import java.util.List;

public interface CouponService {

    Coupon create(CouponRequest request);

    Coupon findById(long id);

    List<Coupon> findAll(int page, int size);
}
