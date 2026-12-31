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

import io.evitadb.api.EvitaSessionContract;
import io.evitadb.api.configuration.EvitaConfiguration;
import io.evitadb.api.query.order.OrderDirection;
import io.evitadb.api.query.require.HistogramBehavior;
import io.evitadb.api.requestResponse.data.EntityEditor.EntityBuilder;
import io.evitadb.api.requestResponse.data.PriceInnerRecordHandling;
import io.evitadb.api.requestResponse.EvitaResponse;
import io.evitadb.api.requestResponse.data.SealedEntity;
import io.evitadb.api.requestResponse.extraResult.Hierarchy;
import io.evitadb.api.requestResponse.extraResult.PriceHistogram;
import io.evitadb.api.requestResponse.schema.Cardinality;
import io.evitadb.core.Evita;
import io.evitadb.dataType.DateTimeRange;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Currency;
import java.util.List;

import static io.evitadb.api.query.Query.query;
import static io.evitadb.api.query.QueryConstraints.*;

/** Creates the interactive website fixtures in a fresh working directory and checks persisted query results. */
public final class ShowcaseCatalog {
	private static final String CATALOG = "showcase";
	private static final Currency EUR = Currency.getInstance("EUR");
	private static final DateTimeRange JUNE = DateTimeRange.between(
		OffsetDateTime.parse("2026-06-01T00:00:00+02:00"), OffsetDateTime.parse("2026-06-30T23:59:59+02:00")
	);
	private static final int[] STANDARD = {
		20, 25, 30, 34, 39, 43, 48, 52, 55, 59, 61, 64, 69, 71, 74, 77, 80, 84, 87, 90, 92, 96, 99, 102,
		105, 109, 113, 118, 122, 128, 132, 139, 145, 153, 163, 177, 190, 199, 215, 249, 279, 319, 415, 540,
		690, 850, 1290, 2000
	};

	// Reflect the lower half around EUR 1,010 to keep the same endpoints for all three price lists.
	private static final int[] CENTER = {
		20, 350, 540, 650, 720, 780, 820, 850, 875, 890, 900, 915,
		927, 938, 948, 957, 965, 972, 979, 985, 991, 996, 1002, 1007
	};
	private static final int[] EDGES = {
		20, 23, 26, 29, 32, 35, 38, 42, 46, 50, 54, 59,
		64, 69, 75, 81, 88, 96, 105, 117, 131, 148, 170, 200
	};

	/**
	 * @param lower first half of a symmetric distribution
	 * @param index zero-based offer index
	 * @return the corresponding price in EUR
	 */
	@Nonnull
	private static BigDecimal mirroredPrice(@Nonnull int[] lower, int index) {
		return BigDecimal.valueOf(index < lower.length ? lower[index] : 2020 - lower[2 * lower.length - index - 1]);
	}

	/**
	 * Publishes a new catalog and reopens its storage before verification.
	 * @param args path to the watch snapshot
	 * @throws IOException if the snapshot cannot be read
	 */
	public static void main(@Nonnull String[] args) throws IOException {
		final List<String> watches = Files.readAllLines(Path.of(args[0]));
		if (Files.exists(Path.of("data"))) {
			throw new IllegalStateException("Use a fresh directory for showcase storage.");
		}
		final EvitaConfiguration config = EvitaConfiguration.builder().build();
		try (final Evita evita = new Evita(config)) {
			evita.loadCatalogsAndWaitUntilFullyInitialized();
			evita.defineCatalog(CATALOG)
				.withEntitySchema("Category", schema -> schema.withoutGeneratedPrimaryKey().withHierarchy()
					.withAttribute("name", String.class, attr -> attr.filterable())
					.withAttribute("status", String.class, attr -> attr.filterable()))
				.withEntitySchema("Brand", schema -> schema.withoutGeneratedPrimaryKey()
					.withAttribute("name", String.class, attr -> attr.sortable()))
				.withEntitySchema("Material", schema -> schema.withoutGeneratedPrimaryKey()
					.withAttribute("name", String.class, attr -> attr.filterable())
					.withAttribute("order", Integer.class, attr -> attr.sortable()))
				.withEntitySchema("Product", schema -> schema.withoutGeneratedPrimaryKey().withPriceInCurrency(EUR)
					.withAttribute("name", String.class, attr -> attr.filterable())
					.withAttribute("scenario", String.class, attr -> attr.filterable())
					.withAttribute("countries", String[].class, attr -> attr.filterable().nullable())
					.withAttribute("order", Integer.class, attr -> attr.nullable().sortable())
					.withAttribute("availability", DateTimeRange[].class, attr -> attr.nullable().filterable())
					.withAttribute("sales", Integer.class, attr -> attr.nullable().filterable().sortable())
					.withAttribute("freshness", Integer.class, attr -> attr.nullable().filterable().sortable())
					.withAttribute("sample", Integer.class, attr -> attr.nullable().filterable().sortable())
					.withAttribute("inStock", Boolean.class, attr -> attr.nullable().filterable())
					.withReferenceToEntity("brand", "Brand", Cardinality.ZERO_OR_ONE, ref -> ref.indexed().faceted())
					.withReferenceToEntity(
						"parameterValues", "Material", Cardinality.ZERO_OR_MORE, ref -> ref.indexed().faceted()
					)
					.withReferenceToEntity("categories", "Category", Cardinality.ZERO_OR_MORE, ref -> ref.indexed()))
				.updateAndFetchViaNewSession(evita);
			evita.updateCatalog(CATALOG, ShowcaseCatalog::populate);
			evita.updateCatalog(CATALOG, session -> { insertWatches(session, watches); });
			evita.updateCatalog(CATALOG, EvitaSessionContract::goLiveAndClose);
		}
		try (final Evita evita = new Evita(config)) {
			evita.loadCatalogsAndWaitUntilFullyInitialized();
			evita.queryCatalog(CATALOG, session -> {
				verify(session);
				return true;
			});
		}
		System.out.println("Verified showcase: 351 products, 14 categories, 24 prices, 4 menus, 6 histograms.");
	}

