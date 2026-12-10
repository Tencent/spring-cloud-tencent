/*
 * Tencent is pleased to support the open source community by making spring-cloud-tencent available.
 *
 * Copyright (C) 2021 Tencent. All rights reserved.
 *
 * Licensed under the BSD 3-Clause License (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://opensource.org/licenses/BSD-3-Clause
 *
 * Unless required by applicable law or agreed to in writing, software distributed
 * under the License is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR
 * CONDITIONS OF ANY KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations under the License.
 */

package com.tencent.cloud.polaris.config.refresh;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import com.tencent.cloud.polaris.config.SpecificBeanRefreshAutoConfiguration;
import com.tencent.cloud.polaris.config.spring.property.SpringValueRegistry;
import jakarta.annotation.PostConstruct;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.cloud.autoconfigure.ConfigurationPropertiesRebinderAutoConfiguration;
import org.springframework.cloud.autoconfigure.RefreshAutoConfiguration;
import org.springframework.cloud.context.config.annotation.RefreshScope;
import org.springframework.cloud.context.refresh.ContextRefresher;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.env.MapPropertySource;
import org.springframework.stereotype.Component;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * Test for {@link PolarisRefreshScope}'s usage tracking on failure and programmatic lookup paths.
 *
 * @author fuyuwei01
 */
@DisplayName("Refresh scope usage tracking failure and lookup paths")
class RefreshScopeUsageTrackingIntegrationTest {

	private static final AtomicBoolean FAIL = new AtomicBoolean();

	private final Map<String, Object> props = new HashMap<>();

	private ApplicationContextRunner runner() {
		props.clear();
		props.put("lookup.inner", "i0");
		props.put("lookup.outer", "o0");
		props.put("flaky.value", "f0");
		props.put("good.value", "g0");
		FAIL.set(false);
		return new ApplicationContextRunner()
				.withPropertyValues("spring.cloud.polaris.config.refresh-behavior=specific_bean",
						"spring.cloud.polaris.config.specific-bean-key-prefixes=*")
				.withInitializer(ctx -> ctx.getEnvironment().getPropertySources()
						.addFirst(new MapPropertySource("test-props", props)))
				.withConfiguration(AutoConfigurations.of(
						SpecificBeanRefreshAutoConfiguration.class,
						RefreshAutoConfiguration.class,
						ConfigurationPropertiesRebinderAutoConfiguration.class))
				.withBean(ContextRefresher.class, () -> mock(ContextRefresher.class))
				.withBean(SpringValueRegistry.class, SpringValueRegistry::new);
	}

	/**
	 * A dependency fetched programmatically at creation time is invisible to Spring's dependent
	 * bean bookkeeping, so only the runtime usage edge can drive the cascade.
	 */
	@Test
	@DisplayName("Programmatic getBean lookup cascades across repeated key changes")
	void shouldCascadeRefreshThroughProgrammaticBeanFactoryLookup() {
		runner().withUserConfiguration(LookupBeans.class).run(ctx -> {
			assertThat(ctx.getBean(LookupOuter.class).cached()).isEqualTo("o0:i0");
			assertThat(ctx.getBeanFactory().getDependentBeans("lookupInner"))
					.as("no dependent bean edge is registered for the programmatic lookup").isEmpty();
			assertThat(ctx.getBeanFactory().getDependentBeans("scopedTarget.lookupInner")).isEmpty();

			refresh(ctx, "lookup.inner", "i1");
			assertThat(ctx.getBean(LookupOuter.class).cached()).as("first inner change").isEqualTo("o0:i1");

			refresh(ctx, "lookup.outer", "o1");
			assertThat(ctx.getBean(LookupOuter.class).cached()).as("outer change").isEqualTo("o1:i1");

			refresh(ctx, "lookup.inner", "i2");
			assertThat(ctx.getBean(LookupOuter.class).cached()).as("second inner change").isEqualTo("o1:i2");
		});
	}

