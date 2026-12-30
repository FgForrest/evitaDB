/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2025
 *
 *   Licensed under the Business Source License, Version 1.1 (the "License");
 *   you may not use this file except in compliance with the License.
 *   You may obtain a copy of the License at
 *
 *   https://github.com/FgForrest/evitaDB/blob/master/LICENSE
 *
 *   Unless required by applicable law or agreed to in writing, software
 *   distributed under the License is distributed on an "AS IS" BASIS,
 *   WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *   See the License for the specific language governing permissions and
 *   limitations under the License.
 */

/**
 * The implementation of evitaDB export service on S3-compatible storage.
 */
module evita.export.s3 {

	exports io.evitadb.export.s3;

	opens io.evitadb.export.s3 to com.fasterxml.jackson.databind;
	exports io.evitadb.export.s3.configuration;
	opens io.evitadb.export.s3.configuration to com.fasterxml.jackson.databind;

	provides io.evitadb.spi.export.ExportServiceFactory with io.evitadb.export.s3.ExportS3ServiceFactory;

	requires static lombok;
	requires com.fasterxml.jackson.annotation;

	requires evita.api;
	requires evita.engine;
	requires evita.common;
	requires jsr305;
	requires org.slf4j;
	requires okhttp3;
	requires minio;
	requires com.fasterxml.jackson.core;

}
