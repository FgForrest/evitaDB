/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2026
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

package io.evitadb.export.s3;

import io.minio.BaseS3Client;
import io.minio.GenericResponse;
import io.minio.Http;
import io.minio.MakeBucketArgs;
import io.minio.MinioAsyncClient;

import javax.annotation.Nonnull;
import java.util.concurrent.CompletableFuture;

/**
 * Creates buckets without a request body in {@code us-east-1}. MinIO 9.0.4 always sends a
 * {@code LocationConstraint}, and Amazon S3 rejects {@code us-east-1} as its value.
 *
 * @author Jan Novotný
 */
final class S3BucketCreator extends BaseS3Client {

	private final MinioAsyncClient minioClient;

	/**
	 * Creates a bucket creator that shares the MinIO client's connection settings and HTTP client.
	 *
	 * @param minioClient the client that owns the HTTP client and handles bucket creation in other regions
	 */
	S3BucketCreator(@Nonnull MinioAsyncClient minioClient) {
		super(minioClient);
		this.minioClient = minioClient;
	}

	/**
	 * Creates a bucket in the requested region, falling back to the client region and then {@code us-east-1}.
	 *
	 * @param args the bucket creation arguments
	 * @return the future containing the bucket creation response
	 * @throws IllegalArgumentException if the requested region differs from the client region
	 */
	@Nonnull
	CompletableFuture<GenericResponse> makeBucket(@Nonnull MakeBucketArgs args) {
		checkArgs(args);

		final String requestedRegion = args.region();
		final String clientRegion = this.baseUrl.region();
		final String region;
		if (clientRegion != null && !clientRegion.isEmpty()) {
			if (requestedRegion != null && !requestedRegion.equals(clientRegion)) {
				throw new IllegalArgumentException(
					"region must be " + clientRegion + ", but passed " + requestedRegion
				);
			}
			region = clientRegion;
		} else {
			region = requestedRegion == null ? Http.US_EAST_1 : requestedRegion;
		}
		if (!Http.US_EAST_1.equals(region)) {
			return this.minioClient.makeBucket(args);
		}

		final Http.Headers headers = new Http.Headers();
		if (args.objectLock()) {
			headers.put("x-amz-bucket-object-lock-enabled", "true");
		}
		if (args.forceCreate()) {
			headers.put("x-minio-force-create", "true");
		}
		// Sign with the resolved region to bypass the region lookup for a bucket that does not exist yet.
		return executeAsync(
			Http.S3Request.builder()
				.userAgent(this.userAgent)
				.method(Http.Method.PUT)
				.headers(headers)
				.args(args)
				.build(),
			region
		).thenApply(response -> {
			try (response) {
				return new GenericResponse(response.headers(), args.bucket(), args.location(), null);
			}
		});
	}

	/**
	 * Leaves the shared HTTP client running. The MinIO client that supplied it owns its dispatcher and closes it.
	 */
	@Override
	public void close() {
	}
}
