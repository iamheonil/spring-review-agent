package io.github.iamheonil.reviewagent.testing;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RelatedTestFinderTest {

    @Test
    void 영향받는_클래스를_참조하는_테스트만_고른다() {
        Path demo = Path.of("samples/demo-app");
        assertThat(RelatedTestFinder.find(demo, Set.of("PriceCalculator")))
                .containsExactlyInAnyOrder("com.example.shop.order.PriceCalculatorTest", "com.example.shop.order.OrderServiceImplTest");
        assertThat(RelatedTestFinder.find(demo, Set.of("OrderController"))).isEmpty();
        assertThat(RelatedTestFinder.find(demo, List.of())).isEmpty();
    }

    @Test
    void JUnit_XML_에서_실패를_읽는다() {
        String xml = """
                <testsuite name="a.PriceCalculatorTest" tests="2" failures="1">
                  <testcase name="vip()" classname="a.PriceCalculatorTest" time="0.01">
                    <failure message="expected: 18000 but was: 17000" type="org.opentest4j.AssertionFailedError">stack</failure>
                  </testcase>
                  <testcase name="gold()" classname="a.PriceCalculatorTest" time="0.01"/>
                </testsuite>
                """;
        assertThat(BuildToolTestRunner.parseFailures(xml))
                .containsExactly("a.PriceCalculatorTest#vip(): expected: 18000 but was: 17000");

        TestRunResult r = new TestRunResult(false, List.of(), List.of("a.X#t: m", "a.X#u: m", "(빌드)#compile: c"), "", 1);
        assertThat(r.failedClasses()).containsExactly("a.X", "(빌드)");
    }
}
