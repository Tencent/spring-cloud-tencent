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

package com.tencent.cloud.plugin.lossless;

import com.tencent.cloud.plugin.lossless.config.LosslessProperties;
import com.tencent.cloud.plugin.lossless.extension.OfflineCallbackFailureMode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Test for {@link LosslessProperties}.
 *
 * @author evelynwei
 */
@DisplayName("LosslessProperties")
class LosslessPropertiesTest {

	/**
	 * Verify the health check path property.
	 */
	@DisplayName("test health check path")
	@Test
	void testGetAndSet() {
		LosslessProperties properties = new LosslessProperties();

		properties.setHealthCheckPath("/xxx");

		assertThat(properties.getHealthCheckPath()).isEqualTo("/xxx");
	}

	/**
	 * Verify offline callback defaults and bound values.
	 */
	@DisplayName("test offline callback properties")
	@Test
	void testOfflineCallbackProperties() {
		// Arrange
		LosslessProperties properties = new LosslessProperties();

		// Act and assert
		assertThat(properties.isOfflineCallbackEnabled()).isTrue();
		assertThat(properties.getOfflineCallbackTotalTimeout()).isEqualTo(20000);
		assertThat(properties.getOfflineCallbackFailureMode()).isEqualTo(OfflineCallbackFailureMode.CONTINUE);

		// Act
		properties.setOfflineCallbackEnabled(false);
		properties.setOfflineCallbackTotalTimeout(1000);
		properties.setOfflineCallbackFailureMode(OfflineCallbackFailureMode.ABORT);

		// Assert
		assertThat(properties.isOfflineCallbackEnabled()).isFalse();
		assertThat(properties.getOfflineCallbackTotalTimeout()).isEqualTo(1000);
		assertThat(properties.getOfflineCallbackFailureMode()).isEqualTo(OfflineCallbackFailureMode.ABORT);
	}

	/**
	 * Verify invalid offline callback values are rejected.
	 */
	@DisplayName("test invalid offline callback properties")
	@Test
	void testInvalidOfflineCallbackProperties() {
		// Arrange
		LosslessProperties properties = new LosslessProperties();

		// Act and assert
		assertThatThrownBy(() -> properties.setOfflineCallbackTotalTimeout(0))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> properties.setOfflineCallbackFailureMode(null))
				.isInstanceOf(IllegalArgumentException.class);
	}
}
