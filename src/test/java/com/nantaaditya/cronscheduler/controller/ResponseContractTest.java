package com.nantaaditya.cronscheduler.controller;

import com.nantaaditya.cronscheduler.model.request.CreateClientRequestDTO;
import com.nantaaditya.cronscheduler.model.request.CreateJobExecutorRequestDTO;
import com.nantaaditya.cronscheduler.model.request.UpdateClientRequestDTO;
import com.nantaaditya.cronscheduler.repository.ClientRequestRepository;
import com.nantaaditya.cronscheduler.repository.JobExecutorRepository;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.reactive.server.WebTestClient.BodyContentSpec;

class ResponseContractTest extends BaseController {

  private static final String NAME = "contract-client";

  @Autowired
  private ClientRequestRepository clientRequestRepository;

  @Autowired
  private JobExecutorRepository jobExecutorRepository;

  private String clientId;
  private String executorId;

  @BeforeEach
  void setUp() {
    webTestClient.post().uri("/api/client_request").bodyValue(createClient()).exchange()
        .expectStatus().isOk();
    clientId = clientRequestRepository.findAll()
        .filter(client -> NAME.equals(client.getClientName()))
        .blockFirst().getId();

    webTestClient.post().uri("/api/job_executor")
        .bodyValue(CreateJobExecutorRequestDTO.builder()
            .clientId(clientId)
            .jobName("contract-job")
            .cronTriggerExpression("0 0/10 0 ? * * *")
            .enable(false)
            .build())
        .exchange()
        .expectStatus().isOk();
    executorId = jobExecutorRepository.findAll()
        .filter(executor -> clientId.equals(executor.getClientId()))
        .blockFirst().getId();
  }

  @AfterEach
  void tearDown() {
    jobExecutorRepository.deleteById(executorId).block();
    clientRequestRepository.deleteById(clientId).block();
  }

  @ParameterizedTest
  @CsvSource({
      "GET, /api/client_request/missing, clientId",
      "DELETE, /api/client_request/missing, clientId",
      "GET, /api/job_executor/missing, id",
      "DELETE, /api/job_executor/missing, id",
      "PUT, /api/job_executor/missing/_toggle/true, id",
      "GET, /api/job_executor/missing/_run, id"
  })
  void missingRecord_returnsNotExists(String method, String uri, String field) {
    webTestClient.method(HttpMethod.valueOf(method)).uri(uri).exchange()
        .expectStatus().isBadRequest()
        .expectBody()
        .jsonPath("$.errors." + field + "[0]").isEqualTo("NotExists");
  }

  @Test
  void createDuplicateClient_returnsAlreadyExists() {
    webTestClient.post().uri("/api/client_request").bodyValue(createClient()).exchange()
        .expectStatus().isBadRequest()
        .expectBody()
        .jsonPath("$.errors.clientName[0]").isEqualTo("AlreadyExists");
  }

  @Test
  void updateUnknownClient_returnsNotExists() {
    webTestClient.put().uri("/api/client_request").bodyValue(updateClient("unknown")).exchange()
        .expectStatus().isBadRequest()
        .expectBody()
        .jsonPath("$.errors.clientName[0]").isEqualTo("NotExists");
  }

  @Test
  void updateClient_returnsUpdatedClient() {
    webTestClient.put().uri("/api/client_request").bodyValue(updateClient(NAME)).exchange()
        .expectStatus().isOk()
        .expectBody()
        .jsonPath("$.data.id").isEqualTo(clientId)
        .jsonPath("$.data.timeoutInMillis").isEqualTo(9000);
  }

  @Test
  void findClient_returnsAllFields() {
    assertClient(get("/api/client_request/" + clientId), "$.data");
  }

  @Test
  void findAllClients_returnsAllFields() {
    assertClient(get("/api/client_request?size=100"), "$.data[-1:]");
  }

  @Test
  void findToggleAndRunExecutor() {
    get("/api/job_executor/" + executorId)
        .jsonPath("$.data.jobExecutorId").isEqualTo(executorId)
        .jsonPath("$.data.clientRequest.id").isEqualTo(clientId)
        .jsonPath("$.data.enable").isEqualTo(false);

    webTestClient.put().uri("/api/job_executor/" + executorId + "/_toggle/false").exchange()
        .expectStatus().isOk()
        .expectBody()
        .jsonPath("$.data.jobExecutorId").isEqualTo(executorId)
        .jsonPath("$.data.clientRequest.id").isEqualTo(clientId);

    get("/api/job_executor/" + executorId + "/_run")
        .jsonPath("$.data").isEqualTo(true);
  }

  private BodyContentSpec get(String uri) {
    return webTestClient.get().uri(uri).exchange().expectStatus().isOk().expectBody();
  }

  private void assertClient(BodyContentSpec body, String path) {
    body.jsonPath(path + ".clientName").isEqualTo(NAME)
        .jsonPath(path + ".queryParams.size").isEqualTo("5")
        .jsonPath(path + ".headers.Accept[0]").isEqualTo("application/json")
        .jsonPath(path + ".payload").isEqualTo("{\"key\": \"value\"}")
        .jsonPath(path + ".timeoutInMillis").isEqualTo(3000);
  }

  private CreateClientRequestDTO createClient() {
    return CreateClientRequestDTO.builder()
        .clientName(NAME)
        .httpMethod("GET")
        .baseUrl("http://localhost")
        .apiPath("/")
        .queryParams(Map.of("size", "5"))
        .headers(Map.of("Accept", List.of("application/json")))
        .payload(Map.of("key", "value"))
        .timeoutInMillis(3000)
        .build();
  }

  private UpdateClientRequestDTO updateClient(String name) {
    return UpdateClientRequestDTO.builder()
        .clientName(name)
        .httpMethod("GET")
        .baseUrl("http://localhost")
        .apiPath("/")
        .headers(Map.of("Accept", List.of("application/json")))
        .timeoutInMillis(9000)
        .build();
  }
}
