/*
 *
 *                         _ _        ____  ____
 *               _____   _(_) |_ __ _|  _ \| __ )
 *              / _ \ \ / / | __/ _` | | | |  _ \
 *             |  __/\ V /| | || (_| | |_| | |_) |
 *              \___| \_/ |_|\__\__,_|____/|____/
 *
 *   Copyright (c) 2023-2026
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

package io.evitadb.api.query.descriptor;


import io.evitadb.api.query.AttributeConstraint;
import io.evitadb.api.query.Constraint;
import io.evitadb.api.query.ConstraintContainer;
import io.evitadb.api.query.ConstraintLeaf;
import io.evitadb.api.query.ConstraintVisitor;
import io.evitadb.api.query.FilterConstraint;
import io.evitadb.api.query.descriptor.ConstraintCreator.ChildParameterDescriptor;
import io.evitadb.api.query.descriptor.ConstraintCreator.ClassifierParameterDescriptor;
import io.evitadb.api.query.descriptor.ConstraintCreator.SilentImplicitClassifier;
import io.evitadb.api.query.descriptor.ConstraintCreator.ValueParameterDescriptor;
import io.evitadb.api.query.descriptor.ConstraintDescriptor.SupportedValues;
import io.evitadb.api.query.descriptor.annotation.Classifier;
import io.evitadb.api.query.descriptor.annotation.ConstraintDefinition;
import io.evitadb.api.query.descriptor.annotation.Creator;
import io.evitadb.api.query.filter.And;
import io.evitadb.api.query.filter.AttributeStartsWith;
import io.evitadb.api.query.filter.HierarchySpecificationFilterConstraint;
import io.evitadb.api.query.filter.HierarchyWithin;
import io.evitadb.api.query.filter.AttributeIn;
import io.evitadb.api.query.filter.TextMatches;
import io.evitadb.api.query.order.OrderBy;
import io.evitadb.api.query.order.RelevanceText;
import io.evitadb.api.query.require.Require;
import io.evitadb.exception.EvitaInternalError;
import lombok.SneakyThrows;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.io.Serializable;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Tag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static io.evitadb.test.TestTags.CONTRACT;
import static io.evitadb.test.TestTags.FULLTEXT;
import static io.evitadb.test.TestTags.QUERY;

/**
 * Tests for {@link ConstraintProcessor}.
 *
 * @author Lukas Hornych, FG Forrest a.s. (c) 2022
 */
@DisplayName("ConstraintProcessor")
@Tag(CONTRACT)
@Tag(QUERY)
class ConstraintProcessorTest {

	@Nested
	@DisplayName("Processing constraints")
	class ProcessingConstraintsTest {

		@Test
		@DisplayName("should correctly process well-defined constraints")
		void shouldCorrectlyProcessConstraints() {
			final Set<ConstraintDescriptor> descriptors = new ConstraintProcessor().process(
				Set.of(And.class, AttributeStartsWith.class, HierarchyWithin.class)
			);
			assertEquals(
				List.of(
					createAndDescriptor(),
					createAttributeStartsWithDescriptor(),
					createHierarchyWithinDescriptor(),
					createHierarchyWithinSelfDescriptor()
				),
				descriptors.stream()
					.sorted(Comparator.comparing(ConstraintDescriptor::fullName))
					.toList()
			);

			final List<ConstraintDescriptor> descriptors2 = new ConstraintProcessor().process(
				Set.of(ConstraintWithConstructorAndFactoryMethod.class)
			)
				.stream()
				.sorted(Comparator.comparing(ConstraintDescriptor::fullName))
				.toList();
			assertEquals(
				List.of(
					createConstraintWithConstructorAndFactoryMethodDescriptor1(),
					createConstraintWithConstructorAndFactoryMethodDescriptor2()
				),
				descriptors2
			);
			assertEquals(
				new ConstraintWithConstructorAndFactoryMethod(1L),
				descriptors2.get(0).creator().instantiateConstraint(new Object[]{1L}, "")
			);
			assertEquals(
				ConstraintWithConstructorAndFactoryMethod.def(),
				descriptors2.get(1).creator().instantiateConstraint(new Object[]{}, "")
			);
		}
	}

