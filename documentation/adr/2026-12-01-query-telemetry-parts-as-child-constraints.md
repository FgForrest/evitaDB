---
title: Ask for the parts of a query profile with child constraints of queryTelemetry, not with an enumerated level
date: 2026-12-01
updated: 2026-12-17 12:10
status: accepted
kind: feature
issues: [2135]
prs: [2136, 2157]
areas: [evita_query/api/query/require, evita_query/api/query/descriptor, evita_store/evita_store_server/store/query, evita_external_api/evita_external_api_core, evita_external_api/evita_external_api_rest, evita_external_api/evita_external_api_grpc, evita_external_api/evita_external_api_graphql]
supersedes: [2026-08-04-query-telemetry-actionable-profile]
superseded-by: []
relates: [
  2026-12-14-versioned-traffic-recording-format,
  2026-08-24-fulltext-search-lucene-vs-inhouse,
]
---

# Ask for the parts of a query profile with child constraints of queryTelemetry, not with an enumerated level

`queryTelemetry` asks for its optional parts with child constraints instead of a level argument. A bare
`queryTelemetry()` still means phase timings and root metrics. `queryTelemetry(plan())` adds the formula plan, which
`queryTelemetry(PLAN)` used to ask for. The `QueryTelemetryContent` enum (`TIMINGS`, `PLAN`) was removed from every
surface before its first release: the Java API, EvitaQL, Kryo, gRPC, REST and GraphQL. GraphQL then moved from
deriving the parts from the selection set to a `requirements` argument typed from the same constraint domain, so
every API asks for a part the same way. The change landed before 2026.3 shipped, because the released 2026.2 constraint took no
argument, so only the unreleased level had to go.

## Why

More parts of the profile are coming, and some take parameters. The fulltext work needs debugging output such as
the expanded query terms, capped at a client-chosen count (`textMatching(expandedTerms(20))`). An enum level cannot
carry a parameter. A single-valued level also cannot combine parts: "the plan *and* the term expansion" is not a
level. Changing the shape after 2026.3 would break every client that wrote `queryTelemetry(PLAN)` or
`"queryTelemetry": "PLAN"`, so the shape had to change before the release.

### Previous state

`QueryTelemetry` was a leaf constraint with one argument, `QueryTelemetryContent`, following the
`ConstraintWithDefaults` pattern. `TIMINGS` was the default and was left out of the string form. That level reached
every surface:

- the EvitaQL grammar rule was `(emptyArgs | args = valueArgs)`;
- Kryo registered the enum at the tail of the enum block;
- gRPC added `GrpcQueryTelemetryContent` and the `GrpcQueryParam` oneof arm 29, because the Java driver sends
  `queryTelemetry(PLAN)` as `queryTelemetry(?)` plus a parameter;
- REST published the bare enum value (`"queryTelemetry": "PLAN"`), which replaced the released `true`.

The record this one supersedes chose a single-valued level, because a set of levels (`TIMINGS, PLAN`) would contradict
itself. That reasoning held while the plan was the only optional part.

## Options considered

### Option A — child constraints of a container (chosen)

`QueryTelemetry` becomes a require container. Its children are typed by the marker interface
`QueryTelemetryRequireConstraint`, may come in any order, and each may appear at most once. This is the shape
`entityFetch` has. The only child today is `plan()` (`QueryTelemetryPlan`).

- **Pros:** a part is a constraint, so it can take parameters and nest its own children. Parts combine freely. Every
  surface already handles constraint containers, so the plan now travels inside the EvitaQL text and needs no gRPC
  parameter arm. A new part needs one more class and no change to the container.
- **Cons:** the REST shape is an object rather than a scalar, so the released `true` needed an explicit way to stay
  valid (see below). The parts also need a constraint domain of their own.

### Option B — keep an enum, as a set of flags

`queryTelemetry(PLAN, TEXT_MATCHING)`, which is the shape `StatisticsType` uses.

