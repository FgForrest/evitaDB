# gRPC proto, builders and converters

## 7. gRPC protobuf + converters

### 7.1 Adding proto fields

All proto files live under `evita_external_api_grpc/shared/src/main/resources/META-INF/io/evitadb/externalApi/grpc/`. After editing:

```
mvn generate-sources -pl evita_external_api/evita_external_api_grpc/shared
```

The `protobuf-maven-plugin` regenerates Java under `src/main/java/io/evitadb/externalApi/grpc/generated/`. The maven-replacer plugin restamps licence headers automatically.

### 7.2 Message fields are inherently optional

proto3 message-typed fields do not need the `optional` keyword — the generated code always emits `has*()` and `get*()` accessors. Prefer message types for anything optional rather than wrapper types (except for primitive `Int32Value`/`StringValue` which require `google/protobuf/wrappers.proto`).

```proto
message GrpcHistogram {
  GrpcBigDecimal min = 1;
  GrpcBigDecimal max = 2;
  int32 overallCount = 3;
  repeated GrpcBucket buckets = 4;
  GrpcSealedEntity minReferencedEntity = 5;   // optional without keyword — use hasMinReferencedEntity()
  GrpcSealedEntity maxReferencedEntity = 6;
}
```

### 7.3 Enum backward compatibility

Two iron rules:

1. **Never change an existing enum value's tag.** Old clients and any serialized bytes on disk rely on the tag. Only append new values with fresh tags. Keep the default (tag 0) meaningful — proto3 decodes an unset field to that value.
2. **Enum value names share a file-level namespace in proto3.** A plain `NONE` in `GrpcFacetStatisticsDepth` collides with `NONE` in `GrpcPriceInnerRecordHandling` defined in the same file. The compiler error is `"NONE" is already defined in "io.evitadb.externalApi.grpc.generated"`. Prefix new values when a clash exists: `STATISTICS_NONE = 2`.

When a request-only enum (never emitted by the server) gains a new value, old clients are unaffected — they never receive the new tag. When a response enum gains a value, cap rollout or gate behind client-version detection.

### 7.4 Server-side builders — thread `clientVersion`

Builders that convert Java DTOs to gRPC messages live in `evita_external_api_grpc/server/.../builders/**/`. If the new DTO embeds `SealedEntity`, the builder must accept a `@Nullable SemVer clientVersion` and forward it to `EntityConverter.toGrpcSealedEntity(entity, clientVersion)`:

```java
@Nonnull
static GrpcHistogram buildHistogram(@Nonnull HistogramContract histogram, @Nullable SemVer clientVersion) {
    final GrpcHistogram.Builder builder = GrpcHistogram.newBuilder()
        .setMin(toGrpcBigDecimal(histogram.getMin()))
        .setMax(toGrpcBigDecimal(histogram.getMax()))
        .setOverallCount(histogram.getOverallCount())
        .addAllBuckets(...);
    histogram.getMinReferencedEntity().ifPresent(entity ->
        builder.setMinReferencedEntity(EntityConverter.toGrpcSealedEntity(entity, clientVersion)));
    histogram.getMaxReferencedEntity().ifPresent(entity ->
        builder.setMaxReferencedEntity(EntityConverter.toGrpcSealedEntity(entity, clientVersion)));
    return builder.build();
}
```

Each caller upstream already has a `clientVersion` in scope — pass it through. Keep the builder's signature consistent across DTO flavours that may not embed entities (e.g. attribute/price histograms) to avoid a dual code path.

### 7.5 Client-side converters — thread entity context

`ResponseConverter` turns `GrpcXxx` messages into Java DTOs. Simple DTOs use a one-arg `toXxx(grpc)` overload; DTOs that embed `SealedEntity` need entity-fetching context and therefore a richer overload:

```java
@Nonnull
private static Histogram toHistogram(@Nonnull GrpcHistogram grpcHistogram) {
    // used where the DTO never carries entities
    return new Histogram(buckets, toBigDecimal(grpcHistogram.getMax()));
}

@Nonnull
private static Histogram toHistogram(
    @Nonnull Function<GrpcSealedEntity, SealedEntitySchema> entitySchemaFetcher,
    @Nonnull EvitaRequest evitaRequest,
    @Nullable EntityFetch entityFetch,
    @Nonnull GrpcHistogram grpcHistogram
) {
    final SealedEntity minEntity = grpcHistogram.hasMinReferencedEntity()
        ? EntityConverter.toEntity(
            entitySchemaFetcher,
            evitaRequest.deriveCopyWith(grpcHistogram.getMinReferencedEntity().getEntityType(), entityFetch),
            grpcHistogram.getMinReferencedEntity(),
            SealedEntity.class, SEALED_ENTITY_TYPE_CONVERTER)
        : null;
    // ... and same for max
    return new Histogram(buckets, toBigDecimal(grpcHistogram.getMax()), minEntity, maxEntity);
}
```

Call the rich overload from the parent deserializer that already has the context (`entitySchemaFetcher`, `evitaRequest`, `entityFetch`). The `entityFetch` usually comes from the same require constraint that caused the engine to populate the entity in the first place.

### 7.6 Enum converter — new values everywhere

`EvitaEnumConverter` has switch-case methods in both directions. Add the new value to **both** methods and cover the `UNRECOGNIZED` gRPC sentinel with an explicit error:

```java
return switch (grpcFacetStatisticsDepth) {
    case COUNTS -> FacetStatisticsDepth.COUNTS;
    case IMPACT -> FacetStatisticsDepth.IMPACT;
    case STATISTICS_NONE -> FacetStatisticsDepth.NONE;
    case UNRECOGNIZED -> throw new EvitaInvalidUsageException("Unrecognized remote facet statistics depth: " + grpcFacetStatisticsDepth);
};
```

The Java-to-gRPC direction must be exhaustive over the Java enum (the switch expression forces this at compile time).

---