	@Nested
	@DisplayName("Fulltext annotation processing")
	@Tag(FULLTEXT)
	class FulltextConstraintsTest {

		/** Keeps the existing annotation check aligned with the final fulltext metadata. */
		@Test
		@DisplayName("should process the annotations of the fulltext constraints")
		void shouldProcessAnnotationsOfFulltextConstraints() {
			// process only these three classes, so the descriptor list holds exactly their variants
			final List<ConstraintDescriptor> descriptors = new ConstraintProcessor().process(
					Set.of(TextMatches.class, AttributeIn.class, RelevanceText.class)
				)
				.stream()
				.sorted(Comparator.comparing(ConstraintDescriptor::fullName))
				.toList();

			assertEquals(
				List.of("in", "inAll", "relevanceText", "textMatches"),
				descriptors.stream().map(ConstraintDescriptor::fullName).toList()
			);

			final ConstraintDescriptor inAttribute = descriptors.get(0);
			assertEquals(ConstraintType.FILTER, inAttribute.type());
			assertEquals(ConstraintPropertyType.ATTRIBUTE, inAttribute.propertyType());
			assertEquals(ConstraintValueStructure.NONE, inAttribute.creator().valueStructure());

			final ConstraintDescriptor relevanceText = descriptors.get(2);
			assertEquals(ConstraintType.ORDER, relevanceText.type());
			assertEquals(ConstraintPropertyType.GENERIC, relevanceText.propertyType());
			assertEquals(Set.of(ConstraintDomain.ENTITY, ConstraintDomain.REFERENCE), relevanceText.supportedIn());
			assertEquals(ConstraintValueStructure.CONTAINER, relevanceText.creator().valueStructure());
			assertEquals("weights", relevanceText.creator().childParameters().getFirst().name());
			assertFalse(relevanceText.creator().childParameters().getFirst().uniqueChildren());

			final ConstraintDescriptor textMatches = descriptors.get(3);
			assertEquals(ConstraintType.FILTER, textMatches.type());
			assertEquals(ConstraintPropertyType.GENERIC, textMatches.propertyType());
			assertEquals(Set.of(ConstraintDomain.ENTITY, ConstraintDomain.REFERENCE), textMatches.supportedIn());
			assertEquals(ConstraintValueStructure.COMPLEX, textMatches.creator().valueStructure());
			final List<ChildParameterDescriptor> childParameters = textMatches.creator().childParameters();
			assertEquals(1, childParameters.size());
			assertTrue(childParameters.get(0).uniqueChildren());
			assertFalse(childParameters.get(0).required());
		}
	}

	@Nested
	@DisplayName("Deprecated constraint processing")
	class DeprecatedConstraintTest {

		@Test
		@DisplayName("should propagate deprecated reason from annotation")
		void shouldPropagateDeprecatedReason() {
			final Set<ConstraintDescriptor> descriptors = new ConstraintProcessor().process(
				Set.of(DeprecatedConstraint.class)
			);
			assertEquals(1, descriptors.size());
			final ConstraintDescriptor descriptor = descriptors.iterator().next();
			assertEquals("Use xyz instead.", descriptor.deprecated());
		}

		@Test
		@DisplayName("should set deprecated to null when annotation has empty value")
		void shouldSetDeprecatedToNullForNonDeprecated() {
			final Set<ConstraintDescriptor> descriptors = new ConstraintProcessor().process(
				Set.of(ConstraintAWithoutSuffix.class)
			);
			assertEquals(1, descriptors.size());
			final ConstraintDescriptor descriptor = descriptors.iterator().next();
			assertNull(descriptor.deprecated());
		}
	}

	@Nested
	@DisplayName("Similar constraints")
	class SimilarConstraintsTest {

		@Test
		@DisplayName("should correctly process similar constraints with different names")
		void shouldCorrectlyProcessSimilarConstraintsWithDifferentNames() {
			final Set<ConstraintDescriptor> descriptors = new ConstraintProcessor().process(Set.of(
				ConstraintAWithoutSuffix.class,
				ConstraintBWithSuffix.class
			));
			assertEquals(2, descriptors.size());
		}

