package io.github.iamheonil.reviewagent.job;

import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.Optional;

import io.github.iamheonil.reviewagent.ReviewProperties;
import io.github.iamheonil.reviewagent.review.ReviewPipeline;
import io.github.iamheonil.reviewagent.review.SupersededException;
import jakarta.annotation.PreDestroy;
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

    /** 종료 중이면 새 작업을 꺼내지 않는다. 꺼낸 채 죽으면 그 작업이 10분 동안 RUNNING 으로 남는다 */
    private volatile boolean stopping;

    @Scheduled(fixedDelayString = "${review.poll-interval:5s}")
    public void poll() {
        Optional<ReviewJob> next;
        while (!stopping && (next = jobs.claimNext()).isPresent()) {
            process(next.get());
        }
    }

    /**
     * 서버가 내려가기 시작할 때(docker stop) 제일 먼저 불린다. 스케줄러·빈 정리보다 앞서야 그 사이에 새 작업을 안 꺼낸다.
     * 하던 작업은 스케줄러가 끝날 때까지 기다려 준다 (application.yml 의 spring.task.scheduling.shutdown).
     */
    @org.springframework.context.event.EventListener(org.springframework.context.event.ContextClosedEvent.class)
    void stop() {
        stopping = true;
        log.info("서버 종료: 하던 리뷰까지만 끝내고 새 작업은 꺼내지 않습니다");
    }

    /** 작업 하나를 도는 동안 1분마다 "아직 일하는 중"을 남긴다. 로컬 모델은 파일당 1~2분이라 리뷰가 10분을 쉽게 넘긴다. */
    static final Duration HEARTBEAT = Duration.ofMinutes(1);

    private final ScheduledExecutorService heartbeat = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "review-job-heartbeat");
        t.setDaemon(true);
        return t;
    });

    public void process(ReviewJob job) {
        ScheduledFuture<?> beat = heartbeat.scheduleAtFixedRate(() -> {
            try {
                if (!jobs.touch(job)) {
                    log.warn("작업 {} 을 더 이상 잡고 있지 않습니다 (다른 워커가 다시 꺼냄). 결과는 반영되지 않습니다", job.id());
                }
            } catch (RuntimeException e) {
                log.debug("작업 {} heartbeat 실패", job.id(), e);
            }
        }, HEARTBEAT.toMillis(), HEARTBEAT.toMillis(), TimeUnit.MILLISECONDS);
        try {
            pipeline.run(job);
            jobs.markDone(job);
        } catch (SupersededException e) {
            log.info("작업 {} 멈춤: {}", job.id(), e.getMessage());
            jobs.markSuperseded(job, e.getMessage());
        } catch (RuntimeException | Error e) {
            // 메모리 부족(Error)도 실패로 남긴다. 안 남기면 RUNNING 인 채로 있다가 10분마다 끝없이 다시 돈다
            log.warn("작업 {} 실패 (시도 {}/{}): {}", job.id(), job.attempts(), properties.maxAttempts(), e.toString());
            jobs.markFailed(job, e.toString(), properties.maxAttempts());
        } finally {
            beat.cancel(false);
        }
    }

    @PreDestroy
    void shutdownHeartbeat() {
        heartbeat.shutdownNow();
    }
}
