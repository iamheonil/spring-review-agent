package io.github.iamheonil.reviewagent.job;

import java.util.Optional;

import io.github.iamheonil.reviewagent.ReviewProperties;
import io.github.iamheonil.reviewagent.review.ReviewPipeline;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 큐에서 작업을 꺼내 리뷰 파이프라인을 돌린다. */
@Component
@ConditionalOnProperty(prefix = "review.worker", name = "enabled", havingValue = "true", matchIfMissing = true)
public class ReviewJobWorker {

    private static final Logger log = LoggerFactory.getLogger(ReviewJobWorker.class);

    private final ReviewJobRepository jobs;
    private final ReviewPipeline pipeline;
    private final ReviewProperties properties;

    public ReviewJobWorker(ReviewJobRepository jobs, ReviewPipeline pipeline, ReviewProperties properties) {
        this.jobs = jobs;
        this.pipeline = pipeline;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${review.poll-interval:5s}")
    public void poll() {
        Optional<ReviewJob> next;
        while ((next = jobs.claimNext()).isPresent()) {
            process(next.get());
        }
    }

    void process(ReviewJob job) {
        try {
            pipeline.run(job);
            jobs.markDone(job.id());
        } catch (RuntimeException e) {
            log.warn("작업 {} 실패 (시도 {}/{}): {}", job.id(), job.attempts(), properties.maxAttempts(), e.toString());
            jobs.markFailed(job, e.toString(), properties.maxAttempts());
        }
    }
}
