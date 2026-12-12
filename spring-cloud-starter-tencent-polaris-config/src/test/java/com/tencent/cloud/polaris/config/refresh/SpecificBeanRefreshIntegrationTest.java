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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import com.tencent.cloud.polaris.config.PolarisConfigAutoConfiguration;
import com.tencent.cloud.polaris.config.SpecificBeanRefreshAutoConfiguration;
import com.tencent.cloud.polaris.config.adapter.PolarisPropertySource;
import com.tencent.cloud.polaris.config.adapter.PolarisRefreshEntireContextRefresher;
import com.tencent.cloud.polaris.config.config.PolarisConfigProperties;
import com.tencent.cloud.polaris.config.spring.property.SpringValueRegistry;
import com.tencent.cloud.polaris.context.PolarisSDKContextManager;
import com.tencent.polaris.client.api.SDKContext;
import com.tencent.polaris.client.flow.BaseFlow;
import com.tencent.polaris.configuration.api.core.ChangeType;
import com.tencent.polaris.configuration.api.core.ConfigFileService;
import com.tencent.polaris.configuration.api.core.ConfigKVFile;
import com.tencent.polaris.configuration.api.core.ConfigKVFileChangeEvent;
import com.tencent.polaris.configuration.api.core.ConfigKVFileChangeListener;
import com.tencent.polaris.configuration.api.core.ConfigPropertyChangeInfo;
import jakarta.annotation.PostConstruct;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.cloud.autoconfigure.ConfigurationPropertiesRebinderAutoConfiguration;
import org.springframework.cloud.autoconfigure.RefreshAutoConfiguration;
import org.springframework.cloud.context.config.ContextRefreshedWithApplicationEvent;
import org.springframework.cloud.context.config.annotation.RefreshScope;
import org.springframework.cloud.context.environment.EnvironmentChangeEvent;
import org.springframework.cloud.context.refresh.ContextRefresher;
import org.springframework.cloud.context.scope.refresh.RefreshScopeRefreshedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.env.Environment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.stereotype.Component;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("Specific bean refresh")
class SpecificBeanRefreshIntegrationTest {

	private static final String KEY_PREFIXES_PROPERTY = "spring.cloud.polaris.config.specific-bean-key-prefixes";

	private final Map<String, Object> props = new HashMap<>();

	private ApplicationContextRunner runner() {
		return runnerWithRegistry().withPropertyValues(KEY_PREFIXES_PROPERTY + "=*");
	}

	private ApplicationContextRunner runnerWithRegistry() {
		return baseRunner().withBean(SpringValueRegistry.class, SpringValueRegistry::new);
	}

	private ApplicationContextRunner baseRunner() {
		return springRunner().withBean(ContextRefresher.class, () -> mock(ContextRefresher.class));
	}

	private ApplicationContextRunner springRunner() {
		props.clear();
		props.put("alpha.value", "old");
		props.put("beta.value", "old");
		props.put("inner.value", "old");
		props.put("programmatic.value", "old");
		props.put("ctor.value", "old");
		props.put("pool.max-size", "5");
		props.put("chain.a", "${chain.b}");
		props.put("chain.b", "old");
		props.put("class-props.routes[0]", "old");
		Counters.clear();
		return new ApplicationContextRunner()
				.withPropertyValues("spring.cloud.polaris.config.refresh-behavior=specific_bean")
				.withInitializer(ctx -> ctx.getEnvironment().getPropertySources()
						.addFirst(new MapPropertySource("test-props", props)))
				.withConfiguration(AutoConfigurations.of(
						SpecificBeanRefreshAutoConfiguration.class,
						RefreshAutoConfiguration.class,
						ConfigurationPropertiesRebinderAutoConfiguration.class));
	}

