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


package io.evitadb.externalApi.grpc.requestResponse.schema;

import io.evitadb.api.requestResponse.schema.analysis.AnalysisStep;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.externalApi.grpc.dataType.EvitaDataTypesConverter;
import io.evitadb.externalApi.grpc.generated.GrpcAnalysisStep;
import io.evitadb.externalApi.grpc.generated.GrpcEvitaValue;
import io.evitadb.utils.CollectionUtils;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.Serializable;
import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Converts ordered declarative analysis steps without consulting index policies or executing the steps.
 * Named parameter values retain their evitaDB types through the generic value converter, except primitive arrays:
 * the generic converter decodes those as boxed arrays, so their names travel in the step's
 * `primitiveArrayParameters` field and the decoder restores the primitive component type.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class AnalysisStepConverter {

	/**
	 * Converts wire descriptions in encounter order. An absent repeated field produces an empty declaration.
	 *
	 * @param steps wire descriptions
	 * @return ordered, immutable step descriptions
	 */
	@Nonnull
	public static List<AnalysisStep> toAnalysisSteps(@Nonnull List<GrpcAnalysisStep> steps) {
		final List<AnalysisStep> result = new ArrayList<>(steps.size());
		for (final GrpcAnalysisStep step : steps) {
			result.add(toAnalysisStep(step));
		}
		return List.copyOf(result);
	}

	/**
	 * Converts a mutation's nullable declaration. Empty wire lists represent both null and empty declarations.
	 *
	 * @param steps mutation descriptions, or null for no normalization
	 * @return wire descriptions in declared order
	 */
	@Nonnull
	public static List<GrpcAnalysisStep> toGrpcAnalysisSteps(@Nullable AnalysisStep[] steps) {
		return steps == null ? List.of() : toGrpcAnalysisSteps(Arrays.asList(steps));
	}

	/**
	 * Converts a schema's declared chain, preserving order and sorting parameter names for deterministic output.
	 *
	 * @param steps declared schema descriptions
	 * @return wire descriptions
	 */
	@Nonnull
	public static List<GrpcAnalysisStep> toGrpcAnalysisSteps(@Nonnull List<AnalysisStep> steps) {
		final List<GrpcAnalysisStep> result = new ArrayList<>(steps.size());
		for (final AnalysisStep step : steps) {
			result.add(toGrpcAnalysisStep(step));
		}
		return result;
	}

	/**
	 * Decodes the step name and its typed parameters from one wire description.
	 *
	 * @param step the wire description of an analysis step
	 * @return the declarative analysis step
	 */
	@Nonnull
	static AnalysisStep toAnalysisStep(@Nonnull GrpcAnalysisStep step) {
		final Map<String, Serializable> parameters =
			CollectionUtils.createLinkedHashMap(step.getParametersCount());
		step.getParametersMap().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(
			entry -> parameters.put(entry.getKey(),
				step.hasPrimitiveArrayParameters() &&
					step.getPrimitiveArrayParameters().getNamesList().contains(entry.getKey())
					? toPrimitiveArray(entry.getValue())
					: EvitaDataTypesConverter.toEvitaValue(entry.getValue()))
		);
		return AnalysisStep.of(step.getStep(), parameters);
	}

	/**
	 * Encodes one declared step, sorting parameters by name for deterministic output and naming every primitive-array
	 * parameter so that the decoder can restore its component type.
	 *
	 * @param step the declared analysis step
	 * @return the step name and typed parameters on the wire
	 */
	@Nonnull
	static GrpcAnalysisStep toGrpcAnalysisStep(@Nonnull AnalysisStep step) {
		final GrpcAnalysisStep.Builder builder = GrpcAnalysisStep.newBuilder().setStep(step.name());
		step.parameters().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(
			entry -> {
				final Serializable value = entry.getValue();
				builder.putParameters(entry.getKey(), EvitaDataTypesConverter.toGrpcEvitaValue(value));
				final Class<?> componentType = value.getClass().getComponentType();
				if (componentType != null && componentType.isPrimitive()) {
					builder.getPrimitiveArrayParametersBuilder().addNames(entry.getKey());
				}
			}
		);
		return builder.build();
	}

	/**
	 * Restores a primitive array from the shared value representation and the step's declaration metadata.
	 *
	 * @param value value marked as a primitive-array parameter
	 * @return the decoded array with its primitive component type
	 */
	@Nonnull
	private static Serializable toPrimitiveArray(@Nonnull GrpcEvitaValue value) {
		final Class<?> componentType = switch (value.getType()) {
			case BOOLEAN_ARRAY -> boolean.class;
			case BYTE_ARRAY -> byte.class;
			case SHORT_ARRAY -> short.class;
			case INTEGER_ARRAY -> int.class;
			case LONG_ARRAY -> long.class;
			case CHARACTER_ARRAY -> char.class;
			default -> throw new EvitaInvalidUsageException(
				"Analysis step parameter type " + value.getType() + " has no primitive array representation."
			);
		};
		final Object[] boxed = (Object[]) EvitaDataTypesConverter.toEvitaValue(value);
		final Serializable primitive = (Serializable) Array.newInstance(componentType, boxed.length);
		for (int i = 0; i < boxed.length; i++) {
			Array.set(primitive, i, boxed[i]);
		}
		return primitive;
	}
}
