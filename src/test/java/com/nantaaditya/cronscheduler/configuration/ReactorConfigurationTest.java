package com.nantaaditya.cronscheduler.configuration;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.ref.WeakReference;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.quartz.JobExecutionContext;
import reactor.core.publisher.Sinks;

class ReactorConfigurationTest {

  private final Sinks.Many<JobExecutionContext> sink =
      new ReactorConfiguration().webClientJobSink();

  @Test
  void webClientJobSink_releasesDeliveredEvents() {
    AtomicInteger received = new AtomicInteger();
    sink.asFlux().subscribe(event -> received.incrementAndGet());

    WeakReference<JobExecutionContext> reference = emitEvent();

    assertEquals(1, received.get());
    await().atMost(Duration.ofSeconds(5)).until(() -> {
      System.gc();
      return reference.get() == null;
    });
  }

  @Test
  void webClientJobSink_keepsEventsEmittedBeforeSubscription() {
    int total = 1000;
    for (int i = 0; i < total; i++) {
      emitEvent();
    }

    AtomicInteger received = new AtomicInteger();
    sink.asFlux().subscribe(event -> received.incrementAndGet());

    assertEquals(total, received.get());
  }

  private WeakReference<JobExecutionContext> emitEvent() {
    JobExecutionContext event = (JobExecutionContext) Proxy.newProxyInstance(
        getClass().getClassLoader(),
        new Class<?>[] {JobExecutionContext.class},
        (proxy, method, args) -> null);
    sink.tryEmitNext(event).orThrow();
    return new WeakReference<>(event);
  }
}
