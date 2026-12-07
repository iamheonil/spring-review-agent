package com.example.shop.cart;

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
@RequestMapping("/cart-items")
public class CartItemController {

    private final CartItemService cartItemService;

    public CartItemController(CartItemService cartItemService) {
        this.cartItemService = cartItemService;
    }

    @PostMapping
    public CartItemResponse create(@Valid @RequestBody CartItemRequest request) {
        return CartItemResponse.from(cartItemService.create(request));
    }

    @GetMapping("/{id}")
    public CartItemResponse get(@PathVariable long id) {
        return CartItemResponse.from(cartItemService.findById(id));
    }

    @GetMapping
    public List<CartItemResponse> list(@RequestParam(defaultValue = "0") int page,
                                  @RequestParam(defaultValue = "20") int size) {
        return cartItemService.findAll(page, size).stream().map(CartItemResponse::from).toList();
    }
}
