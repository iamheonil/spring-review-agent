CREATE TABLE IF NOT EXISTS orders (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    product_code VARCHAR(50) NOT NULL,
    quantity     INT         NOT NULL,
    total_price  BIGINT      NOT NULL
);

-- 아래는 make_domains.py 가 만든다
CREATE TABLE IF NOT EXISTS products (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    code         VARCHAR(50) NOT NULL,
    name         VARCHAR(100) NOT NULL,
    price        BIGINT NOT NULL,
    stock        INT NOT NULL
);

CREATE TABLE IF NOT EXISTS members (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    email        VARCHAR(100) NOT NULL,
    name         VARCHAR(50) NOT NULL,
    grade        VARCHAR(10) NOT NULL
);

CREATE TABLE IF NOT EXISTS coupons (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    code         VARCHAR(30) NOT NULL,
    percent      INT NOT NULL,
    max_discount BIGINT NOT NULL
);

CREATE TABLE IF NOT EXISTS cart_items (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    member_id    BIGINT NOT NULL,
    product_code VARCHAR(50) NOT NULL,
    quantity     INT NOT NULL
);

CREATE TABLE IF NOT EXISTS reviews (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    product_code VARCHAR(50) NOT NULL,
    rating       INT NOT NULL,
    content      VARCHAR(1000) NOT NULL
);
