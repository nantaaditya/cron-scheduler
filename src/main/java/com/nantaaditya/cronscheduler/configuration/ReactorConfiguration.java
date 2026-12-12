package com.nantaaditya.cronscheduler.configuration;

import org.quartz.JobExecutionContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import reactor.core.publisher.Sinks;

@Configuration
public class ReactorConfiguration {

  @Bean
  public Sinks.Many<JobExecutionContext> webClientJobSink() {
    return Sinks.many().unicast().onBackpressureBuffer();
  }
}