		@Test
		@DisplayName("should correctly process similar constraints with and without classifiers")
		void shouldCorrectlyProcessSimilarConstraintsWithAndWithoutClassifiers() {
			final Set<ConstraintDescriptor> descriptors = new ConstraintProcessor().process(Set.of(
				ConstraintWithSameConditionWithoutClassifier.class,
				ConstraintWithSameConditionWithClassifier.class
			));
			assertEquals(2, descriptors.size());
		}

		@Test
		@DisplayName("should correctly process constraint with both classified and unclassified creators")
		void shouldCorrectlyProcessConstraintWithBothCreators() {
			final Set<ConstraintDescriptor> descriptors = new ConstraintProcessor().process(Set.of(
				ConstraintWithSameConditionWithAndWithoutClassifier.class
			));
			assertEquals(2, descriptors.size());
		}

		@Test
		@DisplayName("should correctly process constraints with different full names or classifiers")
		void shouldCorrectlyProcessConstraintsWithDifferentFullNamesOrClassifiers() {
			final Set<ConstraintDescriptor> descriptors = new ConstraintProcessor().process(Set.of(
				ConstraintWithSameConditionAndDifferentFullNamesOrClassifiersA.class,
				ConstraintWithSameConditionAndDifferentFullNamesOrClassifiersB.class
			));
			assertEquals(3, descriptors.size());
		}

		@Test
		@DisplayName("should correctly process constraint with multiple additional children")
		void shouldCorrectlyProcessConstraintWithMultipleAdditionalChildren() {
			final Set<ConstraintDescriptor> descriptors = new ConstraintProcessor().process(Set.of(
				ConstraintWithMultipleAdditionalChildren.class
			));
			assertEquals(1, descriptors.size());
		}
	}

	@Nested
	@DisplayName("Validation errors")
	class ValidationErrorsTest {

		@Test
		@DisplayName("should reject unannotated constraint")
		void shouldNotProcessUnannotatedConstraint() {
			assertThrows(
				EvitaInternalError.class,
				() -> new ConstraintProcessor().process(Set.of(UnannotatedConstraint.class))
			);
		}

		@Test
		@DisplayName("should reject constraint without creator")
		void shouldNotProcessConstraintWithoutCreator() {
			assertThrows(
				EvitaInternalError.class,
				() -> new ConstraintProcessor().process(Set.of(ConstraintWithoutCreator.class))
			);
		}

		@Test
		@DisplayName("should reject constraint without type")
		void shouldNotProcessConstraintWithoutType() {
			assertThrows(
				EvitaInternalError.class,
				() -> new ConstraintProcessor().process(Set.of(ConstraintWithoutType.class))
			);
		}

		@Test
		@DisplayName("should reject constraint without property type")
		void shouldNotProcessConstraintWithoutPropertyType() {
			assertThrows(
				EvitaInternalError.class,
				() -> new ConstraintProcessor().process(
					Set.of(ConstraintWithoutPropertyType.class)
				)
			);
		}

		@Test
		@DisplayName("should reject constraint with duplicate creators")
		void shouldNotProcessConstraintWithDuplicateCreators() {
			assertThrows(
				EvitaInternalError.class,
				() -> new ConstraintProcessor().process(
					Set.of(ConstraintWithDuplicateCreators.class)
				)
			);
		}

		@Test
		@DisplayName("should reject constraint with multiple implicit classifiers")
		void shouldNotProcessConstraintWithMultipleImplicitClassifiers() {
			assertThrows(
				EvitaInternalError.class,
				() -> new ConstraintProcessor().process(
					Set.of(ConstraintWithMultipleImplicitClassifiers.class)
				)
			);
		}

		@Test
		@DisplayName("should reject truly duplicate similar constraints")
		void shouldNotProcessDuplicateSimilarConstraints() {
			assertThrows(
				EvitaInternalError.class,
				() -> new ConstraintProcessor().process(
					Set.of(SimilarConstraintA.class, SimilarConstraintB.class)
				)
			);
		}

