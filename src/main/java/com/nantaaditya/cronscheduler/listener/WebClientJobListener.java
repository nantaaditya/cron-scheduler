package com.nantaaditya.cronscheduler.listener;

import com.nantaaditya.cronscheduler.util.KeyedSerialQueue;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nantaaditya.cronscheduler.entity.ClientRequest;
import com.nantaaditya.cronscheduler.entity.JobHistory;
import com.nantaaditya.cronscheduler.entity.JobHistoryDetail;
import com.nantaaditya.cronscheduler.model.constant.JobStatus;
import com.nantaaditya.cronscheduler.model.dto.EventContext;
import com.nantaaditya.cronscheduler.model.dto.JobResponse;
import com.nantaaditya.cronscheduler.model.dto.NotificationCallbackDTO;
import com.nantaaditya.cronscheduler.repository.JobHistoryDetailRepository;
import com.nantaaditya.cronscheduler.repository.JobHistoryRepository;
import com.nantaaditya.cronscheduler.service.NotificationCallback;
import com.nantaaditya.cronscheduler.util.JsonHelper;
import com.nantaaditya.cronscheduler.util.ReactorEventBus;
import com.nantaaditya.cronscheduler.util.ReactorJobExecutor;
import com.nantaaditya.cronscheduler.util.ReactorLogContext;
import java.time.Duration;
import java.util.Map;
import java.util.function.Function;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.quartz.JobExecutionContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.Disposable;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.core.scheduler.Schedulers;
import reactor.util.function.Tuple2;
import reactor.util.function.Tuples;

@Slf4j
@Component
public class WebClientJobListener {

  @Autowired
  private Sinks.Many<JobExecutionContext> webClientJobSink;

  @Autowired
  private ReactorEventBus reactorEventBus;

  @Autowired
  private JobRequestCaller requestCaller;

  @Autowired
  private JobHistoryRepository jobHistoryRepository;

  @Autowired
  private JobHistoryDetailRepository jobHistoryDetailRepository;

  @Autowired
  private ObjectMapper objectMapper;

  @Autowired
  private NotificationCallback notificationCallback;

  @Value("${job.configuration.database-time-out:10s}")
  private Duration databaseTimeout = Duration.ofSeconds(10);

  private final KeyedSerialQueue executorQueue = new KeyedSerialQueue();

  public static final String EXECUTOR_TIMEOUT_ERROR = "executor timeout";

  @EventListener(ApplicationReadyEvent.class)
  public Disposable webClientJob() {

    return reactorEventBus.consume(webClientJobSink, Schedulers.boundedElastic())
        .map(EventContext::from)
        // queued runs only wait, so concurrency is not capped: at most one call per executor is active
        .flatMap(eventContext -> executorQueue
            .enqueue(String.valueOf(eventContext.jobExecutorId()), processJob(eventContext))
            .onErrorResume(error -> {
              log.error("#WebClientJob - job {} failed", eventContext.jobExecutorId(), error);
              return Mono.empty();
            }), Integer.MAX_VALUE)
        .subscribe(
            success -> log.info("#WebClientJob - success"),
            error -> log.error("#WebClientJob - error, {}", error)
        );
  }

  private Mono<JobHistoryDetail> processJob(EventContext eventContext) {
    return createJobHistory(eventContext)
        .flatMap(tuples -> ReactorJobExecutor.execute(
            this::execute,
            tuples,
            error -> {
              NotificationCallbackDTO notificationMessage = new NotificationCallbackDTO(
                  tuples.getT2().jobExecutorId(),
                  null,
                  null,
                  String.format("execute job %s error %s", tuples.getT2().jobExecutorId(), error.getMessage())
              );

              tuples.getT1().markFailed();

              return ReactorLogContext.syncMdc(() ->
                      log.error("#WebClientJob - executor error, {}", error))
                  .then(notificationCallback.notifyFailed(notificationMessage))
                  .then(Mono.just(new JobResponse(tuples.getT1(), tuples.getT2(), getClientRequest(tuples.getT2()),
                      EXECUTOR_TIMEOUT_ERROR)));
            },
            requestCaller.responseTimeout(getClientRequest(tuples.getT2()).getTimeoutInMillis())
        ))
        .flatMap(this::handleResponse)
        .contextWrite(context -> ReactorLogContext.withJobContext(context, eventContext));
  }

