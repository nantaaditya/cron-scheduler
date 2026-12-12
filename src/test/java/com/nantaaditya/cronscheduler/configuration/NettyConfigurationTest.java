package com.nantaaditya.cronscheduler.configuration;

import static org.junit.jupiter.api.Assertions.assertSame;

import com.nantaaditya.cronscheduler.controller.BaseController;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.zalando.logbook.Logbook;

class NettyConfigurationTest extends BaseController {

  @Autowired
  private NettyConfiguration nettyConfiguration;

  @Autowired
  private Logbook logbook;

  @Test
  void logbook_isTheSingleSharedBean() {
    assertSame(logbook, nettyConfiguration.logbook());
  }
}
