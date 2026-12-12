package com.nantaaditya.cronscheduler.util;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

/**
 * Runs tasks sharing a key one at a time, in subscription order. Tasks with different keys run
 * concurrently. The queue lives in memory and is not bounded.
 */
public class KeyedSerialQueue {

  private final Map<String, Mono<Void>> tails = new ConcurrentHashMap<>();

  public <T> Mono<T> enqueue(String key, Mono<T> task) {
    return Mono.defer(() -> {
      Sinks.Empty<Void> done = Sinks.empty();
      Mono<Void> tail = done.asMono();
      Mono<Void> previous = tails.put(key, tail);
      Mono<T> turn = previous == null ? task : previous.then(task);

      return turn.doFinally(signal -> {
        done.tryEmitEmpty();
        tails.remove(key, tail);
      });
    });
  }
}
