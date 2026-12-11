package com.nantaaditya.cronscheduler.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.nantaaditya.cronscheduler.util.JsonHelper;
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
}
