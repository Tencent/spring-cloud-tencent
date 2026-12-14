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

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import com.tencent.cloud.common.metadata.StaticMetadataManager;
import com.tencent.cloud.polaris.PolarisDiscoveryProperties;
import com.tencent.cloud.polaris.context.PolarisSDKContextManager;
import com.tencent.cloud.polaris.discovery.PolarisDiscoveryHandler;
import com.tencent.cloud.polaris.registry.PolarisRegistration;
import com.tencent.cloud.polaris.registry.PolarisServiceRegistry;
import com.tencent.cloud.polaris.registry.PolarisServiceRegistryAutoConfiguration;
import com.tencent.polaris.api.core.ProviderAPI;
import com.tencent.polaris.api.exception.ErrorCode;
import com.tencent.polaris.api.exception.PolarisException;
import com.tencent.polaris.api.exception.ServerCodes;
import com.tencent.polaris.api.rpc.InstanceRegisterRequest;
import com.tencent.polaris.client.api.SDKContext;
import com.tencent.polaris.factory.api.DiscoveryAPIFactory;
import com.tencent.polaris.factory.config.ConfigurationImpl;
import com.tencent.polaris.specification.api.v1.service.manage.ClientProto;
import com.tencent.polaris.specification.api.v1.service.manage.PolarisGRPCGrpc;
import com.tencent.polaris.specification.api.v1.service.manage.RequestProto;
import com.tencent.polaris.specification.api.v1.service.manage.ResponseProto;
import com.tencent.polaris.specification.api.v1.service.manage.ServiceProto;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import shade.polaris.com.google.protobuf.StringValue;
import shade.polaris.com.google.protobuf.UInt32Value;
import shade.polaris.io.grpc.Server;
import shade.polaris.io.grpc.Status;
import shade.polaris.io.grpc.netty.NettyServerBuilder;
import shade.polaris.io.grpc.stub.StreamObserver;

import org.springframework.beans.factory.support.StaticListableBeanFactory;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Tests the primary and AI registries against separate gRPC endpoints.
 *
 * @author fuyuwei01
 */
@DisplayName("Primary and AI Polaris registry integration")
class AiRegistryIntegrationTest {

	private static final String HOST = "127.0.0.1";

	private static final int SERVICE_PORT = 18080;

	@TempDir
	Path logs;

	@AfterEach
	void resetRegistryState() {
		PolarisSDKContextManager.isRegistered = false;
	}

	/**
	 * Verify primary registration survives a side outage, and side heartbeats resume without re-registering an existing instance.
	 */
	@Test
	@DisplayName("Recover initial registration and later heartbeats on independent gRPC targets")
	void recoversSideRegistryAndHeartbeats() throws Exception {
		try (RegistryServer primary = new RegistryServer("primary-id"); RegistryServer side = new RegistryServer("side-id")) {
			side.available.set(false);
			SDKContext primaryContext = SDKContext.initContextByConfig(primaryConfig(primary));
			try (ProviderAPI provider = DiscoveryAPIFactory.createProviderAPIByContext(primaryContext);
					AiRegistryRegistrar registrar = new AiRegistryRegistrar(side.address(), logs.toString(), true)) {
				PolarisServiceRegistry registry = registry(primaryContext, provider, registrar);
				PolarisRegistration registration = registration(primaryContext);
				registry.register(registration);
				assertThat(registration.getInstanceId()).isEqualTo("primary-id");
				assertThat(PolarisSDKContextManager.isRegistered).isTrue();
				ServiceProto.Instance primaryRequest = requestFrom(primary.registers, 3);
				assertThat(primaryRequest.getServiceToken().getValue()).isEqualTo("primary-token");
				assertThat(primaryRequest.getMetadataMap()).containsEntry("app-tag", "custom");
				assertThat(side.failedCalls.poll(3, SECONDS)).isEqualTo("register");
				awaitRetry();
				side.available.set(true);
				ServiceProto.Instance sideRequest = requestFrom(side.registers, 15);
				assertThat(sideRequest.getNamespace()).isEqualTo(primaryRequest.getNamespace());
				assertThat(sideRequest.getService()).isEqualTo(primaryRequest.getService());
				assertThat(sideRequest.getHost()).isEqualTo(primaryRequest.getHost());
				assertThat(sideRequest.getPort()).isEqualTo(primaryRequest.getPort());
				assertThat(sideRequest.hasServiceToken()).isFalse();
				assertThat(sideRequest.hasId()).isFalse();
				assertThat(sideRequest.getMetadataMap()).doesNotContainKey("app-tag");
				assertThat(requestFrom(primary.heartbeats, 8).getHost().getValue()).isEqualTo(HOST);
				assertThat(requestFrom(side.heartbeats, 8).getHost().getValue()).isEqualTo(HOST);

				side.failedCalls.clear();
				side.heartbeats.clear();
				side.available.set(false);
				assertThat(side.failedCalls.poll(8, SECONDS)).isEqualTo("heartbeat");
				assertThat(PolarisSDKContextManager.isRegistered).isTrue();
				side.available.set(true);
				assertThat(requestFrom(side.heartbeats, 8).getHost().getValue()).isEqualTo(HOST);
				assertThat(side.registers).isEmpty();
				assertThat(side.otherCalls).hasValue(0);

				registry.deregister(registration);
				assertThat(requestFrom(primary.deregisters, 3).getId().getValue()).isEqualTo("primary-id");
				assertThat(requestFrom(side.deregisters, 3).getId().getValue()).isEqualTo("side-id");
				assertThat(PolarisSDKContextManager.isRegistered).isFalse();
			}
		}
	}

