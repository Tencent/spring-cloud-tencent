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

package com.tencent.cloud.polaris.registry.ai;

import com.tencent.cloud.polaris.PolarisDiscoveryProperties;
import com.tencent.cloud.polaris.registry.PolarisServiceRegistry;
import com.tencent.cloud.polaris.registry.PolarisServiceRegistryAutoConfiguration;

import org.springframework.boot.autoconfigure.AutoConfigureAfter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * Configuration for the optional AI registry.
 */
@Configuration(proxyBeanMethods = false)
@AutoConfigureAfter(PolarisServiceRegistryAutoConfiguration.class)
@ConditionalOnBean(PolarisServiceRegistry.class)
@ConditionalOnProperty(name = "spring.cloud.polaris.ai-registry.enabled", havingValue = "true")
public class AiRegistryAutoConfiguration {

	@Bean(destroyMethod = "close")
	AiRegistryRegistrar aiRegistryRegistrar(Environment environment, PolarisDiscoveryProperties discoveryProperties) {
		return new AiRegistryRegistrar(environment.getProperty("spring.cloud.polaris.ai-registry.address", ""),
				environment.getProperty("spring.cloud.polaris.logging.path"), discoveryProperties.isRegisterEnabled());
	}
}
