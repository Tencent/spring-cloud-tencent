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

import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.aop.scope.ScopedProxyUtils;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.source.ConfigurationPropertyName;
import org.springframework.core.annotation.AnnotatedElementUtils;

/**
 * Finds affected targets using creation-time reads and Spring's registered bean dependencies.
 */
public class AffectedRefreshScopeBeanResolver {

	private final RefreshScopeUsageRegistry usageRegistry;

	private final ConfigurableListableBeanFactory beanFactory;

	public AffectedRefreshScopeBeanResolver(RefreshScopeUsageRegistry usageRegistry,
			ConfigurableListableBeanFactory beanFactory) {
		this.usageRegistry = usageRegistry;
		this.beanFactory = beanFactory;
	}

	List<String> resolve(Set<ConfigurationPropertyName> changedKeys) {
		RefreshScopeUsageRegistry.Snapshot snapshot = usageRegistry.snapshot();
		Set<String> roots = snapshot.findBeans(changedKeys);
		roots.addAll(configurationPropertiesRoots(changedKeys));

		Set<String> visited = new HashSet<>();
		Deque<String> affected = new ArrayDeque<>();
		for (String root : roots) {
			collectDependents(root, snapshot, visited, affected);
		}
		return List.copyOf(affected);
	}

	private Set<String> configurationPropertiesRoots(Set<ConfigurationPropertyName> changedKeys) {
		Set<String> result = new HashSet<>();
		// ConfigurationPropertiesBean.getAll() would instantiate unrelated lazy beans and targets.
		for (String name : beanFactory.getSingletonNames()) {
			if (isRefreshTarget(ScopedProxyUtils.getTargetBeanName(name))
					|| beanFactory.getDependentBeans(name).length == 0) {
				continue;
			}
			ConfigurationProperties properties = findConfigurationProperties(name);
			if (properties == null) {
				continue;
			}
			ConfigurationPropertyName prefix = ConfigurationPropertyName.of(properties.prefix());
			if (prefix.isEmpty() || RefreshScopeUsageRegistry.matches(prefix, changedKeys)) {
				result.add(name);
			}
		}
		return result;
	}

	private ConfigurationProperties findConfigurationProperties(String name) {
		// Boot binds with the factory method annotation before checking the bean type.
		if (beanFactory.containsBeanDefinition(name)
				&& beanFactory.getMergedBeanDefinition(name) instanceof RootBeanDefinition definition) {
			Method factoryMethod = definition.getResolvedFactoryMethod();
			if (factoryMethod != null) {
				ConfigurationProperties properties = AnnotatedElementUtils.findMergedAnnotation(
						factoryMethod, ConfigurationProperties.class);
				if (properties != null) {
					return properties;
				}
			}
		}
		return beanFactory.findAnnotationOnBean(name, ConfigurationProperties.class, false);
	}

	private void collectDependents(String name, RefreshScopeUsageRegistry.Snapshot snapshot,
			Set<String> visited, Deque<String> affected) {
		if (!visited.add(name)) {
			return;
		}
		boolean refreshTarget = isRefreshTarget(name);
		String proxyName = ScopedProxyUtils.isScopedTarget(name) ? ScopedProxyUtils.getOriginalBeanName(name) : name;
		for (String dependent : beanFactory.getDependentBeans(proxyName)) {
			if (isRefreshTarget(dependent) || beanFactory.containsSingleton(dependent)) {
				collectDependents(dependent, snapshot, visited, affected);
			}
		}
		for (String dependent : snapshot.getDependents(name)) {
			collectDependents(dependent, snapshot, visited, affected);
		}
		if (refreshTarget) {
			// Invalidate prerequisites first so an outer bean cannot be rebuilt from an old inner target.
			affected.addFirst(name);
		}
	}

	private boolean isRefreshTarget(String name) {
		return beanFactory.containsBeanDefinition(name)
				&& "refresh".equals(beanFactory.getMergedBeanDefinition(name).getScope());
	}
}