- **Pros:** the smallest change from the level, and parts combine.
- **Cons:** a flag still cannot take a parameter.
- **Rejected because:** the first part planned after the plan needs a parameter, the expanded-term count. Each new
  part would then need another argument on `queryTelemetry` itself, which grows the signature without bound and
  ties every part to one constructor. This option would only win if no part ever took a parameter.

### Option C — ship the enum in 2026.3 and change the shape later

- **Pros:** no work before the release.
- **Rejected because:** it would break every released client of `queryTelemetry(PLAN)` and `"queryTelemetry":
  "PLAN"` in the following release. It would also need a deprecation shim and a backward-compatible Kryo reader for
  the enum form. Changing an unreleased shape costs nothing.

## Decision

**Chosen: Option A.** It is the only option that lets a part carry parameters, and the shape cost nothing to change
before 2026.3. Option B would win only if no part ever needed a parameter, and the fulltext debugging part already
does.

### Forks inside the decision

| Decision | Why | Rejected alternative, and why it lost |
|---|---|---|
| The parts live in a new `ConstraintDomain.QUERY_TELEMETRY` | The external API schema builders offer every `GENERIC` require constraint directly in the top-level `require` container. A `GENERIC` `plan` would be offered there, where it means nothing. | `GENERIC`, the smallest change, would leak `plan` into the top-level `require` schema. `SEGMENT`, the domain `page`'s `spacing` reuses, would hide `plan` correctly but means result segmentation, so it would mislead every reader of the descriptor. Revisit only if domains stop gating which constraints the schemas offer. |
| A part asked for twice (two children with one name) is refused (`EvitaInvalidUsageException`), in Java and in EvitaQL | The REST object and the GraphQL `requirements` input object are keyed by the part's name, so neither can express a repeat. A part with parameters (`expandedTerms(20)` next to `expandedTerms(30)`) would leave it undecided which occurrence wins. | Folding identical repeats the way `entityFetch` does. That is harmless for a part without parameters, but the rule would change meaning as soon as one part takes one, so the strict rule comes first. |
| No `timings()` child | Timings come with every profile; they are what a bare `queryTelemetry()` asks for. | An explicit `timings()` child. It can be added later as a no-op without breaking anyone, if being explicit turns out to matter. |
| REST: an object, or the boolean form `true`/`false` | `"queryTelemetry": true` is the released form and must keep resolving. The request deserializer follows the OpenAPI schema, so the schema has to offer the boolean. `false` meant "no telemetry" for the released constraint, so it still leaves the constraint out instead of turning into "telemetry, no parts". | An object only, which would make every released REST client's `true` an HTTP 400. A boolean form for every container, which would change the schema of `entityFetch` and many others for no gain. The rule is keyed on the container's child parameter being `@Nullable` (`ConstraintProcessingUtils#isContainerWithOptionalChildren`), and today that holds for `queryTelemetry` alone. |
| GraphQL: one `requirements` argument on the `queryTelemetry` field, typed by the constraint schema builder from the `QUERY_TELEMETRY` domain (`queryTelemetry(requirements: { plan: true })`). The name is the name of the constraint's child parameter (`QueryTelemetry(QueryTelemetryRequireConstraint... requirements)`, `getRequirements()`), so a GraphQL client sees the word the Java API uses | It is the `stopAt` / `filterBy` / `orderBy` pattern: one argument typed by `build(locator, QueryTelemetry.class)` and resolved by the generic `RequireConstraintResolver` - the path REST takes - so a new part, including one with parameters, needs no GraphQL code. | A separate field argument per part (`queryTelemetry(plan: true)`): `buildContainer` returns a type reference, so the built input object would have to be taken back out of the shared context and unpacked, and the part names would share one namespace with any future plain argument of the field. No other field works this way. The name `require` was rejected as well, because it reads like a second top-level `require`. The name `parts`, which the documentation prose uses for the children, was rejected because it is a second word for what the Java API calls `requirements`. |
| GraphQL: the plan is requested through the argument only; selecting `plan` without it returns `null` | Every other API asks for a part with the constraint, and a selection set cannot carry a part's parameters. The selection-driven opt-in was never released (`QueryTelemetryNodeDescriptor` is not in `v2026.2.22`), so dropping it breaks no client. | Keeping the selection set as a second way to ask for the plan. It would leave GraphQL with two sources of truth that can disagree, and it cannot be extended to parametrized parts, so it would only work for the one part that exists today. |
| GraphQL: several occurrences of the field (aliases, fragments) must ask for the same parts, otherwise `GraphQLInvalidResponseUsageException` | A query carries one `queryTelemetry` constraint and computes one profile. This is the rule the other parametrized extra results already apply (`PriceHistogramResolver`). Occurrences with identical arguments are accepted. | Merging the parts of all occurrences. Harmless while parts are flags, but a parametrized part (`expandedTerms(20)` next to `expandedTerms(30)`) has no sensible merge, so the rule would change meaning with the first such part. REST cannot express this case at all, because it has a single `require` object. |
| Kryo keeps `QueryTelemetry` at its registration id; `plan` is appended at the tail | Removing the enum's registration shifts no other id, because it was the last entry of its block. Appending `plan` keeps every other id stable. | Moving `QueryTelemetry` to a new id, which could restore reading of 2026.2 recordings (see follow-ups). Not done here: it would turn a deliberate, documented format break into a compatibility mechanism, and that decision belongs with the planned general compatibility mechanism for query constraints. |

