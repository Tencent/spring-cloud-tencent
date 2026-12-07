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
import java.util.List;

import com.tencent.cloud.plugin.lossless.config.LosslessProperties;
import com.tencent.polaris.api.pojo.BaseInstance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cloud.client.serviceregistry.Registration;

/**
 * Runs lossless offline callbacks in Spring order on the caller thread.
 *
 * @author evelynwei
 */
public final class LosslessOfflineCallbackRunner {

	private static final Logger LOGGER = LoggerFactory.getLogger(LosslessOfflineCallbackRunner.class);

	private final ObjectProvider<LosslessOfflineCallback> callbackProvider;

	private final LosslessProperties properties;

	public LosslessOfflineCallbackRunner(ObjectProvider<LosslessOfflineCallback> callbackProvider,
			LosslessProperties properties) {
		this.callbackProvider = callbackProvider;
		this.properties = properties;
	}

	public boolean hasCallbacks() {
		return !callbackProvider.orderedStream().toList().isEmpty();
	}

	public void run(Registration registration, BaseInstance instance) {
		if (!properties.isOfflineCallbackEnabled()) {
			return;
		}
		List<LosslessOfflineCallback> callbacks = callbackProvider.orderedStream().toList();
		if (callbacks.isEmpty()) {
			return;
		}
		Instant startedAt = Instant.now();
		Instant deadline = startedAt.plusMillis(properties.getOfflineCallbackTotalTimeout());
		LosslessOfflineContext context = new LosslessOfflineContext(instance.getNamespace(),
				instance.getService(), instance.getHost(), instance.getPort(),
				registration.getMetadata(), startedAt, deadline);
		for (LosslessOfflineCallback callback : callbacks) {
			if (Thread.currentThread().isInterrupted()) {
				throw new IllegalStateException("Lossless offline callbacks were interrupted.");
			}
			if (!Instant.now().isBefore(deadline)) {
				handleTimeout();
				return;
			}
			try {
				callback.onOffline(context);
			}
			catch (Exception e) {
				if (properties.getOfflineCallbackFailureMode() == OfflineCallbackFailureMode.ABORT) {
					throw new IllegalStateException("Lossless offline callback failed.", e);
				}
				LOGGER.error("Lossless offline callback failed.", e);
			}
		}
		if (!Instant.now().isBefore(deadline)) {
			handleTimeout();
		}
	}

	private void handleTimeout() {
		if (properties.getOfflineCallbackFailureMode() == OfflineCallbackFailureMode.ABORT) {
			throw new IllegalStateException("Lossless offline callbacks exceeded the total timeout.");
		}
		LOGGER.warn("Lossless offline callbacks exceeded the total timeout. Proceeding with deregistration.");
	}
}