	/**
	 * Preserve the public demo's order, facet keys and prices. Stock belongs to the eight-column example only.
	 * @param session catalog writer
	 * @param rows snapshot including its header
	 */
	private static void insertWatches(@Nonnull EvitaSessionContract session, @Nonnull List<String> rows) {
		session.upsertEntity(session.createNewEntity("Brand", 107892).setAttribute("name", "Amazfit"));
		session.upsertEntity(session.createNewEntity("Brand", 66465).setAttribute("name", "Apple"));
		session.upsertEntity(session.createNewEntity("Brand", 108264).setAttribute("name", "Fitbit"));
		session.upsertEntity(session.createNewEntity("Brand", 108311).setAttribute("name", "Garmin"));
		session.upsertEntity(session.createNewEntity("Brand", 106571).setAttribute("name", "Google"));
		session.upsertEntity(session.createNewEntity("Brand", 104501).setAttribute("name", "Huawei"));
		session.upsertEntity(session.createNewEntity("Brand", 64703).setAttribute("name", "Samsung"));
		session.upsertEntity(session.createNewEntity("Brand", 105094).setAttribute("name", "Xiaomi"));
		session.upsertEntity(session.createNewEntity("Material", 107867)
			.setAttribute("name", "Stainless steel").setAttribute("order", 1));
		session.upsertEntity(session.createNewEntity("Material", 107944)
			.setAttribute("name", "Titanium").setAttribute("order", 2));
		session.upsertEntity(session.createNewEntity("Material", 108179)
			.setAttribute("name", "Ceramic").setAttribute("order", 3));
		session.upsertEntity(session.createNewEntity("Material", 108198)
			.setAttribute("name", "Aluminium").setAttribute("order", 4));
		session.upsertEntity(session.createNewEntity("Material", 108302)
			.setAttribute("name", "Metal").setAttribute("order", 5));
		for (int i = 1; i < rows.size(); i++) {
			final String[] row = rows.get(i).split("\t");
			final EntityBuilder watch = product(session, Integer.parseInt(row[0]), row[1], "watches")
				.setAttribute("order", i)
				.setReference("brand", "Brand", Cardinality.ZERO_OR_ONE, Integer.parseInt(row[2]))
				.setPrice(
					1, "basic", EUR, new BigDecimal(row[5]), BigDecimal.valueOf(21), new BigDecimal(row[4]), true
				);
			final int material = Integer.parseInt(row[3]);
			if (material > 0) {
				watch.setReference("parameterValues", "Material", Cardinality.ZERO_OR_MORE, material);
			}
			final int sample = Integer.parseInt(row[6]);
			if (sample > 0) {
				watch.setAttribute("sample", sample).setAttribute("inStock", "1".equals(row[7]));
			}
			session.upsertEntity(watch);
		}
	}

