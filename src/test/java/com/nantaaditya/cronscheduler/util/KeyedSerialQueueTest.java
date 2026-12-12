package com.nantaaditya.cronscheduler.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

class KeyedSerialQueueTest {

  private final KeyedSerialQueue queue = new KeyedSerialQueue();
  private final List<String> events = new ArrayList<>();

  @Test
  void sameKeyWaits_otherKeyDoesNot() {
    Sinks.Empty<Void> first = Sinks.empty();
    queue.enqueue("a", first.asMono()).subscribe();
    queue.enqueue("a", Mono.fromRunnable(() -> events.add("a2"))).subscribe();
    queue.enqueue("b", Mono.fromRunnable(() -> events.add("b1"))).subscribe();

    assertEquals(List.of("b1"), events);
    first.tryEmitEmpty();
    assertEquals(List.of("b1", "a2"), events);
  }

  @Test
  void failedTask_doesNotBlockTheNext() {
    queue.enqueue("a", Mono.error(new IllegalStateException())).subscribe(null, error -> {});
    queue.enqueue("a", Mono.fromRunnable(() -> events.add("a2"))).subscribe();

    assertEquals(List.of("a2"), events);
  }
}
