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

import org.springframework.core.env.PropertySource;

/**
 * A property source placed in front of the environment that records every property name read
 * while a refresh scope bean is being created. It never returns a value, so it does not affect
 * property resolution; the lookup continues with the real property sources.
 */
final class KeyTrackingPropertySource extends PropertySource<Object> {

	private final RefreshScopeUsageRegistry usageRegistry;

	KeyTrackingPropertySource(RefreshScopeUsageRegistry usageRegistry) {
		super("polarisRefreshScopeKeyTracking", new Object());
		this.usageRegistry = usageRegistry;
	}

	@Override
	public Object getProperty(String name) {
		usageRegistry.recordKey(name);
		return null;
	}
}
