# Descriptors, inheritance, overrides and caches

## 1. Descriptors and their inheritance

Descriptors are the API-independent description of an object. There are two key types:

- **`PropertyDescriptor`** — a single field with a name, description, and optional type (`PrimitivePropertyDataTypeDescriptor` for primitives, `TypePropertyDataTypeDescriptor.nonNullRef(...)` / `nullableRef(...)` / `nonNullListRef(...)` for named object references). Types may be left unset when the field's type depends on per-instance context (e.g. per-reference-schema entity types) — schema builders plug the concrete type at build time.
- **`ObjectDescriptor`** — a named object with a description, an ordered list of static properties, an optional `interfaceDescriptor`, and an optional `representedClass`. Use one per response object type.

### 1.1 Static constants pattern

```java
public interface HistogramDescriptor {
    PropertyDescriptor MIN = PropertyDescriptor.builder()
        .name("min").description("...").type(nonNull(BigDecimal.class)).build();
    PropertyDescriptor BUCKETS = PropertyDescriptor.builder()
        .name("buckets").description("...").type(nonNullListRef(BucketDescriptor.THIS)).build();

    ObjectDescriptor THIS = ObjectDescriptor.builder()
        .name("Histogram")
        .description("...")
        .staticProperties(List.of(MIN, MAX, OVERALL_COUNT, BUCKETS))
        .build();
}
```

A property with **no type** is valid — the schema builder will plug the concrete type later via the `propertyBuilderTransformer`/`fieldBuilderTransformer`. Use this for fields whose type depends on context (e.g. `GROUP_ENTITY`, `FACET_ENTITY`, `MIN_REFERENCED_ENTITY`).

### 1.2 Wildcard names for parametrized objects

An `ObjectDescriptor` name that contains `*` is a template resolved at build time:
- `"*Histogram"` — `*` is a prefix placeholder, replaced with one or more dynamic names joined in PascalCase (e.g. `CategoryHistogram` for referenced entity type `Category`).
- `"*FacetStatistics"` — same — generates names like `ProductCategoriesFacetStatistics`.
- Call site: `ReferenceHistogramDescriptor.THIS.name(referencedEntityType)`.

Use static names when the descriptor represents one singleton type (shared by all queries). Use wildcard names when the descriptor is a **template** generating a family of concrete types.

### 1.3 Inheriting from another descriptor

Two factory methods on `ObjectDescriptor` let a new descriptor borrow properties from an existing one (`ObjectDescriptor.java:104-150`):

- **`ObjectDescriptor.from(base)`** — copies `base.staticProperties` into the new descriptor's builder but **discards the name** so a new name can be supplied. No interface relationship is recorded. Use when you want to reuse fields but the new object is **not** polymorphically related to the base.
- **`ObjectDescriptor.implementing(interfaceDescriptor)`** — copies `base.staticProperties` **and** records `interfaceDescriptor` as the new object's `interfaceDescriptor`. REST's object transformer reads this and emits OpenAPI `allOf`; GraphQL concrete implementations must additionally call `withInterface(...)` (see §2.4). Use when the new object is a concrete implementation of a polymorphic interface.

```java
// Reuse properties, no interface relation:
ObjectDescriptor THIS = ObjectDescriptor.from(HistogramDescriptor.THIS).name("*Histogram").build();

// Polymorphic concrete implementation:
ObjectDescriptor THIS = ObjectDescriptor.implementing(HistogramDescriptor.THIS_INTERFACE)
    .name("*Histogram")
    .build();
```

### 1.4 `normalizeProperties()` and overriding

`ObjectDescriptor.normalizeProperties` de-duplicates `staticProperties` by property name keeping the **last** occurrence. That means you can use `.staticProperty(MY_OVERRIDE)` after a `.from(...)` to replace an inherited property's definition with a narrower one. Rely on this rather than manually filtering the list.

---

## 2. Interface descriptors

Polymorphic objects in evitaDB follow the **`THIS_INTERFACE` + concrete `THIS`** pattern. The descriptor module declares both; every module that exposes the object picks them up.

### 2.1 Declaring an interface

```java
public interface HistogramDescriptor {
    PropertyDescriptor MIN = ...; PropertyDescriptor MAX = ...; /* ... */

    // interface: named after the user-facing type. Lists the common fields.
    ObjectDescriptor THIS_INTERFACE = ObjectDescriptor.builder()
        .name("Histogram")
        .staticProperties(List.of(MIN, MAX, OVERALL_COUNT, BUCKETS))
        .build();

    // concrete default implementation (used where no polymorphism is needed).
    // Distinct name is required — GraphQL does not allow an interface and an object
    // to share a name.
    ObjectDescriptor THIS = ObjectDescriptor.implementing(THIS_INTERFACE)
        .name("BaseHistogram")
        .build();
}
```

Sibling descriptors declare themselves as implementations:

