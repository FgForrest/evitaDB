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

import io.evitadb.api.requestResponse.data.EntityContract;
import io.evitadb.api.requestResponse.schema.dto.EntitySchema;
import io.evitadb.dataType.ContainerType;
import io.evitadb.utils.ArrayUtils;
import io.evitadb.utils.Assert;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Arrays;

/**
 * Record describing the location and form of the CDC event in the evitaDB that should be captured.
 *
 * @param entityType       the {@link EntitySchema#getName()} of the intercepted entity type
 * @param entityPrimaryKey the {@link EntityContract#getPrimaryKey()} of the intercepted entity
 * @param operation        the intercepted type of {@link Operation}
 * @param containerType    the intercepted {@link ContainerType} of the entity data
 * @param containerName    the intercepted name of the container (e.g. `attribute`, `reference`, `associatedData`);
 *                         a `null` item is refused when the site is constructed
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2023
 */
public record DataSite(
	@Nullable String entityType,
	@Nullable Integer entityPrimaryKey,
	@Nullable Operation[] operation,
	@Nullable ContainerType[] containerType,
	@Nullable String[] containerName
) implements CaptureSite<DataSite> {
	@Nonnull
	public static final DataSite ALL = new DataSite(null, null, null, null, null);

	public DataSite {
		if (operation != null) {
			Arrays.sort(operation);
		}
		if (containerType != null) {
			Arrays.sort(containerType);
		}
		if (containerName != null) {
			// a container name comes from application configuration, so a null item is a usage error - refused here,
			// before the sort, rather than turning into a subscription that silently matches nothing
			for (final String name : containerName) {
				Assert.notNull(name, "Argument `containerName` of `DataSite` must not contain null items.");
			}
			Arrays.sort(containerName);
		}
	}

	/**
	 * Compares this data site with another data site for ordering. Comparison is performed field by field:
	 * entityType, entityPrimaryKey, operation, containerType, containerName. Null values are ordered before
	 * non-null values.
	 */
	@Override
	public int compareTo(@Nonnull DataSite other) {
		if (this == other) return 0;
		int result = this.entityType == null ?
			(other.entityType == null ? 0 : -1) :
			(other.entityType == null ? 1 : this.entityType.compareTo(other.entityType));
		if (result == 0) {
			result = this.entityPrimaryKey == null ?
				(other.entityPrimaryKey == null ? 0 : -1) :
				(other.entityPrimaryKey == null ? 1 : this.entityPrimaryKey.compareTo(other.entityPrimaryKey));
		}
		if (result == 0) {
			result = this.operation == null ?
				(other.operation == null ? 0 : -1) :
				(other.operation == null ? 1 : ArrayUtils.compare(this.operation, other.operation));
		}
		if (result == 0) {
			result = this.containerType == null ?
				(other.containerType == null ? 0 : -1) :
				(other.containerType == null ? 1 : ArrayUtils.compare(this.containerType, other.containerType));
		}
		if (result == 0) {
			result = this.containerName == null ?
				(other.containerName == null ? 0 : -1) :
				(other.containerName == null ? 1 : ArrayUtils.compare(this.containerName, other.containerName));
		}
		return result;
	}

	/**
	 * Creates builder object that helps you create DataSite record using builder pattern.
	 *
	 * @return new instance of {@link Builder}
	 */
	@Nonnull
	public static Builder builder() {
		return new Builder();
	}

	/**
	 * Builder class for {@link DataSite}.
	 */
	public static class Builder {
		@Nullable private String entityType;
		@Nullable private Integer entityPrimaryKey;
		@Nullable private Operation[] operation;
		@Nullable private ContainerType[] containerType;
		@Nullable private String[] containerName;

		/**
		 * Sets the entity type.
		 *
		 * @param entityType the entity type
		 * @return this builder
		 */
		@Nonnull
		public Builder entityType(@Nullable String entityType) {
			this.entityType = entityType;
			return this;
		}

		/**
		 * Sets the entity primary key.
		 *
		 * @param entityPrimaryKey the entity primary key
		 * @return this builder
		 */
		@Nonnull
		public Builder entityPrimaryKey(@Nullable Integer entityPrimaryKey) {
			this.entityPrimaryKey = entityPrimaryKey;
			return this;
		}

		/**
		 * Sets the operation.
		 *
		 * @param operation the operation
		 * @return this builder
		 */
		@Nonnull
		public Builder operation(@Nullable Operation... operation) {
			this.operation = operation;
			return this;
		}

		/**
		 * Sets the container type.
		 *
		 * @param containerType the container type
		 * @return this builder
		 */
		@Nonnull
		public Builder containerType(@Nullable ContainerType... containerType) {
			this.containerType = containerType;
			return this;
		}

		/**
		 * Sets the container name.
		 *
		 * @param containerName the container name
		 * @return this builder
		 */
		@Nonnull
		public Builder containerName(@Nullable String... containerName) {
			this.containerName = containerName;
			return this;
		}

		/**
		 * Builds the {@link DataSite} record.
		 *
		 * @return the {@link DataSite} record
		 */
		@Nonnull
		public DataSite build() {
			return new DataSite(
				this.entityType,
				this.entityPrimaryKey,
				this.operation,
				this.containerType,
				this.containerName
			);
		}

	}

	@Override
	public boolean equals(Object o) {
		if (!(o instanceof DataSite that)) return false;

		return java.util.Objects.equals(this.entityType, that.entityType) &&
			java.util.Objects.equals(this.entityPrimaryKey, that.entityPrimaryKey) &&
			Arrays.equals(this.operation, that.operation) &&
			Arrays.equals(this.containerType, that.containerType) &&
			Arrays.equals(this.containerName, that.containerName);
	}

	@Override
	public int hashCode() {
		int result = java.util.Objects.hashCode(this.entityType);
		result = 31 * result + java.util.Objects.hashCode(this.entityPrimaryKey);
		result = 31 * result + Arrays.hashCode(this.operation);
		result = 31 * result + Arrays.hashCode(this.containerType);
		result = 31 * result + Arrays.hashCode(this.containerName);
		return result;
	}

	@Nonnull
	@Override
	public String toString() {
		return "DataSite{" +
			"entityType='" + this.entityType + '\'' +
			", entityPrimaryKey=" + this.entityPrimaryKey +
			", operation=" + Arrays.toString(this.operation) +
			", containerType=" + Arrays.toString(this.containerType) +
			", containerName=" + Arrays.toString(this.containerName) +
			'}';
	}

}
