# Layers 1–4 · Schema contracts, DTOs, builders and mutations

## Layer 1: Schema Contracts & Editors

**Module:** `evita_api`
**Package:** `io.evitadb.api.requestResponse.schema`

### 1.1 Define a New Enum (if applicable)

Only needed when the field introduces a new enumeration. Skip for boolean/string fields.

```java
public enum NewEnum {
	/** Description of first value. */
	VALUE_ONE,
	/** Description of second value. */
	VALUE_TWO
}
```

### 1.2 Add Getters to the Schema Contract

**For scope-aware fields** — use the three-tier getter pattern (default scope -> specific scope -> all scopes):

```java
@Nonnull
default Set<NewEnum> getNewField() {
	return getNewField(Scope.DEFAULT_SCOPE);
}

@Nonnull
Set<NewEnum> getNewField(@Nonnull Scope scope);

@Nonnull
Map<Scope, Set<NewEnum>> getNewFieldInScopes();
```

**For simple fields** — a single getter suffices:

```java
// Boolean:
boolean isNewField();

// Enum:
@Nonnull
NewEnum getNewField();

// Nullable:
@Nullable
String getNewField();
```

### 1.3 Add Editor Methods

Fluent methods returning the builder type `T`:

```java
// Scope-aware:
@Nonnull
default T withNewField(@Nonnull NewEnum... values) {
	return withNewFieldInScope(Scope.DEFAULT_SCOPE, values);
}

@Nonnull
T withNewFieldInScope(@Nonnull Scope scope, @Nonnull NewEnum... values);

// Simple boolean:
@Nonnull
T withNewField();

@Nonnull
T withoutNewField();
```

### 1.4 Reflected Reference Schema (ReferenceSchema changes only)

**This step applies only when modifying `ReferenceSchema`**, because `ReflectedReferenceSchema` inherits settings from its target reference. Other schema types do not have a reflected variant.

```java
// In ReflectedReferenceSchemaContract.java:
boolean isNewFieldInherited();

// In ReflectedReferenceSchemaEditor.java:
@Nonnull
S withNewFieldInherited();
```

### Checklist

- [ ] New enum created (if applicable)
- [ ] Getters added to `SchemaTypeContract` (three-tier for scope-aware, single for simple)
- [ ] Editor fluent methods added to `SchemaTypeEditor`
- [ ] `@Nonnull` / `@Nullable` annotations on all parameters and return types
- [ ] JavaDoc with Markdown formatting on all new methods
- [ ] *(ReferenceSchema only)* `isNewFieldInherited()` in `ReflectedReferenceSchemaContract`
- [ ] *(ReferenceSchema only)* `withNewFieldInherited()` in `ReflectedReferenceSchemaEditor`

---

## Layer 2: Schema DTOs

**Module:** `evita_api`
**Package:** `io.evitadb.api.requestResponse.schema.dto`

### 2.1 Add Field and Constructor Parameter

```java
// Scope-aware:
protected final Map<Scope, Set<NewEnum>> newFieldInScopes;
// In constructor:
this.newFieldInScopes = CollectionUtils.toUnmodifiableMap(newFieldInScopes);

// Simple:
private final boolean newField;
```

### 2.2 Implement Contract Getters

```java
// Scope-aware:
@Nonnull
@Override
public Set<NewEnum> getNewField(@Nonnull Scope scope) {
	final Set<NewEnum> values = this.newFieldInScopes.get(scope);
	return values != null ? values : Collections.emptySet();
}

@Nonnull
@Override
public Map<Scope, Set<NewEnum>> getNewFieldInScopes() {
	return this.newFieldInScopes;
}
```

### 2.3 Static Converter Methods (scope-aware fields only)

For scope-aware fields, add conversion helpers on the DTO class:

- **`toNewFieldEnumMap(ScopedNewField[])`** — converts scoped array to `Map<Scope, Set<NewEnum>>`
- **`defaultNewField(Map<Scope, ...>)`** — creates default values for scopes that need them
- **`resolveNewField(ScopedNewField[], ...)`** — resolves explicit array or falls back to defaults

These follow the pattern of existing methods like `toReferenceIndexEnumMap()` and `resolveIndexedComponents()` in `ReferenceSchema.java`.

### 2.4 Update `_internalBuild()` Overloads

Add the new parameter to all `_internalBuild()` overloads. There are typically two forms:

```java
// Form 1: Array/primitive-based (used by mutations and serializers)
@Nonnull
public static SchemaType _internalBuild(
	// ... existing params ...
	@Nullable ScopedNewField[] newFieldInScopes,  // scope-aware
	// OR: boolean newField,                       // simple
	// ... remaining params ...
)

// Form 2: Map/final-type-based (used by internal construction)
@Nonnull
public static SchemaType _internalBuild(
	// ... existing params ...
	@Nonnull Map<Scope, Set<NewEnum>> newFieldInScopes,  // scope-aware
	// OR: boolean newField,                               // simple
	// ... remaining params ...
)
```

### 2.5 Reflected Reference Schema DTO (ReferenceSchema changes only)

In `ReflectedReferenceSchema.java`, add inheritance resolution:

```java
private final boolean newFieldInherited;

// In constructor:
this.newFieldInherited = newFieldInScopes == null;
```

Add a private static resolution method that checks: explicit value -> inherited from reflected reference -> default fallback.

### 2.6 Update equals() / hashCode() / toString()

Include the new field in all three methods on the DTO.

### Checklist