	/**
	 * @param start first available day of June 2026 in UTC
	 * @param end last available day, inclusive
	 * @return the complete sales window at second precision
	 */
	@Nonnull
	private static DateTimeRange window(int start, int end) {
		return DateTimeRange.between(
			OffsetDateTime.of(2026, 6, start, 0, 0, 0, 0, ZoneOffset.UTC),
			OffsetDateTime.of(2026, 6, end, 23, 59, 59, 0, ZoneOffset.UTC)
		);
	}

	/**
	 * Halo ranks among both the newest headphones and the best sellers.
	 * @param session catalog writer
	 */
	private static void insertListings(@Nonnull EvitaSessionContract session) {
		final String[] headphones = {
			"Halo", "Drift", "Cove", "Pulse", "Echo", "Bloom", "Night", "Peak", "Dusk",
			"Reef", "Mist", "Lunar", "Haze", "Wave", "Rise", "Flint", "Dawn", "Storm"
		};
		final int[] sales = {826, 135, 492, 980, 600, 240, 766, 421, 318, 554, 355, 627, 107, 470, 195, 821, 568, 294};
		for (int i = 0; i < headphones.length; i++) {
			session.upsertEntity(product(session, 500 + i, headphones[i], "collection")
				.setAttribute("freshness", headphones.length - i)
				.setAttribute("sales", sales[i]));
		}
		final String[] models = {"Coral", "Summit", "Bay", "Horizon", "Tide"};
		final DateTimeRange[][] periods = {
			{window(1, 6), window(15, 19)},
			{window(4, 10), window(21, 26)},
			{window(9, 16), window(22, 28)},
			{window(2, 4), window(12, 13), window(25, 28)},
			{window(7, 9), window(17, 24)}
		};
		for (int i = 0; i < models.length; i++) {
			session.upsertEntity(product(session, 520 + i, models[i], "availability")
				.setAttribute("availability", periods[i]));
		}
	}

	/**
	 * Inserts products with stable IDs for the website controls.
	 * @param session catalog writer
	 */
	private static void populate(@Nonnull EvitaSessionContract session) {
		insertListings(session);
		final EntityBuilder shoe = product(session, 1, "Trail shoes", "prices");
		offers(shoe, null, 120, 84, 95);
		session.upsertEntity(shoe);
		final EntityBuilder kit = product(session, 2, "Running kit", "prices")
			.setPriceInnerRecordHandling(PriceInnerRecordHandling.SUM);
		offers(kit, 1, 120, 84, 95);
		offers(kit, 2, 14, 10, null);
		offers(kit, 3, 28, null, 19);
		session.upsertEntity(kit);
		final EntityBuilder sizes = product(session, 3, "Trail shoes by size", "prices")
			.setPriceInnerRecordHandling(PriceInnerRecordHandling.LOWEST_PRICE);
		offers(sizes, 40, 118, 86, null);
		offers(sizes, 41, 120, 84, 95);
		offers(sizes, 42, 124, 87, 89);
		session.upsertEntity(sizes);
		final String[] lines = {"Pace", "Pulse", "Tempo", "Orbit", "Summit", "Apex"};
		for (int i = 0; i < STANDARD.length; i++) {
			final EntityBuilder item = product(session, 100 + i, lines[i / 8] + " " + (i % 8 + 1), "histogram");
			offers(item, null, STANDARD[i], null, null);
			final BigDecimal center = mirroredPrice(CENTER, i);
			final BigDecimal edges = mirroredPrice(EDGES, i);
			item.setPrice(1, "center", EUR, center, BigDecimal.ZERO, center, true);
			item.setPrice(1, "edges", EUR, edges, BigDecimal.ZERO, edges, true);
			session.upsertEntity(item);
		}
		branch(session, 10, "Electronics", "ACTIVE", "Orbit Lite", "Pulse XL", "Frame X", "Tempo Air");
		branch(session, 20, "Black Friday", "PRIVATE", "Orbit Pro", "Pulse Mini", "Frame S", "Tempo 2");
	}

	/**
	 * @param session catalog writer
	 * @param id stable product key
	 * @param name display name
	 * @param scenario website example
	 * @return product with shared attributes
	 */
	@Nonnull
	private static EntityBuilder product(
		@Nonnull EvitaSessionContract session, int id, @Nonnull String name, @Nonnull String scenario
	) {
		return session.createNewEntity("Product", id).setAttribute("name", name).setAttribute("scenario", scenario);
	}

