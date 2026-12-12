package com.nantaaditya.cronscheduler.service;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.nantaaditya.cronscheduler.repository.ClientRequestRepository;
import com.nantaaditya.cronscheduler.repository.CustomClientRequestRepository;
import com.nantaaditya.cronscheduler.repository.CustomJobExecutorRepository;
import com.nantaaditya.cronscheduler.repository.JobExecutorRepository;
import com.nantaaditya.cronscheduler.util.QuartzUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class JobExecutorServiceDeleteTest {

  private final JobExecutorRepository jobExecutorRepository = mock(JobExecutorRepository.class);
  private final QuartzUtil quartzUtil = mock(QuartzUtil.class);

  private final JobExecutorService service = new JobExecutorServiceImpl(jobExecutorRepository,
      mock(ClientRequestRepository.class), mock(CustomClientRequestRepository.class),
      mock(CustomJobExecutorRepository.class), quartzUtil, mock(TransactionalOperator.class));

  @BeforeEach
  void setUp() {
    when(jobExecutorRepository.existsById("executor")).thenReturn(Mono.just(true));
  }

  @Test
  void deleteById_returnsTrueAndRemovesJob() {
    when(jobExecutorRepository.deleteById("executor")).thenReturn(Mono.empty());

    StepVerifier.create(service.deleteById("executor"))
        .expectNext(true)
        .verifyComplete();

    verify(quartzUtil).removeJob("executor");
  }

  @Test
  void deleteById_failure_keepsScheduledJob() {
    when(jobExecutorRepository.deleteById("executor"))
        .thenReturn(Mono.error(new IllegalStateException("db down")));

    StepVerifier.create(service.deleteById("executor"))
        .verifyError(IllegalStateException.class);

    verify(quartzUtil, never()).removeJob("executor");
  }
}