	/**
	 * A Polaris callback updates the source, rebinds properties and invalidates only the target
	 * selected by the handler wired into the real SCT refresher factory.
	 */
	@Test
	@DisplayName("SCT callback updates an affected target without recreating unrelated targets")
	void shouldRefreshThroughPolarisChangeListener() {
		PolarisSDKContextManager sdkManager = mock(PolarisSDKContextManager.class);
		SDKContext sdkContext = mock(SDKContext.class, RETURNS_DEEP_STUBS);
		when(sdkManager.getSDKContext()).thenReturn(sdkContext);
		ConfigKVFile file = mock(ConfigKVFile.class);
		ArgumentCaptor<ConfigKVFileChangeListener> listener = ArgumentCaptor.forClass(ConfigKVFileChangeListener.class);

		baseRunner().withConfiguration(AutoConfigurations.of(PolarisConfigAutoConfiguration.class))
				.withPropertyValues(KEY_PREFIXES_PROPERTY + "=pool")
				.withBean(PolarisConfigProperties.class, PolarisConfigProperties::new)
				.withBean(PolarisSDKContextManager.class, () -> sdkManager)
				.withBean(ConfigFileService.class, () -> mock(ConfigFileService.class))
				.withUserConfiguration(Beans.class).run(ctx -> {
					PolarisPropertySource source = new PolarisPropertySource("test", "test", "test.properties", file, props);
					ctx.getBean(PolarisRefreshEntireContextRefresher.class).registerPolarisConfigPublishChangeListener(source);
					verify(file).addChangeListener(listener.capture());
					assertThat(ctx.getBean(PoolHolder.class).cached()).isEqualTo("5");
					int alphaBefore = Counters.get("Alpha");
					ConfigPropertyChangeInfo change = new ConfigPropertyChangeInfo("pool.max-size", "5", "10", ChangeType.MODIFIED);

					try (MockedStatic<BaseFlow> ignored = mockStatic(BaseFlow.class)) {
						listener.getValue().onChange(new ConfigKVFileChangeEvent(Map.of("pool.max-size", change), null));
					}

					assertThat(ctx.getBean(PoolHolder.class).cached()).isEqualTo("10");
					assertThat(ctx.getBean(Alpha.class).value()).isEqualTo("old");
					assertThat(Counters.get("Alpha")).isEqualTo(alphaBefore);
					verifyNoInteractions(ctx.getBean("contextRefresher", ContextRefresher.class));
				});
	}

	/**
	 * Without a prefix list, the original refresh path only invalidates the scope for registered keys.
	 */
	@DisplayName("A missing or empty prefix list warns once and keeps the default refresh behavior")
	@ParameterizedTest
	@NullAndEmptySource
	@ExtendWith(OutputCaptureExtension.class)
	void shouldUseDefaultRefreshWithoutPrefixes(String prefixes, CapturedOutput output) {
		ApplicationContextRunner contextRunner = baseRunner()
				.withConfiguration(AutoConfigurations.of(PolarisConfigAutoConfiguration.class))
				.withBean(PolarisConfigProperties.class, PolarisConfigProperties::new)
				.withBean(PolarisSDKContextManager.class, () -> mock(PolarisSDKContextManager.class))
				.withBean(ConfigFileService.class, () -> mock(ConfigFileService.class))
				.withUserConfiguration(Beans.class);
		if (prefixes != null) {
			contextRunner = contextRunner.withPropertyValues(KEY_PREFIXES_PROPERTY + "=" + prefixes);
		}
		contextRunner.run(ctx -> {
			List<Set<String>> environmentEvents = new ArrayList<>();
			ctx.addApplicationListener((ApplicationListener<EnvironmentChangeEvent>) event -> environmentEvents.add(event.getKeys()));
			ContextRefresher contextRefresher = ctx.getBean("contextRefresher", ContextRefresher.class);
			PolarisRefreshEntireContextRefresher refresher = ctx.getBean(PolarisRefreshEntireContextRefresher.class);

			refresher.refreshConfigurationProperties(Set.of("unused.value"));

			verifyNoInteractions(contextRefresher);
			assertThat(environmentEvents).containsExactly(Set.of("unused.value"));

			refresher.refreshConfigurationProperties(Set.of("alpha.value"));

			verify(contextRefresher).refresh();
			assertThat(environmentEvents).containsExactly(Set.of("unused.value"));
			assertThat(ctx.getBean("refreshScope")).isExactlyInstanceOf(org.springframework.cloud.context.scope.refresh.RefreshScope.class);
			assertThat(ctx).doesNotHaveBean(RefreshScopeUsageRegistry.class).doesNotHaveBean(SpecificBeanRefreshHandler.class);
			assertThat(output.getAll().lines().filter(line -> line.contains("WARN") && line.contains(KEY_PREFIXES_PROPERTY)))
					.singleElement().asString().contains("default refresh behavior");
		});
	}

