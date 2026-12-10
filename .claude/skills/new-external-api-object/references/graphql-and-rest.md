# GraphQL data fetchers and REST serialization

## 5. GraphQL data fetchers

Every field on a GraphQL type needs a `DataFetcher`. There are three flavours. How fetchers, handlers and header
descriptors are split into classes - one per field or endpoint, shared logic in ancestors - is set by
`.claude/rules/external-api-structure.md`.

### 5.1 Plain bean accessor

For fields that map 1:1 to a POJO getter, use `graphql.schema.PropertyDataFetcher.fetching(Type::getter)` directly — no dedicated class. This is the fallback when the builder registers a field without an explicit fetcher.

### 5.2 Singleton passthrough / simple getter

Stateless fetchers are singletons. Use `@NoArgsConstructor(access = AccessLevel.PRIVATE)` + a static `getInstance()`:

```java
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class ReferenceHistogramMinEntityDataFetcher implements DataFetcher<SealedEntity> {
    private static final ReferenceHistogramMinEntityDataFetcher INSTANCE = new ReferenceHistogramMinEntityDataFetcher();

    @Nonnull
    public static ReferenceHistogramMinEntityDataFetcher getInstance() { return INSTANCE; }

    @Nullable
    @Override
    public SealedEntity get(DataFetchingEnvironment environment) throws Exception {
        final HistogramContract histogram = environment.getSource();
        if (histogram == null) return null;
        return histogram.getMinReferencedEntity().orElse(null);
    }
}
```

Pair this with a **wrapper fetcher** for parent fields that merely passes the source through so child fields can extract from it:

```java
public class HistogramStatisticsWrapperDataFetcher implements DataFetcher<ReferenceGroupStatistics> {
    // ... returns environment.getSource()
}
```

### 5.3 Parametrized per-field fetcher

When the fetcher needs an identifier (e.g. a named histogram index to pluck from a map) use a per-instance fetcher:

```java
@RequiredArgsConstructor
public class HistogramStatisticsDataFetcher implements DataFetcher<HistogramContract> {
    @Nonnull private final String histogramIndexName;

    @Nullable
    @Override
    public HistogramContract get(DataFetchingEnvironment environment) throws Exception {
        final ReferenceGroupStatistics stats = environment.getSource();
        return stats == null ? null : stats.getHistogramStatistics(this.histogramIndexName);
    }
}
```

### 5.4 Wiring a fetcher

Attach the fetcher to a specific object + field via `buildingContext.registerFieldToObject`:

```java
this.buildingContext.registerFieldToObject(
    typeName,
    typeBuilder,
    new BuiltFieldDescriptor(
        ReferenceHistogramDescriptor.MIN_REFERENCED_ENTITY
            .to(this.fieldBuilderTransformer)
            .type(referencedEntityObject)
            .build(),
        ReferenceHistogramMinEntityDataFetcher.getInstance()
    )
);
```

If the field is appended directly via `.field(...)` instead of `registerFieldToObject`, register the fetcher separately via `buildingContext.registerDataFetcher(objectName, propertyDescriptor, fetcher)`.

### 5.5 REST has no fetchers

REST serialises the response tree directly from the Java DTO. Jackson's default bean reflection walks getters on the DTO and emits a JSON field for each. See §6 for why this can bite.

---

## 6. REST JSON serialization — explicit serializer for anything with `Optional<SealedEntity>`

Jackson refuses to serialize `Optional<T>` by default (requires the `jackson-datatype-jdk8` module, which evitaDB does not enable). Any getter on a DTO returning `Optional<SealedEntity>` — including default interface methods — trips `valueToTree(...)` with:

```
Java 8 optional type `java.util.Optional<io.evitadb.api.requestResponse.data.SealedEntity>`
not supported by default: add Module "com.fasterxml.jackson.datatype:jackson-datatype-jdk8"
```

Symptom: HTTP 500 on queries where a `valueToTree`-serialized DTO contains (or could contain) an `Optional<SealedEntity>` field.

### 6.1 Fix: explicit field-by-field serializer

Never use `objectMapper.valueToTree(dto)` on a DTO whose contract exposes `Optional<SealedEntity>` getters. Instead, write an explicit serializer that lives alongside the other REST serializers for that concern, emits each field manually, and calls the shared `EntityJsonSerializer` path (via `serializeEntity(...)`) for entity values:

```java
@Nonnull
private JsonNode serializeHistogram(@Nonnull HistogramContract histogram, @Nonnull CatalogSchemaContract catalogSchema) {
    final ObjectNode node = this.objectJsonSerializer.objectNode();
    node.putIfAbsent(HistogramDescriptor.MIN.name(), this.objectJsonSerializer.serializeObject(histogram.getMin()));
    node.putIfAbsent(HistogramDescriptor.MAX.name(), this.objectJsonSerializer.serializeObject(histogram.getMax()));
    node.put(HistogramDescriptor.OVERALL_COUNT.name(), histogram.getOverallCount());
    node.putIfAbsent(HistogramDescriptor.BUCKETS.name(),
        this.objectJsonSerializer.getObjectMapper().valueToTree(histogram.getBuckets()));
    histogram.getMinReferencedEntity().ifPresent(entity -> node.putIfAbsent(
        ReferenceHistogramDescriptor.MIN_REFERENCED_ENTITY.name(),
        serializeEntity(entity, catalogSchema)));
    histogram.getMaxReferencedEntity().ifPresent(entity -> node.putIfAbsent(
        ReferenceHistogramDescriptor.MAX_REFERENCED_ENTITY.name(),
        serializeEntity(entity, catalogSchema)));
    return node;
}
```

Use the **same serializer** for all code paths that touch the DTO (e.g. attribute histogram, price histogram, reference-scope histogram all share one histogram serializer). Anchor-entity branches short-circuit when the optionals are empty, so the output shape stays unchanged for DTOs that never carry them.

---
