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

package io.evitadb.api.requestResponse.data.structure.predicate;

import io.evitadb.annotation.Internal;
import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.exception.ContextMissingException;
import io.evitadb.api.query.require.ManagedReferencesBehaviour;
import io.evitadb.api.requestResponse.EvitaRequest;
import io.evitadb.api.requestResponse.EvitaRequest.AttributeRequest;
import io.evitadb.api.requestResponse.EvitaRequest.ReferenceContentKey;
import io.evitadb.api.requestResponse.EvitaRequest.RequirementContext;
import io.evitadb.api.requestResponse.chunk.NoTransformer;
import io.evitadb.api.requestResponse.data.EntityContract;
import io.evitadb.api.requestResponse.data.ReferenceContract;
import io.evitadb.api.requestResponse.data.structure.SerializablePredicate;
import io.evitadb.api.requestResponse.schema.EntitySchemaContract;
import io.evitadb.utils.Assert;
import io.evitadb.utils.CollectionUtils;
import lombok.Getter;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serial;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import static java.util.Optional.ofNullable;

/**
 * Serializable predicate that filters entity references based on query requirements.
 *
 * This predicate controls which references (relationships to other entities) are visible to clients by filtering
 * based on reference names and their associated attribute requirements specified in the query. Each reference can
 * have its own specific attribute filtering rules, allowing fine-grained control over what reference data is
 * exposed.
 *
 * The predicate supports:
 * - Reference name-based filtering (specific references or all references)
 * - Per-reference attribute requirements (managed via `AttributeRequest` objects)
 * - Default attribute requirements for references without explicit attribute rules
 * - Locale filtering for reference attributes (inherited from entity-level locale requirements)
 *
 * Reference filtering is hierarchical: first references are filtered by name, then attributes within each
 * reference are filtered by name and locale. The predicate creates {@link ReferenceAttributeValueSerializablePredicate}
 * instances for individual references to handle attribute-level filtering.
 *
 * **Thread-safety**: This class is immutable and thread-safe.
 *
 * **Underlying predicate pattern**: Supports an optional underlying predicate that represents the original entity's
 * complete reference scope. This pattern is used when creating limited views from fully-fetched entities.
 *
 * **Empty map semantics**: An empty `referenceSet` map does **not** mean "all references are allowed", and a
 * non-empty one does not mean the opposite. A present `defaultAttributeRequest` says the query also carried a
 * catch-all `referenceContent` requirement, and the fetcher loads every reference the specific entries do not name
 * from that requirement. Such a reference is therefore visible too, and it is the default request - not an empty
 * one - that shapes its attributes; the specific entries only override the baseline for the references they name.
 * A **named** requirement, meanwhile, narrows the entity without reaching `referenceSet` at all. The rule is
 * therefore stated once and nowhere else - by {@link #visibleReferenceNames}, which every name question is
 * answered from, one reference at a time or a whole schema at once.
 *
 * @author Jan Novotný (novotny@fg.cz), FG Forrest a.s. (c) 2021
 */
public class ReferenceContractSerializablePredicate implements SerializablePredicate<ReferenceContract> {
	public static final ReferenceContractSerializablePredicate DEFAULT_INSTANCE = new ReferenceContractSerializablePredicate();
	@Serial private static final long serialVersionUID = -3182607338600238414L;

	/**
	 * Map of reference names to their associated attribute requirements. Each entry specifies which attributes
	 * should be fetched for a particular reference type. An empty map means all references are allowed when
	 * `requiresEntityReferences` is true; otherwise specific references are filtered by name.
	 */
	@Nonnull @Getter private final Map<String, AttributeRequest> referenceSet;
	/**
	 * Default attribute requirements applied to references that don't have explicit attribute requirements in
	 * `referenceSet`. This allows setting a baseline attribute policy for all references while allowing specific
	 * overrides per reference type. May be null if no default is specified.
	 */
	@Nullable @Getter private final AttributeRequest defaultAttributeRequest;
	/**
	 * Reference names requested through **named** reference content, i.e. `referenceContent(<instanceName>,
	 * '<referenceName>', ...)`, which every externally issued query produces - a GraphQL field alias or a REST
	 * projection name becomes the instance name.
	 *
	 * These never reach {@link #referenceSet}: {@link EvitaRequest#getReferenceEntityFetch()} routes named
	 * requirements into a separate map keyed by instance name, because attribute requirements of a named reference
	 * are resolved per instance rather than per reference name. That makes `referenceSet` empty for such a query and
	 * {@link #test(ReferenceContract)} consequently let everything through - correct for visibility, but useless as
	 * a description of what the query actually asked for. This set restores that description so the storage layer can
	 * decode only the references some requirement names (see {@link #getVisibleReferenceNames()}).
	 */
	@Nonnull private final Set<String> namedReferenceNames;
	/**
	 * Indicates whether any references were requested with the entity. When false, all reference access will fail.
	 * When true, references are accessible subject to name and attribute filtering.
	 */
	@Getter private final boolean requiresEntityReferences;
	/**
	 * Implicitly derived locale determined from query context or defaults. Passed to reference attribute predicates
	 * for filtering localized reference attributes. May be null if no implicit locale was derived.
	 */
	@Nullable @Getter private final Locale implicitLocale;
	/**
	 * Set of explicitly requested locales from the query. Passed to reference attribute predicates for filtering
	 * localized reference attributes. An empty set means all locales are allowed; null means no locales were
	 * requested.
	 */
	@Nullable private final Set<Locale> locales;
	/**
	 * Optional underlying predicate representing the complete entity's reference scope. Used when creating
	 * limited views from fully-fetched entities via
	 * {@link io.evitadb.api.EntityCollectionContract#limitEntity(EntityContract, EvitaRequest, EvitaSessionContract)}.
	 * Must not be nested (only one level allowed).
	 */
	@Nullable @Getter private final ReferenceContractSerializablePredicate underlyingPredicate;
	/**
	 * The reference names this predicate lets through, NULL when it lets **all** of them through. Computed once in
	 * the constructor because it is consulted per reference on the entity composition path and the union of
	 * {@link #referenceSet} and {@link #namedReferenceNames} would otherwise be rebuilt on every single call.
	 *
	 * This is the single source of truth of *what this predicate is about*. Every question about names is answered
	 * from it - the storage layer decodes only these names through {@link #getVisibleReferenceNames()}, the entity
	 * indexes exactly these names through {@link #getRequestedReferenceNames(EntitySchemaContract)}, and the
	 * visibility methods hide everything else through {@link #isReferenceCovered(String)}. Keeping all three on one
	 * field is what stops them from drifting apart: a name the entity indexes but the predicate hides is answered
	 * with a {@link ContextMissingException} for a reference the entity was asked for and does hold.
	 */
	@Nullable private final Set<String> visibleReferenceNames;
	/**
	 * Lazily derived from {@link #visibleReferenceNames} and then kept, so that every read performed under this
	 * predicate binds the very same instance - see {@link #getDecodeCoverage()} for why identity matters here.
	 * Transient because it is a derivable cache, not state: a deserialized predicate rebuilds it on first ask.
	 */
	@Nullable private transient ReferenceDecodeCoverage memoizedDecodeCoverage;
	/**
	 * Referenced entity primary keys each visible reference name is bound to, empty when none is bound.
	 *
	 * Populated only from an {@link EvitaRequest}: a name lands here when **every** requirement asking for it names
	 * an exact key set in its filter's conjunctive root, which is precisely when the references outside that set
	 * cannot appear in the answer anyway. See {@link EvitaRequest#getReferenceKeyNarrowing()}.
	 */
	@Nonnull private final Map<String, int[]> referenceKeyNarrowing;
	/** Explicit row restrictions by name, with the empty name denoting the catch-all requirement. */
	@Nonnull private final Map<String, RowRestriction> partialReferences;

