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

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.function.Function;

import com.tencent.polaris.api.core.ProviderAPI;
import com.tencent.polaris.api.exception.ErrorCode;
import com.tencent.polaris.api.exception.PolarisException;
import com.tencent.polaris.api.rpc.InstanceDeregisterRequest;
import com.tencent.polaris.api.rpc.InstanceRegisterRequest;
import com.tencent.polaris.api.rpc.InstanceRegisterResponse;
import com.tencent.polaris.client.util.NamedThreadFactory;
import com.tencent.polaris.factory.config.ConfigurationImpl;
import com.tencent.polaris.logging.LoggingConsts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Tests for {@link AiRegistryRegistrar}.
 *
 * @author fuyuwei01
 */
@DisplayName("AI registry registrar")
@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class AiRegistryRegistrarTest {

	private static final String ADDRESS = "grpc://127.0.0.1:18091";

	private static final String INSTANCE_ID = "ai-instance";

	@TempDir
	Path logDirectory;

	@Mock
	Function<ConfigurationImpl, ProviderAPI> factory;

	@Mock
	ProviderAPI provider;

	private ConfigurationImpl primaryConfiguration;

	private InstanceRegisterRequest primaryRequest;

	@BeforeEach
	void setUp() {
		primaryConfiguration = new ConfigurationImpl();
		primaryConfiguration.setDefault();
		primaryRequest = new InstanceRegisterRequest();
		primaryRequest.setNamespace("default");
		primaryRequest.setService("example");
		primaryRequest.setHost("127.0.0.1");
		primaryRequest.setPort(8080);
		primaryRequest.setProtocol("http");
		primaryRequest.setVersion("1.0.0");
		primaryRequest.setWeight(80);
		primaryRequest.setTtl(12);
		primaryRequest.setToken("primary-token");
		primaryRequest.setInstanceId("primary-instance");
		primaryRequest.setMetadata(Map.of("zone-tag", "primary"));
		primaryRequest.setExtendedMetadata(Map.of("example", Map.of("key", "value")));
	}

	/**
	 * Verify duplicate notifications are merged and a fresh SDK is used after going online again.
	 */
	@Test
	@DisplayName("Register a sanitized snapshot once per online cycle")
	void registersIndependentSnapshot() throws Exception {
		ScheduledThreadPoolExecutor executor = newExecutor();
		when(factory.apply(any())).thenReturn(provider);
		when(provider.registerInstance(any())).thenReturn(new InstanceRegisterResponse(INSTANCE_ID, false));
		try (AiRegistryRegistrar registrar = registrar(ADDRESS, true, executor)) {
			registrar.register(primaryRequest, primaryConfiguration.getGlobal());
			registrar.register(primaryRequest, primaryConfiguration.getGlobal());
			drain(executor);
			registrar.deregister();
			registrar.deregister();
			registrar.register(primaryRequest, primaryConfiguration.getGlobal());
			drain(executor);
		}

		ArgumentCaptor<ConfigurationImpl> configCaptor = ArgumentCaptor.forClass(ConfigurationImpl.class);
		verify(factory, times(2)).apply(configCaptor.capture());
		ConfigurationImpl config = configCaptor.getValue();
		assertThat(config).isNotSameAs(primaryConfiguration);
		assertThat(config.getGlobal().getServerConnector().getAddresses()).containsExactly("127.0.0.1:18091");
		assertThat(config.getGlobal().getServerConnector().getToken()).isNull();
		assertThat(config.getGlobal().getAPI().isReportEnable()).isFalse();
		assertThat(config.getGlobal().getStatReporter().isEnable()).isFalse();
		assertThat(config.getConsumer().getLocalCache().isPersistEnable()).isFalse();
		ArgumentCaptor<InstanceRegisterRequest> requestCaptor = ArgumentCaptor.forClass(InstanceRegisterRequest.class);
		ArgumentCaptor<InstanceDeregisterRequest> stopCaptor = ArgumentCaptor.forClass(InstanceDeregisterRequest.class);
		InOrder order = inOrder(provider);
		order.verify(provider).registerInstance(requestCaptor.capture());
		order.verify(provider).deRegister(stopCaptor.capture());
		order.verify(provider).destroy();
		order.verify(provider).registerInstance(any());
		order.verify(provider).deRegister(any());
		order.verify(provider).destroy();
		order.verifyNoMoreInteractions();
		InstanceRegisterRequest request = requestCaptor.getValue();
		assertThat(request).isNotSameAs(primaryRequest);
		assertThat(request.getNamespace()).isEqualTo(primaryRequest.getNamespace());
		assertThat(request.getService()).isEqualTo(primaryRequest.getService());
		assertThat(request.getHost()).isEqualTo(primaryRequest.getHost());
		assertThat(request.getPort()).isEqualTo(primaryRequest.getPort());
		assertThat(request.getProtocol()).isEqualTo(primaryRequest.getProtocol());
		assertThat(request.getVersion()).isEqualTo(primaryRequest.getVersion());
		assertThat(request.getWeight()).isEqualTo(primaryRequest.getWeight());
		assertThat(request.getTtl()).isNull();
		assertThat(request.getToken()).isNullOrEmpty();
		assertThat(request.getInstanceId()).isNullOrEmpty();
		assertThat(request.getMetadata()).isNullOrEmpty();
		assertThat(request.getExtendedMetadata()).isNullOrEmpty();
		InstanceDeregisterRequest stop = stopCaptor.getValue();
		assertThat(stop.getInstanceID()).isEqualTo(INSTANCE_ID);
		assertThat(stop.getNamespace()).isEqualTo(request.getNamespace());
		assertThat(stop.getService()).isEqualTo(request.getService());
		assertThat(stop.getHost()).isEqualTo(request.getHost());
		assertThat(stop.getPort()).isEqualTo(request.getPort());
		assertThat(stop.getToken()).isNullOrEmpty();
		assertThat(Files.readString(logFile())).contains("Registered", "Deregistered");
	}

	/**
	 * Verify a later attempt can recover without creating another SDK context, and pending work stops on success.
	 */
	@Test
	@DisplayName("Recover after an SDK network failure")
	void retriesNetworkFailureThenSucceeds() throws Exception {
		ScheduledThreadPoolExecutor executor = spy(newExecutor());
		when(factory.apply(any())).thenReturn(provider);
		when(provider.registerInstance(any())).thenThrow(new PolarisException(ErrorCode.NETWORK_ERROR))
				.thenReturn(new InstanceRegisterResponse(INSTANCE_ID, false));
		try (AiRegistryRegistrar registrar = registrar(ADDRESS, true, executor)) {
			registrar.register(primaryRequest, primaryConfiguration.getGlobal());
			drain(executor);
			assertThat(executor.getQueue()).hasSize(1);
			Runnable retry = executor.getQueue().element();
			((ScheduledFuture<?>) retry).cancel(false);
			ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
			ArgumentCaptor<Long> delay = ArgumentCaptor.forClass(Long.class);
			verify(executor, times(2)).schedule(task.capture(), delay.capture(), eq(SECONDS));
			assertThat(delay.getValue()).isBetween(5L, 6L);
			executor.submit(task.getValue()).get(3, SECONDS);
			assertThat(executor.getQueue()).isEmpty();
		}

		verify(factory).apply(any());
		ArgumentCaptor<InstanceRegisterRequest> requests = ArgumentCaptor.forClass(InstanceRegisterRequest.class);
		verify(provider, times(2)).registerInstance(requests.capture());
		assertThat(requests.getAllValues().get(0)).isNotSameAs(requests.getValue());
		verify(provider).deRegister(any());
	}

	/**
	 * Capture scheduled delays without waiting for them and verify the retry ceiling and cancellation.
	 */
	@Test
	@DisplayName("Cap retries at one minute and cancel on offline")
	void capsAndCancelsBackoff() throws Exception {
		ScheduledThreadPoolExecutor executor = spy(newExecutor());
		ScheduledFuture<?> pending = mock(ScheduledFuture.class);
		doAnswer(invocation -> {
			if (invocation.<Long>getArgument(1) == 0) {
				return invocation.callRealMethod();
			}
			return pending;
		}).when(executor).schedule(any(Runnable.class), anyLong(), eq(SECONDS));
		when(factory.apply(any())).thenReturn(provider);
		when(provider.registerInstance(any())).thenThrow(new PolarisException(ErrorCode.API_TIMEOUT));
		try (AiRegistryRegistrar registrar = registrar(ADDRESS, true, executor)) {
			registrar.register(primaryRequest, primaryConfiguration.getGlobal());
			drain(executor);
			for (int attempt = 0; attempt < 6; attempt++) {
				ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
				verify(executor, times(attempt + 2)).schedule(task.capture(), anyLong(), eq(SECONDS));
				executor.submit(task.getValue()).get(3, SECONDS);
			}
			ArgumentCaptor<Long> delay = ArgumentCaptor.forClass(Long.class);
			verify(executor, times(8)).schedule(any(Runnable.class), delay.capture(), eq(SECONDS));
			assertThat(delay.getAllValues()).hasSize(8);
			assertThat(delay.getAllValues().get(1)).isBetween(5L, 6L);
			assertThat(delay.getAllValues().get(2)).isBetween(10L, 12L);
			assertThat(delay.getAllValues().get(3)).isBetween(20L, 24L);
			assertThat(delay.getAllValues().get(4)).isBetween(40L, 48L);
			assertThat(delay.getAllValues().subList(5, 8)).containsOnly(60L);
			registrar.deregister();
		}

		verify(pending).cancel(false);
		verify(provider, times(7)).registerInstance(any());
		verify(provider, never()).deRegister(any());
		verify(provider).destroy();
	}

	/**
	 * Verify a gRPC server error for denied access is not retried and resources are released.
	 */
	@Test
	@DisplayName("Stop retrying on a permanent server failure")
	void doesNotRetryPermanentError() throws Exception {
		ScheduledThreadPoolExecutor executor = newExecutor();
		when(factory.apply(any())).thenReturn(provider);
		when(provider.registerInstance(any())).thenThrow(new PolarisException(ErrorCode.SERVER_ERROR, "PERMISSION_DENIED"));
		try (AiRegistryRegistrar registrar = registrar(ADDRESS, true, executor)) {
			registrar.register(primaryRequest, primaryConfiguration.getGlobal());
			drain(executor);
			assertThat(executor.getQueue()).isEmpty();
		}

		verify(provider).registerInstance(any());
		verify(provider).destroy();
		assertThat(Files.readString(logFile())).contains("not retrying");
	}

	/**
	 * Verify offline does not wait on registration and a late success is deregistered even if the RPC fails.
	 */
	@Test
	@DisplayName("Clean up an in-flight registration after offline")
	void deregistersLateSuccess() throws Exception {
		CountDownLatch started = new CountDownLatch(1);
		CountDownLatch offline = new CountDownLatch(1);
		when(factory.apply(any())).thenReturn(provider);
		when(provider.registerInstance(any())).thenAnswer(invocation -> {
			started.countDown();
			assertThat(offline.await(3, SECONDS)).isTrue();
			return new InstanceRegisterResponse(INSTANCE_ID, false);
		});
		doThrow(new PolarisException(ErrorCode.NETWORK_ERROR)).when(provider).deRegister(any());
		try (AiRegistryRegistrar registrar = registrar(ADDRESS, true, newExecutor())) {
			registrar.register(primaryRequest, primaryConfiguration.getGlobal());
			assertThat(started.await(3, SECONDS)).isTrue();
			registrar.deregister();
			offline.countDown();
		}

		InOrder order = inOrder(provider);
		order.verify(provider).registerInstance(any());
		order.verify(provider).deRegister(any());
		order.verify(provider).destroy();
	}

	/**
	 * Check malformed addresses are logged without creating a provider or logging the raw value.
	 */
	@ParameterizedTest
	@ValueSource(strings = {"", "http://127.0.0.1:18091", "grpc://127.0.0.1:65536", "grpc://user@127.0.0.1:18091",
			"grpc://127.0.0.1:18091,", "grpc://127.0.0.1:18091/invalid"})
	@DisplayName("Reject invalid side registry addresses")
	void rejectsInvalidAddress(String address) throws Exception {
		ScheduledThreadPoolExecutor executor = newExecutor();
		try (AiRegistryRegistrar registrar = registrar(address, true, executor)) {
			registrar.register(primaryRequest, primaryConfiguration.getGlobal());
			drain(executor);
		}

		verifyNoInteractions(factory);
		assertThat(Files.readString(logFile())).contains("expected a comma-separated list").doesNotContain("user@");
	}

	/**
	 * Check case and port spelling are normalized when rejecting a shared primary entry.
	 */
	@Test
	@DisplayName("Skip a normalized primary address match")
	void rejectsPrimaryAddress() throws Exception {
		ScheduledThreadPoolExecutor executor = newExecutor();
		primaryConfiguration.getGlobal().getServerConnector().setAddresses(List.of("LOCALHOST:08091"));
		try (AiRegistryRegistrar registrar = registrar("grpc://127.0.0.1:18091, GRPC://localhost.:8091/", true, executor)) {
			registrar.register(primaryRequest, primaryConfiguration.getGlobal());
			drain(executor);
		}

		verifyNoInteractions(factory);
		assertThat(Files.readString(logFile())).contains("overlap");
	}

	/**
	 * Check a registration for other connectors alone does not start a side task or write a side log.
	 */
	@Test
	@DisplayName("Skip without primary Polaris registration")
	void skipsWhenPrimaryRegistryIsDisabled() {
		ScheduledThreadPoolExecutor executor = newExecutor();
		try (AiRegistryRegistrar registrar = registrar(ADDRESS, false, executor)) {
			registrar.register(primaryRequest, primaryConfiguration.getGlobal());
		}

		verifyNoInteractions(factory);
		assertThat(logFile()).doesNotExist();
	}

	/**
	 * Check the SCT path takes precedence over the SDK property and both fall back to the SDK default.
	 */
	@Test
	@DisplayName("Resolve the SCT, JVM and default logging directories")
	void resolvesLoggingDirectory() {
		String property = LoggingConsts.LOGGING_PATH_PROPERTY;
		String original = System.getProperty(property);
		Path jvmDirectory = logDirectory.resolve("jvm");
		try {
			System.setProperty(property, jvmDirectory.toString());
			assertThat(AiRegistryLog.resolveDirectory(logDirectory.toString())).isEqualTo(logDirectory.resolve("ai-registry"));
			assertThat(AiRegistryLog.resolveDirectory(" ")).isEqualTo(jvmDirectory.resolve("ai-registry"));
			System.clearProperty(property);
			assertThat(AiRegistryLog.resolveDirectory(null)).isEqualTo(Path.of("./polaris/logs/ai-registry"));
		}
		finally {
			if (original == null) {
				System.clearProperty(property);
			}
			else {
				System.setProperty(property, original);
			}
		}
	}

	/**
	 * Verify the worker still registers and deregisters when the log directory cannot be created.
	 */
	@Test
	@DisplayName("Fall back to application logs when writing fails")
	void fallsBackWhenLogPathCannotBeWritten(CapturedOutput output) throws Exception {
		ScheduledThreadPoolExecutor executor = newExecutor();
		Files.createFile(logDirectory.resolve("ai-registry"));
		when(factory.apply(any())).thenReturn(provider);
		when(provider.registerInstance(any())).thenReturn(new InstanceRegisterResponse(INSTANCE_ID, false));
		try (AiRegistryRegistrar registrar = registrar(ADDRESS, true, executor)) {
			registrar.register(primaryRequest, primaryConfiguration.getGlobal());
			drain(executor);
		}

		verify(provider).deRegister(any());
		assertThat(output.getAll()).contains("using the application logger", "Registered default/example");
	}

	private AiRegistryRegistrar registrar(String address, boolean primary, ScheduledThreadPoolExecutor executor) {
		return new AiRegistryRegistrar(address, logDirectory.toString(), primary, executor, factory);
	}

	private Path logFile() {
		return logDirectory.resolve("ai-registry/ai-registry.log");
	}

	private static ScheduledThreadPoolExecutor newExecutor() {
		return new ScheduledThreadPoolExecutor(1, new NamedThreadFactory("ai-registry-test"));
	}

	private static void drain(ScheduledThreadPoolExecutor executor) throws Exception {
		executor.submit(() -> { }).get(3, SECONDS);
	}
}
