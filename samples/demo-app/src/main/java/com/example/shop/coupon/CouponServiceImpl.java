package com.example.shop.coupon;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CouponServiceImpl implements CouponService {

    private static final Logger log = LoggerFactory.getLogger(CouponServiceImpl.class);

    private final CouponMapper couponMapper;

    public CouponServiceImpl(CouponMapper couponMapper) {
        this.couponMapper = couponMapper;
    }

    @Override
    @Transactional
    public Coupon create(CouponRequest request) {
        Coupon coupon = new Coupon();
        coupon.setCode(request.code());
        coupon.setPercent(request.percent());
        coupon.setMaxDiscount(request.maxDiscount());
        couponMapper.insert(coupon);
        log.info("coupon created id={}", coupon.getId());
        return coupon;
    }

    @Override
    @Transactional(readOnly = true)
    public Coupon findById(long id) {
        Coupon coupon = couponMapper.findById(id);
        if (coupon == null) {
            throw new CouponNotFoundException(id);
        }
        return coupon;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Coupon> findAll(int page, int size) {
        return couponMapper.findAll(size, page * size);
    }
}
