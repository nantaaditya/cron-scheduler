package com.nantaaditya.cronscheduler.listener;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.nantaaditya.cronscheduler.entity.JobHistory;
import com.nantaaditya.cronscheduler.model.constant.JobDataMapKey;
import com.nantaaditya.cronscheduler.properties.JobProperties;
import com.nantaaditya.cronscheduler.repository.JobHistoryRepository;
import com.nantaaditya.cronscheduler.service.NoOpNotificationCallbackImpl;
import com.nantaaditya.cronscheduler.util.ReactorEventBus;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.quartz.JobDataMap;
import org.quartz.JobExecutionContext;
import org.springframework.test.util.ReflectionTestUtils;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

class WebClientJobListenerStuckQueryTest {

  @Test
  void queryThatNeverReturns_doesNotBlockTheNextRunOfTheExecutor() {
    Sinks.Many<JobExecutionContext> sink = Sinks.many().unicast().onBackpressureBuffer();
    JobHistoryRepository repository = mock(JobHistoryRepository.class);
    when(repository.save(any(JobHistory.class))).thenReturn(Mono.never());

    JobProperties jobProperties = new JobProperties();
    jobProperties.setWebClient(new JobProperties.WebClient());

    WebClientJobListener listener = new WebClientJobListener();
    ReflectionTestUtils.setField(listener, "webClientJobSink", sink);
    ReflectionTestUtils.setField(listener, "reactorEventBus", new ReactorEventBus());
    ReflectionTestUtils.setField(listener, "requestCaller",
        new JobRequestCaller(jobProperties, new NoOpNotificationCallbackImpl(), null, "test-client"));
    ReflectionTestUtils.setField(listener, "jobHistoryRepository", repository);
    ReflectionTestUtils.setField(listener, "notificationCallback", new NoOpNotificationCallbackImpl());
    listener.webClientJob();

    sink.tryEmitNext(event());
    sink.tryEmitNext(event());

    verify(repository, timeout(15_000).times(2)).save(any(JobHistory.class));
  }

  private JobExecutionContext event() {
    JobExecutionContext context = mock(JobExecutionContext.class);
    when(context.getMergedJobDataMap()).thenReturn(new JobDataMap(Map.of(
        JobDataMapKey.JOB_EXECUTOR_ID, "executor",
        JobDataMapKey.CRON_TRIGGER, "0 0/10 0 ? * * *")));
    return context;
  }
}
