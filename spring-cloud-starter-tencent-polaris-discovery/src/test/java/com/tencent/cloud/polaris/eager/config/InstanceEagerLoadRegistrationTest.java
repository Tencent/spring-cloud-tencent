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

package com.tencent.cloud.polaris.eager.config;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.tencent.cloud.polaris.PolarisDiscoveryProperties;
import com.tencent.cloud.polaris.discovery.PolarisDiscoveryClient;
import com.tencent.cloud.polaris.discovery.reactive.PolarisReactiveDiscoveryClient;
import com.tencent.cloud.polaris.registry.PolarisAutoServiceRegistration;
import com.tencent.cloud.polaris.registry.PolarisRegistration;
import feign.Client;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.reactor.netty.autoconfigure.NettyReactiveWebServerAutoConfiguration;
import org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration;
import org.springframework.cloud.client.DefaultServiceInstance;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.cloud.client.serviceregistry.AutoServiceRegistrationProperties;
import org.springframework.cloud.client.serviceregistry.ServiceRegistry;
import org.springframework.cloud.loadbalancer.support.LoadBalancerClientFactory;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.cloud.openfeign.FeignAutoConfiguration;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Lazy;
import org.springframework.http.server.reactive.HttpHandler;
import org.springframework.web.bind.annotation.GetMapping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("Instance eager load before service registration")
class InstanceEagerLoadRegistrationTest {

	private static final String EXPLICIT = "explicit-service";

	private static final String FEIGN = "feign-service";

	private static final String OVERLAP = "overlap-service";

	private static final String REGISTERED = "registered";

	private static final String BLOCKING_DISCOVERY = "test.blocking-discovery";

	private static final String REACTIVE_DISCOVERY = "test.reactive-discovery";

	private static final String FAILING = "failing-service";

	private static final ServiceInstance INSTANCE = new DefaultServiceInstance("instance", "test", "127.0.0.1", 8080, false);

	/**
	 * Verifies that both discovery queries finish before Servlet auto-registration.
	 */
	@Test
	@DisplayName("Servlet registration follows both discovery queries")
	void servletRegistrationFollowsDiscovery() {
		Probe probe = new Probe();
		try (ConfigurableApplicationContext context = run(probe, WebApplicationType.SERVLET, "--" + BLOCKING_DISCOVERY + "=true")) {
			assertThat(context.isActive()).isTrue();
			assertDiscoveryBeforeRegistration(probe);
			verifyNoInteractions(context.getBean(PolarisReactiveDiscoveryClient.class));
		}
	}

	/**
	 * Holds a reactive query open to verify that subscribing alone cannot unblock registration.
	 */
	@Test
	@DisplayName("Reactive registration waits for discovery to finish")
	void reactiveRegistrationWaitsForDiscovery() throws Exception {
		Probe probe = new Probe();
		CompletableFuture<Void> startup = CompletableFuture.runAsync(() -> {
			try (ConfigurableApplicationContext context = run(probe, WebApplicationType.REACTIVE, "--" + REACTIVE_DISCOVERY + "=true")) {
				assertThat(context.isActive()).isTrue();
			}
		});
		try {
			CompletableFuture.anyOf(probe.subscribed, startup).get(30, TimeUnit.SECONDS);
			assertThat(probe.subscribed).isCompleted();
			assertThat(probe.events).doesNotContain(REGISTERED);
		}
		finally {
			probe.delayed.tryEmitValue(INSTANCE);
			startup.get(30, TimeUnit.SECONDS);
		}
		assertDiscoveryBeforeRegistration(probe);
	}

	/**
	 * Simulates a discovery timeout before another lookup and verifies registration still proceeds.
	 */
	@Test
	@DisplayName("Discovery timeout does not prevent later queries or registration")
	void registrationContinuesAfterDiscoveryTimeout() {
		Probe probe = new Probe();
		try (ConfigurableApplicationContext context = run(probe, WebApplicationType.SERVLET,
				"--" + BLOCKING_DISCOVERY + "=true",
				"--spring.cloud.loadbalancer.eager-load.clients=" + FAILING + "," + EXPLICIT + "," + OVERLAP)) {
			assertThat(context.isActive()).isTrue();
			assertThat(probe.events).containsExactlyInAnyOrder(FAILING, EXPLICIT, OVERLAP, FEIGN, REGISTERED).endsWith(REGISTERED);
			assertThat(probe.events.indexOf(FAILING)).isLessThan(probe.events.indexOf(EXPLICIT));
			verifyNoInteractions(context.getBean(PolarisReactiveDiscoveryClient.class));
		}
	}

	/**
	 * Verifies that Feign takes over the overlapping client when explicit warm-up and registration are disabled.
	 */
	@Test
	@DisplayName("Feign warms overlapping clients even with registration disabled")
	void feignWarmsOverlapWithoutExplicitWarmUpOrRegistration() {
		Probe probe = new Probe();
		try (ConfigurableApplicationContext context = run(probe, WebApplicationType.SERVLET,
				"--" + BLOCKING_DISCOVERY + "=true", "--spring.cloud.loadbalancer.eager-load.enabled=false",
				"--spring.cloud.service-registry.auto-registration.enabled=false")) {
			assertThat(context.isActive()).isTrue();
			assertThat(probe.events).containsExactlyInAnyOrder(OVERLAP, FEIGN);
		}
	}

