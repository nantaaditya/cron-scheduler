package com.nantaaditya.cronscheduler.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import tools.jackson.core.type.TypeReference;
import io.r2dbc.postgresql.codec.Json;
import java.util.Map;
import org.junit.jupiter.api.Test;

class JsonHelperTest {

  @Test
  void toJsonStringReturnsNullForNullObject() {
    assertNull(JsonHelper.toJsonString(null));
  }

  @Test
  void toJsonStringSerializesObject() {
    assertEquals("{\"k\":\"v\"}", JsonHelper.toJsonString(Map.of("k", "v")));
  }

  @Test
  void toJsonReturnsNullForNullObject() {
    assertNull(JsonHelper.toJson(null));
  }

  @Test
  void toJsonWrapsSerializedObject() {
    Json json = JsonHelper.toJson(Map.of("k", "v"));
    assertEquals("{\"k\":\"v\"}", json.asString());
  }

  @Test
  void fromJsonStringReturnsNullForNullOrBlankString() {
    Json json = null;
    assertNull(JsonHelper.fromJson(json, new TypeReference<Map<String, Object>>() {}));
  }

  @Test
  void fromJsonStringParsesValidJson() {
    Json json = Json.of("{\"k\":\"v\"}");
    Map<String, Object> result = JsonHelper.fromJson(json, new TypeReference<Map<String, Object>>() {});
    assertEquals(Map.of("k", "v"), result);
  }

  @Test
  void fromJsonJsonReturnsNullForNullOrBlankJson() {
    assertNull(JsonHelper.fromJson((Json) null, new TypeReference<Map<String, Object>>() {}));
    assertNull(JsonHelper.fromJson(Json.of(""), new TypeReference<Map<String, Object>>() {}));
  }

  @Test
  void fromJsonJsonParsesValidJson() {
    Map<String, Object> result = JsonHelper.fromJson(Json.of("{\"k\":\"v\"}"), new TypeReference<Map<String, Object>>() {});
    assertEquals(Map.of("k", "v"), result);
  }

  @Test
  void roundTrip_keepsNestedStructureAndNumberTypes() {
    Map<String, Object> payload = Map.of(
        "msg", "hi",
        "count", 3,
        "big", 5_000_000_000L,
        "ratio", 1.5,
        "flag", true,
        "nested", Map.of("items", java.util.List.of(1, 2, 3)));

    Map<String, Object> result =
        JsonHelper.fromJson(JsonHelper.toJson(payload), new TypeReference<Map<String, Object>>() {});

    assertEquals(payload, result);
    assertEquals(Integer.class, result.get("count").getClass());
    assertEquals(Long.class, result.get("big").getClass());
    assertEquals(Double.class, result.get("ratio").getClass());
  }
}
