# Layers 5–6 · Descriptors and external APIs

## Layer 5: External API Core — Descriptors & Converters

**Module:** `evita_external_api_core`
**Package:** `io.evitadb.externalApi.api.catalog.schemaApi.model`

### 5.1 Create Scoped Descriptor (scope-aware fields only)

For scope-aware fields, create `ScopedNewFieldDescriptor.java` extending `ScopedDataDescriptor`:

```java
public interface ScopedNewFieldDescriptor extends ScopedDataDescriptor {
	PropertyDescriptor VALUES = PropertyDescriptor.builder()
		.name("values")
		.description(/* ... */)
		.type(nonNull(NewEnum[].class))
		.build();

	ObjectDescriptor THIS = ObjectDescriptor.builder()
		.name("ScopedNewField")
		.staticProperties(List.of(SCOPE, VALUES))
		.build();

	ObjectDescriptor THIS_INPUT = ObjectDescriptor.from(THIS)
		.name("InputScopedNewField")
		.build();
}
```

### 5.2 Add PropertyDescriptor to Schema Descriptor

```java
// In SchemaTypeDescriptor.java:
PropertyDescriptor NEW_FIELD = PropertyDescriptor.builder()
	.name("newField")
	.description(/* ... */)
	.type(/* nonNull(Boolean.class) or nonNullListRef(ScopedNewFieldDescriptor.THIS) */)
	.build();
```

### 5.3 Add to Mutation Descriptors

Add `PropertyDescriptor` to each mutation descriptor (`Create*Descriptor`, `Set*Descriptor`) with both output and input variants (using `PropertyDescriptor.from()` for the input variant).

### 5.4 Update Mutation Converters

For scope-aware fields, use `PropertyObjectListMapper` to deserialize nested structures:

```java
final ScopedNewField[] newFieldInScopes = input.getOptionalProperty(
	MutationDescriptor.NEW_FIELD_IN_SCOPES.name(),
	new PropertyObjectListMapper<>(
		getMutationName(),
		getExceptionFactory(),
		MutationDescriptor.NEW_FIELD_IN_SCOPES,
		ScopedNewField.class,
		nestedInput -> new ScopedNewField(
			nestedInput.getProperty(ScopedDataDescriptor.SCOPE),
			nestedInput.getProperty(ScopedNewFieldDescriptor.VALUES)
		)
	)
);
```

For simple fields, use direct `input.getProperty()` or `input.getOptionalProperty()`.

**Important — `getOptionalProperty()` overloads:** When reading array-typed properties (e.g., `Scope[]`), always use the **typed overload** `input.getOptionalProperty(name, Class)` — not the raw `input.getOptionalProperty(name)`. The raw overload returns the underlying `List` without type conversion, causing `ClassCastException` when the code expects an array. Example:

```java
// WRONG — returns raw List, will ClassCast to Scope[]:
final Scope[] scopes = input.getOptionalProperty(FACETED_IN_SCOPES.name());

// CORRECT — invokes toTargetType() -> toArrayOfSpecificType():
final Scope[] scopes = input.getOptionalProperty(FACETED_IN_SCOPES.name(), Scope[].class);
```

### 5.5 Custom Output Serialization for Non-Primitive Types

The base `MutationConverter.convertObjectToOutput()` uses reflection over `@SerializableCreator` constructor parameters and `Output.toSerializableValue()` for each value. **If any constructor parameter type is not natively supported** by `toSerializableValue()` (e.g., `Expression`, custom domain objects), the reflection-based output will throw.

To handle this, **override `convertToOutput(M mutation, Output output)`** in the converter to pre-set properties with custom serialization **before** calling `super.convertToOutput()`. Pre-set properties are skipped by the reflection logic (line ~167 of `MutationConverter`):

```java
@Override
protected void convertToOutput(
	@Nonnull MyMutation mutation,
	@Nonnull Output output
) {
	// Pre-serialize the non-primitive field BEFORE super call
	final ScopedFacetedPartially[] partially = mutation.getFacetedPartiallyInScopes();
	if (partially != null) {
		final List<Map<String, Object>> serialized = new ArrayList<>(partially.length);
		for (ScopedFacetedPartially entry : partially) {
			final Map<String, Object> entryMap = new LinkedHashMap<>(2);
			entryMap.put("scope", entry.scope());
			final Expression expr = entry.expression();
			entryMap.put("expression", expr != null ? expr.toExpressionString() : null);
			serialized.add(entryMap);
		}
		output.setProperty("facetedPartiallyInScopes", serialized);
	}
	super.convertToOutput(mutation, output);
}
```

