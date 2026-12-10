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

package com.tencent.cloud.polaris.eager.instrument.loadbalancer;

import java.util.LinkedHashSet;
import java.util.List;

import com.tencent.polaris.api.utils.CollectionUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.cloud.loadbalancer.support.LoadBalancerClientFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.context.SmartLifecycle;

/**
 * @author Yuwei Fu
 */
public class PolarisLoadBalancerEagerContextInitializer implements SmartLifecycle {

	private static final Logger LOG = LoggerFactory.getLogger(PolarisLoadBalancerEagerContextInitializer.class);

	private final ApplicationContext applicationContext;

	private final List<String> serviceNames;

	private volatile boolean running;

	public PolarisLoadBalancerEagerContextInitializer(LoadBalancerClientFactory factory, List<String> serviceNames) {
		this(factory == null ? null : factory.getParent(), serviceNames);
	}

	private PolarisLoadBalancerEagerContextInitializer(ApplicationContext applicationContext, List<String> serviceNames) {
		this.applicationContext = applicationContext;
		this.serviceNames = serviceNames;
	}

	public static PolarisLoadBalancerEagerContextInitializer forApplicationContext(ApplicationContext applicationContext,
			List<String> serviceNames) {
		return new PolarisLoadBalancerEagerContextInitializer(applicationContext, serviceNames);
	}

	@Override
	public void start() {
		LOG.info("spring cloud eager-load start");
		if (!CollectionUtils.isEmpty(serviceNames)) {
			for (String serviceName : new LinkedHashSet<>(serviceNames)) {
				LoadBalancerWarmUpUtils.warmUpInstances(applicationContext, serviceName);
			}
		}
		running = true;
		LOG.info("spring cloud eager-load end");
	}

	@Override
	public void stop() {
		running = false;
	}

	@Override
	public boolean isRunning() {
		return running;
	}

	@Override
	public int getPhase() {
		return 10;
	}
}