	/**
	 * Verify the SDK re-registers after an instance disappears and resumes heartbeats on the recovered instance.
	 */
	@Test
	@DisplayName("Restore an instance removed from the side registry")
	void restoresMissingSideInstance() throws Exception {
		try (RegistryServer side = new RegistryServer("side-id");
				AiRegistryRegistrar registrar = new AiRegistryRegistrar(side.address(), logs.toString(), true)) {
			ConfigurationImpl configuration = new ConfigurationImpl();
			configuration.setDefault();
			InstanceRegisterRequest request = new InstanceRegisterRequest();
			request.setNamespace("default");
			request.setService("ai-registry-test");
			request.setHost(HOST);
			request.setPort(SERVICE_PORT);
			registrar.register(request, configuration.getGlobal());
			assertThat(requestFrom(side.registers, 15).getService().getValue()).isEqualTo("ai-registry-test");
			requestFrom(side.heartbeats, 8);
			side.present.set(false);
			assertThat(side.failedCalls.poll(8, SECONDS)).isEqualTo("not-found");
			assertThat(requestFrom(side.registers, 36).getHost().getValue()).isEqualTo(HOST);
			assertThat(requestFrom(side.heartbeats, 8).getHost().getValue()).isEqualTo(HOST);
		}
	}

	/**
	 * Verify a failed primary registration never starts the side registration.
	 */
	@Test
	@DisplayName("Do not register the side instance on primary failure")
	void skipsSideWhenPrimaryFails() throws Exception {
		try (RegistryServer side = new RegistryServer("side-id");
				AiRegistryRegistrar registrar = new AiRegistryRegistrar(side.address(), logs.toString(), true)) {
			ProviderAPI provider = mock(ProviderAPI.class);
			when(provider.registerInstance(any())).thenThrow(new PolarisException(ErrorCode.UNAUTHORIZED));
			SDKContext context = mock(SDKContext.class);
			ConfigurationImpl configuration = new ConfigurationImpl();
			configuration.setDefault();
			configuration.getGlobal().getAPI().setBindIP(HOST);
			when(context.getConfig()).thenReturn(configuration);
			PolarisServiceRegistry registry = registry(context, provider, registrar);
			assertThatExceptionOfType(PolarisException.class).isThrownBy(() -> registry.register(registration(context)));
		}
		assertThat(logs.resolve("ai-registry")).doesNotExist();
		assertThat(PolarisSDKContextManager.isRegistered).isFalse();
	}

	private void awaitRetry() {
		await().atMost(5, SECONDS).untilAsserted(() ->
				assertThat(logs.resolve("ai-registry/ai-registry.log")).content().contains("retrying in"));
	}

	private static ServiceProto.Instance requestFrom(BlockingQueue<ServiceProto.Instance> requests, int timeoutSeconds) throws Exception {
		ServiceProto.Instance request = requests.poll(timeoutSeconds, SECONDS);
		assertThat(request).isNotNull();
		return request;
	}

	private static ConfigurationImpl primaryConfig(RegistryServer server) throws IOException {
		ConfigurationImpl configuration = new ConfigurationImpl();
		configuration.setDefault();
		configuration.getGlobal().getServerConnector().setAddresses(List.of(HOST + ":" + server.server.getPort()));
		configuration.getGlobal().getAPI().setBindIP(HOST);
		configuration.getGlobal().getAPI().setTimeout(5000);
		configuration.getGlobal().getAPI().setReportEnable(false);
		configuration.getGlobal().getStatReporter().setEnable(true);
		configuration.getGlobal().getAdmin().setHost(HOST);
		try (ServerSocket port = new ServerSocket(0, 1, InetAddress.getByName(HOST))) {
			configuration.getGlobal().getAdmin().setPort(port.getLocalPort());
		}
		configuration.getConsumer().getLocalCache().setPersistEnable(false);
		return configuration;
	}

