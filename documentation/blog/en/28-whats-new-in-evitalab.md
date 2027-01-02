---
title: What's new in evitaLab
perex: |
  Since we introduced the audit log at the beginning of the year, evitaLab has received a new REST API console,
  a query telemetry visualiser, a catalog preview with restore to a past version, application-wide symbol search,
  live updates and a number of smaller improvements to the everyday work with evitaDB. This article walks you through
  all of them.
category: evitalab
date: '18.12.2026'
author: 'Lukáš Hornych'
motive: assets/images/28-whats-new-in-evitalab.png
proofreading: 'done'
---

In [our last evitaLab article](https://evitadb.io/blog/22-auditing-in-evitalab), we introduced the mutation history
that lets you browse every change made to your data. Since then, evitaLab has gained many new features. Some of them
were added because evitaDB itself learned new tricks, and others because we kept running into the same small annoyances
when debugging our own e-commerce applications. Here is a quick tour, grouped by the part of evitaLab you will find
them in.

<Note type="info">

All the features described here are available in the latest evitaLab, which is bundled with evitaDB and is also
delivered to [evitaLab Desktop](https://github.com/FgForrest/evitalab-desktop) as an automatic update. Several of
them, such as the catalog preview or the query telemetry visualiser, rely on new server APIs and require evitaDB 2026.3
or newer.

</Note>

## Navigation and workspace

### Symbol search

In a catalog with dozens of collections and hundreds of attributes, finding where something is defined used to mean
a lot of clicking through the connection explorer and the schema viewer. Now you can press **Ctrl+K** (**Cmd+K** on
macOS) or click the magnifier in the connection explorer header and just start typing. evitaLab searches catalogs,
entity collections, attributes, sortable attribute compounds, associated data and references across all your catalogs,
and each result offers actions that open the matching tab directly: an entity grid, a schema detail, or one of the
consoles. The search runs over the schemas evitaLab has already loaded, so it is instant, and it stays up to date when
the schemas change.

![Symbol search](assets/images/28-symbol-search.png "Symbol search")

### Live updates

Before, evitaLab only showed you what the server looked like when you loaded it. If someone created a catalog, added
a collection or changed a schema in the meantime, you had to reload evitaLab to see it. evitaLab now keeps a single
[change data capture](https://evitadb.io/documentation/operate/observe#change-data-capture) stream open to the server
and refreshes its catalogs and schemas whenever the server reports a change. The new indicator in the bottom right
corner of the status bar shows whether the stream is connected and when the last change arrived. In the screenshot
below, the `newsroom` catalog was created through the GraphQL API and appeared in the connection explorer on its own.

The connection explorer also understands the new catalog states `MISSING`, `OUT_OF_DATE` and `BEING_UPGRADED`, so you
can see at a glance when a catalog's files are missing, when its storage format is outdated, or when it is being
upgraded.

![Live catalog refresh and the change stream indicator](assets/images/28-live-catalog-refresh.png "Live catalog refresh and the change stream indicator")

### Offline mode and restored workspace

Catalog lists and schemas are now also cached persistently in the browser. When you open evitaLab, it shows the cached
data immediately and checks it against the server in the background, so evitaLab starts faster. When the server
is unreachable, for example while it restarts or when your VPN drops, an already open evitaLab (or evitaLab Desktop)
keeps showing the cached data and marks the connection explorer as offline instead of failing. Once the server is back, evitaLab reconnects and verifies
everything on its own. Tabs that failed to load now display a *Try again* button instead of staying empty, and after
a restart evitaLab opens the tab you were last working with.

![Offline indicator in the connection explorer](assets/images/28-offline-cache.png "Offline indicator in the connection explorer")

### Sharing tabs via hash

Shared tab links contain the whole tab, including your query, so a long query could produce a link longer than browsers
can handle. The share dialog now also offers **Copy hash**. You send just the hash, and the recipient opens it in their
running evitaLab using the *Open shared tab* action in the **+** menu of the tab bar. A hash has no length limit, and you
don't have to care which evitaLab instance the recipient uses.

![Share dialog with the Copy hash option](assets/images/28-share-tab-hash.png "Share dialog with the Copy hash option")

## Exploring data

### References in the entity grid

References used to be rendered in the entity grid as long arrays of primary keys and representative attributes, which
became unreadable for entities with many references. A reference cell now shows only a summary, such as
*11 parameterValues references*. A click opens a side panel with all the references, the primary key and the
representative attributes of each referenced entity, its reference attributes, and filters by representative
attributes. The filtered references can be opened in a new entity grid tab with a single click. This works the same way
as the price detail you may already know.

![Reference detail in the entity grid](assets/images/28-references-detail.png "Reference detail in the entity grid")

### Cell context menu and history

In the audit log article, we promised that the change history would be reachable without the hidden keyboard
combinations. Every cell in the entity grid now has a context menu that opens on right-click. It lets you copy the value
and open the history of the whole entity or of the particular attribute, price, reference or associated data. The cell
detail panel also gained a history button in its header.

![Context menu of an entity grid cell](assets/images/28-entity-grid-cell-menu.png "Context menu of an entity grid cell")

The history opens in a new tab with all the mutations that touched the entity or the property, from newest to oldest.

![History of a single entity](assets/images/28-entity-history.png "History of a single entity")

### Shortcut to the entity schema

When you look at data in the entity grid, you often need to check how a property is defined. The entity grid toolbar
now has a button that opens the schema of the collection you are browsing, so you don't have to look for it in the
connection explorer.

![Button opening the entity schema from the entity grid](assets/images/28-open-entity-schema.png "Button opening the entity schema from the entity grid")

### Typing date and time

Date and time inputs, such as the period filters in the mutation history and the traffic recording, no longer force you
to click through the picker. You can type or paste the value directly. evitaLab accepts ISO 8601, SQL-like
(`2026-12-11 07:21:00`), RFC 2822 and locale-based formats, including the format evitaLab itself uses to display
timestamps. This means you can copy a timestamp from a transaction and paste it into the filter. If the value has no
time offset, evitaLab asks you to pick one instead of guessing it.

![Date typed into the mutation history filter](assets/images/28-manual-date-time.png "Date typed into the mutation history filter")

## Consoles

### REST API console

Alongside the evitaQL and GraphQL consoles, evitaLab now has a console for the
[REST API](https://evitadb.io/documentation/use/connectors/rest) of both the catalogs and the system. Instead of
writing URLs by hand, you pick an endpoint from a searchable list built from the server's OpenAPI specification. You can
filter it by collection, operation, path or HTTP method.

![Endpoint picker of the REST API console](assets/images/28-rest-console-endpoints.png "Endpoint picker of the REST API console")

evitaLab then generates an input for each parameter of the endpoint, with suitable controls for booleans, enums, lists
and date-times. It also provides a request body editor with code completion. The resulting request is shown above the
parameters, and the response comes with its status, duration and size. As in the other consoles, you can switch the
response to the result visualiser and run the request with query telemetry. The REST API console can also be opened
directly from the symbol search.

![REST API console](assets/images/28-rest-console.png "REST API console")

Code completion and validation in the request body editor come from the
[OpenAPI-aware language support library](https://github.com/ruzito/oas-aware-rest-lang-support) by Tomáš Růžička,
who wrote it as part of his [master's thesis](https://dspace.cvut.cz/handle/10467/121082) at the Czech Technical
University in Prague. Thank you, Tomáš!

### Query telemetry visualiser

[Query telemetry](https://evitadb.io/documentation/query/requirements/telemetry) tells you where evitaDB spends the time
when it processes your query, but its raw JSON output is hard to read. The **Run** button of the evitaQL, GraphQL and
REST consoles now has a *Run with telemetry* variant, and the result visualiser has a new *Query telemetry* view.
The overview shows the total time split into planning, execution and fetching, a flame graph of all the query phases,
and query metrics such as the estimated and actual cardinality, cost and the amount of data fetched from the disk.

![Query telemetry overview](assets/images/28-query-telemetry.png "Query telemetry overview")

Each phase can be opened in its own tab with the
[formula plan](https://evitadb.io/documentation/query/requirements/telemetry#the-formula-plan). The plan shows how
the query was actually computed, with real costs and row counts for each formula. Groups of similar formulas are
collapsed into a single card that opens its members in a separate tab, and formulas that weren't computed can be
hidden. This is the tool
to reach for when a query is slower than you would expect.

![Formula plan of a query](assets/images/28-query-telemetry-plan.png "Formula plan of a query")

### Prettier queries and more room for them

Queries pasted from application logs are usually on a single line. The consoles now have a button that formats the
query for you, and a button that compacts it back to a single line. Going the other way, you can now paste a formatted
multi-line query into the filter and order inputs of the entity grid. The query, variables and result panels of the
consoles can also be hidden (you can see the hidden query panel in the query telemetry screenshot above). When you open a console, the result panel stays
hidden until you run the query, so you have the whole width for writing.

![Formatted evitaQL query](assets/images/28-prettify-query.png "Formatted evitaQL query")

### GraphQL schema reload

The GraphQL console used to download the GraphQL schema every time you opened it, which was slow for large catalogs.
evitaLab now caches the schema and reuses it across consoles. When the catalog schema changes, the open consoles reload
it automatically, and if you need to reload it manually, there is a *Reload GraphQL schema* button in the toolbar.
A schema that fails to load now shows an error with a retry option instead of an endless spinner.

![Reload GraphQL schema button](assets/images/28-graphql-schema-reload.png "Reload GraphQL schema button")

## Schema browser

### Partial faceting and histogram indexes

evitaDB can now index only some references of a reference type as facets, and can maintain
[histogram indexes on references](https://evitadb.io/documentation/use/schema#reference-histograms). For example,
checkbox parameters can go to the facet index and interval parameters to the histogram index. The schema browser shows
whether a reference is faceted or bucketed in each scope and whether only part of the references participate. The
tooltip shows the expression that decides which references are included. A new *Histogram indexes* section lists the
histogram indexes of the reference together with the expressions that compute their values.

![Reference schema with partial faceting and histogram indexes](assets/images/28-reference-schema.png "Reference schema with partial faceting and histogram indexes")

In the consoles, the result visualiser supports the
[reference summary](https://evitadb.io/documentation/query/requirements/reference#reference-summary), which replaced
the facet summary in evitaDB 2026.2. It lists the references with their groups and options and the result counts of
each option. It also draws the histograms that the query requests with
[`histogramStatistics`](https://evitadb.io/documentation/query/requirements/reference#histogram-statistics).

![Reference summary in the result visualiser](assets/images/28-reference-summary.png "Reference summary in the result visualiser")

### Conflict resolution policy

evitaDB 2026.2 gave you finer control over
[how conflicts between concurrent transactions are detected](https://evitadb.io/documentation/operate/configure#conflict-policies).
The schema browser now shows the effective conflict policy on the catalog, entity, attribute, associated data and
reference schemas. It also tells you where the policy comes from (defined on this level, inherited from the catalog, or
the engine default) and which items have their own overrides. A warning is shown when an override has no effect because
the entity is checked at a coarser level. This way you can see what is actually checked for conflicts without
reconstructing it from the schema definition and the server configuration.

![Conflict resolution policy of an entity schema](assets/images/28-conflict-resolution-entity.png "Conflict resolution policy of an entity schema")

## Operations

### Catalog preview

The catalog menu in the connection explorer has a new *Catalog preview* item. It opens a tab that shows everything the
server knows about the catalog, split into six pages. The *Overview* lists the collections with their live and archived
record counts, sizes and index counts.

![Catalog preview overview](assets/images/28-catalog-preview-overview.png "Catalog preview overview")

*Storage* shows how much space the data takes, what it consists of and how fragmented the files are. *Indexes* and
*Memory* let you drill down into individual indexes and measure how much memory each of them occupies. *Activity*
shows the commit pipeline and the query and update counters. This information helps when you need to find out why a
catalog takes up more disk or memory than you would expect.

![Catalog storage breakdown](assets/images/28-catalog-preview-storage.png "Catalog storage breakdown")

The *History* page shows whether time travel is enabled on the server and lists the catalog versions with their
timestamps, the number of mutations and the size of the write-ahead log. Any reversible version can be
[restored](https://evitadb.io/documentation/operate/backup-restore#restoring-a-catalog-to-a-past-version) with
*Restore to this version*. You can replace the catalog itself, replace another catalog, or publish the restored state
under a new name and look at your data as it was before an unfortunate import without touching the live catalog. The
whole restore runs on the server as a single task, and the catalog keeps serving until the restored copy takes its
place.

![Catalog version history](assets/images/28-catalog-preview-history.png "Catalog version history")

### Exporting the traffic buffer

The [traffic recording](https://evitadb.io/documentation/operate/observe#traffic-recording) viewer has a new
*Export traffic buffer* action. It downloads a snapshot of the traffic that the server currently keeps in its rolling
buffer, without the need to start a recording first. This is useful when something has just happened and you want to
capture the traffic that led to it before it is overwritten.

![Export traffic buffer action](assets/images/28-export-traffic-buffer.png "Export traffic buffer action")

## Smaller improvements

- The connection explorer panel can be resized by dragging its edge.
- Downloading larger server files, such as backups or exports, shows a progress bar and no longer fails on big files.
- Backups created automatically by the server's scheduled backup tasks are listed in the backup viewer.
- Shared tab links are accepted even when their content is not compressed.
- The point-in-time option of the backup dialog is disabled, with an explanation, when the server doesn't have time
  travel (`storage.timeTravelEnabled`) enabled, instead of letting the backup fail.

## Conclusion

Most of these features came from our everyday work with evitaDB, and we hope they will save you some time too. If you
are missing something in evitaLab or run into a bug, let us know on [GitHub](https://github.com/FgForrest/evitalab/issues)
or [Discord](https://discord.gg/VsNBWxgmSw).
