package com.nantaaditya.cronscheduler.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.nantaaditya.cronscheduler.controller.BaseController;
import com.nantaaditya.cronscheduler.entity.JobExecutor;
import com.nantaaditya.cronscheduler.util.JsonHelper;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.OptimisticLockingFailureException;

class CustomJobExecutorRepositoryTest extends BaseController {

  private static final String EXECUTOR_ID = "b1-executor";
  private static final String CLIENT_ID = "b1-client";

  @Autowired
  private CustomJobExecutorRepository customJobExecutorRepository;

  @Autowired
  private JobExecutorRepository jobExecutorRepository;

  @AfterEach
  void tearDown() {
    jobExecutorRepository.deleteById(EXECUTOR_ID).block();
  }

  @Test
  void updateById_keepsClientId() {
    JobExecutor saved = saveExecutor();

    JobExecutor updated = customJobExecutorRepository.updateById(saved).block();

    assertEquals(CLIENT_ID, updated.getClientId());
  }

  @Test
  void updateById_incrementsVersion() {
    JobExecutor saved = saveExecutor();

    JobExecutor updated = customJobExecutorRepository.updateById(saved).block();

    assertEquals(saved.getVersion() + 1, updated.getVersion());
  }

  @Test
  void updateById_staleVersion_isRejected() {
    JobExecutor saved = saveExecutor();
    customJobExecutorRepository.updateById(saved).block();

    assertThrows(OptimisticLockingFailureException.class,
        () -> customJobExecutorRepository.updateById(saved).block());
  }

  private JobExecutor saveExecutor() {
    return jobExecutorRepository.save(JobExecutor.builder()
        .id(EXECUTOR_ID)
        .clientId(CLIENT_ID)
        .jobName("b1-job")
        .jobGroup("WebClientJobGroup")
        .jobData(JsonHelper.toJson((Object) Map.of("jobExecutorId", EXECUTOR_ID)))
        .triggerCron("0 0/10 0 ? * * *")
        .active(false)
        .build()
    ).block();
  }
}
