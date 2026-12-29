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

package com.tencent.cloud.metadata.core;

import java.util.concurrent.atomic.AtomicReference;

import com.tencent.cloud.common.async.PolarisAsyncProperties;
import com.tencent.cloud.common.constant.MetadataConstant;
import com.tencent.cloud.common.constant.OrderConstant;
import com.tencent.cloud.common.metadata.MetadataContext;
import com.tencent.cloud.common.metadata.MetadataContextHolder;
import com.tencent.cloud.common.metadata.config.MetadataLocalProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import reactor.core.Disposable;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilterChain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.MOCK;

/**
 * Test for {@link DecodeTransferMetadataReactiveFilter}.
 *
 * @author Haotian Zhang
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(webEnvironment = MOCK,
		classes = DecodeTransferMetadataServletFilterTest.TestApplication.class,
		properties = {"spring.config.location = classpath:application-test.yml", "spring.main.web-application-type = reactive",
				"spring.autoconfigure.exclude=org.springframework.cloud.gateway.config.GatewayAutoConfiguration,org.springframework.cloud.gateway.config.GatewayClassPathWarningAutoConfiguration,org.springframework.cloud.gateway.config.GatewayMetricsAutoConfiguration"})
public class DecodeTransferMetadataReactiveFilterTest {

	@Autowired
	private MetadataLocalProperties metadataLocalProperties;

	@Autowired
	private PolarisAsyncProperties polarisAsyncProperties;

	private DecodeTransferMetadataReactiveFilter metadataReactiveFilter;

	@BeforeEach
	public void setUp() {
		this.metadataReactiveFilter = new DecodeTransferMetadataReactiveFilter(polarisAsyncProperties, metadataLocalProperties);
	}

	@Test
	public void test1() {
		assertThat(this.metadataReactiveFilter.getOrder())
				.isEqualTo(OrderConstant.Server.Reactive.DECODE_TRANSFER_METADATA_FILTER_ORDER);
	}

	@Test
	@DisplayName("Restore the subscribing thread immediately and release the exchange on cancellation")
	void releaseCancelledExchange() {
		ServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/cancel"));
		MetadataContext previous = MetadataContextHolder.get();
		AtomicReference<MetadataContext> subscribed = new AtomicReference<>();
		try {
			Disposable subscription = metadataReactiveFilter.filter(exchange, ex -> Mono.defer(() -> {
				subscribed.set(MetadataContextHolder.get());
				return Mono.never();
			})).subscribe();
			try {
				assertThat(exchange.getAttributes()).containsEntry(MetadataConstant.HeaderName.METADATA_CONTEXT, subscribed.get());
				assertThat(subscribed.get()).isNotSameAs(previous);
				assertThat(MetadataContextHolder.get()).isSameAs(previous);
			}
			finally {
				subscription.dispose();
			}
			assertThat(exchange.getAttributes()).doesNotContainKey(MetadataConstant.HeaderName.METADATA_CONTEXT);
		}
		finally {
			MetadataContextHolder.remove();
		}
	}

	@Test
	@DisplayName("Clear request metadata restored by a gateway plugin on a terminal worker")
	void clearTerminalWorker() {
		Scheduler worker = Schedulers.newSingle("gateway-terminal");
		ServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/response"));
		AtomicReference<MetadataContext> current = new AtomicReference<>();
		try {
			metadataReactiveFilter.filter(exchange, ex -> Mono.<Void>fromRunnable(() -> {
				current.set(ex.getAttribute(MetadataConstant.HeaderName.METADATA_CONTEXT));
				MetadataContextHolder.set(current.get());
			}).subscribeOn(worker)).block();

			MetadataContext after = Mono.fromSupplier(MetadataContextHolder::get).subscribeOn(worker).block();
			assertThat(current.get()).isNotNull().isNotSameAs(after);
			assertThat(exchange.getAttributes()).doesNotContainKey(MetadataConstant.HeaderName.METADATA_CONTEXT);
		}
		finally {
			worker.dispose();
			MetadataContextHolder.remove();
		}
	}

	@Test
	@DisplayName("Release the exchange and restore the caller after completion and synchronous failure")
	void releaseTerminatedExchange() {
		ServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/done"));
		MetadataContext previous = MetadataContextHolder.get();
		try {
			metadataReactiveFilter.filter(exchange, ex -> Mono.empty()).block();
			assertThat(exchange.getAttributes()).doesNotContainKey(MetadataConstant.HeaderName.METADATA_CONTEXT);
			assertThat(MetadataContextHolder.get()).isSameAs(previous);

			RuntimeException failure = new IllegalStateException("failed");
			assertThatThrownBy(() -> metadataReactiveFilter.filter(exchange, ex -> {
				throw failure;
			}).block()).isSameAs(failure);
			assertThat(exchange.getAttributes()).doesNotContainKey(MetadataConstant.HeaderName.METADATA_CONTEXT);
			assertThat(MetadataContextHolder.get()).isSameAs(previous);
		}
		finally {
			MetadataContextHolder.remove();
		}
	}

	@Test
	public void test2() {
		// Create mock WebFilterChain
		WebFilterChain webFilterChain = serverWebExchange -> Mono.empty();

		// Mock request
		MockServerHttpRequest request = MockServerHttpRequest.get("test")
				.header(MetadataConstant.HeaderName.CUSTOM_METADATA, "{\"c\": \"3\"}")
				.build();
		ServerWebExchange exchange = MockServerWebExchange.from(request);

		metadataReactiveFilter.filter(exchange, webFilterChain).block();
		assertThat(metadataLocalProperties.getContent().get("a")).isEqualTo("1");
		assertThat(metadataLocalProperties.getContent().get("b")).isEqualTo("2");
		assertThat(metadataLocalProperties.getContent().get("c")).isNull();
	}
}
