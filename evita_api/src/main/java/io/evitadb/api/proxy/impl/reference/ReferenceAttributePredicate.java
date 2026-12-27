/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2024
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

package io.evitadb.api.proxy.impl.reference;

import io.evitadb.api.proxy.impl.SealedEntityReferenceProxyState;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.ReferenceEditor;
import io.evitadb.dataType.EvitaDataTypes;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.utils.Assert;
import io.evitadb.utils.Functions;
import one.edee.oss.proxycian.trait.ProxyStateAccessor;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * An `@AttributeRef` argument selects matching links and supplies the same value when an editor creates a link.
 * A read method may also accept an array of alternatives.
 *
 * @param method contract method used in diagnostics
 * @param index argument position
 * @param name reference attribute
 * @param type declared argument type
 * @param previous earlier attribute conditions in declaration order
 */
public record ReferenceAttributePredicate(
	@Nonnull Method method, int index, @Nonnull String name, @Nonnull Class<?> type,
	@Nullable ReferenceAttributePredicate previous
) {
	/**
	 * Validates the argument before caching the handler.
	 *
	 * @param method contract method
	 * @param index argument position
	 * @param name reference attribute
	 * @param type declared argument type
	 * @param allowAlternatives whether the method accepts an array of alternatives
	 * @param previous earlier conditions, null for the first argument
	 * @return the combined attribute filter
	 */
	@Nonnull
	public static ReferenceAttributePredicate append(
		@Nonnull Method method, int index, @Nonnull String name, @Nonnull Class<?> type,
		boolean allowAlternatives, @Nullable ReferenceAttributePredicate previous
	) {
		if (!type.isEnum() && !EvitaDataTypes.isSupportedType(type) &&
			!(allowAlternatives && EvitaDataTypes.isSupportedTypeOrItsArray(type))) {
			throw new EvitaInvalidUsageException(
				"Unsupported reference attribute type `" + type.getTypeName() + "` in " + method
			);
		}
		return new ReferenceAttributePredicate(method, index, name, type, previous);
	}

	/**
	 * @param predicate optional caller-supplied predicate
	 * @param attributes attribute conditions, null when absent
	 * @param args current invocation arguments
	 * @return a predicate evaluating attribute conditions before the caller's predicate
	 */
	@Nonnull
	public static Predicate<Object> combinePredicates(
		@Nullable Predicate<Object> predicate, @Nullable ReferenceAttributePredicate attributes, @Nonnull Object[] args
	) {
		if (attributes == null) {
			return predicate == null ? Functions.alwaysTrue() : predicate;
		}
		for (ReferenceAttributePredicate attribute = attributes; attribute != null; attribute = attribute.previous) {
			attribute.validateArgument(args);
		}
		return ref -> attributes.matches(args, ref) && (predicate == null || predicate.test(ref));
	}

	/**
	 * @param args current invocation arguments
	 * @param reference reference or custom contract proxy
	 * @return whether the reference satisfies every condition
	 */
	private boolean matches(@Nonnull Object[] args, @Nonnull Object reference) {
		if (this.previous != null && !this.previous.matches(args, reference)) {
			return false;
		}
		final ReferenceContract link;
		if (reference instanceof ProxyStateAccessor accessor &&
			accessor.getProxyState() instanceof SealedEntityReferenceProxyState state) {
			link = state.getReference();
		} else if (reference instanceof ReferenceContract contract) {
			link = contract;
		} else {
			throw unsupportedReference();
		}
		final Serializable stored = link.getAttribute(this.name);
		if (!this.type.isArray()) {
			return Objects.equals(value(args), stored);
		}
		final Object alternatives = args[this.index];
		if (alternatives instanceof Object[] values) {
			return Arrays.asList(values).contains(stored);
		}
		final int length = Array.getLength(alternatives);
		for (int i = 0; i < length; i++) {
			if (Objects.equals(stored, Array.get(alternatives, i))) {
				return true;
			}
		}
		return false;
	}

	/**
	 * @param args current invocation arguments
	 * @param created newly created reference editor or its proxy
	 */
	public void onCreate(@Nonnull Object[] args, @Nonnull Object created) {
		validateArgument(args);
		if (this.previous != null) {
			this.previous.onCreate(args, created);
		}
		final ReferenceEditor<?> editor;
		if (created instanceof ProxyStateAccessor accessor &&
			accessor.getProxyState() instanceof SealedEntityReferenceProxyState state) {
			editor = state.getReferenceBuilder();
		} else if (created instanceof ReferenceEditor<?> direct) {
			editor = direct;
		} else {
			throw unsupportedReference();
		}
		editor.setAttribute(this.name, value(args));
	}

	/**
	 * Rejects null selectors whose enum name or array elements are required.
	 *
	 * @param args current invocation arguments
	 */
	private void validateArgument(@Nonnull Object[] args) {
		if (this.type.isEnum() || this.type.isArray()) {
			Assert.notNull(
				args[this.index],
				() -> "Reference attribute selector `" + this.name + "` must not be null in " + this.method
			);
		}
	}

	/**
	 * @param args current invocation arguments
	 * @return the stored representation, including enum names
	 */
	@Nullable
	private Serializable value(@Nonnull Object[] args) {
		return this.type.isEnum() ? ((Enum<?>) args[this.index]).name() : (Serializable) args[this.index];
	}

	/** @return error identifying the method that supplied an incompatible reference */
	@Nonnull
	private EvitaInvalidUsageException unsupportedReference() {
		return new EvitaInvalidUsageException("Expected a reference or its proxy in " + this.method);
	}
}
