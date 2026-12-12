package com.nantaaditya.cronscheduler.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.nantaaditya.cronscheduler.job.WebClientJob;
import org.junit.jupiter.api.Test;
import org.quartz.Job;
import org.quartz.JobBuilder;
import org.quartz.JobDetail;
import org.quartz.Scheduler;
import org.quartz.spi.JobFactory;
import org.quartz.spi.TriggerFiredBundle;
import org.springframework.context.ApplicationContext;

class QuartzJobFactoryTest {

  @Test
  void handsQuartzTheJobBeanFromTheContextInsteadOfAutowiringANewInstance() throws Exception {
    WebClientJob jobBean = new WebClientJob();
    ApplicationContext applicationContext = mock(ApplicationContext.class);
    when(applicationContext.getBean(WebClientJob.class)).thenReturn(jobBean);
    JobDetail jobDetail = JobBuilder.newJob(WebClientJob.class).withIdentity("job").build();
    TriggerFiredBundle bundle = mock(TriggerFiredBundle.class);
    when(bundle.getJobDetail()).thenReturn(jobDetail);

    JobFactory factory = new QuartzConfiguration().jobFactory(applicationContext);
    Job job = factory.newJob(bundle, mock(Scheduler.class));

    assertThat(job).isSameAs(jobBean);
  }
}
