package com.example.shop.cart;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CartItemServiceImpl implements CartItemService {

    private static final Logger log = LoggerFactory.getLogger(CartItemServiceImpl.class);

    private final CartItemMapper cartItemMapper;

    public CartItemServiceImpl(CartItemMapper cartItemMapper) {
        this.cartItemMapper = cartItemMapper;
    }

    @Override
    @Transactional
    public CartItem create(CartItemRequest request) {
        CartItem cartItem = new CartItem();
        cartItem.setMemberId(request.memberId());
        cartItem.setProductCode(request.productCode());
        cartItem.setQuantity(request.quantity());
        cartItemMapper.insert(cartItem);
        log.info("cart created id={}", cartItem.getId());
        return cartItem;
    }

    @Override
    @Transactional(readOnly = true)
    public CartItem findById(long id) {
        CartItem cartItem = cartItemMapper.findById(id);
        if (cartItem == null) {
            throw new CartItemNotFoundException(id);
        }
        return cartItem;
    }

    @Override
    @Transactional(readOnly = true)
    public List<CartItem> findAll(int page, int size) {
        return cartItemMapper.findAll(size, page * size);
    }
}
