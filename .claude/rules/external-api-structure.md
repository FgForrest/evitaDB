---
paths:
  - "evita_external_api/evita_external_api_graphql/**/*.java"
  - "evita_external_api/evita_external_api_rest/**/*.java"
---

# External API Structure (GraphQL and REST)

The GraphQL and REST APIs are read through their descriptors and resolvers more often than through their schema
builders, so every field and endpoint has to be findable by name in the same places. A feature that groups its
resolvers or arguments differently from the rest of the API costs every later reader a second mental model - and it
gets copied. These rules hold for new code; existing exceptions are named below and are not to be imitated.

## GraphQL

- **One data fetcher class per field** - query, mutation, subscription and computed field alike, in the package
  matching its kind (`resolver/dataFetcher`, `resolver/mutatingDataFetcher`, `resolver/subscribingDataFetcher`).
  Never a class holding several resolvers as methods, never a generic fetcher that wraps a `Function`/lambda, and
  never a lambda passed straight to `BuiltFieldDescriptor` or `registerDataFetcher`.
- **Shared logic goes to an abstract ancestor** in the same package, not to a sibling or a static helper of one of
  the fetchers. Examples: `EngineOperationMutatingDataFetcher`, `TaskCreatingMutatingDataFetcher` (registers the
  cancellation of a task whose response is not delivered), `ManagementPageDataFetcher` (resolves the page).
- **Stateless fetchers are singletons** (`getInstance()`), fetchers of a plain getter are
  `PropertyDataFetcher.fetching(...)` - see §5 of the `new-external-api-object` skill.
- **Every field with a fixed name and every argument comes from a descriptor.** Never build such a
  `GraphQLFieldDefinition` or argument by hand in a schema builder. Fields whose name is derived from the schema (one
  per attribute, reference, ...) are the only fields built by hand. A field only GraphQL exposes on an object shared
  with the other APIs goes to a GraphQL extension of the shared descriptor:
  `GraphQL<Name>Descriptor extends <Name>Descriptor` (`GraphQLEntityDescriptor`, `GraphQLExtraResultsDescriptor`,
  `GraphQLFileForFetchDescriptor`).
- **One header descriptor per field**, named after it. The system API adds the kind of the operation:
  `<Field>QueryHeaderDescriptor`, `<Field>MutationHeaderDescriptor`, `<Field>SubscriptionHeaderDescriptor`; the
  catalog API names them `<Field>HeaderDescriptor` (`GetEntityHeaderDescriptor`) - follow the API you are in.
  Arguments shared by several fields live in an ancestor interface the per-field descriptors extend
  (`PageHeaderDescriptor`, `TaskIdHeaderDescriptor`, `CatalogVersionHeaderDescriptor`). Never one descriptor
  collecting the arguments of a whole feature area.
- Existing exceptions in the system API, older than this rule: `CatalogNameMutationHeaderDescriptor` is read by the
  fetchers of all the single-catalog engine mutations, and `EngineOperationArguments` is a static helper next to
  their ancestor. Do not add to them.

## REST

- **One handler class per endpoint**; shared logic in an abstract ancestor (`ManagementHandler`,
  `ManagementPageHandler`), never a static helper of a sibling handler. A handler that cannot extend the ancestor
  because it has a different base - `DownloadFileHandler` streams binary data and so extends `RestEndpointHandler`,
  not the JSON `ManagementHandler` - may call the ancestor's static helpers.
- **One header descriptor per endpoint** for its path and query parameters: `<Endpoint>EndpointHeaderDescriptor`
  (`ListTasksEndpointHeaderDescriptor`, `GetFileEndpointHeaderDescriptor`). Shared parameters live in an ancestor
  interface (`PageEndpointHeaderDescriptor`, `TaskIdEndpointHeaderDescriptor`). Request bodies keep their
  `<Name>RequestDescriptor`.
- Existing exception: `CatalogsHeaderDescriptor` (the `{name}` path parameter of the catalog endpoints of the system
  API) predates this rule and is shared by those endpoints. Reuse it for the catalog path parameter; do not create
  another descriptor of that kind.

## Checking

Run over the files your branch added or changed, not the whole module - schema-derived fields and the transformers
legitimately build `GraphQLFieldDefinition`s by hand:

```shell
CHANGED=$( { git diff --name-only --diff-filter=AM "$(git merge-base HEAD dev)" -- 'evita_external_api/**/*.java';
  git ls-files --others --exclude-standard -- 'evita_external_api/**/*.java'; } | sort -u)
if [ -n "$CHANGED" ]; then
  # lambdas or method references used as GraphQL fetchers (also across lines), and fields built by hand
  rg -nU -e 'BuiltFieldDescriptor\([^;]*?(->|::)' -e 'registerDataFetcher\([^;]*?(->|::)' \
    -e 'newFieldDefinition\(\)' $CHANGED | rg -v 'PropertyDataFetcher\.fetching'
  # which resolvers read each added or changed header descriptor
  for d in $(printf '%s\n' $CHANGED | rg 'HeaderDescriptor\.java$' | xargs -r -n1 basename | sed 's/\.java$//'); do
    echo "$d: $(rg -l "\b$d\.[A-Z_]+" evita_external_api --glob '**/resolver/**' | wc -l) resolver(s)"
  done
fi
```

Every hit of the first command needs a reason (a schema-derived field). In the second, a per-request descriptor is read
by the resolver of its own field (two for a field with a blocking and a `...WithProgress` variant, as the engine
mutations of the system API have); resolvers of unrelated fields reading it mean a shared bag, or an ancestor that
should be extended instead.
