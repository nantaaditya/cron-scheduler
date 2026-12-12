package com.nantaaditya.cronscheduler.util;

import com.nantaaditya.cronscheduler.model.constant.InvalidParameterException;
import java.util.List;
import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import reactor.core.publisher.Mono;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class ParameterGuard {

  public static Mono<Boolean> require(Mono<Boolean> condition, String field, String violation) {
    return condition.handle((met, sink) -> {
      if (met.booleanValue()) {
        sink.next(Boolean.TRUE);
      } else {
        sink.error(new InvalidParameterException(Map.of(field, List.of(violation)), "invalid parameter"));
      }
    });
  }
}
