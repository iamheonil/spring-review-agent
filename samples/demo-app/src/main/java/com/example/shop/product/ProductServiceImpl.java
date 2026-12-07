package com.example.shop.product;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProductServiceImpl implements ProductService {

    private static final Logger log = LoggerFactory.getLogger(ProductServiceImpl.class);

    private final ProductMapper productMapper;

    public ProductServiceImpl(ProductMapper productMapper) {
        this.productMapper = productMapper;
    }

    @Override
    @Transactional
    public Product create(ProductRequest request) {
        Product product = new Product();
        product.setCode(request.code());
        product.setName(request.name());
        product.setPrice(request.price());
        product.setStock(request.stock());
        productMapper.insert(product);
        log.info("product created id={}", product.getId());
        return product;
    }

    @Override
    @Transactional(readOnly = true)
    public Product findById(long id) {
        Product product = productMapper.findById(id);
        if (product == null) {
            throw new ProductNotFoundException(id);
        }
        return product;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Product> findAll(int page, int size) {
        return productMapper.findAll(size, page * size);
    }
}
