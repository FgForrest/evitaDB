# Layers 7–8 · Kryo schema and WAL serialization

## Layer 7: Kryo Schema Serializers

**Module:** `evita_store_server`
**Package:** `io.evitadb.store.schema.serializer`

### 7.1 Register New Enum (if applicable)

In `SchemaKryoConfigurer.java` — add at the **end** (before the assertion):

```java
kryo.register(NewEnum.class, new EnumNameSerializer<>(), index++);
```

Always use `EnumNameSerializer` for enums — it persists names (not ordinals), safe across reordering. Never insert in the middle — append to preserve stable index numbering.

### 7.2 Serial Version Hash Workflow

The `SerialVersionBasedSerializer` uses the target class's `serialVersionUID` (explicitly declared via `@Serial private static final long serialVersionUID = ...L;`) to detect format changes. Every serialized object is prefixed with this UID; on deserialization, the UID is read first to dispatch to the correct serializer version.

**The UID never changes by itself.** Changing what a serializer writes leaves the declared value as it was, so an unchanged UID means the format has not been versioned yet, not that it is unchanged. If the UID is not bumped, the current serializer gets released bytes stamped with the current UID and reads them in the new layout. The result is corrupt values or a Kryo failure at catalog load or WAL replay, and no `StoredVersionNotSupportedException` points at the cause.

**Important — release-only backward compatibility:** We only maintain backward compatibility with the **latest released version** (the latest `release_YYYY-M` branch). If a model changes multiple times during a single development cycle (between releases), do NOT create intermediate backward-compatible serializers — just update the current serializer. Only the release format matters.

**Step-by-step process:**

1. **Determine the latest release branch and version suffix:**

   ```shell
   git branch -r --list 'origin/release_*' --sort=-v:refname | head -1
   ```
   This gives e.g. `origin/release_2026-1` → suffix `_2026_1`, annotation `@Deprecated(since = "2026.1")`.

2. **Compare `serialVersionUID`** of the target class between the release branch and the current branch:

   ```shell
   # Release branch UID:
   git show origin/release_YYYY-M:path/to/SchemaType.java | grep serialVersionUID
   # Current branch UID:
   grep serialVersionUID path/to/SchemaType.java
   ```

3. **Decision tree:**

   - **UIDs identical** → Nothing has versioned this class's format since the release, so this is its **first** format change of the cycle. Released data carries this UID. Full workflow:

     a. **Get the release-version serializer** from the release branch:
        ```shell
        git show origin/release_YYYY-M:path/to/SchemaTypeSerializer.java
        ```
     b. **Save it** as `SchemaTypeSerializer_YYYY_M.java`. This becomes the backward-compatible reader for the release format.
     c. **Annotate** with `@Deprecated(since = "YYYY.M", forRemoval = true)`.
     d. **In the copy**, make `write()` throw `UnsupportedOperationException` and keep `read()` unchanged — it reads the release format.
     e. **Bump** the target class's `serialVersionUID` to a new value.
     f. **Modify the original serializer** to write/read the new field.
     g. **Register** the backward-compatible serializer at the **release UID**, the value read from the release branch in step 2. Do it in **every** Kryo configurer that registers the class. Kryo keeps only the last registration of a class, so when two configurers are composed, a reader present in only one of them is silently dead. For example, `CatalogSchema` is registered in both `SchemaKryoConfigurer` and `CatalogHeaderKryoConfigurer`:

     ```java
     kryo.register(
        SchemaType.class,
        new SerialVersionBasedSerializer<>(
            new SchemaTypeSerializer(), SchemaType.class  // current version
        )
            .addBackwardCompatibleSerializer(EXISTING_HASH_1, new SchemaTypeSerializer_OLD_1())
            .addBackwardCompatibleSerializer(RELEASE_UID, new SchemaTypeSerializer_YYYY_M()),  // NEW
        index++
     );
     ```

     h. **Verify** with the `kryo-bwc-audit` skill (`python3 .claude/skills/kryo-bwc-audit/audit.py`). It fails on a bump without a reader, on a reader missing from one of the configurers, and on a serializer that changed without a bump.

   - **UIDs differ AND a reader for the release UID is registered** (usually `SchemaTypeSerializer_YYYY_M.java`) → An earlier change in this dev cycle already bumped the UID and kept the release format readable. Do **not** bump again; only released data is supported, so the intermediate format needs no reader. Just update the current serializer. No new backward-compat file needed.

   - **UIDs differ AND no reader for the release UID is registered** → The UID was bumped earlier in this cycle without a reader, so released data already fails to load with `StoredVersionNotSupportedException`. Fix that first: create the release-format reader (steps a–d above) and register it at the release UID (step g). Then update the current serializer. Do not bump again.

### 7.3 Update Current Serializer

Add the new field to write/read in the current serializer. Follow existing patterns in the file:

```java
// Simple boolean:
output.writeBoolean(schema.isNewField());
// Read:
final boolean newField = input.readBoolean();

// Enum via Kryo:
kryo.writeObject(output, schema.getNewField());
// Read:
final NewEnum newField = kryo.readObject(input, NewEnum.class);

// Nullable field — boolean flag pattern:
if (value != null) {
	output.writeBoolean(true);
	/* write value */
} else {
	output.writeBoolean(false);
}
// Read:
final T value = input.readBoolean() ? /* read value */ : null;
```

