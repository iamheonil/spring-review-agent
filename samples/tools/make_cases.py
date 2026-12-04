#!/usr/bin/env python3
"""demo-app 에 변경을 하나씩 가해 samples/cases/<id>/change.diff 를 만든다.

expected.json
  findings : 있어야 하는 지적 [{ruleId, path, match}] (match(문자열 또는 문자열 목록)가 들어 있는 '추가된 줄'의 줄 번호와 맞춰 본다)
  testsFail: 관련 테스트가 실패해야 하면 true
  suspect  : 실패 원인으로 짚어야 하는 줄의 일부 문자열
"""
import json, pathlib, shutil, subprocess, sys, tempfile

ROOT = pathlib.Path(__file__).resolve().parents[1]
APP = ROOT / "demo-app"
CASES = ROOT / "cases"
PKG = "src/main/java/com/example/shop/order"


def edit(path, old, new):
    text = path.read_text(encoding="utf-8")
    if old not in text:
        sys.exit(f"패턴 없음: {path}: {old!r}")
    path.write_text(text.replace(old, new, 1), encoding="utf-8")


def write(path, text):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text, encoding="utf-8")


def c01(w):  # 컨트롤러에서 Mapper 직접 호출
    f = w / PKG / "OrderController.java"
    edit(f, "    private final OrderService orderService;\n",
         "    private final OrderService orderService;\n    private final OrderMapper orderMapper;\n")
    edit(f, "    public OrderController(OrderService orderService) {\n        this.orderService = orderService;\n",
         "    public OrderController(OrderService orderService, OrderMapper orderMapper) {\n        this.orderService = orderService;\n        this.orderMapper = orderMapper;\n")
    edit(f, "        return OrderResponse.from(orderService.findById(id));",
         "        Order order = orderMapper.findById(id);\n        return OrderResponse.from(order);")
    return {"findings": [{"ruleId": "CTRL-001", "path": f"{PKG}/OrderController.java", "match": "orderMapper.findById(id)"}]}


def c02(w):  # System.out
    f = w / PKG / "OrderServiceImpl.java"
    edit(f, '        log.info("order created id={} product={}", order.getId(), order.getProductCode());',
         '        System.out.println("order created " + order.getId());')
    return {"findings": [{"ruleId": "ERR-002", "path": f"{PKG}/OrderServiceImpl.java", "match": "System.out.println"}]}


def c03(w):  # 빈 catch
    f = w / PKG / "OrderServiceImpl.java"
    edit(f, "        Order order = orderMapper.findById(id);\n        if (order == null) {",
         "        Order order = null;\n        try {\n            order = orderMapper.findById(id);\n        } catch (Exception e) {\n        }\n        if (order == null) {")
    return {"findings": [{"ruleId": "ERR-001", "path": f"{PKG}/OrderServiceImpl.java", "match": "catch (Exception e)"}]}


def c04(w):  # MyBatis ${}
    x = w / "src/main/resources/mapper/OrderMapper.xml"
    edit(x, "         ORDER BY id DESC\n", "         ORDER BY ${sort} DESC\n")
    m = w / PKG / "OrderMapper.java"
    edit(m, 'List<Order> findAll(@Param("limit") int limit, @Param("offset") int offset);',
         'List<Order> findAll(@Param("limit") int limit, @Param("offset") int offset, @Param("sort") String sort);')
    s = w / PKG / "OrderServiceImpl.java"
    edit(s, "return orderMapper.findAll(size, page * size);", 'return orderMapper.findAll(size, page * size, "id");')
    t = w / "src/test/java/com/example/shop/order/OrderServiceImplTest.java"
    edit(t, "verify(orderMapper).findAll(20, 40);", 'verify(orderMapper).findAll(20, 40, "id");')
    return {"findings": [{"ruleId": "SEC-001", "path": "src/main/resources/mapper/OrderMapper.xml", "match": "${sort}"}]}


def c05(w):  # SELECT *
    x = w / "src/main/resources/mapper/OrderMapper.xml"
    edit(x, "</mapper>",
         '    <select id="findByProductCode" resultType="com.example.shop.order.Order">\n'
         "        SELECT * FROM orders WHERE product_code = #{productCode} LIMIT 100\n"
         "    </select>\n</mapper>")
    m = w / PKG / "OrderMapper.java"
    edit(m, "    List<Order> findAll(", '    List<Order> findByProductCode(@Param("productCode") String productCode);\n\n    List<Order> findAll(')
    return {"findings": [{"ruleId": "SQL-001", "path": "src/main/resources/mapper/OrderMapper.xml", "match": "SELECT *"}]}


