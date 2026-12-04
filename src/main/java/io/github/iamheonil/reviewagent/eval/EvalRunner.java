package io.github.iamheonil.reviewagent.eval;

import java.nio.file.Path;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * 명령줄 측정: 시작하면 케이스를 모두 돌리고 결과 파일을 남긴 뒤 끝난다.
 *
 * <pre>docker compose run --rm --build eval
 * ./gradlew bootRun --args='--spring.profiles.active=eval'</pre>
 */
@Component
@Profile("eval")
@Order(100)   // 규칙 색인(RuleIndexer) 뒤에 돈다
public class EvalRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(EvalRunner.class);

    private final EvalService eval;
    private final boolean exitAfterRun;
    private final ConfigurableApplicationContext context;
    private volatile Path lastReport;

    public EvalRunner(EvalService eval, @Value("${eval.exit-after-run:true}") boolean exitAfterRun,
                      ConfigurableApplicationContext context) {
        this.eval = eval;
        this.exitAfterRun = exitAfterRun;
        this.context = context;
    }

    public Path lastReport() {
        return lastReport;
    }

    @Override
    public void run(ApplicationArguments args) {
        lastReport = eval.evaluate();
        log.info("측정 결과: {}", lastReport.toAbsolutePath());
        if (exitAfterRun) {
            // 측정이 끝나면 컨테이너도 끝나게 한다
            System.exit(SpringApplication.exit(context, () -> 0));
        }
    }
}
