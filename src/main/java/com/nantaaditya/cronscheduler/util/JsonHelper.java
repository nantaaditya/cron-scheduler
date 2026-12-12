package com.nantaaditya.cronscheduler.util;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import io.r2dbc.postgresql.codec.Json;
import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.util.StringUtils;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class JsonHelper {

  // Jackson 3 ships java.time support, so no extra module is registered.
  private static final ObjectMapper objectMapper = JsonMapper.builder().build();

  public static Json toJson(Object object) {
    if (object == null) return null;
    String jsonString = objectMapper.writeValueAsString(object);
    return Json.of(jsonString);
  }

  public static Json toJson(Map<String, Object> json) {
    if (json == null || json.isEmpty()) return null;
    String jsonString = objectMapper.writeValueAsString(json);
    return Json.of(jsonString);
  }

  public static String toJsonString(Object object) {
    if (object == null) return null;
    return objectMapper.writeValueAsString(object);
  }

  public static Map<String, String> fromJson(Json json) {
    return fromJson(json, new TypeReference<Map<String, String>>() {});
  }

  public static <T> T fromJson(Json json, TypeReference<T> typeReference) {
    if (json == null || !StringUtils.hasLength(json.asString())) return null;
    return objectMapper.readValue(json.asString(), typeReference);
  }

  public static <T> T fromJson(String json, Class<T> modelClass) {
    if (!StringUtils.hasLength(json)) return null;
    return objectMapper.readValue(json, modelClass);
  }

  public static <T> T fromJson(String json, TypeReference<T> typeReference) {
    if (!StringUtils.hasLength(json)) return null;
    return objectMapper.readValue(json, typeReference);
  }

  public static <T> T convert(Object source, TypeReference<T> typeReference) {
    if (source == null) return null;
    return objectMapper.convertValue(source, typeReference);
  }

  public static <T> T convert(byte[] source, TypeReference<T> typeReference) {
    if (source == null || source.length == 0) return null;
    return objectMapper.readValue(source, typeReference);
  }
}
