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

package com.tencent.cloud.polaris.router;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import com.tencent.cloud.common.async.PolarisAsyncProperties;
import com.tencent.cloud.common.constant.MetadataConstant;
import com.tencent.cloud.common.constant.RouterConstant;
import com.tencent.cloud.common.metadata.MetadataContext;
import com.tencent.cloud.common.metadata.MetadataContextHolder;
import com.tencent.cloud.common.metadata.config.MetadataLocalProperties;
import com.tencent.cloud.common.pojo.PolarisServiceInstance;
import com.tencent.cloud.common.util.ApplicationContextAwareUtils;
import com.tencent.cloud.metadata.core.DecodeTransferMetadataReactiveFilter;
import com.tencent.cloud.polaris.router.config.properties.PolarisMetadataRouterProperties;
import com.tencent.cloud.polaris.router.config.properties.PolarisNearByRouterProperties;
import com.tencent.cloud.polaris.router.config.properties.PolarisRuleBasedRouterProperties;
import com.tencent.cloud.polaris.router.instrument.scg.RouterLabelGlobalFilter;
import com.tencent.cloud.polaris.router.interceptor.MetadataRouterRequestInterceptor;
import com.tencent.cloud.polaris.router.interceptor.NearbyRouterRequestInterceptor;
import com.tencent.cloud.polaris.router.interceptor.RuleBasedRouterRequestInterceptor;
import com.tencent.cloud.polaris.router.spi.RouterRequestInterceptor;
import com.tencent.cloud.polaris.router.spi.RouterResponseInterceptor;
import com.tencent.cloud.rpc.enhancement.transformer.PolarisInstanceTransformer;
import com.tencent.polaris.api.exception.PolarisException;
import com.tencent.polaris.api.pojo.DefaultInstance;
import com.tencent.polaris.api.pojo.DefaultServiceInstances;
import com.tencent.polaris.api.pojo.Instance;
import com.tencent.polaris.api.pojo.ServiceInstances;
import com.tencent.polaris.api.pojo.ServiceKey;
import com.tencent.polaris.metadata.core.MessageMetadataContainer;
import com.tencent.polaris.metadata.core.MetadataContainer;
import com.tencent.polaris.metadata.core.MetadataType;
import com.tencent.polaris.metadata.core.TransitiveType;
import com.tencent.polaris.metadata.core.manager.MetadataContainerGroup;
import com.tencent.polaris.plugins.router.metadata.MetadataRouter;
import com.tencent.polaris.plugins.router.nearby.NearbyRouter;
import com.tencent.polaris.plugins.router.rule.RuleBasedRouter;
import com.tencent.polaris.router.api.core.RouterAPI;
import com.tencent.polaris.router.api.rpc.ProcessRoutersRequest;
import com.tencent.polaris.router.api.rpc.ProcessRoutersResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;

import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.loadbalancer.DefaultRequest;
import org.springframework.cloud.client.loadbalancer.RequestData;
import org.springframework.cloud.client.loadbalancer.RequestDataContext;
import org.springframework.cloud.loadbalancer.core.ServiceInstanceListSupplier;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * test for {@link PolarisRouterServiceInstanceListSupplier}.
 *
 * @author lepdou 2022-05-26
 */
@ExtendWith(MockitoExtension.class)
public class PolarisRouterServiceInstanceListSupplierTest {

	private static final AtomicBoolean initTransitiveMetadata = new AtomicBoolean(false);
	private final String testNamespace = "testNamespace";
	private final String testCallerService = "testCallerService";
	private final String testCalleeService = "testCalleeService";
	private final List<RouterRequestInterceptor> requestInterceptors = new ArrayList<>();
	@Mock
	private ServiceInstanceListSupplier delegate;
	@Mock
	private PolarisNearByRouterProperties polarisNearByRouterProperties;
	@Mock
	private PolarisMetadataRouterProperties polarisMetadataRouterProperties;
	@Mock
	private PolarisRuleBasedRouterProperties polarisRuleBasedRouterProperties;
	@Mock
	private RouterAPI routerAPI;

	@BeforeEach
	void setUp() {
		requestInterceptors.add(new MetadataRouterRequestInterceptor(polarisMetadataRouterProperties));
		requestInterceptors.add(new NearbyRouterRequestInterceptor(polarisNearByRouterProperties));
		requestInterceptors.add(new RuleBasedRouterRequestInterceptor(polarisRuleBasedRouterProperties));
	}

