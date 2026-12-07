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
package com.tencent.cloud.polaris.config.config;

import java.util.List;

import com.tencent.cloud.polaris.config.enums.RefreshBehavior;
import com.tencent.cloud.polaris.config.enums.RefreshType;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.ConfigurationProperties;


/**
 * polaris config module bootstrap configs.
 *
 * @author lepdou 2022-03-10
 */
@ConfigurationProperties("spring.cloud.polaris.config")
public class PolarisConfigProperties {
	/**
	 * Whether to open the configuration center.
	 */
	@Value("${spring.cloud.polaris.config.enabled:#{'true'}}")
	private boolean enabled = true;

	/**
	 * Configuration center service address list.
	 */
	@Value("${spring.cloud.polaris.config.address:}")
	private String address;

	/**
	 * Polaris config grpc port.
	 */
	@Value("${spring.cloud.polaris.config.port:#{'8093'}}")
	private int port = 8093;

	private String token;

	/**
	 * Whether to automatically update to the spring context when the configuration file.
	 * is updated
	 */
	@Value("${spring.cloud.polaris.config.autoRefresh:#{'true'}}")
	private boolean autoRefresh = true;

	private boolean shutdownIfConnectToConfigServerFailed = true;

	/**
	 * When the local configuration is consistent with the remote configuration, whether to
	 * preferentially load the remote configuration.
	 */
	private boolean preference = true;

	/**
	 * Attribute refresh type.
	 */
	private RefreshType refreshType = RefreshType.REFRESH_CONTEXT;

	/**
	 * Which refresh scope beans to rebuild when a config key changes. Defaults to all beans.
	 */
	private RefreshBehavior refreshBehavior = RefreshBehavior.ALL_BEANS;

	/**
	 * List of injected configuration files.
	 */
	private List<ConfigFileGroup> groups;

	/**
	 * Where to load config file. default is polaris.
	 * <br>
	 * polaris: load from polaris server.
	 * <br>
	 * local: load from local file system.
	 */
	private String dataSource = "polaris";

	/**
	 * The root path of local config files and remote config fallback caches.
	 */
	private String localFileRootPath = "./polaris/backup/config";

	/**
	 * If internal config file enabled.
	 */
	private boolean internalEnabled = true;

	/**
	 * if check address is enabled.
	 */
	private boolean checkAddress = true;

	/**
	 * if empty protection is enabled.
	 */
	private boolean emptyProtectionEnabled = true;

	/**
	 * interval of empty protection. 7 days by default.
	 */
	private long emptyProtectionExpiredInterval = 7 * 24 * 3600 * 1000L;

	/**
	 * Config watch metadata report settings.
	 */
	private Report report = new Report();

	public boolean isEnabled() {
		return enabled;
	}

	public void setEnabled(boolean enabled) {
		this.enabled = enabled;
	}

	public String getAddress() {
		return address;
	}

	public void setAddress(String address) {
		this.address = address;
	}

	public int getPort() {
		return port;
	}

	public void setPort(int port) {
		this.port = port;
	}

	public String getToken() {
		return token;
	}

	public void setToken(String token) {
		this.token = token;
	}

	public boolean isAutoRefresh() {
		return autoRefresh;
	}

	public void setAutoRefresh(boolean autoRefresh) {
		this.autoRefresh = autoRefresh;
	}

	public boolean isShutdownIfConnectToConfigServerFailed() {
		return shutdownIfConnectToConfigServerFailed;
	}

	public void setShutdownIfConnectToConfigServerFailed(boolean shutdownIfConnectToConfigServerFailed) {
		this.shutdownIfConnectToConfigServerFailed = shutdownIfConnectToConfigServerFailed;
	}

	public RefreshType getRefreshType() {
		return refreshType;
	}

	public void setRefreshType(RefreshType refreshType) {
		this.refreshType = refreshType;
	}

	public RefreshBehavior getRefreshBehavior() {
		return refreshBehavior;
	}