	/**
	 * @param item product receiving the offers
	 * @param inner component or size ID
	 * @param standard retail price
	 * @param trade optional wholesale price
	 * @param sale optional June price
	 */
	private static void offers(
		@Nonnull EntityBuilder item, @Nullable Integer inner, int standard,
		@Nullable Integer trade, @Nullable Integer sale
	) {
		final int id = inner == null ? 1 : inner;
		final String[] lists = {"standard", "trade", "sale"};
		final Integer[] amounts = {standard, trade, sale};
		for (int i = 0; i < amounts.length; i++) {
			if (amounts[i] != null) {
				final BigDecimal amount = BigDecimal.valueOf(amounts[i]);
				item.setPrice(id, lists[i], EUR, inner, amount, BigDecimal.ZERO, amount, i == 2 ? JUNE : null, true);
			}
		}
	}

	/**
	 * Only the root carries the visibility flag. Removing the camera leaves three empty levels.
	 * @param session catalog writer
	 * @param root first ID of this branch
	 * @param title root label
	 * @param status root visibility
	 * @param items headphones, speaker, camera and watch
	 */
	private static void branch(
		@Nonnull EvitaSessionContract session, int root, @Nonnull String title, @Nonnull String status,
		@Nonnull String... items
	) {
		final String[] names = {title, "Audio", "Photography", "Cameras", "Mirrorless", "Wearables", "Smartwatches"};
		final int[] parents = {-1, 0, 0, 2, 3, 0, 5};
		for (int i = 0; i < names.length; i++) {
			final EntityBuilder category = session.createNewEntity("Category", root + i)
				.setAttribute("name", names[i]).setAttribute("status", i == 0 ? status : "ACTIVE");
			if (i > 0) {
				category.setParent(root + parents[i]);
			}
			session.upsertEntity(category);
		}
		final int[] leaves = {1, 1, 4, 6};
		for (int i = 0; i < items.length; i++) {
			session.upsertEntity(product(session, root + i, items[i], "menu")
				.setAttribute("countries", i == 2 ? new String[]{"CZ"} : new String[]{"CZ", "DE"})
				.setReference("categories", "Category", Cardinality.ZERO_OR_MORE, root + leaves[i]));
		}
	}

	/**
	 * @param session reader on the reopened catalog
	 */
	private static void verify(@Nonnull EvitaSessionContract session) {
		check("products", 351, session.getEntityCollectionSize("Product"));
		check("categories", 14, session.getEntityCollectionSize("Category"));
		for (final int month : new int[]{6, 7}) {
			prices(session, month, new String[]{"sale", "standard"}, month == 6 ?
				new int[]{95, 128, 89} : new int[]{120, 162, 118});
			prices(session, month, new String[]{"standard", "sale"}, new int[]{120, 162, 118});
			prices(session, month, new String[]{"sale", "trade", "standard"}, month == 6 ?
				new int[]{95, 124, 86} : new int[]{84, 122, 84});
			prices(session, month, new String[]{"trade", "standard", "sale"}, new int[]{84, 122, 84});
		}
		check("Apple Titanium", 21, session.querySealedEntity(query(
			collection("Product"),
			filterBy(attributeEquals("scenario", "watches"), userFilter(
				facetHaving("brand", entityPrimaryKeyInSet(66465)),
				facetHaving("parameterValues", entityPrimaryKeyInSet(107944))
			))
		)).getTotalRecordCount());
		check("June 10", 2, session.querySealedEntity(query(
			collection("Product"), filterBy(attributeInRange("availability", window(10, 10).getPreciseFrom()))
		)).getTotalRecordCount());
		check("June 10 to 16", 4, session.querySealedEntity(query(
			collection("Product"),
			filterBy(attributeBetween("availability", window(10, 10).getPreciseFrom(), window(16, 16).getPreciseTo()))
		)).getTotalRecordCount());
		final List<Integer> secondPage = session.querySealedEntity(query(
			collection("Product"), filterBy(attributeEquals("scenario", "collection")),
			orderBy(segments(
				segment(orderBy(attributeNatural("freshness", OrderDirection.DESC)), limit(3)),
				segment(orderBy(attributeNatural("sales", OrderDirection.DESC)))
			)),
			require(page(2, 6, spacing(gap(2, "$pageNumber % 2 == 1"))))
		)).getRecordData().stream().map(SealedEntity::getPrimaryKey).toList();
		if (!secondPage.equals(List.of(515, 506, 511, 504, 516, 509))) {
			throw new IllegalStateException("Unexpected products after the banner page " + secondPage);
		}
		verifyMenus(session);
		verifyHistograms(session, "standard", 20, 200, 38);
		verifyHistograms(session, "center", 900, 1120, 28);
		verifyHistograms(session, "edges", 20, 200, 24);
		verifyHistograms(session, "edges", 201, 1819, 0);
	}