	@Test
	public void testBuildMetadataRouteRequest() {
		when(polarisMetadataRouterProperties.isEnabled()).thenReturn(true);

		try (MockedStatic<ApplicationContextAwareUtils> mockedApplicationContextAwareUtils = Mockito.mockStatic(ApplicationContextAwareUtils.class)) {
			mockedApplicationContextAwareUtils.when(() -> ApplicationContextAwareUtils.getProperties(anyString()))
					.thenReturn(testCallerService);

			setTransitiveMetadata();

			PolarisRouterServiceInstanceListSupplier polarisSupplier = new PolarisRouterServiceInstanceListSupplier(
					delegate, routerAPI, requestInterceptors, null, new PolarisInstanceTransformer());

			MetadataContainer metadataContainer = MetadataContextHolder.get()
					.getMetadataContainer(MetadataType.CUSTOM, false);
			metadataContainer.putMetadataStringValue("system-metadata-router-keys", "k2", TransitiveType.NONE);

			ServiceInstances serviceInstances = assembleServiceInstances();
			PolarisRouterContext routerContext = assembleRouterContext();

			ProcessRoutersRequest request = polarisSupplier.buildProcessRoutersRequest(serviceInstances, routerContext, MetadataContextHolder.get());
			polarisSupplier.processRouterRequestInterceptors(request, routerContext);

			String result = metadataContainer.getRawMetadataMapValue(MetadataRouter.ROUTER_TYPE_METADATA, MetadataRouter.KEY_METADATA_KEYS);
			assertThat(result).isEqualTo("k2");
		}
	}

	@Test
	public void testBuildNearbyRouteRequest() {
		when(polarisNearByRouterProperties.isEnabled()).thenReturn(true);

		try (MockedStatic<ApplicationContextAwareUtils> mockedApplicationContextAwareUtils = Mockito.mockStatic(ApplicationContextAwareUtils.class)) {
			mockedApplicationContextAwareUtils.when(() -> ApplicationContextAwareUtils.getProperties(anyString()))
					.thenReturn(testCallerService);

			setTransitiveMetadata();

			PolarisRouterServiceInstanceListSupplier polarisSupplier = new PolarisRouterServiceInstanceListSupplier(
					delegate, routerAPI, requestInterceptors, null, new PolarisInstanceTransformer());

			ServiceInstances serviceInstances = assembleServiceInstances();
			PolarisRouterContext routerContext = assembleRouterContext();

			ProcessRoutersRequest request = polarisSupplier.buildProcessRoutersRequest(serviceInstances, routerContext, MetadataContextHolder.get());
			polarisSupplier.processRouterRequestInterceptors(request, routerContext);

			MetadataContainer metadataContainer = MetadataContextHolder.get()
					.getMetadataContainer(MetadataType.CUSTOM, false);
			String result = metadataContainer.getRawMetadataMapValue(NearbyRouter.ROUTER_TYPE_NEAR_BY, NearbyRouter.ROUTER_ENABLED);
			assertThat(result).isEqualTo("true");
		}
	}

	@Test
	public void testBuildRuleBasedRouteRequest() {
		when(polarisRuleBasedRouterProperties.isEnabled()).thenReturn(true);

		try (MockedStatic<ApplicationContextAwareUtils> mockedApplicationContextAwareUtils = Mockito.mockStatic(ApplicationContextAwareUtils.class)) {
			mockedApplicationContextAwareUtils.when(() -> ApplicationContextAwareUtils.getProperties(anyString())).
					thenReturn(testCallerService);

			setTransitiveMetadata();

			PolarisRouterServiceInstanceListSupplier polarisSupplier = new PolarisRouterServiceInstanceListSupplier(
					delegate, routerAPI, requestInterceptors, null, new PolarisInstanceTransformer());

			ServiceInstances serviceInstances = assembleServiceInstances();
			PolarisRouterContext routerContext = assembleRouterContext();

			ProcessRoutersRequest request = polarisSupplier.buildProcessRoutersRequest(serviceInstances, routerContext, MetadataContextHolder.get());
			polarisSupplier.processRouterRequestInterceptors(request, routerContext);

			MetadataContainer metadataContainer = MetadataContextHolder.get()
					.getMetadataContainer(MetadataType.CUSTOM, false);
			String result = metadataContainer.getRawMetadataMapValue(RuleBasedRouter.ROUTER_TYPE_RULE_BASED, RuleBasedRouter.ROUTER_ENABLED);
			assertThat(result).isEqualTo("true");
		}
	}

