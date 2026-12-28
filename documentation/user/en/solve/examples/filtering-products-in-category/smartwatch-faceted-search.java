final EvitaResponse<SealedEntity> entities = evita.queryCatalog(
	"evita",
	session -> {
		return session.querySealedEntity(
			query(
				collection("Product"),
				filterBy(
					entityLocaleEquals(Locale.ENGLISH),
					hierarchyWithin(
						"categories",
						attributeEquals("url", "/en/smartwatches")
					),
					priceInCurrency(Currency.getInstance("EUR")),
					priceInPriceLists("basic"),
					priceValidInNow(),
					userFilter(
						facetHaving("brand", entityPrimaryKeyInSet(66465))
					)
				),
				orderBy(
					attributeNatural("order", ASC)
				),
				require(
					entityFetch(
						attributeContent("name"),
						priceContentRespectingFilter()
					),
					referenceSummaryOfReference(
						"brand",
						IMPACT,
						orderBy(attributeNatural("name", ASC)),
						entityFetch(attributeContent("name"))
					),
					referenceSummaryOfReference(
						"parameterValues",
						IMPACT,
						filterGroupBy(attributeEquals("code", "material")),
						orderBy(attributeNatural("order", ASC)),
						entityFetch(attributeContent("name")),
						entityGroupFetch(attributeContent("name"))
					),
					priceHistogram(10),
					page(1, 4)
				)
			)
		);
	}
);
