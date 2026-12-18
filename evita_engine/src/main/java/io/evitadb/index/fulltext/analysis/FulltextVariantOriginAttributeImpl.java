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

import org.apache.lucene.util.AttributeImpl;
import org.apache.lucene.util.AttributeReflector;

import javax.annotation.Nonnull;

/** Owns the mutable character buffers of a live token or saved Lucene state. */
final class FulltextVariantOriginAttributeImpl extends AttributeImpl implements FulltextVariantOriginAttribute {
	/** Whether the chain captures immediately before stemming. */
	private final boolean stems;
	/** Whether the current token reached the boundary. */
	private boolean captured;
	/** Whether a built-in synonym emitted the current token. */
	private boolean synonym;
	/** Current capture characters. */
	@Nonnull private StringBuilder preStem = new StringBuilder(16);
	/** Current spelling characters. */
	@Nonnull private StringBuilder synonymSpelling = new StringBuilder(16);

	/**
	 * Creates the attribute for a diagnostic query chain.
	 * @param stems whether the chain captures immediately before stemming
	 */
	FulltextVariantOriginAttributeImpl(boolean stems) {
		this.stems = stems;
	}

	/** {@inheritDoc} */
	@Override
	public boolean stems() {
		return this.stems;
	}

	/** {@inheritDoc} */
	@Override
	public void capture(@Nonnull CharSequence characters) {
		this.preStem.setLength(0);
		this.preStem.append(characters);
		this.captured = true;
	}

	/** {@inheritDoc} */
	@Override
	public boolean captured() {
		return this.captured;
	}

	/** {@inheritDoc} */
	@Nonnull
	@Override
	public CharSequence preStem() {
		return this.preStem;
	}

	/** {@inheritDoc} */
	@Override
	public void markSynonym(@Nonnull CharSequence spelling) {
		this.preStem.setLength(0);
		this.captured = false;
		this.synonymSpelling.setLength(0);
		this.synonymSpelling.append(spelling);
		this.synonym = true;
	}

	/** {@inheritDoc} */
	@Override
	public boolean synonym() {
		return this.synonym;
	}

	/** {@inheritDoc} */
	@Nonnull
	@Override
	public CharSequence synonymSpelling() {
		return this.synonymSpelling;
	}

	/** Clears token state while retaining the chain's stemming flag. */
	@Override
	public void clear() {
		this.captured = false;
		this.synonym = false;
		this.preStem.setLength(0);
		this.synonymSpelling.setLength(0);
	}

	/**
	 * Copies token state to another instance of this attribute from the same chain.
	 * @param target the independent destination attribute
	 */
	@Override
	public void copyTo(@Nonnull AttributeImpl target) {
		final FulltextVariantOriginAttributeImpl destination = (FulltextVariantOriginAttributeImpl) target;
		destination.captured = this.captured;
		destination.synonym = this.synonym;
		destination.preStem.setLength(0);
		destination.preStem.append(this.preStem);
		destination.synonymSpelling.setLength(0);
		destination.synonymSpelling.append(this.synonymSpelling);
	}

	/**
	 * Copies both buffers so subsequent emissions cannot change the saved state.
	 * @return an independent copy of this attribute
	 */
	@Nonnull
	@Override
	public FulltextVariantOriginAttributeImpl clone() {
		final FulltextVariantOriginAttributeImpl copy = (FulltextVariantOriginAttributeImpl) super.clone();
		copy.preStem = new StringBuilder(this.preStem);
		copy.synonymSpelling = new StringBuilder(this.synonymSpelling);
		return copy;
	}

	/**
	 * Reports chain metadata and current token state.
	 * @param reflector receiver of attribute fields
	 */
	@Override
	public void reflectWith(@Nonnull AttributeReflector reflector) {
		reflector.reflect(FulltextVariantOriginAttribute.class, "stems", this.stems);
		reflector.reflect(FulltextVariantOriginAttribute.class, "captured", this.captured);
		reflector.reflect(FulltextVariantOriginAttribute.class, "preStem", this.preStem.toString());
		reflector.reflect(FulltextVariantOriginAttribute.class, "synonym", this.synonym);
		reflector.reflect(FulltextVariantOriginAttribute.class, "synonymSpelling", this.synonymSpelling.toString());
	}
}
