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
import java.util.regex.Pattern;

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

	private static final Pattern KEY_PREFIX = Pattern.compile("[a-z0-9]+(?:-[a-z0-9]+)*(?:\\.[a-z0-9]+(?:-[a-z0-9]+)*)*");

	private static final String KEY_SEGMENT = "[a-zA-Z0-9][a-zA-Z0-9_-]*";

	private static final String KEY_INDICES = "(?:\\[[^\\[\\]\\p{Cntrl}]+\\])*";

	private static final Pattern PROPERTY_KEY = Pattern.compile(KEY_SEGMENT + KEY_INDICES
			+ "(?:\\." + KEY_SEGMENT + KEY_INDICES + ")*");

	private final AffectedRefreshScopeBeanResolver resolver;

	private final SpringValueRegistry springValueRegistry;

	private final PolarisRefreshScope refreshScope;

	private final ContextRefresher contextRefresher;

	private final ConfigurableApplicationContext context;

	private final boolean allKeys;

	private final List<ConfigurationPropertyName> keyPrefixes;

	public SpecificBeanRefreshHandler(AffectedRefreshScopeBeanResolver resolver, SpringValueRegistry springValueRegistry,
			PolarisRefreshScope refreshScope, ContextRefresher contextRefresher, ConfigurableApplicationContext context) {
		this(resolver, springValueRegistry, refreshScope, contextRefresher, context, List.of("*"));
	}

	public SpecificBeanRefreshHandler(AffectedRefreshScopeBeanResolver resolver, SpringValueRegistry springValueRegistry,
			PolarisRefreshScope refreshScope, ContextRefresher contextRefresher, ConfigurableApplicationContext context,
			List<String> keyPrefixes) {
		this.resolver = resolver;
		this.springValueRegistry = springValueRegistry;
		this.refreshScope = refreshScope;
		this.contextRefresher = contextRefresher;
		this.context = context;
		this.allKeys = keyPrefixes.equals(List.of("*"));
		this.keyPrefixes = allKeys ? List.of() : keyPrefixes.stream().map(SpecificBeanRefreshHandler::parsePrefix).toList();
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
		if (!allKeys && !matchesKeyPrefixes(changedKeys, changed)) {
			LOGGER.info("[SCT Config] Falling back to full refresh for keys outside selective refresh prefixes in {}", changedKeys);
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

	private boolean matchesKeyPrefixes(Set<String> changedKeys, Set<ConfigurationPropertyName> changed) {
		// Relaxed normalization can drop malformed characters and empty segments.
		return changedKeys.stream().allMatch(key -> key != null && PROPERTY_KEY.matcher(key).matches())
				&& changed.stream().allMatch(key -> keyPrefixes.stream()
						.anyMatch(prefix -> prefix.equals(key) || prefix.isAncestorOf(key)));
	}

	private static ConfigurationPropertyName parsePrefix(String prefix) {
		if (prefix == null || !KEY_PREFIX.matcher(prefix).matches()) {
			throw new IllegalArgumentException("Invalid specific-bean-key-prefixes entry '" + prefix
					+ "': use dotted kebab-case prefixes or '*' on its own");
		}
		return ConfigurationPropertyName.of(prefix);
	}
}