	/**
	 * Verifies that the global eager-load switch bypasses both instance queries.
	 */
	@Test
	@DisplayName("Global switch disables both instance warm-up paths")
	void globalSwitchDisablesInstanceWarmUp() {
		Probe probe = new Probe();
		try (ConfigurableApplicationContext context = run(probe, WebApplicationType.SERVLET,
				"--" + BLOCKING_DISCOVERY + "=true", "--spring.cloud.polaris.discovery.eager-load.enabled=false")) {
			assertThat(context.isActive()).isTrue();
			assertThat(probe.events).containsExactly(REGISTERED);
		}
	}

	/**
	 * Verifies that enabling warm-up without a discovery client does not prevent registration.
	 */
	@Test
	@DisplayName("Warm-up skips when both discovery clients are missing")
	void missingDiscoveryClientsDoNotPreventRegistration() {
		Probe probe = new Probe();
		try (ConfigurableApplicationContext context = run(probe, WebApplicationType.SERVLET,
				"--" + REACTIVE_DISCOVERY + "=false")) {
			assertThat(context.isActive()).isTrue();
			assertThat(probe.events).containsExactly(REGISTERED);
		}
	}

	private void assertDiscoveryBeforeRegistration(Probe probe) {
		assertThat(probe.events).containsExactlyInAnyOrder(EXPLICIT, OVERLAP, FEIGN, REGISTERED).endsWith(REGISTERED);
	}

	private ConfigurableApplicationContext run(Probe probe, WebApplicationType webType, String... args) {
		return new SpringApplicationBuilder(TestApplication.class)
				.web(webType)
				.properties("server.port=0", "server.address=127.0.0.1", "spring.config.name=eager-registration-test",
						"spring.cloud.openfeign.circuitbreaker.enabled=false",
						"spring.cloud.polaris.discovery.eager-load.services.enabled=false",
						REACTIVE_DISCOVERY + "=true",
						"spring.cloud.loadbalancer.eager-load.clients=" + EXPLICIT + "," + OVERLAP)
				.initializers(context -> context.getBeanFactory().registerSingleton("probe", probe))
				.run(args);
	}

	@Configuration(proxyBeanMethods = false)
	@Import({ PolarisEagerLoadAutoConfiguration.class, TomcatServletWebServerAutoConfiguration.class,
		NettyReactiveWebServerAutoConfiguration.class, FeignAutoConfiguration.class })
	@EnableFeignClients(clients = { WarmedFeignClient.class, OverlapFeignClient.class, DirectFeignClient.class })
	static class TestApplication {

		@Bean
		LoadBalancerClientFactory loadBalancerClientFactory() {
			return mock(LoadBalancerClientFactory.class);
		}

		@Bean
		Client feignClient() {
			return mock(Client.class);
		}

		@Bean
		HttpHandler httpHandler() {
			return (request, response) -> response.setComplete();
		}

		@Bean
		@Lazy
		@ConditionalOnProperty(name = BLOCKING_DISCOVERY, havingValue = "true")
		DiscoveryClient polarisDiscoveryClient(Probe probe) {
			PolarisDiscoveryClient client = mock(PolarisDiscoveryClient.class);
			when(client.getInstances(anyString())).thenAnswer(invocation -> {
				String serviceName = invocation.getArgument(0);
				probe.events.add(serviceName);
				if (FAILING.equals(serviceName)) {
					throw new IllegalStateException(new TimeoutException("Discovery timed out"));
				}
				return List.of(INSTANCE);
			});
			return client;
		}

		@Bean
		@ConditionalOnProperty(name = REACTIVE_DISCOVERY, havingValue = "true")
		PolarisReactiveDiscoveryClient polarisReactiveDiscoveryClient(Probe probe) {
			PolarisReactiveDiscoveryClient client = mock(PolarisReactiveDiscoveryClient.class);
			when(client.getInstances(anyString())).thenAnswer(invocation -> {
				String serviceName = invocation.getArgument(0);
				Flux<ServiceInstance> result = EXPLICIT.equals(serviceName)
						? probe.delayed.asMono().flux().doOnSubscribe(subscription -> probe.subscribed.complete(null))
						: Flux.just(INSTANCE);
				return result.doOnComplete(() -> probe.events.add(serviceName));
			});
			return client;
		}

		@Bean
		@ConditionalOnProperty(name = "spring.cloud.service-registry.auto-registration.enabled", matchIfMissing = true)
		PolarisAutoServiceRegistration autoRegistration(ApplicationContext context, Probe probe) {
			PolarisRegistration registration = mock(PolarisRegistration.class);
			when(registration.isRegisterEnabled()).thenReturn(true);
			when(registration.getServiceId()).thenReturn("consumer");
			@SuppressWarnings("unchecked")
			ServiceRegistry<PolarisRegistration> registry = mock(ServiceRegistry.class);
			doAnswer(invocation -> {
				probe.events.add(REGISTERED);
				return null;
			}).when(registry).register(registration);
			return new PolarisAutoServiceRegistration(context, registry, new AutoServiceRegistrationProperties(),
					registration, mock(PolarisDiscoveryProperties.class), null);
		}
	}

	@FeignClient(name = FEIGN)
	interface WarmedFeignClient {

		@GetMapping("/test")
		String test();
	}

	@FeignClient(name = OVERLAP)
	interface OverlapFeignClient {

		@GetMapping("/test")
		String test();
	}

	@FeignClient(name = "direct-service", url = "http://127.0.0.1:8080")
	interface DirectFeignClient {

		@GetMapping("/test")
		String test();
	}

	private static final class Probe {

		private final List<String> events = new CopyOnWriteArrayList<>();

		private final Sinks.One<ServiceInstance> delayed = Sinks.one();

		private final CompletableFuture<Void> subscribed = new CompletableFuture<>();
	}
}
