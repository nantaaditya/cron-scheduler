package com.nantaaditya.cronscheduler.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.nantaaditya.cronscheduler.entity.ClientRequest;
import com.nantaaditya.cronscheduler.entity.JobExecutor;
import com.nantaaditya.cronscheduler.repository.ClientRequestRepository;
import com.nantaaditya.cronscheduler.repository.CustomClientRequestRepository;
import com.nantaaditya.cronscheduler.repository.JobExecutorRepository;
import com.nantaaditya.cronscheduler.util.QuartzUtil;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class ClientRequestServiceDeleteTest {

  private final ClientRequestRepository clientRequestRepository = mock(ClientRequestRepository.class);
  private final JobExecutorRepository jobExecutorRepository = mock(JobExecutorRepository.class);
  private final CustomClientRequestRepository customRepository = mock(CustomClientRequestRepository.class);
  private final QuartzUtil quartzUtil = mock(QuartzUtil.class);
  private final TransactionalOperator transactionalOperator = mock(TransactionalOperator.class);

  private final ClientRequestService service = new ClientRequestServiceImpl(
      clientRequestRepository, jobExecutorRepository, customRepository, quartzUtil, transactionalOperator);

  @BeforeEach
  void setUp() {
    ClientRequest clientRequest = ClientRequest.builder()
        .id("client")
        .jobExecutors(List.of(JobExecutor.builder().id("executor").build()))
        .build();

    when(clientRequestRepository.existsById("client")).thenReturn(Mono.just(true));
    when(customRepository.findClientRequestAndJobExecutorsById("client"))
        .thenReturn(Mono.just(clientRequest));
    when(transactionalOperator.transactional(any(Mono.class)))
        .thenAnswer(invocation -> invocation.getArgument(0));
    when(clientRequestRepository.deleteById("client")).thenReturn(Mono.empty());
  }

  @Test
  void delete_completesOnlyAfterAllRowsAreDeleted() {
    AtomicBoolean executorsDeleted = new AtomicBoolean();
    when(jobExecutorRepository.deleteByIdIn(anyList())).thenReturn(
        Mono.delay(Duration.ofMillis(100))
            .doOnNext(tick -> executorsDeleted.set(true))
            .then());

    StepVerifier.create(service.delete("client"))
        .expectNext(true)
        .then(() -> Assertions.assertTrue(executorsDeleted.get(), "job executors were not deleted"))
        .verifyComplete();

    verify(quartzUtil).removeJobs(List.of("executor"));
  }

  @Test
  void delete_propagatesFailureAndKeepsScheduledJobs() {
    when(jobExecutorRepository.deleteByIdIn(anyList()))
        .thenReturn(Mono.error(new IllegalStateException("db down")));

    StepVerifier.create(service.delete("client"))
        .verifyError(IllegalStateException.class);

    verify(quartzUtil, never()).removeJobs(any());
  }
}
