package io.github.iamheonil.reviewagent.eval;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import io.github.iamheonil.reviewagent.diff.FileDiff;
import io.github.iamheonil.reviewagent.diff.UnifiedDiffParser;
import io.github.iamheonil.reviewagent.review.BugReviewer;
import io.github.iamheonil.reviewagent.review.CodeView;
import io.github.iamheonil.reviewagent.review.Finding;
import io.github.iamheonil.reviewagent.review.RelatedCode;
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
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * 버그 재확인만 따로 잰다. 전체 측정은 몇 시간이 걸리는데, 맞는 지적을 버리거나 틀린 지적을 남기는 건 대부분 재확인에서 갈린다.
 * 전에 모델이 냈던 지적에 사람이 맞음·틀림을 적어 둔 samples/real-bugs/confirm.json 을 다시 물어 본다.
 */
@Component
@Profile("confirm")
@Order(100)
public class ConfirmRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ConfirmRunner.class);

    private final BugReviewer reviewer;
    private final JsonMapper json;
    private final Path claims;
    private final Path casesDir;
    private final boolean exitAfterRun;
    private final ConfigurableApplicationContext context;

    public ConfirmRunner(BugReviewer reviewer, JsonMapper json,
                         @Value("${eval.claims:samples/real-bugs/confirm.json}") Path claims,
                         @Value("${eval.cases-dir:build/real-bugs}") Path casesDir,
                         @Value("${eval.exit-after-run:true}") boolean exitAfterRun, ConfigurableApplicationContext context) {
        this.reviewer = reviewer;
        this.json = json;
        this.claims = claims;
        this.casesDir = casesDir;
        this.exitAfterRun = exitAfterRun;
        this.context = context;
    }

    /** @param kind bug 버그가 들어온 커밋, fixed 고친 커밋. @param real 사람이 코드를 읽고 판단한 답 */
    record Claim(String id, String kind, String path, int line, String message, boolean real) {
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        for (Claim c : json.readValue(Files.readString(claims), new TypeReference<List<Claim>>() { })) {
            Path dir = casesDir.resolve("tune-" + c.kind()).resolve(c.id());
            if (!Files.isDirectory(dir)) {
                continue;   // 나눠 돌릴 때 다른 조각의 몫
            }
            String answer;
            try {
                answer = reviewer.confirm(view(dir, c.path()), new Finding(BugReviewer.BUG, c.path(), c.line(), c.message(), ""), null) ? "유지" : "제외";
            } catch (RuntimeException e) {
                answer = "실패";
                log.warn("재확인 실패 {}", c.id(), e);
            }
            log.info("CONFIRM {} {} {} {}:{} {}", c.real() ? "맞는지적" : "틀린지적", answer, c.id(), c.kind(), c.line(), c.message());
        }
        if (exitAfterRun) {
            System.exit(SpringApplication.exit(context, () -> 0));
        }
    }

    static CodeView view(Path dir, String path) throws IOException {
        String diff = Files.readString(dir.resolve("change.diff"));
        FileDiff file = UnifiedDiffParser.parse(diff).stream().filter(f -> f.path().equals(path)).findFirst().orElseThrow();
        String source = Files.readString(dir.resolve("after").resolve(path));
        return CodeView.of(file, source, UnifiedDiffParser.removedLines(diff).getOrDefault(path, List.of()),
                new RelatedCode(dir.resolve("after")).of(source, file.addedLineNumbers()));
    }
}