	@Test
	public void testRouter() {
		when(polarisRuleBasedRouterProperties.isEnabled()).thenReturn(true);

		try (MockedStatic<ApplicationContextAwareUtils> mockedApplicationContextAwareUtils = Mockito.mockStatic(ApplicationContextAwareUtils.class)) {
			mockedApplicationContextAwareUtils.when(() -> ApplicationContextAwareUtils.getProperties(anyString()))
					.thenReturn(testCallerService);

			setTransitiveMetadata();

			PolarisRouterServiceInstanceListSupplier polarisSupplier = new PolarisRouterServiceInstanceListSupplier(
					delegate, routerAPI, requestInterceptors, Collections.singletonList(new TestRouterResponseInterceptor()), new PolarisInstanceTransformer());

			ProcessRoutersResponse assembleResponse = assembleProcessRoutersResponse();
			when(routerAPI.processRouters(any())).thenReturn(assembleResponse);

			Flux<List<ServiceInstance>> servers = polarisSupplier.doRouter(assembleServers(), assembleRouterContext());

			assertThat(servers.toStream().mapToLong(List::size).sum()).isEqualTo(assembleResponse.getServiceInstances()
					.getInstances().size());
		}
	}

	@Test
	public void buildRouterContext() {
		PolarisRouterServiceInstanceListSupplier polarisSupplier = new PolarisRouterServiceInstanceListSupplier(
				delegate, routerAPI, requestInterceptors, null, new PolarisInstanceTransformer());

		HttpHeaders headers = new HttpHeaders();
		PolarisRouterContext context = polarisSupplier.buildRouterContext(headers);
		assertThat(context).isNotNull();

		// mock
		try (MockedStatic<ApplicationContextAwareUtils> mockedApplicationContextAwareUtils = Mockito.mockStatic(ApplicationContextAwareUtils.class)) {
			mockedApplicationContextAwareUtils.when(() -> ApplicationContextAwareUtils.getProperties(anyString()))
					.thenReturn("mock-value");
			MetadataContextHolder.set(new MetadataContext());

			headers = new HttpHeaders();
			headers.add(RouterConstant.ROUTER_LABEL_HEADER, "{\"k1\":\"v1\"}");
			PolarisRouterContext routerContext = polarisSupplier.buildRouterContext(headers);
			assertThat(routerContext.getLabel("k1")).isEqualTo("v1");
		}
	}

	@Test
	public void testGet01() {
		PolarisRouterServiceInstanceListSupplier polarisSupplier = new PolarisRouterServiceInstanceListSupplier(
				delegate, routerAPI, requestInterceptors, null, new PolarisInstanceTransformer());
		assertThatThrownBy(() -> polarisSupplier.get()).isInstanceOf(PolarisException.class);
	}

	@Test
	public void testGet02() {
		try (MockedStatic<ApplicationContextAwareUtils> mockedApplicationContextAwareUtils = Mockito.mockStatic(ApplicationContextAwareUtils.class)) {
			mockedApplicationContextAwareUtils.when(() -> ApplicationContextAwareUtils.getProperties(anyString()))
					.thenReturn(testCallerService);
			MetadataContextHolder.set(new MetadataContext());
			when(delegate.get()).thenReturn(assembleServers());
			when(routerAPI.processRouters(any()))
					.thenReturn(new ProcessRoutersResponse(new DefaultServiceInstances(null, new ArrayList<>())));

			PolarisRouterServiceInstanceListSupplier polarisSupplier = new PolarisRouterServiceInstanceListSupplier(
					delegate, routerAPI, requestInterceptors, null, new PolarisInstanceTransformer());

			MockServerHttpRequest httpRequest = MockServerHttpRequest.get("/" + testCalleeService + "/users")
					.header("k1", "v1")
					.queryParam("userid", "zhangsan")
					.build();
			RequestDataContext requestDataContext = new RequestDataContext(new RequestData(httpRequest), "blue");
			DefaultRequest request = new DefaultRequest(requestDataContext);
			List<ServiceInstance> instances = polarisSupplier.get(request).blockFirst();
			assertThat(instances).isNotNull();
		}
	}

