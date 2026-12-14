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

package com.tencent.cloud.polaris.registry.ai;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;

import com.tencent.polaris.api.config.global.GlobalConfig;
import com.tencent.polaris.api.config.global.ServerConnectorConfig;
import com.tencent.polaris.api.core.ProviderAPI;
import com.tencent.polaris.api.exception.ErrorCode;
import com.tencent.polaris.api.exception.PolarisException;
import com.tencent.polaris.api.rpc.InstanceDeregisterRequest;
import com.tencent.polaris.api.rpc.InstanceRegisterRequest;
import com.tencent.polaris.client.api.SDKContext;
import com.tencent.polaris.client.util.NamedThreadFactory;
import com.tencent.polaris.factory.api.DiscoveryAPIFactory;
import com.tencent.polaris.factory.config.ConfigurationImpl;
import com.tencent.polaris.factory.config.provider.LosslessConfigImpl;
import com.tencent.polaris.specification.api.v1.model.CodeProto;

import static java.util.concurrent.TimeUnit.SECONDS;

/**
 * Maintains the local instance in an independent Polaris registry.
 */
public final class AiRegistryRegistrar implements AutoCloseable {

	private static final String GRPC = "grpc";

	private static final int INITIAL_RETRY_SECONDS = 5;

	private static final int MAX_RETRY_SECONDS = 60;

	private final String address;

	private final boolean primaryRegisterEnabled;

	private final AiRegistryLog log;

	private final ScheduledThreadPoolExecutor executor;

	private final Function<ConfigurationImpl, ProviderAPI> providerFactory;

	private Registration active;

	private boolean closed;

	AiRegistryRegistrar(String address, String loggingPath, boolean primaryRegisterEnabled) {
		this(address, loggingPath, primaryRegisterEnabled,
				new ScheduledThreadPoolExecutor(1, new NamedThreadFactory("ai-registry")), AiRegistryRegistrar::createProvider);
	}

	AiRegistryRegistrar(String address, String loggingPath, boolean primaryRegisterEnabled,
			ScheduledThreadPoolExecutor executor, Function<ConfigurationImpl, ProviderAPI> providerFactory) {
		this.address = address;
		this.primaryRegisterEnabled = primaryRegisterEnabled;
		this.log = new AiRegistryLog(loggingPath);
		this.executor = executor;
		this.executor.setRemoveOnCancelPolicy(true);
		this.providerFactory = providerFactory;
	}

	public synchronized void register(InstanceRegisterRequest primaryRequest, GlobalConfig primaryConfig) {
		if (closed || !primaryRegisterEnabled) {
			return;
		}
		InstanceIdentity identity = new InstanceIdentity(primaryRequest.getNamespace(), primaryRequest.getService(),
				primaryRequest.getHost(), primaryRequest.getPort());
		if (active != null && active.identity.equals(identity)) {
			return;
		}
		deregister();
		Registration registration = new Registration(identity, primaryRequest.getProtocol(),
				primaryRequest.getVersion(), primaryRequest.getWeight());
		active = registration;
		registration.task = executor.schedule(() -> start(registration, primaryConfig), 0, SECONDS);
	}

	public synchronized void deregister() {
		Registration registration = active;
		if (registration == null) {
			return;
		}
		active = null;
		registration.task.cancel(false);
		executor.execute(() -> stop(registration));
	}

	@Override
	public void close() {
		synchronized (this) {
			if (closed) {
				return;
			}
			closed = true;
			deregister();
			executor.shutdown();
		}
		try {
			executor.awaitTermination(5, SECONDS);
		}
		catch (InterruptedException exception) {
			Thread.currentThread().interrupt();
		}
	}

