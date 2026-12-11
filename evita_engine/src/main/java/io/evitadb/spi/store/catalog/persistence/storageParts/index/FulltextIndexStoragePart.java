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

package io.evitadb.spi.store.catalog.persistence.storageParts.index;

import io.evitadb.api.requestResponse.schema.FulltextFieldKind;
import io.evitadb.index.fulltext.FulltextFieldKey;
import io.evitadb.index.fulltext.ReferenceFulltextValueIndex.ValueManifest;
import io.evitadb.spi.store.catalog.persistence.storageParts.KeyCompressor;
import io.evitadb.spi.store.catalog.persistence.storageParts.StoragePart;
import io.evitadb.utils.Assert;
import io.evitadb.utils.NumberUtils;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

import java.io.Serial;
import java.util.Locale;
import java.util.Map;

/**
 * The root record of one fulltext index - the index of one locale partition of an entity index. It carries no terms
 * and no lengths itself; it says how to read the pages that do, and with which configuration they were written:
 *
 * - the **field registry** in field-id order - the id of a field is its position, and it is the key prefix of every
 *   term the field owns, so the order is part of the format - with each field's identity, the analyzer name and the
 *   identities of the index chain and its words phase it was built with, its length pivot, its text expression,
 *   whether it was retired, the blocks of its length table that have a page and, for a reference attribute, the
 *   manifest of its value dictionary pages;
 * - the **dictionary page list** - the sequences of the dictionary's leaf pages in key order, which a load assembles
 *   into the tree leaf by leaf - and the high-water of the dictionary's page-sequence allocator, so a sequence is never
 *   handed out twice across a restart;
 * - the **surface dictionary page list**, its allocator high-water and the fingerprint-to-short-id table that
 *   gives every surface key its word-phase prefix. Surface pages hold reference counts, without postings.
 *
 * The pages are {@link FulltextDictionaryLeafPagePart}s and {@link FulltextSurfaceFormLeafPagePart}s, and the length
 * blocks have pages of their own; all are keyed by a {@link FulltextLeafStreamKey} of this index. The value dictionary
 * pages of a reference attribute are {@link FulltextReferenceValueLeafPagePart}s, keyed by a
 * {@link FulltextReferenceValueStreamKey} of their field and child.
 *
 * Loading restores the recorded analysis identities without compiling a chain; queries skip generations that no
 * longer agree with their schema.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
@ToString(of = {"entityIndexPrimaryKey", "locale"})
public class FulltextIndexStoragePart implements StoragePart {
	/** Identity of this storage-part format. */
	@Serial private static final long serialVersionUID = 7623501083909622147L;

	/**
	 * Primary key of the owning entity index.
	 */
	@Getter private final int entityIndexPrimaryKey;
	/**
	 * The locale of the partition the index serves.
	 */
	@Getter @Nonnull private final Locale locale;
	/**
	 * The registered fields, the i-th having field id `i`, retired ones included.
	 */
	@Getter @Nonnull private final FieldEntry[] fields;
	/**
	 * The highest page sequence the dictionary ever allocated - the allocator's state, not the highest listed sequence,
	 * which it exceeds once the page holding the highest one is freed.
	 */
	@Getter private final int dictionaryHighWaterPageSequence;
	/**
	 * Sequences of the dictionary's leaf pages in ascending key order. Never empty: an empty dictionary is the single
	 * empty page of its root leaf.
	 */
	@Getter @Nonnull private final int[] dictionaryPageSequences;
	/**
	 * Word-phase fingerprints and the short ids that prefix their surface dictionary keys - every phase a field not
	 * retired or a surface key still uses, so a retired field's phase stays while its keys do.
	 */
	@Getter @Nonnull private final Map<Long, Integer> wordPhaseIds;
	/** High-water of the surface page sequence allocator. */
	@Getter private final int surfaceFormHighWaterPageSequence;
	/** Surface leaves in ascending key order. */
	@Getter @Nonnull private final int[] surfaceFormPageSequences;
	/**
	 * The storage-part primary key `pack(entityIndexPrimaryKey, id of the FulltextIndexKey)`; `null` until assigned.
	 */
	@Nullable @Getter @Setter private Long storagePartPK;

	/**
	 * One registered field.
	 *
	 * A retired field is persisted with everything it held, because its postings are still in the dictionary pages
	 * under its id: dropping its entry would shift the ids of every later field off their key prefixes.
	 *
	 * @param key            the field's identity
	 * @param analyzerName   the analyzer recorded for the field generation
	 * @param indexFingerprint the identity of its index chain, compared with the fingerprint of the chain the schema
	 *                       declares now to tell whether the field is current
	 * @param wordPhaseId    the identity of its index words phase
	 * @param lengthPivot    the field's length pivot, which every impact of the field was computed with
	 * @param textExpression the EvitaEL expression the field's text was selected with from the stored values, `null`
	 *                       when the values are the text themselves - kept until the field is rebuilt (#409)
	 * @param retired        whether the field was retired - its key resolves to no field, or to a later one
	 * @param lengthBlocks   the high 16 bits of the primary keys of every block of the field's length table that has
	 *                       a page, strictly ascending; each names the page of sequence
	 *                       {@link FulltextFieldLengthBlockPart#pageSequenceOf(int, int) pageSequenceOf(fieldId,
	 *                       blockKey)} in the {@link FulltextLeafStreamKey.StreamKind#FIELD_LENGTHS} stream of the
	 *                       index, which is how the reload finds it
	 * @param referenceValues the manifest of the value dictionary pages of a reference attribute, `null` for every
	 *                       other field kind
	 */
	public record FieldEntry(
		@Nonnull FulltextFieldKey key,
		@Nonnull String analyzerName,
		long indexFingerprint,
		long wordPhaseId,
		double lengthPivot,
		@Nullable String textExpression,
		boolean retired,
		@Nonnull int[] lengthBlocks,
		@Nullable ValueManifest referenceValues
	) {

		/**
		 * Verifies that only a reference attribute carries a value dictionary manifest, and that the block list is a
		 * strictly ascending list of 16-bit block keys.
		 *
		 * @param key the field identity
		 * @param analyzerName the analyzer name recorded at registration
		 * @param indexFingerprint the identity of the chain building its postings
		 * @param wordPhaseId the identity of its index words phase
		 * @param lengthPivot the pivot used for impact normalization
		 * @param textExpression the extraction expression, or null for text values
		 * @param retired whether the generation stopped accepting writes
		 * @param lengthBlocks the persisted length block keys in strictly ascending order
		 * @param referenceValues dictionary metadata for reference fields, null otherwise
		 */
		public FieldEntry {
			Assert.isPremiseValid((key.kind() == FulltextFieldKind.REFERENCE_ATTRIBUTE) ==
				(referenceValues != null), "Reference dictionary metadata must match the field kind!");
			for (int i = 0; i < lengthBlocks.length; i++) {
				final int block = lengthBlocks[i];
				final int previous = i == 0 ? -1 : lengthBlocks[i - 1];
				Assert.isPremiseValid(
					block > previous && block <= FulltextFieldLengthBlockPart.MAX_BLOCK_KEY,
					() -> "The length blocks of fulltext field " + key + " must be strictly ascending 16-bit " +
						"block keys, but " + block + " follows " + previous + "!"
				);
			}
		}

	}

	/**
	 * Creates the root record.
	 *
	 * @param entityIndexPrimaryKey            primary key of the owning entity index
	 * @param locale                           the locale of the partition the index serves
	 * @param fields                           the registered fields in field-id order
	 * @param dictionaryHighWaterPageSequence  the highest page sequence the dictionary ever allocated
	 * @param dictionaryPageSequences          the dictionary's page sequences in key order, at least one
	 * @param wordPhaseIds                     the word-phase fingerprint to short surface-key prefix table
	 * @param surfaceFormHighWaterPageSequence the highest page sequence the surface dictionary ever allocated
	 * @param surfaceFormPageSequences         the surface dictionary's page sequences in key order, at least one
	 * @param storagePartPK                    the precomputed primary key, or `null` to have it computed
	 */
	public FulltextIndexStoragePart(
		int entityIndexPrimaryKey,
		@Nonnull Locale locale,
		@Nonnull FieldEntry[] fields,
		int dictionaryHighWaterPageSequence,
		@Nonnull int[] dictionaryPageSequences,
		@Nonnull Map<Long, Integer> wordPhaseIds,
		int surfaceFormHighWaterPageSequence,
		@Nonnull int[] surfaceFormPageSequences,
		@Nullable Long storagePartPK
	) {
		Assert.isPremiseValid(
			dictionaryPageSequences.length > 0,
			"A fulltext dictionary is persisted as at least one page!"
		);
		this.entityIndexPrimaryKey = entityIndexPrimaryKey;
		this.locale = locale;
		this.fields = fields;
		this.dictionaryHighWaterPageSequence = dictionaryHighWaterPageSequence;
		this.dictionaryPageSequences = dictionaryPageSequences;
		Assert.isPremiseValid(surfaceFormPageSequences.length > 0, "A surface dictionary has at least one page!");
		this.wordPhaseIds = Map.copyOf(wordPhaseIds);
		this.surfaceFormHighWaterPageSequence = surfaceFormHighWaterPageSequence;
		this.surfaceFormPageSequences = surfaceFormPageSequences;
		this.storagePartPK = storagePartPK;
	}

	/**
	 * Computes the primary key of the root record of the fulltext index of the passed locale in the passed entity
	 * index.
	 *
	 * @param entityIndexPrimaryKey primary key of the owning entity index
	 * @param locale                the locale of the partition the index serves
	 * @param keyCompressor         the compressor the locale key is registered in
	 * @return the 64-bit storage-part primary key
	 */
	public static long computeUniquePartId(
		int entityIndexPrimaryKey,
		@Nonnull Locale locale,
		@Nonnull KeyCompressor keyCompressor
	) {
		return NumberUtils.pack(entityIndexPrimaryKey, keyCompressor.getId(new FulltextIndexKey(locale)));
	}

	@Override
	public long computeUniquePartIdAndSet(@Nonnull KeyCompressor keyCompressor) {
		final long computedUniquePartId = StoragePart.verifyUniquePartId(
			computeUniquePartId(this.entityIndexPrimaryKey, this.locale, keyCompressor),
			this.storagePartPK
		);
		this.storagePartPK = computedUniquePartId;
		return computedUniquePartId;
	}

}