		@Test
		@DisplayName("should reject similar constraints with identical suffixed creators")
		void shouldNotProcessSimilarConstraintsWithSuffixedCreators() {
			assertThrows(
				EvitaInternalError.class,
				() -> new ConstraintProcessor().process(
					Set.of(
						SimilarConstraintWithSuffixedCreatorsA.class,
						SimilarConstraintWithSuffixedCreatorsB.class
					)
				)
			);
		}

		@Test
		@DisplayName("should reject constraint with multiple same additional children")
		void shouldNotProcessConstraintWithMultipleSameAdditionalChildren() {
			assertThrows(
				EvitaInternalError.class,
				() -> new ConstraintProcessor().process(
					Set.of(ConstraintWithMultipleSameAdditionalChildren.class)
				)
			);
		}
	}

	@Nonnull
	@SneakyThrows
	private static ConstraintDescriptor createConstraintWithConstructorAndFactoryMethodDescriptor1() {
		return new ConstraintDescriptor(
			ConstraintWithConstructorAndFactoryMethod.class,
			ConstraintType.FILTER,
			ConstraintPropertyType.ATTRIBUTE,
			"something",
			"This is a constraint.",
			"/link",
			null,
			Set.of(ConstraintDomain.GENERIC),
			null,
			new ConstraintCreator(
				ConstraintWithConstructorAndFactoryMethod.class.getConstructor(Long.class),
				List.of(
					new ValueParameterDescriptor(
						"value",
						Long.class,
						true,
						false
					)
				)
			)
		);
	}

	@Nonnull
	@SneakyThrows
	private static ConstraintDescriptor createConstraintWithConstructorAndFactoryMethodDescriptor2() {
		return new ConstraintDescriptor(
			ConstraintWithConstructorAndFactoryMethod.class,
			ConstraintType.FILTER,
			ConstraintPropertyType.ATTRIBUTE,
			"somethingDefault",
			"This is a constraint.",
			"/link",
			null,
			Set.of(ConstraintDomain.GENERIC),
			null,
			new ConstraintCreator(
				ConstraintWithConstructorAndFactoryMethod.class.getMethod("def"),
				List.of()
			)
		);
	}

	@Nonnull
	@SneakyThrows
	private static ConstraintDescriptor createAndDescriptor() {
		return new ConstraintDescriptor(
			And.class,
			ConstraintType.FILTER,
			ConstraintPropertyType.GENERIC,
			"and",
			"This is a constraint.",
			"/link",
			null,
			Set.of(ConstraintDomain.ENTITY, ConstraintDomain.REFERENCE),
			null,
			new ConstraintCreator(
				And.class.getConstructor(FilterConstraint[].class),
				List.of(
					new ChildParameterDescriptor(
						"children",
						FilterConstraint[].class,
						true,
						ConstraintDomain.DEFAULT,
						false,
						Set.of(),
						Set.of()
					)
				)
			)
		);
	}

	@Nonnull
	@SneakyThrows
	private static ConstraintDescriptor createAttributeStartsWithDescriptor() {
		return new ConstraintDescriptor(
			AttributeStartsWith.class,
			ConstraintType.FILTER,
			ConstraintPropertyType.ATTRIBUTE,
			"startsWith",
			"This is a constraint.",
			"/link",
			null,
			Set.of(ConstraintDomain.ENTITY, ConstraintDomain.REFERENCE),
			new SupportedValues(
				Set.of(String.class),
				true,
				false,
				ConstraintNullabilitySupport.NULLABLE_AND_NONNULL
			),
			new ConstraintCreator(
				AttributeStartsWith.class.getConstructor(String.class, String.class),
				List.of(
					new ClassifierParameterDescriptor("attributeName"),
					new ValueParameterDescriptor(
						"textToSearch",
						String.class,
						true,
						false
					)
				)
			)
		);
	}

