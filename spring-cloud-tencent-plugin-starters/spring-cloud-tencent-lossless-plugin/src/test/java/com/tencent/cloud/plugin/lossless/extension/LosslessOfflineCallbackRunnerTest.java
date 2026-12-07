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

package com.tencent.cloud.plugin.lossless.extension;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.tencent.cloud.plugin.lossless.config.LosslessProperties;
import com.tencent.polaris.api.pojo.BaseInstance;
import com.tencent.polaris.api.pojo.DefaultInstance;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.cloud.client.serviceregistry.Registration;
import org.springframework.core.Ordered;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

/**
 * Test for {@link LosslessOfflineCallbackRunner}.
 *
 * @author evelynwei
 */
@DisplayName("LosslessOfflineCallbackRunner")
class LosslessOfflineCallbackRunnerTest {

	/**
	 * Verify callbacks are skipped when disabled or absent.
	 */
	@DisplayName("test callbacks disabled")
	@Test
	void testCallbacksDisabled() {
		// Arrange
		AtomicInteger calls = new AtomicInteger();
		DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();
		beanFactory.registerSingleton("callback", (LosslessOfflineCallback) context -> calls.incrementAndGet());
		LosslessProperties properties = new LosslessProperties();
		LosslessOfflineCallbackRunner runner = new LosslessOfflineCallbackRunner(
				beanFactory.getBeanProvider(LosslessOfflineCallback.class), properties);
		properties.setOfflineCallbackEnabled(false);

		// Act
		runner.run(registration(), instance());

		// Assert
		assertThat(runner.hasCallbacks()).isTrue();
		assertThat(calls.get()).isZero();
	}

	/**
	 * Verify ordered callbacks receive immutable context metadata.
	 */
	@DisplayName("test ordered callbacks")
	@Test
	void testOrderedCallbacks() {
		// Arrange
		List<String> names = new ArrayList<>();
		DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();
		beanFactory.registerSingleton("second", new NamedCallback("second", 200, names));
		beanFactory.registerSingleton("first", new NamedCallback("first", 100, names));
		LosslessOfflineCallbackRunner runner = new LosslessOfflineCallbackRunner(
				beanFactory.getBeanProvider(LosslessOfflineCallback.class), new LosslessProperties());

		// Act
		runner.run(registration(), instance());

		// Assert
		assertThat(names).containsExactly("first", "second");
	}

	/**
	 * Verify the callback receives the identity used by the SDK.
	 */
	@DisplayName("test callback instance identity")
	@Test
	void testCallbackInstanceIdentity() {
		// Arrange
		AtomicReference<LosslessOfflineContext> received = new AtomicReference<>();
		DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();
		beanFactory.registerSingleton("callback", (LosslessOfflineCallback) received::set);
		LosslessOfflineCallbackRunner runner = new LosslessOfflineCallbackRunner(
				beanFactory.getBeanProvider(LosslessOfflineCallback.class), new LosslessProperties());

		// Act
		runner.run(registration(), instance());

		// Assert
		LosslessOfflineContext context = received.get();
		assertThat(context.getNamespace()).isEqualTo("test-namespace");
		assertThat(context.getService()).isEqualTo("transformed-callee");
		assertThat(context.getHost()).isEqualTo("127.0.0.1");
		assertThat(context.getPort()).isEqualTo(48091);
		assertThat(context.getMetadata()).containsEntry("zone", "test");
	}

	/**
	 * Verify continue mode logs callback failures and runs subsequent callbacks.
	 */
	@DisplayName("test continue after callback failure")
	@Test
	void testContinueAfterCallbackFailure() {
		// Arrange
		AtomicInteger calls = new AtomicInteger();
		DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();
		beanFactory.registerSingleton("failing", (LosslessOfflineCallback) context -> {
			throw new IllegalStateException("callback failure");
		});
		beanFactory.registerSingleton("following", (LosslessOfflineCallback) context -> calls.incrementAndGet());
		LosslessOfflineCallbackRunner runner = new LosslessOfflineCallbackRunner(
				beanFactory.getBeanProvider(LosslessOfflineCallback.class), new LosslessProperties());

		// Act
		runner.run(registration(), instance());

		// Assert
		assertThat(calls.get()).isEqualTo(1);
	}

	/**
	 * Verify abort mode stops the callback chain and deregistration action.
	 */
	@DisplayName("test abort after callback failure")
	@Test
	void testAbortAfterCallbackFailure() {
		// Arrange
		AtomicInteger calls = new AtomicInteger();
		DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();
		beanFactory.registerSingleton("failing", (LosslessOfflineCallback) context -> {
			throw new IllegalStateException("callback failure");
		});
		beanFactory.registerSingleton("following", (LosslessOfflineCallback) context -> calls.incrementAndGet());
		LosslessProperties properties = new LosslessProperties();
		properties.setOfflineCallbackFailureMode(OfflineCallbackFailureMode.ABORT);
		LosslessOfflineCallbackRunner runner = new LosslessOfflineCallbackRunner(
				beanFactory.getBeanProvider(LosslessOfflineCallback.class), properties);

		// Act and assert
		assertThatThrownBy(() -> runner.run(registration(), instance()))
				.isInstanceOf(IllegalStateException.class)
				.hasMessage("Lossless offline callback failed.");
		assertThat(calls.get()).isZero();
	}

