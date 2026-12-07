#!/usr/bin/env python3
"""demo-app 에 도메인 5개(상품·회원·쿠폰·장바구니·리뷰)를 만들어 넣는다.

처음 demo-app 은 주문 하나라 파일이 10개 남짓이었다. 파일이 많은 PR(cases-large)을 재려면
고칠 파일이 많아야 해서, 주문과 같은 4계층 구조(Controller → Service → Mapper → Mapper XML)로 늘린다.
주문 패키지는 건드리지 않으므로 samples/cases 의 기존 diff 는 그대로 적용된다.

    python samples/tools/make_domains.py      # 다시 만들면 같은 내용으로 덮어쓴다
"""
import pathlib
import re

ROOT = pathlib.Path(__file__).resolve().parents[1]
APP = ROOT / "demo-app"
JAVA = APP / "src/main/java/com/example/shop"
TEST = APP / "src/test/java/com/example/shop"
XML = APP / "src/main/resources/mapper"

# (java 이름, java 타입, 컬럼, SQL 타입, 요청 검증 애너테이션)
DOMAINS = {
    "product": ("Product", "products", [
        ("code", "String", "code", "VARCHAR(50) NOT NULL", "@NotBlank"),
        ("name", "String", "name", "VARCHAR(100) NOT NULL", "@NotBlank"),
        ("price", "long", "price", "BIGINT NOT NULL", "@Min(0)"),
        ("stock", "int", "stock", "INT NOT NULL", "@Min(0)"),
    ]),
    "member": ("Member", "members", [
        ("email", "String", "email", "VARCHAR(100) NOT NULL", "@Email @NotBlank"),
        ("name", "String", "name", "VARCHAR(50) NOT NULL", "@NotBlank"),
        ("grade", "String", "grade", "VARCHAR(10) NOT NULL", "@NotBlank"),
    ]),
    "coupon": ("Coupon", "coupons", [
        ("code", "String", "code", "VARCHAR(30) NOT NULL", "@NotBlank"),
        ("percent", "int", "percent", "INT NOT NULL", "@Min(1) @Max(90)"),
        ("maxDiscount", "long", "max_discount", "BIGINT NOT NULL", "@Min(0)"),
    ]),
    "cart": ("CartItem", "cart_items", [
        ("memberId", "long", "member_id", "BIGINT NOT NULL", "@Min(1)"),
        ("productCode", "String", "product_code", "VARCHAR(50) NOT NULL", "@NotBlank"),
        ("quantity", "int", "quantity", "INT NOT NULL", "@Min(1)"),
    ]),
    "review": ("Review", "reviews", [
        ("productCode", "String", "product_code", "VARCHAR(50) NOT NULL", "@NotBlank"),
        ("rating", "int", "rating", "INT NOT NULL", "@Min(1) @Max(5)"),
        ("content", "String", "content", "VARCHAR(1000) NOT NULL", "@NotBlank"),
    ]),
}


def cap(s):
    return s[0].upper() + s[1:]


def write(path, text):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text, encoding="utf-8", newline="\n")


def entity(pkg, E, fields):
    decl = "\n".join(f"    private {t} {n};" for n, t, *_ in fields)
    acc = ""
    for n, t, *_ in [("id", "Long")] + [(f[0], f[1]) for f in fields]:
        acc += f"""
    public {t} get{cap(n)}() {{
        return {n};
    }}

    public void set{cap(n)}({t} {n}) {{
        this.{n} = {n};
    }}
"""
    return f"""package com.example.shop.{pkg};

public class {E} {{

    private Long id;
{decl}
{acc}}}
"""


def request(pkg, E, fields):
    used = sorted({a for *_, v in fields for a in re.findall(r"@(\w+)", v)})
    imports = "\n".join(f"import jakarta.validation.constraints.{a};" for a in used)
    params = ",\n".join(f"        {v} {t} {n}" for n, t, _, _, v in fields)
    return f"""package com.example.shop.{pkg};

{imports}

public record {E}Request(
{params}) {{
}}
"""


def response(pkg, E, fields):
    comps = ", ".join(["Long id"] + [f"{t} {n}" for n, t, *_ in fields])
    args = ", ".join([f"{E[0].lower()}.getId()"] + [f"{E[0].lower()}.get{cap(n)}()" for n, *_ in fields])
    v = E[0].lower()
    return f"""package com.example.shop.{pkg};

public record {E}Response({comps}) {{

    public static {E}Response from({E} {v}) {{
        return new {E}Response({args});
    }}
}}
"""


