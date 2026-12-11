package com.nantaaditya.cronscheduler.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.LocalTime;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class JobExecutorTest {

  @Test
  void from_row_mapsCreatedTime() {
    LocalTime createdTime = LocalTime.of(10, 30);
    Map<String, Object> row = new HashMap<>();
    row.put("e_created_time", createdTime);
    row.put("e_version", 1L);
    row.put("e_active", true);

    assertEquals(createdTime, JobExecutor.from(row).getCreatedTime());
  }
}
