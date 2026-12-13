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

import io.evitadb.api.requestResponse.extraResult.EntityExplanation;
import io.evitadb.api.requestResponse.extraResult.EntityExplanation.*;
import io.evitadb.exception.EvitaInvalidUsageException;
import io.evitadb.exception.GenericEvitaInternalError;
import io.evitadb.externalApi.grpc.generated.GrpcEntityExplanation;
import io.evitadb.externalApi.grpc.generated.GrpcEntityExplanation.*;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

import javax.annotation.Nonnull;

import static io.evitadb.externalApi.grpc.dataType.EvitaDataTypesConverter.toBigDecimal;
import static io.evitadb.externalApi.grpc.dataType.EvitaDataTypesConverter.toGrpcBigDecimal;
import static io.evitadb.externalApi.grpc.requestResponse.EvitaEnumConverter.*;

/** Translates named-key query diagnostics between the embedded API and the gRPC response. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class EntityExplanationConverter {
	/**
	 * Writes the diagnostics for named primary keys.
	 *
	 * @param record record to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	public static GrpcEntityExplanation toGrpcEntityExplanation(@Nonnull EntityExplanation record) {
		return GrpcEntityExplanation.newBuilder()
			.addAllEntities(record.entities().stream()
				.map(EntityExplanationConverter::toGrpcExplainedEntity).toList())
			.build();
	}

	/**
	 * Restores the diagnostics for named primary keys.
	 *
	 * @param message message received from the server
	 * @return the reconstructed record
	 * @throws EvitaInvalidUsageException when the message carries an unknown or unrecognized enum value
	 * @throws GenericEvitaInternalError when the message breaks an invariant the record constructors check, for example
	 *                                   a rank without a score
	 */
	@Nonnull
	public static EntityExplanation toEntityExplanation(@Nonnull GrpcEntityExplanation message) {
		return new EntityExplanation(
			message.getEntitiesList().stream()
				.map(EntityExplanationConverter::toExplainedEntity).toList()
		);
	}

	/**
	 * Writes the outcome and evidence for one key.
	 *
	 * @param record record to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcEntityExplanationExplainedEntity toGrpcExplainedEntity(@Nonnull ExplainedEntity record) {
		final GrpcEntityExplanationExplainedEntity.Builder builder =
			GrpcEntityExplanationExplainedEntity.newBuilder()
				.setPrimaryKey(record.primaryKey())
				.setState(toGrpcEntityExplanationEntityState(record.state()))
				.addAllExcludedBy(record.excludedBy().stream()
					.map(EntityExplanationConverter::toGrpcExcludingConstraint).toList())
				.addAllNotTakenBy(record.notTakenBy().stream()
					.map(EntityExplanationConverter::toGrpcNotTakenBy).toList())
				.addAllOrderings(record.orderings().stream()
					.map(EntityExplanationConverter::toGrpcOrderingRank).toList())
				.addAllTextSources(record.textSources().stream()
					.map(EntityExplanationConverter::toGrpcTextSource).toList());
		if (record.scope() != null) {
			builder.setScope(toGrpcScope(record.scope()));
		}
		if (record.position() != null) {
			builder.setPosition(record.position());
		}
		if (record.takenBy() != null) {
			builder.setTakenBy(record.takenBy());
		}
		return builder.build();
	}

	/**
	 * Restores the outcome and evidence for one key.
	 *
	 * @param message message received from the server
	 * @return the reconstructed record
	 */
	@Nonnull
	private static ExplainedEntity toExplainedEntity(@Nonnull GrpcEntityExplanationExplainedEntity message) {
		return new ExplainedEntity(
			message.getPrimaryKey(),
			toEntityState(message.getState()),
			message.hasScope() ? toScope(message.getScope()) : null,
			message.hasPosition() ? message.getPosition() : null,
			message.getExcludedByList().stream()
				.map(EntityExplanationConverter::toExcludingConstraint).toList(),
			message.hasTakenBy() ? message.getTakenBy() : null,
			message.getNotTakenByList().stream()
				.map(EntityExplanationConverter::toNotTakenBy).toList(),
			message.getOrderingsList().stream()
				.map(EntityExplanationConverter::toOrderingRank).toList(),
			message.getTextSourcesList().stream()
				.map(EntityExplanationConverter::toTextSource).toList()
		);
	}

	/**
	 * Writes one search outcome and its evidence.
	 *
	 * @param record record to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcEntityExplanationTextSource toGrpcTextSource(@Nonnull TextSource record) {
		final GrpcEntityExplanationTextSource.Builder builder =
			GrpcEntityExplanationTextSource.newBuilder()
				.setSource(record.source())
				.setPath(record.path())
				.setText(record.text())
				.setStatus(toGrpcEntityExplanationTextSourceStatus(record.status()))
				.addAllWords(record.words().stream()
					.map(EntityExplanationConverter::toGrpcSourceWord).toList())
				.addAllOutdatedPlaces(record.outdatedPlaces().stream()
					.map(EntityExplanationConverter::toGrpcTextPlace).toList());
		if (record.emptyReason() != null) {
			builder.setEmptyReason(toGrpcEmptyReason(record.emptyReason()));
		}
		return builder.build();
	}

	/**
	 * Restores one search outcome and its evidence.
	 *
	 * @param message message received from the server
	 * @return the reconstructed record
	 */
	@Nonnull
	private static TextSource toTextSource(@Nonnull GrpcEntityExplanationTextSource message) {
		return new TextSource(
			message.getSource(),
			message.getPath(),
			message.getText(),
			toTextSourceStatus(message.getStatus()),
			message.hasEmptyReason() ? toEmptyReason(message.getEmptyReason()) : null,
			message.getWordsList().stream()
				.map(EntityExplanationConverter::toSourceWord).toList(),
			message.getOutdatedPlacesList().stream()
				.map(EntityExplanationConverter::toTextPlace).toList()
		);
	}

	/**
	 * Writes the evidence for one query word.
	 *
	 * @param record record to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcEntityExplanationSourceWord toGrpcSourceWord(@Nonnull SourceWord record) {
		final GrpcEntityExplanationSourceWord.Builder builder =
			GrpcEntityExplanationSourceWord.newBuilder()
				.setWord(record.word())
				.setText(record.text())
				.addAllWouldHaveMatched(record.wouldHaveMatched().stream()
					.map(EntityExplanationConverter::toGrpcCutTerm).toList())
				.addAllStoredText(record.storedText().stream()
					.map(EntityExplanationConverter::toGrpcPlaceText).toList())
				.addAllOmittedTargets(record.omittedTargets().stream()
					.map(EntityExplanationConverter::toGrpcOmittedTargets).toList());
		if (record.matchedAs() != null) {
			builder.setMatchedAs(toGrpcFulltextTermExactness(record.matchedAs()));
		}
		return builder.build();
	}

	/**
	 * Restores the evidence for one query word.
	 *
	 * @param message message received from the server
	 * @return the reconstructed record
	 */
	@Nonnull
	private static SourceWord toSourceWord(@Nonnull GrpcEntityExplanationSourceWord message) {
		return new SourceWord(
			message.getWord(),
			message.getText(),
			message.hasMatchedAs() ? toFulltextTermExactness(message.getMatchedAs()) : null,
			message.getWouldHaveMatchedList().stream()
				.map(EntityExplanationConverter::toCutTerm).toList(),
			message.getStoredTextList().stream()
				.map(EntityExplanationConverter::toPlaceText).toList(),
			message.getOmittedTargetsList().stream()
				.map(EntityExplanationConverter::toOmittedTargets).toList()
		);
	}

	/**
	 * Writes the terms compared from a searched field.
	 *
	 * @param record record to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcEntityExplanationPlaceText toGrpcPlaceText(@Nonnull PlaceText record) {
		final GrpcEntityExplanationPlaceText.Builder builder =
			GrpcEntityExplanationPlaceText.newBuilder()
				.setPlace(toGrpcTextPlace(record.place()))
				.addAllTerms(record.terms())
				.setOmittedTerms(record.omittedTerms());
		if (record.target() != null) {
			builder.setTarget(record.target());
		}
		return builder.build();
	}

	/**
	 * Restores the terms compared from a searched field.
	 *
	 * @param message message received from the server
	 * @return the reconstructed record
	 */
	@Nonnull
	private static PlaceText toPlaceText(@Nonnull GrpcEntityExplanationPlaceText message) {
		return new PlaceText(
			toTextPlace(message.getPlace()),
			message.hasTarget() ? message.getTarget() : null,
			message.getTermsList(),
			message.getOmittedTerms()
		);
	}

	/**
	 * Writes the target count beyond the comparison cap for one reference.
	 *
	 * @param record record to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcEntityExplanationOmittedTargets toGrpcOmittedTargets(@Nonnull OmittedTargets record) {
		return GrpcEntityExplanationOmittedTargets.newBuilder()
			.setReference(record.reference())
			.setCount(record.count())
			.build();
	}

	/**
	 * Restores the target count beyond the comparison cap for one reference.
	 *
	 * @param message message received from the server
	 * @return the reconstructed record
	 */
	@Nonnull
	private static OmittedTargets toOmittedTargets(@Nonnull GrpcEntityExplanationOmittedTargets message) {
		return new OmittedTargets(
			message.getReference(),
			message.getCount()
		);
	}

	/**
	 * Writes one cut expansion that would have matched.
	 *
	 * @param record record to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcEntityExplanationCutTerm toGrpcCutTerm(@Nonnull CutTerm record) {
		return GrpcEntityExplanationCutTerm.newBuilder()
			.setPart(record.part())
			.setTerm(record.term())
			.setKind(toGrpcFulltextTermExactness(record.kind()))
			.setDistance(record.distance())
			.setFate(toGrpcTermFate(record.fate()))
			.build();
	}

	/**
	 * Restores one cut expansion that would have matched.
	 *
	 * @param message message received from the server
	 * @return the reconstructed record
	 */
	@Nonnull
	private static CutTerm toCutTerm(@Nonnull GrpcEntityExplanationCutTerm message) {
		return new CutTerm(
			message.getPart(),
			message.getTerm(),
			toFulltextTermExactness(message.getKind()),
			message.getDistance(),
			toTermFate(message.getFate())
		);
	}

	/**
	 * Writes the identity of an indexed field.
	 *
	 * @param record record to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcEntityExplanationTextPlace toGrpcTextPlace(@Nonnull TextPlace record) {
		final GrpcEntityExplanationTextPlace.Builder builder =
			GrpcEntityExplanationTextPlace.newBuilder()
				.setKind(toGrpcFulltextFieldKind(record.kind()))
				.setName(record.name());
		if (record.reference() != null) {
			builder.setReference(record.reference());
		}
		if (record.composedThrough() != null) {
			builder.setComposedThrough(record.composedThrough());
		}
		return builder.build();
	}

	/**
	 * Restores the identity of an indexed field.
	 *
	 * @param message message received from the server
	 * @return the reconstructed record
	 */
	@Nonnull
	private static TextPlace toTextPlace(@Nonnull GrpcEntityExplanationTextPlace message) {
		return new TextPlace(
			toFulltextFieldKind(message.getKind()),
			message.hasReference() ? message.getReference() : null,
			message.getName(),
			message.hasComposedThrough() ? message.getComposedThrough() : null
		);
	}

	/**
	 * Writes one reason a segment left the key behind.
	 *
	 * @param record record to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcEntityExplanationNotTakenBy toGrpcNotTakenBy(@Nonnull NotTakenBy record) {
		final GrpcEntityExplanationNotTakenBy.Builder builder =
			GrpcEntityExplanationNotTakenBy.newBuilder()
				.setSegment(record.segment())
				.setReason(toGrpcEntityExplanationNotTakenReason(record.reason()));
		if (record.sortable() != null) {
			builder.setSortable(record.sortable());
		}
		return builder.build();
	}

	/**
	 * Restores one reason a segment left the key behind.
	 *
	 * @param message message received from the server
	 * @return the reconstructed record
	 */
	@Nonnull
	private static NotTakenBy toNotTakenBy(@Nonnull GrpcEntityExplanationNotTakenBy message) {
		return new NotTakenBy(
			message.getSegment(),
			toNotTakenReason(message.getReason()),
			message.hasSortable() ? message.getSortable() : null
		);
	}

	/**
	 * Writes the evidence from one relevance ordering.
	 *
	 * @param record record to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcEntityExplanationOrderingRank toGrpcOrderingRank(@Nonnull OrderingRank record) {
		final GrpcEntityExplanationOrderingRank.Builder builder =
			GrpcEntityExplanationOrderingRank.newBuilder()
				.setOrdering(record.ordering())
				.setStatus(toGrpcRankingOrderingStatus(record.status()))
				.setReceived(record.received())
				.setCandidate(record.candidate())
				.setHandedOn(record.handedOn());
		if (record.segment() != null) {
			builder.setSegment(record.segment());
		}
		if (record.rank() != null) {
			builder.setRank(record.rank());
		}
		if (record.position() != null) {
			builder.setPosition(record.position());
		}
		if (record.score() != null) {
			builder.setScore(toGrpcTextScore(record.score()));
		}
		if (record.takenBy() != null) {
			builder.setTakenBy(record.takenBy());
		}
		if (record.lastOnPage() != null) {
			builder.setLastOnPage(toGrpcLastOnPage(record.lastOnPage()));
		}
		return builder.build();
	}

	/**
	 * Restores the evidence from one relevance ordering.
	 *
	 * @param message message received from the server
	 * @return the reconstructed record
	 */
	@Nonnull
	private static OrderingRank toOrderingRank(@Nonnull GrpcEntityExplanationOrderingRank message) {
		return new OrderingRank(
			message.getOrdering(),
			message.hasSegment() ? message.getSegment() : null,
			toRankingOrderingStatus(message.getStatus()),
			message.getReceived(),
			message.getCandidate(),
			message.getHandedOn(),
			message.hasRank() ? message.getRank() : null,
			message.hasPosition() ? message.getPosition() : null,
			message.hasScore() ? toTextScore(message.getScore()) : null,
			message.hasTakenBy() ? message.getTakenBy() : null,
			message.hasLastOnPage() ? toLastOnPage(message.getLastOnPage()) : null
		);
	}

	/**
	 * Writes the quality and exact strength of one rank.
	 *
	 * @param record record to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcEntityExplanationTextScore toGrpcTextScore(@Nonnull TextScore record) {
		return GrpcEntityExplanationTextScore.newBuilder()
			.setWordsMatched(record.wordsMatched())
			.setTypoDistance(record.typoDistance())
			.setInexactWords(record.inexactWords())
			.setStrength(toGrpcBigDecimal(record.strength()))
			.build();
	}

	/**
	 * Restores the quality and exact strength of one rank.
	 *
	 * @param message message received from the server
	 * @return the reconstructed record
	 */
	@Nonnull
	private static TextScore toTextScore(@Nonnull GrpcEntityExplanationTextScore message) {
		return new TextScore(
			message.getWordsMatched(),
			message.getTypoDistance(),
			message.getInexactWords(),
			toBigDecimal(message.getStrength())
		);
	}

	/**
	 * Writes the comparison with the last result written to the page by this ordering.
	 *
	 * @param record record to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcEntityExplanationLastOnPage toGrpcLastOnPage(@Nonnull LastOnPage record) {
		return GrpcEntityExplanationLastOnPage.newBuilder()
			.setPrimaryKey(record.primaryKey())
			.setRank(record.rank())
			.setPosition(record.position())
			.setScore(toGrpcTextScore(record.score()))
			.build();
	}

	/**
	 * Restores the comparison with the last result written to the page by this ordering.
	 *
	 * @param message message received from the server
	 * @return the reconstructed record
	 */
	@Nonnull
	private static LastOnPage toLastOnPage(@Nonnull GrpcEntityExplanationLastOnPage message) {
		return new LastOnPage(
			message.getPrimaryKey(),
			message.getRank(),
			message.getPosition(),
			toTextScore(message.getScore())
		);
	}

	/**
	 * Writes one filter constraint that excluded the key.
	 *
	 * @param record record to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcEntityExplanationExcludingConstraint toGrpcExcludingConstraint(
		@Nonnull ExcludingConstraint record
	) {
		return GrpcEntityExplanationExcludingConstraint.newBuilder()
			.setPath(record.path())
			.setConstraint(record.constraint())
			.build();
	}

	/**
	 * Restores one filter constraint that excluded the key.
	 *
	 * @param message message received from the server
	 * @return the reconstructed record
	 */
	@Nonnull
	private static ExcludingConstraint toExcludingConstraint(
		@Nonnull GrpcEntityExplanationExcludingConstraint message
	) {
		return new ExcludingConstraint(
			message.getPath(),
			message.getConstraint()
		);
	}
}
