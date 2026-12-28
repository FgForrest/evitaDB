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

import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation;
import io.evitadb.api.requestResponse.extraResult.TextMatchingExplanation.*;
import io.evitadb.externalApi.grpc.generated.GrpcTextMatchingExplanation;
import io.evitadb.externalApi.grpc.generated.GrpcTextMatchingExplanation.*;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

import javax.annotation.Nonnull;

import static io.evitadb.externalApi.grpc.dataType.EvitaDataTypesConverter.toGrpcLocale;
import static io.evitadb.externalApi.grpc.dataType.EvitaDataTypesConverter.toLocale;
import static io.evitadb.externalApi.grpc.requestResponse.EvitaEnumConverter.*;

/** Translates the text-matching record between the embedded API and the gRPC response. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class TextMatchingExplanationConverter {
	/**
	 * Writes the ordered searches of the executed plan.
	 *
	 * An empty list still produces a present message.
	 *
	 * @param explanation ordered searches of the executed plan to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	public static GrpcTextMatchingExplanation toGrpcTextMatchingExplanation(
		@Nonnull TextMatchingExplanation explanation
	) {
		return GrpcTextMatchingExplanation.newBuilder()
			.addAllSearches(explanation.searches().stream()
				.map(TextMatchingExplanationConverter::toGrpcTextSearch).toList())
			.build();
	}

	/**
	 * Restores the ordered searches of the executed plan.
	 *
	 * An empty message restores a record with no searches.
	 *
	 * @param explanation ordered searches of the executed plan received over gRPC
	 * @return the reconstructed text-matching explanation
	 */
	@Nonnull
	public static TextMatchingExplanation toTextMatchingExplanation(@Nonnull GrpcTextMatchingExplanation explanation) {
		return new TextMatchingExplanation(
			explanation.getSearchesList().stream().map(TextMatchingExplanationConverter::toTextSearch).toList()
		);
	}

	/**
	 * Writes a search occurrence and its preparation state.
	 *
	 * Preserves absence of locale, scope, empty reason and preparation.
	 *
	 * @param search search occurrence and its preparation state to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcTextSearch toGrpcTextSearch(@Nonnull TextSearch search) {
		final GrpcTextSearch.Builder builder = GrpcTextSearch.newBuilder()
			.setSource(search.source())
			.setPath(search.path())
			.setText(search.text())
			.setNegated(search.negated())
			.setOutcome(toGrpcSearchOutcome(search.outcome()));
		if (search.locale() != null) {
			builder.setLocale(toGrpcLocale(search.locale()));
		}
		if (search.scope() != null) {
			builder.setScope(toGrpcScope(search.scope()));
		}
		if (search.emptyReason() != null) {
			builder.setEmptyReason(toGrpcEmptyReason(search.emptyReason()));
		}
		if (search.preparation() != null) {
			builder.setPreparation(toGrpcSearchPreparation(search.preparation()));
		}
		return builder.build();
	}

	/**
	 * Restores a search occurrence and its preparation state.
	 *
	 * Restores missing search detail as `null`.
	 *
	 * @param search search occurrence and its preparation state received over gRPC
	 * @return the reconstructed record
	 */
	@Nonnull
	private static TextSearch toTextSearch(@Nonnull GrpcTextSearch search) {
		return new TextSearch(
			search.getSource(),
			search.getPath(),
			search.getText(),
			search.hasLocale() ? toLocale(search.getLocale()) : null,
			search.hasScope() ? toScope(search.getScope()) : null,
			search.getNegated(),
			toSearchOutcome(search.getOutcome()),
			search.hasEmptyReason() ? toEmptyReason(search.getEmptyReason()) : null,
			search.hasPreparation() ? toSearchPreparation(search.getPreparation()) : null
		);
	}

	/**
	 * Writes the ordered groups, places, words and retention passes.
	 *
	 * @param preparation ordered groups, places, words and retention passes to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcSearchPreparation toGrpcSearchPreparation(@Nonnull SearchPreparation preparation) {
		return GrpcSearchPreparation.newBuilder()
			.addAllGroups(preparation.groups().stream()
				.map(TextMatchingExplanationConverter::toGrpcSearchGroup).toList())
			.addAllPlaces(preparation.places().stream()
				.map(TextMatchingExplanationConverter::toGrpcSearchPlace).toList())
			.addAllWords(preparation.words().stream().map(TextMatchingExplanationConverter::toGrpcQueryWord).toList())
			.addAllBudget(preparation.budget().stream()
				.map(TextMatchingExplanationConverter::toGrpcBudgetPass).toList())
			.build();
	}

	/**
	 * Restores the ordered groups, places, words and retention passes.
	 *
	 * @param preparation ordered groups, places, words and retention passes received over gRPC
	 * @return the reconstructed record
	 */
	@Nonnull
	private static SearchPreparation toSearchPreparation(@Nonnull GrpcSearchPreparation preparation) {
		return new SearchPreparation(
			preparation.getGroupsList().stream().map(TextMatchingExplanationConverter::toSearchGroup).toList(),
			preparation.getPlacesList().stream().map(TextMatchingExplanationConverter::toSearchPlace).toList(),
			preparation.getWordsList().stream().map(TextMatchingExplanationConverter::toQueryWord).toList(),
			preparation.getBudgetList().stream().map(TextMatchingExplanationConverter::toBudgetPass).toList()
		);
	}

	/**
	 * Writes an execution group and its composing source, if any.
	 *
	 * @param group execution group that supplied the shared expansion
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcSearchGroup toGrpcSearchGroup(@Nonnull SearchGroup group) {
		final GrpcSearchGroup.Builder builder = GrpcSearchGroup.newBuilder()
			.setGroup(group.group())
			.addAllAnalyzers(group.analyzers());
		if (group.through() != null) {
			builder.setThrough(group.through());
		}
		if (group.targetScope() != null) {
			builder.setTargetScope(toGrpcScope(group.targetScope()));
		}
		return builder.build();
	}

	/**
	 * Restores an execution group and its composing source, if any.
	 *
	 * @param group execution group described by the response
	 * @return the reconstructed record
	 */
	@Nonnull
	private static SearchGroup toSearchGroup(@Nonnull GrpcSearchGroup group) {
		return new SearchGroup(
			group.getGroup(),
			group.getAnalyzersList(),
			group.hasThrough() ? group.getThrough() : null,
			group.hasTargetScope() ? toScope(group.getTargetScope()) : null
		);
	}

	/**
	 * Writes a field view and any reason it was skipped.
	 *
	 * @param place field view and any reason it was skipped to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcSearchPlace toGrpcSearchPlace(@Nonnull SearchPlace place) {
		final GrpcSearchPlace.Builder builder = GrpcSearchPlace.newBuilder()
			.setPlace(place.place())
			.setGroup(place.group())
			.setKind(toGrpcFulltextFieldKind(place.kind()))
			.setName(place.name());
		if (place.reference() != null) {
			builder.setReference(place.reference());
		}
		if (place.skipped() != null) {
			builder.setSkipped(toGrpcSkipReason(place.skipped()));
		}
		return builder.build();
	}

	/**
	 * Restores a field view and any reason it was skipped.
	 *
	 * @param place field view and any reason it was skipped received over gRPC
	 * @return the reconstructed record
	 */
	@Nonnull
	private static SearchPlace toSearchPlace(@Nonnull GrpcSearchPlace place) {
		return new SearchPlace(
			place.getPlace(),
			place.getGroup(),
			toFulltextFieldKind(place.getKind()),
			place.hasReference() ? place.getReference() : null,
			place.getName(),
			place.hasSkipped() ? toSkipReason(place.getSkipped()) : null
		);
	}

	/**
	 * Writes a word of the shared split with its offsets and group outcomes.
	 *
	 * @param word word of the shared split with its offsets and group outcomes to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcQueryWord toGrpcQueryWord(@Nonnull QueryWord word) {
		return GrpcQueryWord.newBuilder()
			.setWord(word.word())
			.setText(word.text())
			.setStartOffset(word.startOffset())
			.setEndOffset(word.endOffset())
			.setUnfinished(word.unfinished())
			.addAllParts(word.parts().stream().map(TextMatchingExplanationConverter::toGrpcWordPart).toList())
			.addAllGroups(word.groups().stream().map(TextMatchingExplanationConverter::toGrpcWordInGroup).toList())
			.build();
	}

	/**
	 * Restores a word of the shared split with its offsets and group outcomes.
	 *
	 * @param word word of the shared split with its offsets and group outcomes received over gRPC
	 * @return the reconstructed record
	 */
	@Nonnull
	private static QueryWord toQueryWord(@Nonnull GrpcQueryWord word) {
		return new QueryWord(
			word.getWord(),
			word.getText(),
			word.getStartOffset(),
			word.getEndOffset(),
			word.getUnfinished(),
			word.getPartsList().stream().map(TextMatchingExplanationConverter::toWordPart).toList(),
			word.getGroupsList().stream().map(TextMatchingExplanationConverter::toWordInGroup).toList()
		);
	}

	/**
	 * Writes a piece of a split word with its offsets.
	 *
	 * @param part piece of a split word with its offsets to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcWordPart toGrpcWordPart(@Nonnull WordPart part) {
		return GrpcWordPart.newBuilder()
			.setText(part.text())
			.setStartOffset(part.startOffset())
			.setEndOffset(part.endOffset())
			.build();
	}

	/**
	 * Restores a piece of a split word with its offsets.
	 *
	 * @param part piece of a split word with its offsets received over gRPC
	 * @return the reconstructed record
	 */
	@Nonnull
	private static WordPart toWordPart(@Nonnull GrpcWordPart part) {
		return new WordPart(
			part.getText(),
			part.getStartOffset(),
			part.getEndOffset()
		);
	}

	/**
	 * Writes the word-group outcomes, variants and expansion evidence.
	 *
	 * Writes variants in order so expansion rows keep their witness indices.
	 *
	 * @param wordInGroup word-group outcomes, variants and expansion evidence to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcWordInGroup toGrpcWordInGroup(@Nonnull WordInGroup wordInGroup) {
		return GrpcWordInGroup.newBuilder()
			.setGroup(wordInGroup.group())
			.addAllOutcomes(wordInGroup.outcomes().stream().map(EvitaEnumConverter::toGrpcWordOutcome).toList())
			.addAllVariants(wordInGroup.variants().stream()
				.map(TextMatchingExplanationConverter::toGrpcWordVariant).toList())
			.addAllExpansions(wordInGroup.expansions().stream()
				.map(TextMatchingExplanationConverter::toGrpcTermExpansion).toList())
			.addAllOmitted(wordInGroup.omitted().stream()
				.map(TextMatchingExplanationConverter::toGrpcOmittedTerms).toList())
			.addAllCap(wordInGroup.cap().stream().map(TextMatchingExplanationConverter::toGrpcCapOutcome).toList())
			.build();
	}

	/**
	 * Restores the word-group outcomes, variants and expansion evidence.
	 *
	 * The canonical constructor validates each row's witness against the restored variants.
	 *
	 * @param wordInGroup word-group outcomes, variants and expansion evidence received over gRPC
	 * @return the reconstructed record
	 */
	@Nonnull
	private static WordInGroup toWordInGroup(@Nonnull GrpcWordInGroup wordInGroup) {
		return new WordInGroup(
			wordInGroup.getGroup(),
			wordInGroup.getOutcomesList().stream().map(EvitaEnumConverter::toWordOutcome).toList(),
			wordInGroup.getVariantsList().stream().map(TextMatchingExplanationConverter::toWordVariant).toList(),
			wordInGroup.getExpansionsList().stream().map(TextMatchingExplanationConverter::toTermExpansion).toList(),
			wordInGroup.getOmittedList().stream().map(TextMatchingExplanationConverter::toOmittedTerms).toList(),
			wordInGroup.getCapList().stream().map(TextMatchingExplanationConverter::toCapOutcome).toList()
		);
	}

	/**
	 * Writes a query input and its recorded origin.
	 *
	 * Retains the distinction between absent and explicitly false `unchanged`.
	 *
	 * @param variant query input and its recorded origin to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcWordVariant toGrpcWordVariant(@Nonnull WordVariant variant) {
		final GrpcWordVariant.Builder builder = GrpcWordVariant.newBuilder()
			.setPart(variant.part())
			.setLane(toGrpcVariantLane(variant.lane()))
			.setTerm(variant.term())
			.addAllSynonymSpellings(variant.synonymSpellings());
		if (variant.from() != null) {
			builder.setFrom(toGrpcFulltextVariantOrigin(variant.from()));
		}
		if (variant.unchanged() != null) {
			builder.setUnchanged(variant.unchanged());
		}
		return builder.build();
	}

	/**
	 * Restores a query input and its recorded origin.
	 *
	 * Reads presence before decoding the optional origin and stem status.
	 *
	 * @param variant query input and its recorded origin received over gRPC
	 * @return the reconstructed record
	 */
	@Nonnull
	private static WordVariant toWordVariant(@Nonnull GrpcWordVariant variant) {
		return new WordVariant(
			variant.getPart(),
			toVariantLane(variant.getLane()),
			variant.getTerm(),
			variant.hasFrom() ? toFulltextVariantOrigin(variant.getFrom()) : null,
			variant.hasUnchanged() ? variant.getUnchanged() : null,
			variant.getSynonymSpellingsList()
		);
	}

	/**
	 * Writes an expanded dictionary stem with its witness index and optional lift.
	 *
	 * @param expansion expanded dictionary stem with its witness index and optional lift to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcTermExpansion toGrpcTermExpansion(@Nonnull TermExpansion expansion) {
		final GrpcTermExpansion.Builder builder = GrpcTermExpansion.newBuilder()
			.setPart(expansion.part())
			.setTerm(expansion.term())
			.setKind(toGrpcFulltextTermExactness(expansion.kind()))
			.setDistance(expansion.distance())
			.setDocuments(expansion.documents())
			.addAllPlaces(expansion.places())
			.setFate(toGrpcTermFate(expansion.fate()))
			.setVariant(expansion.variant());
		if (expansion.lift() != null) {
			builder.setLift(toGrpcTermLift(expansion.lift()));
		}
		return builder.build();
	}

	/**
	 * Restores an expanded dictionary stem with its witness index and optional lift.
	 *
	 * @param expansion expanded dictionary stem with its witness index and optional lift received over gRPC
	 * @return the reconstructed record
	 */
	@Nonnull
	private static TermExpansion toTermExpansion(@Nonnull GrpcTermExpansion expansion) {
		return new TermExpansion(
			expansion.getPart(),
			expansion.getTerm(),
			toFulltextTermExactness(expansion.getKind()),
			expansion.getDistance(),
			expansion.getDocuments(),
			expansion.getPlacesList(),
			toTermFate(expansion.getFate()),
			expansion.hasLift() ? toTermLift(expansion.getLift()) : null,
			expansion.getVariant()
		);
	}

	/**
	 * Writes the composed row's lift with any measured counts.
	 *
	 * A lift with neither count still produces a present message.
	 *
	 * @param lift composed row's lift with any measured counts to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcTermLift toGrpcTermLift(@Nonnull TermLift lift) {
		final GrpcTermLift.Builder builder = GrpcTermLift.newBuilder();
		if (lift.owners() != null) {
			builder.setOwners(lift.owners());
		}
		if (lift.charge() != null) {
			builder.setCharge(lift.charge());
		}
		return builder.build();
	}

	/**
	 * Restores the composed row's lift with any measured counts.
	 *
	 * Keeps absent counts distinct from measured zeroes.
	 *
	 * @param lift composed row's lift with any measured counts received over gRPC
	 * @return the reconstructed record
	 */
	@Nonnull
	private static TermLift toTermLift(@Nonnull GrpcTermLift lift) {
		return new TermLift(
			lift.hasOwners() ? lift.getOwners() : null,
			lift.hasCharge() ? lift.getCharge() : null
		);
	}

	/**
	 * Writes the number of unlisted stems with one fate.
	 *
	 * @param omitted number of unlisted stems with one fate to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcOmittedTerms toGrpcOmittedTerms(@Nonnull OmittedTerms omitted) {
		return GrpcOmittedTerms.newBuilder()
			.setFate(toGrpcTermFate(omitted.fate()))
			.setCount(omitted.count())
			.build();
	}

	/**
	 * Restores the number of unlisted stems with one fate.
	 *
	 * @param omitted number of unlisted stems with one fate received over gRPC
	 * @return the reconstructed record
	 */
	@Nonnull
	private static OmittedTerms toOmittedTerms(@Nonnull GrpcOmittedTerms omitted) {
		return new OmittedTerms(
			toTermFate(omitted.getFate()),
			omitted.getCount()
		);
	}

	/**
	 * Writes the counts from a bounded expansion leg.
	 *
	 * @param cap counts from a bounded expansion leg to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcCapOutcome toGrpcCapOutcome(@Nonnull CapOutcome cap) {
		return GrpcCapOutcome.newBuilder()
			.setPart(cap.part())
			.setLeg(toGrpcFulltextTermExactness(cap.leg()))
			.setKept(cap.kept())
			.setDropped(cap.dropped())
			.setLimit(cap.limit())
			.build();
	}

	/**
	 * Restores the counts from a bounded expansion leg.
	 *
	 * @param cap counts from a bounded expansion leg received over gRPC
	 * @return the reconstructed record
	 */
	@Nonnull
	private static CapOutcome toCapOutcome(@Nonnull GrpcCapOutcome cap) {
		return new CapOutcome(
			cap.getPart(),
			toFulltextTermExactness(cap.getLeg()),
			cap.getKept(),
			cap.getDropped(),
			cap.getLimit()
		);
	}

	/**
	 * Writes a pass's work allowance, stopping point and optional lifting work.
	 *
	 * @param pass pass's work allowance, stopping point and optional lifting work to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcBudgetPass toGrpcBudgetPass(@Nonnull BudgetPass pass) {
		final GrpcBudgetPass.Builder builder = GrpcBudgetPass.newBuilder()
			.setUnit(toGrpcBudgetUnit(pass.unit()))
			.setLimit(pass.limit())
			.setReserved(pass.reserved())
			.setStop(toGrpcBudgetStop(pass.stop()));
		if (pass.firstCut() != null) {
			builder.setFirstCut(toGrpcFirstCut(pass.firstCut()));
		}
		if (pass.lifting() != null) {
			builder.setLifting(toGrpcLiftingWork(pass.lifting()));
		}
		return builder.build();
	}

	/**
	 * Restores a pass's work allowance, stopping point and optional lifting work.
	 *
	 * @param pass pass's work allowance, stopping point and optional lifting work received over gRPC
	 * @return the reconstructed record
	 */
	@Nonnull
	private static BudgetPass toBudgetPass(@Nonnull GrpcBudgetPass pass) {
		return new BudgetPass(
			toBudgetUnit(pass.getUnit()),
			pass.getLimit(),
			pass.getReserved(),
			toBudgetStop(pass.getStop()),
			pass.hasFirstCut() ? toFirstCut(pass.getFirstCut()) : null,
			pass.hasLifting() ? toLiftingWork(pass.getLifting()) : null
		);
	}

	/**
	 * Writes the reads and attempts made while lifting views.
	 *
	 * @param lifting reads and attempts made while lifting views to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcLiftingWork toGrpcLiftingWork(@Nonnull LiftingWork lifting) {
		return GrpcLiftingWork.newBuilder()
			.setAttempts(lifting.attempts())
			.setReused(lifting.reused())
			.setTargetsRead(lifting.targetsRead())
			.setOwnerLookups(lifting.ownerLookups())
			.setOwnerPostings(lifting.ownerPostings())
			.build();
	}

	/**
	 * Restores the reads and attempts made while lifting views.
	 *
	 * @param lifting reads and attempts made while lifting views received over gRPC
	 * @return the reconstructed record
	 */
	@Nonnull
	private static LiftingWork toLiftingWork(@Nonnull GrpcLiftingWork lifting) {
		return new LiftingWork(
			lifting.getAttempts(),
			lifting.getReused(),
			lifting.getTargetsRead(),
			lifting.getOwnerLookups(),
			lifting.getOwnerPostings()
		);
	}

	/**
	 * Writes the position and stem of the pass's first cut.
	 *
	 * @param cut position and stem of the pass's first cut to send
	 * @return the corresponding gRPC message
	 */
	@Nonnull
	private static GrpcFirstCut toGrpcFirstCut(@Nonnull FirstCut cut) {
		return GrpcFirstCut.newBuilder()
			.setWord(cut.word())
			.setGroup(cut.group())
			.setPart(cut.part())
			.setTerm(cut.term())
			.build();
	}

	/**
	 * Restores the position and stem of the pass's first cut.
	 *
	 * @param cut position and stem of the pass's first cut received over gRPC
	 * @return the reconstructed record
	 */
	@Nonnull
	private static FirstCut toFirstCut(@Nonnull GrpcFirstCut cut) {
		return new FirstCut(
			cut.getWord(),
			cut.getGroup(),
			cut.getPart(),
			cut.getTerm()
		);
	}
}
