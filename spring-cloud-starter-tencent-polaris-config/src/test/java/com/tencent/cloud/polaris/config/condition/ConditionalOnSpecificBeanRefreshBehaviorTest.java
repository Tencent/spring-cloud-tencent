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

package com.tencent.cloud.polaris.config.condition;

import com.tencent.cloud.polaris.config.SpecificBeanRefreshAutoConfiguration;
import com.tencent.cloud.polaris.config.refresh.PolarisRefreshScope;
import com.tencent.cloud.polaris.config.refresh.SpecificBeanRefreshHandler;
import com.tencent.cloud.polaris.config.spring.property.SpringValueRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.cloud.autoconfigure.ConfigurationPropertiesRebinderAutoConfiguration;
import org.springframework.cloud.autoconfigure.RefreshAutoConfiguration;
import org.springframework.cloud.context.scope.refresh.RefreshScope;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Tests for {@link ConditionalOnSpecificBeanRefreshBehavior} and its scope back-off.
 */
@DisplayName("Specific bean refresh auto-configuration")
class ConditionalOnSpecificBeanRefreshBehaviorTest {

	private static final String KEY_PREFIXES_PROPERTY = "spring.cloud.polaris.config.specific-bean-key-prefixes";

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
			.withBean(SpringValueRegistry.class, () -> mock(SpringValueRegistry.class))
			.withConfiguration(AutoConfigurations.of(SpecificBeanRefreshAutoConfiguration.class,
					RefreshAutoConfiguration.class, ConfigurationPropertiesRebinderAutoConfiguration.class));

	/**
	 * The replacement scope must be the only RefreshScope in the context.
	 */
	@Test
	@DisplayName("Specific mode replaces the default scope")
	void shouldEnableSpecificBeanRefresh() {
		runner.withPropertyValues("spring.cloud.polaris.config.refresh-behavior=specific_bean", KEY_PREFIXES_PROPERTY + "=*")
				.run(context -> {
					assertThat(context).hasSingleBean(RefreshScope.class);
					assertThat(context).hasSingleBean(PolarisRefreshScope.class);
					assertThat(context).hasSingleBean(SpecificBeanRefreshHandler.class);
				});
	}

	/**
	 * Both the key and the enum value accept Spring Boot's relaxed spelling.
	 */
	@Test
	@DisplayName("Relaxed property names and enum values enable specific mode")
	void shouldUseRelaxedBinding() {
		runner.withPropertyValues("spring.cloud.polaris.config.refreshBehavior=specificBean",
					"spring.cloud.polaris.config.refresh-type=refresh_context", KEY_PREFIXES_PROPERTY + "[0]=*")
				.run(context -> assertThat(context).hasSingleBean(SpecificBeanRefreshHandler.class));
	}

	/**
	 * Applications that do not opt in must not install tracking.
	 */
	@Test
	@DisplayName("Default mode keeps Spring Cloud's scope")
	void shouldUseDefaultBehaviorWhenPropertyIsAbsent() {
		runner.run(context -> {
			assertThat(context).hasSingleBean(RefreshScope.class);
			assertThat(context).doesNotHaveBean(SpecificBeanRefreshHandler.class);
			assertThat(context).doesNotHaveBean(PolarisRefreshScope.class);
		});
	}

	/**
	 * An explicit all-beans selection also keeps the legacy path.
	 */
	@Test
	@DisplayName("All-beans mode does not install tracking")
	void shouldUseDefaultBehaviorForAllBeans() {
		runner.withPropertyValues("spring.cloud.polaris.config.refresh-behavior=all_beans", KEY_PREFIXES_PROPERTY + "=app.*")
				.run(context -> assertThat(context).doesNotHaveBean(SpecificBeanRefreshHandler.class));
	}

	/**
	 * Reflect mode must not combine field mutation with the new refresh path.
	 */
	@Test
	@DisplayName("Reflect mode ignores specific bean refresh")
	void shouldIgnoreSpecificBehaviorInReflectMode() {
		runner.withPropertyValues("spring.cloud.polaris.config.refresh-behavior=specific_bean",
					"spring.cloud.polaris.config.refresh-type=reflect", KEY_PREFIXES_PROPERTY + "=app.*")
				.run(context -> {
					assertThat(context).doesNotHaveBean(PolarisRefreshScope.class);
					assertThat(context).doesNotHaveBean(SpecificBeanRefreshHandler.class);
				});
	}

	/**
	 * Opting into precise refresh must not override Spring Cloud's disable switch.
	 */
	@Test
	@DisplayName("Spring Cloud refresh disable switch takes precedence")
	void shouldRespectSpringCloudRefreshDisabled() {
		runner.withPropertyValues("spring.cloud.polaris.config.refresh-behavior=specific_bean",
					"spring.cloud.refresh.enabled=false", KEY_PREFIXES_PROPERTY + "=*")
				.run(context -> {
					assertThat(context).doesNotHaveBean(RefreshScope.class);
					assertThat(context).doesNotHaveBean(SpecificBeanRefreshHandler.class);
				});
	}

	/**
	 * Back off regardless of the user's bean name to avoid collisions and ambiguous injection.
	 */
	@Test
	@DisplayName("User-defined scopes with either name take precedence")
	void shouldBackOffForCustomScopes() {
		ApplicationContextRunner specificRunner = runner
				.withPropertyValues("spring.cloud.polaris.config.refresh-behavior=specific_bean", KEY_PREFIXES_PROPERTY + "=*");

		specificRunner.withUserConfiguration(CustomScope.class).run(context -> {
			assertThat(context).hasSingleBean(RefreshScope.class);
			assertThat(context).hasBean("myRefreshScope");
			assertThat(context).doesNotHaveBean(SpecificBeanRefreshHandler.class);
		});
		specificRunner.withUserConfiguration(SameNameScope.class).run(context -> {
			assertThat(context).hasSingleBean(RefreshScope.class);
			assertThat(context).hasBean("refreshScope");
			assertThat(context).doesNotHaveBean(PolarisRefreshScope.class);
			assertThat(context).doesNotHaveBean(SpecificBeanRefreshHandler.class);
		});
	}

	/**
	 * Invalid entries must fail at startup instead of silently widening selective refresh.
	 */
	@DisplayName("Invalid selective refresh prefixes fail at startup")
	@ParameterizedTest
	@ValueSource(strings = { "app.*", "*,app.checkout", "app..checkout", "app.checkout.", "app.checkout[0]", "App.checkout" })
	void shouldRejectInvalidKeyPrefixes(String prefixes) {
		runner.withPropertyValues("spring.cloud.polaris.config.refresh-behavior=specific_bean",
				KEY_PREFIXES_PROPERTY + "=" + prefixes).run(context -> {
					assertThat(context).hasFailed();
					assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(IllegalArgumentException.class)
							.hasStackTraceContaining("Invalid specific-bean-key-prefixes entry");
				});
	}

	@Configuration(proxyBeanMethods = false)
	static class CustomScope {

		@Bean
		static RefreshScope myRefreshScope() {
			return new RefreshScope();
		}
	}

	@Configuration(proxyBeanMethods = false)
	static class SameNameScope {

		@Bean
		static RefreshScope refreshScope() {
			return new RefreshScope();
		}
	}
}
