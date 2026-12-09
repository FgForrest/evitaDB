---
name: new-external-api-object
description: "Use when adding a new response object (DTO surface) to evitaDB's external APIs — GraphQL, REST, and gRPC. Covers descriptors and their inheritance, interfaces and field-override rules, per-parameter object caches, GraphQL data fetchers, and gRPC proto/converter patterns with backward-compat rules. Use this whenever introducing a new object type, a suffix variant, or a polymorphic interface that must be exposed via at least two of the three APIs."
---

# Adding a new external API object

evitaDB projects every response object through three external APIs — GraphQL, REST (OpenAPI), gRPC. All three share a single API-independent model in `evita_external_api_core` called **descriptors**, then each API module translates those descriptors into its own runtime types.

Use this skill when:
- Introducing a brand-new response object that is not yet exposed.
- Adding a new suffix variant of an existing object (e.g. `withHistograms` alongside the regular form).
- Refactoring an existing concrete object into an **interface + implementations** polymorphic shape.

## Module map

```
evita_external_api_core/          descriptors (API-independent)
└─ .../dataApi/model/**/          PropertyDescriptor + ObjectDescriptor interfaces

evita_external_api_graphql/       GraphQL schema + data fetchers
├─ .../api/*/builder/             building contexts (parametrized-object caches live here)
├─ .../api/**/builder/**/         *Builder classes — each owns a slice of the schema
└─ .../api/**/resolver/dataFetcher/** data fetchers per object

evita_external_api_rest/          REST / OpenAPI
├─ .../api/*/builder/             building contexts
├─ .../api/**/builder/**/         *Builder classes
└─ .../api/**/resolver/serializer/ JSON serializers (Jackson is not used directly for DTOs that carry Optional)

evita_external_api_grpc/shared/   proto + generated classes + client converters
├─ .../META-INF/io/evitadb/externalApi/grpc/*.proto  proto sources
├─ .../generated/                                    auto-regenerated
└─ .../requestResponse/                              ResponseConverter, EntityConverter, EvitaEnumConverter

evita_external_api_grpc/server/   gRPC server-side builders
└─ .../builders/**/                                  Grpc*Builder per outer DTO
```

The specific builder classes that register schema types differ between responses (full-response builders, entity builders, reference builders, extra-result builders, mutation builders, etc.). Treat them as **one slice per concern**: each owns its building context reference, the relevant transformers, and the methods that call `registerType` / `registerFieldToObject` for the objects it produces. When adding a new object, either extend the existing slice that owns the parent type or create a new dedicated builder next to it — don't conflate slices that touch different parent types.

---

## Implementation references

- [Descriptors, inheritance, overrides and caches](references/descriptors.md)
- [GraphQL data fetchers and REST serialization](references/graphql-and-rest.md)
- [gRPC proto, builders and converters](references/grpc.md)

## 8. Local install ordering when running tests

The test module (`evita_test/evita_functional_tests`) resolves sibling modules through the **local Maven repo** rather than the reactor. After any change to `evita_api` / `evita_query` / `evita_external_api_*` / `evita_test_support`, run:

```
mvn install -pl <changed-module> -am -DskipTests -Dmaven.test.skip=true
```

before running surefire, otherwise the test JVM loads a stale snapshot jar and you will see `NoSuchMethodError`/`invalid schema` noise that has nothing to do with your change.

To run a specific test without the full lifecycle:

```
mvn surefire:test -pl evita_test/evita_functional_tests \
    -Dtest=YourTest -DSKIP_TESTS=false \
    -Dsurefire.failIfNoSpecifiedTests=false \
    -DsurefireArgLine=""
```

The empty `-DsurefireArgLine=""` overrides the `${surefireArgLine}` placeholder that Jacoco's `prepare-agent` normally populates; without it the surefire fork crashes with `ClassNotFoundException: ${surefireArgLine}`.

---

## 9. Troubleshooting checklist (symptom → file to touch)

| Symptom | Root cause | Fix in |
|---|---|---|
| `invalid schema: object type 'X' field 'y' defines an additional non-optional argument` | Interface's `y` has no args but implementation's `y` does | Extract field into helper, use it in both interface and implementation (§3.2) |
| `"NAME" is already defined in "io.evitadb.externalApi.grpc.generated"` | Enum value clash in a proto file | Prefix the new value (`STATISTICS_NONE` not `NONE`) (§7.3) |
| HTTP 500 with `Java 8 optional type ... not supported by default` | REST path uses `valueToTree` on a DTO exposing `Optional<...>` getters | Explicit field-by-field serializer (§6.1) |
| `NoSuchMethodError` on a method you just added | Stale snapshot jar in `~/.m2/repository` | `mvn install -pl <module> -am -DskipTests` before running tests (§8) |
| Constraint roundtrip prints `someClassName` instead of the EvitaQL keyword | Constructor skipped passing `CONSTRAINT_NAME` to `super(...)` so `BaseConstraint.getName()` falls back to class-derived name | Ensure every public constructor forwards `CONSTRAINT_NAME` (or overrides `getName()`) |
| GraphQL `__typename` changed for an existing concrete type | A concrete type was promoted into an interface (name taken by interface) | Acceptable if field-selection stays compatible; document in release notes |
| OpenAPI loses field-level inheritance (`allOf` missing) | Concrete descriptor built with `from(base)` instead of `implementing(base)` | Switch to `implementing(...)` when polymorphism is needed (§1.3) |
