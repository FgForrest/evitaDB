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

package io.evitadb.api.requestResponse.schema.internal;

import io.evitadb.api.requestResponse.schema.ReferenceSchemaContract;
import io.evitadb.api.requestResponse.schema.ReflectedReferenceSchemaContract;

import javax.annotation.Nonnull;

/**
 * Cardinality rules shared by reference validation and transaction conflict detection.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
public final class ReferenceCardinality {

	/** Prevents instantiation of the shared predicate. */
	private ReferenceCardinality() {
	}

	/**
	 * Tests whether the schema limits the total number of rows for the reference name.
	 * An inherited upper limit describes the original direction.
	 *
	 * @param referenceSchema the reference being checked
	 * @return whether the upper limit applies to this reference
	 */
	public static boolean hasReferenceUpperLimit(@Nonnull ReferenceSchemaContract referenceSchema) {
		// Inherited reflections can be inspected before their source schema is bound.
		return !(referenceSchema instanceof ReflectedReferenceSchemaContract reflected &&
			reflected.isCardinalityInherited()) && referenceSchema.getCardinality().getMax() != Integer.MAX_VALUE;
	}
}
