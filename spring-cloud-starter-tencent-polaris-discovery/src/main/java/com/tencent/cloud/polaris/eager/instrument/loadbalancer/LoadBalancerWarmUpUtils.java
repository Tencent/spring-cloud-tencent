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

import java.util.List;

import com.tencent.cloud.polaris.discovery.PolarisDiscoveryClient;
import com.tencent.cloud.polaris.discovery.reactive.PolarisReactiveDiscoveryClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.cloud.loadbalancer.support.LoadBalancerClientFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

/**
 * Utility class for load balancer warm-up operations.
 * Provides common warm-up logic for eager loading services.
 *
 * @author Yuwei Fu
 */
public final class LoadBalancerWarmUpUtils {

	private static final Logger LOG = LoggerFactory.getLogger(LoadBalancerWarmUpUtils.class);

	private static final String POLARIS_DISCOVERY_CLIENT_BEAN_NAME = "polarisDiscoveryClient";

	private LoadBalancerWarmUpUtils() {
	}

	/**
	 * Warm up the service instances without creating a load balancer child context.
	 * @param factory the LoadBalancerClientFactory
	 * @param serviceName the service name to warm up
	 * @return true if warm-up succeeded, false otherwise
	 */
	public static boolean warmUp(LoadBalancerClientFactory factory, String serviceName) {
		return warmUpInstances(factory == null ? null : factory.getParent(), serviceName);
	}

	/**
	 * Query and wait for the service instances using the available Polaris discovery client.
	 * @param context the application context containing the discovery clients
	 * @param serviceName the service name to warm up
	 * @return true if discovery returned instances, false otherwise
	 */
	public static boolean warmUpInstances(ApplicationContext context, String serviceName) {
		if (context == null || !StringUtils.hasText(serviceName)) {
			return false;
		}
		try {
			List<ServiceInstance> instances;
			PolarisDiscoveryClient discoveryClient = getBlockingDiscoveryClient(context);
			if (discoveryClient != null) {
				instances = discoveryClient.getInstances(serviceName);
			}
			else {
				PolarisReactiveDiscoveryClient reactiveDiscoveryClient = context
						.getBeanProvider(PolarisReactiveDiscoveryClient.class).getIfAvailable();
				if (reactiveDiscoveryClient == null) {
					LOG.debug("[{}] eager-load skipped: no Polaris discovery client.", serviceName);
					return false;
				}
				instances = reactiveDiscoveryClient.getInstances(serviceName).collectList().block();
			}
			if (CollectionUtils.isEmpty(instances)) {
				LOG.debug("[{}] eager-load returned no instances.", serviceName);
				return false;
			}
			LOG.info("[{}] eager-load end, {} instances found.", serviceName, instances.size());
			return true;
		}
		catch (Exception e) {
			LOG.debug("[{}] eager-load failed.", serviceName, e);
			return false;
		}
	}

	private static PolarisDiscoveryClient getBlockingDiscoveryClient(ApplicationContext context) {
		PolarisDiscoveryClient client = context.getBeanProvider(PolarisDiscoveryClient.class).getIfAvailable();
		if (client != null) {
			return client;
		}
		if (context.containsBean(POLARIS_DISCOVERY_CLIENT_BEAN_NAME)
				&& context.isTypeMatch(POLARIS_DISCOVERY_CLIENT_BEAN_NAME, DiscoveryClient.class)
				&& context.getBean(POLARIS_DISCOVERY_CLIENT_BEAN_NAME) instanceof PolarisDiscoveryClient polarisClient) {
			return polarisClient;
		}
		return null;
	}
}
