package io.github.iamheonil.reviewagent.job;

import java.util.Optional;

import io.github.iamheonil.reviewagent.ReviewProperties;
import io.github.iamheonil.reviewagent.review.ReviewPipeline;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReviewJobWorkerStopTest {

    @Test
    void 종료가_시작되면_새_작업을_꺼내지_않는다() {
        ReviewJobRepository jobs = mock(ReviewJobRepository.class);
        when(jobs.claimNext()).thenReturn(Optional.empty());
        new ReviewJobWorker(jobs, null, null).poll();
        verify(jobs).claimNext();

        ReviewJobRepository after = mock(ReviewJobRepository.class);
        ReviewJobWorker stopping = new ReviewJobWorker(after, null, null);
        stopping.stop();
        stopping.poll();
        verify(after, never()).claimNext();
    }

    @Test
    void 메모리가_모자라도_작업을_실패로_남긴다() {
        ReviewJobRepository jobs = mock(ReviewJobRepository.class);
        ReviewPipeline pipeline = mock(ReviewPipeline.class);
        ReviewProperties properties = mock(ReviewProperties.class);
        ReviewJob job = new ReviewJob(1, "acme/big", 7, "abc", 1);
        when(properties.maxAttempts()).thenReturn(3);
        doThrow(new OutOfMemoryError("Java heap space")).when(pipeline).run(job);

        new ReviewJobWorker(jobs, pipeline, properties).process(job);

        verify(jobs).markFailed(job, "java.lang.OutOfMemoryError: Java heap space", 3);
    }
}