	private void start(Registration registration, GlobalConfig primaryConfig) {
		if (!isActive(registration)) {
			return;
		}
		try {
			registration.addresses = parseAddresses(address);
			if (overlapsPrimary(registration.addresses, primaryConfig)) {
				log.warn("Skipping AI registry: its addresses overlap the primary Polaris addresses", null);
				return;
			}
		}
		catch (RuntimeException exception) {
			log.warn("Skipping AI registry: expected a comma-separated list of grpc://host:port addresses", null);
			return;
		}
		attempt(registration, INITIAL_RETRY_SECONDS);
	}

	private void attempt(Registration registration, int backoffSeconds) {
		if (!isActive(registration)) {
			return;
		}
		String target = registration.identity + " at " + registration.addresses;
		try {
			if (registration.provider == null) {
				registration.provider = providerFactory.apply(configuration(registration.addresses, registration.identity.host()));
			}
			if (!isActive(registration)) {
				return;
			}
			registration.instanceId = registration.provider.registerInstance(registration.newRequest()).getInstanceId();
			log.info("Registered " + target + " as " + registration.instanceId);
		}
		catch (RuntimeException | LinkageError exception) {
			if (isRetryable(exception)) {
				int delay = Math.min(MAX_RETRY_SECONDS, backoffSeconds + ThreadLocalRandom.current().nextInt(backoffSeconds / 5 + 1));
				int nextBackoff = Math.min(MAX_RETRY_SECONDS, backoffSeconds * 2);
				synchronized (this) {
					if (active == registration) {
						registration.task = executor.schedule(() -> attempt(registration, nextBackoff), delay, SECONDS);
					}
					else {
						return;
					}
				}
				log.warn("Could not register " + target + "; retrying in " + delay + "s", exception);
			}
			else {
				log.warn("Could not register " + target + "; not retrying", exception);
				destroyProvider(registration);
			}
		}
	}

	private synchronized boolean isActive(Registration registration) {
		return active == registration;
	}

	private void stop(Registration registration) {
		try {
			if (registration.instanceId != null) {
				registration.provider.deRegister(registration.identity.deregisterRequest(registration.instanceId));
				log.info("Deregistered " + registration.identity + " from " + registration.addresses);
			}
		}
		catch (RuntimeException | LinkageError exception) {
			log.warn("Could not deregister " + registration.identity + " from " + registration.addresses, exception);
		}
		finally {
			destroyProvider(registration);
		}
	}

	private void destroyProvider(Registration registration) {
		if (registration.provider == null) {
			return;
		}
		try {
			registration.provider.destroy();
		}
		catch (RuntimeException | LinkageError exception) {
			log.warn("Could not destroy the AI registry SDK for " + registration.identity, exception);
		}
		finally {
			registration.provider = null;
		}
	}

	private static boolean isRetryable(Throwable exception) {
		if (!(exception instanceof PolarisException polarisException)) {
			return false;
		}
		return polarisException.getCode() == ErrorCode.API_TIMEOUT || polarisException.getCode() == ErrorCode.NETWORK_ERROR
				|| polarisException.getCode() == ErrorCode.CONNECT_ERROR
				|| polarisException.getServerErrCode() == CodeProto.Code.InstanceRegisTimeout_VALUE;
	}

	private static List<String> parseAddresses(String value) {
		List<String> addresses = new ArrayList<>();
		for (String part : value.split(",", -1)) {
			URI uri = URI.create(part.trim());
			if (!GRPC.equalsIgnoreCase(uri.getScheme()) || !isEndpoint(uri)) {
				throw new IllegalArgumentException("Invalid AI registry endpoint");
			}
			addresses.add(uri.getHost() + ":" + uri.getPort());
		}
		return addresses;
	}

	private static boolean isEndpoint(URI uri) {
		return uri.getHost() != null && uri.getPort() > 0 && uri.getPort() <= 65535 && uri.getRawUserInfo() == null
				&& uri.getRawQuery() == null && uri.getRawFragment() == null
				&& ("".equals(uri.getRawPath()) || "/".equals(uri.getRawPath()));
	}

