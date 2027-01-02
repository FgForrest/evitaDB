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

package io.evitadb.api.proxy.impl.entityBuilder;

import io.evitadb.api.proxy.impl.SealedEntityProxyState;
import io.evitadb.api.requestResponse.data.annotation.AccompanyingPrice;
import io.evitadb.api.requestResponse.data.annotation.AssociatedData;
import io.evitadb.api.requestResponse.data.annotation.AssociatedDataRef;
import io.evitadb.api.requestResponse.data.annotation.Attribute;
import io.evitadb.api.requestResponse.data.annotation.AttributeRef;
import io.evitadb.api.requestResponse.data.annotation.ParentEntity;
import io.evitadb.api.requestResponse.data.annotation.Price;
import io.evitadb.api.requestResponse.data.annotation.PriceForSale;
import io.evitadb.api.requestResponse.data.annotation.PriceForSaleRef;
import io.evitadb.api.requestResponse.data.annotation.PrimaryKey;
import io.evitadb.api.requestResponse.data.annotation.PrimaryKeyRef;
import io.evitadb.api.requestResponse.data.annotation.Reference;
import io.evitadb.api.requestResponse.data.annotation.ReferenceRef;
import io.evitadb.api.requestResponse.data.annotation.ReflectedReference;
import io.evitadb.utils.Assert;
import io.evitadb.utils.ReflectionLookup;
import one.edee.oss.proxycian.DirectMethodClassification;

import javax.annotation.Nullable;
import java.lang.annotation.Annotation;
import java.util.List;

import static io.evitadb.dataType.EvitaDataTypes.toWrappedForm;

/**
 * Implements setters for the primary key of a custom entity editor.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2026
 */
public class SetPrimaryKeyMethodClassifier extends DirectMethodClassification<Object, SealedEntityProxyState> {
	/** Stateless classifier shared by all entity editors. */
	public static final SetPrimaryKeyMethodClassifier INSTANCE = new SetPrimaryKeyMethodClassifier();

	private static final List<Class<? extends Annotation>> OTHER_MAPPINGS = List.of(
		Attribute.class, AttributeRef.class, Reference.class, ReferenceRef.class, ReflectedReference.class,
		AssociatedData.class, AssociatedDataRef.class, Price.class, PriceForSale.class, PriceForSaleRef.class,
		AccompanyingPrice.class, ParentEntity.class
	);

	/** Classifies annotated methods that accept an integer or long primary key. */
	public SetPrimaryKeyMethodClassifier() {
		super("setPrimaryKey", (method, state) -> {
			final boolean fluent = method.getReturnType() == state.getProxyClass();
			if (method.isDefault() || method.getParameterCount() != 1 ||
				(!fluent && method.getReturnType() != void.class)) {
				return null;
			}
			final Class<?> type = toWrappedForm(method.getParameterTypes()[0]);
			if (type != Integer.class && type != Long.class) {
				return null;
			}
			final ReflectionLookup lookup = state.getReflectionLookup();
			final boolean explicitKey = lookup.getAnnotationInstance(method, PrimaryKey.class) != null ||
				lookup.getAnnotationInstance(method, PrimaryKeyRef.class) != null;
			if (!explicitKey) {
				for (final Class<? extends Annotation> mapping : OTHER_MAPPINGS) {
					if (lookup.getAnnotationInstance(method, mapping) != null) {
						return null;
					}
				}
				if (lookup.getAnnotationInstanceForProperty(method, PrimaryKey.class) == null &&
					lookup.getAnnotationInstanceForProperty(method, PrimaryKeyRef.class) == null) {
					return null;
				}
			}
			return (proxy, invokedMethod, args, currentState, invokeSuper) -> {
				currentState.setPrimaryKey(requirePrimaryKey((Number) args[0]));
				return fluent ? proxy : null;
			};
		});
	}

	/**
	 * Validates that a primary key fits the stored representation.
	 *
	 * @param value supplied key
	 * @return the integer key
	 */
	private static int requirePrimaryKey(@Nullable Number value) {
		Assert.isTrue(value != null, "Primary key must be provided!");
		final long key = value.longValue();
		Assert.isTrue(key >= Integer.MIN_VALUE && key <= Integer.MAX_VALUE, "Primary key must fit in an int!");
		return (int) key;
	}
}
