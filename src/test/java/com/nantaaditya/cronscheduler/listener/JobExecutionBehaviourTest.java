package com.nantaaditya.cronscheduler.listener;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import com.github.tomakehurst.wiremock.stubbing.ServeEvent;
import com.nantaaditya.cronscheduler.controller.BaseController;
import com.nantaaditya.cronscheduler.entity.ClientRequest;
import com.nantaaditya.cronscheduler.entity.JobExecutor;
import com.nantaaditya.cronscheduler.entity.JobHistory;
import com.nantaaditya.cronscheduler.model.request.UpdateJobExecutorRequestDTO;
import com.nantaaditya.cronscheduler.repository.ClientRequestRepository;
import com.nantaaditya.cronscheduler.repository.JobExecutorRepository;
import com.nantaaditya.cronscheduler.repository.JobHistoryRepository;
import com.nantaaditya.cronscheduler.service.JobExecutorService;
import com.nantaaditya.cronscheduler.util.JsonHelper;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@WireMockTest
class JobExecutionBehaviourTest extends BaseController {

  @Autowired
  private ClientRequestRepository clientRequestRepository;

  @Autowired
  private JobExecutorRepository jobExecutorRepository;

  @Autowired
  private JobHistoryRepository jobHistoryRepository;

  @Autowired
  private JobExecutorService jobExecutorService;

  @Test
  void errorResponse_isRecordedAsFailed(WireMockRuntimeInfo wireMock) {
    stubFor(get(urlPathEqualTo("/job")).willReturn(aResponse().withStatus(500)));
    JobExecutor executor = createExecutor(saveClient(wireMock, 0));

    jobExecutorService.run(executor.getId()).block();

    awaitStatuses(executor.getId(), "FAILED");
  }

  @Test
  void clientTimeout_isApplied(WireMockRuntimeInfo wireMock) {
    stubFor(get(urlPathEqualTo("/job")).willReturn(aResponse().withFixedDelay(2000)));
    JobExecutor executor = createExecutor(saveClient(wireMock, 300));

    jobExecutorService.run(executor.getId()).block();

    awaitStatuses(executor.getId(), "FAILED");
  }

  @Test
  void runsOfOneExecutor_waitForThePreviousOne(WireMockRuntimeInfo wireMock) {
    stubFor(get(urlPathEqualTo("/job")).willReturn(aResponse().withFixedDelay(1000)));
    JobExecutor executor = createExecutor(saveClient(wireMock, 0));

    jobExecutorService.run(executor.getId()).block();
    await().until(() -> requests(wireMock) == 1);
    jobExecutorService.run(executor.getId()).block();

    awaitStatuses(executor.getId(), "FINISH", "FINISH");
    List<ServeEvent> events = wireMock.getWireMock().getServeEvents();
    long gap = Math.abs(events.get(0).getRequest().getLoggedDate().getTime()
        - events.get(1).getRequest().getLoggedDate().getTime());
    assertTrue(gap >= 900, "second call started " + gap + "ms after the first");
  }

  @Test
  void sameHost_eachClientKeepsItsOwnTimeout(WireMockRuntimeInfo wireMock) {
    stubFor(get(urlPathEqualTo("/job")).willReturn(aResponse().withFixedDelay(1000)));
    JobExecutor impatient = createExecutor(saveClient(wireMock, 300));
    JobExecutor patient = createExecutor(saveClient(wireMock, 4000));

    jobExecutorService.run(impatient.getId()).block();
    jobExecutorService.run(patient.getId()).block();

    awaitStatuses(impatient.getId(), "FAILED");
    awaitStatuses(patient.getId(), "FINISH");
  }

  @Test
  void update_movesExecutorToRequestedClient(WireMockRuntimeInfo wireMock) {
    JobExecutor executor = createExecutor(saveClient(wireMock, 0));
    ClientRequest target = saveClient(wireMock, 0);

    jobExecutorService.update(UpdateJobExecutorRequestDTO.builder()
        .jobExecutorId(executor.getId())
        .clientId(target.getId())
        .cronTriggerExpression("0 0/10 0 ? * * *")
        .enable(false)
        .build()
    ).block();

    JobExecutor updated = jobExecutorRepository.findById(executor.getId()).block();
    assertEquals(target.getId(), updated.getClientId());
    assertTrue(updated.getJobData().asString().contains(target.getId()));
  }

  private int requests(WireMockRuntimeInfo wireMock) {
    return wireMock.getWireMock().getServeEvents().size();
  }

  private void awaitStatuses(String executorId, String... expected) {
    await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertEquals(
        List.of(expected),
        jobHistoryRepository.findAll()
            .filter(history -> executorId.equals(history.getJobExecutorId()))
            .map(JobHistory::getStatus)
            .collectList()
            .block()));
  }

  private ClientRequest saveClient(WireMockRuntimeInfo wireMock, int timeoutInMillis) {
    String id = UUID.randomUUID().toString();
    return clientRequestRepository.save(ClientRequest.builder()
        .id(id)
        .clientName(id)
        .httpMethod("GET")
        .baseUrl(wireMock.getHttpBaseUrl())
        .apiPath("/job")
        .headers(JsonHelper.toJson((Object) Map.of("Accept", List.of("*/*"))))
        .timeoutInMillis(timeoutInMillis)
        .build()
    ).block();
  }

  private JobExecutor createExecutor(ClientRequest client) {
    String id = UUID.randomUUID().toString();
    JobExecutor executor = JobExecutor.builder()
        .id(id)
        .clientId(client.getId())
        .jobName(id)
        .jobGroup("WebClientJobGroup")
        .triggerCron("0 0/10 0 ? * * *")
        .active(false)
        .build();
    executor.putJobDataMap(client);
    return jobExecutorRepository.save(executor).block();
  }
}