def mapper(pkg, E):
    return f"""package com.example.shop.{pkg};

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface {E}Mapper {{

    void insert({E} {E[0].lower()}{E[1:]});

    {E} findById(@Param("id") long id);

    List<{E}> findAll(@Param("limit") int limit, @Param("offset") int offset);
}}
"""


def mapper_xml(pkg, E, table, fields):
    cols = ", ".join(c for _, _, c, *_ in fields)
    vals = ", ".join(f"#{{{n}}}" for n, *_ in fields)
    sel = ", ".join(["id"] + [c if c == n else f"{c} AS {n}" for n, _, c, *_ in fields])
    t = f"com.example.shop.{pkg}.{E}"
    return f"""<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE mapper PUBLIC "-//mybatis.org//DTD Mapper 3.0//EN" "https://mybatis.org/dtd/mybatis-3-mapper.dtd">
<mapper namespace="com.example.shop.{pkg}.{E}Mapper">

    <insert id="insert" useGeneratedKeys="true" keyProperty="id">
        INSERT INTO {table} ({cols})
        VALUES ({vals})
    </insert>

    <select id="findById" resultType="{t}">
        SELECT {sel}
          FROM {table}
         WHERE id = #{{id}}
    </select>

    <select id="findAll" resultType="{t}">
        SELECT {sel}
          FROM {table}
         ORDER BY id DESC
         LIMIT #{{limit}} OFFSET #{{offset}}
    </select>
</mapper>
"""


def service(pkg, E):
    return f"""package com.example.shop.{pkg};

import java.util.List;

public interface {E}Service {{

    {E} create({E}Request request);

    {E} findById(long id);

    List<{E}> findAll(int page, int size);
}}
"""


def not_found(pkg, E):
    return f"""package com.example.shop.{pkg};

public class {E}NotFoundException extends RuntimeException {{

    public {E}NotFoundException(long id) {{
        super("{pkg} not found: " + id);
    }}
}}
"""


def service_impl(pkg, E, fields):
    var = E[0].lower() + E[1:]
    sets = "\n".join(f"        {var}.set{cap(n)}(request.{n}());" for n, *_ in fields)
    return f"""package com.example.shop.{pkg};

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class {E}ServiceImpl implements {E}Service {{

    private static final Logger log = LoggerFactory.getLogger({E}ServiceImpl.class);

    private final {E}Mapper {var}Mapper;

    public {E}ServiceImpl({E}Mapper {var}Mapper) {{
        this.{var}Mapper = {var}Mapper;
    }}

    @Override
    @Transactional
    public {E} create({E}Request request) {{
        {E} {var} = new {E}();
{sets}
        {var}Mapper.insert({var});
        log.info("{pkg} created id={{}}", {var}.getId());
        return {var};
    }}

    @Override
    @Transactional(readOnly = true)
    public {E} findById(long id) {{
        {E} {var} = {var}Mapper.findById(id);
        if ({var} == null) {{
            throw new {E}NotFoundException(id);
        }}
        return {var};
    }}

    @Override
    @Transactional(readOnly = true)
    public List<{E}> findAll(int page, int size) {{
        return {var}Mapper.findAll(size, page * size);
    }}
}}
"""


def controller(pkg, E, path):
    var = E[0].lower() + E[1:]
    return f"""package com.example.shop.{pkg};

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
@RequestMapping("/{path}")
public class {E}Controller {{

    private final {E}Service {var}Service;

    public {E}Controller({E}Service {var}Service) {{
        this.{var}Service = {var}Service;
    }}

    @PostMapping
    public {E}Response create(@Valid @RequestBody {E}Request request) {{
        return {E}Response.from({var}Service.create(request));
    }}

    @GetMapping("/{{id}}")
    public {E}Response get(@PathVariable long id) {{
        return {E}Response.from({var}Service.findById(id));
    }}

    @GetMapping
    public List<{E}Response> list(@RequestParam(defaultValue = "0") int page,
                                  @RequestParam(defaultValue = "20") int size) {{
        return {var}Service.findAll(page, size).stream().map({E}Response::from).toList();
    }}
}}
"""


def sample_value(t, n):
    return {"String": f'"{n}-1"', "long": "1L", "int": "1"}[t]