	/**
	 * Computes {@link #visibleReferenceNames} - the union of the explicitly requested reference names and the names
	 * of the named reference requirements, or NULL when the predicate does not narrow by name at all.
	 *
	 * Reads {@link #requiresEntityReferences}, {@link #defaultAttributeRequest}, {@link #referenceSet} and
	 * {@link #namedReferenceNames} directly - every constructor calls this as its last statement, once those four
	 * fields are already assigned.
	 *
	 * @return the allowed reference names, or NULL when every name is allowed
	 */
	@Nullable
	private Set<String> computeVisibleReferenceNames() {
		if (!this.requiresEntityReferences || this.defaultAttributeRequest != null) {
			// a default `referenceContent()` requirement asks for every reference there is
			return null;
		}
		if (this.namedReferenceNames.isEmpty()) {
			return this.referenceSet.isEmpty() ? null : this.referenceSet.keySet();
		}
		if (this.referenceSet.isEmpty()) {
			return this.namedReferenceNames;
		}
		final Set<String> result = CollectionUtils.createHashSet(
			this.referenceSet.size() + this.namedReferenceNames.size()
		);
		result.addAll(this.referenceSet.keySet());
		result.addAll(this.namedReferenceNames);
		return result;
	}

	/**
	 * Creates a map of reference names to their associated attribute requests based on the entity fetch
	 * requirements specified in the provided `EvitaRequest`.
	 * Only unnamed references are processed; named references are ignored.
	 *
	 * @param evitaRequest the `EvitaRequest` containing details about the reference entity fetch requirements.
	 * @return a map where the keys are reference names and the values are the associated `AttributeRequest` objects.
	 */
	@Nonnull
	private static Map<String, AttributeRequest> getReferenceSet(@Nonnull EvitaRequest evitaRequest) {
		return evitaRequest.getReferenceEntityFetch()
			.entrySet()
			.stream()
			.collect(
				Collectors.toMap(
					Entry::getKey,
					entry -> entry.getValue().attributeRequest()
				)
			);
	}

	/**
	 * Collects the distinct reference names of all **named** reference requirements of the request.
	 *
	 * @param evitaRequest the request to read the named requirements from
	 * @return distinct reference names named requirements point at, empty when there are none
	 */
	@Nonnull
	private static Set<String> getNamedReferenceNames(@Nonnull EvitaRequest evitaRequest) {
		final Map<ReferenceContentKey, RequirementContext> namedFetch = evitaRequest.getNamedReferenceEntityFetch();
		if (namedFetch.isEmpty()) {
			return Collections.emptySet();
		}
		final Set<String> result = CollectionUtils.createHashSet(namedFetch.size());
		for (final ReferenceContentKey key : namedFetch.keySet()) {
			result.add(key.referenceName());
		}
		return result;
	}

