EvitaResponse<ISealedEntity> entities = evita.QueryCatalog(
	"evita",
	session => session.QuerySealedEntity(
		Query(
			Collection("Product"),
			FilterBy(
				EntityLocaleEquals(CultureInfo.GetCultureInfo("en")),
				HierarchyWithin(
					"categories",
					AttributeEquals("url", "/en/smartwatches")
				),
				PriceInCurrency(new Currency("EUR")),
				PriceInPriceLists("basic"),
				PriceValidInNow(),
				UserFilter(
					FacetHaving("brand", EntityPrimaryKeyInSet(66465))
				)
			),
			OrderBy(
				AttributeNatural("order", Asc)
			),
			Require(
				EntityFetch(
					AttributeContent("name"),
					PriceContentRespectingFilter()
				),
				ReferenceSummaryOfReference(
					"brand",
					Impact,
					OrderBy(AttributeNatural("name", Asc)),
					EntityFetch(AttributeContent("name"))
				),
				ReferenceSummaryOfReference(
					"parameterValues",
					Impact,
					FilterGroupBy(AttributeEquals("code", "material")),
					OrderBy(AttributeNatural("order", Asc)),
					EntityFetch(AttributeContent("name")),
					EntityGroupFetch(AttributeContent("name"))
				),
				PriceHistogram(10, Standard),
				Page(1, 4)
			)
		)
	)
);
