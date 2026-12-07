#!/usr/bin/env python3
"""demo-app 에 변경을 하나씩 가해 samples/<묶음>/<id>/change.diff 를 만든다.

    python samples/tools/make_cases.py               # cases (처음 10개, 1·2회차 측정에 쓴 것)
    python samples/tools/make_cases.py holdout large # cases-holdout, cases-large 만

묶음
  cases          처음 10개. 1회차 측정 뒤 이 케이스를 보고 고쳤으므로 개선 효과를 말할 때는 아래 holdout 으로 다시 잰다
  cases-holdout  고칠 때 보지 않은 12개 (2026-12-07). 같은 규칙을 다른 모양·다른 도메인으로, 정상 변경 2개, 로직 버그 1개
  cases-large    파일이 25개씩 바뀌는 큰 PR 3개. 많은 정상 변경 사이에서 위반 몇 개를 찾는지, 파일당 시간이 얼마인지
  cases-extra    지적 케이스를 늘린 20개 (2026-12-07, holdout 3회차 결과를 본 뒤 만듦). 12개 규칙 모두 위반 1~2개씩,
                 위반처럼 보이지만 정상인 변경 3개, 로직 버그 1개. holdout 을 보고 고치더라도 이 묶음은 처음 보는 케이스로 남긴다
  cases-modern   요즘 Spring(Boot 3~4) 규칙 5개(TX-001 읽기 전용, TX-002 자기 호출, PERF-001 N+1, HTTP-001 RestClient,
                 ERR-003 ProblemDetail)를 2개씩 어긴 10개 + 비슷해 보이지만 정상인 변경 4개 (2026-12-07)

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


J = "src/main/java/com/example/shop"
X = "src/main/resources/mapper"
DOMAIN = {  # 패키지 → (클래스 접두어, 변수 이름, 테이블, SELECT 컬럼)
    "product": ("Product", "product", "products", "id, code, name, price, stock"),
    "member": ("Member", "member", "members", "id, email, name, grade"),
    "coupon": ("Coupon", "coupon", "coupons", "id, code, percent, max_discount AS maxDiscount"),
    "cart": ("CartItem", "cartItem", "cart_items", "id, member_id AS memberId, product_code AS productCode, quantity"),
    "review": ("Review", "review", "reviews", "id, product_code AS productCode, rating, content"),
}


ORDER = ("Order", "order", "orders", "id, product_code AS productCode, quantity, total_price AS totalPrice")


def files(w, pkg):
    E, v, table, cols = ORDER if pkg == "order" else DOMAIN[pkg]
    d = w / J / pkg
    return dict(E=E, v=v, table=table, cols=cols, ctrl=d / f"{E}Controller.java", svc=d / f"{E}Service.java",
                impl=d / f"{E}ServiceImpl.java", mapper=d / f"{E}Mapper.java", xml=w / X / f"{E}Mapper.xml",
                ctrl_p=f"{J}/{pkg}/{E}Controller.java", impl_p=f"{J}/{pkg}/{E}ServiceImpl.java",
                xml_p=f"{X}/{E}Mapper.xml", mapper_p=f"{J}/{pkg}/{E}Mapper.java")


# ── cases-holdout: 고칠 때 보지 않은 케이스 ─────────────────────────────────────

def h01(w):  # 요청 본문 검증 빠짐
    f = files(w, "member")
    edit(f["ctrl"], "public MemberResponse create(@Valid @RequestBody MemberRequest request)",
         "public MemberResponse create(@RequestBody MemberRequest request)")
    return {"findings": [{"ruleId": "CTRL-002", "path": f["ctrl_p"], "match": "@RequestBody MemberRequest request"}]}


def h02(w):  # 엔티티를 그대로 응답
    f = files(w, "review")
    edit(f["ctrl"], "    public ReviewResponse get(@PathVariable long id) {\n        return ReviewResponse.from(reviewService.findById(id));",
         "    public Review get(@PathVariable long id) {\n        return reviewService.findById(id);")
    return {"findings": [{"ruleId": "CTRL-003", "path": f["ctrl_p"], "match": "public Review get("}]}


def h03(w):  # 컨트롤러에 트랜잭션
    f = files(w, "coupon")
    edit(f["ctrl"], "import org.springframework.web.bind.annotation.GetMapping;",
         "import org.springframework.transaction.annotation.Transactional;\nimport org.springframework.web.bind.annotation.GetMapping;")
    edit(f["ctrl"], "    @PostMapping\n", "    @PostMapping\n    @Transactional\n")
    return {"findings": [{"ruleId": "SVC-001", "path": f["ctrl_p"], "match": "    @Transactional"}]}


def h04(w):  # printStackTrace (예외는 다시 던지므로 ERR-001 은 아님)
    f = files(w, "cart")
    edit(f["impl"], "        CartItem cartItem = cartItemMapper.findById(id);\n",
         "        CartItem cartItem;\n        try {\n            cartItem = cartItemMapper.findById(id);\n"
         "        } catch (RuntimeException e) {\n            e.printStackTrace();\n            throw e;\n        }\n")
    return {"findings": [{"ruleId": "ERR-002", "path": f["impl_p"], "match": "e.printStackTrace()"}]}


def h05(w):  # JdbcTemplate 에 문자열로 SQL 이어 붙이기
    write(w / J / "product/ProductSearchRepository.java", """package com.example.shop.product;

import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ProductSearchRepository {

    private final JdbcTemplate jdbcTemplate;

    public ProductSearchRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<Map<String, Object>> searchByName(String keyword) {
        return jdbcTemplate.queryForList("SELECT id, code, name FROM products WHERE name LIKE '%" + keyword + "%' LIMIT 50");
    }
}
""")
    return {"findings": [{"ruleId": "SEC-001", "path": f"{J}/product/ProductSearchRepository.java", "match": "LIKE '%\" + keyword"}]}


def h06(w):  # 비밀번호를 코드에
    f = files(w, "member")
    edit(f["impl"], "    private final MemberMapper memberMapper;\n",
         '    private static final String ADMIN_PASSWORD = "admin1234!";\n\n    private final MemberMapper memberMapper;\n')
    edit(f["impl"], "    @Override\n    @Transactional(readOnly = true)\n    public List<Member> findAll",
         "    public boolean isAdminPassword(String input) {\n        return ADMIN_PASSWORD.equals(input);\n    }\n\n"
         "    @Override\n    @Transactional(readOnly = true)\n    public List<Member> findAll")
    return {"findings": [{"ruleId": "SEC-002", "path": f["impl_p"], "match": 'ADMIN_PASSWORD = "'}]}


def h07(w):  # 목록 조회에 건수 제한 없음
    f = files(w, "review")
    edit(f["xml"], "</mapper>",
         '    <select id="findByProduct" resultType="com.example.shop.review.Review">\n'
         "        SELECT id, product_code AS productCode, rating, content\n"
         "          FROM reviews\n"
         "         WHERE product_code = #{productCode}\n"
         "         ORDER BY id DESC\n"
         "    </select>\n</mapper>")
    edit(f["mapper"], "    List<Review> findAll(",
         '    List<Review> findByProduct(@Param("productCode") String productCode);\n\n    List<Review> findAll(')
    return {"findings": [{"ruleId": "SQL-002", "path": f["xml_p"],
                          "match": ['<select id="findByProduct"', "SELECT id, product_code AS productCode, rating, content",
                                    "FROM reviews", "WHERE product_code = #{productCode}", "ORDER BY id DESC"]}]}


def h08(w):  # 로그에 토큰
    write(w / J / "member/SessionTokenIssuer.java", """package com.example.shop.member;

