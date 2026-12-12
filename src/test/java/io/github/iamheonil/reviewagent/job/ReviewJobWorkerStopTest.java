package io.github.iamheonil.reviewagent.job;

import java.util.Optional;

import org.junit.jupiter.api.Test;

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
}