  private Mono<Tuple2<JobHistory, EventContext>> createJobHistory(EventContext eventContext) {
    return ReactorLogContext.syncMdc(Mono.defer(() ->
            jobHistoryRepository.save(JobHistory.create(eventContext.jobExecutorId(), eventContext.cronTrigger()))
                .timeout(databaseTimeout)
                .map(jobHistory -> Tuples.of(jobHistory, eventContext))))
        .doOnNext(tuples -> log.info("#JOB - starting {}", eventContext.jobExecutorId()))
        .onErrorResume(error -> handleError(
                String.format("create job history %s error %s", eventContext.jobExecutorId(), error),
                tuples -> new NotificationCallbackDTO(
                    tuples.getT2().jobExecutorId(), null, null, String.format("failed save job history error %s", error)),
                Tuples.of(new JobHistory(), eventContext)
            )
        );
  }

  private Mono<JobResponse> execute(Tuple2<JobHistory, EventContext> tuples) {
    JobHistory jobHistory = tuples.getT1();
    EventContext eventContext = tuples.getT2();
    ClientRequest clientRequest = getClientRequest(eventContext);

    return Mono.fromSupplier(() -> Tuples.of(jobHistory, requestCaller.prepare(clientRequest, eventContext)))
        .flatMap(this::updateJobHistory)
        .flatMap(tuple -> ReactorLogContext.syncMdc(() ->
                log.info("#JOB - running {}", eventContext.jobExecutorId()))
            .thenReturn(tuple))
        .flatMap(tuple -> requestCaller.call(tuple, eventContext, clientRequest))
        .map(tuple -> new JobResponse(tuple.getT1(), eventContext, clientRequest, tuple.getT2()));
  }

  private Mono<Tuple2<JobHistory, WebClient.RequestBodySpec>> updateJobHistory(
      Tuple2<JobHistory, WebClient.RequestBodySpec> tuples) {
    JobHistory jobHistory = tuples.getT1();
    jobHistory.setStatus(JobStatus.RUNNING.name());

    return ReactorLogContext.syncMdc(Mono.defer(() ->
        jobHistoryRepository.save(jobHistory)
            .timeout(databaseTimeout)
            .map(jh -> Tuples.of(jh, tuples.getT2()))));
  }

  private Mono<JobHistoryDetail> handleResponse(JobResponse response) {
    EventContext eventContext = response.eventContext();
    ClientRequest clientRequest = response.clientRequest();
    String responseBody = response.responseBody();
    JobHistory jobHistory = response.jobHistory();
    String jobExecutorId = eventContext.jobExecutorId();

    return ReactorLogContext.syncMdc(Mono.defer(() -> Mono.just(jobHistory)
            .doOnNext(jh -> {
              if (!JobStatus.FAILED.name().equals(jh.getStatus())) {
                jh.setStatus(JobStatus.FINISH.name());
              }
            })
            .flatMap(jh -> jobHistoryRepository.save(jh).timeout(databaseTimeout))
            .flatMap(jh -> {
              JobHistoryDetail jobHistoryDetail = JobHistoryDetail.create(
                  jh.getId(),
                  clientRequest,
                  jobExecutorId,
                  JsonHelper.toJson(Map.of("clientResponse", responseBody))
              );
              return jobHistoryDetailRepository.save(jobHistoryDetail).timeout(databaseTimeout);
            })))
        .onErrorResume(error -> handleError(
            String.format("failed save job history detail %s error %s", jobExecutorId, error),
            detail -> new NotificationCallbackDTO(
                jobExecutorId, null, null, String.format("failed save job history detail, error %s", error.getMessage())),
            new JobHistoryDetail()
        ));
  }

  @SneakyThrows
  private ClientRequest getClientRequest(EventContext eventContext) {
    return ClientRequest.fromJobData(eventContext.getClientRequest(objectMapper));
  }

  private <T> Mono<T> handleError(String logMessage,
      Function<T, NotificationCallbackDTO> messageFunction, T source) {
    NotificationCallbackDTO notificationMessage = messageFunction.apply(source);

    return ReactorLogContext.syncMdc(() -> log.error("#WebClientJob - {}", logMessage))
        .then(notificationCallback.notifyFailed(notificationMessage))
        .then(Mono.empty());
  }
}