	public void setRefreshBehavior(RefreshBehavior refreshBehavior) {
		this.refreshBehavior = refreshBehavior;
	}

	public List<ConfigFileGroup> getGroups() {
		return groups;
	}

	public void setGroups(List<ConfigFileGroup> groups) {
		this.groups = groups;
	}

	public boolean isPreference() {
		return preference;
	}

	public void setPreference(boolean preference) {
		this.preference = preference;
	}

	public String getDataSource() {
		return dataSource;
	}

	public void setDataSource(String dataSource) {
		this.dataSource = dataSource;
	}

	public String getLocalFileRootPath() {
		return localFileRootPath;
	}

	public void setLocalFileRootPath(String localFileRootPath) {
		this.localFileRootPath = localFileRootPath;
	}

	public boolean isInternalEnabled() {
		return internalEnabled;
	}

	public void setInternalEnabled(boolean internalEnabled) {
		this.internalEnabled = internalEnabled;
	}

	public boolean isCheckAddress() {
		return checkAddress;
	}

	public void setCheckAddress(boolean checkAddress) {
		this.checkAddress = checkAddress;
	}

	public boolean isEmptyProtectionEnabled() {
		return emptyProtectionEnabled;
	}

	public void setEmptyProtectionEnabled(boolean emptyProtectionEnabled) {
		this.emptyProtectionEnabled = emptyProtectionEnabled;
	}

	public long getEmptyProtectionExpiredInterval() {
		return emptyProtectionExpiredInterval;
	}

	public void setEmptyProtectionExpiredInterval(long emptyProtectionExpiredInterval) {
		this.emptyProtectionExpiredInterval = emptyProtectionExpiredInterval;
	}

	public Report getReport() {
		return report;
	}

	public void setReport(Report report) {
		this.report = report;
	}

	@Override
	public String toString() {
		return "PolarisConfigProperties{" +
				"enabled=" + enabled +
				", address='" + address + '\'' +
				", port=" + port +
				", token='" + token + '\'' +
				", autoRefresh=" + autoRefresh +
				", shutdownIfConnectToConfigServerFailed=" + shutdownIfConnectToConfigServerFailed +
				", preference=" + preference +
				", refreshType=" + refreshType +
				", refreshBehavior=" + refreshBehavior +
				", groups=" + groups +
				", dataSource='" + dataSource + '\'' +
				", localFileRootPath='" + localFileRootPath + '\'' +
				", internalEnabled=" + internalEnabled +
				", checkAddress=" + checkAddress +
				", emptyProtectionEnabled=" + emptyProtectionEnabled +
				", emptyProtectionExpiredInterval=" + emptyProtectionExpiredInterval +
				", report=" + report +
				'}';
	}

	/**
	 * Config watch metadata report settings.
	 */
	public static class Report {

		/**
		 * Whether to report config watch metadata.
		 */
		private boolean enabled = true;

		/**
		 * Config effective-time realtime query settings.
		 */
		private Effective effective = new Effective();

		public boolean isEnabled() {
			return enabled;
		}

		public void setEnabled(boolean enabled) {
			this.enabled = enabled;
		}

		public Effective getEffective() {
			return effective;
		}

		public void setEffective(Effective effective) {
			this.effective = effective;
		}

		@Override
		public String toString() {
			return "Report{" +
					"enabled=" + enabled +
					", effective=" + effective +
					'}';
		}

		/**
		 * Config effective-time realtime query settings.
		 */
		public static class Effective {

			/**
			 * Whether to enable config effective-time realtime query.
			 * Default true, aligned with the config watch metadata report switch.
			 * Effective only when {@link Report#enabled} is also true (cascaded).
			 */
			private boolean enabled = true;

			public boolean isEnabled() {
				return enabled;
			}

			public void setEnabled(boolean enabled) {
				this.enabled = enabled;
			}

			@Override
			public String toString() {
				return "Effective{" +
						"enabled=" + enabled +
						'}';
			}
		}
	}
}