def service_test(pkg, E, fields):
    var = E[0].lower() + E[1:]
    args = ", ".join(sample_value(t, n) for n, t, *_ in fields)
    first, ftype = fields[0][0], fields[0][1]
    return f"""package com.example.shop.{pkg};

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class {E}ServiceImplTest {{

    private final {E}Mapper {var}Mapper = mock({E}Mapper.class);
    private final {E}ServiceImpl service = new {E}ServiceImpl({var}Mapper);

    @Test
    void createStoresRequestValues() {{
        service.create(new {E}Request({args}));

        ArgumentCaptor<{E}> saved = ArgumentCaptor.forClass({E}.class);
        verify({var}Mapper).insert(saved.capture());
        assertThat(saved.getValue().get{cap(first)}()).isEqualTo({sample_value(ftype, first)});
    }}

    @Test
    void findByIdThrowsWhenMissing() {{
        when({var}Mapper.findById(99)).thenReturn(null);
        assertThatThrownBy(() -> service.findById(99)).isInstanceOf({E}NotFoundException.class);
    }}

    @Test
    void findAllConvertsPageToOffset() {{
        service.findAll(2, 20);
        verify({var}Mapper).findAll(20, 40);
    }}
}}
"""


COUPON_POLICY = """package com.example.shop.coupon;

import org.springframework.stereotype.Component;

/** 쿠폰 할인 금액: 결제 금액의 percent% 이되 maxDiscount 를 넘지 않는다. */
@Component
public class CouponPolicy {

    public long discount(long amount, Coupon coupon) {
        long byPercent = amount * coupon.getPercent() / 100;
        return Math.min(byPercent, coupon.getMaxDiscount());
    }
}
"""

COUPON_POLICY_TEST = """package com.example.shop.coupon;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CouponPolicyTest {

    private final CouponPolicy policy = new CouponPolicy();

    private static Coupon coupon(int percent, long max) {
        Coupon c = new Coupon();
        c.setPercent(percent);
        c.setMaxDiscount(max);
        return c;
    }

    @Test
    void discountIsPercentOfAmount() {
        assertThat(policy.discount(20_000, coupon(10, 5_000))).isEqualTo(2_000);
    }

    @Test
    void discountIsCappedByMax() {
        assertThat(policy.discount(100_000, coupon(10, 5_000))).isEqualTo(5_000);
    }
}
"""


def main():
    schema = APP / "src/main/resources/schema.sql"
    base = schema.read_text(encoding="utf-8").split("\n-- 아래는 make_domains.py 가 만든다")[0].rstrip() + "\n"
    tables = []
    for pkg, (E, table, fields) in DOMAINS.items():
        d = JAVA / pkg
        write(d / f"{E}.java", entity(pkg, E, fields))
        write(d / f"{E}Request.java", request(pkg, E, fields))
        write(d / f"{E}Response.java", response(pkg, E, fields))
        write(d / f"{E}Mapper.java", mapper(pkg, E))
        write(XML / f"{E}Mapper.xml", mapper_xml(pkg, E, table, fields))
        write(d / f"{E}Service.java", service(pkg, E))
        write(d / f"{E}ServiceImpl.java", service_impl(pkg, E, fields))
        write(d / f"{E}NotFoundException.java", not_found(pkg, E))
        write(d / f"{E}Controller.java", controller(pkg, E, table.replace("_", "-")))
        write(TEST / pkg / f"{E}ServiceImplTest.java", service_test(pkg, E, fields))
        cols = ",\n".join(f"    {c:<13}{s}" for _, _, c, s, _ in fields)
        tables.append(f"CREATE TABLE IF NOT EXISTS {table} (\n    id           BIGINT AUTO_INCREMENT PRIMARY KEY,\n{cols}\n);\n")
    write(JAVA / "coupon/CouponPolicy.java", COUPON_POLICY)
    write(TEST / "coupon/CouponPolicyTest.java", COUPON_POLICY_TEST)
    write(schema, base + "\n-- 아래는 make_domains.py 가 만든다\n" + "\n".join(tables))
    files = [p for p in APP.rglob("*") if p.is_file() and "build" not in p.parts and ".gradle" not in p.parts
             and p.suffix in (".java", ".xml", ".sql")]
    print("demo-app 소스 파일", len(files), "개")


if __name__ == "__main__":
    main()