- [ ] Field added to DTO with immutable wrapping
- [ ] Contract getter methods implemented
- [ ] Static converter/resolver methods added (scope-aware fields)
- [ ] Both `_internalBuild()` overloads updated
- [ ] **All callers of `_internalBuild()` updated** — grep for `_internalBuild(` across the entire `evita_api` module; every call that reconstructs the schema must pass the new parameter (see Pitfall #10)
- [ ] `equals()` / `hashCode()` / `toString()` updated
- [ ] *(ReferenceSchema only)* Reflected DTO inheritance resolution added

---

## Layer 3: Builders

**Module:** `evita_api`
**Package:** `io.evitadb.api.requestResponse.schema.builder`

### 3.1 Implement Editor Method

Builders accumulate mutations — they do NOT store the field directly:

```java
@Nonnull
@Override
public SchemaTypeBuilder withNewFieldInScope(
	@Nonnull Scope scope,
	@Nonnull NewEnum... values
) {
	this.updatedSchemaDirty = updateMutationImpact(
		this.updatedSchemaDirty,
		addMutations(
			this.catalogSchema, this.entitySchema, this.mutations,
			new SetSchemaTypeNewFieldMutation(
				getName(),
				/* ... existing related fields ... */,
				new ScopedNewField[]{
					new ScopedNewField(scope, values)
				}
			)
		)
	);
	return this;
}
```

### 3.2 Update CreateMutation Initialization

In the builder constructor (`if (createNew)` block), pass `null` for the new field to indicate defaults:

```java
this.mutations.add(
	new CreateSchemaTypeSchemaMutation(
		/* ... existing args ... */,
		null,  // newFieldInScopes — null means use defaults
		/* ... remaining args ... */
	)
);
```

### 3.3 Reflected Builder (ReferenceSchema changes only)

```java
@Nonnull
@Override
public ReflectedReferenceSchemaBuilder withNewFieldInherited() {
	this.updatedSchemaDirty = updateMutationImpact(
		this.updatedSchemaDirty,
		addMutations(
			this.catalogSchema, this.entitySchema, this.mutations,
			new SetSchemaTypeNewFieldMutation(
				getName(),
				/* ... */,
				(ScopedNewField[]) null  // null = inherited
			)
		)
	);
	return this;
}
```

### Checklist

- [ ] Editor method implemented — creates mutation, does NOT store field
- [ ] CreateMutation initialization passes `null` for new field (defaults)
- [ ] Builder returns `this` for fluent chaining
- [ ] *(ReferenceSchema only)* Reflected builder `withNewFieldInherited()`

---

## Layer 4: Mutations

**Module:** `evita_api`
**Package:** `io.evitadb.api.requestResponse.schema.mutation.*`

### 4.1 Create Scoped Wrapper Record (scope-aware fields only)

If the new field is scope-aware, create a `ScopedNewField` record:

```java
public record ScopedNewField(
	@Nonnull Scope scope,
	@Nonnull NewEnum[] values
) implements Serializable {

	public static final ScopedNewField[] EMPTY = new ScopedNewField[0];

	public ScopedNewField {
		Assert.notNull(scope, "Scope must not be null");
		Assert.notNull(values, "Values must not be null");
	}

	// IMPORTANT: Override equals/hashCode because arrays use reference equality
	@Override
	public boolean equals(Object o) {
		if (this == o) return true;
		if (!(o instanceof ScopedNewField that)) return false;
		return scope == that.scope && Arrays.equals(values, that.values);
	}

	@Override
	public int hashCode() {
		int result = scope.hashCode();
		result = 31 * result + Arrays.hashCode(values);
		return result;
	}

	@Override
	public String toString() {
		return "ScopedNewField[scope=" + scope +
			", values=" + Arrays.toString(values) + ']';
	}
}
```

### 4.2 Update Create Mutation

Add the field to both constructor overloads:

```java
@Getter @Nullable private final ScopedNewField[] newFieldInScopes;
// OR for simple: @Getter private final boolean newField;

// Simple constructor chains to full constructor with null/default:
this(/* ... */, null, /* ... */);

// Full constructor (@SerializableCreator):
this.newFieldInScopes = newFieldInScopes;
```

Update `mutate()` to pass the field to `_internalBuild()`.

Update `combineWith()` to add a `makeMutationIfDifferent()` call comparing the new field.

### 4.3 Create or Update Set Mutation

Add the new field as a parameter to the set mutation. Follow the constructor hierarchy pattern (simple -> detailed -> full with `@SerializableCreator`).

### 4.4 Mutation Combination — Merging

When combining mutations with the same name, merge scoped fields by putting newer scope entries over older ones. For `null` (inherited), let `null` win as the latest mutation.

### 4.5 Reflected Change Detection (ReferenceSchema changes only)

```java
private boolean hasNewFieldChanged(@Nonnull ReflectedReferenceSchema schema) {
	if (this.newFieldInScopes == null) {
		return !schema.isNewFieldInherited();
	}
	if (schema.isNewFieldInherited()) {
		return true;
	}
	return !schema.getNewFieldInScopes().equals(
		SchemaType.toNewFieldEnumMap(this.newFieldInScopes)
	);
}
```

### Checklist

- [ ] Scoped wrapper record created (if scope-aware) with `EMPTY` constant, validation, custom `equals`/`hashCode`
- [ ] Create mutation updated — both constructors, field, `mutate()`, `combineWith()`
- [ ] Set mutation updated (or created) with new field parameter
- [ ] Mutation combination properly merges fields
- [ ] *(ReferenceSchema only)* Create reflected mutation updated
- [ ] *(ReferenceSchema only)* Reflected change detection implemented

---