	/**
	 * A single unmatched key sends the whole batch through full refresh, even if no bean uses it.
	 */
	@DisplayName("Mixed prefix batches refresh everything once without selective events")
	@Test
	void shouldFallBackOnceForMixedPrefixBatch() {
		springRunner().withBean(SpringValueRegistry.class, SpringValueRegistry::new)
				.withPropertyValues(KEY_PREFIXES_PROPERTY + "=alpha", "spring.cloud.refresh.additional-property-sources-to-retain=test-props")
				.withUserConfiguration(Beans.class).run(ctx -> {
					props.put("spring.cloud.polaris.config.import-check.enabled", "false");
					ctx.publishEvent(new ContextRefreshedWithApplicationEvent(new SpringApplication(Beans.class),
							new String[0], ctx.getSourceApplicationContext()));
					touchAll(ctx);
					int betaBefore = Counters.get("Beta");
					List<String> scopeEvents = new ArrayList<>();
					AtomicInteger environmentEvents = new AtomicInteger();
					ctx.addApplicationListener((ApplicationListener<RefreshScopeRefreshedEvent>) event -> scopeEvents.add(event.getName()));
					ctx.addApplicationListener((ApplicationListener<EnvironmentChangeEvent>) event -> environmentEvents.incrementAndGet());
					props.put("alpha.value", "new");
					props.put("unused.value", "new");

					ctx.getBean(SpecificBeanRefreshHandler.class).refresh(Set.of("alpha.value", "unused.value"));

					assertThat(scopeEvents).containsExactly(RefreshScopeRefreshedEvent.DEFAULT_NAME);
					assertThat(environmentEvents.get()).isEqualTo(1);
					assertThat(Counters.get("Beta")).isEqualTo(betaBefore);
					assertThat(ctx.getBean(Alpha.class).value()).isEqualTo("new");
					assertThat(ctx.getBean(Beta.class).value()).isEqualTo("old");
					assertThat(Counters.get("Beta")).isEqualTo(betaBefore + 1);
				});
	}

	/**
	 * One batch may match different entries, including an exact key and a child key.
	 */
	@DisplayName("A batch covered by multiple prefixes invalidates only its affected targets")
	@Test
	void shouldRefreshBatchMatchingMultiplePrefixes() {
		runnerWithRegistry().withPropertyValues(KEY_PREFIXES_PROPERTY + "=alpha.value,inner")
				.withUserConfiguration(Beans.class).run(ctx -> {
					touchAll(ctx);
					int betaBefore = Counters.get("Beta");
					props.put("alpha.value", "new-alpha");
					props.put("inner.value", "new-inner");

					ctx.getBean(SpecificBeanRefreshHandler.class).refresh(Set.of("alpha.value", "inner.value"));

					assertThat(ctx.getBean(Alpha.class).value()).isEqualTo("new-alpha");
					assertThat(ctx.getBean(Outer.class).cached()).isEqualTo("new-inner");
					assertThat(ctx.getBean(Beta.class).value()).isEqualTo("old");
					assertThat(Counters.get("Beta")).isEqualTo(betaBefore);
					verifyNoInteractions(ctx.getBean("contextRefresher", ContextRefresher.class));
				});
	}