## Key technical details

- `QueryTelemetry#isApplicable()` returns `true`. A container without children is normally dropped by
  `normalizeQuery()`, and a bare `queryTelemetry()` must survive it.
- `QueryTelemetry#isPlanRequested()` is still the single guard that `EvitaRequest#isQueryTelemetryPlanRequested()`
  reads. The engine did not change.
- A new part needs:
  - a class implementing `QueryTelemetryRequireConstraint` with `supportedIn = QUERY_TELEMETRY`;
  - its registration in `ConstraintRegistry`;
  - a factory in `QueryConstraints`;
  - a grammar rule and a visitor method;
  - a Kryo serializer registered at the tail of `QuerySerializationKryoConfigurer`.

  The container, its serializer, the domain locator (`QueryTelemetryDataLocator`), the REST/OpenAPI wiring and the
  GraphQL `requirements` argument (`FullResponseObjectBuilder#buildQueryTelemetryField`, `QueryTelemetryResolver`)
  stay as they are.
- The REST boolean form has three parts that must agree:
  - `OpenApiConstraintSchemaBuilder#buildConstraintValue` publishes `anyOf: [container, boolean]` (`OpenApiAnyOf`);
  - `DataDeserializer` follows a `$ref` inside `anyOf`, and lets a boolean alternative take a JSON boolean only. Its
    value conversion would read any other scalar as `false`, so the pre-release `"queryTelemetry": "PLAN"` would
    silently lose the telemetry instead of being refused with HTTP 400;
  - `ConstraintResolver` turns `false` into no constraint, and `true` into a container without children through the
    pre-existing `Boolean` branch of array children.

  The test-support `ConstraintToJsonConverter` writes `true` for such a container without children, so the generated
  documentation examples show the released form.
- gRPC field 29 of `GrpcQueryParam` and the name `queryTelemetryContent` are `reserved`. A pre-release client that
  sends it gets `QUERYPARAM_NOT_SET` and is refused. It is not silently read as something else.

## Verification

The classes that pin the decision:

- `QueryTelemetryTest`, `QueryTelemetryPlanTest`: construction, null/empty child arrays, refusal of repeats and of
  foreign children, survival of `normalizeQuery()`, string form `queryTelemetry(plan())`.
- `EvitaQLRequireConstraintVisitorTest`: `queryTelemetry(plan())` parses in safe mode, the string form round-trips,
  `queryTelemetry(PLAN)` and repeats are syntax errors.