	/**
	 * Merges two AttributeRequest objects. If either of the input requests is null,
	 * the method returns the non-null request. If both requests are non-null, the method
	 * combines their attribute sets and consolidates the entity attribute requirements.
	 *
	 * @param existingAttributeRequest the existing AttributeRequest to be merged.
	 * @param newAttributeRequest      the new AttributeRequest to be merged.
	 * @return a merged AttributeRequest that combines the attribute sets and entity attribute requirements
	 * from the provided requests, or null if both inputs are null.
	 */
	@Nullable
	private static AttributeRequest mergeAttributeRequests(
		@Nullable AttributeRequest existingAttributeRequest,
		@Nullable AttributeRequest newAttributeRequest
	) {
		final AttributeRequest mergedAttributeRequest;
		if (existingAttributeRequest == null) {
			mergedAttributeRequest = newAttributeRequest;
		} else if (newAttributeRequest == null) {
			mergedAttributeRequest = existingAttributeRequest;
		} else {
			final AttributeRequest attributeRequest;
			if (existingAttributeRequest.isRequiresEntityAttributes() && existingAttributeRequest.attributeSet()
				.isEmpty()) {
				attributeRequest = existingAttributeRequest;
			} else if (newAttributeRequest.isRequiresEntityAttributes() && newAttributeRequest.attributeSet()
				.isEmpty()) {
				attributeRequest = newAttributeRequest;
			} else {
				attributeRequest = new AttributeRequest(
					CollectionUtils.combine(
						existingAttributeRequest.attributeSet(), newAttributeRequest.attributeSet()),
					existingAttributeRequest.isRequiresEntityAttributes() ||
						newAttributeRequest.isRequiresEntityAttributes()
				);
			}
			mergedAttributeRequest = attributeRequest;
		}
		return mergedAttributeRequest;
	}

	/**
	 * Creates a default predicate with reference access enabled but no specific reference filtering.
	 *
	 * This allows all references to be visible.
	 */
	public ReferenceContractSerializablePredicate() {
		this.requiresEntityReferences = true;
		this.referenceSet = Collections.emptyMap();
		this.namedReferenceNames = Collections.emptySet();
		this.defaultAttributeRequest = null;
		this.implicitLocale = null;
		this.locales = Collections.emptySet();
		this.underlyingPredicate = null;
		this.referenceKeyNarrowing = Collections.emptyMap();
		this.partialReferences = Collections.emptyMap();
		this.visibleReferenceNames = computeVisibleReferenceNames();
	}

	/**
	 * Creates a reference predicate from an Evita request.
	 *
	 * Extracts reference requirements, attribute requirements per reference, default attribute requirements,
	 * and locale requirements from the request. This constructor is typically used when building entity
	 * decorators for query responses.
	 *
	 * @param evitaRequest the request containing reference and attribute requirements
	 */
	public ReferenceContractSerializablePredicate(@Nonnull EvitaRequest evitaRequest) {
		this(evitaRequest, (EntitySchemaContract) null);
	}

	/**
	 * Creates a reference predicate with decode coverage resolved using the owner's schema.
	 *
	 * @param evitaRequest request containing reference and attribute requirements
	 * @param entitySchema owner's schema, or null for a request with no schema context
	 */
	public ReferenceContractSerializablePredicate(
		@Nonnull EvitaRequest evitaRequest,
		@Nullable EntitySchemaContract entitySchema
	) {
		this.requiresEntityReferences = evitaRequest.isRequiresEntityReferences();
		this.referenceSet = getReferenceSet(evitaRequest);
		this.namedReferenceNames = getNamedReferenceNames(evitaRequest);
		this.defaultAttributeRequest = ofNullable(evitaRequest.getDefaultReferenceRequirement())
			.map(RequirementContext::attributeRequest)
			.orElse(null);
		this.implicitLocale = evitaRequest.getImplicitLocale();
		this.locales = evitaRequest.getRequiredLocales();
		this.underlyingPredicate = null;
		this.referenceKeyNarrowing = evitaRequest.getReferenceKeyNarrowing(entitySchema);
		this.partialReferences = collectPartialReferences(evitaRequest, Map.of());
		this.visibleReferenceNames = computeVisibleReferenceNames();
	}

	/**
	 * Creates a reference predicate for a single specific reference with explicit attribute requirements.
	 *
	 * This constructor is used when filtering for a specific reference type with known attribute requirements,
	 * such as when processing reference-specific queries.
	 *
	 * @param evitaRequest the request containing locale and default reference requirements
	 * @param referenceName the specific reference name to filter for
	 * @param requirementContext the attribute requirements for this specific reference
	 */
	public ReferenceContractSerializablePredicate(
		@Nonnull EvitaRequest evitaRequest,
		@Nonnull String referenceName,
		@Nonnull RequirementContext requirementContext
	) {
		this.requiresEntityReferences = true;
		this.referenceSet = Map.of(
			referenceName,
			requirementContext.attributeRequest()
		);
		this.namedReferenceNames = Collections.emptySet();
		this.defaultAttributeRequest = ofNullable(evitaRequest.getDefaultReferenceRequirement())
			.map(RequirementContext::attributeRequest)
			.orElse(null);
		this.implicitLocale = evitaRequest.getImplicitLocale();
		this.locales = evitaRequest.getRequiredLocales();
		this.underlyingPredicate = null;
		this.referenceKeyNarrowing = Collections.emptyMap();
		final RowRestriction restriction = rowRestriction(requirementContext);
		this.partialReferences = restriction == RowRestriction.NONE ? Map.of() : Map.of(referenceName, restriction);
		this.visibleReferenceNames = computeVisibleReferenceNames();
	}

	/**
	 * Creates a simple reference predicate with explicit reference requirement flag.
	 *
	 * Used internally for creating enriched copies via {@link #createRicherCopyWith(EvitaRequest)}.
	 *
	 * @param requiresEntityReferences whether references are required at all
	 */
	public ReferenceContractSerializablePredicate(boolean requiresEntityReferences) {
		this.requiresEntityReferences = requiresEntityReferences;
		this.referenceSet = Collections.emptyMap();
		this.namedReferenceNames = Collections.emptySet();
		this.defaultAttributeRequest = null;
		this.implicitLocale = null;
		this.locales = Collections.emptySet();
		this.underlyingPredicate = null;
		this.referenceKeyNarrowing = Collections.emptyMap();
		this.partialReferences = Collections.emptyMap();
		this.visibleReferenceNames = computeVisibleReferenceNames();
	}