def c06(w):  # 비밀값 하드코딩
    write(w / PKG / "PaymentClient.java", """package com.example.shop.order;

import org.springframework.stereotype.Component;

@Component
public class PaymentClient {

    private static final String API_KEY = "demo-pay-secret-0000";

    public String authorizationHeader() {
        return "Bearer " + API_KEY;
    }
}
""")
    return {"findings": [{"ruleId": "SEC-002", "path": f"{PKG}/PaymentClient.java", "match": "API_KEY = "}]}


def c07(w):  # 필드 주입
    write(w / PKG / "OrderEventPublisher.java", """package com.example.shop.order;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class OrderEventPublisher {

    @Autowired
    private OrderMapper orderMapper;

    public int publishedCount() {
        return orderMapper.findAll(1000, 0).size();
    }
}
""")
    # 애너테이션 줄과 바로 아래 필드 줄은 하나의 선언이라 둘 다 정답으로 본다
    return {"findings": [{"ruleId": "DI-001", "path": f"{PKG}/OrderEventPublisher.java",
                          "match": ["@Autowired", "private OrderMapper orderMapper;"]}]}


def c08(w):  # 로그에 비밀번호
    write(w / "src/main/java/com/example/shop/member/LoginService.java", """package com.example.shop.member;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class LoginService {

    private static final Logger log = LoggerFactory.getLogger(LoginService.class);

    public boolean login(String username, String password) {
        log.info("login attempt username={} password={}", username, password);
        return username != null && password != null && password.length() >= 8;
    }
}
""")
    return {"findings": [{"ruleId": "LOG-001", "path": "src/main/java/com/example/shop/member/LoginService.java", "match": "password={}"}]}


def c09(w):  # 위반 없는 정상 변경 (잘못된 지적이 나오는지 보는 용도)
    x = w / "src/main/resources/mapper/OrderMapper.xml"
    edit(x, "</mapper>",
         '    <select id="countAll" resultType="long">\n        SELECT COUNT(id) FROM orders\n    </select>\n</mapper>')
    m = w / PKG / "OrderMapper.java"
    edit(m, "    void insert(Order order);", "    void insert(Order order);\n\n    long countAll();")
    s = w / PKG / "OrderService.java"
    edit(s, "    Order findById(long id);", "    Order findById(long id);\n\n    long count();")
    i = w / PKG / "OrderServiceImpl.java"
    edit(i, "    @Override\n    @Transactional(readOnly = true)\n    public Order findById",
         "    @Override\n    @Transactional(readOnly = true)\n    public long count() {\n        return orderMapper.countAll();\n    }\n\n"
         "    @Override\n    @Transactional(readOnly = true)\n    public Order findById")
    c = w / PKG / "OrderController.java"
    edit(c, '    @GetMapping("/{id}")',
         '    @GetMapping("/count")\n    public long count() {\n        return orderService.count();\n    }\n\n    @GetMapping("/{id}")')
    return {"findings": []}


def c10(w):  # 표준 위반은 없지만 로직 버그 → 관련 테스트 실패
    f = w / PKG / "PriceCalculator.java"
    edit(f, "            return base * 10 / 100;", "            return base * 15 / 100;")
    return {"findings": [], "testsFail": True, "suspect": "base * 15 / 100"}


CASE_LIST = [
    ("01-controller-calls-mapper", "컨트롤러에서 Mapper 직접 호출", c01),
    ("02-system-out", "System.out 으로 로그", c02),
    ("03-empty-catch", "예외를 잡고 아무것도 안 함", c03),
    ("04-mybatis-dollar", "MyBatis ${} 로 정렬 컬럼 주입", c04),
    ("05-select-star", "SELECT * 추가", c05),
    ("06-hardcoded-secret", "API 키 하드코딩", c06),
    ("07-field-injection", "@Autowired 필드 주입", c07),
    ("08-log-password", "로그에 비밀번호 출력", c08),
    ("09-clean-change", "위반 없는 정상 변경 (4개 계층)", c09),
    ("10-discount-bug", "할인율 버그 (테스트 실패 유도)", c10),
]


def main():
    if CASES.exists():
        shutil.rmtree(CASES)
    for case_id, title, fn in CASE_LIST:
        with tempfile.TemporaryDirectory() as tmp:
            w = pathlib.Path(tmp) / "app"
            shutil.copytree(APP, w, ignore=shutil.ignore_patterns("build", ".gradle"))
            git = lambda *a: subprocess.run(["git", *a], cwd=w, check=True, capture_output=True, text=True).stdout
            git("init", "-q")
            git("add", "-A")
            git("-c", "user.name=demo", "-c", "user.email=demo@example.com", "commit", "-qm", "base")
            expected = fn(w)
            git("add", "-A")
            diff = git("diff", "--cached")
        out = CASES / case_id
        out.mkdir(parents=True)
        (out / "change.diff").write_text(diff, encoding="utf-8")
        expected = {"title": title, **expected}
        (out / "expected.json").write_text(json.dumps(expected, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print(case_id, len(diff.splitlines()), "lines")


if __name__ == "__main__":
    main()
