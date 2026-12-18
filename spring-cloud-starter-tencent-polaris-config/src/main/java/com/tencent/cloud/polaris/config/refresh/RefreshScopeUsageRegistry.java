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

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.boot.context.properties.source.ConfigurationPropertyName;
import org.springframework.util.StringUtils;

/**
 * Tracks configuration reads and scoped dependencies for each target's creation.
 */
public final class RefreshScopeUsageRegistry {

	private final Object monitor = new Object();

	private final Map<String, Usage> completed = new HashMap<>();

	private final Set<Usage> inProgress = new HashSet<>();

	private final ThreadLocal<Deque<Usage>> creating = new ThreadLocal<>();

	void beginCreation(String beanName) {
		Deque<Usage> stack = creating.get();
		if (stack == null) {
			stack = new ArrayDeque<>();
			creating.set(stack);
		}
		Usage usage = new Usage(beanName);
		synchronized (monitor) {
			Usage parent = stack.peek();
			if (parent != null && !parent.beanName.equals(beanName)) {
				parent.dependencies.add(beanName);
			}
			inProgress.add(usage);
		}
		stack.push(usage);
	}

	void endCreation() {
		finishCreation(true);
	}

	void discardCreation() {
		finishCreation(false);
	}

	private void finishCreation(boolean successful) {
		Deque<Usage> stack = creating.get();
		Usage usage = stack.pop();
		if (stack.isEmpty()) {
			creating.remove();
		}
		synchronized (monitor) {
			inProgress.remove(usage);
			if (successful) {
				completed.put(usage.beanName, usage);
			}
		}
	}

	void recordUsage(String beanName) {
		Deque<Usage> stack = creating.get();
		if (stack != null && !stack.peek().beanName.equals(beanName)) {
			synchronized (monitor) {
				stack.peek().dependencies.add(beanName);
			}
		}
	}

	void recordKey(String key) {
		Deque<Usage> stack = creating.get();
		if (stack == null || !StringUtils.hasText(key)) {
			return;
		}
		ConfigurationPropertyName name = ConfigurationPropertyName.adapt(key, '.');
		if (!name.isEmpty()) {
			synchronized (monitor) {
				stack.peek().keys.add(name);
			}
		}
	}

	Snapshot snapshot() {
		List<Usage> usages;
		synchronized (monitor) {
			usages = new ArrayList<>(completed.values());
			// An in-progress target may already have read an old value from the environment.
			for (Usage usage : inProgress) {
				Usage copy = new Usage(usage.beanName);
				copy.keys.addAll(usage.keys);
				copy.dependencies.addAll(usage.dependencies);
				usages.add(copy);
			}
		}
		return new Snapshot(usages);
	}

	static Set<ConfigurationPropertyName> normalize(Collection<String> keys) {
		Set<ConfigurationPropertyName> result = new HashSet<>();
		for (String key : keys) {
			if (!StringUtils.hasText(key)) {
				continue;
			}
			ConfigurationPropertyName name = ConfigurationPropertyName.adapt(key, '.');
			if (!name.isEmpty()) {
				result.add(name);
			}
		}
		return result;
	}

	static boolean matches(ConfigurationPropertyName prefix, Set<ConfigurationPropertyName> changed) {
		for (ConfigurationPropertyName key : changed) {
			if (prefix.equals(key) || prefix.isAncestorOf(key)) {
				return true;
			}
		}
		return false;
	}

	static final class Snapshot {

		private final List<Usage> usages;

		private final Map<String, Set<String>> dependents = new HashMap<>();

		private Snapshot(List<Usage> usages) {
			this.usages = usages;
			for (Usage usage : usages) {
				for (String dependency : usage.dependencies) {
					dependents.computeIfAbsent(dependency, key -> new HashSet<>()).add(usage.beanName);
				}
			}
		}

		Set<String> findBeans(Set<ConfigurationPropertyName> changed) {
			Set<String> result = new HashSet<>();
			for (Usage usage : usages) {
				for (ConfigurationPropertyName key : usage.keys) {
					if (matches(key, changed)) {
						result.add(usage.beanName);
						break;
					}
				}
			}
			return result;
		}

		Set<String> getDependents(String beanName) {
			return dependents.getOrDefault(beanName, Collections.emptySet());
		}
	}

	private static final class Usage {

		private final String beanName;

		private final Set<ConfigurationPropertyName> keys = new HashSet<>();

		private final Set<String> dependencies = new HashSet<>();

		private Usage(String beanName) {
			this.beanName = beanName;
		}
	}
}
