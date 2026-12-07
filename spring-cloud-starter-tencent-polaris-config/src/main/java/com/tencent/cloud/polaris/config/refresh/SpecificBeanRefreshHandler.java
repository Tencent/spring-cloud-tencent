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
import java.util.List;
import java.util.Set;

import com.tencent.cloud.polaris.config.spring.property.SpringValueRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.boot.context.properties.source.ConfigurationPropertyName;
import org.springframework.cloud.context.environment.EnvironmentChangeEvent;
import org.springframework.cloud.context.refresh.ContextRefresher;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * Invalidates only affected refresh scope targets after Polaris updates the environment.
 */
public class SpecificBeanRefreshHandler {

	private static final Logger LOGGER = LoggerFactory.getLogger(SpecificBeanRefreshHandler.class);

	private final AffectedRefreshScopeBeanResolver resolver;

	private final SpringValueRegistry springValueRegistry;

	private final PolarisRefreshScope refreshScope;

	private final ContextRefresher contextRefresher;

	private final ConfigurableApplicationContext context;

	public SpecificBeanRefreshHandler(AffectedRefreshScopeBeanResolver resolver, SpringValueRegistry springValueRegistry,
			PolarisRefreshScope refreshScope, ContextRefresher contextRefresher, ConfigurableApplicationContext context) {
		this.resolver = resolver;
		this.springValueRegistry = springValueRegistry;
		this.refreshScope = refreshScope;
		this.contextRefresher = contextRefresher;
		this.context = context;
	}

	public void refresh(Set<String> changedKeys) {
		if (changedKeys == null || changedKeys.isEmpty()) {
			return;
		}
		Set<ConfigurationPropertyName> changed = RefreshScopeUsageRegistry.normalize(changedKeys);
		if (springValueRegistry.hasUnattributedRefreshScopeKey(changed)) {
			LOGGER.info("[SCT Config] Falling back to full refresh for unattributed keys in {}", changedKeys);
			contextRefresher.refresh();
			return;
		}

		// Match Spring Cloud's ordering: rebind properties before invalidating scoped targets.
		context.publishEvent(new EnvironmentChangeEvent(context, changedKeys));
		if (changed.isEmpty()) {
			return;
		}
		List<String> refreshed = new ArrayList<>();
		for (String beanName : resolver.resolve(changed)) {
			if (refreshScope.refreshTarget(beanName, context)) {
				refreshed.add(beanName);
			}
		}
		if (!refreshed.isEmpty()) {
			LOGGER.info("[SCT Config] Invalidated refresh scope beans {} for changed keys {}", refreshed, changedKeys);
		}
	}
}