	@Nonnull
	@SneakyThrows
	private static ConstraintDescriptor createHierarchyWithinDescriptor() {
		return new ConstraintDescriptor(
			HierarchyWithin.class,
			ConstraintType.FILTER,
			ConstraintPropertyType.HIERARCHY,
			"within",
			"This is a constraint.",
			"/link",
			null,
			Set.of(ConstraintDomain.ENTITY),
			null,
			new ConstraintCreator(
				HierarchyWithin.class.getConstructor(
					String.class, FilterConstraint.class,
					HierarchySpecificationFilterConstraint[].class
				),
				List.of(
					new ClassifierParameterDescriptor("referenceName"),
					new ValueParameterDescriptor(
						"ofParent",
						FilterConstraint.class,
						true,
						false
					),
					new ChildParameterDescriptor(
						"with",
						HierarchySpecificationFilterConstraint[].class,
						true,
						ConstraintDomain.DEFAULT,
						true,
						Set.of(),
						Set.of()
					)
				)
			)
		);
	}

	@Nonnull
	@SneakyThrows
	private static ConstraintDescriptor createHierarchyWithinSelfDescriptor() {
		return new ConstraintDescriptor(
			HierarchyWithin.class,
			ConstraintType.FILTER,
			ConstraintPropertyType.HIERARCHY,
			"withinSelf",
			"This is a constraint.",
			"/link",
			null,
			Set.of(ConstraintDomain.ENTITY),
			null,
			new ConstraintCreator(
				HierarchyWithin.class.getConstructor(
					FilterConstraint.class,
					HierarchySpecificationFilterConstraint[].class
				),
				List.of(
					new ValueParameterDescriptor(
						"ofParent",
						FilterConstraint.class,
						true,
						false
					),
					new ChildParameterDescriptor(
						"with",
						HierarchySpecificationFilterConstraint[].class,
						true,
						ConstraintDomain.DEFAULT,
						true,
						Set.of(),
						Set.of()
					)
				),
				new SilentImplicitClassifier()
			)
		);
	}

	private static class UnannotatedConstraint extends AbstractAttributeFilterConstraintLeaf {

		@Nonnull
		@Override
		public FilterConstraint cloneWithArguments(@Nonnull Serializable[] newArguments) {
			//noinspection ReturnOfNull,DataFlowIssue
			return null;
		}
	}

	@ConstraintDefinition(
		name = "something",
		shortDescription = "This is a constraint.",
		userDocsLink = "/link"
	)
	private static class ConstraintWithoutCreator extends AbstractAttributeFilterConstraintLeaf {

		public ConstraintWithoutCreator() {
		}

		@Nonnull
		@Override
		public FilterConstraint cloneWithArguments(@Nonnull Serializable[] newArguments) {
			//noinspection ReturnOfNull,DataFlowIssue
			return null;
		}
	}

	@ConstraintDefinition(
		name = "something",
		shortDescription = "This is a constraint.",
		userDocsLink = "/link"
	)
	private static class ConstraintWithoutType implements Constraint<ConstraintWithoutType> {

		@Nonnull
		@Override
		public String getName() {
			//noinspection ReturnOfNull,DataFlowIssue
			return null;
		}

		@Nonnull
		@Override
		public Class<ConstraintWithoutType> getType() {
			return ConstraintWithoutType.class;
		}

		@Nonnull
		@Override
		public Serializable[] getArguments() {
			return new Serializable[0];
		}

		@Override
		public boolean isApplicable() {
			return false;
		}

		@Override
		public void accept(@Nonnull ConstraintVisitor visitor) {

		}

		@Nonnull
		@Override
		public String toString() {
			//noinspection ReturnOfNull,DataFlowIssue
			return null;
		}

		@Nonnull
		@Override
		public ConstraintWithoutType cloneWithArguments(@Nonnull Serializable[] newArguments) {
			//noinspection ReturnOfNull,DataFlowIssue
			return null;
		}
	}

	@ConstraintDefinition(
		name = "something",
		shortDescription = "This is a constraint.",
		userDocsLink = "/link"
	)
	private static class ConstraintWithoutPropertyType implements FilterConstraint {

		@Nonnull
		@Override
		public String getName() {
			//noinspection ReturnOfNull,DataFlowIssue
			return null;
		}

		@Nonnull
		@Override
		public Class<FilterConstraint> getType() {
			return FilterConstraint.class;
		}

		@Nonnull
		@Override
		public Serializable[] getArguments() {
			return new Serializable[0];
		}