**Tip:** If multiple converters need the same custom serialization, extract it as a `protected static` helper in the shared base class (e.g., `ReferenceSchemaMutationConverter`) to avoid code duplication.

### Checklist

- [ ] Scoped descriptor created (if scope-aware) with `THIS` and `THIS_INPUT`
- [ ] `PropertyDescriptor` added to schema descriptor
- [ ] Mutation descriptors updated (both output and input variants)
- [ ] Mutation converters updated with appropriate deserialization
- [ ] Typed `getOptionalProperty(name, Class)` overload used for array properties (not raw overload)
- [ ] `convertToOutput()` overridden for non-primitive types not supported by `Output.toSerializableValue()`

---

## Layer 6: External APIs

**Important — Backward Compatibility:** All external API changes must be **additive** (non-breaking). New fields must be **optional** or have sensible defaults so that older clients continue to work. Specifically:

- **gRPC:** New proto fields are optional by default in proto3. Never reuse field numbers. Old clients simply ignore unknown fields.
- **GraphQL:** New fields in output types are non-breaking. New fields in input types must be nullable/optional so existing mutations keep working.
- **REST:** New JSON fields in responses are non-breaking. New fields in request bodies must be optional with server-side defaults.

### 6a: gRPC

**Module:** `evita_external_api_grpc`

#### Proto Definitions

Add the new field to the relevant `.proto` files. Use the **next available field number** — never reuse old numbers, even for removed fields.

For a new enum, add to `GrpcEnums.proto`:

```protobuf
enum GrpcNewEnum {
	NEW_ENUM_VALUE_ONE = 0;
	NEW_ENUM_VALUE_TWO = 1;
}
```

For a scoped wrapper, add to `GrpcEvitaDataTypes.proto`:

```protobuf
message GrpcScopedNewField {
	GrpcEntityScope scope = 1;
	repeated GrpcNewEnum values = 2;
}
```

Add to schema and mutation messages in the appropriate `.proto` files. For simple booleans, use `bool` or `google.protobuf.BoolValue` (for nullable booleans).

After editing protos, **regenerate Java stubs** (build the `evita_external_api_grpc` module).

#### EvitaEnumConverter (if new enum)

Add bidirectional conversion methods. The `toEvita()` direction must handle `UNRECOGNIZED`:

```java
@Nonnull
public static NewEnum toNewEnum(@Nonnull GrpcNewEnum grpc) {
	return switch (grpc) {
		case NEW_ENUM_VALUE_ONE -> NewEnum.VALUE_ONE;
		case NEW_ENUM_VALUE_TWO -> NewEnum.VALUE_TWO;
		case UNRECOGNIZED ->
			throw new EvitaInvalidUsageException("Unrecognized: " + grpc);
	};
}
```

#### EntitySchemaConverter and Mutation Converters

Update `EntitySchemaConverter` and gRPC mutation converters to map the new field between gRPC and domain types. For scope-aware fields, the pattern uses `addAll*` on the builder and stream mapping for the reverse direction.

**Backward compatibility note:** gRPC `repeated` fields default to empty lists, and new `bool` fields default to `false`. Converters must handle these defaults gracefully — empty list should map to `null` (not provided), not to an empty configuration.

### 6b: GraphQL

**Module:** `evita_external_api_graphql`

1. **Type registration in Catalog API** — register `ScopedNewFieldDescriptor.THIS` and `THIS_INPUT` in `CommonEvitaSchemaSchemaBuilder`
2. **Type registration in System API** — register `ScopedNewFieldDescriptor.THIS` in `SystemGraphQLSchemaBuilder`. This is a **separate** GraphQL schema builder for the system-level API (health checks, catalog management, CDC subscriptions). It maintains its own list of registered types independently of the catalog schema builder. Missing this causes `graphql.AssertException: type ... not found in schema` errors in `EvitaServerTest` and all `SystemGraphQL*` tests.
3. **DataFetcher** — for scope-aware fields, create a singleton `DataFetcher` that converts `Map<Scope, Set<NewEnum>>` to `List<ScopedNewField>` for GraphQL output. For simple fields, no DataFetcher is needed — GraphQL Java resolves them from getters automatically.
4. **Register DataFetcher** in `EntitySchemaSchemaBuilder` (or the appropriate schema builder)