	/**
	 * Creates a reference predicate with an underlying predicate for entity limitation scenarios.
	 *
	 * This constructor is used when applying additional restrictions to an already-fetched entity
	 * (e.g., when calling `limitEntity`). The underlying predicate preserves the original fetch scope.
	 *
	 * @param evitaRequest the request containing new reference and attribute requirements
	 * @param underlyingPredicate the predicate representing the original entity's complete reference scope
	 * @throws io.evitadb.exception.GenericEvitaInternalError if underlyingPredicate is already nested
	 */
	public ReferenceContractSerializablePredicate(
		@Nonnull EvitaRequest evitaRequest,
		@Nonnull ReferenceContractSerializablePredicate underlyingPredicate
	) {
		Assert.isPremiseValid(
			underlyingPredicate.getUnderlyingPredicate() == null,
			"Underlying predicates cannot be nested! " +
				"Underlying predicate composition expects to be maximally one: " +
				"limited view -> complete view and never limited view -> limited view -> complete view."
		);
		this.requiresEntityReferences = evitaRequest.isRequiresEntityReferences();
		this.referenceSet = getReferenceSet(evitaRequest);
		this.namedReferenceNames = getNamedReferenceNames(evitaRequest);
		this.defaultAttributeRequest = ofNullable(evitaRequest.getDefaultReferenceRequirement())
			.map(RequirementContext::attributeRequest)
			.orElse(null);
		this.implicitLocale = evitaRequest.getImplicitLocale();
		this.locales = evitaRequest.getRequiredLocales();
		this.underlyingPredicate = underlyingPredicate;
		// inherited, never reset: a limited view shows LESS of an entity that has already been read, so it cannot
		// have decoded more than the read behind it did. Claiming an empty narrowing here would report a name as
		// decoded whole when the data behind it was decoded by key, and the enrichment gate - which compares
		// coverage - would then answer "already fetched" and serve a silently short reference set.
		this.referenceKeyNarrowing = underlyingPredicate.referenceKeyNarrowing;
		this.partialReferences = collectPartialReferences(evitaRequest, Map.of());
		this.visibleReferenceNames = computeVisibleReferenceNames();
	}

	ReferenceContractSerializablePredicate(
		@Nonnull Map<String, AttributeRequest> referenceSet,
		@Nonnull Set<String> namedReferenceNames,
		@Nullable AttributeRequest defaultAttributeRequest,
		boolean requiresEntityReferences,
		@Nullable Locale implicitLocale,
		@Nullable Set<Locale> locales
	) {
		this(
			referenceSet, namedReferenceNames, defaultAttributeRequest, requiresEntityReferences,
			implicitLocale, locales, Collections.emptyMap(), Collections.emptyMap()
		);
	}

	/**
	 * Creates a predicate carrying an explicit per-name key narrowing, used when enriching one predicate with
	 * another's requirements.
	 *
	 * @param referenceSet             attribute requirements per unnamed reference name
	 * @param namedReferenceNames      names asked for through named requirements
	 * @param defaultAttributeRequest  attribute requirement of a default `referenceContent()`, NULL when absent
	 * @param requiresEntityReferences whether references are required at all
	 * @param implicitLocale           implicit locale of the request
	 * @param locales                  locales the request requires
	 * @param referenceKeyNarrowing    referenced primary keys each name is bound to, empty when none is bound
	 * @param partialReferences        row restrictions of the effective requirements
	 */
	ReferenceContractSerializablePredicate(
		@Nonnull Map<String, AttributeRequest> referenceSet,
		@Nonnull Set<String> namedReferenceNames,
		@Nullable AttributeRequest defaultAttributeRequest,
		boolean requiresEntityReferences,
		@Nullable Locale implicitLocale,
		@Nullable Set<Locale> locales,
		@Nonnull Map<String, int[]> referenceKeyNarrowing,
		@Nonnull Map<String, RowRestriction> partialReferences
	) {
		this.referenceSet = referenceSet;
		this.namedReferenceNames = namedReferenceNames;
		this.defaultAttributeRequest = defaultAttributeRequest;
		this.requiresEntityReferences = requiresEntityReferences;
		this.implicitLocale = implicitLocale;
		this.locales = locales;
		this.underlyingPredicate = null;
		this.referenceKeyNarrowing = referenceKeyNarrowing;
		this.partialReferences = partialReferences;
		this.visibleReferenceNames = computeVisibleReferenceNames();
	}

	/**
	 * Determines whether the fetched rows for a name may be incomplete.
	 *
	 * @param name the reference to replace
	 * @param managed whether the reference target is managed by evitaDB
	 * @return whether the fetch restricted rows of the reference
	 */
	public boolean isPartial(@Nonnull String name, boolean managed) {
		final RowRestriction restriction = this.partialReferences.getOrDefault(
			name, this.partialReferences.getOrDefault("", RowRestriction.NONE)
		);
		return restriction == RowRestriction.ALL || managed && restriction == RowRestriction.MANAGED ||
			this.underlyingPredicate != null && this.underlyingPredicate.isPartial(name, managed);
	}

	/**
	 * Records row restrictions separately from requested reference attributes.
	 *
	 * @param request the fetch requirements
	 * @param previous restrictions of the current view
	 * @return restrictions for explicit names and the catch-all
	 */
	@Nonnull
	private static Map<String, RowRestriction> collectPartialReferences(
		@Nonnull EvitaRequest request, @Nonnull Map<String, RowRestriction> previous
	) {
		final RequirementContext fallback = request.getDefaultReferenceRequirement();
		final Map<String, RowRestriction> result = new HashMap<>(fallback == null ? previous : Map.of());
		if (fallback != null) {
			result.put("", rowRestriction(fallback));
		} else if (!result.containsKey("")) {
			final Map<String, RowRestriction> named = new HashMap<>();
			request.getNamedReferenceEntityFetch().forEach((key, context) ->
				named.merge(key.referenceName(), rowRestriction(context), (a, b) -> a.compareTo(b) < 0 ? a : b));
			result.putAll(named);
		}
		request.getReferenceEntityFetch().forEach((name, context) -> result.put(name, rowRestriction(context)));
		if (result.getOrDefault("", RowRestriction.NONE) == RowRestriction.NONE) {
			result.values().removeIf(RowRestriction.NONE::equals);
		}
		return Map.copyOf(result);
	}