- `QuerySerializationTest`: round trips, the plan surviving a replay, and two constraints written back to back.
- `QueryConverterTest`: the plan travels in the query text; a payload in reserved field 29 is refused.
- `RequireConstraintResolverTest` (REST), `RequireConstraintToJsonConverterTest`, `DataLocatorResolverTest`: the
  boolean and object forms, `false` leaving the constraint out, and the query-telemetry domain locator.
- `CatalogGraphQLQueryEntityQueryFunctionalTest`: `requirements: { plan: true }` returns the plan; no argument, `{}` and
  `{ plan: false }` return `null` on every step even with `plan` selected; aliased fields with identical arguments are
  accepted and with different arguments refused.
- `CatalogRestQueryEntityQueryFunctionalTest`: `true`, `{}`, `{"plan": true}` and `false` over HTTP, HTTP 400 for
  `"PLAN"`, `"TIMINGS"`, `"true"` and `1`, and the served OpenAPI document offering `anyOf` with the container and
  `boolean`.

## Consequences & open follow-ups

- **evitaLab** injects `queryTelemetry(PLAN)` into EvitaQL and `"queryTelemetry": "PLAN"` into REST, both of which
  are now refused. It has to inject `queryTelemetry(plan())` and `"queryTelemetry": {"plan": true}`. If its
  GraphQL console relies on selecting `plan` to get the plan, it has to send
  `queryTelemetry(requirements: { plan: true })` too. The lab bundled
  in `evita_external_api_lab` keeps the old injection until a lab release that carries the change is bundled.
- **Traffic recordings with the bare 2026.2 `queryTelemetry()` stay unreadable**, as the superseded record documents.
  The container now writes a child count, and a 2026.2 recording carries zero bytes for the constraint. A cheap
  repair exists but is not implemented:
  1. register `QueryTelemetry` under a new id at the tail;
  2. bind its old id to a marker class whose serializer reads zero bytes and returns `queryTelemetry()`.

  Released recordings would then read correctly. Only recordings written by unreleased 2026.3 builds would be lost.
  The repair is moot since `2026-12-14-versioned-traffic-recording-format`, which refuses every recording written
  by 2026.3 or older and stamps each constraint with its `serialVersionUID` from then on.
- **The domain hides `plan` only from the schemas, not from the resolvers.** The REST resolver does not check a key
  against its domain, so a stray `"plan": true` at the top of `require` resolves to a `plan()` that nothing reads,
  just as `require(plan())` parses in EvitaQL. Other child-only constraints behave the same way.
- **A malformed object form gets a vaguer REST error.** When neither alternative of the `anyOf` matches, the
  deserializer reports that no alternative matched instead of naming the bad property inside the object.
- **The C# driver** lives in another repository and still needs the child constraint.
- **The documentation examples run ahead of the demo server.** The `queryTelemetryPlan` example and all `*Result*`
  samples were generated against a local server built from this change, the same way earlier pre-release telemetry
  examples were committed. The demo-server run of `telemetry.md` cannot pass until 2026.3 is deployed there. The
  `*Result*` naming keeps the documentation test from comparing the samples, because the timings differ on every call.
- **The superseded record is marked superseded as a whole**, because the index has no "superseded in part" status.
  Only its level row, its REST require-shape item and its serializer notes were reversed. Its other decisions still
  stand: the profile metrics, the plan renderer that never computes, and the flattened GraphQL profile.

## Related work

- The fulltext decision records the text-matching, ranking and entity telemetry users of this API.
  [Fulltext search in evitaDB](2026-08-24-fulltext-search-lucene-vs-inhouse/README.md)
- [`2026-08-04-query-telemetry-actionable-profile`](2026-08-04-query-telemetry-actionable-profile.md) — introduced
  the formula plan and the level this record replaces; everything else in it still stands.

## Timeline

- **2026-12-01** — decided before the 2026.3 release; implemented on branch `2135-query-telemetry-child-constraints`.
- **2026-12-02** — GraphQL moved onto the `requirements` argument, and the user documentation gained GraphQL syntax
  and a plan example in every language; implemented on branch `2135-query-telemetry-graphql-parts`.