	/**
	 * Keys outside the configured path and malformed spellings must not enter the selective path.
	 */
	@DisplayName("Out-of-prefix and malformed keys fall back to full refresh")
	@ParameterizedTest
	@ValueSource(strings = { "unused.value", "alpha-extra.value", "alphax.value", "alpha..value",
			"alpha.!value", "alpha.routes[0]suffix" })
	void shouldFallBackForKeysOutsidePrefix(String key) {
		runnerWithRegistry().withPropertyValues(KEY_PREFIXES_PROPERTY + "=alpha").run(ctx -> {
			AtomicInteger events = new AtomicInteger();
			ctx.addApplicationListener((ApplicationListener<EnvironmentChangeEvent>) event -> events.incrementAndGet());

			refresh(ctx, key, "new");

			verify(ctx.getBean("contextRefresher", ContextRefresher.class)).refresh();
			assertThat(events.get()).isZero();
		});
	}

	/**
	 * Updating the environment must not expand the startup allowlist before a restart.
	 */
	@DisplayName("Environment changes do not replace the startup prefix list")
	@Test
	void shouldKeepStartupPrefixesAfterEnvironmentChange() {
		runnerWithRegistry().withPropertyValues(KEY_PREFIXES_PROPERTY + "=alpha")
				.withUserConfiguration(Beans.class).run(ctx -> {
					assertThat(ctx.getBean(Alpha.class).value()).isEqualTo("old");
					props.put(KEY_PREFIXES_PROPERTY, "*");
					ContextRefresher contextRefresher = ctx.getBean("contextRefresher", ContextRefresher.class);

					refresh(ctx, "alpha.value", "new");

					verifyNoInteractions(contextRefresher);
					assertThat(ctx.getBean(Alpha.class).value()).isEqualTo("new");
					assertThat(ctx.getEnvironment().getProperty(KEY_PREFIXES_PROPERTY)).isEqualTo("*");

					refresh(ctx, "beta.value", "new");

					verify(contextRefresher).refresh();
				});
	}

	private void touchAll(ConfigurableApplicationContext ctx) {
		ctx.getBean(Alpha.class).value();
		ctx.getBean(Beta.class).value();
		ctx.getBean(Outer.class).cached();
		ctx.getBean(Programmatic.class).value();
		ctx.getBean(Ctor.class).value();
		ctx.getBean(Chained.class).value();
		ctx.getBean(PoolHolder.class).cached();
	}

	private void refresh(ConfigurableApplicationContext ctx, String key, String newValue) {
		props.put(key, newValue);
		ctx.getBean(SpecificBeanRefreshHandler.class).refresh(Set.of(key));
	}

	@Test
	void shouldRefreshOnlyAffectedBeanAndItsDependents() {
		runner().withUserConfiguration(Beans.class).run(ctx -> {
			touchAll(ctx);
			int alphaBefore = Counters.get("Alpha");
			int betaBefore = Counters.get("Beta");
			int outerBefore = Counters.get("Outer");

			refresh(ctx, "inner.value", "new");

			// Inner and its dependent Outer are rebuilt; Alpha and Beta are untouched.
			assertThat(ctx.getBean(Outer.class).cached()).isEqualTo("new");
			assertThat(Counters.get("Outer")).isEqualTo(outerBefore + 1);
			assertThat(ctx.getBean(Alpha.class).value()).isEqualTo("old");
			assertThat(ctx.getBean(Beta.class).value()).isEqualTo("old");
			assertThat(Counters.get("Alpha")).isEqualTo(alphaBefore);
			assertThat(Counters.get("Beta")).isEqualTo(betaBefore);
		});
	}