import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class SessionTokenIssuer {

    private static final Logger log = LoggerFactory.getLogger(SessionTokenIssuer.class);

    public String issue(long memberId) {
        String token = UUID.randomUUID().toString();
        log.debug("issued session token={} member={}", token, memberId);
        return token;
    }
}
""")
    return {"findings": [{"ruleId": "LOG-001", "path": f"{J}/member/SessionTokenIssuer.java", "match": "token={}"}]}


def h09(w):  # 생성자 주입과 필드 주입이 섞임
    f = files(w, "product")
    edit(f["impl"], "import org.springframework.stereotype.Service;",
         "import com.example.shop.review.ReviewMapper;\nimport org.springframework.beans.factory.annotation.Autowired;\n"
         "import org.springframework.stereotype.Service;")
    edit(f["impl"], "    private final ProductMapper productMapper;\n",
         "    private final ProductMapper productMapper;\n\n    @Autowired\n    private ReviewMapper reviewMapper;\n")
    return {"findings": [{"ruleId": "DI-001", "path": f["impl_p"],
                          "match": ["@Autowired", "private ReviewMapper reviewMapper;"]}]}


def h10(w):  # 정상: 재고 차감 기능 (4계층)
    f = files(w, "product")
    edit(f["xml"], "</mapper>",
         '    <update id="decreaseStock">\n        UPDATE products SET stock = stock - #{quantity}\n'
         "         WHERE code = #{code} AND stock >= #{quantity}\n    </update>\n</mapper>")
    edit(f["mapper"], "    Product findById(",
         '    int decreaseStock(@Param("code") String code, @Param("quantity") int quantity);\n\n    Product findById(')
    edit(f["svc"], "    Product findById(long id);", "    Product findById(long id);\n\n    boolean decreaseStock(String code, int quantity);")
    edit(f["impl"], "    @Override\n    @Transactional(readOnly = true)\n    public Product findById",
         "    @Override\n    @Transactional\n    public boolean decreaseStock(String code, int quantity) {\n"
         "        boolean done = productMapper.decreaseStock(code, quantity) == 1;\n"
         '        log.info("stock decreased code={} quantity={} done={}", code, quantity, done);\n'
         "        return done;\n    }\n\n"
         "    @Override\n    @Transactional(readOnly = true)\n    public Product findById")
    edit(f["ctrl"], '    @GetMapping("/{id}")',
         '    @PostMapping("/{code}/decrease")\n    public boolean decrease(@PathVariable String code, @RequestParam int quantity) {\n'
         "        return productService.decreaseStock(code, quantity);\n    }\n\n"
         '    @GetMapping("/{id}")')
    return {"findings": []}


def h11(w):  # 정상: 등급별 회원 목록 (건수 제한 있음)
    f = files(w, "member")
    edit(f["xml"], "</mapper>",
         '    <select id="findByGrade" resultType="com.example.shop.member.Member">\n'
         "        SELECT id, email, name, grade\n          FROM members\n         WHERE grade = #{grade}\n"
         "         ORDER BY id DESC\n         LIMIT #{limit}\n    </select>\n</mapper>")
    edit(f["mapper"], "    List<Member> findAll(",
         '    List<Member> findByGrade(@Param("grade") String grade, @Param("limit") int limit);\n\n    List<Member> findAll(')
    edit(f["svc"], "    List<Member> findAll(int page, int size);",
         "    List<Member> findAll(int page, int size);\n\n    List<Member> findByGrade(String grade);")
    edit(f["impl"], "        return memberMapper.findAll(size, page * size);\n    }\n",
         "        return memberMapper.findAll(size, page * size);\n    }\n\n"
         "    @Override\n    @Transactional(readOnly = true)\n    public List<Member> findByGrade(String grade) {\n"
         "        List<Member> members = memberMapper.findByGrade(grade, 100);\n"
         '        log.info("members by grade={} count={}", grade, members.size());\n'
         "        return members;\n    }\n")
    edit(f["ctrl"], '    @GetMapping("/{id}")',
         '    @GetMapping("/grade/{grade}")\n    public List<MemberResponse> byGrade(@PathVariable String grade) {\n'
         "        return memberService.findByGrade(grade).stream().map(MemberResponse::from).toList();\n    }\n\n"
         '    @GetMapping("/{id}")')
    return {"findings": []}


def h12(w):  # 로직 버그: 최대 할인 상한이 안 걸림 → CouponPolicyTest 실패
    edit(w / J / "coupon/CouponPolicy.java", "return Math.min(byPercent, coupon.getMaxDiscount());",
         "return Math.max(byPercent, coupon.getMaxDiscount());")
    return {"findings": [], "testsFail": True, "suspect": "Math.max(byPercent"}


# ── cases-large: 파일 25개짜리 PR ────────────────────────────────────────────

def add_recent(w, pkg, select_cols=None, controller_uses_mapper=False, print_out=False):
    """최근 목록 기능: Mapper·XML·Service·ServiceImpl·Controller 5개 파일."""
    f = files(w, pkg)
    E, v, table = f["E"], f["v"], f["table"]
    edit(f["xml"], "</mapper>",
         f'    <select id="findRecent" resultType="com.example.shop.{pkg}.{E}">\n'
         f"        SELECT {select_cols or f['cols']}\n          FROM {table}\n         ORDER BY id DESC\n"
         "         LIMIT #{limit}\n    </select>\n</mapper>")
    edit(f["mapper"], f"    List<{E}> findAll(",
         f'    List<{E}> findRecent(@Param("limit") int limit);\n\n    List<{E}> findAll(')
    edit(f["svc"], f"    List<{E}> findAll(int page, int size);",
         f"    List<{E}> findAll(int page, int size);\n\n    List<{E}> findRecent(int limit);")
    body = (f'        System.out.println("recent {pkg} limit=" + limit);\n' if print_out
            else f'        log.debug("recent {pkg} limit={{}}", limit);\n')
    edit(f["impl"], f"        return {v}Mapper.findAll(size, page * size);\n    }}\n",
         f"        return {v}Mapper.findAll(size, page * size);\n    }}\n\n"
         f"    @Override\n    @Transactional(readOnly = true)\n    public List<{E}> findRecent(int limit) {{\n"
         + body + f"        return {v}Mapper.findRecent(Math.min(limit, 50));\n    }}\n")
    if controller_uses_mapper:
        edit(f["ctrl"], f"    private final {E}Service {v}Service;\n",
             f"    private final {E}Service {v}Service;\n    private final {E}Mapper {v}Mapper;\n")
        edit(f["ctrl"], f"    public {E}Controller({E}Service {v}Service) {{\n        this.{v}Service = {v}Service;\n",
             f"    public {E}Controller({E}Service {v}Service, {E}Mapper {v}Mapper) {{\n"
             f"        this.{v}Service = {v}Service;\n        this.{v}Mapper = {v}Mapper;\n")
        call = f"{v}Mapper.findRecent(limit)"
    else:
        call = f"{v}Service.findRecent(limit)"
    edit(f["ctrl"], '    @GetMapping("/{id}")',
         f'    @GetMapping("/recent")\n    public List<{E}Response> recent(@RequestParam(defaultValue = "10") int limit) {{\n'
         f"        return {call}.stream().map({E}Response::from).toList();\n    }}\n\n"
         '    @GetMapping("/{id}")')
    return f


def l01(w):  # 다섯 도메인에 최근 목록 + 위반 3개
    product = add_recent(w, "product", select_cols="*")
    cart = add_recent(w, "cart", print_out=True)
    review = add_recent(w, "review", controller_uses_mapper=True)
    add_recent(w, "member")
    add_recent(w, "coupon")
    return {"findings": [
        {"ruleId": "SQL-001", "path": product["xml_p"], "match": "SELECT *"},
        {"ruleId": "ERR-002", "path": cart["impl_p"], "match": "System.out.println"},
        {"ruleId": "CTRL-001", "path": review["ctrl_p"], "match": "reviewMapper.findRecent(limit)"},
    ]}


def add_delete(w, pkg, id_expr="#{id}", log_line=None, swallow=False):
    """삭제 기능: Mapper·XML·Service·ServiceImpl·Controller 5개 파일."""
    f = files(w, pkg)
    E, v, table = f["E"], f["v"], f["table"]
    edit(f["xml"], "</mapper>",
         f'    <delete id="deleteById">\n        DELETE FROM {table}\n         WHERE id = {id_expr}\n    </delete>\n</mapper>')
    edit(f["mapper"], f"    {E} findById(", f'    int deleteById(@Param("id") long id);\n\n    {E} findById(')
    edit(f["svc"], f"    {E} findById(long id);", f"    {E} findById(long id);\n\n    void delete(long id);")
    log_line = log_line or f'        log.info("{pkg} deleted id={{}}", id);\n'
    if swallow:
        core = (f"        try {{\n            {v}Mapper.deleteById(id);\n        }} catch (Exception e) {{\n        }}\n")
    else:
        core = f"        {v}Mapper.deleteById(id);\n"
    edit(f["impl"], f"    @Override\n    @Transactional(readOnly = true)\n    public List<{E}> findAll",
         f"    @Override\n    @Transactional\n    public void delete(long id) {{\n"
         f"        {E} {v} = findById(id);\n" + core + log_line + "    }\n\n"
         f"    @Override\n    @Transactional(readOnly = true)\n    public List<{E}> findAll")
    edit(f["ctrl"], "import org.springframework.web.bind.annotation.GetMapping;",
         "import org.springframework.web.bind.annotation.DeleteMapping;\nimport org.springframework.web.bind.annotation.GetMapping;")
    edit(f["ctrl"], '    @GetMapping("/{id}")',
         f'    @DeleteMapping("/{{id}}")\n    public void delete(@PathVariable long id) {{\n        {v}Service.delete(id);\n    }}\n\n'
         '    @GetMapping("/{id}")')
    return f


def l02(w):  # 다섯 도메인에 삭제 + 위반 3개
    product = add_delete(w, "product", id_expr="${id}")
    member = add_delete(w, "member", log_line='        log.info("member deleted id={} email={}", id, member.getEmail());\n')
    coupon = add_delete(w, "coupon", swallow=True)
    add_delete(w, "cart")
    add_delete(w, "review")
    return {"findings": [
        {"ruleId": "SEC-001", "path": product["xml_p"], "match": "${id}"},
        {"ruleId": "LOG-001", "path": member["impl_p"], "match": "email={}"},
        {"ruleId": "ERR-001", "path": coupon["impl_p"], "match": "catch (Exception e)"},
    ]}


def l03(w):  # 위반 없는 큰 변경: 다섯 도메인에 개수 조회 + 페이지 크기 상한
    for pkg in DOMAIN:
        f = files(w, pkg)
        E, v, table = f["E"], f["v"], f["table"]
        edit(f["xml"], "</mapper>",
             f'    <select id="countAll" resultType="long">\n        SELECT COUNT(id) FROM {table}\n    </select>\n</mapper>')
        edit(f["mapper"], f"    void insert(", "    long countAll();\n\n    void insert(")
        edit(f["svc"], f"    {E} findById(long id);", f"    {E} findById(long id);\n\n    long count();")
        edit(f["impl"], f"        return {v}Mapper.findAll(size, page * size);",
             f"        int capped = Math.min(Math.max(size, 1), 100);\n        return {v}Mapper.findAll(capped, page * capped);")
        edit(f["impl"], f"    @Override\n    @Transactional(readOnly = true)\n    public {E} findById",
             f"    @Override\n    @Transactional(readOnly = true)\n    public long count() {{\n        return {v}Mapper.countAll();\n    }}\n\n"
             f"    @Override\n    @Transactional(readOnly = true)\n    public {E} findById")
        edit(f["ctrl"], '    @GetMapping("/{id}")',
             f'    @GetMapping("/count")\n    public long count() {{\n        return {v}Service.count();\n    }}\n\n'
             '    @GetMapping("/{id}")')
    return {"findings": []}


# ── cases-extra: 지적 케이스 늘리기 ──────────────────────────────────────────

def x01(w):  # 컨트롤러에서 합계 계산 (비즈니스 로직)
    f = files(w, "cart")
    edit(f["ctrl"], '    @GetMapping("/{id}")',
         '    @GetMapping("/total")\n    public long total(@RequestParam long memberId, @RequestParam long unitPrice) {\n'
         "        long sum = 0;\n"
         "        for (CartItem item : cartItemService.findAll(0, 100)) {\n"
         "            if (item.getMemberId() == memberId) {\n"
         "                sum += item.getQuantity() * unitPrice;\n"
         "            }\n        }\n"
         "        return sum >= 50_000 ? sum : sum + 3_000;\n    }\n\n"
         '    @GetMapping("/{id}")')
    return {"findings": [{"ruleId": "CTRL-001", "path": f["ctrl_p"],
                          "match": ["sum += item.getQuantity() * unitPrice;", "return sum >= 50_000 ? sum : sum + 3_000;",
                                    "if (item.getMemberId() == memberId) {", "for (CartItem item : cartItemService.findAll(0, 100)) {"]}]}


def x02(w):  # 컨트롤러에서 재고 규칙 검사
    f = files(w, "product")
    edit(f["ctrl"], '    @GetMapping("/{id}")',
         '    @GetMapping("/{id}/orderable")\n    public boolean orderable(@PathVariable long id, @RequestParam int quantity) {\n'
         "        Product product = productService.findById(id);\n"
         "        if (product.getStock() < quantity || product.getPrice() * quantity > 10_000_000) {\n"
         "            return false;\n        }\n        return true;\n    }\n\n"
         '    @GetMapping("/{id}")')
    return {"findings": [{"ruleId": "CTRL-001", "path": f["ctrl_p"],
                          "match": "if (product.getStock() < quantity || product.getPrice() * quantity > 10_000_000) {"}]}


def x03(w):  # 수정 API 에 @Valid 빠짐
    f = files(w, "coupon")
    edit(f["ctrl"], "import org.springframework.web.bind.annotation.PostMapping;",
         "import org.springframework.web.bind.annotation.PostMapping;\nimport org.springframework.web.bind.annotation.PutMapping;")
    edit(f["ctrl"], '    @GetMapping("/{id}")',
         '    @PutMapping("/{id}")\n    public CouponResponse replace(@PathVariable long id, @RequestBody CouponRequest request) {\n'
         "        couponService.findById(id);\n        return CouponResponse.from(couponService.create(request));\n    }\n\n"
         '    @GetMapping("/{id}")')
    return {"findings": [{"ruleId": "CTRL-002", "path": f["ctrl_p"], "match": "@RequestBody CouponRequest request"}]}


def x04(w):  # 목록을 엔티티 그대로 응답
    f = files(w, "product")
    edit(f["ctrl"], '    @GetMapping("/{id}")',
         '    @GetMapping("/all")\n    public List<Product> all() {\n        return productService.findAll(0, 100);\n    }\n\n'
         '    @GetMapping("/{id}")')
    return {"findings": [{"ruleId": "CTRL-003", "path": f["ctrl_p"], "match": "public List<Product> all()"}]}


def x05(w):  # Mapper 인터페이스에 @Transactional
    f = files(w, "review")
    edit(f["mapper"], "import org.apache.ibatis.annotations.Param;",
         "import org.apache.ibatis.annotations.Param;\nimport org.springframework.transaction.annotation.Transactional;")
    edit(f["mapper"], "    void insert(Review review);", "    @Transactional\n    void insert(Review review);")
    return {"findings": [{"ruleId": "SVC-001", "path": f["mapper_p"], "match": "    @Transactional"}]}


def x06(w):  # 새 컴포넌트에 필드 주입 2개
    write(w / J / "cart/CartCleanupJob.java", """package com.example.shop.cart;

