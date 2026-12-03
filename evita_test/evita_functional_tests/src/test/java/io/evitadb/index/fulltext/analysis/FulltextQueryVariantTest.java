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

package io.evitadb.index.fulltext.analysis;

import io.evitadb.api.requestResponse.extraResult.FulltextVariantOrigin;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Exercises the labelled query variant as a value independent of the list it was built from. */
@Tag(ENGINE)
@Tag(FULLTEXT)
@DisplayName("Labelled query variant")
class FulltextQueryVariantTest {
	/** Later changes to the caller's list do not reach the variant, and its own list stays read-only. */
	@Test
	@DisplayName("Keeps a read-only copy of the synonym spellings it was built with")
	void shouldCopySynonymSpellingsWhenRecordIsBuilt() {
		final List<String> spellings = new ArrayList<>(List.of("coats"));
		final FulltextQueryVariant variant =
			new FulltextQueryVariant("coat", FulltextVariantOrigin.SYNONYM, null, spellings);

		spellings.add("jackets");

		assertEquals(List.of("coats"), variant.synonymSpellings());
		assertThrows(UnsupportedOperationException.class, () -> variant.synonymSpellings().add("parka"));
	}
}