		@Override
		public boolean isApplicable() {
			return false;
		}

		@Override
		public void accept(@Nonnull ConstraintVisitor visitor) {

		}

		@Nonnull
		@Override
		public String toString() {
			//noinspection ReturnOfNull,DataFlowIssue
			return null;
		}

		@Nonnull
		@Override
		public FilterConstraint cloneWithArguments(@Nonnull Serializable[] newArguments) {
			//noinspection ReturnOfNull,DataFlowIssue
			return null;
		}
	}

	@ConstraintDefinition(
		name = "something",
		shortDescription = "This is a constraint.",
		userDocsLink = "/link"
	)
	private static class ConstraintWithConstructorAndFactoryMethod
		extends AbstractAttributeFilterConstraintLeaf {

		@Creator
		public ConstraintWithConstructorAndFactoryMethod(@Nonnull Long value) {
			super(value);
		}

		@Creator(suffix = "default")
		public static ConstraintWithConstructorAndFactoryMethod def() {
			return new ConstraintWithConstructorAndFactoryMethod(0L);
		}

		@Nonnull
		@Override
		public FilterConstraint cloneWithArguments(@Nonnull Serializable[] newArguments) {
			//noinspection ReturnOfNull,DataFlowIssue
			return null;
		}
	}

	@ConstraintDefinition(
		name = "something",
		shortDescription = "This is a constraint.",
		userDocsLink = "/link"
	)
	private static class SimilarConstraintA extends AbstractAttributeFilterConstraintLeaf {

		@Creator(implicitClassifier = "primaryKey")
		public SimilarConstraintA() {
		}

		@Nonnull
		@Override
		public FilterConstraint cloneWithArguments(@Nonnull Serializable[] newArguments) {
			//noinspection ReturnOfNull,DataFlowIssue
			return null;
		}
	}

	@ConstraintDefinition(
		name = "something",
		shortDescription = "This is a constraint.",
		userDocsLink = "/link"
	)
	private static class SimilarConstraintB extends AbstractAttributeFilterConstraintLeaf {

		@Creator(implicitClassifier = "primaryKey")
		public SimilarConstraintB() {
		}

		@Nonnull
		@Override
		public FilterConstraint cloneWithArguments(@Nonnull Serializable[] newArguments) {
			//noinspection ReturnOfNull,DataFlowIssue
			return null;
		}
	}

	@ConstraintDefinition(
		name = "something",
		shortDescription = "This is a constraint.",
		userDocsLink = "/link"
	)
	private static class SimilarConstraintWithSuffixedCreatorsA
		extends AbstractAttributeFilterConstraintLeaf {

		@Creator(implicitClassifier = "primaryKey", suffix = "other")
		public SimilarConstraintWithSuffixedCreatorsA() {
		}

		@Nonnull
		@Override
		public FilterConstraint cloneWithArguments(@Nonnull Serializable[] newArguments) {
			//noinspection ReturnOfNull,DataFlowIssue
			return null;
		}
	}

	@ConstraintDefinition(
		name = "something",
		shortDescription = "This is a constraint.",
		userDocsLink = "/link"
	)
	private static class SimilarConstraintWithSuffixedCreatorsB
		extends AbstractAttributeFilterConstraintLeaf {

		@Creator(implicitClassifier = "primaryKey", suffix = "other")
		public SimilarConstraintWithSuffixedCreatorsB() {
		}

		@Nonnull
		@Override
		public FilterConstraint cloneWithArguments(@Nonnull Serializable[] newArguments) {
			//noinspection ReturnOfNull,DataFlowIssue
			return null;
		}
	}

	@ConstraintDefinition(
		name = "something",
		shortDescription = "This is a constraint.",
		userDocsLink = "/link"
	)
	private static class ConstraintWithSameConditionWithoutClassifier
		extends AbstractAttributeFilterConstraintLeaf {

		@Creator
		public ConstraintWithSameConditionWithoutClassifier() {
		}

		@Nonnull
		@Override
		public FilterConstraint cloneWithArguments(@Nonnull Serializable[] newArguments) {
			//noinspection ReturnOfNull,DataFlowIssue
			return null;
		}
	}