	@Test
	public void testConcurrencyContext() {
		// 1. Setup
		int concurrency = 100;

		// Mock delegate to return servers on a different thread to simulate async behavior
		// Force thread switching to verify if ThreadLocal is correctly captured and propagated
		when(delegate.get()).thenAnswer(inv ->
				assembleServers().publishOn(Schedulers.newSingle("delegate-thread"))
		);

		// Mock RouterAPI
		// Verification logic: Extract ID from request and put it into response for subsequent verification
		when(routerAPI.processRouters(any())).thenAnswer(invocation -> {
			ProcessRoutersRequest req = invocation.getArgument(0);
			MetadataContainerGroup group = req.getMetadataContainerGroup();
			MetadataContainer container = group.getCustomMetadataContainer();

			// Get ID from request context
			String reqId = container.getRawMetadataStringValue("req-id");

			// Put ID into returned service instance Metadata
			DefaultInstance instance = new DefaultInstance();
			instance.setMetadata(Collections.singletonMap("req-id", reqId));
			List<Instance> instances = new ArrayList<>();
			instances.add(instance);
			ServiceInstances serviceInstances = new DefaultServiceInstances(new ServiceKey(testNamespace, testCalleeService), instances);

			return new ProcessRoutersResponse(serviceInstances);
		});

		// Use empty interceptor list to avoid complex Mock
		PolarisRouterServiceInstanceListSupplier polarisSupplier = new PolarisRouterServiceInstanceListSupplier(
				delegate, routerAPI, Collections.emptyList(), null, new PolarisInstanceTransformer());

		// 2. Execute Concurrently
		List<String> results = Flux.range(0, concurrency)
				.parallel()
				.runOn(Schedulers.parallel())
				.flatMap(i -> {
					String reqId = "id-" + i;
					// Setup ThreadLocal: Set unique Context for each request
					MetadataContext context = new MetadataContext();
					context.getMetadataContainer(MetadataType.CUSTOM, false)
							.putMetadataStringValue("req-id", reqId, TransitiveType.NONE);
					MetadataContextHolder.set(context);

					// Build Request
					MockServerHttpRequest httpRequest = MockServerHttpRequest.get("/" + testCalleeService + "/users")
							.build();
					RequestDataContext requestDataContext = new RequestDataContext(new RequestData(httpRequest));
					DefaultRequest request = new DefaultRequest(requestDataContext);

					// Call & Verify
					return polarisSupplier.get(request)
							.map(instances -> {
								if (instances.isEmpty()) {
									return "empty";
								}
								ServiceInstance instance = instances.get(0);
								String returnedId = instance.getMetadata().get("req-id");
								// Verify if returned ID matches current request ID
								if (reqId.equals(returnedId)) {
									return "ok";
								}
								else {
									return "error: expected " + reqId + " but got " + returnedId;
								}
							})
							// Clear ThreadLocal
							.doFinally(signal -> MetadataContextHolder.remove());
				})
				.sequential()
				.collectList()
				.block();

		// 3. Verify All
		assertThat(results).hasSize(concurrency);
		assertThat(results).allMatch(s -> s.equals("ok"));
	}

