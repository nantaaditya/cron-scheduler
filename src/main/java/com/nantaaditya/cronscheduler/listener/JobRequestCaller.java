package com.nantaaditya.cronscheduler.listener;

import reactor.netty.resources.ConnectionProvider;
import io.netty.channel.ChannelOption;
import com.nantaaditya.cronscheduler.entity.ClientRequest;
import com.nantaaditya.cronscheduler.entity.JobHistory;
import com.nantaaditya.cronscheduler.model.dto.EventContext;
import com.nantaaditya.cronscheduler.model.dto.NotificationCallbackDTO;
import com.nantaaditya.cronscheduler.properties.JobProperties;
import com.nantaaditya.cronscheduler.service.NotificationCallback;
import com.nantaaditya.cronscheduler.util.IdGenerator;
import com.nantaaditya.cronscheduler.util.ReactorLogContext;
import io.netty.handler.logging.LogLevel;
import io.netty.handler.timeout.WriteTimeoutHandler;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.client.WebClient;
import org.zalando.logbook.Logbook;
import org.zalando.logbook.netty.LogbookClientHandler;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;
import reactor.netty.http.client.HttpClientRequest;
import reactor.netty.transport.logging.AdvancedByteBufFormat;
import reactor.util.function.Tuple2;
import reactor.util.function.Tuples;

@Slf4j
@Component
public class JobRequestCaller {

  public static final String TRACE_ID_HEADER = "X-B3-TraceId";
  public static final String PARENT_TRACE_ID_HEADER = "X-B3-ParentSpanId";
  public static final String SPAN_ID_HEADER = "X-B3-SpanId";
  public static final String SAMPLED_HEADER = "X-B3-Sampled";
  public static final String CLIENT_ID = "x-client-id";
  public static final String REQUEST_ID = "x-request-id";
  public static final String REQUEST_TIME = "x-request-time";
  public static final String DEFAULT_CLIENT_ERROR = "client error";
  public static final String NO_RESPONSE = "client no response";
  public static final DateTimeFormatter DATE_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSXXX");

  private final JobProperties jobProperties;
  private final NotificationCallback notificationCallback;
  private final Logbook logbook;
  private final String clientId;

  private WebClient webClient; //NOSONAR

  public JobRequestCaller(JobProperties jobProperties, NotificationCallback notificationCallback,
      Logbook logbook, @Value("${spring.application.name:cron-scheduler}") String clientId) {
    this.jobProperties = jobProperties;
    this.notificationCallback = notificationCallback;
    this.logbook = logbook;
    this.clientId = clientId;
  }

  public WebClient.RequestBodySpec prepare(ClientRequest clientRequest, EventContext eventContext) {
    return composeRequest(createWebClient(clientRequest, eventContext), clientRequest);
  }

  private WebClient createWebClient(ClientRequest clientRequest, EventContext eventContext) {

    return resolveWebClient().mutate()
        .baseUrl(clientRequest.getBaseUrl())
        .defaultHeaders(headers -> composeHttpHeaders(headers, clientRequest.getHeaders(), eventContext))
        .build();
  }

  private WebClient resolveWebClient() {
    if (webClient == null) {
      webClient = buildWebClient();
    }
    return webClient;
  }

  public Duration responseTimeout(int timeoutInMillis) {
    JobProperties.WebClient configuration = jobProperties.getWebClient();
    return timeoutInMillis > 0
        ? Duration.ofMillis(timeoutInMillis)
        : Duration.ofSeconds(configuration.getResponseTimeOut());
  }

