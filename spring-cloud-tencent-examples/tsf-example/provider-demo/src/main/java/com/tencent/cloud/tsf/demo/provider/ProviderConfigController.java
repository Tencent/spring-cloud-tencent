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

package com.tencent.cloud.tsf.demo.provider;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.cloud.context.config.annotation.RefreshScope;
import org.springframework.core.env.Environment;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RefreshScope
public class ProviderConfigController {

	private final Environment environment;

	@Value("${provider.name:default}")
	private String name;

	public ProviderConfigController(Environment environment) {
		this.environment = environment;
	}

	@GetMapping("/config/name")
	public String getConfig() {
		return name;
	}

	@GetMapping("/config/tsf-swagger")
	public Map<String, String> getTsfSwaggerConfig() {
		Map<String, String> properties = new LinkedHashMap<>();
		properties.put("tsf.swagger.group", environment.getProperty("tsf.swagger.group"));
		properties.put("tsf.swagger.enabled", environment.getProperty("tsf.swagger.enabled"));
		properties.put("tsf.swagger.basePackage", environment.getProperty("tsf.swagger.basePackage"));
		properties.put("tsf.swagger.excludePath", environment.getProperty("tsf.swagger.excludePath"));
		properties.put("tsf.swagger.basePath", environment.getProperty("tsf.swagger.basePath"));
		properties.put("tsf.swagger.doc.auto-startup", environment.getProperty("tsf.swagger.doc.auto-startup"));
		properties.put("spring.cloud.polaris.contract.group", environment.getProperty("spring.cloud.polaris.contract.group"));
		properties.put("spring.cloud.polaris.contract.enabled", environment.getProperty("spring.cloud.polaris.contract.enabled"));
		properties.put("spring.cloud.polaris.contract.base-package", environment.getProperty("spring.cloud.polaris.contract.base-package"));
		properties.put("spring.cloud.polaris.contract.exclude-path", environment.getProperty("spring.cloud.polaris.contract.exclude-path"));
		properties.put("spring.cloud.polaris.contract.base-path", environment.getProperty("spring.cloud.polaris.contract.base-path"));
		properties.put("spring.cloud.polaris.contract.exposure", environment.getProperty("spring.cloud.polaris.contract.exposure"));
		properties.put("spring.cloud.polaris.contract.report.enabled", environment.getProperty("spring.cloud.polaris.contract.report.enabled"));
		return properties;
	}
}