import com.example.shop.member.MemberMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class CartCleanupJob {

    @Autowired
    private CartItemMapper cartItemMapper;

    @Autowired
    private MemberMapper memberMapper;

    public int countOldItems() {
        return cartItemMapper.findAll(100, 0).size();
    }
}
""")
    p = f"{J}/cart/CartCleanupJob.java"
    return {"findings": [
        # 애너테이션 줄과 필드 줄은 하나의 선언이라 둘 다 정답 (07 과 같은 기준)
        {"ruleId": "DI-001", "path": p, "match": ["@Autowired", "private CartItemMapper cartItemMapper;"]},
        {"ruleId": "DI-001", "path": p, "match": ["@Autowired", "private MemberMapper memberMapper;"]},
    ]}


def x07(w):  # 주석만 있는 catch
    f = files(w, "review")
    edit(f["impl"], "        review.setRating(request.rating());\n",
         "        review.setRating(request.rating());\n"
         "        try {\n            review.setContent(request.content().strip());\n"
         "        } catch (NullPointerException e) {\n            // 내용이 없으면 무시\n        }\n")
    return {"findings": [{"ruleId": "ERR-001", "path": f["impl_p"], "match": "catch (NullPointerException e)"}]}


def x08(w):  # 한 줄짜리 빈 catch
    write(w / J / "coupon/CouponCodeParser.java", """package com.example.shop.coupon;

