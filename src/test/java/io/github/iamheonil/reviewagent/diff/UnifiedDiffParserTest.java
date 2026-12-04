package io.github.iamheonil.reviewagent.diff;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

public class UnifiedDiffParserTest {

    public static final String DIFF = """
            diff --git a/src/main/java/com/acme/order/OrderController.java b/src/main/java/com/acme/order/OrderController.java
            index 1111111..2222222 100644
            --- a/src/main/java/com/acme/order/OrderController.java
            +++ b/src/main/java/com/acme/order/OrderController.java
            @@ -10,4 +10,6 @@ public class OrderController {
                 @PostMapping("/orders")
            -    public void create(OrderRequest req) {
            +    public void create(@RequestBody OrderRequest req) {
            +        orderMapper.insert(req);
                     service.create(req);
            +        System.out.println("created");
                 }
            diff --git a/README.md b/README.md
            deleted file mode 100644
            --- a/README.md
            +++ /dev/null
            @@ -1,2 +0,0 @@
            -# old
            -readme
            diff --git a/src/main/resources/mapper/OrderMapper.xml b/src/main/resources/mapper/OrderMapper.xml
            new file mode 100644
            --- /dev/null
            +++ b/src/main/resources/mapper/OrderMapper.xml
            @@ -0,0 +1,2 @@
            +<select id="findAll">SELECT * FROM orders</select>
            +<!-- end -->
            \\ No newline at end of file
            """;

    @Test
    void 파일별로_나누고_새_파일_기준_줄번호를_붙인다() {
        List<FileDiff> files = UnifiedDiffParser.parse(DIFF);

        assertThat(files).extracting(FileDiff::path).containsExactly(
                "src/main/java/com/acme/order/OrderController.java",
                "src/main/resources/mapper/OrderMapper.xml");

        FileDiff controller = files.getFirst();
        assertThat(controller.layer()).isEqualTo(Layer.CONTROLLER);
        assertThat(controller.addedLineNumbers()).containsExactlyInAnyOrder(11, 12, 14);
        assertThat(controller.numbered(100)).contains("L12 +         orderMapper.insert(req);");
        assertThat(controller.numbered(100)).contains("L13           service.create(req);");

        FileDiff mapper = files.get(1);
        assertThat(mapper.layer()).isEqualTo(Layer.MAPPER_XML);
        assertThat(mapper.addedLineNumbers()).containsExactlyInAnyOrder(1, 2);
    }

    @Test
    void 계층을_경로로_추정한다() {
        assertThat(Layer.of("a/UserServiceImpl.java")).isEqualTo(Layer.SERVICE);
        assertThat(Layer.of("a/UserMapper.java")).isEqualTo(Layer.REPOSITORY);
        assertThat(Layer.of("src/test/java/a/UserServiceTest.java")).isEqualTo(Layer.TEST);
        assertThat(Layer.of("a/UserResponse.java")).isEqualTo(Layer.DTO);
        assertThat(Layer.of("build.gradle")).isEqualTo(Layer.OTHER);
        assertThat(Layer.of("a/PriceCalculator.java")).isEqualTo(Layer.COMPONENT);
    }
}
