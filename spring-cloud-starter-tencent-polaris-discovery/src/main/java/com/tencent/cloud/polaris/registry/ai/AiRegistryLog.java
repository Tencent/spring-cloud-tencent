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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

import com.tencent.polaris.logging.LoggingConsts;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.util.StringUtils;

import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;
import static java.nio.file.StandardOpenOption.APPEND;
import static java.nio.file.StandardOpenOption.CREATE;

/**
 * Logs only SCT's AI registry operations, without changing SDK logger configuration.
 */
final class AiRegistryLog {

	private static final Logger LOGGER = LoggerFactory.getLogger(AiRegistryLog.class);

	private static final long MAX_FILE_BYTES = 5 * 1024 * 1024;

	private static final Object FILE_LOCK = new Object();

	private static final String FILE_NAME = "ai-registry.log";

	private final String loggingPath;

	private Path file;

	private boolean fallback;

	AiRegistryLog(String loggingPath) {
		this.loggingPath = loggingPath;
	}

	void info(String message) {
		if (!write("INFO", message)) {
			LOGGER.info(message);
		}
	}

	void warn(String message, Throwable exception) {
		String detail = exception == null ? message : message + ": " + exception;
		if (!write("WARN", detail)) {
			LOGGER.warn(message, exception);
		}
	}

	private boolean write(String level, String message) {
		synchronized (FILE_LOCK) {
			if (fallback) {
				return false;
			}
			try {
				if (file == null) {
					Path directory = Files.createDirectories(resolveDirectory(loggingPath));
					file = directory.resolve(FILE_NAME);
				}
				if (Files.exists(file) && Files.size(file) >= MAX_FILE_BYTES) {
					Files.move(file, file.resolveSibling(FILE_NAME + ".1"), REPLACE_EXISTING);
				}
				Files.writeString(file, Instant.now() + " " + level + " " + message + System.lineSeparator(), CREATE, APPEND);
				return true;
			}
			catch (IOException | RuntimeException exception) {
				fallback = true;
				LOGGER.warn("Could not write AI registry log file; using the application logger", exception);
				return false;
			}
		}
	}

	static Path resolveDirectory(String loggingPath) {
		String root = StringUtils.hasText(loggingPath) ? loggingPath : System.getProperty(LoggingConsts.LOGGING_PATH_PROPERTY);
		return Path.of(StringUtils.hasText(root) ? root : "./polaris/logs").resolve("ai-registry");
	}
}
