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

package com.tencent.cloud.plugin.unit.config;

import java.util.List;

import com.tencent.cloud.plugin.unit.discovery.UnitFeignEagerLoadContextInitializer;
import com.tencent.cloud.plugin.unit.discovery.UnitLoadBalancerEagerContextInitializer;
import com.tencent.cloud.polaris.eager.instrument.feign.FeignEagerLoadContextInitializer;
import com.tencent.cloud.polaris.eager.instrument.loadbalancer.PolarisLoadBalancerEagerContextInitializer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;


public class UnitAutoConfigurationTest {

	private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
			.withConfiguration(AutoConfigurations.of(UnitAutoConfiguration.class))
			.withPropertyValues(
					"tsf_consul_ip=localhost"
			);

	@Test
	void shouldCreateBeansWhenConditionsMet() {
		contextRunner.run(context -> {
			assertThat(context).hasSingleBean(UnitBeanPostProcessor.class);
		});
	}

	/**
	 * Verifies that the Unit replacements skip both lifecycle warm-ups during context refresh.
	 */
	@Test
	@DisplayName("Unit mode skips both instance eager-load lifecycles")
	void skipsInstanceEagerLoadOnContextRefresh() {
		contextRunner
				.withBean(FeignEagerLoadContextInitializer.class, () -> new FeignEagerLoadContextInitializer(null, null))
				.withBean(PolarisLoadBalancerEagerContextInitializer.class,
						() -> PolarisLoadBalancerEagerContextInitializer.forApplicationContext(null, List.of("test-service")))
				.run(context -> {
					assertThat(context).hasNotFailed();
					assertThat(context.getBean(FeignEagerLoadContextInitializer.class))
							.isInstanceOf(UnitFeignEagerLoadContextInitializer.class)
							.satisfies(initializer -> assertThat(initializer.isRunning()).isFalse());
					assertThat(context.getBean(PolarisLoadBalancerEagerContextInitializer.class))
							.isInstanceOf(UnitLoadBalancerEagerContextInitializer.class)
							.satisfies(initializer -> assertThat(initializer.isRunning()).isFalse());
				});
	}
}