	@ConstraintDefinition(
		name = "something",
		shortDescription = "This is a constraint.",
		userDocsLink = "/link"
	)
	private static class ConstraintWithSameConditionWithClassifier
		extends AbstractAttributeFilterConstraintLeaf {

		@Creator(implicitClassifier = "primaryKey")
		public ConstraintWithSameConditionWithClassifier() {
		}

		@Nonnull
		@Override
		public FilterConstraint cloneWithArguments(@Nonnull Serializable[] newArguments) {
			//noinspection ReturnOfNull,DataFlowIssue
			return null;
		}
	}

	@ConstraintDefinition(
		name = "something",
		shortDescription = "This is a constraint.",
		userDocsLink = "/link"
	)
	private static class ConstraintWithSameConditionWithAndWithoutClassifier
		extends AbstractAttributeFilterConstraintLeaf {

		@Creator()
		public ConstraintWithSameConditionWithAndWithoutClassifier() {
		}

		@Creator
		public ConstraintWithSameConditionWithAndWithoutClassifier(
			@Nonnull @Classifier String key
		) {
		}

		@Nonnull
		@Override
		public FilterConstraint cloneWithArguments(@Nonnull Serializable[] newArguments) {
			//noinspection ReturnOfNull,DataFlowIssue
			return null;
		}
	}

	@ConstraintDefinition(
		name = "something",
		shortDescription = "This is a constraint.",
		userDocsLink = "/link"
	)
	private static class ConstraintWithSameConditionAndDifferentFullNamesOrClassifiersA
		extends AbstractAttributeFilterConstraintLeaf {

		@Creator(suffix = "other")
		public ConstraintWithSameConditionAndDifferentFullNamesOrClassifiersA() {
		}

		@Nonnull
		@Override
		public FilterConstraint cloneWithArguments(@Nonnull Serializable[] newArguments) {
			//noinspection ReturnOfNull,DataFlowIssue
			return null;
		}
	}

	@ConstraintDefinition(
		name = "something",
		shortDescription = "This is a constraint.",
		userDocsLink = "/link"
	)
	private static class ConstraintWithSameConditionAndDifferentFullNamesOrClassifiersB
		extends AbstractAttributeFilterConstraintLeaf {

		@Creator
		public ConstraintWithSameConditionAndDifferentFullNamesOrClassifiersB() {
		}

		@Creator(suffix = "other")
		public ConstraintWithSameConditionAndDifferentFullNamesOrClassifiersB(
			@Nonnull @Classifier String classifier
		) {
		}

		@Nonnull
		@Override
		public FilterConstraint cloneWithArguments(@Nonnull Serializable[] newArguments) {
			//noinspection ReturnOfNull,DataFlowIssue
			return null;
		}
	}

	@ConstraintDefinition(
		name = "something",
		shortDescription = "This is a constraint.",
		userDocsLink = "/link"
	)
	private static class ConstraintWithDuplicateCreators
		extends AbstractAttributeFilterConstraintLeaf {

		@Creator(suffix = "other")
		public ConstraintWithDuplicateCreators() {
		}

		@Creator(suffix = "other")
		public ConstraintWithDuplicateCreators(@Nonnull String value) {
		}

		@Nonnull
		@Override
		public FilterConstraint cloneWithArguments(@Nonnull Serializable[] newArguments) {
			//noinspection ReturnOfNull,DataFlowIssue
			return null;
		}
	}

	@ConstraintDefinition(
		name = "something",
		shortDescription = "This is a constraint.",
		userDocsLink = "/link"
	)
	private static class ConstraintAWithoutSuffix extends AbstractAttributeFilterConstraintLeaf {

		@Creator
		public ConstraintAWithoutSuffix() {
		}

		@Nonnull
		@Override
		public FilterConstraint cloneWithArguments(@Nonnull Serializable[] newArguments) {
			//noinspection ReturnOfNull,DataFlowIssue
			return null;
		}
	}

	@ConstraintDefinition(
		name = "somethingElse",
		shortDescription = "This is a constraint.",
		userDocsLink = "/link"
	)
	private static class ConstraintBWithSuffix extends AbstractAttributeFilterConstraintLeaf {

