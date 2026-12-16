---
title: Telemetry
date: '7.12.2023'
perex: |
  When you operate a complex database system, you often need to know what is happening under the hood of the database engine,
  so you can optimize your queries and so on. Telemetry is a toolset that helps you to understand how your actions
  are planned and executed.
author: 'Bc. Lukáš Hornych'
proofreading: 'done'
preferredLang: 'evitaql'
---

## Query telemetry

<LS to="e,j,r,c">

```evitaql-syntax
queryTelemetry(
    requireConstraint:plan?
)
```

<dl>
	<dt>requireConstraint:plan?</dt>
	<dd>
		Optional additional parts of the profile, in any order and each at most once. Without any of them, the
		profile carries the phase timings and the root metrics — that is what a bare `queryTelemetry()` asks for.
		`plan()` additionally returns the formula plan the query engine built — see
		<LS to="j,e,r">[the formula plan](#the-formula-plan)</LS><LS to="c">the formula plan</LS> below. The parts
		are constraints of their own so that later parts can carry parameters and parts can be combined.
		<LS to="e,j,r">The `textMatching` part adds the [text-matching record](#text-matching).</LS>
		<LS to="e,j">`textRanking()` adds the [ranking record](#text-ranking).</LS>
		<LS to="e,j">`explainMissingPrimaryKeys(...)` adds the [explained-entities record](#explaining-a-missing-entity).</LS>
		<LS to="r">`"textRanking": true` adds the [ranking record](#text-ranking).</LS>
		<LS to="r">`"explainMissingPrimaryKeys": [5, -2, 0]` adds the
		[explained-entities record](#explaining-a-missing-entity).</LS>
	</dd>
</dl>

</LS>
<LS to="g">

The telemetry is requested by selecting the `queryTelemetry` field in the extra results of a query. The field takes
an optional argument:

<dl>
	<dt>requirements</dt>
	<dd>
		Optional additional parts of the profile, as an object keyed by the name of the part. Without the argument —
		or with an empty object — the profile carries the phase timings and the root metrics.
		`requirements: { plan: true }` additionally returns the formula plan the query engine built — see the formula
		plan below. `requirements: { textMatching: {} }` asks for the text-matching record with the default listing
		limit. `requirements: { textMatching: { expandedTerms: 5 } }` lists up to five expanded terms per word and
		execution group. See Text matching below. `requirements: { textRanking: true }` asks for the ranking
		record described in Text ranking below. `requirements: { explainMissingPrimaryKeys: [5, -2, 0] }`
		asks what happened to those keys. See Explaining a missing entity below.
	</dd>
</dl>

The `requirements` argument decides what the engine computes. Selecting the `plan` field without asking for it
in `requirements` returns `null` on every step. A query computes a single profile, so all occurrences of
`queryTelemetry` must ask for the same parts with the same options.

</LS>

The <LS to="j,e,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/QueryTelemetry.java</SourceClass> requirement</LS>
<LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/QueryTelemetry.cs</SourceClass> requirement</LS>
<LS to="g">`queryTelemetry` extra result field</LS>
requests the computed query telemetry for the current query. The telemetry contains detailed information about the query
processing time and its decomposition to single operations.

The query telemetry object represents a single executed operation with possibly nested other operations and consists of
the following data:

<dl>
	<dt>operation</dt>
	<dd>
		Phase of the query execution.
		Possible values can be found in the <LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/extraResult/QueryTelemetry.java</SourceClass> class</LS><LS to="c"><SourceClass>EvitaDB.Client/Models/ExtraResults/QueryTelemetry.cs</SourceClass> class</LS>.
	</dd>
	<dt>start</dt>
	<dd>
		When this step began, in nanoseconds. This is <strong>not</strong> a wall-clock timestamp and must never be
		rendered as a date.
		In embedded Java, it is a raw monotonic counter reading meaningful relative to another reading from the
		same JVM. Through REST, GraphQL, or gRPC, it is the number of nanoseconds elapsed since the root step began,
		so the root's offset is zero.
	</dd>
	<dt>startedAt</dt>
	<dd>
		The wall-clock instant at which the query began. Carried by the <strong>root</strong> step only — it is what
		anchors the whole tree in time, so a profile can be correlated with logs, traces or another query.
		<LS to="j,e,c,g">Every other node reports <code>null</code>.</LS>
		<LS to="r">REST omits this field on every other node.</LS>
		To find a child's wall-clock position, add its nanosecond offset to the root's <code>startedAt</code>.
		In embedded Java, the offset is <code>child.start - root.start</code>. In REST, GraphQL, and gRPC,
		the child's <code>start</code> is already the offset.
		<LS to="r">Parse the child's <code>start</code> string as a 64-bit integer before adding it.</LS>
	</dd>
	<LS to="j,e,c,r">
	<dt>steps</dt>
	<dd>
		Internal steps of this telemetry step (operation decomposition). Same structure as the parent telemetry object.
	</dd>
	</LS>
	<LS to="g">
	<dt>level</dt>
	<dd>
		Depth of this step in the profile, the root always being <code>1</code>. GraphQL returns the profile as a
		<strong>flat list</strong> rather than a nested tree — see the note below — and this is the property that
		carries the structure. The steps arrive in pre-order, so the parent of any step is the closest preceding
		step with a lower <code>level</code>.
	</dd>
	<dt>stepsCount</dt>
	<dd>
		Number of direct sub-steps this step decomposed into, so a leaf is recognizable without looking ahead in
		the list. Legitimately <code>0</code> on the root as well, for a query whose planning short-circuited.
	</dd>
	</LS>
	<dt>arguments</dt>
	<dd>
		Arguments of the processing phase — for example, which index was selected and at what estimated cost.
	</dd>
	<dt>spentTime</dt>
	<dd>
		Duration in nanoseconds, covering this step and everything nested below it.
	</dd>
	<LS to="g,r">
	<dt>selfTime</dt>
	<dd>
		Duration in nanoseconds this step spent on its own work. The engine subtracts the time accounted for by
		its direct children from its <code>spentTime</code>. A parent's <code>spentTime</code> can differ from the
		sum of its children's durations.
	</dd>
	<dt>formattedSpentTime, formattedSelfTime</dt>
	<dd>
		The same two durations rendered in a human-readable form (e.g. <code>16.6 ms</code>), so a client does not
		have to format them itself.
	</dd>
	</LS>
	<LS to="j,e,g,r">
	<dt>plan</dt>
	<dd>
		Structure of the formula the engine built for this phase — see
		<LS to="j,e,r">[the formula plan](#the-formula-plan)</LS><LS to="g">the formula plan</LS> below. Present
		only when the query asked for it, and then only on the phases that own a formula.
	</dd>
	<dt>metrics</dt>
	<dd>
		Typed numeric measurements the engine computed while answering the query. Where the durations above say
		<em>where</em> the time went, these say <em>why</em> — see the table below. Recorded on the <strong>root</strong>
		step only. <LS to="g">Other nodes report <code>null</code>.</LS>
		<LS to="r">REST omits this field on other nodes.</LS>
	</dd>
	</LS>
	<LS to="j,e,g,r">
	<dt>textMatching</dt>
	<dd>
		The <LS to="j,e,r">[text-matching record](#text-matching)</LS><LS to="g">text-matching record</LS>,
		present only on the root step when requested.
		<LS to="g">The root step has `level` 1. The field returns `null` on every other step and when the query
		did not request the record.</LS>
		<LS to="r">Other steps omit this property. The root omits it when the query did not request the
		record.</LS>
	</dd>
	</LS>
	<LS to="r,g">
	<dt>textRanking</dt>
	<dd>
		The <LS to="r">[ranking record](#text-ranking)</LS><LS to="g">ranking record</LS> appears on the
		<code>EXECUTION_SORT_AND_SLICE</code> step when it carries the requested record.
		<LS to="g">A selected field returns <code>null</code> on every step that has no record.</LS>
		<LS to="r">REST omits the property on every step that has no record.</LS>
	</dd>
	</LS>
	<LS to="r,g">
	<dt>explainedEntities</dt>
	<dd>
		The <LS to="r">[explained-entities record](#explaining-a-missing-entity)</LS><LS to="g">explained-entities record</LS>
		appears on the root step when the request names primary keys.
		<LS to="g">The root step has `level` 1. A selected field returns `null` on all other steps and when the
		request names no keys.</LS>
		<LS to="r">REST omits the property on all other steps and when the request names no keys.</LS>
	</dd>
	</LS>
</dl>

<LS to="j,e,g,r">

The metrics themselves:

| Metric | Meaning |
|---|---|
| `estimatedCardinality` | How many records the planner **expected** the filter to match |
| `actualCardinality` | How many records the filter **really** matched, before paging |
| `estimatedCost` | Cost the planner estimated for the formula it chose |
| `actualCost` | Cost that formula really incurred once it ran |
| `recordsReturned` | How many records were handed back, i.e. the size of the requested page |
| `ioFetchCount` | How many times the storage was read while assembling the response |
| `ioFetchedSizeBytes` | How many bytes were read from the storage |
| `prefetched` | Whether the planner filtered over prefetched entity bodies instead of consulting indexes — read this before interpreting a plan, see below |

The pair worth looking at first is `estimatedCardinality` against `actualCardinality`. An estimate that is off by
orders of magnitude is *why* the engine chose the index it chose, and it is the usual explanation for a plan that
looks wrong — no amount of timing data reveals it. `estimatedCost` and `actualCost` are the same comparison on the
planner's own unitless scale: comparable between plans of the same query, meaningless in absolute terms.

<Note type="warning">

Every metric is **optional, and a missing one is not a zero**. A metric is recorded where the engine happens to
compute the number, so its absence means "not measured for this phase" — which is deliberately different from a
measured zero. A query answered entirely from indexes can have a measured zero `ioFetchCount` because it
performed no storage reads. Defaulting an unmeasured count to zero reports a measurement the engine never made.

</Note>

</LS>

<LS to="g">

<Note type="info">

**GraphQL returns the profile flattened.** The other APIs nest each step's sub-steps inside it; GraphQL returns a
single list of steps in pre-order, each carrying its `level`. The reason is that in GraphQL the *client* decides how
deep it selects, so a nested `steps` field would force you to write a selection set as deep as the deepest query you
ever expect to profile — and would silently truncate anything deeper. A flat list has no depth limit, and it is
already the shape a flame chart consumes. The `hierarchy` extra result makes the same trade for the same reason.

Reconstruct the tree by walking the list and attaching each step to the closest preceding step with a lower `level`.
The formula plan of a step is flattened the same way: it is a list of plan nodes in pre-order, and the parent of a
node is the closest preceding node with a lower `level`.

Note also that the nanosecond durations arrive as **strings**, not numbers: `Long` is a custom scalar in this API so
that values beyond JavaScript's safe integer range survive intact.

</Note>

</LS>

<LS to="r">

<Note type="info">

REST encodes every 64-bit integer as a decimal JSON string. In telemetry, this includes `start`, `spentTime`,
`selfTime`, the plan's `hash`, `estimatedCost` and `actualCost`, and all numeric metrics. Parse these strings
with an integer type that preserves all 64 bits before doing arithmetic. The plan's 32-bit `id`, `refTo`, and
`resultCount` are JSON numbers.

**The require shape.** `queryTelemetry` takes either the boolean form of a constraint without parameters, or an
object keyed by the additional parts of the profile:

```json
"queryTelemetry": true              // timings only
"queryTelemetry": { "plan": true }  // timings plus the formula plan
```

`true` is the form `queryTelemetry` was always written in and keeps working; `false` leaves the requirement out,
exactly as it always did. An empty object `{}` is the same as `true`.

Within the `queryTelemetry` object, `"textMatching": true` and `"textMatching": {}` both request the record
with the default listing limit of 20. Use `"textMatching": {"expandedTerms": 5}` to set the limit or
`"textMatching": false` to leave the part out.

</Note>

</LS>

<LS to="j,e,g,r">

## The formula plan

The timings say *where* the query spent itself; the plan says *what it was doing*. Ask for it with the `plan` part
of the profile — <LS to="j,e">`queryTelemetry(plan())`</LS><LS to="r">`"queryTelemetry": { "plan": true }`</LS>
<LS to="g">`queryTelemetry(requirements: { plan: true })`</LS> — and the steps that own a formula
additionally carry the structure of that formula:

- every **index-selection alternative** carries the candidate the planner costed, *including the ones that lost*
- the **root** carries the plan that actually ran

That first point is the one worth the trouble. Every engine will tell you what it did; very few will tell you what it
considered and rejected, and at what estimated cost. That is the information that explains a plan which looks wrong.

Each node of the plan reports:

| Property | Meaning |
|---|---|
| `id` | Identity of the formula **instance**, stable across its occurrences in the plan |
| `refTo` | Set only on a repeat occurrence, pointing back at the `id` that describes it |
| `hash` | Process-local 64-bit hash of the declared formula identity and ordered child keys; a diagnostic value |
| `description` | What the formula is, in human-readable form |
| `estimatedCost` | What the planner expected this part to cost |
| `actualCost` | Recorded computation cost, or **absent** when no cost has been memoized |
| `resultCount` | How many records it produced, or **absent** if it never ran |

<LS to="g">

GraphQL returns the plan flattened, just like the steps, so each node additionally reports:

| Property | Meaning |
|---|---|
| `level` | Depth of the node in the plan, the root always being `1` |
| `childrenCount` | Number of direct children of the node, so a leaf is recognizable without looking ahead in the list |

</LS>

The `hash` comes from `FormulaKey.getHash64()`. Formula deduplication and the cross-query result cache use the
complete key with equality checks; equal hashes alone do not establish equal computations. Inputs without a value
identity bind the key to the formula instance. Hashes are not persistent identifiers and should not be compared
across engine processes or restarts.

An unsampled [formula cache](../../deep-dive/cache.md) hit fills the existing node's memoized result and any cached
price outputs, and gives that node an `actualCost` of zero. Descendants may remain unevaluated, or a later reader
may evaluate them for an output it needs. A sampled hit is recomputed and retains its normal computation cost.
These costs describe formula accounting, not elapsed time spent on cache lookup or verification.

<Note type="info">

**Why `refTo` exists.** The plan is a directed acyclic graph, not a tree: a formula's result is memoized per
*instance*, so a sub-formula reachable by two paths is computed **once** and every later occurrence of it is free.
Without the back-reference you would see the same expensive subtree twice and reasonably conclude it cost twice as
much. A repeat occurrence has values for `id`, `hash`, and `estimatedCost`. Its `description`, `actualCost`, and
`resultCount` have no value, and it has zero children. Follow `refTo` to the original occurrence with that `id`.

</Note>

<Note type="warning">

**An absent `actualCost` means no cost has been memoized.** A node can have a `resultCount` because it ran, while
its cost has not yet been priced. The renderer reads both values without triggering either computation. The planner
costs every candidate index but executes only the winner, so a rejected alternative legitimately reports no real
cost or result count, and so does a branch of the winning plan that was short-circuited past.

Another case is easy to misread: when the planner decides it is cheaper to fetch a small
number of entity bodies and filter over those, the node described `APPLY PREDICATE ON PREFETCHED ENTITIES IF POSSIBLE`
answers the query from the fetched bodies and **never evaluates the index branch beneath it**. That whole sub-tree is
therefore reported with no `actualCost` and no `resultCount`, inside a plan that really did run. The metric that tells
you this is what happened is `prefetched` — check it before concluding that a large part of your plan was skipped for
some other reason.

This is deliberate and is the reason rendering the plan is safe: **the renderer never computes anything.** Were it to
call `compute()` to fill those fields in, asking for a profile would execute the plans the engine had decided to
skip — telemetry would stop observing the query and start changing it.

Note also that asking for the plan **changes the profile's own numbers**, because the rendering happens inside the
query being measured. A run made with the plan is not directly comparable with one made without it; re-running the
query to get the deeper view is the expected workflow.

</Note>

The following query asks for the plan of a simple filter over a few primary keys and a single attribute, so that the
whole plan fits on a screen:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Example query to compute query telemetry with the formula plan](/documentation/user/en/query/requirements/examples/telemetry/queryTelemetryPlan.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Result query telemetry with the formula plan

</NoteTitle>

The result contains query telemetry with the formula plan on the root step and on the index-selection alternative,
and some products (which we omitted here for brevity):

<LS to="e,j">

<MDInclude sourceVariable="extraResults.QueryTelemetry">[Result query telemetry with the formula plan](/documentation/user/en/query/requirements/examples/telemetry/queryTelemetryPlanResult.evitaql.json.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.queryTelemetry">[Result query telemetry with the formula plan](/documentation/user/en/query/requirements/examples/telemetry/queryTelemetryPlanResult.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="extraResults.queryTelemetry">[Result query telemetry with the formula plan](/documentation/user/en/query/requirements/examples/telemetry/queryTelemetryPlanResult.rest.json.md)</MDInclude>

</LS>

</Note>

</LS>

<LS to="e,j,r,g">

## Text matching

<LS to="e,j">

```evitaql-syntax
textMatching(requireConstraint:expandedTerms?)
```

<dl>
	<dt>requireConstraint:expandedTerms?</dt>
	<dd>
		Optional limit on the expanded terms listed per word and execution group. The default is 20.
	</dd>
</dl>

</LS>

<LS to="e,j,r">The
<SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/QueryTelemetryTextMatching.java</SourceClass>
requirement adds a record to the telemetry root.</LS>
The record shows how each `textMatches` search was prepared, including
the searched places, words, expansions and their fates. Each bounded expansion leg reports the number of stems
it kept and dropped across all its fields. Each search also reports its postings budget passes. Composed rows
count postings in the target index and report the lifted owner count and budget charge when available. Budget
passes for composed searches report lifting work, including how many lifts reused earlier results.
Each expanded word lists every input its expansion used, including the analyzed variants, the surface forms and,
for an unfinished last word, the unstemmed fragments. Each expanded term names the input that reached it. An input
can lack an origin when its analyzer emits no origin metadata. Telemetry replays only built-in analysis
operations. When an input's replay would run an extension, its origin and stem comparison are unavailable, and
the report still lists the input used by the search. An extension used only during the original word split leaves
the per-word replay eligible. A search can lack preparation detail when it exits before preparation or reuses
a formula cached without evidence. If a built-in replay disagrees with the search inputs or the requested
diagnostic record cannot be built, the query fails.
<LS to="e,j,r">Use it as a direct child of `queryTelemetry`.</LS>

<LS to="e,j">

```evitaql-syntax
expandedTerms(argument:int!)
```

<dl>
	<dt>argument:int!</dt>
	<dd>
		A non-negative listing limit. Zero lists only exact terms. Exact terms are always listed, and omitted
		expanded terms are counted by fate.
	</dd>
</dl>

</LS>

<LS to="e,j">The
<SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/QueryTelemetryExpandedTerms.java</SourceClass>
requirement sets the listing limit.</LS> The listing limit has no effect on the terms the search uses.

<LS to="g">

Use `queryTelemetry(requirements: { textMatching: {} })` for the default limit of 20 expanded terms per word and
execution group. Set `expandedTerms: 0` to list only exact terms, or use `expandedTerms: null` for the default.
Set `textMatching: null` to leave the record out. Select `textMatching` on `queryTelemetry` and read the record
on the root step at `level` 1. The record stays nested because its depth is fixed. The profile steps and the
formula plan are flattened to support any depth. Fields of type `Long` arrive as strings. Selecting
`textMatching` without asking for it in `requirements` returns `null`. For aliases of `queryTelemetry`, use
the same `textMatching` options in each occurrence, including whether the default limit is written explicitly.

</LS>

<LS to="r">

Put `textMatching` inside `require.queryTelemetry` in the REST query body. This example lists up to five expanded
terms per word and execution group.

```json
{
	"require": {
		"queryTelemetry": {
			"textMatching": {"expandedTerms": 5}
		}
	}
}
```

The root telemetry step carries the record at `extraResults.queryTelemetry.textMatching`. An empty `searches`
array means the query requested the record and searched no text. Within the record, REST leaves out every
property that has no value instead of writing `null`. For example, a composed term row omits `owners` when some
field views were never lifted. An `owners` value of `0` means the row cannot match.

</LS>

</LS>

<LS to="e,j,r,g">

## Text ranking

The ranking record explains how the query's `relevanceText` orderings ranked the entities they placed on the page.
It reports the execution of each ordering segment, the scoring policies, and the placement of returned entities.
Only queries that request the record incur the cost of collecting it.
When a query short-circuits, the `EXECUTION_SORT_AND_SLICE` step still carries the requested ranking record with
empty `segments`, `orderings`, and `entities` lists.

<LS to="e,j">

```evitaql-syntax
textRanking()
```

The <SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/QueryTelemetryTextRanking.java</SourceClass>
requirement adds the ranking record to the query telemetry. If the engine finds inconsistent data while assembling
the requested record, the query fails. Use `textRanking()` as a direct child of `queryTelemetry`, where it can be
combined with `textMatching()`. Elsewhere it is ignored.

</LS>

<LS to="r">

Put `"textRanking": true` inside `require.queryTelemetry` in the REST query body. Add `"textMatching": true` to
the same object to include the text-matching record alongside the ranking record and timings.

```json
{
	"filterBy": {
		"entityLocaleEquals": "en",
		"textMatches": {"text": "quartz "}
	},
	"orderBy": [{"relevanceText": []}],
	"require": {"queryTelemetry": {"textRanking": true}}
}
```

Walk the `extraResults.queryTelemetry` tree through its `steps` arrays to find the `EXECUTION_SORT_AND_SLICE` step
that carries `textRanking`. This response excerpt shows where to find the rank of the first returned entity.

```json
{
	"extraResults": {
		"queryTelemetry": {
			"steps": [
				{
					"operation": "EXECUTION",
					"steps": [
						{
							"operation": "EXECUTION_SORT_AND_SLICE",
							"textRanking": {
								"entities": [
									{"primaryKey": 1, "position": 1, "ordering": 0, "text": {"rank": 1}}
								]
							}
						}
					]
				}
			]
		}
	}
}
```

Result positions and ranks start at 1. Segment, ordering, source, place, and word IDs start at 0. Place and word
IDs refer to the first enclosing source's text-matching record. Scores, weights, and shares are decimal strings.
An attribute position's `value` uses that attribute's usual REST encoding. REST omits properties that have no value.

</LS>

<LS to="g">

Set `textRanking: true` in the `requirements` argument of `queryTelemetry` and select the fields you need within
`textRanking`. Add `textMatching: {}` to the same argument and select `textMatching` to read both records.
Select `recordPage` or `recordStrip` to request result rows and their placements.

```graphql
{
  queryProduct(
    filterBy: { entityLocaleEquals: en, textMatches: { text: "quartz " } }
    orderBy: [{ relevanceText: [] }]
  ) {
    recordPage { data { primaryKey } }
    extraResults {
      queryTelemetry(requirements: { textRanking: true }) {
        operation
        textRanking {
          entities {
            primaryKey
            position
            ordering
            text { rank }
          }
        }
      }
    }
  }
}
```

In the flat `queryTelemetry` list, read the nested ranking record on the `EXECUTION_SORT_AND_SLICE` step.
This response excerpt shows the root and the sort step.

```json
{
  "data": {
    "queryProduct": {
      "extraResults": {
        "queryTelemetry": [
          {"operation": "OVERALL", "textRanking": null},
          {
            "operation": "EXECUTION_SORT_AND_SLICE",
            "textRanking": {
              "entities": [
                {"primaryKey": 1, "position": 1, "ordering": 0, "text": {"rank": 1}}
              ]
            }
          }
        ]
      }
    }
  }
}
```

Result positions and ranks start at 1. Segment, ordering, source, place, and word IDs start at 0. Place and word
IDs refer to the first enclosing source's text-matching record. Scores, weights, and shares use `BigDecimal` and
arrive as strings. An attribute position's `value` uses `Any` and follows the scalar encoding for its type, with
`Long` values sent as strings and dates in ISO format.

</LS>

</LS>

<LS to="e,j,r,g">

## Explaining a missing entity

<LS to="e,j">

```evitaql-syntax
explainMissingPrimaryKeys(primaryKey:int+)
```

The <SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/QueryTelemetryExplainMissingPrimaryKeys.java</SourceClass>
requirement adds an `explainedEntities` record to the root of query telemetry. Use it as a direct child of
`queryTelemetry`, for example `queryTelemetry(explainMissingPrimaryKeys(5, -2, 0))`. The collection can come from
`collection(...)` in the query header or, in the Java APIs, from the entity type of the requested result class.
evitaDB rejects the request if neither source resolves a collection.

</LS>

<LS to="r">

Put the array of primary keys in `require.queryTelemetry.explainMissingPrimaryKeys` in the collection's REST
query body. For example, to check whether primary key `2000000` appears in the collection, send this request body.

```json
{
	"require": {
		"queryTelemetry": {"explainMissingPrimaryKeys": [2000000]}
	}
}
```

This response excerpt shows the record for an absent key at `extraResults.queryTelemetry.explainedEntities`.

```json
{
	"extraResults": {
		"queryTelemetry": {
			"explainedEntities": {
				"entities": [
					{
						"primaryKey": 2000000,
						"state": "PRIMARY_KEY_ABSENT",
						"excludedBy": [],
						"notTakenBy": [],
						"orderings": [],
						"textSources": []
					}
				]
			}
		}
	}
}
```

</LS>

<LS to="g">

Pass the primary keys as a list of integers in the `requirements` argument of `queryTelemetry`. Select the fields
you need inside `explainedEntities` and select `recordPage` or `recordStrip` when you want the explanation to
reflect the returned page. If you select two aliases of `queryTelemetry` in the same query, both must resolve to
equal requirements, including the key list.

```graphql
{
  queryProduct {
    recordPage { data { primaryKey } }
    extraResults {
      queryTelemetry(requirements: { explainMissingPrimaryKeys: [2000000] }) {
        level
        explainedEntities {
          entities { primaryKey state }
        }
      }
    }
  }
}
```

This response excerpt shows the nested record on the root of the flattened `queryTelemetry` list and a later
step without a record.

```json
{
  "data": {
    "queryProduct": {
      "extraResults": {
        "queryTelemetry": [
          {
            "level": 1,
            "explainedEntities": {
              "entities": [{"primaryKey": 2000000, "state": "PRIMARY_KEY_ABSENT"}]
            }
          },
          {"level": 2, "explainedEntities": null}
        ]
      }
    }
  }
}
```

</LS>

The requirement accepts up to **20 distinct primary keys**. You can name any primary key, including a negative key,
zero, or a key that does not exist. The record lists each requested key once in ascending order.
For a successful query, collecting the explanation leaves the ordinary query result unchanged.

The record assigns one state to each key.

- `PRIMARY_KEY_ABSENT` means the collection has no entity with that key.
- `NOT_IN_SCOPE` means the entity exists outside the requested scopes.
- `NO_VALUES_IN_LOCALE` means the entity exists in a queried scope, the filter excluded it, and it has no values
  in the query locale.
- `EXCLUDED_BY_FILTER` means the entity failed the filter. The record lists the excluding constraints and their
  paths in the filter when they can be identified.
- `ON_PAGE` means the entity appears on the returned page. The record gives its one-based position in the full result.
- `IN_RESULT_OFF_PAGE` means the entity matched and is outside the returned page. The record includes any
  ordering and segment evidence collected for it.
- `FILTER_RESULT_MISMATCH` means the diagnostic filter and the executed filter disagree on whether the entity matched.

### Entities off the page

The record shows how each relevance ordering handled the key. A ranked key has a local rank, match quality
(matched words, typo distance and inexact words), and strength. When that rank falls beyond the ordering's window
and the ordering placed an entity on the returned page, the record compares the key with the last entity it placed.
<LS to="e,j">The text rendering names the deciding score component or primary-key tie-breaker.</LS>
<LS to="r,g">The `lastOnPage` object shows that entity's rank, position and score.</LS>
<LS to="r">Score strength is a decimal string.</LS>
<LS to="g">Score strength uses the `BigDecimal` scalar and arrives as a string that preserves its scale.</LS>

`takenBy` identifies the numbered segment that took the key, including a key skipped before the page.
`notTakenBy` explains why earlier segments left it behind, or why each segment did when none took it. A segment
may have rejected the key with its filter, filled its limit, been unable to sort it, or never received it.

<LS to="e,j">

```plain
#3 IN_RESULT_OFF_PAGE · scope LIVE
  not taken by segment 0: limit full (sortability not established) · segment 1: not assessed
  ordering 0 (segment 1, RANKED) · rank 3 · words 1, typos 0, inexact 0, strength 226
    last on the page: #2 · rank 2 · position 3 · words 1, typos 0, inexact 0, strength 231 · same quality, decided by strength: 231 vs 226
  textMatches('quartz ') · source 0 · filterBy › textMatches · MATCHED
    word 1 "quartz": EXACT
#4 IN_RESULT_OFF_PAGE · scope LIVE · taken by segment 0
  ordering 0 (segment 1, RANKED) · taken by segment 0
  textMatches('quartz ') · source 0 · filterBy › textMatches · MATCHED
    word 1 "quartz": EXACT
#6 IN_RESULT_OFF_PAGE · scope LIVE
  not taken by segment 0: failed its filter · segment 1: not assessed
  ordering 0 (segment 1, RANKED) · rank 5 · words 1, typos 0, inexact 0, strength 168
    last on the page: #2 · rank 2 · position 3 · words 1, typos 0, inexact 0, strength 231 · same quality, decided by strength: 231 vs 168
  textMatches('quartz ') · source 0 · filterBy › textMatches · MATCHED
    word 1 "quartz": EXACT
```

</LS>

The record leaves segments the page never reached unassessed, gives no position to a rank past the ordering's
window, and leaves sortability unknown when an attribute ordering fills a segment's limit.

### Text searches

Keys in `EXCLUDED_BY_FILTER`, `ON_PAGE`, `IN_RESULT_OFF_PAGE`, and `FILTER_RESULT_MISMATCH` can carry text
details. Each positive text search in the main filter is listed separately (two negations cancel, and searches
inside facet or hierarchy predicates are excluded). It uses the same source number as in the `textMatching`
record and shows `MATCHED`, `WORDS_MISSING`, `MATCHES_NOTHING` with its reason, or `NOT_EVALUATED`.
<LS to="r,g">Look for this evidence in `textSources` for each explained key.</LS>

Each retained word shows its best match class (`EXACT`, `PREFIX`, or `FUZZY`) or is marked missing. For missing
words, the record lists terms removed during preparation, such as by the postings budget or the completion gate,
that would have held the entity. When a search misses the key, the record names any `OUTDATED` fields on the entity
that hold indexed text from an outdated generation. Searches skip those fields until they are rebuilt. Text reached
through a reference is unevaluated, and a search that matches nothing gives its reason in place of word details.

<LS to="e,j">

```plain
#600000 IN_RESULT_OFF_PAGE · scope LIVE
  textMatches('lamp with') · source 0 · filterBy › textMatches · MATCHED
    word 1 "lamp": EXACT
#800000 EXCLUDED_BY_FILTER · scope LIVE · filterBy › textMatches: textMatches('lamp with')
  textMatches('lamp with') · source 0 · filterBy › textMatches · WORDS_MISSING
    word 1 "lamp": missing · would have matched: FUZZY lump d=1 CUT_BY_BUDGET
#2000000 PRIMARY_KEY_ABSENT
```

</LS>

For each missing word of a search that misses the key, the record lists the indexed terms for every searched field
that holds the entity's text. The terms closest to the word's analyzed forms come first, with up to 20 terms per
field and a count of the rest. For each explained key and composing reference, the record selects by primary key
the first 10 targets that hold current indexed text in at least one field its missing-word sources compare through
that reference; all those sources share the selection. Each source lists composed text per selected target and
counts the omitted targets that hold indexed text in its own compared fields. A field in an outdated generation
appears as <LS to="e,j">`OUTDATED`</LS><LS to="r,g">an entry in `outdatedPlaces`</LS> and gets no terms.
A key with no values in the query locale gets no stored text.

<LS to="e,j">

```plain
#1 EXCLUDED_BY_FILTER · scope LIVE · filterBy › textMatches: textMatches('amber zircon ')
  textMatches('amber zircon ') · source 0 · filterBy › textMatches · WORDS_MISSING
    word 1 "amber": EXACT
    word 2 "zircon": missing
      title: quartzite, zebra, amber
      body: amber, lamp
      content (associated data): ancient, vellum, ledger
      category #1 › name: zinnia, canopy
    OUTDATED place category › alias: holds text, not searched
```

</LS>

</LS>

<Note type="warning">

The set of phases is **not** guaranteed. A query whose index selection short-circuits, or a dry run, legitimately
returns a bare root step with no children at all — clients must tolerate that rather than assume a fixed tree shape.

Note also that with telemetry enabled the absolute numbers are **not** production latency: instrumenting every phase
costs something, and that cost is included in what you are reading. Use the profile to find where the time goes
relative to the rest of the query, not to quote an absolute figure.

</Note>


To demonstrate the information the query telemetry is providing, we will use the following query that filters and sorts
entities:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Example query to compute query telemetry for complex filtering and ordering](/documentation/user/en/query/requirements/examples/telemetry/queryTelemetry.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Result query telemetry for filtered and ordered entities

</NoteTitle>

The result contains query telemetry and some products (which we omitted here for brevity):

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.QueryTelemetry">[Result query telemetry for filtered and ordered entities](/documentation/user/en/query/requirements/examples/telemetry/queryTelemetryResult.evitaql.json.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.queryTelemetry">[Result query telemetry for filtered and ordered entities](/documentation/user/en/query/requirements/examples/telemetry/queryTelemetryResult.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="extraResults.queryTelemetry">[Result query telemetry for filtered and ordered entities](/documentation/user/en/query/requirements/examples/telemetry/queryTelemetryResult.rest.json.md)</MDInclude>

</LS>

</Note>