	@Test
	void shouldRefreshProgrammaticEnvironmentLookup() {
		runner().withUserConfiguration(Beans.class).run(ctx -> {
			touchAll(ctx);
			refresh(ctx, "programmatic.value", "new");
			assertThat(ctx.getBean(Programmatic.class).value()).isEqualTo("new");
		});
	}

	@Test
	void shouldRefreshConstructorValue() {
		runner().withUserConfiguration(Beans.class).run(ctx -> {
			touchAll(ctx);
			refresh(ctx, "ctor.value", "new");
			assertThat(ctx.getBean(Ctor.class).value()).isEqualTo("new");
		});
	}

	@Test
	void shouldRefreshPlaceholderChainKey() {
		runner().withUserConfiguration(Beans.class).run(ctx -> {
			touchAll(ctx);
			refresh(ctx, "chain.b", "new");
			assertThat(ctx.getBean(Chained.class).value()).isEqualTo("new");
		});
	}

	@Test
	void shouldRefreshDependentOfChangedConfigurationProperties() {
		runner().withUserConfiguration(Beans.class).run(ctx -> {
			touchAll(ctx);
			refresh(ctx, "pool.max-size", "10");
			assertThat(ctx.getBean(PoolHolder.class).cached()).isEqualTo("10");
		});
	}

	/**
	 * When a factory method overrides the class prefix, a change to the bound key must
	 * rebind the properties and invalidate the scoped bean that cached their value.
	 */
	@Test
	@DisplayName("Factory method prefix takes precedence when refreshing dependent beans")
	void shouldRefreshDependentUsingFactoryMethodPropertiesPrefix() {
		ApplicationContextRunner contextRunner = runner().withUserConfiguration(MethodPoolPropertiesConfiguration.class);
		props.put("method-pool.max-size", "7");
		contextRunner.run(ctx -> {
			PoolProperties properties = ctx.getBean(PoolProperties.class);
			PoolHolder holder = ctx.getBean(PoolHolder.class);
			assertThat(holder.cached()).isEqualTo("7");

			refresh(ctx, "method-pool.max-size", "10");

			assertThat(properties.getMaxSize()).isEqualTo(10);
			assertThat(holder.cached()).isEqualTo("10");
			verifyNoInteractions(ctx.getBean("contextRefresher", ContextRefresher.class));
		});
	}

	/**
	 * Prefixes registered by extensions must take the same fallback path as OpenFeign.
	 */
	@DisplayName("Unattributed extension keys fall back even when allowed")
	@ParameterizedTest
	@ValueSource(strings = { "*", "extension.client" })
	void shouldFallBackToFullRefreshForUnattributedPrefix(String prefixes) {
		runnerWithRegistry().withPropertyValues(KEY_PREFIXES_PROPERTY + "=" + prefixes).run(ctx -> {
			ctx.getBean(SpringValueRegistry.class).putRefreshScopePrefixKey("extension.client");

			refresh(ctx, "extension.client.connectTimeout", "10");

			verify(ctx.getBean("contextRefresher", ContextRefresher.class)).refresh();
		});
	}

	/**
	 * A nonempty change with no matching targets still rebinds regular configuration properties.
	 */
	@Test
	@DisplayName("No tracked targets means event-only refresh")
	void shouldPublishOnlyEnvironmentChangeWithNoTrackedTargets() {
		runner().withUserConfiguration(SingletonPropertiesConfiguration.class).run(ctx -> {
			assertThat(Counters.get("Alpha")).isZero();

			refresh(ctx, "pool.max-size", "10");

			assertThat(ctx.getBean(PoolProperties.class).getMaxSize()).isEqualTo(10);
			assertThat(Counters.get("Alpha")).isZero();
			verifyNoInteractions(ctx.getBean("contextRefresher", ContextRefresher.class));
		});
	}

