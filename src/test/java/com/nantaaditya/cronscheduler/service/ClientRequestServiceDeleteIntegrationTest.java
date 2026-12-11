package com.nantaaditya.cronscheduler.service;

import static org.junit.jupiter.api.Assertions.assertFalse;

import com.nantaaditya.cronscheduler.controller.BaseController;
import com.nantaaditya.cronscheduler.entity.ClientRequest;
import com.nantaaditya.cronscheduler.entity.JobExecutor;
import com.nantaaditya.cronscheduler.repository.ClientRequestRepository;
import com.nantaaditya.cronscheduler.repository.JobExecutorRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class ClientRequestServiceDeleteIntegrationTest extends BaseController {

  @Autowired
  private ClientRequestService clientRequestService;

  @Autowired
  private ClientRequestRepository clientRequestRepository;

  @Autowired
  private JobExecutorRepository jobExecutorRepository;

  @Test
  void delete_removesClientAndItsExecutors() {
    saveClient("b3-client");
    saveExecutor("b3-executor-1", "b3-client");
    saveExecutor("b3-executor-2", "b3-client");

    clientRequestService.delete("b3-client").block();

    assertFalse(clientRequestRepository.existsById("b3-client").block());
    assertFalse(jobExecutorRepository.existsById("b3-executor-1").block());
    assertFalse(jobExecutorRepository.existsById("b3-executor-2").block());
  }

  @Test
  void delete_removesClientWithoutExecutors() {
    saveClient("b3-lonely");

    clientRequestService.delete("b3-lonely").block();

    assertFalse(clientRequestRepository.existsById("b3-lonely").block());
  }

  private void saveClient(String id) {
    clientRequestRepository.save(ClientRequest.builder()
        .id(id)
        .clientName(id)
        .httpMethod("GET")
        .baseUrl("http://localhost")
        .apiPath("/")
        .build()
    ).block();
  }

  private void saveExecutor(String id, String clientId) {
    jobExecutorRepository.save(JobExecutor.builder()
        .id(id)
        .clientId(clientId)
        .jobName(id)
        .jobGroup("WebClientJobGroup")
        .triggerCron("0 0/10 0 ? * * *")
        .active(false)
        .build()
    ).block();
  }
}
