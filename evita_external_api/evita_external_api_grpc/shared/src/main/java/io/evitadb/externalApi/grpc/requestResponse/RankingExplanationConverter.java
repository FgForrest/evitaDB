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

package io.evitadb.externalApi.grpc.requestResponse;

import io.evitadb.api.requestResponse.extraResult.RankingExplanation;
import io.evitadb.api.requestResponse.extraResult.RankingExplanation.*;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.externalApi.grpc.generated.GrpcEvitaDataType;
import io.evitadb.externalApi.grpc.generated.GrpcEvitaValue;
import io.evitadb.externalApi.grpc.generated.GrpcRankingExplanation;
import io.evitadb.externalApi.grpc.generated.GrpcRankingExplanation.*;
import io.evitadb.externalApi.grpc.generated.GrpcRankingExplanation.GrpcRankingAttributePosition.*;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

import javax.annotation.Nonnull;
import java.io.Serializable;
import java.time.LocalDate;
import java.time.temporal.ChronoField;

import static io.evitadb.externalApi.grpc.dataType.EvitaDataTypesConverter.toBigDecimal;
import static io.evitadb.externalApi.grpc.dataType.EvitaDataTypesConverter.toEvitaValue;
import static io.evitadb.externalApi.grpc.dataType.EvitaDataTypesConverter.toGrpcBigDecimal;
import static io.evitadb.externalApi.grpc.dataType.EvitaDataTypesConverter.toGrpcEvitaValue;
import static io.evitadb.externalApi.grpc.requestResponse.EvitaEnumConverter.*;

