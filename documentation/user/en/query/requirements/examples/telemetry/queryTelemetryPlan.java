final EvitaResponse<SealedEntity> entities = evita.queryCatalog(
	"evita",
	session -> {
		return session.querySealedEntity(
			query(
				collection("Product"),
				filterBy(
					entityPrimaryKeyInSet(103885, 103886, 103887),
					attributeEquals("status", "ACTIVE")
				),
				require(
					queryTelemetry(
						plan()
					)
				)
			)
		);
	}
);