	/**
	 * Checks whether a requirement can omit rows.
	 *
	 * @param context the effective requirement for a name
	 * @return which reference targets can have rows omitted
	 */
	@Nonnull
	private static RowRestriction rowRestriction(@Nonnull RequirementContext context) {
		if (context.filterBy() != null || !(context.referenceChunkTransformer() instanceof NoTransformer)) {
			return RowRestriction.ALL;
		}
		return context.managedReferencesBehaviour() == ManagedReferencesBehaviour.EXISTING ?
			RowRestriction.MANAGED : RowRestriction.NONE;
	}

	/** Reference targets for which a fetch can omit rows, from least to most restrictive. */
	enum RowRestriction {
		NONE, MANAGED, ALL
	}

	/**
	 * Checks whether any references were fetched with the entity.
	 *
	 * @return true if references are accessible (subject to name and attribute filtering)
	 */
	public boolean wasFetched() {
		return this.requiresEntityReferences;
	}

	/**
	 * Checks whether references with the specified name were fetched with the entity.
	 *
	 * An empty `referenceSet` means all references were fetched (when `requiresEntityReferences` is true), and so
	 * does a present `defaultAttributeRequest` beside a non-empty one - see {@link #isReferenceCovered(String)}.
	 *
	 * @param referenceName the reference name to check
	 * @return true if the reference is accessible
	 */
	public boolean wasFetched(@Nonnull String referenceName) {
		return this.requiresEntityReferences && isReferenceCovered(referenceName);
	}

	/**
	 * Verifies that references were fetched with the entity, throwing an exception if not.
	 *
	 * This method should be called before accessing any reference data to ensure the data is available.
	 *
	 * @throws ContextMissingException if no references were fetched with the entity
	 */
	public void checkFetched() throws ContextMissingException {
		if (!this.requiresEntityReferences) {
			throw ContextMissingException.referenceContextMissing();
		}
	}

	/**
	 * Verifies that references with a specific name were fetched with the entity, throwing an exception if not.
	 *
	 * This method should be called before accessing specific reference data to ensure the data is available.
	 *
	 * @param referenceName the reference name to check
	 * @throws ContextMissingException if the reference was not fetched with the entity
	 */
	public void checkFetched(@Nonnull String referenceName) throws ContextMissingException {
		if (!(this.requiresEntityReferences && isReferenceCovered(referenceName))) {
			throw ContextMissingException.referenceContextMissing(referenceName);
		}
	}

	/**
	 * Tests whether the given reference should be visible based on query requirements.
	 *
	 * A reference passes the test if all of the following conditions are met:
	 * - References are required (`requiresEntityReferences` is true)
	 * - The reference exists (not dropped)
	 * - The reference is covered, i.e. it is named by `referenceSet`, or `referenceSet` is empty, or a
	 *   `defaultAttributeRequest` covers everything the set does not name
	 *
	 * Note: This method only tests reference-level visibility, not attribute-level filtering within the reference.
	 *
	 * @param reference the reference to test
	 * @return true if the reference should be visible to the client
	 */
	@Override
	public boolean test(ReferenceContract reference) {
		if (this.requiresEntityReferences) {
			return reference.exists() && isReferenceCovered(reference.getReferenceName());
		} else {
			return false;
		}
	}

	/**
	 * Returns how much of an entity's reference set a read performed under this predicate may materialize, or NULL
	 * when it may materialize all of it.
	 *
	 * This is the storage-facing form of {@link #getVisibleReferenceNames()}: the same decision, expressed in the
	 * vocabulary the decoder speaks. The two cannot drift because this is derived from that.
	 *
	 * **The instance is memoized**, and deliberately so. The deserializer compares the bound coverage by identity to
	 * resolve a per-name admission once per run of same-named references; handing it a fresh equal object per
	 * storage read would defeat that memo and re-resolve the admission for every one of the tens of thousands of
	 * references such a record can hold. It also keeps the coverage usable as part of a cache record's identity.
	 *
	 * @return the coverage, or NULL when nothing is narrowed away
	 */
	@Nullable
	public ReferenceDecodeCoverage getDecodeCoverage() {
		final Set<String> visibleNames = getVisibleReferenceNames();
		if (visibleNames == null) {
			return null;
		}
		if (this.memoizedDecodeCoverage == null) {
			if (this.referenceKeyNarrowing.isEmpty()) {
				this.memoizedDecodeCoverage = ReferenceDecodeCoverage.ofNames(visibleNames);
			} else {
				final Set<String> decodedWhole = CollectionUtils.createHashSet(visibleNames.size());
				final Map<String, int[]> decodedByKey = CollectionUtils.createHashMap(this.referenceKeyNarrowing.size());
				for (final String referenceName : visibleNames) {
					final int[] boundKeys = this.referenceKeyNarrowing.get(referenceName);
					if (boundKeys == null) {
						decodedWhole.add(referenceName);
					} else {
						decodedByKey.put(referenceName, boundKeys);
					}
				}
				this.memoizedDecodeCoverage = ReferenceDecodeCoverage.of(decodedWhole, decodedByKey);
			}
		}
		return this.memoizedDecodeCoverage;
	}

