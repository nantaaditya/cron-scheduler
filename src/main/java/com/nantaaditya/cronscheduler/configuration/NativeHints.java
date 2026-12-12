package com.nantaaditya.cronscheduler.configuration;

import com.nantaaditya.cronscheduler.validation.CronMustValidValidator;
import com.nantaaditya.cronscheduler.validation.HttpMethodMustValidValidator;
import java.util.List;
import org.quartz.simpl.CascadingClassLoadHelper;
import org.quartz.simpl.InitThreadContextClassLoadHelper;
import org.quartz.simpl.LoadingLoaderClassLoadHelper;
import org.quartz.simpl.RAMJobStore;
import org.quartz.simpl.SimpleClassLoadHelper;
import org.quartz.simpl.SimpleInstanceIdGenerator;
import org.quartz.simpl.SimpleThreadPool;
import org.quartz.simpl.ThreadContextClassLoadHelper;
import org.springframework.aot.hint.MemberCategory;
import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.RuntimeHintsRegistrar;

/**
 * What a GraalVM native image cannot discover on its own: files read from the classpath and
 * classes that are created by name (Quartz reads class names from its configuration).
 */
public class NativeHints implements RuntimeHintsRegistrar {

  private static final List<String> RESOURCES = List.of("ddl.sql", "quartz.properties");

  // Defaults of cron.quartz.* in application.yml. A different class set through the
  // QUARTZ_* environment variables needs its own hint.
  private static final List<Class<?>> CREATED_BY_NAME = List.of(
      SimpleThreadPool.class,
      RAMJobStore.class,
      SimpleInstanceIdGenerator.class,
      CascadingClassLoadHelper.class,
      SimpleClassLoadHelper.class,
      LoadingLoaderClassLoadHelper.class,
      ThreadContextClassLoadHelper.class,
      InitThreadContextClassLoadHelper.class,
      // Bean Validation creates these when it checks a request DTO that is not a Spring bean.
      CronMustValidValidator.class,
      HttpMethodMustValidValidator.class);

  @Override
  public void registerHints(RuntimeHints hints, ClassLoader classLoader) {
    RESOURCES.forEach(hints.resources()::registerPattern);
    CREATED_BY_NAME.forEach(type -> hints.reflection().registerType(type,
        MemberCategory.INVOKE_PUBLIC_CONSTRUCTORS,
        MemberCategory.INVOKE_DECLARED_CONSTRUCTORS,
        MemberCategory.INVOKE_PUBLIC_METHODS));
  }
}
