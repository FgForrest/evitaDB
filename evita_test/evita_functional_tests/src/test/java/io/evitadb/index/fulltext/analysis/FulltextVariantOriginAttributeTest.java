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

import org.apache.lucene.util.AttributeSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static io.evitadb.test.TestTags.ENGINE;
import static io.evitadb.test.TestTags.FULLTEXT;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises diagnostic token state under Lucene's attribute lifecycle. */
@Tag(ENGINE)
@Tag(FULLTEXT)
@DisplayName("Variant origin attribute state")
class FulltextVariantOriginAttributeTest {
	/** Covers state restoration, buffer ownership and replacement of longer text. */
	@Nested
	@DisplayName("Saved token state")
	class SavedTokenState {
		/** A saved synonym retains both its spelling and its later capture when restored. */
		@Test
		@DisplayName("Restores capture and synonym state after clear and overwrite")
		void shouldRestoreBothCapturesWhenStateWasClearedAndOverwritten() {
			final AttributeSource source = new AttributeSource();
			source.addAttributeImpl(new FulltextVariantOriginAttributeImpl(true));
			final FulltextVariantOriginAttribute origin = source.getAttribute(FulltextVariantOriginAttribute.class);
			origin.markSynonym("cóats");
			origin.capture("coats");
			final AttributeSource.State state = source.captureState();

			source.clearAttributes();
			assertTrue(origin.stems());
			assertFalse(origin.captured());
			assertFalse(origin.synonym());
			assertTrue(origin.preStem().isEmpty());
			assertTrue(origin.synonymSpelling().isEmpty());
			origin.markSynonym("jackets");
			origin.capture("jackets");
			source.restoreState(state);

			assertTrue(origin.captured());
			assertTrue(origin.synonym());
			assertEquals("coats", origin.preStem().toString());
			assertEquals("cóats", origin.synonymSpelling().toString());
			assertEquals(
				"stems=true,captured=true,preStem=coats,synonym=true,synonymSpelling=cóats",
				source.reflectAsString(false)
			);
		}

		/**
		 * Overwriting either buffer after a clone or copy leaves the other attributes unchanged, and a copy keeps the
		 * stemming flag of the chain it belongs to.
		 */
		@Test
		@DisplayName("Owns both buffers after cloning and copying")
		void shouldKeepBuffersIndependentWhenClonedOrCopied() {
			final FulltextVariantOriginAttributeImpl origin = new FulltextVariantOriginAttributeImpl(false);
			origin.markSynonym("coats");
			origin.capture("coats");
			final FulltextVariantOriginAttributeImpl clone = origin.clone();
			final FulltextVariantOriginAttributeImpl copy = new FulltextVariantOriginAttributeImpl(true);
			origin.copyTo(copy);

			origin.markSynonym("jackets");
			assertFalse(origin.captured());
			assertTrue(origin.preStem().isEmpty());
			copy.capture("parka");

			assertFalse(clone.stems());
			assertTrue(copy.stems());
			assertEquals("coats", clone.preStem().toString());
			assertEquals("coats", clone.synonymSpelling().toString());
			assertEquals("coats", copy.synonymSpelling().toString());
			assertEquals("jackets", origin.synonymSpelling().toString());
		}

		/** Shorter text written through either setter replaces its longer predecessor instead of overlaying it. */
		@Test
		@DisplayName("Keeps only the new characters when shorter text replaces longer text")
		void shouldKeepOnlyNewCharactersWhenShorterTextReplacesLonger() {
			final FulltextVariantOriginAttributeImpl origin = new FulltextVariantOriginAttributeImpl(true);
			origin.markSynonym("jackets");
			origin.markSynonym("coat");
			origin.capture("jackets");
			origin.capture("coat");

			assertEquals("coat", origin.synonymSpelling().toString());
			assertEquals("coat", origin.preStem().toString());
		}
	}
}
