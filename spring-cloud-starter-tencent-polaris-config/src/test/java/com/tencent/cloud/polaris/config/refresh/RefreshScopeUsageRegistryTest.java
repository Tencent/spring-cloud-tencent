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

package com.tencent.cloud.polaris.config.refresh;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Refresh scope usage tracking")
class RefreshScopeUsageRegistryTest {

	/**
	 * A lookup on another thread must see both the previous record and reads by the replacement.
	 */
	@Test
	@DisplayName("A concurrent lookup sees stable and in-flight usage")
	void shouldKeepPreviousKeysVisibleWhileRecreating() throws Exception {
		RefreshScopeUsageRegistry registry = new RefreshScopeUsageRegistry();
		registry.beginCreation("scopedTarget.a");
		registry.recordKey("old.key");
		registry.endCreation();
		ExecutorService executor = Executors.newSingleThreadExecutor();

		registry.beginCreation("scopedTarget.a");
		try {
			registry.recordKey("new.key");
			assertThat(executor.submit(() -> findBeans(registry, Collections.singleton("old.key")))
					.get(5, TimeUnit.SECONDS)).containsExactly("scopedTarget.a");
			assertThat(executor.submit(() -> findBeans(registry, Collections.singleton("new.key")))
					.get(5, TimeUnit.SECONDS)).containsExactly("scopedTarget.a");
		}
		finally {
			registry.endCreation();
			executor.shutdownNow();
		}
		assertThat(findBeans(registry, Collections.singleton("old.key"))).isEmpty();
	}

	/**
	 * A failed creation discards partial state and leaves the previous successful record intact.
	 */
	@Test
	@DisplayName("Failed creation discards its keys and dependency edges")
	void shouldDiscardFailedCreation() {
		RefreshScopeUsageRegistry registry = new RefreshScopeUsageRegistry();
		registry.beginCreation("scopedTarget.a");
		registry.recordKey("old.key");
		registry.recordUsage("scopedTarget.oldDependency");
		registry.endCreation();

		registry.beginCreation("scopedTarget.a");
		registry.recordKey("failed.key");
		registry.recordUsage("scopedTarget.failedDependency");
		registry.discardCreation();
		registry.recordKey("outside.key");

		assertThat(findBeans(registry, Arrays.asList("failed.key", "outside.key"))).isEmpty();
		assertThat(findBeans(registry, Collections.singleton("old.key"))).containsExactly("scopedTarget.a");
		assertThat(registry.snapshot().getDependents("scopedTarget.failedDependency")).isEmpty();
		assertThat(registry.snapshot().getDependents("scopedTarget.oldDependency")).containsExactly("scopedTarget.a");
	}

	/**
	 * A recreated consumer may stop calling a dependency that it used during its last creation.
	 */
	@Test
	@DisplayName("Successful recreation drops stale runtime dependencies")
	void shouldReplaceRuntimeDependenciesOnRecreation() {
		RefreshScopeUsageRegistry registry = new RefreshScopeUsageRegistry();
		registry.beginCreation("scopedTarget.a");
		registry.recordUsage("scopedTarget.b");
		registry.endCreation();

		registry.beginCreation("scopedTarget.a");
		registry.recordUsage("scopedTarget.c");
		registry.endCreation();

		assertThat(registry.snapshot().getDependents("scopedTarget.b")).isEmpty();
		assertThat(registry.snapshot().getDependents("scopedTarget.c")).containsExactly("scopedTarget.a");
	}

	@Test
	void shouldTrackKeysReadDuringCreationOnly() {
		RefreshScopeUsageRegistry registry = new RefreshScopeUsageRegistry();

		registry.beginCreation("scopedTarget.a");
		registry.recordKey("order.timeout");
		registry.recordKey("order.default-timeout");
		registry.endCreation();
		// reads outside a creation window must not be attributed to any bean
		registry.recordKey("pool.size");

		assertThat(findBeans(registry, Collections.singleton("order.timeout")))
				.containsExactly("scopedTarget.a");
		assertThat(findBeans(registry, Collections.singleton("pool.size"))).isEmpty();
	}

	@Test
	void shouldNormalizeRelaxedNamesAndMatchNewCollectionElements() {
		RefreshScopeUsageRegistry registry = new RefreshScopeUsageRegistry();
		registry.beginCreation("scopedTarget.props");
		registry.recordKey("s23.max-size");
		registry.recordKey("s2.list");
		registry.recordKey("s21.map");
		registry.endCreation();

		assertThat(findBeans(registry, Collections.singleton("s23.maxSize")))
				.containsExactly("scopedTarget.props");
		assertThat(findBeans(registry, Collections.singleton("s23.max_size")))
				.containsExactly("scopedTarget.props");
		assertThat(findBeans(registry, Collections.singleton("s2.list[1]")))
				.containsExactly("scopedTarget.props");
		assertThat(findBeans(registry, Collections.singleton("s21.map.k2")))
				.containsExactly("scopedTarget.props");
		assertThat(findBeans(registry, Collections.singleton("s23.max-sizes"))).isEmpty();
	}

	@Test
	void shouldReplaceKeysOnRecreation() {
		RefreshScopeUsageRegistry registry = new RefreshScopeUsageRegistry();
		registry.beginCreation("scopedTarget.a");
		registry.recordKey("old.key");
		registry.endCreation();

		registry.beginCreation("scopedTarget.a");
		registry.recordKey("new.key");
		registry.endCreation();

		assertThat(findBeans(registry, Collections.singleton("old.key"))).isEmpty();
		assertThat(findBeans(registry, Collections.singleton("new.key")))
				.containsExactly("scopedTarget.a");
	}

	@Test
	void shouldTrackNestedCreationAndUsage() {
		RefreshScopeUsageRegistry registry = new RefreshScopeUsageRegistry();
		registry.beginCreation("scopedTarget.outer");
		registry.recordKey("outer.key");
		registry.beginCreation("scopedTarget.inner");
		registry.recordKey("inner.key");
		registry.endCreation();
		registry.recordUsage("scopedTarget.inner");
		registry.endCreation();

		assertThat(findBeans(registry, Collections.singleton("inner.key")))
				.containsExactly("scopedTarget.inner");
		assertThat(findBeans(registry, Collections.singleton("outer.key")))
				.containsExactly("scopedTarget.outer");
		assertThat(registry.snapshot().getDependents("scopedTarget.inner"))
				.containsExactly("scopedTarget.outer");
	}

	@Test
	void shouldFindAllBeansForMultipleChangedKeys() {
		RefreshScopeUsageRegistry registry = new RefreshScopeUsageRegistry();
		registry.beginCreation("scopedTarget.a");
		registry.recordKey("a.key");
		registry.endCreation();
		registry.beginCreation("scopedTarget.b");
		registry.recordKey("b.key");
		registry.endCreation();

		assertThat(findBeans(registry, Arrays.asList("a.key", "b.key")))
				.containsExactlyInAnyOrder("scopedTarget.a", "scopedTarget.b");
	}

	private Set<String> findBeans(RefreshScopeUsageRegistry registry, Collection<String> keys) {
		return registry.snapshot().findBeans(RefreshScopeUsageRegistry.normalize(keys));
	}

	@Test
	void shouldIgnoreBlankKeys() {
		RefreshScopeUsageRegistry registry = new RefreshScopeUsageRegistry();
		registry.beginCreation("scopedTarget.a");
		registry.recordKey("");
		registry.recordKey(null);
		registry.endCreation();

		Set<String> beans = findBeans(registry, Collections.singleton("a.key"));
		assertThat(beans).isEmpty();
	}
}