	/**
	 * Returns the reference names this predicate lets through, or NULL when it lets **all** of them through.
	 *
	 * This is the set form of {@link #isReferenceRequested(String)}, and the two cannot drift because both read
	 * {@link #visibleReferenceNames}: the storage layer uses this set to decode only the references the caller will
	 * be able to see (see `io.evitadb.spi.store.catalog.persistence.ReferenceDecodeCoverageContext`), so a name missing
	 * here is a name that is never materialized - and the visibility methods therefore have to report it as not
	 * fetched rather than as present and empty. NULL is returned both when all references are allowed and when none
	 * are - the latter never reaches the storage layer, which checks {@code isRequiresEntityReferences()} first.
	 *
	 * @return the allowed reference names, or NULL when the predicate does not narrow them by name
	 */
	@Nullable
	public Set<String> getVisibleReferenceNames() {
		return this.visibleReferenceNames;
	}

	/**
	 * Determines if a reference with a given name has been requested based on the current state
	 * of reference requirements and the reference set.
	 *
	 * @param referenceName the name of the reference to check.
	 * @return `true` if references are required and the reference is covered per
	 * {@link #isReferenceCovered(String)}; `false` otherwise.
	 */
	public boolean isReferenceRequested(@Nonnull String referenceName) {
		return this.requiresEntityReferences && isReferenceCovered(referenceName);
	}

	/**
	 * Tells whether `referenceName` was asked for **only** through a named reference content instance, i.e.
	 * `referenceContent(<instanceName>, '<referenceName>', ...)`, and through no unnamed requirement.
	 *
	 * Such a name is visible - {@link #isReferenceRequested(String)} answers TRUE for it, because
	 * {@link #getVisibleReferenceNames()} folds both kinds of requirement together so that the storage read is never
	 * narrower than the visibility - but nothing asked for the entity's unnamed reference view to carry it. The
	 * server-side decorator uses that to avoid materializing a second, unfiltered copy of a reference set it has
	 * already built as a named chunk.
	 *
	 * A catch-all `referenceContent()` (a non-NULL {@link #defaultAttributeRequest}) asks for every reference there
	 * is, so it makes this FALSE for every name.
	 *
	 * @param referenceName name of the reference to decide about
	 * @return TRUE when only a named requirement asked for this reference name
	 */
	@Internal("ask isReferenceRequested(String)")
	public boolean isReferenceRequestedOnlyAsNamed(@Nonnull String referenceName) {
		return this.defaultAttributeRequest == null
			&& this.namedReferenceNames.contains(referenceName)
			&& !this.referenceSet.containsKey(referenceName);
	}

	/**
	 * Combines this predicate's per-name key narrowing with the one the passed request carries.
	 *
	 * A name stays narrowed only when **both** sides narrow it, and then to the union of their key sets - because
	 * the enriched entity has to satisfy both. When either side wants the name in full, or does not mention it at
	 * all, the name drops out and is read whole.
	 *
	 * That is deliberately conservative in one direction: a name this predicate narrowed and the new request never
	 * mentions is widened rather than kept narrow. Widening only ever costs a decode; keeping a narrowing the other
	 * side never agreed to would drop references, and enrichment is far too rare to trade that risk for the saving.
	 *
	 * @param requestNarrowing decode narrowing resolved for the enriching request
	 * @return the combined narrowing, never NULL
	 */
	@Nonnull
	private Map<String, int[]> combineReferenceKeyNarrowing(
		@Nonnull Map<String, int[]> requestNarrowing
	) {
		if (this.referenceKeyNarrowing.isEmpty() || requestNarrowing.isEmpty()) {
			return Collections.emptyMap();
		}
		final Map<String, int[]> combined = CollectionUtils.createHashMap(this.referenceKeyNarrowing.size());
		for (final Entry<String, int[]> entry : this.referenceKeyNarrowing.entrySet()) {
			final int[] requestedKeys = requestNarrowing.get(entry.getKey());
			if (requestedKeys != null) {
				combined.put(entry.getKey(), ReferenceDecodeCoverage.unionSortedKeys(entry.getValue(), requestedKeys));
			}
		}
		return combined.isEmpty() ? Collections.emptyMap() : combined;
	}

	/**
	 * Enriches the reference predicate with the requirements of a request without schema context.
	 *
	 * Without the owner's schema the request's decode narrowing cannot tell which names an ordering needs in full, so
	 * none of it is taken and the copy decodes every reference whole. A copy that keeps a narrowing needs
	 * {@link #createRicherCopyWith(EntitySchemaContract, EvitaRequest)} or a narrowing resolved by the caller.
	 *
	 * @param evitaRequest request containing additional reference requirements
	 * @return predicate covering the previous and new requirements
	 */
	@Nonnull
	public ReferenceContractSerializablePredicate createRicherCopyWith(@Nonnull EvitaRequest evitaRequest) {
		return createRicherCopyWith(evitaRequest, Collections.emptyMap());
	}

	/**
	 * Enriches the reference predicate with the requirements and schema used for the fetch.
	 * A reference decoded in full remains fully decoded, so only a previously narrowed predicate
	 * needs to inspect the schema to determine whether its coverage expands.
	 *
	 * @param entitySchema owner's schema for checking the required decode coverage
	 * @param evitaRequest request containing additional reference requirements
	 * @return predicate covering the previous and new requirements
	 */
	@Nonnull
	public ReferenceContractSerializablePredicate createRicherCopyWith(
		@Nonnull EntitySchemaContract entitySchema,
		@Nonnull EvitaRequest evitaRequest
	) {
		return this.referenceKeyNarrowing.isEmpty() ?
			createRicherCopyWith(evitaRequest) :
			createRicherCopyWith(evitaRequest, evitaRequest.getReferenceKeyNarrowing(entitySchema));
	}