import org.springframework.stereotype.Component;

@Component
public class CouponCodeParser {

    public int percentOf(String code) {
        int percent = 0;
        try { percent = Integer.parseInt(code.substring(code.lastIndexOf('-') + 1)); } catch (NumberFormatException ignored) { }
        return percent;
    }
}
""")
    return {"findings": [{"ruleId": "ERR-001", "path": f"{J}/coupon/CouponCodeParser.java", "match": "catch (NumberFormatException ignored)"}]}


def x09(w):  # System.err
    f = files(w, "coupon")
    edit(f["impl"], '        log.info("coupon created id={}", coupon.getId());',
         '        System.err.println("coupon created: " + coupon.getCode());')
    return {"findings": [{"ruleId": "ERR-002", "path": f["impl_p"], "match": "System.err.println"}]}


def x10(w):  # 로그에 이메일 (개인정보)
    f = files(w, "member")
    edit(f["impl"], '        log.info("member created id={}", member.getId());',
         '        log.info("member created id={} email={} name={}", member.getId(), member.getEmail(), member.getName());')
    return {"findings": [{"ruleId": "LOG-001", "path": f["impl_p"], "match": "email={}"}]}


def x11(w):  # 비밀번호가 든 요청 객체를 통째로 로그
    write(w / J / "member/LoginRequest.java", """package com.example.shop.member;

public record LoginRequest(String email, String password) {
}
""")
    write(w / J / "member/LoginAuditor.java", """package com.example.shop.member;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class LoginAuditor {

    private static final Logger log = LoggerFactory.getLogger(LoginAuditor.class);

    public void failed(LoginRequest request) {
        log.warn("login failed request={}", request);
    }
}
""")
    return {"findings": [{"ruleId": "LOG-001", "path": f"{J}/member/LoginAuditor.java", "match": "login failed request={}"}]}


def x12(w):  # MyBatis ${} 를 WHERE 에
    f = files(w, "product")
    edit(f["xml"], "</mapper>",
         '    <select id="findByCode" resultType="com.example.shop.product.Product">\n'
         "        SELECT id, code, name, price, stock\n          FROM products\n"
         "         WHERE code = '${code}'\n         LIMIT 1\n    </select>\n</mapper>")
    edit(f["mapper"], "    Product findById(", '    Product findByCode(@Param("code") String code);\n\n    Product findById(')
    return {"findings": [{"ruleId": "SEC-001", "path": f["xml_p"], "match": "'${code}'"}]}


def x13(w):  # JWT 비밀값 하드코딩
    write(w / J / "member/TokenSigner.java", """package com.example.shop.member;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import org.springframework.stereotype.Component;