	/**
	 * A no-op group change should not rebind properties or invalidate targets.
	 */
	@Test
	@DisplayName("An empty key set does not publish an environment event")
	void shouldIgnoreEmptyChanges() {
		runner().withUserConfiguration(Beans.class).run(ctx -> {
			AtomicInteger events = new AtomicInteger();
			ctx.addApplicationListener((ApplicationListener<EnvironmentChangeEvent>) event -> events.incrementAndGet());

			ctx.getBean(SpecificBeanRefreshHandler.class).refresh(Set.of());

			assertThat(events.get()).isZero();
			verifyNoInteractions(ctx.getBean("contextRefresher", ContextRefresher.class));
		});
	}

	@Test
	void shouldNotTrackReadsOutsideCreationWindow() {
		runner().withUserConfiguration(Beans.class).run(ctx -> {
			touchAll(ctx);
			RefreshScopeUsageRegistry registry = ctx.getBean(RefreshScopeUsageRegistry.class);
			props.put("late.value", "new");
			ctx.getEnvironment().getProperty("late.value");
			assertThat(registry.snapshot().findBeans(RefreshScopeUsageRegistry.normalize(Set.of("late.value")))).isEmpty();
		});
	}

	/**
	 * Uncreated targets need no refresh and must not be eagerly instantiated by property metadata lookup.
	 */
	@Test
	@DisplayName("An uncreated scoped properties bean reads the new value on first use")
	void shouldLeaveUncreatedScopedPropertiesBeanAlone() {
		runner().withUserConfiguration(LazyPropertiesConfiguration.class).run(ctx -> {
			assertThat(Counters.get("LazyProperties")).isZero();

			refresh(ctx, "lazy-props.max-size", "10");

			assertThat(Counters.get("LazyProperties")).isZero();
			assertThat(ctx.getBean("lazyProperties", LazyProps.class).getMaxSize()).isEqualTo(10);
		});
	}

	/**
	 * A class-level properties target must be invalidated when a list element is added.
	 */
	@Test
	@DisplayName("Class-level scoped properties refresh when a list grows")
	void shouldRefreshClassLevelConfigurationProperties() {
		runnerWithRegistry().withPropertyValues(KEY_PREFIXES_PROPERTY + "=class-props.routes")
				.withUserConfiguration(ScopedPropertiesConfiguration.class).run(ctx -> {
					ClassProperties properties = ctx.getBean(ClassProperties.class);
					assertThat(properties.getRoutes()).containsExactly("old");

					refresh(ctx, "class-props.routes[1]", "new");

					assertThat(properties.getRoutes()).containsExactly("old", "new");
					verifyNoInteractions(ctx.getBean("contextRefresher", ContextRefresher.class));
				});
	}

	/**
	 * The Binder must attribute a factory method's configuration reads to its scoped target.
	 */
	@Test
	@DisplayName("Method-level scoped properties refresh with a relaxed key")
	void shouldRefreshMethodLevelConfigurationProperties() {
		runnerWithRegistry().withPropertyValues(KEY_PREFIXES_PROPERTY + "=lazy-props.max-size")
				.withUserConfiguration(LazyPropertiesConfiguration.class).run(ctx -> {
					LazyProps properties = ctx.getBean(LazyProps.class);
					assertThat(properties.getMaxSize()).isZero();

					refresh(ctx, "lazy-props.maxSize", "10");

					assertThat(properties.getMaxSize()).isEqualTo(10);
					assertThat(Counters.get("LazyProperties")).isEqualTo(2);
					verifyNoInteractions(ctx.getBean("contextRefresher", ContextRefresher.class));
				});
	}

	@Configuration(proxyBeanMethods = false)
	@EnableConfigurationProperties
	@Import(ClassProperties.class)
	static class ScopedPropertiesConfiguration {
	}

	@RefreshScope
	@ConfigurationProperties("class-props")
	static class ClassProperties {

		private List<String> routes;

		public List<String> getRoutes() {
			return routes;
		}

		public void setRoutes(List<String> routes) {
			this.routes = routes;
		}
	}

