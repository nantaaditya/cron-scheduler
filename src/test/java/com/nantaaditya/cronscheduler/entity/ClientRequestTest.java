package com.nantaaditya.cronscheduler.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.core.type.TypeReference;
import com.nantaaditya.cronscheduler.util.JsonHelper;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ClientRequestTest {

  @Test
  void getFullApiPath_substitutesPathParams() {
    ClientRequest clientRequest = ClientRequest.builder()
        .apiPath("/users/{userId}/orders/{orderId}")
        .pathParams(JsonHelper.toJson((Object) Map.of("userId", "7", "orderId", "42")))
        .build();

    assertEquals("/users/7/orders/42", clientRequest.getFullApiPath());
    assertEquals("/users/{userId}/orders/{orderId}", clientRequest.getApiPath());
  }

  @Test
  void getFullApiPath_withoutPathParams_returnsApiPath() {
    assertEquals("/users", ClientRequest.builder().apiPath("/users").build().getFullApiPath());
  }

  @Test
  void fromJobData_restoresWhatWasStoredInTheJob() {
    ClientRequest original = ClientRequest.builder()
        .id("client")
        .clientName("name")
        .httpMethod("POST")
        .baseUrl("http://localhost")
        .apiPath("/users/{id}")
        .pathParams(JsonHelper.toJson((Object) Map.of("id", "7")))
        .queryParams(JsonHelper.toJson((Object) Map.of("size", "5")))
        .headers(JsonHelper.toJson((Object) Map.of("Accept", List.of("*/*"))))
        .payload(JsonHelper.toJson((Object) Map.of("key", "value")))
        .timeoutInMillis(1500)
        .build();
    Map<String, Object> stored = JsonHelper.fromJson(JsonHelper.toJsonString(original),
        new TypeReference<Map<String, Object>>() {});

    ClientRequest restored = ClientRequest.fromJobData(stored);

    assertEquals("name", restored.getClientName());
    assertEquals("POST", restored.getHttpMethod());
    assertEquals("http://localhost", restored.getBaseUrl());
    assertEquals("/users/{id}", restored.getApiPath());
    assertEquals(Map.of("id", "7"), restored.getPathParams());
    assertEquals(Map.of("size", "5"), restored.getQueryParams());
    assertEquals(Map.of("Accept", List.of("*/*")), restored.getHeaders());
    assertEquals(Map.of("key", "value"), restored.getPayload());
    assertEquals(1500, restored.getTimeoutInMillis());
  }

  @Test
  void fromJobData_withoutOptionalParts_leavesThemEmpty() {
    ClientRequest restored = ClientRequest.fromJobData(Map.of("httpMethod", "GET"));

    assertEquals(0, restored.getTimeoutInMillis());
    assertEquals(null, restored.getPathParams());
    assertEquals(null, restored.getPayload());
  }
}