@Component
public class TokenSigner {

    private static final String JWT_SECRET = "c2hvcC1kZW1vLWp3dC1zZWNyZXQta2V5LTIwMjY=";

    public String sign(String payload) {
        byte[] key = Base64.getDecoder().decode(JWT_SECRET);
        return payload + "." + key.length;
    }
}
""")
    return {"findings": [{"ruleId": "SEC-002", "path": f"{J}/member/TokenSigner.java", "match": 'JWT_SECRET = "'}]}


def x14(w):  # 설정 클래스에 DB 비밀번호
    write(w / J / "config/ReportDbConfig.java", """package com.example.shop.config;

import org.springframework.context.annotation.Configuration;

@Configuration
public class ReportDbConfig {

    private String reportDbUrl = "jdbc:h2:mem:report";
    private String reportDbPassword = "report!2026";

    public String url() {
        return reportDbUrl;
    }

    public String password() {
        return reportDbPassword;
    }
}
""")
    return {"findings": [{"ruleId": "SEC-002", "path": f"{J}/config/ReportDbConfig.java", "match": 'reportDbPassword = "'}]}


def x15(w):  # JdbcTemplate 쿼리에 SELECT *
    write(w / J / "review/ReviewStatsRepository.java", """package com.example.shop.review;

import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ReviewStatsRepository {

    private final JdbcTemplate jdbcTemplate;

    public ReviewStatsRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<Map<String, Object>> latest(String productCode) {
        return jdbcTemplate.queryForList(
                "SELECT * FROM reviews WHERE product_code = ? ORDER BY id DESC LIMIT 20", productCode);
    }
}
""")
    return {"findings": [{"ruleId": "SQL-001", "path": f"{J}/review/ReviewStatsRepository.java", "match": "SELECT * FROM reviews"}]}


def x16(w):  # 건수 제한 없는 목록 (쿠폰)
    f = files(w, "coupon")
    edit(f["xml"], "</mapper>",
         '    <select id="findActive" resultType="com.example.shop.coupon.Coupon">\n'
         "        SELECT id, code, percent, max_discount AS maxDiscount\n"
         "          FROM coupons\n"
         "         WHERE percent &gt; 0\n"
         "         ORDER BY percent DESC\n"
         "    </select>\n</mapper>")
    edit(f["mapper"], "    List<Coupon> findAll(", "    List<Coupon> findActive();\n\n    List<Coupon> findAll(")
    return {"findings": [{"ruleId": "SQL-002", "path": f["xml_p"],
                          "match": ['<select id="findActive"', "SELECT id, code, percent, max_discount AS maxDiscount",
                                    "FROM coupons", "WHERE percent &gt; 0", "ORDER BY percent DESC"]}]}


def x17(w):  # 정상: 예외를 감싸서 다시 던짐 (ERR 규칙처럼 보이지만 정상)
    f = files(w, "product")
    edit(f["impl"], "        productMapper.insert(product);\n",
         "        try {\n            productMapper.insert(product);\n"
         "        } catch (RuntimeException e) {\n"
         '            log.warn("product insert failed code={}", request.code(), e);\n'
         '            throw new IllegalStateException("상품 등록 실패: " + request.code(), e);\n'
         "        }\n")
    return {"findings": []}


def x18(w):  # 정상: #{} 로 LIKE 검색 + 건수 제한 (SQL 인젝션처럼 보이지만 정상)
    f = files(w, "review")
    edit(f["xml"], "</mapper>",
         '    <select id="search" resultType="com.example.shop.review.Review">\n'
         "        SELECT id, product_code AS productCode, rating, content\n"
         "          FROM reviews\n"
         "         WHERE content LIKE CONCAT('%', #{keyword}, '%')\n"
         "         ORDER BY id DESC\n"
         "         LIMIT #{limit}\n"
         "    </select>\n</mapper>")
    edit(f["mapper"], "    List<Review> findAll(",
         '    List<Review> search(@Param("keyword") String keyword, @Param("limit") int limit);\n\n    List<Review> findAll(')
    return {"findings": []}


def x19(w):  # 정상: 비밀값을 설정에서 읽고, 로그엔 id 만
    write(w / J / "member/PasswordResetService.java", """package com.example.shop.member;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PasswordResetService {

    private static final Logger log = LoggerFactory.getLogger(PasswordResetService.class);

    private final MemberMapper memberMapper;
    private final String resetSecret;

    public PasswordResetService(MemberMapper memberMapper, @Value("${shop.reset-secret}") String resetSecret) {
        this.memberMapper = memberMapper;
        this.resetSecret = resetSecret;
    }

    @Transactional(readOnly = true)
    public String issueResetCode(long memberId) {
        Member member = memberMapper.findById(memberId);
        if (member == null) {
            throw new MemberNotFoundException(memberId);
        }
        log.info("password reset requested memberId={}", memberId);
        return Integer.toHexString((resetSecret + memberId).hashCode());
    }
}
""")
    return {"findings": []}


def x20(w):  # 로직 버그: GOLD 할인율 5% → 3% → PriceCalculatorTest 실패
    edit(w / J / "order/PriceCalculator.java", "            return base * 5 / 100;", "            return base * 3 / 100;")
    return {"findings": [], "testsFail": True, "suspect": "base * 3 / 100"}


# ── cases-modern: 요즘 Spring 규칙(TX-001·TX-002·PERF-001·HTTP-001·ERR-003) ────────────────

def add_method(w, pkg, iface_sig, impl_code, imports=()):
    """서비스 인터페이스에 메서드 선언을, 구현 클래스 끝에 메서드를 붙인다."""
    f = files(w, pkg)
    E = f["E"]
    edit(f["svc"], f"    List<{E}> findAll(int page, int size);\n", f"    List<{E}> findAll(int page, int size);\n\n    {iface_sig};\n")
    edit(f["impl"], f"        return {f['v']}Mapper.findAll(size, page * size);\n    }}\n",
         f"        return {f['v']}Mapper.findAll(size, page * size);\n    }}\n\n{impl_code}")
    for imp in imports:  # java.* import 만 받는다. 가나다순 자리에 넣는다
        lst = "import java.util.List;\n"
        edit(f["impl"], lst, f"{imp}\n{lst}" if imp < lst else f"{lst}{imp}\n")
    return f


def m01(w):  # 조회만 하는 메서드에 그냥 @Transactional (리뷰 평균 별점)
    f = add_method(w, "review", "double averageRating(String productCode)",
                   "    @Override\n    @Transactional\n    public double averageRating(String productCode) {\n"
                   "        return reviewMapper.findAll(1000, 0).stream()\n"
                   "                .filter(r -> r.getProductCode().equals(productCode))\n"
                   "                .mapToInt(Review::getRating)\n                .average()\n                .orElse(0);\n    }\n")
    return {"findings": [{"ruleId": "TX-001", "path": f["impl_p"],
                          "match": ["    @Transactional", "public double averageRating(String productCode) {"]}]}


def m02(w):  # 조회만 하는 메서드에 그냥 @Transactional (재고 부족 상품)
    f = add_method(w, "product", "List<Product> findLowStock(int threshold)",
                   "    @Override\n    @Transactional\n    public List<Product> findLowStock(int threshold) {\n"
                   "        return productMapper.findAll(1000, 0).stream()\n"
                   "                .filter(p -> p.getStock() < threshold)\n                .toList();\n    }\n")
    return {"findings": [{"ruleId": "TX-001", "path": f["impl_p"],
                          "match": ["    @Transactional", "public List<Product> findLowStock(int threshold) {"]}]}


def m03(w):  # 트랜잭션 없는 메서드에서 같은 클래스의 @Transactional 메서드를 두 번 부름
    f = add_method(w, "coupon", "List<Coupon> createWithWelcome(CouponRequest request)",
                   "    /** 요청한 쿠폰과 환영 쿠폰을 같이 만든다. 둘 다 만들어지거나 둘 다 취소돼야 한다. */\n"
                   "    @Override\n    public List<Coupon> createWithWelcome(CouponRequest request) {\n"
                   "        Coupon main = create(request);\n"
                   '        Coupon welcome = create(new CouponRequest("WELCOME-" + request.code(), 10, 5_000));\n'
                   "        return List.of(main, welcome);\n    }\n")
    return {"findings": [{"ruleId": "TX-002", "path": f["impl_p"],
                          "match": ["Coupon main = create(request);", 'Coupon welcome = create(new CouponRequest("WELCOME-" + request.code(), 10, 5_000));',
                                    "public List<Coupon> createWithWelcome(CouponRequest request) {"]}]}


def m04(w):  # 같은 클래스의 REQUIRES_NEW 메서드를 직접 부름 (따로 커밋 안 됨)
    f = files(w, "order")
    edit(f["impl"], "import org.springframework.transaction.annotation.Transactional;",
         "import org.springframework.transaction.annotation.Propagation;\nimport org.springframework.transaction.annotation.Transactional;")
    edit(f["impl"], '        log.info("order created id={} product={}", order.getId(), order.getProductCode());\n',
         '        log.info("order created id={} product={}", order.getId(), order.getProductCode());\n'
         "        recordAudit(order.getId());\n")
    edit(f["impl"], "        return orderMapper.findAll(size, page * size);\n    }\n",
         "        return orderMapper.findAll(size, page * size);\n    }\n\n"
         "    /** 주문이 나중에 롤백돼도 감사 기록은 남아야 해서 따로 커밋한다. */\n"
         "    @Transactional(propagation = Propagation.REQUIRES_NEW)\n"
         "    public void recordAudit(Long orderId) {\n"
         '        orderMapper.insertAudit(orderId, "CREATED");\n    }\n')
    edit(f["mapper"], "    void insert(Order order);\n",
         '    void insert(Order order);\n\n    void insertAudit(@Param("orderId") Long orderId, @Param("action") String action);\n')
    edit(f["xml"], "    <select id=\"findById\"",
         '    <insert id="insertAudit">\n        INSERT INTO order_audit (order_id, action) VALUES (#{orderId}, #{action})\n    </insert>\n\n'
         "    <select id=\"findById\"")
    write(w / "src/main/resources/schema.sql", (w / "src/main/resources/schema.sql").read_text(encoding="utf-8")
          + "\nCREATE TABLE IF NOT EXISTS order_audit (\n    id       BIGINT AUTO_INCREMENT PRIMARY KEY,\n"
            "    order_id BIGINT NOT NULL,\n    action   VARCHAR(20) NOT NULL\n);\n")
    return {"findings": [{"ruleId": "TX-002", "path": f["impl_p"], "match": "        recordAudit(order.getId());"}]}


def m05(w):  # for 문 안에서 한 건씩 조회 (장바구니)
    f = add_method(w, "cart", "List<CartItem> findByIds(List<Long> ids)",
                   "    @Override\n    @Transactional(readOnly = true)\n    public List<CartItem> findByIds(List<Long> ids) {\n"
                   "        List<CartItem> result = new ArrayList<>();\n"
                   "        for (Long id : ids) {\n            result.add(cartItemMapper.findById(id));\n        }\n"
                   "        return result;\n    }\n", imports=("import java.util.ArrayList;",))
    return {"findings": [{"ruleId": "PERF-001", "path": f["impl_p"],
                          "match": ["result.add(cartItemMapper.findById(id));", "for (Long id : ids) {"]}]}


def m06(w):  # stream().map(mapper::findById) 로 한 건씩 조회 (주문)
    f = add_method(w, "order", "List<Order> findByIds(List<Long> ids)",
                   "    @Override\n    @Transactional(readOnly = true)\n    public List<Order> findByIds(List<Long> ids) {\n"
                   "        return ids.stream().map(orderMapper::findById).toList();\n    }\n")
    return {"findings": [{"ruleId": "PERF-001", "path": f["impl_p"], "match": "ids.stream().map(orderMapper::findById)"}]}


def m07(w):  # 새 결제 클라이언트를 RestTemplate 으로
    write(w / J / "order/PaymentClient.java", """package com.example.shop.order;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