  private WebClient buildWebClient() {
    JobProperties.WebClient configuration = jobProperties.getWebClient();

    ConnectionProvider.Builder pool = ConnectionProvider.builder("web-client-job")
        .maxConnections(jobProperties.getWebClient().getMaxConnectionPerHost());
    if (configuration.getReadTimeOut() > 0) {
      pool.maxIdleTime(Duration.ofSeconds(configuration.getReadTimeOut()));
    }

    HttpClient httpClient = HttpClient.create(pool.build());

    if (configuration.getConnectTimeOut() > 0) {
      httpClient = httpClient.option(ChannelOption.CONNECT_TIMEOUT_MILLIS,
          (int) TimeUnit.SECONDS.toMillis(configuration.getConnectTimeOut()));
    }

    httpClient = httpClient
        .wiretap("reactor.netty.http.client.HttpClient", LogLevel.DEBUG, AdvancedByteBufFormat.TEXTUAL)
        .responseTimeout(Duration.ofSeconds(configuration.getResponseTimeOut()))
        .doOnConnected(conn -> conn
            .addHandlerLast(new WriteTimeoutHandler(configuration.getWriteTimeOut(), TimeUnit.SECONDS))
            .addHandlerLast(new LogbookClientHandler(logbook))
        );

    return WebClient.builder()
        .clientConnector(new ReactorClientHttpConnector(httpClient))
        .build();
  }

  private WebClient.RequestBodySpec composeRequest(WebClient webClient, ClientRequest clientRequest) {
    WebClient.RequestBodySpec requestBodySpec = webClient.method(HttpMethod.valueOf(clientRequest.getHttpMethod()))
        .uri(uriBuilder -> {
          if (StringUtils.hasLength(clientRequest.getApiPath())) {
            uriBuilder = uriBuilder.path(clientRequest.getFullApiPath());
          }

          if (clientRequest.getQueryParams() != null) {
            uriBuilder = uriBuilder.queryParams(clientRequest.getQueryParamMultiMap());
          }

          return uriBuilder.build();
        });

    int timeoutInMillis = clientRequest.getTimeoutInMillis();
    if (timeoutInMillis > 0) {
      requestBodySpec.httpRequest(request -> request.<HttpClientRequest>getNativeRequest()
          .responseTimeout(Duration.ofMillis(timeoutInMillis)));
    }

    if (StringUtils.hasLength(clientRequest.getPayloadString())) {
      requestBodySpec.bodyValue(clientRequest.getPayloadString());
    }

    return requestBodySpec;
  }

  public Mono<Tuple2<JobHistory, String>> call(
      Tuple2<JobHistory, WebClient.RequestBodySpec> tuples,
      EventContext eventContext, ClientRequest clientRequest) {

    String jobExecutorId = eventContext.jobExecutorId();
    String cronTrigger = eventContext.cronTrigger();

    return tuples.getT2()
        .exchangeToMono(response -> {
          boolean successful = response.statusCode().is2xxSuccessful();

          return response
              .bodyToMono(String.class)
              .defaultIfEmpty(NO_RESPONSE)
              .flatMap(responseBody -> {
                NotificationCallbackDTO message =
                    new NotificationCallbackDTO(jobExecutorId, cronTrigger, clientRequest, responseBody);
                Mono<Boolean> notification = successful
                    ? notificationCallback.notifySuccess(message)
                    : notificationCallback.notifyFailed(message);

                if (!successful) {
                  tuples.getT1().markFailed();
                }
                return notification.map(notified -> Tuples.of(tuples.getT1(), responseBody));
              });
        })
        .onErrorResume(error -> {
          tuples.getT1().markFailed();
          return ReactorLogContext.syncMdc(() ->
                  log.error("#JOB - call {} failed", jobExecutorId, error))
              .thenReturn(Tuples.of(tuples.getT1(), DEFAULT_CLIENT_ERROR));
        })
        .doOnNext(tuple -> log.info("#JOB - result: {}", tuple.getT2()));
  }

  private void composeHttpHeaders(HttpHeaders httpHeaders, Map<String, List<String>> headers, EventContext eventContext) {
    httpHeaders.putAll(headers);
    httpHeaders.put(TRACE_ID_HEADER, List.of(eventContext.traceId()));
    httpHeaders.put(PARENT_TRACE_ID_HEADER, List.of(eventContext.traceId()));
    httpHeaders.put(SPAN_ID_HEADER, List.of(eventContext.spanId()));
    httpHeaders.put(SAMPLED_HEADER, List.of("1"));
    httpHeaders.put(CLIENT_ID, List.of(clientId));
    httpHeaders.put(REQUEST_ID, List.of(IdGenerator.createId()));
    httpHeaders.put(REQUEST_TIME, List.of(ZonedDateTime.now().format(DATE_TIME_FORMATTER)));
  }
}