	private void setTransitiveMetadata() {
		if (initTransitiveMetadata.compareAndSet(false, true)) {
			// mock transitive metadata
			MetadataContext metadataContext = Mockito.mock(MetadataContext.class);
			try (MockedStatic<MetadataContextHolder> mockedMetadataContextHolder = Mockito.mockStatic(MetadataContextHolder.class)) {
				mockedMetadataContextHolder.when(MetadataContextHolder::get).thenReturn(metadataContext);
			}
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = {true, false})
	@DisplayName("Route with the current gateway labels after switching to a reused worker")
	void routeAfterThreadSwitch(boolean async) {
		PolarisAsyncProperties properties = new PolarisAsyncProperties();
		properties.setEnabled(async);
		DecodeTransferMetadataReactiveFilter decode = new DecodeTransferMetadataReactiveFilter(properties, new MetadataLocalProperties());
		MockServerWebExchange exchange = MockServerWebExchange.from(MockServerHttpRequest.get("/current")
				.header("uid", "42").queryParam("region", "east"));
		when(delegate.get()).thenReturn(assembleServers());
		when(routerAPI.processRouters(any())).thenAnswer(invocation -> {
			ProcessRoutersRequest request = invocation.getArgument(0);
			MetadataContext current = exchange.getAttribute(MetadataConstant.HeaderName.METADATA_CONTEXT);
			assertThat(request.getMetadataContext()).isSameAs(current);
			MetadataContainer labels = request.getMetadataContainerGroup().getMessageMetadataContainer();
			assertThat(labels.getRawMetadataStringValue(MessageMetadataContainer.LABEL_KEY_PATH)).isEqualTo("/current");
			assertThat(labels.getRawMetadataMapValue(MessageMetadataContainer.LABEL_MAP_KEY_HEADER, "uid")).isEqualTo("42");
			assertThat(labels.getRawMetadataMapValue(MessageMetadataContainer.LABEL_MAP_KEY_QUERY, "region")).isEqualTo("east");
			return assembleProcessRoutersResponse();
		});
		PolarisRouterServiceInstanceListSupplier supplier = new PolarisRouterServiceInstanceListSupplier(
				delegate, routerAPI, Collections.emptyList(), null, new PolarisInstanceTransformer());
		Scheduler worker = Schedulers.newSingle("router-worker");
		try {
			MetadataContext previous = new MetadataContext();
			Mono.fromRunnable(() -> MetadataContextHolder.set(previous)).subscribeOn(worker).block();
			decode.filter(exchange, current -> Mono.defer(() -> new RouterLabelGlobalFilter().filter(current, ex -> {
				// The standard SCG load balancer passes the exchange attributes to RequestData.
				RequestData data = new RequestData(ex.getRequest(), ex.getAttributes());
				return supplier.get(new DefaultRequest<>(new RequestDataContext(data))).then();
			})).subscribeOn(worker)).block();
			Mockito.verify(routerAPI).processRouters(any());
			assertThat(Mono.fromSupplier(MetadataContextHolder::get).subscribeOn(worker).block()).isSameAs(previous);
			assertThat(exchange.getAttributes()).doesNotContainKey(MetadataConstant.HeaderName.METADATA_CONTEXT);
		}
		finally {
			worker.dispose();
			MetadataContextHolder.remove();
		}
	}

	private ServiceInstances assembleServiceInstances() {
		ServiceKey serviceKey = new ServiceKey(testNamespace, testCalleeService);
		List<Instance> instances = new LinkedList<>();
		instances.add(new DefaultInstance());
		instances.add(new DefaultInstance());
		instances.add(new DefaultInstance());
		instances.add(new DefaultInstance());
		instances.add(new DefaultInstance());

		return new DefaultServiceInstances(serviceKey, instances);
	}

	private PolarisRouterContext assembleRouterContext() {
		PolarisRouterContext routerContext = new PolarisRouterContext();
		Map<String, String> transitiveLabels = new HashMap<>();
		transitiveLabels.put("k1", "v1");
		Map<String, String> routerLabels = new HashMap<>();
		routerLabels.put("k2", "v2");
		routerLabels.put("k3", "v3");
		routerContext.putLabels(RouterConstant.TRANSITIVE_LABELS, transitiveLabels);
		routerContext.putLabels(RouterConstant.ROUTER_LABELS, routerLabels);
		return routerContext;
	}

	private ProcessRoutersResponse assembleProcessRoutersResponse() {
		return new ProcessRoutersResponse(assembleServiceInstances());
	}

	private Flux<List<ServiceInstance>> assembleServers() {
		ServiceInstances serviceInstances = assembleServiceInstances();
		List<ServiceInstance> servers = new ArrayList<>();
		for (Instance instance : serviceInstances.getInstances()) {
			servers.add(new PolarisServiceInstance(instance));
		}
		return Flux.fromIterable(Collections.singletonList(servers));
	}

	public class TestRouterResponseInterceptor implements RouterResponseInterceptor {
		@Override
		public void apply(ProcessRoutersResponse response, PolarisRouterContext routerContext) {
			// do nothing
		}
	}
}