```java
public interface ReferenceHistogramDescriptor {
    PropertyDescriptor MIN_REFERENCED_ENTITY = ...;
    PropertyDescriptor MAX_REFERENCED_ENTITY = ...;

    ObjectDescriptor THIS = ObjectDescriptor.implementing(HistogramDescriptor.THIS_INTERFACE)
        .name("*Histogram")         // parametrized per referenced entity type
        .build();
}
```

### 2.2 Registering the GraphQL interface

Register the interface in whichever builder owns the surrounding type — typically the builder that registers the concrete implementations. Each builder holds its own `interfaceBuilderTransformer` and building context:

```java
final GraphQLInterfaceType histogramInterface = HistogramDescriptor.THIS_INTERFACE
    .to(this.interfaceBuilderTransformer)   // emits fields from staticProperties
    .field(buildHistogramBucketsField())    // overrides auto-generated `buckets` with arguments (see §3)
    .build();
this.buildingContext.registerType(histogramInterface);
this.buildingContext.registerTypeResolver(histogramInterface, HelperInterfaceTypeResolver.getInstance());
```

`HelperInterfaceTypeResolver` is used for interfaces that are never returned directly by a field selection — GraphQL still requires a `TypeResolver`, and the helper throws if called (because queries return concrete implementations, not the interface itself). Use a real `TypeResolver` only when a field's declared return type is the interface and the runtime type must be disambiguated.

### 2.3 Registering the REST interface

REST has no native interface. `ObjectDescriptorToOpenApiObjectTransformer` reads `interfaceDescriptor()` from any concrete descriptor and emits an OpenAPI `allOf` link to that interface — so in practice the interface is registered as a plain object type and concrete implementations reference it via `allOf`. Register the interface object alongside any concrete implementation that uses it:

```java
this.buildingContext.registerType(HistogramDescriptor.THIS_INTERFACE.to(this.objectBuilderTransformer).build());
this.buildingContext.registerType(HistogramDescriptor.THIS.to(this.objectBuilderTransformer).build());
```

### 2.4 Concrete types declaring interface membership

Every concrete GraphQL type must explicitly declare its interface:

```java
HistogramDescriptor.THIS
    .to(this.objectBuilderTransformer)
    .withInterface(typeRef(HistogramDescriptor.THIS_INTERFACE.name()))   // <-- required
    .field(buildHistogramBucketsField())
    .build();
```

For REST this is automatic — the transformer reads `interfaceDescriptor()` from the descriptor. For GraphQL it is manual (`withInterface(...)`) and must appear on every concrete implementation, including per-parametrized types built inside dedicated per-key builders (§4).

---

## 3. Field overrides and the "signature must match" rule

### 3.1 The GraphQL rule

> An object type implementing an interface must declare every interface field with an **identical signature** — same name, same return type, and same argument list. Adding extra non-nullable arguments is a schema-validation error.

Symptom:
```
invalid schema: object type 'BaseHistogram' field 'buckets' defines an additional non-optional
argument 'requestedCount' which is not allowed because field is also defined in interface 'Histogram'
```

### 3.2 Overriding a transformer-generated field

`ObjectDescriptorToGraphQLInterfaceTransformer` and `ObjectDescriptorToGraphQLObjectTransformer` both walk `staticProperties` and emit one field per property via `fieldBuilderTransformer`. That field has **no arguments** — only the name/description/type from the descriptor.

If any implementation needs to add arguments to a field, the interface **must declare the same arguments**. Do this by:

1. Extracting the field definition into a helper method (single source of truth).
2. Calling the transformer first, then `.field(helper())` — `GraphQLInterfaceType.Builder#field` and `GraphQLObjectType.Builder#field` replace any earlier entry with the same name (the internal storage is keyed by name).

```java
// helper — single definition of `buckets` with its arguments
@Nonnull
private GraphQLFieldDefinition buildHistogramBucketsField() {
    return HistogramDescriptor.BUCKETS
        .to(this.fieldBuilderTransformer)
        .argument(BucketsFieldHeaderDescriptor.REQUESTED_COUNT.to(this.argumentBuilderTransformer))
        .argument(BucketsFieldHeaderDescriptor.BEHAVIOR.to(this.argumentBuilderTransformer))
        .build();
}

// interface — .to(...) emits the 4 base fields, then .field(...) replaces `buckets`
final GraphQLInterfaceType histogramInterface = HistogramDescriptor.THIS_INTERFACE
    .to(this.interfaceBuilderTransformer)
    .field(buildHistogramBucketsField())
    .build();

// concrete implementation — same override so the signatures line up
return HistogramDescriptor.THIS
    .to(this.objectBuilderTransformer)
    .withInterface(typeRef(HistogramDescriptor.THIS_INTERFACE.name()))
    .field(buildHistogramBucketsField())
    .build();
```

If the helper lives on a different builder class than the one declaring the concrete implementation, pass it in as a `Supplier<GraphQLFieldDefinition>` or expose it via a shared utility — whichever fits the existing class boundaries. Apply the same helper in every concrete implementation, including per-parametrized types built in dedicated builders (§4).