	private static boolean overlapsPrimary(List<String> addresses, GlobalConfig primaryConfig) {
		List<String> normalized = addresses.stream().map(AiRegistryRegistrar::normalize).toList();
		List<? extends ServerConnectorConfig> connectors = primaryConfig.getServerConnectors();
		if (connectors == null || connectors.isEmpty()) {
			connectors = List.of(primaryConfig.getServerConnector());
		}
		return connectors.stream().filter(connector -> GRPC.equalsIgnoreCase(connector.getProtocol()))
				.flatMap(connector -> connector.getAddresses().stream()).map(AiRegistryRegistrar::normalize)
				.anyMatch(normalized::contains);
	}

	private static String normalize(String address) {
		try {
			URI uri = URI.create(address.contains("://") ? address.trim() : GRPC + "://" + address.trim());
			if (!isEndpoint(uri)) {
				return "";
			}
			String host = uri.getHost().toLowerCase(Locale.ROOT);
			if (host.startsWith("[") && !host.contains("%")) {
				host = InetAddress.getByName(host).getHostAddress();
			}
			else if (host.endsWith(".")) {
				host = host.substring(0, host.length() - 1);
			}
			return host + ":" + uri.getPort();
		}
		catch (IllegalArgumentException | UnknownHostException exception) {
			return "";
		}
	}

	private static ConfigurationImpl configuration(List<String> addresses, String host) {
		ConfigurationImpl configuration = new ConfigurationImpl();
		configuration.setDefault();
		configuration.getGlobal().getServerConnector().setProtocol(GRPC);
		configuration.getGlobal().getServerConnector().setAddresses(addresses);
		configuration.getGlobal().getAPI().setBindIP(host);
		configuration.getGlobal().getAPI().setReportEnable(false);
		configuration.getGlobal().getStatReporter().setEnable(false);
		configuration.getGlobal().getEventReporter().setEnable(false);
		configuration.getGlobal().getTraceReporter().setEnable(false);
		configuration.getConsumer().getLocalCache().setPersistEnable(false);
		((LosslessConfigImpl) configuration.getProvider().getLossless()).setEnable(false);
		return configuration;
	}

	private static ProviderAPI createProvider(ConfigurationImpl configuration) {
		SDKContext context = SDKContext.initContextByConfig(configuration);
		try {
			return DiscoveryAPIFactory.createProviderAPIByContext(context);
		}
		catch (RuntimeException | LinkageError exception) {
			try {
				context.close();
			}
			catch (RuntimeException | LinkageError cleanupException) {
				exception.addSuppressed(cleanupException);
			}
			throw exception;
		}
	}

	private record InstanceIdentity(String namespace, String service, String host, int port) {

		InstanceDeregisterRequest deregisterRequest(String instanceId) {
			InstanceDeregisterRequest request = new InstanceDeregisterRequest();
			request.setInstanceID(instanceId);
			request.setNamespace(namespace);
			request.setService(service);
			request.setHost(host);
			request.setPort(port);
			return request;
		}

		@Override
		public String toString() {
			return namespace + "/" + service + " " + host + ":" + port;
		}
	}

	private static final class Registration {

		private final InstanceIdentity identity;

		private final String protocol;

		private final String version;

		private final Integer weight;

		private ScheduledFuture<?> task;

		private List<String> addresses;

		private ProviderAPI provider;

		private String instanceId;

		private Registration(InstanceIdentity identity, String protocol, String version, Integer weight) {
			this.identity = identity;
			this.protocol = protocol;
			this.version = version;
			this.weight = weight;
		}

		private InstanceRegisterRequest newRequest() {
			InstanceRegisterRequest request = new InstanceRegisterRequest();
			request.setNamespace(identity.namespace());
			request.setService(identity.service());
			request.setHost(identity.host());
			request.setPort(identity.port());
			request.setProtocol(protocol);
			request.setVersion(version);
			request.setWeight(weight);
			return request;
		}
	}
}