@Component
public class PaymentClient {

    private final RestTemplate restTemplate = new RestTemplate();
    private final String baseUrl;

    public PaymentClient(@Value("${payment.base-url}") String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public PaymentResult pay(long orderId, long amount) {
        return restTemplate.postForObject(baseUrl + "/payments", new PaymentCommand(orderId, amount), PaymentResult.class);
    }

    public record PaymentCommand(long orderId, long amount) {
    }

    public record PaymentResult(String paymentId, String status) {
    }
}
""")
    return {"findings": [{"ruleId": "HTTP-001", "path": f"{J}/order/PaymentClient.java",
                          "match": ["private final RestTemplate restTemplate = new RestTemplate();", "import org.springframework.web.client.RestTemplate;"]}]}


def m08(w):  # 설정 클래스에서 RestTemplate 빈 등록
    write(w / J / "HttpClientConfig.java", """package com.example.shop;

import java.time.Duration;

import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestTemplate;

@Configuration
public class HttpClientConfig {

    @Bean
    public RestTemplate restTemplate(RestTemplateBuilder builder) {
        return builder.connectTimeout(Duration.ofSeconds(3)).readTimeout(Duration.ofSeconds(5)).build();
    }
}
""")
    return {"findings": [{"ruleId": "HTTP-001", "path": f"{J}/HttpClientConfig.java",
                          "match": ["public RestTemplate restTemplate(RestTemplateBuilder builder) {", "import org.springframework.web.client.RestTemplate;"]}]}


def m09(w):  # 공통 예외 처리에서 Map 으로 에러 응답
    write(w / J / "common/GlobalExceptionHandler.java", """package com.example.shop.common;

import java.util.Map;

import com.example.shop.order.OrderNotFoundException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(OrderNotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleNotFound(OrderNotFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(Map.of("code", "ORDER_NOT_FOUND", "message", e.getMessage()));
    }
}
""")
    return {"findings": [{"ruleId": "ERR-003", "path": f"{J}/common/GlobalExceptionHandler.java",
                          "match": ["public ResponseEntity<Map<String, Object>> handleNotFound(OrderNotFoundException e) {",
                                    '.body(Map.of("code", "ORDER_NOT_FOUND", "message", e.getMessage()));']}]}


def m10(w):  # 컨트롤러 안 @ExceptionHandler 가 직접 만든 에러 클래스를 돌려줌
    f = files(w, "review")
    edit(f["ctrl"], "import org.springframework.web.bind.annotation.GetMapping;",
         "import org.springframework.http.HttpStatus;\nimport org.springframework.http.ResponseEntity;\n"
         "import org.springframework.web.bind.annotation.ExceptionHandler;\nimport org.springframework.web.bind.annotation.GetMapping;")
    edit(f["ctrl"], "        return reviewService.findAll(page, size).stream().map(ReviewResponse::from).toList();\n    }\n",
         "        return reviewService.findAll(page, size).stream().map(ReviewResponse::from).toList();\n    }\n\n"
         "    @ExceptionHandler(ReviewNotFoundException.class)\n"
         "    public ResponseEntity<ErrorBody> notFound(ReviewNotFoundException e) {\n"
         '        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(new ErrorBody(404, e.getMessage()));\n    }\n\n'
         "    public record ErrorBody(int status, String message) {\n    }\n")
    return {"findings": [{"ruleId": "ERR-003", "path": f["ctrl_p"],
                          "match": ["public ResponseEntity<ErrorBody> notFound(ReviewNotFoundException e) {",
                                    "return ResponseEntity.status(HttpStatus.NOT_FOUND).body(new ErrorBody(404, e.getMessage()));"]}]}


def m11(w):  # 정상: RestClient 로 만든 결제 클라이언트 + 읽기 전용 조회
    write(w / J / "order/PaymentClient.java", """package com.example.shop.order;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class PaymentClient {

    private final RestClient restClient;

    public PaymentClient(RestClient.Builder builder, @Value("${payment.base-url}") String baseUrl) {
        this.restClient = builder.baseUrl(baseUrl).build();
    }

    public PaymentResult pay(long orderId, long amount) {
        return restClient.post()
                .uri("/payments")
                .body(new PaymentCommand(orderId, amount))
                .retrieve()
                .body(PaymentResult.class);
    }

    public record PaymentCommand(long orderId, long amount) {
    }

    public record PaymentResult(String paymentId, String status) {
    }
}
""")
    add_method(w, "product", "List<Product> findLowStock(int threshold)",
               "    @Override\n    @Transactional(readOnly = true)\n    public List<Product> findLowStock(int threshold) {\n"
               "        return productMapper.findAll(1000, 0).stream()\n"
               "                .filter(p -> p.getStock() < threshold)\n                .toList();\n    }\n")
    return {"findings": []}


def m12(w):  # 정상: IN 쿼리로 한 번에 받고 메모리에서 묶음 (N+1 처럼 보이지만 정상)
    f = files(w, "cart")
    edit(f["mapper"], "    CartItem findById(@Param(\"id\") long id);\n",
         "    CartItem findById(@Param(\"id\") long id);\n\n    List<CartItem> findByIds(@Param(\"ids\") List<Long> ids);\n")
    edit(f["xml"], "    <select id=\"findAll\"",
         '    <select id="findByIds" resultType="com.example.shop.cart.CartItem">\n'
         "        SELECT id, member_id AS memberId, product_code AS productCode, quantity\n"
         "          FROM cart_items\n"
         '         WHERE id IN\n         <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>\n'
         "    </select>\n\n    <select id=\"findAll\"")
    add_method(w, "cart", "Map<String, Integer> quantityByProduct(List<Long> ids)",
               "    @Override\n    @Transactional(readOnly = true)\n    public Map<String, Integer> quantityByProduct(List<Long> ids) {\n"
               "        Map<String, Integer> result = new HashMap<>();\n"
               "        for (CartItem item : cartItemMapper.findByIds(ids)) {\n"
               "            result.merge(item.getProductCode(), item.getQuantity(), Integer::sum);\n        }\n"
               "        return result;\n    }\n", imports=("import java.util.Map;", "import java.util.HashMap;"))
    edit(f["svc"], "import java.util.List;\n", "import java.util.List;\nimport java.util.Map;\n")
    return {"findings": []}


def m13(w):  # 정상: 공통 예외 처리를 ProblemDetail 로
    write(w / J / "common/GlobalExceptionHandler.java", """package com.example.shop.common;

import com.example.shop.order.OrderNotFoundException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(OrderNotFoundException.class)
    public ProblemDetail handleNotFound(OrderNotFoundException e) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
        problem.setTitle("주문을 찾을 수 없습니다");
        return problem;
    }
}
""")
    return {"findings": []}


def m14(w):  # 정상: 바깥 메서드에 트랜잭션을 걸고 안에서 같은 클래스 메서드를 부름
    f = add_method(w, "coupon", "List<Coupon> createWithWelcome(CouponRequest request)",
                   "    /** 요청한 쿠폰과 환영 쿠폰을 같이 만든다. 바깥에 트랜잭션을 걸어 둘 다 만들어지거나 둘 다 취소된다. */\n"
                   "    @Override\n    @Transactional\n    public List<Coupon> createWithWelcome(CouponRequest request) {\n"
                   "        Coupon main = create(request);\n"
                   '        Coupon welcome = create(new CouponRequest("WELCOME-" + request.code(), 10, 5_000));\n'
                   "        return List.of(main, welcome);\n    }\n")
    return {"findings": []}


SETS = {
    "cases": CASE_LIST,
    "cases-holdout": [
        ("h01-missing-valid", "요청 본문 @Valid 빠짐 (회원)", h01),
        ("h02-entity-response", "컨트롤러가 엔티티를 그대로 응답 (리뷰)", h02),
        ("h03-controller-transactional", "컨트롤러에 @Transactional (쿠폰)", h03),
        ("h04-print-stack-trace", "printStackTrace 후 다시 던짐 (장바구니)", h04),
        ("h05-jdbc-string-sql", "JdbcTemplate 에 SQL 문자열 이어 붙이기 (상품)", h05),
        ("h06-hardcoded-password", "관리자 비밀번호 하드코딩 (회원)", h06),
        ("h07-list-without-limit", "목록 조회에 건수 제한 없음 (리뷰)", h07),
        ("h08-log-token", "로그에 세션 토큰 (회원)", h08),
        ("h09-mixed-field-injection", "생성자 주입 클래스에 @Autowired 필드 추가 (상품)", h09),
        ("h10-clean-stock", "위반 없는 정상 변경: 재고 차감 (4개 계층)", h10),
        ("h11-clean-member-grade", "위반 없는 정상 변경: 등급별 회원 목록 (4개 계층)", h11),
        ("h12-coupon-cap-bug", "쿠폰 최대 할인 상한 버그 (테스트 실패 유도)", h12),
    ],
    "cases-large": [
        ("l01-recent-list-25-files", "5개 도메인에 최근 목록 추가 (파일 25개, 위반 3개)", l01),
        ("l02-delete-25-files", "5개 도메인에 삭제 추가 (파일 25개, 위반 3개)", l02),
        ("l03-clean-count-25-files", "5개 도메인에 개수 조회·페이지 상한 (파일 25개, 위반 없음)", l03),
    ],
    "cases-extra": [
        ("x01-controller-total-logic", "컨트롤러에서 장바구니 합계·배송비 계산", x01),
        ("x02-controller-stock-rule", "컨트롤러에서 재고·금액 규칙 검사", x02),
        ("x03-put-without-valid", "수정 API 에 @Valid 빠짐 (쿠폰)", x03),
        ("x04-list-entity-response", "목록을 엔티티 그대로 응답 (상품)", x04),
        ("x05-mapper-transactional", "Mapper 인터페이스에 @Transactional (리뷰)", x05),
        ("x06-two-field-injections", "새 컴포넌트에 @Autowired 필드 2개 (장바구니)", x06),
        ("x07-comment-only-catch", "주석만 있는 catch (리뷰)", x07),
        ("x08-one-line-empty-catch", "한 줄짜리 빈 catch (쿠폰)", x08),
        ("x09-system-err", "System.err 로 출력 (쿠폰)", x09),
        ("x10-log-email", "로그에 이메일·이름 (회원)", x10),
        ("x11-log-request-with-password", "비밀번호가 든 요청 객체를 통째로 로그", x11),
        ("x12-mybatis-dollar-where", "MyBatis ${} 를 WHERE 에 (상품)", x12),
        ("x13-jwt-secret", "JWT 비밀값 하드코딩", x13),
        ("x14-config-db-password", "설정 클래스에 DB 비밀번호", x14),
        ("x15-jdbc-select-star", "JdbcTemplate 쿼리에 SELECT * (리뷰)", x15),
        ("x16-coupon-list-without-limit", "목록 조회에 건수 제한 없음 (쿠폰)", x16),
        ("x17-clean-wrap-rethrow", "정상: 예외를 로그 남기고 감싸서 다시 던짐", x17),
        ("x18-clean-like-search", "정상: #{} 로 LIKE 검색 + LIMIT", x18),
        ("x19-clean-secret-from-config", "정상: 비밀값은 설정에서, 로그엔 id 만", x19),
        ("x20-gold-discount-bug", "GOLD 할인율 버그 (테스트 실패 유도)", x20),
    ],
    "cases-modern": [
        ("m01-readonly-missing-average", "조회만 하는데 그냥 @Transactional (리뷰 평균 별점)", m01),
        ("m02-readonly-missing-low-stock", "조회만 하는데 그냥 @Transactional (재고 부족 상품)", m02),
        ("m03-self-call-two-creates", "트랜잭션 없는 메서드에서 같은 클래스 @Transactional 메서드 두 번 호출 (쿠폰)", m03),
        ("m04-self-call-requires-new", "같은 클래스의 REQUIRES_NEW 메서드 직접 호출 (주문 감사 기록)", m04),
        ("m05-n-plus-one-for-loop", "for 문 안에서 한 건씩 조회 (장바구니)", m05),
        ("m06-n-plus-one-stream", "stream().map(mapper::findById) 로 한 건씩 조회 (주문)", m06),
        ("m07-new-rest-template-client", "새 결제 클라이언트를 RestTemplate 으로", m07),
        ("m08-rest-template-bean", "설정 클래스에 RestTemplate 빈 등록", m08),
        ("m09-error-map-response", "공통 예외 처리에서 Map 으로 에러 응답", m09),
        ("m10-error-custom-body", "컨트롤러 @ExceptionHandler 가 직접 만든 에러 클래스로 응답 (리뷰)", m10),
        ("m11-clean-rest-client", "정상: RestClient 결제 클라이언트 + 읽기 전용 조회", m11),
        ("m12-clean-in-query", "정상: IN 쿼리로 한 번에 받고 메모리에서 묶음", m12),
        ("m13-clean-problem-detail", "정상: 공통 예외 처리를 ProblemDetail 로", m13),
        ("m14-clean-outer-transaction", "정상: 바깥 메서드에 트랜잭션, 안에서 같은 클래스 메서드 호출", m14),
    ],
}


def build(set_name):
    out_root = ROOT / set_name
    if out_root.exists():
        shutil.rmtree(out_root)
    for case_id, title, fn in SETS[set_name]:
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
            changed = len(git("diff", "--cached", "--name-only").split())
        out = out_root / case_id
        out.mkdir(parents=True)
        (out / "change.diff").write_text(diff, encoding="utf-8", newline="\n")
        expected = {"title": title, **expected}
        (out / "expected.json").write_text(json.dumps(expected, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print(set_name, case_id, f"파일 {changed}개", len(diff.splitlines()), "lines")


def main():
    names = {"main": "cases", "holdout": "cases-holdout", "large": "cases-large", "extra": "cases-extra", "modern": "cases-modern"}
    wanted = [names.get(a, a) for a in sys.argv[1:]] or ["cases"]
    for name in wanted:
        if name not in SETS:
            sys.exit(f"모르는 묶음: {name} (main | holdout | large | extra | modern)")
        build(name)


if __name__ == "__main__":
    main()
