package io.github.iamheonil.reviewagent.review;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.github.iamheonil.reviewagent.ReviewProperties;
import io.github.iamheonil.reviewagent.diff.FileDiff;
import io.github.iamheonil.reviewagent.diff.Layer;
import io.github.iamheonil.reviewagent.diff.UnifiedDiffParser;
import io.github.iamheonil.reviewagent.job.ReviewJob;
import io.github.iamheonil.reviewagent.job.StepStore;
import io.github.iamheonil.reviewagent.report.ReportFormatter;
import io.github.iamheonil.reviewagent.review.StepResults.DiffResult;
import io.github.iamheonil.reviewagent.review.StepResults.JudgeResult;
import io.github.iamheonil.reviewagent.review.StepResults.PublishResult;
import io.github.iamheonil.reviewagent.review.StepResults.RetrievedRules;
import io.github.iamheonil.reviewagent.review.StepResults.VerifiedFindings;
import io.github.iamheonil.reviewagent.rules.Rule;
import io.github.iamheonil.reviewagent.rules.RuleRepository;
import io.github.iamheonil.reviewagent.rules.RuleRetriever;
import io.github.iamheonil.reviewagent.scm.ScmClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * PR 하나를 점검하는 순서.
 * FETCH_DIFF → RETRIEVE_RULES → JUDGE → VERIFY → PUBLISH
 * 각 단계 결과는 {@link StepStore} 에 저장되어, 실패 후 다시 돌 때 끝난 단계는 건너뛴다.
 */
@Component
public class ReviewPipeline {

    private static final Logger log = LoggerFactory.getLogger(ReviewPipeline.class);

    private final ScmClient scm;
    private final RuleRetriever retriever;
    private final RuleRepository rules;
    private final StandardsJudge judge;
    private final StepStore steps;
    private final ReviewProperties properties;

    public ReviewPipeline(ScmClient scm, RuleRetriever retriever, RuleRepository rules, StandardsJudge judge,
                          StepStore steps, ReviewProperties properties) {
        this.scm = scm;
        this.retriever = retriever;
        this.rules = rules;
        this.judge = judge;
        this.steps = steps;
        this.properties = properties;
    }

    public PublishResult run(ReviewJob job) {
        String ruleset = properties.rulesetFor(job.repository());

        DiffResult diff = steps.run(job.id(), "FETCH_DIFF", DiffResult.class, () -> fetchDiff(job));

        RetrievedRules retrieved = steps.run(job.id(), "RETRIEVE_RULES", RetrievedRules.class, () -> {
            Map<String, List<Rule>> byPath = new LinkedHashMap<>();
            for (FileDiff file : diff.files()) {
                byPath.put(file.path(), retriever.retrieve(ruleset, file, properties.topK()));
            }
            return new RetrievedRules(byPath);
        });

        JudgeResult judged = steps.run(job.id(), "JUDGE", JudgeResult.class, () -> {
            List<Finding> findings = new ArrayList<>();
            List<String> failed = new ArrayList<>();
            for (FileDiff file : diff.files()) {
                try {
                    findings.addAll(judge.judge(file, retrieved.byPath().getOrDefault(file.path(), List.of())));
                } catch (RuntimeException e) {
                    // 모델이 형식에 안 맞는 답을 주는 등 파일 하나 실패로 PR 전체를 막지 않는다
                    log.warn("작업 {} 파일 {} 판정 실패: {}", job.id(), file.path(), e.toString());
                    failed.add(file.path());
                }
            }
            if (!diff.files().isEmpty() && failed.size() == diff.files().size()) {
                throw new IllegalStateException("모든 파일 판정 실패 (모델 연결 확인 필요)");
            }
            return new JudgeResult(findings, failed);
        });

        VerifiedFindings verified = steps.run(job.id(), "VERIFY", VerifiedFindings.class,
                () -> CitationVerifier.verify(judged.findings(), diff.files(), retrieved.byPath()));

        return steps.run(job.id(), "PUBLISH", PublishResult.class, () -> {
            String body = ReportFormatter.format(ruleset, job.headSha(), diff, judged, verified, rules::find);
            String url = scm.upsertComment(job.repository(), job.prNumber(), ReportFormatter.MARKER, body);
            log.info("작업 {} 리포트 등록: {} (지적 {}건, 제외 {}건)", job.id(), url, verified.kept().size(), verified.dropped().size());
            return new PublishResult(url, verified.kept().size());
        });
    }

    private DiffResult fetchDiff(ReviewJob job) {
        List<FileDiff> all = UnifiedDiffParser.parse(scm.fetchDiff(job.repository(), job.prNumber()));
        List<FileDiff> reviewable = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        for (FileDiff file : all) {
            boolean codeFile = file.path().endsWith(".java") || file.layer() == Layer.MAPPER_XML;
            if (codeFile && reviewable.size() < properties.maxFiles()) {
                reviewable.add(file);
            } else {
                skipped.add(file.path());
            }
        }
        return new DiffResult(reviewable, skipped);
    }
}