/** Translates ranking evidence between the embedded API and the gRPC response. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class RankingExplanationConverter {
	/**
	 * Writes the executed sort's segment outcomes, relevance orderings and page placements.
	 *
	 * @param record record to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	public static GrpcRankingExplanation toGrpcRankingExplanation(@Nonnull RankingExplanation record) {
		return GrpcRankingExplanation.newBuilder()
			.addAllSegments(record.segments().stream().map(RankingExplanationConverter::toGrpcRankingSegment).toList())
			.addAllOrderings(record.orderings().stream()
				.map(RankingExplanationConverter::toGrpcRankingOrdering).toList())
			.addAllEntities(record.entities().stream().map(RankingExplanationConverter::toGrpcRankingEntity).toList())
			.build();
	}

	/**
	 * Restores the executed sort's segment outcomes, relevance orderings and page placements.
	 *
	 * @param message message received from the server
	 * @return the reconstructed record
	 * @throws EvitaInvalidUsageException when the message carries an unrecognized enum value, or an attribute
	 *                                    comparison value of an unknown type, outside the date range or with no
	 *                                    value set
	 */
	@Nonnull
	public static RankingExplanation toRankingExplanation(@Nonnull GrpcRankingExplanation message) {
		return new RankingExplanation(
			message.getSegmentsList().stream().map(RankingExplanationConverter::toRankingSegment).toList(),
			message.getOrderingsList().stream().map(RankingExplanationConverter::toRankingOrdering).toList(),
			message.getEntitiesList().stream().map(RankingExplanationConverter::toRankingEntity).toList()
		);
	}

	/**
	 * Writes execution outcome of one segment in the ordering.
	 *
	 * @param record record to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcRankingSegment toGrpcRankingSegment(@Nonnull RankingSegment record) {
		final GrpcRankingSegment.Builder builder = GrpcRankingSegment.newBuilder()
			.setSegment(record.segment())
			.setOrderBy(record.orderBy())
			.setReached(record.reached())
			.addAllOrderings(record.orderings());
		if (record.filter() != null) {
			builder.setFilter(record.filter());
		}
		if (record.limit() != null) {
			builder.setLimit(record.limit());
		}
		if (record.firstPosition() != null) {
			builder.setFirstPosition(record.firstPosition());
		}
		if (record.entitiesTaken() != null) {
			builder.setEntitiesTaken(record.entitiesTaken());
		}
		if (record.complete() != null) {
			builder.setComplete(record.complete());
		}
		return builder.build();
	}

	/**
	 * Restores execution outcome of one segment in the ordering.
	 *
	 * @param message message received from the server
	 * @return the reconstructed record
	 */
	@Nonnull
	private static RankingSegment toRankingSegment(@Nonnull GrpcRankingSegment message) {
		return new RankingSegment(
			message.getSegment(),
			message.hasFilter() ? message.getFilter() : null,
			message.getOrderBy(),
			message.hasLimit() ? message.getLimit() : null,
			message.getReached(),
			message.hasFirstPosition() ? message.getFirstPosition() : null,
			message.hasEntitiesTaken() ? message.getEntitiesTaken() : null,
			message.hasComplete() ? message.getComplete() : null,
			message.getOrderingsList()
		);
	}

	/**
	 * Writes a planned relevance ordering and its outcome during execution.
	 *
	 * @param record record to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcRankingOrdering toGrpcRankingOrdering(@Nonnull RankingOrdering record) {
		final GrpcRankingOrdering.Builder builder = GrpcRankingOrdering.newBuilder()
			.setOrdering(record.ordering())
			.setPath(record.path())
			.setStatus(toGrpcRankingOrderingStatus(record.status()))
			.addAllSources(record.sources())
			.addAllSteps(record.steps().stream().map(RankingExplanationConverter::toGrpcRankingStep).toList());
		if (record.segment() != null) {
			builder.setSegment(record.segment());
		}
		return builder.build();
	}

	/**
	 * Restores a planned relevance ordering and its outcome during execution.
	 *
	 * @param message message received from the server
	 * @return the reconstructed record
	 */
	@Nonnull
	private static RankingOrdering toRankingOrdering(@Nonnull GrpcRankingOrdering message) {
		return new RankingOrdering(
			message.getOrdering(),
			message.getPath(),
			toRankingOrderingStatus(message.getStatus()),
			message.hasSegment() ? message.getSegment() : null,
			message.getSourcesList(),
			message.getStepsList().stream().map(RankingExplanationConverter::toRankingStep).toList()
		);
	}

	/**
	 * Writes scoring performed by one step of a relevance ordering.
	 *
	 * @param record record to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcRankingStep toGrpcRankingStep(@Nonnull RankingStep record) {
		final GrpcRankingStep.Builder builder = GrpcRankingStep.newBuilder()
			.setKind(toGrpcRankingStepKind(record.kind()));
		if (record.entitiesIn() != null) {
			builder.setEntitiesIn(record.entitiesIn());
		}
		if (record.entitiesOut() != null) {
			builder.setEntitiesOut(record.entitiesOut());
		}
		if (record.policy() != null) {
			builder.setPolicy(toGrpcRankingTextPolicy(record.policy()));
		}
		return builder.build();
	}

	/**
	 * Restores scoring performed by one step of a relevance ordering.
	 *
	 * @param message message received from the server
	 * @return the reconstructed record
	 */
	@Nonnull
	private static RankingStep toRankingStep(@Nonnull GrpcRankingStep message) {
		return new RankingStep(
			toRankingStepKind(message.getKind()),
			message.hasEntitiesIn() ? message.getEntitiesIn() : null,
			message.hasEntitiesOut() ? message.getEntitiesOut() : null,
			message.hasPolicy() ? toTextPolicy(message.getPolicy()) : null
		);
	}

	/**
	 * Writes weights and strength composition used by a text scoring step.
	 *
	 * @param record record to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcRankingTextPolicy toGrpcRankingTextPolicy(@Nonnull TextPolicy record) {
		return GrpcRankingTextPolicy.newBuilder()
			.setOtherPlacesShare(toGrpcBigDecimal(record.otherPlacesShare()))
			.setReferenceTargetFactor(toGrpcBigDecimal(record.referenceTargetFactor()))
			.addAllPlaces(record.places().stream().map(RankingExplanationConverter::toGrpcRankingPolicyPlace).toList())
			.build();
	}

	/**
	 * Restores weights and strength composition used by a text scoring step.
	 *
	 * @param message message received from the server
	 * @return the reconstructed record
	 */
	@Nonnull
	private static TextPolicy toTextPolicy(@Nonnull GrpcRankingTextPolicy message) {
		return new TextPolicy(
			toBigDecimal(message.getOtherPlacesShare()),
			toBigDecimal(message.getReferenceTargetFactor()),
			message.getPlacesList().stream().map(RankingExplanationConverter::toPolicyPlace).toList()
		);
	}

	/**
	 * Writes effective weighting of a field searched by the relevance ordering.
	 *
	 * @param record record to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcRankingPolicyPlace toGrpcRankingPolicyPlace(@Nonnull PolicyPlace record) {
		final GrpcRankingPolicyPlace.Builder builder = GrpcRankingPolicyPlace.newBuilder()
			.setSource(record.source())
			.setKind(toGrpcFulltextFieldKind(record.kind()))
			.setName(record.name())
			.setWeightFrom(toGrpcRankingWeightOrigin(record.weightFrom()));
		if (record.place() != null) {
			builder.setPlace(record.place());
		}
		if (record.through() != null) {
			builder.setThrough(record.through());
		}
		if (record.reference() != null) {
			builder.setReference(record.reference());
		}
		if (record.weight() != null) {
			builder.setWeight(toGrpcBigDecimal(record.weight()));
		}
		return builder.build();
	}

	/**
	 * Restores effective weighting of a field searched by the relevance ordering.
	 *
	 * @param message message received from the server
	 * @return the reconstructed record
	 */
	@Nonnull
	private static PolicyPlace toPolicyPlace(@Nonnull GrpcRankingPolicyPlace message) {
		return new PolicyPlace(
			message.getSource(),
			message.hasPlace() ? message.getPlace() : null,
			message.hasThrough() ? message.getThrough() : null,
			toFulltextFieldKind(message.getKind()),
			message.hasReference() ? message.getReference() : null,
			message.getName(),
			message.hasWeight() ? toBigDecimal(message.getWeight()) : null,
			toRankingWeightOrigin(message.getWeightFrom())
		);
	}

	/**
	 * Writes global position and available sorter evidence for one entity on the returned page.
	 *
	 * @param record record to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcRankingEntity toGrpcRankingEntity(@Nonnull RankingEntity record) {
		final GrpcRankingEntity.Builder builder = GrpcRankingEntity.newBuilder()
			.setPrimaryKey(record.primaryKey())
			.setPosition(record.position());
		if (record.segment() != null) {
			builder.setSegment(record.segment());
		}
		if (record.ordering() != null) {
			builder.setOrdering(record.ordering());
		}
		if (record.attribute() != null) {
			builder.setAttribute(toGrpcRankingAttributePosition(record.attribute()));
		}
		if (record.text() != null) {
			builder.setText(toGrpcRankingTextRank(record.text()));
		}
		return builder.build();
	}

	/**
	 * Restores global position and available sorter evidence for one entity on the returned page.
	 *
	 * @param message message received from the server
	 * @return the reconstructed record
	 */
	@Nonnull
	private static RankingEntity toRankingEntity(@Nonnull GrpcRankingEntity message) {
		return new RankingEntity(
			message.getPrimaryKey(),
			message.getPosition(),
			message.hasSegment() ? message.getSegment() : null,
			message.hasOrdering() ? message.getOrdering() : null,
			message.hasAttribute() ? toAttributePosition(message.getAttribute()) : null,
			message.hasText() ? toTextRank(message.getText()) : null
		);
	}

	/**
	 * Writes position and comparison value in a natural entity attribute order.
	 *
	 * @param record record to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcRankingAttributePosition toGrpcRankingAttributePosition(@Nonnull AttributePosition record) {
		final GrpcRankingAttributePosition.Builder builder = GrpcRankingAttributePosition.newBuilder()
			.setName(record.name())
			.setPosition(record.position());
		final Serializable value = record.value();
		if (value != null) {
			builder.setValue(toGrpcRankingAttributeValue(value));
		}
		return builder.build();
	}

	/**
	 * Restores position and comparison value in a natural entity attribute order.
	 *
	 * @param message message received from the server
	 * @return the reconstructed record
	 */
	@Nonnull
	private static AttributePosition toAttributePosition(@Nonnull GrpcRankingAttributePosition message) {
		return new AttributePosition(
			message.getName(),
			message.getPosition(),
			message.hasValue() ? toAttributeValue(message.getValue()) : null
		);
	}

	/**
	 * Writes comparison keys using the standard value encoding or an exact local date.
	 *
	 * @param value stored comparison key
	 * @return the typed comparison key on the wire
	 */
	@Nonnull
	private static GrpcRankingAttributeValue toGrpcRankingAttributeValue(@Nonnull Serializable value) {
		final GrpcRankingAttributeValue.Builder builder = GrpcRankingAttributeValue.newBuilder();
		if (value instanceof LocalDate date) {
			// The standard Timestamp conversion treats the protobuf date boundaries as sentinels.
			builder.setLocalDateEpochDay(date.toEpochDay());
		} else {
			builder.setEvitaValue(toGrpcEvitaValue(value));
		}
		return builder.build();
	}

	/**
	 * Restores the exact comparison key and its Java type.
	 *
	 * @param value typed comparison key received in the response
	 * @return the stored comparison key
	 * @throws EvitaInvalidUsageException when the peer sends a present value without a known representation
	 */
	@Nonnull
	private static Serializable toAttributeValue(@Nonnull GrpcRankingAttributeValue value) {
		return switch (value.getKeyCase()) {
			case EVITAVALUE -> {
				final GrpcEvitaValue evitaValue = value.getEvitaValue();
				if (evitaValue.getType() == GrpcEvitaDataType.UNRECOGNIZED) {
					throw new EvitaInvalidUsageException(
						"Unrecognized remote ranking attribute value type: " + evitaValue.getTypeValue()
					);
				}
				yield toEvitaValue(evitaValue);
			}
			case LOCALDATEEPOCHDAY -> {
				final long epochDay = value.getLocalDateEpochDay();
				if (!ChronoField.EPOCH_DAY.range().isValidValue(epochDay)) {
					throw new EvitaInvalidUsageException("Remote ranking attribute date is out of range: " + epochDay);
				}
				yield LocalDate.ofEpochDay(epochDay);
			}
			case KEY_NOT_SET -> throw new EvitaInvalidUsageException("Missing remote ranking attribute value.");
		};
	}

	/**
	 * Writes local rank and score in the relevance ordering that placed an entity.
	 *
	 * @param record record to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcRankingTextRank toGrpcRankingTextRank(@Nonnull TextRank record) {
		return GrpcRankingTextRank.newBuilder()
			.setRank(record.rank())
			.setQuality(toGrpcRankingTextQuality(record.quality()))
			.setStrength(toGrpcRankingTextStrength(record.strength()))
			.build();
	}

	/**
	 * Restores local rank and score in the relevance ordering that placed an entity.
	 *
	 * @param message message received from the server
	 * @return the reconstructed record
	 */
	@Nonnull
	private static TextRank toTextRank(@Nonnull GrpcRankingTextRank message) {
		return new TextRank(
			message.getRank(),
			toTextQuality(message.getQuality()),
			toTextStrength(message.getStrength())
		);
	}

	/**
	 * Writes winning quality lanes used to compare results before comparing strength.
	 *
	 * @param record record to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcRankingTextQuality toGrpcRankingTextQuality(@Nonnull TextQuality record) {
		final GrpcRankingTextQuality.Builder builder = GrpcRankingTextQuality.newBuilder()
			.setWordsMatched(record.wordsMatched())
			.setTypoDistance(record.typoDistance())
			.setInexactWords(record.inexactWords())
			.addAllSources(record.sources())
			.addAllWords(record.words().stream().map(RankingExplanationConverter::toGrpcRankingWordMatch).toList());
		if (record.wordsAsked() != null) {
			builder.setWordsAsked(record.wordsAsked());
		}
		return builder.build();
	}

	/**
	 * Restores winning quality lanes used to compare results before comparing strength.
	 *
	 * @param message message received from the server
	 * @return the reconstructed record
	 */
	@Nonnull
	private static TextQuality toTextQuality(@Nonnull GrpcRankingTextQuality message) {
		return new TextQuality(
			message.getWordsMatched(),
			message.hasWordsAsked() ? message.getWordsAsked() : null,
			message.getTypoDistance(),
			message.getInexactWords(),
			message.getSourcesList(),
			message.getWordsList().stream().map(RankingExplanationConverter::toWordMatch).toList()
		);
	}

	/**
	 * Writes how one retained query word matched the entity.
	 *
	 * @param record record to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcRankingWordMatch toGrpcRankingWordMatch(@Nonnull WordMatch record) {
		final GrpcRankingWordMatch.Builder builder = GrpcRankingWordMatch.newBuilder()
			.setWord(record.word())
			.setText(record.text());
		if (record.kind() != null) {
			builder.setKind(toGrpcFulltextTermExactness(record.kind()));
		}
		if (record.distance() != null) {
			builder.setDistance(record.distance());
		}
		return builder.build();
	}

	/**
	 * Restores how one retained query word matched the entity.
	 *
	 * @param message message received from the server
	 * @return the reconstructed record
	 */
	@Nonnull
	private static WordMatch toWordMatch(@Nonnull GrpcRankingWordMatch message) {
		return new WordMatch(
			message.getWord(),
			message.getText(),
			message.hasKind() ? toFulltextTermExactness(message.getKind()) : null,
			message.hasDistance() ? message.getDistance() : null
		);
	}

	/**
	 * Writes strength used to break quality ties, with the inputs to its calculation.
	 *
	 * @param record record to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcRankingTextStrength toGrpcRankingTextStrength(@Nonnull TextStrength record) {
		return GrpcRankingTextStrength.newBuilder()
			.setTotal(toGrpcBigDecimal(record.total()))
			.setBest(toGrpcBigDecimal(record.best()))
			.setOthers(toGrpcBigDecimal(record.others()))
			.addAllSources(record.sources().stream()
				.map(RankingExplanationConverter::toGrpcRankingSourceStrength).toList())
			.build();
	}

	/**
	 * Restores strength used to break quality ties, with the inputs to its calculation.
	 *
	 * @param message message received from the server
	 * @return the reconstructed record
	 */
	@Nonnull
	private static TextStrength toTextStrength(@Nonnull GrpcRankingTextStrength message) {
		return new TextStrength(
			toBigDecimal(message.getTotal()),
			toBigDecimal(message.getBest()),
			toBigDecimal(message.getOthers()),
			message.getSourcesList().stream().map(RankingExplanationConverter::toSourceStrength).toList()
		);
	}

	/**
	 * Writes strength contributed by one independent scoring slot.
	 *
	 * @param record record to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcRankingSourceStrength toGrpcRankingSourceStrength(@Nonnull SourceStrength record) {
		final GrpcRankingSourceStrength.Builder builder = GrpcRankingSourceStrength.newBuilder()
			.addAllSources(record.sources())
			.setStrength(toGrpcBigDecimal(record.strength()))
			.setBest(record.best())
			.setMaskedOut(record.maskedOut())
			.addAllPlaces(record.places().stream()
				.map(RankingExplanationConverter::toGrpcRankingPlaceStrength).toList());
		if (record.beforeReferenceFactor() != null) {
			builder.setBeforeReferenceFactor(toGrpcBigDecimal(record.beforeReferenceFactor()));
		}
		return builder.build();
	}

	/**
	 * Restores strength contributed by one independent scoring slot.
	 *
	 * @param message message received from the server
	 * @return the reconstructed record
	 */
	@Nonnull
	private static SourceStrength toSourceStrength(@Nonnull GrpcRankingSourceStrength message) {
		return new SourceStrength(
			message.getSourcesList(),
			toBigDecimal(message.getStrength()),
			message.getBest(),
			message.hasBeforeReferenceFactor() ? toBigDecimal(message.getBeforeReferenceFactor()) : null,
			message.getMaskedOut(),
			message.getPlacesList().stream().map(RankingExplanationConverter::toPlaceStrength).toList()
		);
	}

	/**
	 * Writes strength and term hits at one searched place.
	 *
	 * @param record record to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcRankingPlaceStrength toGrpcRankingPlaceStrength(@Nonnull PlaceStrength record) {
		final GrpcRankingPlaceStrength.Builder builder = GrpcRankingPlaceStrength.newBuilder()
			.setRaw(record.raw())
			.setUnits(toGrpcBigDecimal(record.units()))
			.setSaturated(record.saturated())
			.addAllTerms(record.terms().stream().map(RankingExplanationConverter::toGrpcRankingPlaceTerm).toList());
		if (record.place() != null) {
			builder.setPlace(record.place());
		}
		if (record.weight() != null) {
			builder.setWeight(toGrpcBigDecimal(record.weight()));
		}
		return builder.build();
	}

	/**
	 * Restores strength and term hits at one searched place.
	 *
	 * @param message message received from the server
	 * @return the reconstructed record
	 */
	@Nonnull
	private static PlaceStrength toPlaceStrength(@Nonnull GrpcRankingPlaceStrength message) {
		return new PlaceStrength(
			message.hasPlace() ? message.getPlace() : null,
			message.getRaw(),
			message.hasWeight() ? toBigDecimal(message.getWeight()) : null,
			toBigDecimal(message.getUnits()),
			message.getSaturated(),
			message.getTermsList().stream().map(RankingExplanationConverter::toPlaceTerm).toList()
		);
	}

	/**
	 * Writes a term that hit this place for one retained query word.
	 *
	 * @param record record to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcRankingPlaceTerm toGrpcRankingPlaceTerm(@Nonnull PlaceTerm record) {
		return GrpcRankingPlaceTerm.newBuilder()
			.setWord(record.word())
			.setTerm(record.term())
			.setImpact(record.impact())
			.setWinner(record.winner())
			.build();
	}

	/**
	 * Restores a term that hit this place for one retained query word.
	 *
	 * @param message message received from the server
	 * @return the reconstructed record
	 */
	@Nonnull
	private static PlaceTerm toPlaceTerm(@Nonnull GrpcRankingPlaceTerm message) {
		return new PlaceTerm(
			message.getWord(),
			message.getTerm(),
			message.getImpact(),
			message.getWinner()
		);
	}
}