	/**
	 * Check that a hidden ancestor suppresses its active children and empty branches disappear.
	 * @param session catalog reader
	 */
	private static void verifyMenus(@Nonnull EvitaSessionContract session) {
		for (final String country : new String[]{"CZ", "DE"}) {
			for (final boolean admin : new boolean[]{true, false}) {
				final EvitaResponse<SealedEntity> menu = session.querySealedEntity(query(
					collection("Product"),
					filterBy(
						attributeEquals("countries", country),
						admin ? hierarchyWithinRoot("categories") :
							hierarchyWithinRoot("categories", excluding(attributeEquals("status", "PRIVATE")))
					),
					require(hierarchyOfReference("categories", fromRoot("menu")))
				));
				final String label = country + " admin=" + admin;
				final boolean domestic = "CZ".equals(country);
				check(label, (domestic ? 4 : 3) * (admin ? 2 : 1), menu.getTotalRecordCount());
				final List<Hierarchy.LevelInfo> roots = menu.getExtraResult(Hierarchy.class)
					.getReferenceHierarchy("categories", "menu");
				check(label + " roots", admin ? 2 : 1, roots.size());
				for (final Hierarchy.LevelInfo root : roots) {
					final int id = root.entity().getPrimaryKey();
					final List<Integer> nodes = root.collectAll(node -> true)
						.map(node -> node.entity().getPrimaryKey() - id).sorted().toList();
					final List<Integer> expected = domestic ? List.of(0, 1, 2, 3, 4, 5, 6) : List.of(0, 1, 5, 6);
					if ((!admin && id != 10) || !nodes.equals(expected)) {
						throw new IllegalStateException(label + " unexpected branch " + root);
					}
				}
			}
		}
	}

	/**
	 * The price slider narrows results while the histogram retains the entire distribution.
	 * @param session catalog reader
	 * @param list price distribution
	 * @param low minimum price
	 * @param high maximum price
	 * @param expected number of products in the interval
	 */
	private static void verifyHistograms(
		@Nonnull EvitaSessionContract session, @Nonnull String list, int low, int high, int expected
	) {
		final HistogramBehavior[] modes = {HistogramBehavior.STANDARD, HistogramBehavior.EQUALIZED};
		for (final HistogramBehavior behavior : modes) {
			final EvitaResponse<SealedEntity> result = session.querySealedEntity(query(
				collection("Product"),
				filterBy(attributeEquals("scenario", "histogram"), priceInCurrency(EUR), priceInPriceLists(list),
					userFilter(priceBetween(BigDecimal.valueOf(low), BigDecimal.valueOf(high)))),
				require(priceHistogram(24, behavior))
			));
			check(list, expected, result.getTotalRecordCount());
			final PriceHistogram histogram = result.getExtraResult(PriceHistogram.class);
			check(behavior.name(), 48, histogram.getOverallCount());
		}
	}

	/**
	 * @param session catalog reader
	 * @param month June or July
	 * @param lists price lists in priority order
	 * @param expected shoe, kit and lowest size prices
	 */
	private static void prices(
		@Nonnull EvitaSessionContract session, int month, @Nonnull String[] lists, @Nonnull int[] expected
	) {
		for (int i = 0; i < expected.length; i++) {
			final int actual = session.querySealedEntity(query(
				collection("Product"),
				filterBy(
					entityPrimaryKeyInSet(i + 1), priceInCurrency(EUR), priceInPriceLists(lists),
					priceValidIn(OffsetDateTime.parse("2026-0" + month + "-12T12:00:00+02:00"))
				),
				require(entityFetch(priceContentRespectingFilter()))
			)).getRecordData().getFirst().getPriceForSale().orElseThrow().priceWithTax().intValueExact();
			check("product " + (i + 1) + " month " + month + " " + String.join(",", lists), expected[i], actual);
		}
	}

	/**
	 * @param label query being checked
	 * @param expected fixture value
	 * @param actual persisted query result
	 */
	private static void check(@Nonnull String label, int expected, int actual) {
		if (expected != actual) {
			throw new IllegalStateException(label + " expected " + expected + ", got " + actual);
		}
	}
}
