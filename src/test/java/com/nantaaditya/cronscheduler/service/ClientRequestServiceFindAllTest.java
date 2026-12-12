package com.nantaaditya.cronscheduler.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.nantaaditya.cronscheduler.repository.ClientRequestRepository;
import com.nantaaditya.cronscheduler.repository.CustomClientRequestRepository;
import com.nantaaditya.cronscheduler.repository.JobExecutorRepository;
import com.nantaaditya.cronscheduler.util.QuartzUtil;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.transaction.reactive.TransactionalOperator;
import reactor.core.publisher.Flux;

class ClientRequestServiceFindAllTest {

  @Test
  void findAll_sortsByCreationOldestFirst() {
    ClientRequestRepository repository = mock(ClientRequestRepository.class);
    when(repository.findBy(any(Pageable.class))).thenReturn(Flux.empty());
    ClientRequestService service = new ClientRequestServiceImpl(repository,
        mock(JobExecutorRepository.class), mock(CustomClientRequestRepository.class),
        mock(QuartzUtil.class), mock(TransactionalOperator.class));

    service.findAll(0, 10).block();

    ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
    verify(repository).findBy(pageable.capture());
    assertEquals(Sort.by(Sort.Direction.ASC, "createdDate", "createdTime"),
        pageable.getValue().getSort());
  }
}