	/**
	 * Combines reference requirements monotonically, keeping all reference names, attributes, and rows covered
	 * by either side. A catch-all requirement contributes its defaults to the names requested by the other side.
	 *
	 * @param evitaRequest request containing additional reference requirements
	 * @param requestNarrowing decode narrowing resolved using the schema and effective aliases for the fetch
	 * @return predicate covering the previous and new requirements
	 */
	@Nonnull
	public ReferenceContractSerializablePredicate createRicherCopyWith(
		@Nonnull EvitaRequest evitaRequest,
		@Nonnull Map<String, int[]> requestNarrowing
	) {
		final Set<Locale> requiredLocales = PredicateLocaleHelper.combineLocales(this.locales, evitaRequest);
		PredicateLocaleHelper.assertImplicitLocalesConsistent(this.implicitLocale, evitaRequest);

		final Map<String, AttributeRequest> requiredReferencedEntities = combineReferencedEntities(evitaRequest);
		final Set<String> combinedNamedReferenceNames = combineNamedReferenceNames(evitaRequest);
		final boolean doesRequireEntityReferences = evitaRequest.isRequiresEntityReferences();
		final AttributeRequest defaultAttributeRequest = ofNullable(evitaRequest.getDefaultReferenceRequirement())
			.map(RequirementContext::attributeRequest)
			.orElse(null);

		final Map<String, int[]> combinedKeyNarrowing = combineReferenceKeyNarrowing(requestNarrowing);

		final Map<String, RowRestriction> combinedPartial =
			collectPartialReferences(evitaRequest, this.partialReferences);

		if ((this.requiresEntityReferences || !doesRequireEntityReferences) &&
			this.partialReferences.equals(combinedPartial) &&
			Objects.equals(this.referenceSet, requiredReferencedEntities) &&
			Objects.equals(this.namedReferenceNames, combinedNamedReferenceNames) &&
			Objects.equals(this.defaultAttributeRequest, defaultAttributeRequest) &&
			Objects.equals(this.implicitLocale, evitaRequest.getImplicitLocale()) &&
			Objects.equals(this.locales, requiredLocales) &&
			ReferenceDecodeCoverage.sameNarrowing(this.referenceKeyNarrowing, combinedKeyNarrowing)
		) {
			// identity matters here, not merely equality: `appliesExactly` compares predicates by reference and the
			// enrichment skips a storage round trip on it, so a copy allocated when nothing widened would turn every
			// enrichment into a re-read
			return this;
		} else {
			return new ReferenceContractSerializablePredicate(
				requiredReferencedEntities,
				combinedNamedReferenceNames,
				mergeAttributeRequests(this.defaultAttributeRequest, defaultAttributeRequest),
				this.requiresEntityReferences || doesRequireEntityReferences,
				PredicateLocaleHelper.resolveImplicitLocale(this.implicitLocale, evitaRequest),
				requiredLocales,
				combinedKeyNarrowing, combinedPartial
			);
		}
	}

	/**
	 * Retrieves a predicate that can be used to filter attribute values for a specific reference.
	 *
	 * The entry `referenceSet` holds for the reference wins, because a reference-specific requirement overrides the
	 * baseline. A reference the set does not name falls back to `defaultAttributeRequest` - it was fetched from the
	 * catch-all requirement that request describes, so its attributes are the ones that requirement asked for. Only
	 * when there is no default at all does the reference end up with no attributes.
	 *
	 * @param referenceName the name of the reference for which to obtain the attribute predicate.
	 * @return a `ReferenceAttributeValueSerializablePredicate` configured for the specified reference name.
	 */
	@Nonnull
	public ReferenceAttributeValueSerializablePredicate getAttributePredicate(@Nonnull String referenceName) {
		final AttributeRequest specificRequest = this.referenceSet.get(referenceName);
		final AttributeRequest fallbackRequest = this.defaultAttributeRequest == null ?
			AttributeRequest.EMPTY : this.defaultAttributeRequest;
		return new ReferenceAttributeValueSerializablePredicate(
			this.implicitLocale,
			this.locales,
			specificRequest == null ? fallbackRequest : specificRequest
		);
	}

	/**
	 * Returns names of the references the query asked for, i.e. the names a fetched entity has to expose - every one
	 * of them, including those that came back holding nothing.
	 *
	 * This is {@link #isReferenceCovered(String)} answered for the whole schema at once - it reads the same
	 * {@link #visibleReferenceNames} and therefore cannot disagree with it - and it exists because the caller needs
	 * the names before it has any reference in hand: an entity indexes its references by name, and a name missing
	 * from that index reads as "no such references" rather than "none matched".
	 *
	 * @param entitySchema schema whose reference names are returned when the query asked for all of them
	 * @return names of the references the query asked for
	 */
	@Nonnull
	public Set<String> getRequestedReferenceNames(@Nonnull EntitySchemaContract entitySchema) {
		// deriving this from `referenceSet` alone names every reference in the schema for a named-only query, whose
		// requirements never reach that map - and the entity then indexes a name `isReferenceCovered` refuses to
		// hand back, which surfaces as a ContextMissingException for a reference the query did ask for
		return this.visibleReferenceNames == null ?
			entitySchema.getReferences().keySet() :
			this.visibleReferenceNames;
	}

	/**
	 * Retrieves a predicate that includes all attributes for the reference.
	 *
	 * @return a `ReferenceAttributeValueSerializablePredicate` configured to include all attributes.
	 */
	@Nonnull
	public ReferenceAttributeValueSerializablePredicate getAllAttributePredicate() {
		return new ReferenceAttributeValueSerializablePredicate(
			this.implicitLocale,
			this.locales,
			AttributeRequest.ALL
		);
	}