	@Configuration(proxyBeanMethods = false)
	@EnableConfigurationProperties(PoolProperties.class)
	static class SingletonPropertiesConfiguration {
	}

	@Configuration(proxyBeanMethods = false)
	@EnableConfigurationProperties
	@Import(PoolHolder.class)
	static class MethodPoolPropertiesConfiguration {

		@Bean
		@ConfigurationProperties("method-pool")
		PoolProperties methodPoolProperties() {
			return new PoolProperties();
		}
	}

	@Configuration(proxyBeanMethods = false)
	static class LazyPropertiesConfiguration {

		@Bean
		@Lazy
		@RefreshScope
		@ConfigurationProperties("lazy-props")
		LazyProps lazyProperties() {
			Counters.inc("LazyProperties");
			return new LazyProps();
		}
	}

	static class LazyProps {

		private int maxSize;

		public int getMaxSize() {
			return maxSize;
		}

		public void setMaxSize(int maxSize) {
			this.maxSize = maxSize;
		}
	}

	private static final class Counters {
		private static final Map<String, AtomicInteger> VALUES = new ConcurrentHashMap<>();

		static void inc(String name) {
			VALUES.computeIfAbsent(name, k -> new AtomicInteger()).incrementAndGet();
		}

		static int get(String name) {
			AtomicInteger value = VALUES.get(name);
			return value == null ? 0 : value.get();
		}

		static void clear() {
			VALUES.clear();
		}
	}

	@Configuration(proxyBeanMethods = false)
	@EnableConfigurationProperties(PoolProperties.class)
	@Import({Alpha.class, Beta.class, Inner.class, Outer.class, Programmatic.class, Ctor.class,
			Chained.class, PoolHolder.class})
	static class Beans {
	}

	@Component("alpha")
	@RefreshScope
	static class Alpha {
		@Value("${alpha.value}")
		private String value;

		@PostConstruct
		void init() {
			Counters.inc("Alpha");
		}

		String value() {
			return value;
		}
	}

	@Component("beta")
	@RefreshScope
	static class Beta {
		@Value("${beta.value}")
		private String value;

		@PostConstruct
		void init() {
			Counters.inc("Beta");
		}

		String value() {
			return value;
		}
	}

	@Component("inner")
	@RefreshScope
	static class Inner {
		@Value("${inner.value}")
		private String value;

		public String get() {
			return value;
		}
	}

	@Component("outer")
	@RefreshScope
	static class Outer {
		@Autowired
		private Inner inner;
		private String cached;

		@PostConstruct
		void init() {
			Counters.inc("Outer");
			cached = inner.get();
		}

		String cached() {
			return cached;
		}
	}

	@Component("programmatic")
	@RefreshScope
	static class Programmatic {
		@Autowired
		private Environment environment;
		private String value;

		@PostConstruct
		void init() {
			value = environment.getProperty("programmatic.value");
		}

		String value() {
			return value;
		}
	}

	@Component("ctor")
	@RefreshScope
	static class Ctor {
		private final String value;

		Ctor(@Value("${ctor.value}") String value) {
			this.value = value;
		}

		String value() {
			return value;
		}
	}

	@Component("chained")
	@RefreshScope
	static class Chained {
		@Value("${chain.a}")
		private String value;

		String value() {
			return value;
		}
	}

	@Component("poolHolder")
	@RefreshScope
	static class PoolHolder {
		@Autowired
		private PoolProperties props;
		private String cached;

		@PostConstruct
		void init() {
			cached = String.valueOf(props.getMaxSize());
		}

		String cached() {
			return cached;
		}
	}

	@Component
	@ConfigurationProperties("pool")
	static class PoolProperties {
		private int maxSize;

		public int getMaxSize() {
			return maxSize;
		}

		public void setMaxSize(int maxSize) {
			this.maxSize = maxSize;
		}
	}
}