### 3.3 Dynamic typing of descriptor-less fields

When a `PropertyDescriptor` is declared without a type (its `.type(...)` call is omitted), the type is plugged per-instance at build time. Use the descriptor itself (not a copy) so the name/description are preserved:

```java
typeBuilder.field(
    ReferenceHistogramDescriptor.MIN_REFERENCED_ENTITY
        .to(this.fieldBuilderTransformer)
        .type(referencedEntityObject)     // plugged at build time
        .build()
);
```

The same call in REST uses `this.propertyBuilderTransformer`:

```java
objectBuilder.property(
    ReferenceHistogramDescriptor.MIN_REFERENCED_ENTITY
        .to(this.propertyBuilderTransformer)
        .type(referencedEntityObject)
);
```

---

## 4. Parametrized object cache (per-context deduplication)

When a descriptor is a template that produces a family of concrete types (e.g. per-reference-schema, per-referenced-entity-type), you must avoid building the same type twice. There are two caching strategies, and the choice matters:

- **Cache by `(owningEntity, reference)`** — a new concrete type per `(owner, reference)` pair. Use only when the type genuinely varies between owners.
- **Cache by referenced-entity-type only** — a single concrete type shared by every reference targeting the same entity. Prefer this when the target entity schema alone determines the shape.

### 4.1 Cache key records

One immutable record per cache, co-located with the builder that uses it:

```java
public record ReferenceHistogramKey(@Nonnull String referencedEntityType) {
}
```

Use `record` so `equals`/`hashCode` are free. Keep the record in the same package as the builder that owns the cache semantics.

### 4.2 GraphQL — cache on the building context

Caches live on the **building context** that spans the lifetime of schema construction (for catalog-level types this is `CatalogGraphQLSchemaBuildingContext`; for collection-level types it is the narrower collection context). Each cache exposes a `getOrCompute...` method that registers the type with the schema the first time it is built:

```java
@Nonnull private final Map<ReferenceHistogramKey, GraphQLObjectType> referenceHistogramObjects;

// in the constructor, pre-size to the expected cardinality
this.referenceHistogramObjects = createHashMap(uniqueReferencedEntityTypesCount);

@Nonnull
public GraphQLObjectType getOrComputeReferenceHistogramObject(
    @Nonnull ReferenceHistogramKey key,
    @Nonnull Supplier<GraphQLObjectType> builder
) {
    return this.referenceHistogramObjects.computeIfAbsent(
        key,
        k -> {
            final GraphQLObjectType newObject = builder.get();
            this.registerType(newObject);
            return newObject;
        }
    );
}
```

For interfaces, the cache value is `GraphQLInterfaceType` and the registration also calls `registerTypeResolver(newInterface, HelperInterfaceTypeResolver.getInstance())`.

Pick the narrowest building context that still spans every caller. A type shared across entity collections belongs on the catalog context; a type scoped to one collection belongs on that collection's context.

### 4.3 Dedicated builder class

Extract each cached per-key builder into a small `@RequiredArgsConstructor` class. Its constructor accepts:

- The building context that owns the cache (for `getOrCompute...`).
- The transformers it needs (object / interface / field / property / argument).
- Any sibling builders it delegates to.

```java
@RequiredArgsConstructor
public class ReferenceHistogramObjectBuilder {
    @Nonnull private final CatalogGraphQLSchemaBuildingContext buildingContext;
    @Nonnull private final ObjectDescriptorToGraphQLObjectTransformer objectBuilderTransformer;
    @Nonnull private final PropertyDescriptorToGraphQLFieldTransformer fieldBuilderTransformer;
    @Nonnull private final PropertyDescriptorToGraphQLArgumentTransformer argumentBuilderTransformer;

    @Nonnull
    public GraphQLObjectType getOrBuild(@Nonnull ReferenceSchemaContract referenceSchema) {
        final String referencedEntityType = referenceSchema.getReferencedEntityType();
        final ReferenceHistogramKey key = new ReferenceHistogramKey(referencedEntityType);
        return this.buildingContext.getOrComputeReferenceHistogramObject(
            key,
            () -> buildReferenceHistogramObject(referenceSchema, referencedEntityType)
        );
    }
    // ...
}
```

Inject (or instantiate) the builder from whatever parent slice owns the enclosing type. Any caller that needs the cached type calls `.getOrBuild(key)`; the cache ensures a single registration per key.

### 4.4 REST — `getRegisteredType(name)` as cache

REST does not keep a separate cache map — `RestBuildingContext.getRegisteredType(name)` serves as the de-duplication point. The builder computes the final type name first, then:

```java
return this.buildingContext.getRegisteredType(typeName)
    .orElseGet(() -> buildAndRegister(typeName, ...));
```

Name the type deterministically, including every cache-key component in the name so two different keys never collide on the same name (e.g. `{referencedEntityType}[Localized]Histogram`). The localisation flag must be part of the name when localised and non-localised variants coexist.

---
