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

package com.tencent.cloud.polaris.config.condition;

import java.util.List;

import com.tencent.cloud.polaris.config.enums.RefreshBehavior;
import com.tencent.cloud.polaris.config.enums.RefreshType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.boot.autoconfigure.condition.ConditionOutcome;
import org.springframework.boot.autoconfigure.condition.SpringBootCondition;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * The specific bean refresh behavior condition.
 */
public class SpecificBeanRefreshBehaviorCondition extends SpringBootCondition {

	private static final Logger LOGGER = LoggerFactory.getLogger(SpecificBeanRefreshBehaviorCondition.class);

	private static final String KEY_PREFIXES_PROPERTY = "spring.cloud.polaris.config.specific-bean-key-prefixes";

	/**
	 * the property key of refresh behavior.
	 */
	public static final String POLARIS_CONFIG_REFRESH_BEHAVIOR = "spring.cloud.polaris.config.refresh-behavior";

	@Override
	public ConditionOutcome getMatchOutcome(ConditionContext context, AnnotatedTypeMetadata metadata) {
		Binder binder = Binder.get(context.getEnvironment());
		RefreshBehavior behavior = binder.bind(POLARIS_CONFIG_REFRESH_BEHAVIOR, RefreshBehavior.class)
				.orElse(RefreshBehavior.ALL_BEANS);
		if (behavior != RefreshBehavior.SPECIFIC_BEAN) {
			return ConditionOutcome.noMatch("specific bean refresh was not requested");
		}
		RefreshType type = binder.bind(ReflectRefreshTypeCondition.POLARIS_CONFIG_REFRESH_TYPE, RefreshType.class)
				.orElse(RefreshType.REFRESH_CONTEXT);
		if (type != RefreshType.REFRESH_CONTEXT) {
			return ConditionOutcome.noMatch("specific bean refresh requires refresh_context");
		}
		if (bindKeyPrefixes(binder).isEmpty()) {
			LOGGER.warn("[SCT Config] {} is missing or empty; using the default refresh behavior. "
					+ "Set it to '*' to enable selective refresh for all keys.", KEY_PREFIXES_PROPERTY);
			return ConditionOutcome.noMatch("specific bean refresh requires a nonempty key prefix list");
		}
		return ConditionOutcome.match("specific bean refresh was requested with key prefixes");
	}

	public static List<String> bindKeyPrefixes(Binder binder) {
		return binder.bind(KEY_PREFIXES_PROPERTY, Bindable.listOf(String.class)).orElseGet(List::of);
	}
}
