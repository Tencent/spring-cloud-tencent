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

package com.tencent.cloud.polaris.registry;

import java.nio.file.Path;

import com.tencent.cloud.polaris.context.PolarisSDKContextManager;
import com.tencent.cloud.polaris.context.config.PolarisContextAutoConfiguration;
import com.tencent.cloud.polaris.discovery.PolarisDiscoveryAutoConfiguration;
import com.tencent.cloud.polaris.discovery.PolarisDiscoveryClientConfiguration;
import com.tencent.cloud.polaris.registry.ai.AiRegistryRegistrar;
import com.tencent.polaris.test.mock.discovery.NamingServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.cloud.client.serviceregistry.AutoServiceRegistrationAutoConfiguration;
import org.springframework.context.annotation.Configuration;

import static com.tencent.polaris.test.common.Consts.PORT;
import static com.tencent.polaris.test.common.Consts.SERVICE_PROVIDER;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Test for {@link PolarisServiceRegistryAutoConfiguration}.
 *
 * @author Haotian Zhang
 */
public class PolarisServiceRegistryAutoConfigurationTest {

	private static NamingServer namingServer;

	private final WebApplicationContextRunner contextRunner = new WebApplicationContextRunner()
			.withConfiguration(AutoConfigurations.of(
					PolarisContextAutoConfiguration.class,
					PolarisServiceRegistryAutoConfiguration.class,
					PolarisDiscoveryClientConfiguration.class))
			.withPropertyValues("spring.application.name=" + SERVICE_PROVIDER)
			.withPropertyValues("server.port=" + PORT)
			.withPropertyValues("spring.cloud.polaris.address=grpc://127.0.0.1:10081");

	@BeforeAll
	static void beforeAll() throws Exception {
		namingServer = NamingServer.startNamingServer(10081);
	}

	@AfterAll
	static void afterAll() {
		if (null != namingServer) {
			namingServer.terminate();
		}
	}

	@BeforeEach
	void setUp() {
		PolarisSDKContextManager.innerDestroy();
	}

	@Test
	public void testDefaultInitialization() {
		this.contextRunner.run(context -> {
			assertThat(context).hasSingleBean(PolarisDiscoveryAutoConfiguration.class);
			assertThat(context).hasSingleBean(AutoServiceRegistrationAutoConfiguration.class);
			assertThat(context).doesNotHaveBean(AiRegistryRegistrar.class);
		});
	}

	/**
	 * Verify an address alone does not create a registrar or its log directory.
	 */
	@Test
	@DisplayName("An AI registry address does not enable registration by itself")
	void doesNotEnableAiRegistryWithAddressOnly(@TempDir Path loggingPath) {
		this.contextRunner.withPropertyValues("spring.cloud.polaris.ai-registry.address=grpc://127.0.0.1:18091",
				"spring.cloud.polaris.logging.path=" + loggingPath).run(context -> {
					assertThat(context).doesNotHaveBean(AiRegistryRegistrar.class);
					assertThat(loggingPath.resolve("ai-registry")).doesNotExist();
				});
	}

	/**
	 * Verify opting in creates one internal registrar, not a second Spring service registry.
	 */
	@Test
	@DisplayName("Enable AI registry without adding another service registry")
	void enablesOneAiRegistry() {
		this.contextRunner.withPropertyValues("spring.cloud.polaris.ai-registry.enabled=true",
				"spring.cloud.polaris.ai-registry.address=grpc://127.0.0.1:18091").run(context -> {
					assertThat(context).hasSingleBean(AiRegistryRegistrar.class);
					assertThat(context).hasSingleBean(PolarisServiceRegistry.class);
				});
	}

	/**
	 * Verify opting in does not create a registrar when the primary registry is disabled.
	 */
	@Test
	@DisplayName("Do not create an AI registry without a primary registry")
	void doesNotEnableAiRegistryWithoutPrimaryRegistry() {
		this.contextRunner.withPropertyValues("spring.cloud.polaris.discovery.register=false",
				"spring.cloud.polaris.ai-registry.enabled=true",
				"spring.cloud.polaris.ai-registry.address=grpc://127.0.0.1:18091").run(context -> {
					assertThat(context).doesNotHaveBean(PolarisServiceRegistry.class);
					assertThat(context).doesNotHaveBean(AiRegistryRegistrar.class);
				});
	}

	@Configuration
	@EnableAutoConfiguration
	static class PolarisServiceRegistryAutoConfiguration {

	}
}
