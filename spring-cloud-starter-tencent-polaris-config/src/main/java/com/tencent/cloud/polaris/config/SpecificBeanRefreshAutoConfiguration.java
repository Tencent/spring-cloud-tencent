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

package com.tencent.cloud.polaris.config;

import java.util.List;

import com.tencent.cloud.polaris.config.condition.ConditionalOnSpecificBeanRefreshBehavior;
import com.tencent.cloud.polaris.config.condition.SpecificBeanRefreshBehaviorCondition;
import com.tencent.cloud.polaris.config.refresh.AffectedRefreshScopeBeanResolver;
import com.tencent.cloud.polaris.config.refresh.PolarisRefreshScope;
import com.tencent.cloud.polaris.config.refresh.RefreshScopeUsageRegistry;
import com.tencent.cloud.polaris.config.refresh.SpecificBeanRefreshHandler;
import com.tencent.cloud.polaris.config.spring.property.SpringValueRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.AutoConfigureBefore;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.SearchStrategy;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.cloud.autoconfigure.RefreshAutoConfiguration;
import org.springframework.cloud.context.refresh.ContextRefresher;
import org.springframework.cloud.context.scope.refresh.RefreshScope;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.ConfigurableEnvironment;

/**
 * Auto configuration for refreshing only the refresh scope beans affected by a config change.
 *
 * @author fishtailfu
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnPolarisConfigEnabled
@ConditionalOnSpecificBeanRefreshBehavior
@ConditionalOnProperty(name = "spring.cloud.refresh.enabled", matchIfMissing = true)
@AutoConfigureBefore(RefreshAutoConfiguration.class)
public class SpecificBeanRefreshAutoConfiguration {

	private static final Logger LOGGER = LoggerFactory.getLogger(SpecificBeanRefreshAutoConfiguration.class);

	@Bean
	public static RefreshScopeUsageRegistry refreshScopeUsageRegistry() {
		return new RefreshScopeUsageRegistry();
	}

	@Bean
	@ConditionalOnMissingBean(RefreshScope.class)
	public static PolarisRefreshScope refreshScope(RefreshScopeUsageRegistry usageRegistry,
			ConfigurableEnvironment environment) {
		return new PolarisRefreshScope(usageRegistry, environment);
	}

	@Bean
	@ConditionalOnBean(value = PolarisRefreshScope.class, search = SearchStrategy.CURRENT)
	public SpecificBeanRefreshHandler specificBeanRefreshHandler(RefreshScopeUsageRegistry usageRegistry,
			SpringValueRegistry springValueRegistry, PolarisRefreshScope refreshScope,
			ContextRefresher contextRefresher, ConfigurableApplicationContext applicationContext) {
		List<String> prefixes = SpecificBeanRefreshBehaviorCondition.bindKeyPrefixes(Binder.get(applicationContext.getEnvironment()));
		AffectedRefreshScopeBeanResolver resolver = new AffectedRefreshScopeBeanResolver(
				usageRegistry, applicationContext.getBeanFactory());
		return new SpecificBeanRefreshHandler(resolver, springValueRegistry, refreshScope,
				contextRefresher, applicationContext, prefixes);
	}

	@Bean
	@ConditionalOnMissingBean(value = PolarisRefreshScope.class, search = SearchStrategy.CURRENT)
	public SmartInitializingSingleton specificBeanRefreshScopeCheck() {
		return () -> LOGGER.warn("[SCT Config] A custom RefreshScope is present. Using the default refresh behavior.");
	}
}