For `ReflectedReferenceSchema` (ReferenceSchema changes only), inherited fields use the boolean-flag pattern — `false` means inherited, `true` means explicitly set followed by the value.

### 7.4 Backward-Compatible Serializer

The backward-compat serializer reads the **release format** (without the new field). It must:

- Read fields in exactly the order the release version wrote them
- NOT read the new field (it doesn't exist in release data)
- Pass a default or `null` to the `_internalBuild()` method for the new field

```java
@Deprecated(since = "YYYY.M", forRemoval = true)
public class SchemaTypeSerializer_YYYY_M extends Serializer<SchemaType> {
	@Override
	public void write(Kryo kryo, Output output, SchemaType schema) {
		throw new UnsupportedOperationException(
			"This serializer is deprecated and should not be used for writing."
		);
	}

	@Override
	public SchemaType read(Kryo kryo, Input input, Class<? extends SchemaType> aClass) {
		// Read release format fields in original order...
		// Do NOT read the new field
		return SchemaType._internalBuild(/* old params, default for new field */);
	}
}
```

### Checklist

- [ ] `EnumNameSerializer` registered for new enum (if applicable)
- [ ] Release branch identified, `serialVersionUID` compared (see decision tree above)
- [ ] If first change since release (UIDs identical): `serialVersionUID` bumped; backward-compat serializer created from release-branch source, annotated `@Deprecated`, write throws
- [ ] If subsequent change (reader for the release UID already registered): UID not bumped again; just update the current serializer — no new backward-compat file
- [ ] Current serializer updated with new field read/write
- [ ] Backward-compatible serializer registered at the release UID in every configurer that registers the class (first change only)
- [ ] `python3 .claude/skills/kryo-bwc-audit/audit.py` passes
- [ ] *(ReferenceSchema only)* Both `ReferenceSchemaSerializer` and `ReflectedReferenceSchemaSerializer` updated

---

## Layer 8: WAL Mutation Serializers

**Module:** `evita_store_server`
**Package:** `io.evitadb.store.wal.schema.*`

### 8.1 Register New Enum (if applicable)

In `WalKryoConfigurer.java` — add at the **end** (before the assertion):

```java
kryo.register(NewEnum.class, new EnumNameSerializer<>(), index++);
```

### 8.2 Serial Version Hash Workflow

Follow the same **decision tree** as Layer 7.2 — compare the mutation class's `serialVersionUID` between the latest release branch and the current branch:

1. **UIDs identical** → First format change of this mutation since the release; released WAL entries carry this UID. Full workflow:
   a. Get the release-version serializer from the release branch
   b. Save as `MutationSerializer_YYYY_M.java`, annotate `@Deprecated(since = "YYYY.M", forRemoval = true)`, make write throw `UnsupportedOperationException`
   c. Bump the mutation class's `serialVersionUID`
   d. Modify original to write/read new field
   e. Register the backward-compatible serializer at the release UID in `WalKryoConfigurer` and in every other configurer that registers the mutation
   f. Verify with `python3 .claude/skills/kryo-bwc-audit/audit.py`
2. **UIDs differ AND a reader for the release UID is registered** (usually `MutationSerializer_YYYY_M.java`) → Backward compat for the release format is already handled. Do not bump again; just update the current serializer.
3. **UIDs differ AND no reader for the release UID is registered** → The UID was bumped earlier in this cycle without a reader, so released WAL already fails to replay. Add the reader (steps a, b and e), then update the current serializer. Do not bump again.

### 8.3 Update Current Mutation Serializers

Use the boolean-flag + conditional pattern for nullable fields:

```java
// Write:
if (mutation.getNewFieldInScopes() != null) {
	output.writeBoolean(true);
	/* write the field data */
} else {
	output.writeBoolean(false);
}

// Read:
final ScopedNewField[] newFieldInScopes =
	input.readBoolean() ? /* read the field data */ : null;
```

For simple non-nullable fields (e.g., boolean), just write/read directly without the flag.

Use existing helper methods from `MutationSerializationFunctions` interface (e.g., `writeScopeArray`, `readScopeArray`, `writeScopedReferenceIndexTypeArray`) as reference. Add new helpers to the interface if needed by multiple serializers.

### 8.4 Backward-Compatible Mutation Serializers

The backward-compatible serializer reads the old format without the new field and passes `null` or a default to the mutation constructor. Each affected mutation needs its own backward-compatible serializer.

### Checklist

- [ ] `EnumNameSerializer` registered for new enum in `WalKryoConfigurer` (if applicable)
- [ ] Release branch identified, mutation class `serialVersionUID` compared (see decision tree above)
- [ ] If first change since release (UIDs identical): mutation `serialVersionUID` bumped; backward-compat serializer(s) created from release-branch source and deprecated
- [ ] If subsequent change (reader for the release UID already registered): UID not bumped again; just update the current serializer — no new backward-compat file
- [ ] Current mutation serializers updated with new field
- [ ] `SerialVersionBasedSerializer` chain updated at the release UID in `WalKryoConfigurer` (and every other configurer registering the mutation) for each mutation (first change only)
- [ ] `python3 .claude/skills/kryo-bwc-audit/audit.py` passes

---