	private static PolarisServiceRegistry registry(SDKContext context, ProviderAPI provider, AiRegistryRegistrar registrar) {
		PolarisDiscoveryProperties properties = new PolarisDiscoveryProperties();
		properties.setNamespace("default");
		properties.setHeartbeatInterval(1);
		properties.setToken("primary-token");
		PolarisSDKContextManager manager = mock(PolarisSDKContextManager.class);
		when(manager.getSDKContext()).thenReturn(context);
		when(manager.getProviderAPI()).thenReturn(provider);
		StaticListableBeanFactory beanFactory = new StaticListableBeanFactory(Map.of("aiRegistryRegistrar", registrar));
		return new PolarisServiceRegistryAutoConfiguration().polarisServiceRegistry(properties, manager,
				mock(PolarisDiscoveryHandler.class), mock(StaticMetadataManager.class), null,
				beanFactory.getBeanProvider(AiRegistryRegistrar.class));
	}

	private static PolarisRegistration registration(SDKContext context) {
		PolarisDiscoveryProperties properties = new PolarisDiscoveryProperties();
		properties.setRegisterEnabled(true);
		StaticMetadataManager metadataManager = mock(StaticMetadataManager.class);
		when(metadataManager.getMergedStaticMetadata()).thenReturn(Map.of("app-tag", "custom"));
		PolarisRegistration registration = new PolarisRegistration(properties, null, null, context,
				metadataManager, null, null, null, null);
		registration.setServiceId("ai-registry-test");
		registration.setPort(SERVICE_PORT);
		return registration;
	}

	private static final class RegistryServer extends PolarisGRPCGrpc.PolarisGRPCImplBase implements AutoCloseable {

		private final String instanceId;
		private final Server server;
		private final BlockingQueue<ServiceProto.Instance> registers = new LinkedBlockingQueue<>();
		private final BlockingQueue<ServiceProto.Instance> deregisters = new LinkedBlockingQueue<>();
		private final BlockingQueue<ServiceProto.Instance> heartbeats = new LinkedBlockingQueue<>();
		private final BlockingQueue<String> failedCalls = new LinkedBlockingQueue<>();
		private final AtomicBoolean available = new AtomicBoolean(true);
		private final AtomicBoolean present = new AtomicBoolean();
		private final AtomicInteger otherCalls = new AtomicInteger();

		private RegistryServer(String instanceId) throws IOException {
			this.instanceId = instanceId;
			this.server = NettyServerBuilder.forAddress(new InetSocketAddress(HOST, 0)).addService(this).build().start();
		}

		private String address() {
			return "grpc://" + HOST + ":" + server.getPort();
		}

		@Override
		public void registerInstance(ServiceProto.Instance request, StreamObserver<ResponseProto.Response> observer) {
			if (!available.get()) {
				fail("register", observer);
				return;
			}
			present.set(true);
			registers.add(request);
			respond(request.toBuilder().setId(StringValue.of(instanceId)).build(), observer);
		}

		@Override
		public void deregisterInstance(ServiceProto.Instance request, StreamObserver<ResponseProto.Response> observer) {
			deregisters.add(request);
			respond(request, observer);
		}

		@Override
		public void heartbeat(ServiceProto.Instance request, StreamObserver<ResponseProto.Response> observer) {
			if (!available.get()) {
				fail("heartbeat", observer);
				return;
			}
			if (!present.get()) {
				failedCalls.add("not-found");
				observer.onNext(ResponseProto.Response.newBuilder().setCode(UInt32Value.of(ServerCodes.NOT_FOUND_RESOURCE)).build());
				observer.onCompleted();
				return;
			}
			heartbeats.add(request);
			respond(request, observer);
		}

		@Override
		public void reportClient(ClientProto.Client request, StreamObserver<ResponseProto.Response> observer) {
			otherCalls.incrementAndGet();
			super.reportClient(request, observer);
		}

		@Override
		public StreamObserver<RequestProto.DiscoverRequest> discover(StreamObserver<ResponseProto.DiscoverResponse> observer) {
			otherCalls.incrementAndGet();
			return super.discover(observer);
		}

		private void fail(String operation, StreamObserver<ResponseProto.Response> observer) {
			failedCalls.add(operation);
			observer.onError(Status.UNAVAILABLE.asRuntimeException());
		}

		private static void respond(ServiceProto.Instance instance, StreamObserver<ResponseProto.Response> observer) {
			observer.onNext(ResponseProto.Response.newBuilder().setCode(UInt32Value.of(ServerCodes.EXECUTE_SUCCESS))
					.setInstance(instance).build());
			observer.onCompleted();
		}

		@Override
		public void close() throws InterruptedException {
			server.shutdownNow().awaitTermination(3, SECONDS);
		}
	}
}
