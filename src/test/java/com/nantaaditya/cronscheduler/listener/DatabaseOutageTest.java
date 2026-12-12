package com.nantaaditya.cronscheduler.listener;

import static com.github.tomakehurst.wiremock.client.WireMock.ok;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.awaitility.Awaitility.await;

import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import com.nantaaditya.cronscheduler.entity.ClientRequest;
import com.nantaaditya.cronscheduler.entity.JobExecutor;
import com.nantaaditya.cronscheduler.model.constant.JobStatus;
import com.nantaaditya.cronscheduler.repository.JobHistoryRepository;
import com.nantaaditya.cronscheduler.util.JsonHelper;
import com.nantaaditya.cronscheduler.util.QuartzUtil;
import java.net.ServerSocket;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

@WireMockTest
@DirtiesContext
@SpringBootTest(properties = {
    "cron.quartz.instance-name=database-outage",
    "job.configuration.database-time-out=2s",
    "spring.r2dbc.pool.validation-query=SELECT 1",
    "spring.r2dbc.pool.validation-depth=remote",
    "spring.r2dbc.pool.max-life-time=60s"
})
class DatabaseOutageTest {

  private static final int DATABASE_PORT = freePort();

  // a fixed host port, so the address stays the same when the container is restarted
  private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:14-alpine")
      .withCreateContainerCmdModifier(command -> command.withHostConfig(
          command.getHostConfig().withPortBindings(
              new PortBinding(Ports.Binding.bindPort(DATABASE_PORT), new ExposedPort(5432)))));

  static {
    POSTGRES.start();
  }

  private static int freePort() {
    try (ServerSocket socket = new ServerSocket(0)) {
      return socket.getLocalPort();
    } catch (java.io.IOException e) {
      throw new IllegalStateException(e);
    }
  }

  @DynamicPropertySource
  static void database(DynamicPropertyRegistry registry) {
    registry.add("spring.r2dbc.url", () -> "r2dbc:postgresql://" + POSTGRES.getHost() + ":"
        + POSTGRES.getMappedPort(5432) + "/" + POSTGRES.getDatabaseName());
    registry.add("spring.r2dbc.username", POSTGRES::getUsername);
    registry.add("spring.r2dbc.password", POSTGRES::getPassword);
  }

  @AfterAll
  static void stop() {
    POSTGRES.stop();
  }

  @Autowired
  private QuartzUtil quartzUtil;

  @Autowired
  private JobHistoryRepository jobHistoryRepository;

  @Test
  void jobsRunAgainAfterDatabaseRefusesConnections(WireMockRuntimeInfo wireMock) throws Exception {
    JobExecutor executor = executor(wireMock);
    runAndAwaitFinished(executor, 1);

    sql("ALTER DATABASE test ALLOW_CONNECTIONS false");
    sql("SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = 'test'");
    quartzUtil.runNow(executor);
    quartzUtil.removeJob(executor.getId());
    Thread.sleep(3000);
    sql("ALTER DATABASE test ALLOW_CONNECTIONS true");

    runAndAwaitFinished(executor, 2);
  }

  @Test
  void jobsRunAgainAfterDatabaseStopsResponding(WireMockRuntimeInfo wireMock) throws Exception {
    JobExecutor executor = executor(wireMock);
    runAndAwaitFinished(executor, 1);

    POSTGRES.getDockerClient().pauseContainerCmd(POSTGRES.getContainerId()).exec();
    try {
      quartzUtil.runNow(executor);
      Thread.sleep(5000);
    } finally {
      POSTGRES.getDockerClient().unpauseContainerCmd(POSTGRES.getContainerId()).exec();
    }

    runAndAwaitFinished(executor, 2);
  }

  @Test
  void jobsRunAgainAfterDatabaseIsRestarted(WireMockRuntimeInfo wireMock) throws Exception {
    JobExecutor executor = executor(wireMock);
    runAndAwaitFinished(executor, 1);

    POSTGRES.getDockerClient().stopContainerCmd(POSTGRES.getContainerId()).exec();
    quartzUtil.runNow(executor);
    Thread.sleep(3000);
    POSTGRES.getDockerClient().startContainerCmd(POSTGRES.getContainerId()).exec();
    await().atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofSeconds(1)).ignoreExceptions()
        .until(() -> POSTGRES.execInContainer("pg_isready", "-U", POSTGRES.getUsername()).getExitCode() == 0);

    // the run from before the restart is still there, and new runs work again
    runAndAwaitFinished(executor, 2);
  }

  private void sql(String statement) throws Exception {
    POSTGRES.execInContainer("psql", "-U", POSTGRES.getUsername(), "-d", "postgres", "-c", statement);
  }

  private void runAndAwaitFinished(JobExecutor executor, long finishedRuns) {
    stubFor(get(urlPathEqualTo("/job")).willReturn(ok()));

    // keeps firing, like a cron trigger would: a run that starts while the database is still
    // unavailable is skipped, and a later one has to succeed
    await().atMost(Duration.ofSeconds(30)).pollInterval(Duration.ofSeconds(2)).ignoreExceptions()
        .until(() -> {
          if (finished(executor) >= finishedRuns) {
            return true;
          }
          quartzUtil.runNow(executor);
          return false;
        });
  }

  private long finished(JobExecutor executor) {
    return jobHistoryRepository.findAll()
        .filter(history -> executor.getId().equals(history.getJobExecutorId()))
        .filter(history -> JobStatus.FINISH.name().equals(history.getStatus()))
        .count()
        .block(Duration.ofSeconds(2));
  }

  private JobExecutor executor(WireMockRuntimeInfo wireMock) {
    ClientRequest client = ClientRequest.builder()
        .id(UUID.randomUUID().toString())
        .clientName("outage")
        .httpMethod("GET")
        .baseUrl(wireMock.getHttpBaseUrl())
        .apiPath("/job")
        .headers(JsonHelper.toJson((Object) Map.of("Accept", List.of("*/*"))))
        .build();
    JobExecutor executor = JobExecutor.builder()
        .id(UUID.randomUUID().toString())
        .triggerCron("0 0/10 0 ? * * *")
        .active(true)
        .build();
    executor.putJobDataMap(client);
    return executor;
  }
}
