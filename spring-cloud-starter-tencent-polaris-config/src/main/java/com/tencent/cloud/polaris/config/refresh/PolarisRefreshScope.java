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

import org.springframework.aop.scope.ScopedProxyUtils;
import org.springframework.beans.factory.ObjectFactory;
import org.springframework.cloud.context.scope.refresh.RefreshScope;
import org.springframework.cloud.context.scope.refresh.RefreshScopeRefreshedEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MutablePropertySources;

/**
 * A {@link RefreshScope} that records configuration keys read by a refresh scope bean while it
 * is being created, as well as refresh scope beans fetched while another one was being created.
 * <p>
 * Spring Cloud's {@code GenericScope} caches the target bean and only invokes the given
 * {@link ObjectFactory} on the first creation, so wrapping the factory opens the tracking window
 * exactly once per bean instance. A failed creation is closed too, so the thread local creation
 * stack never leaks.
 */
public class PolarisRefreshScope extends RefreshScope {

	private final RefreshScopeUsageRegistry usageRegistry;

	private final MutablePropertySources propertySources;

	private final KeyTrackingPropertySource trackingSource;

	public PolarisRefreshScope(RefreshScopeUsageRegistry usageRegistry,
			ConfigurableEnvironment environment) {
		this.usageRegistry = usageRegistry;
		this.propertySources = environment.getPropertySources();
		this.trackingSource = new KeyTrackingPropertySource(usageRegistry);
		installTrackingSource();
	}

	@Override
	public Object get(String name, ObjectFactory<?> objectFactory) {
		// Called on every proxy access. When another refresh scope bean is being created, this
		// records the dependency even if this bean is already cached.
		usageRegistry.recordUsage(name);
		return super.get(name, () -> {
			installTrackingSource();
			usageRegistry.beginCreation(name);
			boolean created = false;
			try {
				Object bean = objectFactory.getObject();
				created = true;
				return bean;
			}
			finally {
				if (created) {
					usageRegistry.endCreation();
				}
				else {
					usageRegistry.discardCreation();
				}
			}
		});
	}

	boolean refreshTarget(String name, ApplicationEventPublisher publisher) {
		if (ScopedProxyUtils.isScopedTarget(name)) {
			return refresh(name);
		}
		// RefreshScope.refresh(name) assumes a scoped proxy and would prepend scopedTarget.*.
		if (!destroy(name)) {
			return false;
		}
		publisher.publishEvent(new RefreshScopeRefreshedEvent(name));
		return true;
	}

	private void installTrackingSource() {
		synchronized (propertySources) {
			if (propertySources.size() == 0 || propertySources.iterator().next() != trackingSource) {
				propertySources.addFirst(trackingSource);
			}
		}
	}
}
