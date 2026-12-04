package com.example.shop.order;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrderServiceImpl implements OrderService {

    private static final Logger log = LoggerFactory.getLogger(OrderServiceImpl.class);

    private final OrderMapper orderMapper;
    private final PriceCalculator priceCalculator;

    public OrderServiceImpl(OrderMapper orderMapper, PriceCalculator priceCalculator) {
        this.orderMapper = orderMapper;
        this.priceCalculator = priceCalculator;
    }

    @Override
    @Transactional
    public Order create(OrderRequest request) {
        Order order = new Order();
        order.setProductCode(request.productCode());
        order.setQuantity(request.quantity());
        order.setTotalPrice(priceCalculator.total(request.quantity(), request.unitPrice(), request.memberGrade()));
        orderMapper.insert(order);
        log.info("order created id={} product={}", order.getId(), order.getProductCode());
        return order;
    }

    @Override
    @Transactional(readOnly = true)
    public Order findById(long id) {
        Order order = orderMapper.findById(id);
        if (order == null) {
            throw new OrderNotFoundException(id);
        }
        return order;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Order> findAll(int page, int size) {
        return orderMapper.findAll(size, page * size);
    }
}