	/**
	 * Verify continue mode skips pending callbacks when the failure uses up the budget.
	 */
	@DisplayName("test continue after callback timeout")
	@Test
	void testContinueAfterCallbackTimeout() {
		// Arrange
		Instant startedAt = Instant.EPOCH;
		Instant deadline = startedAt.plusMillis(100);
		AtomicReference<Instant> now = new AtomicReference<>(startedAt);
		AtomicInteger calls = new AtomicInteger();
		DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();
		beanFactory.registerSingleton("failing", (LosslessOfflineCallback) context -> {
			now.set(deadline);
			throw new IllegalStateException("callback failure");
		});
		beanFactory.registerSingleton("following", (LosslessOfflineCallback) context -> calls.incrementAndGet());
		LosslessProperties properties = new LosslessProperties();
		properties.setOfflineCallbackTotalTimeout(100);
		LosslessOfflineCallbackRunner runner = new LosslessOfflineCallbackRunner(
				beanFactory.getBeanProvider(LosslessOfflineCallback.class), properties);

		// Act and assert
		try (MockedStatic<Instant> clock = mockStatic(Instant.class, CALLS_REAL_METHODS)) {
			clock.when(Instant::now).thenAnswer(invocation -> now.get());
			assertThatCode(() -> runner.run(registration(), instance())).doesNotThrowAnyException();
		}
		assertThat(calls.get()).isZero();
	}

	/**
	 * Verify abort mode checks the timeout after the final callback returns.
	 */
	@DisplayName("test abort after final callback timeout")
	@Test
	void testAbortAfterFinalCallbackTimeout() {
		// Arrange
		Instant startedAt = Instant.EPOCH;
		Instant deadline = startedAt.plusMillis(100);
		AtomicReference<Instant> now = new AtomicReference<>(startedAt);
		DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();
		beanFactory.registerSingleton("slow", (LosslessOfflineCallback) context -> now.set(deadline));
		LosslessProperties properties = new LosslessProperties();
		properties.setOfflineCallbackTotalTimeout(100);
		properties.setOfflineCallbackFailureMode(OfflineCallbackFailureMode.ABORT);
		LosslessOfflineCallbackRunner runner = new LosslessOfflineCallbackRunner(
				beanFactory.getBeanProvider(LosslessOfflineCallback.class), properties);

		// Act and assert
		try (MockedStatic<Instant> clock = mockStatic(Instant.class, CALLS_REAL_METHODS)) {
			clock.when(Instant::now).thenAnswer(invocation -> now.get());
			assertThatThrownBy(() -> runner.run(registration(), instance()))
					.isInstanceOf(IllegalStateException.class)
					.hasMessage("Lossless offline callbacks exceeded the total timeout.");
		}
	}

	/**
	 * Verify callback context metadata cannot be modified.
	 */
	@DisplayName("test immutable callback metadata")
	@Test
	void testImmutableCallbackMetadata() {
		// Arrange
		DefaultListableBeanFactory beanFactory = new DefaultListableBeanFactory();
		beanFactory.registerSingleton("callback", (LosslessOfflineCallback) context -> {
			context.getMetadata().put("newKey", "newValue");
			throw new AssertionError("metadata was mutable");
		});
		LosslessProperties properties = new LosslessProperties();
		properties.setOfflineCallbackFailureMode(OfflineCallbackFailureMode.ABORT);
		LosslessOfflineCallbackRunner runner = new LosslessOfflineCallbackRunner(
				beanFactory.getBeanProvider(LosslessOfflineCallback.class), properties);

		// Act and assert
		assertThatThrownBy(() -> runner.run(registration(), instance()))
				.hasRootCauseInstanceOf(UnsupportedOperationException.class);
	}

	/**
	 * Verify the context retains metadata when its source changes.
	 */
	@DisplayName("test callback metadata snapshot")
	@Test
	void testCallbackMetadataSnapshot() {
		// Arrange
		Map<String, String> metadata = new HashMap<>(Map.of("zone", "test"));
		LosslessOfflineContext context = new LosslessOfflineContext("test-namespace", "lossless-callee",
				"127.0.0.1", 48090, metadata, Instant.EPOCH, Instant.EPOCH.plusSeconds(1));

		// Act
		metadata.put("zone", "changed");

		// Assert
		assertThat(context.getMetadata()).containsEntry("zone", "test");
	}

	private static BaseInstance instance() {
		DefaultInstance instance = new DefaultInstance();
		instance.setNamespace("test-namespace");
		instance.setService("transformed-callee");
		instance.setHost("127.0.0.1");
		instance.setPort(48091);
		return instance;
	}

	private static Registration registration() {
		return new Registration() {
			@Override
			public String getServiceId() {
				return "lossless-callee";
			}

			@Override
			public String getHost() {
				return "127.0.0.1";
			}

			@Override
			public int getPort() {
				return 48090;
			}

			@Override
			public boolean isSecure() {
				return false;
			}

			@Override
			public java.net.URI getUri() {
				return java.net.URI.create("http://127.0.0.1:48090");
			}

			@Override
			public java.util.Map<String, String> getMetadata() {
				return java.util.Map.of("zone", "test");
			}
		};
	}

	private record NamedCallback(String name, int order, List<String> names)
			implements LosslessOfflineCallback, Ordered {

		@Override
		public void onOffline(LosslessOfflineContext context) {
			names.add(name);
		}

		@Override
		public int getOrder() {
			return order;
		}
	}
}
