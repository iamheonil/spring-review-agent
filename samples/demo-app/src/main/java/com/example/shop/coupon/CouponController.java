package com.example.shop.coupon;

import java.util.List;

import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/coupons")
public class CouponController {

    private final CouponService couponService;

    public CouponController(CouponService couponService) {
        this.couponService = couponService;
    }

    @PostMapping
    public CouponResponse create(@Valid @RequestBody CouponRequest request) {
        return CouponResponse.from(couponService.create(request));
    }

    @GetMapping("/{id}")
    public CouponResponse get(@PathVariable long id) {
        return CouponResponse.from(couponService.findById(id));
    }

    @GetMapping
    public List<CouponResponse> list(@RequestParam(defaultValue = "0") int page,
                                  @RequestParam(defaultValue = "20") int size) {
        return couponService.findAll(page, size).stream().map(CouponResponse::from).toList();
    }
}
