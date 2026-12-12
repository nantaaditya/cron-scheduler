package com.nantaaditya.cronscheduler.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import com.nantaaditya.cronscheduler.validation.CronMustValidValidator;
import com.nantaaditya.cronscheduler.validation.HttpMethodMustValidValidator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.quartz.simpl.RAMJobStore;
import org.quartz.simpl.SimpleThreadPool;
import org.springframework.aot.hint.MemberCategory;
import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.predicate.RuntimeHintsPredicates;

class NativeHintsTest {

  private final RuntimeHints hints = new RuntimeHints();

  @BeforeEach
  void registerHints() {
    new NativeHints().registerHints(hints, getClass().getClassLoader());
  }

  @Test
  void registersTheSchemaScriptAndQuartzProperties() {
    assertThat(RuntimeHintsPredicates.resource().forResource("ddl.sql")).accepts(hints);
    assertThat(RuntimeHintsPredicates.resource().forResource("quartz.properties")).accepts(hints);
  }

  @Test
  void registersTheQuartzClassesCreatedByName() {
    assertThat(RuntimeHintsPredicates.reflection()
        .onType(SimpleThreadPool.class)
        .withMemberCategory(MemberCategory.INVOKE_PUBLIC_CONSTRUCTORS)).accepts(hints);
    assertThat(RuntimeHintsPredicates.reflection()
        .onType(RAMJobStore.class)
        .withMemberCategory(MemberCategory.INVOKE_PUBLIC_CONSTRUCTORS)).accepts(hints);
  }

  @Test
  void registersTheConstraintValidatorsCreatedByBeanValidation() {
    assertThat(RuntimeHintsPredicates.reflection()
        .onType(CronMustValidValidator.class)
        .withMemberCategory(MemberCategory.INVOKE_DECLARED_CONSTRUCTORS)).accepts(hints);
    assertThat(RuntimeHintsPredicates.reflection()
        .onType(HttpMethodMustValidValidator.class)
        .withMemberCategory(MemberCategory.INVOKE_DECLARED_CONSTRUCTORS)).accepts(hints);
  }
}
