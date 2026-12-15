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

package io.evitadb.api.requestResponse.cdc;

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.exception.ChangeCaptureResumePositionInvalidException;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.Objects;
import java.util.UUID;

/**
 * Record describing the capture request for the {@link ChangeCapturePublisher} of {@link ChangeCatalogCapture}s.
 * The request contains the recipe for the messages that the subscriber is interested in, and that are sent to it by
 * {@link ChangeCapturePublisher}.
 *
 * `catalogId`, `sinceVersion` and `sinceIndex` together form the **resume position** of a consumer that continues
 * a stream it has consumed before. A version means something only within one incarnation of a catalog - replacing,
 * restoring or duplicating a catalog starts a different version sequence under the same name - so a consumer that
 * stores its position should store {@link ChangeCatalogCapture#catalogId()} with it and pass it back here. A position
 * the catalog cannot serve is refused with {@link ChangeCaptureResumePositionInvalidException}.
 *
 * @param catalogId    the identity ({@link EvitaSessionContract#getCatalogId()}) of the catalog incarnation the
 *                     position was recorded on; when set, a request evaluated against a different incarnation is
 *                     refused rather than served from an unrelated version sequence; when `null`, no identity is
 *                     checked
 * @param sinceVersion specifies the initial capture point (catalog version) for the CDC stream, if not specified
 *                     it is assumed to begin at the most recent / greatest available version
 * @param sinceIndex   specifies the initial capture point for the CDC stream, it is optional and can be used
 *                     to specify continuation point within an enclosing block of events
 * @param criteria     the criteria of the capture, if not specified - all changes are captured, if multiple are specified
 *                     matching any of them is sufficient (OR)
 * @param content      the requested content of the capture, by default, only the header information is sent
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2023
 */
public record ChangeCatalogCaptureRequest(
	@Nullable UUID catalogId,
	@Nullable Long sinceVersion,
	@Nullable Integer sinceIndex,
	@Nullable ChangeCatalogCaptureCriteria[] criteria,
	@Nonnull ChangeCaptureContent content
) implements ChangeCaptureRequest {

	/**
	 * Creates a request that states no expected catalog identity - the form every request had before the identity
	 * became part of the resume position. Such a request is still checked against the catalog's version sequence,
	 * but a position recorded on another incarnation of the catalog that happens to fit into it cannot be told apart.
	 *
	 * @param sinceVersion the initial capture point (catalog version), see {@link #sinceVersion()}
	 * @param sinceIndex   the initial capture point within the version, see {@link #sinceIndex()}
	 * @param criteria     the criteria of the capture, see {@link #criteria()}
	 * @param content      the requested content of the capture, see {@link #content()}
	 */
	public ChangeCatalogCaptureRequest(
		@Nullable Long sinceVersion,
		@Nullable Integer sinceIndex,
		@Nullable ChangeCatalogCaptureCriteria[] criteria,
		@Nonnull ChangeCaptureContent content
	) {
		this(null, sinceVersion, sinceIndex, criteria, content);
	}

	@Override
	public boolean equals(Object o) {
		if (!(o instanceof final ChangeCatalogCaptureRequest that)) return false;

		return Objects.equals(this.catalogId, that.catalogId) &&
			Objects.equals(this.sinceVersion, that.sinceVersion) &&
			Objects.equals(this.sinceIndex, that.sinceIndex) &&
			this.content == that.content &&
			Arrays.equals(this.criteria, that.criteria);
	}

	@Override
	public int hashCode() {
		int result = Objects.hashCode(this.catalogId);
		result = 31 * result + Objects.hashCode(this.sinceVersion);
		result = 31 * result + Objects.hashCode(this.sinceIndex);
		result = 31 * result + Arrays.hashCode(this.criteria);
		result = 31 * result + this.content.hashCode();
		return result;
	}

	@Nonnull
	@Override
	public String toString() {
		return "ChangeCatalogCaptureRequest{" +
			"catalogId=" + this.catalogId +
			", sinceVersion=" + this.sinceVersion +
			", sinceIndex=" + this.sinceIndex +
			", criteria=" + Arrays.toString(this.criteria) +
			", content=" + this.content +
			'}';
	}

	/**
	 * Creates builder object that helps you create ChangeCatalogCaptureRequest record using builder pattern.
	 *
	 * @return new instance of {@link ChangeCatalogCaptureRequest.Builder}
	 */
	@Nonnull
	public static ChangeCatalogCaptureRequest.Builder builder() {
		return new ChangeCatalogCaptureRequest.Builder();
	}

	/**
	 * Builder class for {@link ChangeCatalogCaptureRequest}.
	 */
	public static class Builder {
		@Nullable private UUID catalogId;
		private Long sinceVersion;
		private Integer sinceIndex;
		private ChangeCatalogCaptureCriteria[] criteria;
		private ChangeCaptureContent content = ChangeCaptureContent.HEADER;

		/**
		 * Sets the criteria of the capture.
		 * @param criteria the criteria of the capture
		 * @return this builder
		 */
		@Nonnull
		public Builder criteria(@Nonnull ChangeCatalogCaptureCriteria... criteria) {
			this.criteria = criteria;
			return this;
		}

		/**
		 * Sets the content of the capture.
		 * @param content the content of the capture
		 * @return this builder
		 */
		@Nonnull
		public Builder content(@Nonnull ChangeCaptureContent content) {
			this.content = content;
			return this;
		}

		/**
		 * Sets the identity of the catalog incarnation the resume position was recorded on - see
		 * {@link ChangeCatalogCaptureRequest#catalogId()}.
		 * @param catalogId the expected catalog identity, `null` to check none
		 * @return this builder
		 */
		@Nonnull
		public Builder catalogId(@Nullable UUID catalogId) {
			this.catalogId = catalogId;
			return this;
		}

		/**
		 * Sets the sinceVersion of the capture.
		 * @param sinceVersion the sinceVersion of the capture
		 * @return this builder
		 */
		@Nonnull
		public Builder sinceVersion(long sinceVersion) {
			this.sinceVersion = sinceVersion;
			return this;
		}

		/**
		 * Sets the sinceIndex of the capture.
		 * @param sinceIndex the sinceIndex of the capture
		 * @return this builder
		 */
		@Nonnull
		public Builder sinceIndex(int sinceIndex) {
			this.sinceIndex = sinceIndex;
			return this;
		}

		/**
		 * Builds the {@link ChangeCatalogCaptureRequest} object.
		 * @return the built object
		 */
		@Nonnull
		public ChangeCatalogCaptureRequest build() {
			return new ChangeCatalogCaptureRequest(
				this.catalogId,
				this.sinceVersion,
				this.sinceIndex,
				this.criteria,
				this.content
			);
		}
	}

}
