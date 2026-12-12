package com.nantaaditya.cronscheduler.service;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.nantaaditya.cronscheduler.entity.JobHistory;
import com.nantaaditya.cronscheduler.entity.JobHistoryDetail;
import com.nantaaditya.cronscheduler.repository.CustomJobHistoryRepository;
import com.nantaaditya.cronscheduler.repository.JobHistoryDetailRepository;
import com.nantaaditya.cronscheduler.repository.JobHistoryRepository;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class JobHistoryServiceImplTest {

  private final CustomJobHistoryRepository customRepository = mock(CustomJobHistoryRepository.class);

  private final JobHistoryService service = new JobHistoryServiceImpl(customRepository,
      mock(JobHistoryRepository.class), mock(JobHistoryDetailRepository.class),
      mock(TransactionalOperator.class));

  @Test
  void findAll_historyWithoutDetail_returnsNullResult() {
    JobHistory runningJob = JobHistory.builder()
        .id("history")
        .jobHistoryDetail(new JobHistoryDetail())
        .build();
    when(customRepository.findAll(0, 10)).thenReturn(Mono.just(List.of(runningJob)));

    StepVerifier.create(service.findAll(0, 10))
        .assertNext(responses -> {
          assertNull(responses.get(0).getClientRequest());
          assertNull(responses.get(0).getResult());
        })
        .verifyComplete();
  }
}