	/**
	 * Retrieves a set of all locales available in the current instance. If an implicit locale is set and
	 * no explicit locales are available, a set containing only the implicit locale is returned. If both
	 * implicit and explicit locales are present, a merged set of both is returned - unless the explicit set is
	 * empty, which means all locales and is returned as is. If no implicit locale is set, the explicit locales
	 * are returned.
	 *
	 * @return a set of available locales, empty when every locale is available, or null if no locales are defined.
	 */
	@Nullable
	public Set<Locale> getAllLocales() {
		return PredicateLocaleHelper.getAllLocales(this.implicitLocale, this.locales);
	}

	/**
	 * Combines and merges referenced entity attribute requests from the provided EvitaRequest.
	 *
	 * A reference one side names specifically and the other side covers only by its catch-all requirement is merged
	 * with **that side's default**, not with nothing: the catch-all is the requirement the reference was fetched
	 * from there, so its attributes are already on the entity and dropping them would make
	 * {@link #createRicherCopyWith(EvitaRequest)} hide what an earlier fetch had made visible. Seeding the merged
	 * map from the two per-name maps alone creates an entry narrower than the default the merged predicate keeps,
	 * and {@link #getAttributePredicate(String)} prefers that entry over the default - which is exactly how
	 * `referenceContentAllWithAttributes()` followed by a bare `referenceContent(<name>)` used to lose the
	 * attributes of the named reference. The merged default itself is left to the caller.
	 *
	 * @param evitaRequest the EvitaRequest containing the reference entity fetch requirements.
	 * @return a map of combined AttributeRequests for referenced entities.
	 */
	/**
	 * Combines the named reference names already carried by this predicate with those of the passed request, the same
	 * way {@link #combineReferencedEntities(EvitaRequest)} combines the unnamed ones. An enrichment must never narrow
	 * the set below what was already fetched, or the re-fetch decision would consider the previous read complete.
	 *
	 * @param evitaRequest the request whose named requirements are to be merged in
	 * @return the combined set of named reference names
	 */
	@Nonnull
	private Set<String> combineNamedReferenceNames(@Nonnull EvitaRequest evitaRequest) {
		final Set<String> newNames = getNamedReferenceNames(evitaRequest);
		if (this.namedReferenceNames.isEmpty()) {
			return newNames;
		} else if (newNames.isEmpty()) {
			return this.namedReferenceNames;
		}
		final Set<String> result = CollectionUtils.createHashSet(
			this.namedReferenceNames.size() + newNames.size()
		);
		result.addAll(this.namedReferenceNames);
		result.addAll(newNames);
		return result;
	}

	@Nonnull
	private Map<String, AttributeRequest> combineReferencedEntities(@Nonnull EvitaRequest evitaRequest) {
		final Map<String, AttributeRequest> requiredReferences;
		final Map<String, RequirementContext> referenceEntityFetch = evitaRequest.getReferenceEntityFetch();
		if (!this.requiresEntityReferences) {
			requiredReferences = getReferenceSet(evitaRequest);
		} else if (evitaRequest.isRequiresEntityReferences()) {
			final AttributeRequest newDefaultAttributeRequest =
				ofNullable(evitaRequest.getDefaultReferenceRequirement())
					.map(RequirementContext::attributeRequest)
					.orElse(null);
			requiredReferences = new HashMap<>(this.referenceSet.size() + referenceEntityFetch.size());
			for (Entry<String, AttributeRequest> existingEntry : this.referenceSet.entrySet()) {
				final String referenceName = existingEntry.getKey();
				requiredReferences.put(
					referenceName,
					referenceEntityFetch.containsKey(referenceName) ?
						existingEntry.getValue() :
						mergeAttributeRequests(existingEntry.getValue(), newDefaultAttributeRequest)
				);
			}
			for (Entry<String, RequirementContext> newEntry : referenceEntityFetch.entrySet()) {
				final String referenceName = newEntry.getKey();
				final AttributeRequest existingAttributeRequest = this.referenceSet.getOrDefault(
					referenceName, this.defaultAttributeRequest
				);
				final AttributeRequest newAttributeRequest = newEntry.getValue().attributeRequest();
				final AttributeRequest mergedAttributeRequest = mergeAttributeRequests(
					existingAttributeRequest, newAttributeRequest
				);
				requiredReferences.put(referenceName, mergedAttributeRequest);
			}
		} else {
			requiredReferences = this.referenceSet;
		}
		return requiredReferences;
	}

	/**
	 * Returns TRUE when the query asked for the named reference, i.e. when the reference was fetched along with the
	 * entity and may therefore be handed to the client.
	 *
	 * Three shapes cover a reference, and they mirror what the fetcher does:
	 *
	 * - an **empty** `referenceSet` - the query named no reference specifically, so every one of them is fetched
	 * - a `referenceSet` **naming** the reference - the reference has its own requirement
	 * - a present `defaultAttributeRequest` - the query carried a catch-all `referenceContent` requirement beside the
	 *   reference-specific ones, and the fetcher loads every reference the specific ones do not name from it
	 *
	 * The third case is the one easy to miss: leaving it out hides references that were fetched, which surfaces to
	 * the client as a `ContextMissingException` telling it to add a `referenceContent` requirement the query already
	 * has. This method does **not** consider `requiresEntityReferences` - every caller gates on that separately,
	 * because "no references at all" is reported differently from "not this reference".
	 *
	 * @param referenceName name of the reference to check
	 * @return TRUE when the reference was fetched along with the entity
	 */
	private boolean isReferenceCovered(@Nonnull String referenceName) {
		// this admits exactly the names the storage read was narrowed to, because it reads the very set that
		// narrowed it - deciding it a second time from `referenceSet` is what let a named-only query report every
		// schema reference as fetched while the read had skipped all but the named ones
		return this.visibleReferenceNames == null || this.visibleReferenceNames.contains(referenceName);
	}

}