**Backward compatibility note:** New output fields are non-breaking. New input fields must be optional so existing mutations without the field still parse.

### 6c: REST

**Module:** `evita_external_api_rest`

1. **Schema type registration** in `EntitySchemaObjectBuilder` — registers scoped descriptor types (e.g., `ScopedNewFieldDescriptor.THIS` and `THIS_INPUT`) as reusable OpenAPI component schemas. This is for the **schema output/input types**, not for mutations.
2. **Mutation registration in `CatalogRestBuilder`** — when adding a **new mutation class**, it must be registered in **three** methods:
   - `buildMutationInterface()` — add `typeRefTo(SetSchemaTypeNewFieldMutationDescriptor.THIS.name())` to the mutation union discriminator
   - `buildInputMutations()` — add `SetSchemaTypeNewFieldMutationDescriptor.THIS_INPUT` to register the input mutation schema
   - `buildOutputMutations()` — add `SetSchemaTypeNewFieldMutationDescriptor.THIS` to register the output mutation schema
3. **Mutation registration in `SystemRestBuilder`** — the **system REST API** has its own builder with a **separate type registry** (analogous to `SystemGraphQLSchemaBuilder` for GraphQL). New mutations must be registered in **two** methods:
   - `buildMutationInterface()` — add `typeRefTo(SetSchemaTypeNewFieldMutationDescriptor.THIS.name())`
   - `buildOutputMutations()` — add `SetSchemaTypeNewFieldMutationDescriptor.THIS`

   **Note:** `SystemRestBuilder` does NOT have a `buildInputMutations()` — the system API only reads mutations (from CDC/WAL), it does not accept mutation input.
4. **JSON serialization** — for scope-aware fields, add a serialization method in `SchemaJsonSerializer` that converts `Map<Scope, ...>` to a JSON array. Call it from `EntitySchemaJsonSerializer`. For simple fields, Jackson serializes them from the getter automatically.
5. **REST functional test DTO helpers** — update `CatalogRestSchemaEndpointFunctionalTest.createReferenceSchemaDto()` (or equivalent `create*SchemaDto()` method) to include the new field. For scope-aware fields, create a new `create*Dto()` helper method that converts the schema's map data into the expected JSON structure (list of maps with scope + value). Without this, all REST schema endpoint functional tests will fail with JSON path mismatches.

**Backward compatibility note:** New JSON fields in responses are non-breaking. Ensure request deserialization treats the new field as optional.

### Checklist

- [ ] **gRPC:** Proto definitions added with correct field numbers (never reused)
- [ ] **gRPC:** Java stubs regenerated
- [ ] **gRPC:** `EvitaEnumConverter` updated (if new enum)
- [ ] **gRPC:** `EntitySchemaConverter` and mutation converters updated
- [ ] **gRPC:** Empty/default handling is backward compatible
- [ ] **GraphQL:** Types registered in `CommonEvitaSchemaSchemaBuilder` (Catalog API)
- [ ] **GraphQL:** Types registered in `SystemGraphQLSchemaBuilder` (System API)
- [ ] **GraphQL:** DataFetcher created and registered (if scope-aware)
- [ ] **GraphQL:** Input types allow omission of new field
- [ ] **REST:** Schema types registered in `EntitySchemaObjectBuilder`
- [ ] **REST:** *(New mutations only)* Mutation registered in `CatalogRestBuilder` (3 methods: `buildMutationInterface`, `buildInputMutations`, `buildOutputMutations`)
- [ ] **REST:** *(New mutations only)* Mutation registered in `SystemRestBuilder` (2 methods: `buildMutationInterface`, `buildOutputMutations`)
- [ ] **REST:** Serializer added/updated
- [ ] **REST:** Request deserialization treats new field as optional

---