	/**
	 * A first creation that throws must close the tracking window for the nested and the enclosing
	 * target, and must leave no usage record behind.
	 */
	@Test
	@DisplayName("Failed first creation leaves no tracking state or usage record")
	void shouldDiscardTrackingStateWhenFirstCreationFails() {
		runner().withUserConfiguration(FailBeans.class).run(ctx -> {
			RefreshScopeUsageRegistry registry = ctx.getBean(RefreshScopeUsageRegistry.class);

			FAIL.set(true);
			assertThatThrownBy(() -> ctx.getBean(NestedOuter.class).touch()).hasRootCauseMessage("boom");
			assertNoTrackingLeak(registry);
			assertThat(beansFor(registry, "flaky.value")).as("failed creation leaves no record").isEmpty();

			// A later creation on the same thread must be attributed correctly.
			assertThat(ctx.getBean(Good.class).value()).isEqualTo("g0");
			assertThat(beansFor(registry, "good.value")).containsExactly("scopedTarget.good");
			assertThat(beansFor(registry, "flaky.value")).isEmpty();
			assertNoTrackingLeak(registry);

			FAIL.set(false);
			assertThat(ctx.getBean(NestedOuter.class).touch()).isEqualTo("f0");
			assertThat(beansFor(registry, "flaky.value")).contains("scopedTarget.flaky");
			assertNoTrackingLeak(registry);
		});
	}

	/**
	 * A failed re-creation must keep the last successful record so a later retry is still driven by
	 * the same keys, and the retry must succeed once the cause is fixed.
	 */
	@Test
	@DisplayName("Failed re-creation keeps the previous usage record and recovers")
	void shouldKeepLastSuccessfulRecordWhenRecreationFails() {
		runner().withUserConfiguration(FailBeans.class).run(ctx -> {
			RefreshScopeUsageRegistry registry = ctx.getBean(RefreshScopeUsageRegistry.class);
			assertThat(ctx.getBean(NestedOuter.class).touch()).isEqualTo("f0");
			assertThat(beansFor(registry, "flaky.value")).contains("scopedTarget.flaky");

			FAIL.set(true);
			refresh(ctx, "flaky.value", "f1");
			assertThatThrownBy(() -> ctx.getBean(NestedOuter.class).touch()).hasRootCauseMessage("boom");
			assertNoTrackingLeak(registry);
			assertThat(beansFor(registry, "flaky.value")).as("previous successful record kept")
					.contains("scopedTarget.flaky");

			FAIL.set(false);
			assertThat(ctx.getBean(NestedOuter.class).touch()).isEqualTo("f1");
			assertNoTrackingLeak(registry);
		});
	}

	private void refresh(ConfigurableApplicationContext ctx, String key, String newValue) {
		props.put(key, newValue);
		ctx.getBean(SpecificBeanRefreshHandler.class).refresh(Set.of(key));
	}

	private static Set<String> beansFor(RefreshScopeUsageRegistry registry, String key) {
		return registry.snapshot().findBeans(RefreshScopeUsageRegistry.normalize(Set.of(key)));
	}

	private static void assertNoTrackingLeak(RefreshScopeUsageRegistry registry) throws Exception {
		Field creating = RefreshScopeUsageRegistry.class.getDeclaredField("creating");
		creating.setAccessible(true);
		assertThat(((ThreadLocal<?>) creating.get(registry)).get()).as("creation stack").isNull();
		Field inProgress = RefreshScopeUsageRegistry.class.getDeclaredField("inProgress");
		inProgress.setAccessible(true);
		assertThat((Set<?>) inProgress.get(registry)).as("in-progress usages").isEmpty();
	}

	@Configuration(proxyBeanMethods = false)
	@Import({LookupInner.class, LookupOuter.class})
	static class LookupBeans {
	}

	@Component("lookupInner")
	@RefreshScope
	static class LookupInner {
		@Value("${lookup.inner}")
		private String value;

		String get() {
			return value;
		}
	}

	@Component("lookupOuter")
	@RefreshScope
	static class LookupOuter {
		@Autowired
		private BeanFactory beanFactory;

		@Value("${lookup.outer}")
		private String own;

		private String cached;

		@PostConstruct
		void init() {
			cached = own + ":" + beanFactory.getBean("lookupInner", LookupInner.class).get();
		}

		String cached() {
			return cached;
		}
	}

	@Configuration(proxyBeanMethods = false)
	@Import({Flaky.class, NestedOuter.class, Good.class})
	static class FailBeans {
	}

	@Component("flaky")
	@Lazy
	@RefreshScope
	static class Flaky {
		@Value("${flaky.value}")
		private String value;

		@PostConstruct
		void init() {
			if (FAIL.get()) {
				throw new IllegalStateException("boom");
			}
		}

		String value() {
			return value;
		}
	}

	@Component("nestedOuter")
	@Lazy
	@RefreshScope
	static class NestedOuter {
		@Autowired
		private Flaky flaky;

		private String cached;

		@PostConstruct
		void init() {
			cached = flaky.value();
		}

		String touch() {
			return cached;
		}
	}

	@Component("good")
	@Lazy
	@RefreshScope
	static class Good {
		@Value("${good.value}")
		private String value;

		String value() {
			return value;
		}
	}
}