		@Creator
		public ConstraintBWithSuffix() {
		}

		@Nonnull
		@Override
		public FilterConstraint cloneWithArguments(@Nonnull Serializable[] newArguments) {
			//noinspection ReturnOfNull,DataFlowIssue
			return null;
		}
	}

	@ConstraintDefinition(
		name = "something",
		shortDescription = "This is a constraint.",
		userDocsLink = "/link"
	)
	private static class ConstraintWithMultipleImplicitClassifiers
		extends AbstractAttributeFilterConstraintLeaf {

		@Creator(silentImplicitClassifier = true, implicitClassifier = "primaryKey")
		public ConstraintWithMultipleImplicitClassifiers() {
		}

		@Nonnull
		@Override
		public FilterConstraint cloneWithArguments(@Nonnull Serializable[] newArguments) {
			//noinspection ReturnOfNull,DataFlowIssue
			return null;
		}
	}

	@ConstraintDefinition(
		name = "something",
		shortDescription = "This is a constraint.",
		userDocsLink = "/link"
	)
	private static class ConstraintWithMultipleAdditionalChildren
		extends AbstractAttributeFilterConstraintContainer {

		@Creator
		public ConstraintWithMultipleAdditionalChildren(
			@Nonnull OrderBy orderBy,
			@Nonnull Require require
		) {
		}
	}

	@ConstraintDefinition(
		name = "something",
		shortDescription = "This is a constraint.",
		userDocsLink = "/link"
	)
	private static class ConstraintWithMultipleSameAdditionalChildren
		extends AbstractAttributeFilterConstraintLeaf {

		@Creator
		public ConstraintWithMultipleSameAdditionalChildren(
			@Nonnull Require require,
			@Nonnull Require require2
		) {
		}

		@Nonnull
		@Override
		public FilterConstraint cloneWithArguments(@Nonnull Serializable[] newArguments) {
			//noinspection ReturnOfNull,DataFlowIssue
			return null;
		}
	}

	@ConstraintDefinition(
		name = "something",
		shortDescription = "This is a deprecated constraint.",
		userDocsLink = "/link",
		deprecated = "Use xyz instead."
	)
	private static class DeprecatedConstraint extends AbstractAttributeFilterConstraintLeaf {

		@Creator
		public DeprecatedConstraint() {
		}

		@Nonnull
		@Override
		public FilterConstraint cloneWithArguments(@Nonnull Serializable[] newArguments) {
			//noinspection ReturnOfNull,DataFlowIssue
			return null;
		}
	}

	private abstract static class AbstractAttributeFilterConstraintLeaf
		extends ConstraintLeaf<FilterConstraint>
		implements FilterConstraint, AttributeConstraint<FilterConstraint> {

		protected AbstractAttributeFilterConstraintLeaf(Serializable... arguments) {
			super(arguments);
		}

		@Nonnull
		@Override
		public Class<FilterConstraint> getType() {
			return FilterConstraint.class;
		}

		@Override
		public boolean isApplicable() {
			return isArgumentsNonNull() && getArguments().length > 0;
		}

		@Override
		public void accept(@Nonnull ConstraintVisitor visitor) {
			visitor.visit(this);
		}
	}

	private abstract static class AbstractAttributeFilterConstraintContainer
		extends ConstraintContainer<FilterConstraint>
		implements FilterConstraint, AttributeConstraint<FilterConstraint> {

		@Nonnull
		@Override
		public Class<FilterConstraint> getType() {
			return FilterConstraint.class;
		}

		@Override
		public void accept(@Nonnull ConstraintVisitor visitor) {
			visitor.visit(this);
		}

		@Nonnull
		@Override
		public FilterConstraint getCopyWithNewChildren(
			@Nonnull FilterConstraint[] children,
			@Nonnull Constraint<?>[] additionalChildren
		) {
			//noinspection ReturnOfNull,DataFlowIssue
			return null;
		}

		@Nonnull
		@Override
		public FilterConstraint cloneWithArguments(@Nonnull Serializable[] newArguments) {
			//noinspection ReturnOfNull,DataFlowIssue
			return null;
		}
	}
}
