CREATE TABLE IF NOT EXISTS orders (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    product_code VARCHAR(50) NOT NULL,
    quantity     INT         NOT NULL,
    total_price  BIGINT      NOT NULL
);
