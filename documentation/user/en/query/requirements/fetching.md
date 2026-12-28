---
title: Fetching
perex: |
  Fetch request constraints help control the amount of data returned in the query response. This technique is used to
  reduce the amount of data transferred over the network and to reduce the load on the server. Fetching is similar to
  joins and column selection in SQL, but is inspired by data fetching in the GraphQL protocol by incrementally following
  the relationships in the data.
date: '5.5.2026'
author: 'Ing. Jan Novotný'
proofreading: 'done'
preferredLang: 'evitaql'
---

<LS to="e,j,c,r">

If no content requirement is used in the query, the result will contain only the primary key of the entity. While this
may be sufficient for some queries, it is usually necessary to fetch some data from the entity or even other entities
related to the entity. For this purpose, the [`entityFetch`](#entity-fetch) request and nested *content* requests
described in this section are used:

## Entity fetch

```evitaql-syntax
entityFetch(
    requireConstraint:(
        attributeContent|
        attributeContentAll|
        associatedDataContent|
        associatedDataContentAll|
        dataInLocales|
        dataInLocalesAll|
        hierarchyContent|
        priceContent|
        priceContentAll|
        priceContentRespectingFilter|
        referenceContent|
        referenceContentWithAttributes|
        referenceContentAll|
        referenceContentAllWithAttributes|
        accompanyingPriceContent
    )*
)
```

<dl>
    <dt>requireConstraint:(...)*</dt>
    <dd>
        optional one or more constraints allowing you to instruct evitaDB to fetch the entity contents;
        one or all of the constraints may be present:
        <ul>
            <li>[attributeContent](#attribute-content)</li>
            <li>[attributeContentAll](#attribute-content-all)</li>
            <li>[associatedDataContent](#associated-data-content)</li>
            <li>[associatedDataContentAll](#associated-data-content-all)</li>
            <li>[dataInLocales](#data-in-locales)</li>
            <li>[dataInLocalesAll](#data-in-locales-all)</li>
            <li>[hierarchyContent](#hierarchy-content)</li>
            <li>[priceContent](#price-content)</li>
            <li>[priceContentAll](#price-content-all)</li>
            <li>[priceContentRespectingFilter](#price-content-respecting-filter)</li>
            <li>[referenceContent](#reference-content)</li>
            <li>[referenceContentAll](#reference-content-all)</li>
            <li>[referenceContentWithAttributes](#reference-content-with-attributes)</li>
            <li>[referenceContentAllWithAttributes](#reference-content-all-with-attributes)</li>
            <li>[accompanyingPriceContent](#accompanying-price-content)</li>
        </ul>
    </dd>
</dl>

</LS>

The `entityFetch` (<LS to="e,j,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/EntityFetch.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/EntityFetch.cs</SourceClass></LS>)
requirement is used to trigger loading one or more entity data containers from the disk by its primary key.
This operation requires a disk access unless the entity is already loaded in the database cache (frequently fetched
entities have higher chance to stay in the cache).

<LS to="j,c">
<LS to="j">In the Java API</LS><LS to="c">In the C# client</LS>,
including the `entityFetch` requirement in the query changes the output type in the response container.
Instead of returning an <LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/structure/EntityReference.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Data/Structure/EntityReference.cs</SourceClass></LS>
for each entity, the <LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/SealedEntity.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Data/ISealedEntity.cs</SourceClass></LS>
type is returned.
</LS>

<LS to="e,j,c,r">

## Entity group fetch

```evitaql-syntax
entityGroupFetch(
    requireConstraint:(
        attributeContent|
        attributeContentAll|
        associatedDataContent|
        associatedDataContentAll|
        dataInLocales|
        dataInLocalesAll|
        hierarchyContent|
        priceContent|
        priceContentAll|
        priceContentRespectingFilter|
        referenceContent|
        referenceContentWithAttributes|
        referenceContentAll|
        referenceContentAllWithAttributes
    )*
)
```

<dl>
    <dt>requireConstraint:(...)*</dt>
    <dd>
        optional one or more constraints allowing you to instruct evitaDB to fetch the group entity contents;
        one or all of the constraints may be present:
        <ul>
            <li>[attributeContent](#attribute-content)</li>
            <li>[attributeContentAll](#attribute-content-all)</li>
            <li>[associatedDataContent](#associated-data-content)</li>
            <li>[associatedDataContentAll](#associated-data-content-all)</li>
            <li>[dataInLocales](#data-in-locales)</li>
            <li>[dataInLocalesAll](#data-in-locales-all)</li>
            <li>[hierarchyContent](#hierarchy-content)</li>
            <li>[priceContent](#price-content)</li>
            <li>[priceContentAll](#price-content-all)</li>
            <li>[priceContentRespectingFilter](#price-content-respecting-filter)</li>
            <li>[referenceContent](#reference-content)</li>
            <li>[referenceContentAll](#reference-content-all)</li>
            <li>[referenceContentWithAttributes](#reference-content-with-attributes)</li>
            <li>[referenceContentAllWithAttributes](#reference-content-all-with-attributes)</li>
        </ul>
    </dd>
</dl>

Same as the [`entityFetch`](#entity-fetch) but used for fetching entities that represents reference group.

</LS>

## Two content requirements of the same kind in one entityFetch

<LS to="e,j,c">

Two content requirements of the same kind can easily end up next to each other in a single `entityFetch` - the query
may be assembled from several places in your code, or you may have added a requirement next to a fetch-all shorthand
that already contains one of the same kind. Such a pair is not an error and neither half of it is lost. The
requirements are folded into the single requirement the query is executed with, and wherever the two have a superset
the rule is the same: **the superset wins**. Where they have none - two different selections of the same references,
say - evitaDB refuses the query instead of silently picking one; the cases are listed at the end of this section.

```evitaql
entityFetch(
    attributeContent("code"),
    attributeContent("name")
)
```

The query above fetches `code` **and** `name`, exactly as `attributeContent("code", "name")` would. Each kind of
content requirement has its own notion of a superset:

- [`attributeContent`](#attribute-content) and [`associatedDataContent`](#associated-data-content) unite their name
  lists, and [`attributeContentAll`](#attribute-content-all) and
  [`associatedDataContentAll`](#associated-data-content-all) absorb any sibling naming particular items
- [`dataInLocales`](#data-in-locales) unites its locales, and [`dataInLocalesAll`](#data-in-locales-all) absorbs
  a sibling naming particular locales
- [`priceContent`](#price-content) keeps the richer of the two fetch modes and unites the additional price lists
- [`hierarchyContent`](#hierarchy-content) unites the bodies requested for the parent entities, and a `stopAt` bound
  present on one side only is dropped - the side carrying no bound asks for the whole parent chain, which is the
  superset of any bounded one
- [`referenceContent`](#reference-content) and [`accompanyingPriceContent`](#accompanying-price-content) may
  legitimately appear several times in one `entityFetch`, so they are folded **per key** - see the two sections below

<LS to="j">

<Note type="info">

<NoteTitle toggles="true">

##### What does the fold do to `entityFetchAllContentAnd(...)`?
</NoteTitle>

Because the fold always favours the superset, a fetch-all shorthand combines with whatever you add next to it and
never narrows. `entityFetchAllContentAnd(attributeContent("code"))` fetches **all** the attributes, and `entityFetchAllContentAnd(hierarchyContent(stopAt(distance(1))))` fetches the
**whole** parent chain rather than one level of it: `entityFetchAllContent()` already contains `attributeContentAll()`
and a bare `hierarchyContent()`, and both of those are the superset. Ask for a narrower body with a plain
`entityFetch` rather than with the fetch-all shorthand.

</Note>

</LS>

### Folding referenceContent per reference

The key of a `referenceContent` is the set of references it addresses - a single reference name, the set of names it
lists, or, when the reference is fetched under its own logical instance name, that name as well. Only requirements
sharing a key are folded, and within one key:

- the reference attributes and the nested `entityFetch` / `entityGroupFetch` bodies are united, recursively, so that
  nothing either side asked for is lost
- a `filterBy` or a chunking (`page` / `strip`) constraint has to be **the same on both sides, or absent from both**.
  The two requirements share a single output slot, and a restriction only one of them carries has no superset:
  dropping it would return the references the restricting side asked to exclude, honouring it would hide the ones the
  unrestricted side asked for. Both readings change what comes back, so evitaDB refuses the pair instead of picking
  one for you - write the restriction on both sides, or on neither
- an `orderBy` present on **one side only** is kept. This is the single exception to the rule above, and it is safe
  for one reason: an order shapes the sequence of the references without dropping any of them, so keeping the only
  order present hides nothing from either side
- a disagreement on the [managed references behaviour](#managed-references-behaviour) narrows to `EXISTING`, so
  a request to suppress references pointing at missing entities is never lost by folding

<Note type="info">

<NoteTitle toggles="true">

##### What if two requirements list overlapping - but not identical - reference names?
</NoteTitle>

They are folded per name. `referenceContent("a", "b")` written next to `referenceContent("b", "c")` projects each
requirement onto every name it lists, and the projections sharing a name are folded by the rules above - so `b` is
fetched with the union of both bodies while `a` and `c` keep theirs.

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Why isn't my filtered `referenceContent` refused when the query also filters that reference?
</NoteTitle>

Because these rules govern the requirements **you** write, and the engine's own are not among them. Internally it
may load *more* references than your query projects - evaluating a
[`referenceHaving`](../filtering/references.md#reference-having) filter or an ordering by a
[reference property](../ordering/reference.md) in memory needs the reference records themselves, so the query planner
adds a requirement of its own for that reference, without your filter, order or page.

That widening is invisible: whatever the engine loaded, the response is assembled from the requirements you wrote, so
the references you get back - and their order and page - are exactly the ones your query asked for. A
`referenceContent` that filters or pages the very reference a `referenceHaving` or an ordering also names is therefore
perfectly ordinary, and is never refused as a disagreement with the requirement the planner added.

</Note>

A [`referenceContentAll`](#reference-content-all) requirement and a name-specific `referenceContent("brand")` carry
different keys and are therefore **never** folded together. Both stay in effect - the name-specific requirement
decides how `brand` is fetched and the wildcard one remains the fallback for every other reference:

```evitaql
entityFetch(
    referenceContentAllWithAttributes(),
    referenceContent("brand")
)
```

The query above fetches `brand` without its reference attributes, and every other reference with them.

### Folding accompanyingPriceContent per price name

The key of an [`accompanyingPriceContent`](#accompanying-price-content) is the name of the price it calculates, which
is what makes several of them in one `entityFetch` the normal case - two requirements naming different prices
calculate two independent prices and both survive. Two requirements naming the *same* price are folded into one when
they list exactly the same price lists.

A requirement carrying **no** price lists does not ask for an empty sequence - it defers to the query level
[`defaultAccompanyingPriceLists`](price.md#default-accompanying-price-lists). Requesting one price name once in that
form and once with its own price lists is refused, and deliberately so even when the default currently resolves to
exactly the same price lists:

```evitaql
require(
    defaultAccompanyingPriceLists("reference"),
    entityFetch(
        priceContentRespectingFilter(),
        accompanyingPriceContentDefault(),                 // price `default` from the query level default
        accompanyingPriceContent("default", "reference")   // price `default` from `reference`
    )
)
```

<Note type="info">

<NoteTitle toggles="true">

##### Why refuse a pair that agrees today?
</NoteTitle>

The two agree only by coincidence of what the default currently is. They stop agreeing the moment either the default
or the explicit sequence changes - and price lists are typically assembled from variables, so that change is a routine
edit somewhere else in the code. Nothing in the query would show the reader that the two requirements had drifted
apart, so the pair is refused while the disagreement is still hypothetical. State the price lists on both
requirements, or defer on both.

</Note>

Note that the first argument of `accompanyingPriceContent` is the **name** the price is labelled with in the result,
not a price list: `accompanyingPriceContent("default", "reference")` calculates the price named `default` from the
single price list `reference`.

### Requirements that cannot be reconciled

Some pairs have no superset at all, and evitaDB refuses them with an exception instead of letting one of them
silently win:

- two `referenceContent` requirements for one reference disagreeing about the `filterBy` or the chunking constraint -
  whether the two carry a **different** one or only one of them carries it at all. A filter and a page each select
  a subset of the references, and no union of two different selections - "everything" included - preserves both
  intents
- two `referenceContent` requirements for one reference carrying **different** `orderBy` constraints. An order
  sequences the references rather than selecting them, so an order carried by a single side is kept rather than
  refused; only two genuinely different orders contradict each other
- two `hierarchyContent` requirements bounding the parent chain with **different** `stopAt` constraints
- a `priceContent(NONE)` requirement beside one that does fetch prices. The other two modes differ in how many
  prices come back and the wider one answers both, but `NONE` is the opposite instruction rather than a third
  width - widening it would answer a request for no prices with prices. This is what makes
  `entityFetchAllContentAnd(priceContent(NONE))` an error rather than a way to spell "everything except prices":
  the all-content shorthand already contains `priceContentAll()`, and by the time the two are folded neither
  carries any record of having come from a shorthand. List the requirements you want instead
- two `accompanyingPriceContent` requirements calculating one price from **different** price lists, including two
  lists that differ only in their order - the sequence is a priority order and any merge would invent a priority
  neither side asked for - and equally when one of them names its price lists while the other defers them to
  `defaultAccompanyingPriceLists`

</LS>

<LS to="g,r">

Neither the GraphQL nor the REST API can ask for the same kind of content twice in a single entity fetch. REST takes
the entity fetch as an object keyed by the requirement name, so a requirement can be written only once, and
a GraphQL alias on a reference field becomes a separate named instance of that reference rather than a second
requirement for the same one. The ambiguity the other APIs have to resolve therefore cannot arise here.

Accompanying prices are the one exception in GraphQL, because they are selected under a price for sale rather than
written as a requirement. `priceForSale`, `priceForSaleMin`, `priceForSaleMax` and `allPricesForSale` are siblings,
and an `accompanyingPrice` selected under two of them without an alias carries the same name in both places:

```graphql
priceForSale    { accompanyingPrice(priceLists: "reference") { priceWithTax } }
priceForSaleMin { accompanyingPrice(priceLists: "vip") { priceWithTax } }
```

An accompanying price name is calculated once for the whole query and then applied to every price for sale, so the
two selections above ask for one name to be calculated from two different price list sequences. That is refused with
an error. Give one of them a GraphQL alias - `vipPrice: accompanyingPrice(priceLists: "vip")` - and it becomes
a separate accompanying price, calculated alongside the first rather than instead of it.

</LS>

<LS to="g">

## Entity content

The simplest data you can fetch with an entity is its primary key and type. These are returned by evitaDB with every query,
no matter how rich you requested the entity to be.

<SourceCodeTabs langSpecificTabOnly>

[Getting code and name of the brand](/documentation/user/en/query/requirements/examples/fetching/basicEntityContent.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetch with only basic data
</NoteTitle>

The query returns the following basic data of the `Brand` entity:

<MDInclude sourceVariable="data.queryBrand.recordPage">[The result of an entity fetch with only basic data](/documentation/user/en/query/requirements/examples/fetching/basicEntityContent.graphql.json.md)</MDInclude>

</Note>

Moreover, you can fetch other fields with entity (which would lead to fetching entire entity body under the hood):

<SourceCodeTabs langSpecificTabOnly>

[Getting code and name of the brand](/documentation/user/en/query/requirements/examples/fetching/entityContent.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetch with entity body data
</NoteTitle>

The query returns the following entity body of the `Brand` entity:

<MDInclude sourceVariable="data.queryBrand.recordPage">[The result of an entity fetch with entity body](/documentation/user/en/query/requirements/examples/fetching/entityContent.graphql.json.md)</MDInclude>

</Note>

</LS>

## Attribute content

<LS to="e,j,c,r">

```evitaql-syntax
attributeContent(
    argument:string*
)
```

<dl>
    <dt>argument:string*</dt>
    <dd>
        zero or more entity or reference attribute names to be fetched along with the entity
    </dd>
</dl>

An empty list in the Java factory or a bound EvitaQL list requests **all attributes**. A null Java array has
this same meaning. In EvitaQL, bind an empty list explicitly; a lone list parameter bound to null is a syntax
error. Use `attributeContentAll()` when no selection is needed.
Null name items are rejected by both the Java factory and EvitaQL.

The `attributeContent` (<LS to="e,j,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/AttributeContent.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/AttributeContent.cs</SourceClass></LS>)
requirement is used to retrieve one or more entity or reference [attributes](../../use/data-model.md#attributes-unique-filterable-sortable-localized). [Localized attributes](../../use/data-model.md#localized-attributes)
are only fetched if there is a *locale context* in the query, either by using the [`entityLocaleEquals`](../filtering/locale.md#entity-locale-equals)
filter constraint or the [`dataInLocales`](#data-in-locales) require constraint.

For a named localized attribute in a nested `entityFetch` or `entityGroupFetch`, the locale context belongs to that
body's level. The locale of its own `entityHaving` or `groupHaving` takes precedence when no `or`, `not` or `inScope`
of the reference filter encloses it, followed by the reference filter's locale and then the enclosing body's locale.
A `dataInLocales` requirement also supplies a locale context: the one in the body's own fetch, or, when that fetch
names none, the one of the enclosing fetch. Entity and group bodies are separate levels: `entityHaving` does not
supply the group's locale. Named localized attributes and associated data require a resolved locale or a
`dataInLocales` that reaches their fetch level. Otherwise, fetching a named localized attribute or associated data
throws `EntityLocaleMissingException` (attributes unique in any requested scope retain the implicit-locale exemption).
This rule also applies to direct `getEntity` calls, fetching mutations, reference attributes at the owner's level,
and hierarchy parent bodies. Unknown attribute, associated data and reference names are rejected even when no entity
or reference row exists. Bulk `attributeContentAll()` and `associatedDataContentAll()` without a locale are accepted
and return only non-localized data. A named localized leaf beside bulk content still requires a locale; validation
checks the requirements as written.

<Note type="info">

All entity attributes are fetched from disk in bulk, so specifying only a few of them in the `attributeContent`
requirement only reduces the amount of data transferred over the network. It's not bad to fetch all the attributes of
an entity using [`attributeContentAll`](#attribute-content-all).

</Note>

To select a `code` and localized `name` attribute for the `Brand` entity, use the following query:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Getting code and name of the brand](/documentation/user/en/query/requirements/examples/fetching/attributeContent.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetch with named attributes
</NoteTitle>

The query returns the following attributes of the `Brand` entity:

<LS to="e,j,c">

<MDInclude>[The result of an entity fetch with named attributes](/documentation/user/en/query/requirements/examples/fetching/attributeContent.evitaql.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[The result of an entity fetch with named attributes](/documentation/user/en/query/requirements/examples/fetching/attributeContent.rest.json.md)</MDInclude>

</LS>

As you can see, the name is in the English localization thanks to the `entityLocaleEquals` filter constraint in
the query.

</Note>

</LS>

<LS to="g">

To fetch entity or reference [attributes](../../use/data-model.md#attributes-unique-filterable-sortable-localized),
use the `attributes` field within an entity or reference object and specify the required attribute names as sub-fields.
[Localized attributes](../../use/data-model.md#localized-attributes) need a *locale context* in the query,
either by using the [`entityLocaleEquals`](../filtering/locale.md#entity-locale-equals) filter constraint or
by explicitly specifying `locale` argument of the `attributes` field. Using GraphQL aliases, you can fetch the same
attributes in multiple locales in a single query.

<Note type="info">

All entity attributes are fetched from disk in bulk, so specifying only a few of them in the `attributes` field
only reduces the amount of data transferred over the network. It's not bad to fetch all the attributes of
an entity.

</Note>

To select a `code` and localized `name` attribute for the `Brand` entity, use the following query:

<SourceCodeTabs langSpecificTabOnly>

[Getting code and name of the brand](/documentation/user/en/query/requirements/examples/fetching/attributeContent.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetch with named attributes
</NoteTitle>

<MDInclude sourceVariable="data.queryBrand.recordPage">[The result of an entity fetch with named attributes](/documentation/user/en/query/requirements/examples/fetching/attributeContent.graphql.json.md)</MDInclude>

As you can see, the name is in the English localization thanks to the `entityLocaleEquals` filter constraint in
the query.

</Note>

If the locale filter is missing in the query, but you still want to access the localized data, you can specify the `locale` argument
on the `attributes` field as mentioned above:

<SourceCodeTabs langSpecificTabOnly>


[Getting localized name of the brand](/documentation/user/en/query/requirements/examples/fetching/localizedAttributes.graphql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetched with explicit locale
</NoteTitle>

The query returns the following localized attributes of the `Brand` entity:

<MDInclude sourceVariable="data.queryBrand.recordPage">[The result of an entity fetch with localized attributes](/documentation/user/en/query/requirements/examples/fetching/localizedAttributes.graphql.json.md)</MDInclude>

If the `locale` argument was not used in the query, accessing the *name* attribute would return an error.
In the example above, the *name* attribute is accessible in the Czech locale even though the `entityLocaleEquals` filter
constraint was not used at all.

</Note>

To demonstrate the second scenario, let's say you want to filter a brand that has a Czech localization, but you want to
get Czech, German, and English *name* attribute values. The following query will do the job:

<SourceCodeTabs langSpecificTabOnly>

[Getting code and name of the brand in multiple locales](/documentation/user/en/query/requirements/examples/fetching/localizedAttributesWithFilter.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetched with multiple locales
</NoteTitle>

The query returns the following localized attributes of the `Brand` entity:

<MDInclude sourceVariable="data.queryBrand.recordPage">[The result of an entity fetch with localized attributes in multiple locales](/documentation/user/en/query/requirements/examples/fetching/localizedAttributesWithFilter.graphql.json.md)</MDInclude>

As you can see, the localized attributes are available for the Czech and English locales but not for the German locale.
The entity is still present in the result, because the filter constraint enforces the Czech locale context, which is
satisfied by the entity.

</Note>

</LS>

<LS to="e,j,c,r">

### Attribute content all

```evitaql-syntax
attributeContentAll()
```

This constraint is a shorthand for the `attributeContent` constraint with all entity or reference attributes defined in
the entity or reference schema. This constraint variant is an alternative to using the SQL wildcard `*` in the `SELECT`
clause.

To select all non-localized attributes for the `Brand` entity, use the following query:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Getting code and name of the brand](/documentation/user/en/query/requirements/examples/fetching/attributeContentAll.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetch with all attributes
</NoteTitle>

The query returns the following attributes of the `Brand` entity:

<LS to="e,j,c">

<MDInclude>[The result of an entity fetch with all attributes](/documentation/user/en/query/requirements/examples/fetching/attributeContentAll.evitaql.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[The result of an entity fetch with all attributes](/documentation/user/en/query/requirements/examples/fetching/attributeContentAll.rest.json.md)</MDInclude>

</LS>

All the localized attributes are missing, because there is no localization context present in the query.

</Note>

</LS>

## Associated data content

<LS to="e,j,c,r">

```evitaql-syntax
associatedDataContent(
    argument:string*
)
```

<dl>
    <dt>argument:string*</dt>
    <dd>
        zero or more entity associated data names to be fetched along with the entity
    </dd>
</dl>

An empty list in the Java factory or a bound EvitaQL list requests **all associated data**. A null Java array has
this same meaning. In EvitaQL, bind an empty list explicitly; a lone list parameter bound to null is a syntax
error. Use `associatedDataContentAll()` when no selection is needed.
Null name items are rejected by both the Java factory and EvitaQL.

The `associatedDataContent` (<LS to="e,j,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/AssociatedDataContent.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/AssociatedDataContent.cs</SourceClass></LS>)
requirement is used to retrieve one or more entity [associated data](../../use/data-model.md#associated-data).
[Localized associated data](../../use/data-model.md#localized-associated-data) are only fetched if
there is a *locale context* in the query, either by using the [`entityLocaleEquals`](../filtering/locale.md#entity-locale-equals)
filter constraint or the [`dataInLocales`](#data-in-locales) require constraint.

To select an *allActiveUrls* and localized *localization* associated data for the `Brand` entity, use the following query:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Getting code and name of the brand](/documentation/user/en/query/requirements/examples/fetching/associatedDataContent.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetch with named associated data
</NoteTitle>

The query returns the following associated data of the `Brand` entity:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[The result of an entity fetch with named associated data](/documentation/user/en/query/requirements/examples/fetching/associatedDataContent.evitaql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[The result of an entity fetch with named associated data](/documentation/user/en/query/requirements/examples/fetching/associatedDataContent.rest.json.md)</MDInclude>

</LS>

As you can see, the *localization* related data item contains the texts in the English localization thanks
to the `entityLocaleEquals` filter constraint in the query. The *allActiveUrls* is a non-localized related
data item that contains active URL addresses for a particular brand in different languages that could
be used to generate a language selection menu for this brand record.

</Note>

</LS>

<LS to="g">

To fetch entity [associated data](../../use/data-model.md#associated-data),
use the `associatedData` field within an entity object and specify required associated data names as sub-fields.
[Localized associated data](../../use/data-model.md#localized-associated-data) need a *locale context* in the query,
either by using the [`entityLocaleEquals`](../filtering/locale.md#entity-locale-equals) filter constraint or
by explicitly specifying `locale` argument of the `associatedData` field. Using GraphQL aliases, you can fetch the same
associated data in multiple locales in a single query.

To fetch an *allActiveUrls* and localized *localization* associated data for the `Brand` entity, use the following query:

<SourceCodeTabs langSpecificTabOnly>

[Getting code and name of the brand](/documentation/user/en/query/requirements/examples/fetching/associatedDataContent.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetch with named associated data
</NoteTitle>

The query returns the following associated data of the `Brand` entity:

<MDInclude sourceVariable="data.queryBrand.recordPage">[The result of an entity fetch with named associated data](/documentation/user/en/query/requirements/examples/fetching/associatedDataContent.graphql.json.md)</MDInclude>

</Note>

If the locale filter is missing in the query, but you still want to access the localized data, you can specify the `locale` argument
on the `associatedData` field as mentioned above:

<SourceCodeTabs langSpecificTabOnly>

[Getting localized name of the brand](/documentation/user/en/query/requirements/examples/fetching/localizedAssociatedData.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetched with explicit locale
</NoteTitle>

The query returns the following localized associated data of the `Brand` entity:

<MDInclude sourceVariable="data.queryBrand.recordPage">[The result of an entity fetch with localized attributes](/documentation/user/en/query/requirements/examples/fetching/localizedAssociatedData.graphql.json.md)</MDInclude>

If the `locale` argument was not used in the query, accessing the *localization* associated data would return an error.
In the example above, the *localization* associated data is accessible in the Czech locale even though the `entityLocaleEquals` filter
constraint was not used at all.

</Note>

To demonstrate the second scenario, let's say you want to filter a brand that has a Czech localization, but you want to
get Czech, German, and English *localization* associated data values. The following query will do the job:

<SourceCodeTabs langSpecificTabOnly>

[Getting code and name of the brand in multiple locales](/documentation/user/en/query/requirements/examples/fetching/localizedAssociatedDataWithFilter.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetched with multiple locales
</NoteTitle>

The query returns the following localized associated data of the `Brand` entity:

<MDInclude sourceVariable="data.queryBrand.recordPage">[The result of an entity fetch with localized attributes in multiple locales](/documentation/user/en/query/requirements/examples/fetching/localizedAssociatedDataWithFilter.graphql.json.md)</MDInclude>

As you can see the localized associated data are available for the Czech and English locales but not for the German locale.
The entity is still present in the result, because the filter constraint enforces the Czech locale context, which is
satisfied by the entity.

</Note>

</LS>

<LS to="e,j,c,r">

### Associated data content all

```evitaql-syntax
associatedDataContentAll()
```

This constraint is a shorthand for the `associatedDataContent` constraint with all entity associated data defined in
the entity schema. This constraint variant is an alternative to using the SQL wildcard `*` in the `SELECT` clause.

<Note type="warning">

Because the associated data is expected to store large amounts of unstructured data, each of the data is stored as
a separate record. You should always fetch only the associated data you need, as fetching all of it will slow down
the processing of the request. The [`associatedDataContentAll`](#associated-data-content-all) request should only be
used for debugging or exploratory purposes and should not be included in production code.

</Note>

To select all non-localized associated data for the `Brand` entity, use the following query:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Getting code and name of the brand](/documentation/user/en/query/requirements/examples/fetching/associatedDataContentAll.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetch with all the associated data
</NoteTitle>

The query returns the following associated data of the `Brand` entity:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[The result of an entity fetch with all the associated data](/documentation/user/en/query/requirements/examples/fetching/associatedDataContentAll.evitaql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[The result of an entity fetch with all the associated data](/documentation/user/en/query/requirements/examples/fetching/associatedDataContentAll.rest.json.md)</MDInclude>

</LS>

All the localized associated data are missing, because there is no localization context present in the query.

</Note>

</LS>

<LS to="g">

In GraphQL, list the fields you need under `associatedData`. This query requests two non-localized fields
of the `Brand` entity.

<SourceCodeTabs langSpecificTabOnly>

[Fetching non-localized associated data](/documentation/user/en/query/requirements/examples/fetching/associatedDataContentAll.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Fetching non-localized associated data
</NoteTitle>

<MDInclude sourceVariable="data.queryBrand.recordPage">[The result of an entity fetch with all the associated data](/documentation/user/en/query/requirements/examples/fetching/associatedDataContentAll.graphql.json.md)</MDInclude>

</Note>

</LS>

<LS to="e,j,c,r">

## Data in locales

```evitaql-syntax
dataInLocales(
    argument:string*
)
```

<dl>
    <dt>argument:string*</dt>
    <dd>
        zero or more [locales](https://en.wikipedia.org/wiki/IETF_language_tag) in which
        the localized entity or reference localized attributes and entity associated data will be fetched; examples of
        a valid language tags are: `en-US` or `en-GB`, `cs` or `cs-CZ`, `de` or `de-AT`, `de-CH`, `fr` or `fr-CA` etc.
    </dd>
</dl>

An empty list in the Java factory or a bound EvitaQL list requests **all locales**. A null Java array has
this same meaning. In EvitaQL, bind an empty list explicitly; a lone list parameter bound to null is a syntax
error. Use `dataInLocalesAll()` when no selection is needed.
Null locale items are ignored; a list containing only nulls requests all locales.

The `dataInLocales` (<LS to="e,j,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/DataInLocales.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/DataInLocales.cs</SourceClass></LS>)
requirement is used in two scenarios:

1. there is no *locale context* in the filter part of the query, because you don't want to exclude entities without
   the requested locale from the result, but you want to fetch the localized data in one or more languages if they
   are available for the entity or reference
2. there is a *locale context* in the filter part of the query, but you want to fetch the localized data in different
   or additional languages than the one specified in the *locale context*

If the locale filter is missing in the query, but you still want to access the localized data, you can use the following
query:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Getting localized name of the brand](/documentation/user/en/query/requirements/examples/fetching/dataInLocales.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetched with explicit locale
</NoteTitle>

The query returns the following localized attributes of the `Brand` entity:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[The result of an entity fetch with localized attributes](/documentation/user/en/query/requirements/examples/fetching/dataInLocales.evitaql.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[The result of an entity fetch with localized attributes](/documentation/user/en/query/requirements/examples/fetching/dataInLocales.rest.json.md)</MDInclude>

</LS>

If the `dataInLocales` requirement was not used in the query, accessing the *name* attribute would throw an exception.
In the example above, the *name* attribute is accessible in the Czech locale even though the `entityLocaleEquals` filter
constraint was not used at all.

</Note>

To demonstrate the second scenario, let's say you want to filter a brand that has a Czech localization, but you want to
get Czech and English *name* attribute values. The following query will do the job:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Getting code and name of the brand in multiple locales](/documentation/user/en/query/requirements/examples/fetching/dataInLocalesWithFilter.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetched with multiple locales
</NoteTitle>

The query returns the following localized attributes of the `Brand` entity:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[The result of an entity fetch with localized attributes in multiple locales](/documentation/user/en/query/requirements/examples/fetching/dataInLocalesWithFilter.evitaql.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[The result of an entity fetch with localized attributes in multiple locales](/documentation/user/en/query/requirements/examples/fetching/dataInLocalesWithFilter.rest.json.md)</MDInclude>

</LS>

As you can see, the localized attributes are available both for the Czech and English locales.
The entity is still present in the result, because the filter constraint enforces the Czech locale context, which is
satisfied by the entity.

</Note>

</LS>

<LS to="e,j,c,r">

### Data in locales all

```evitaql-syntax
dataInLocalesAll()
```

The `dataInLocalesAll` allows you to retrieve attributes and associated data in all available locales. This is usually
useful in scenarios where you are publishing the data from the primary data source and you need to create/update all
the data in one go. If you are accessing the data as a client application, you will probably always want to fetch
the data in a specific locale, which means you will use the `dataInLocales` requirement with a single locale
or `entityLocaleEquals` filtering constraint instead.

To fetch entity in all locales available, use the following query:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Getting localized name of the brand](/documentation/user/en/query/requirements/examples/fetching/dataInLocalesAll.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetched in all available locales
</NoteTitle>

The query returns the following localized attributes of the `Brand` entity:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[The result of an entity fetch in all available locales](/documentation/user/en/query/requirements/examples/fetching/dataInLocalesAll.evitaql.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[The result of an entity fetch in all available locales](/documentation/user/en/query/requirements/examples/fetching/dataInLocalesAll.rest.json.md)</MDInclude>

</LS>

As you can see, the entity is returned with the Czech and English locales for which the localized attributes or
associated data are available.

</Note>

</LS>

<LS to="g">

In GraphQL, use aliases to request the same attribute in several locales. This query requests the brand name
in Czech, German and English. The German name is unavailable, so `attributesDe` is `null`.

<SourceCodeTabs langSpecificTabOnly>

[Fetching the brand name in several locales](/documentation/user/en/query/requirements/examples/fetching/dataInLocalesAll.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Fetching the brand name in several locales
</NoteTitle>

<MDInclude sourceVariable="data.queryBrand.recordPage">[The result of an entity fetch in all available locales](/documentation/user/en/query/requirements/examples/fetching/dataInLocalesAll.graphql.json.md)</MDInclude>

</Note>

</LS>

## Hierarchy content

<LS to="e,j,c,r">

```evitaql-syntax
hierarchyContent(
    argument:enum(COMPLETE|MATCHING)?,
    requireConstraint:(entityFetch|stopAt)*
)
```

<dl>
    <dt>argument:enum(COMPLETE|MATCHING)?</dt>
    <dd>
        <p>**Default:** `MATCHING`</p>

        <p>
        optional argument that decides what happens to a parent entity whose requested body cannot be fetched;
        the default `MATCHING` cuts the chain just below such a parent, so that every returned parent carries
        the body you asked for, while `COMPLETE` keeps such a parent in the chain as a bodyless pointer and continues
        the traversal above it (see [hierarchy parents behaviour](#hierarchy-parents-behaviour) chapter for more details);
        the argument has no effect unless the `entityFetch` constraint is present, because without it no parent body
        is requested and nothing can fail to be fetched
        </p>
    </dd>
    <dt>requireConstraint:(entityFetch|stopAt)*</dt>
    <dd>
        optional one or more constraints that allow you to define the completeness of the hierarchy entities and
        the scope of the traversed hierarchy tree;
        any or both of the constraints may be present:
        <ul>
            <li>[entityFetch](fetching.md#entity-fetch)</li>
            <li>[stopAt](hierarchy.md#stop-at)</li>
        </ul>
    </dd>
</dl>

The `hierarchyContent` (<LS to="e,j,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/HierarchyContent.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/HierarchyContent.cs</SourceClass></LS>)
requirement allows you to access the information about the hierarchical placement of the entity.

If no additional constraints are specified, entity will contain a full chain of parent primary keys up to the root of
a hierarchy tree. You can limit the size of the chain by using a `stopAt` constraint - for example, if you're only
interested in a direct parent of each entity returned, you can use a `stopAt(distance(1))` constraint. The result is
similar to using a [`parents`](hierarchy.md#parents) constraint, but is limited in that it doesn't provide information
about statistics and the ability to list siblings of the entity parents. On the other hand, it's easier to use - since
the hierarchy placement is directly available in the retrieved entity object.

If you provide a nested [`entityFetch`](#entity-fetch) constraint, the hierarchy information will contain the bodies of
the parent entities in the required width. The [`attributeContent`](#attribute-content) inside the `entityFetch` allows
you to access the attributes of the parent entities, etc. Not every parent is guaranteed to be able to provide the body
you ask for, though - the [hierarchy parents behaviour](#hierarchy-parents-behaviour) argument decides what the chain
looks like when one of them can't.

<Note type="info">

<NoteTitle toggles="true">

##### Which hierarchy is traversed for entities in different scopes?
</NoteTitle>

The direct parent is read from the entity itself, the parents above it from the hierarchy index of the
[scope](../filtering/constant.md#scope) the entity lives in. An entity living in a scope that doesn't index
the hierarchy therefore reports its direct parent only. A query that spans several scopes fetches the hierarchy
placement of every entity in its own scope and needs no `inScope` container for it - only the filter of a `stopAt`
`node` constraint is evaluated in every traversed scope, so an attribute filterable in one scope only must be
wrapped in the [`inScope`](../filtering/behavioral.md#in-scope) container there.

</Note>

To fetch an entity with basic hierarchy information, use the following query:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Getting localized name of the brand](/documentation/user/en/query/requirements/examples/fetching/hierarchyContent.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetched with its hierarchy placement
</NoteTitle>

The query returns the following hierarchy of the `Category` entity:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[The result of an entity fetch with hierarchy placement](/documentation/user/en/query/requirements/examples/fetching/hierarchyContent.evitaql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[The result of an entity fetch with hierarchy placement](/documentation/user/en/query/requirements/examples/fetching/hierarchyContent.rest.json.md)</MDInclude>

</LS>

The `Category` entity is returned with the hierarchy information up to the root of the hierarchy tree.

</Note>

To demonstrate a more complex and useful example let's fetch a product with its category reference and for the category
fetch its full hierarchy placement up to the root of the hierarchy tree with `code` and `name` attributes of these
categories. The query looks like this:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Getting localized name of the brand](/documentation/user/en/query/requirements/examples/fetching/hierarchyContentViaReference.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetched with its hierarchy placement
</NoteTitle>

The query returns the following product with the reference to the full `Category` entity hierarchy chain:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[The result of an entity fetch with hierarchy placement](/documentation/user/en/query/requirements/examples/fetching/hierarchyContentViaReference.evitaql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[The result of an entity fetch with hierarchy placement](/documentation/user/en/query/requirements/examples/fetching/hierarchyContentViaReference.rest.json.md)</MDInclude>

</LS>

This quite complex example uses the [`referenceContent`](#reference-content) requirement that is described in a following
chapter.

</Note>

</LS>

<LS to="g">

To access the information about the hierarchical placement of an entity, use either the `parentPrimaryKey` or the `parents` field (or both).

The `parentPrimaryKey` field returns only the primary key of the direct parent of the entity. If the entity has no parent
(i.e. it's a root entity), the field returns `null`.

The `parents` fields allows you to access the entire chain of parent entities up to the root of a hierarchy tree. Inside
you can use standard entity fields besides the `parents` field for the fetched parent entities. If no additional arguments
are specified the list will contain a entire chain of parent entities up to the root of a hierarchy tree. You can limit the
size of the chain by using a `stopAt` argument - for example, if you're only interested in a direct parent of each entity
returned, you can use a `stopAt: { distance: 1 }` argument. The arguments takes special require constraints to specify
on which node to stop the hierarchy traversal.
The result is similar to using a [`parents`](hierarchy.md#parents) requirement, but is limited in that it doesn't provide
information about statistics and the ability to list siblings of the entity parents. On the other hand, it's easier to
use - since the hierarchy placement is directly available in the retrieved entity object.

Not every parent is guaranteed to be able to provide the body you select, though. The `parents` field ends the chain
below the first parent that can't, so everything it returns carries the requested body; the sibling `parentsComplete`
field returns the very same axis without that cut, reporting such a parent as a bodyless pointer and continuing above
it. See the [hierarchy parents behaviour](#hierarchy-parents-behaviour) chapter for the details.

To fetch an entity with basic hierarchy information, use the following query:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Getting localized name of the brand](/documentation/user/en/query/requirements/examples/fetching/hierarchyContent.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetched with its hierarchy placement
</NoteTitle>

The query returns the following hierarchy of the `Category` entity:

<MDInclude sourceVariable="data.queryCategory.recordPage">[The result of an entity fetch with hierarchy placement](/documentation/user/en/query/requirements/examples/fetching/hierarchyContent.graphql.json.md)</MDInclude>

The `Category` entity is returned with the hierarchy information up to the root of the hierarchy tree.

</Note>

To demonstrate a more complex and useful example let's fetch a product with its category reference and for the category
fetch its full hierarchy placement up to the root of the hierarchy tree with `code` and `name` attributes of these
categories. The query looks like this:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Getting localized name of the brand](/documentation/user/en/query/requirements/examples/fetching/hierarchyContentViaReference.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetched with its hierarchy placement
</NoteTitle>

The query returns the following product with the reference to the full `Category` entity hierarchy chain:

<MDInclude sourceVariable="data.queryProduct.recordPage">[The result of an entity fetch with hierarchy placement](/documentation/user/en/query/requirements/examples/fetching/hierarchyContentViaReference.graphql.json.md)</MDInclude>

This quite complex example uses a [category reference field](#reference-content) that is described in a following
chapter.

</Note>

</LS>

<Note type="info">

<NoteTitle toggles="true">

##### Hierarchy Parents Behaviour
</NoteTitle>

A parent entity may sit in the hierarchy tree and still be unable to provide the body you asked for. There are three
ways this happens:

- the parent holds **no data in the locale the query filters by** - you asked for the English variant of the tree with
  the [`entityLocaleEquals`](../filtering/locale.md#entity-locale-equals) constraint and one of the parent categories
  exists in Czech only;
- the parent **was deleted**, while the entity below it still refers to its primary key;
- the parent primary key **never belonged to an entity** - evitaDB doesn't enforce referential integrity on the parent
  primary key, so an entity may legitimately be created with a parent that is going to be indexed later.

The parent axis is walked from the direct parent upwards, and
<LS to="e,j,c">the first optional argument of the `hierarchyContent` requirement</LS><LS to="r">the `parentsBehaviour`
argument of the `hierarchyContent` requirement</LS><LS to="g">the field you select</LS> decides what the walk does when
it reaches such a parent:

- **MATCHING**: the chain is cut just below that parent - neither it nor anything above it is returned. Every parent you
  receive therefore carries the body you asked for, at the price of the ones you never see.
- **COMPLETE**: every parent is returned. The one that can't provide a body is reported as a bodyless pointer carrying
  nothing but its primary key, and the traversal continues above it. A parent **with** a body may therefore appear above
  a bodyless one, and your code has to be prepared for that.

The last two cases - a deleted parent, and a parent primary key that never belonged to an entity - break the tree at
that point, so there is nothing above the break for evitaDB to reach in the first place. `COMPLETE` then ends the chain
at that bodyless pointer instead of continuing past it, and `MATCHING` ends it just below. The pointer is still worth
having: it tells you the entity's ancestry goes on beyond what evitaDB is able to show you, which is precisely what
`MATCHING` hides.

`MATCHING` is the default, so an existing query keeps returning exactly what it returned before this argument existed.
Reach for `COMPLETE` when you need the parents *above* an unfetchable one - a breadcrumb that has to reach the root even
though one of its nodes isn't translated is the typical case - and be ready to render the bodyless pointers it brings
with it.

The behaviour is defined in terms of the **requested** body, so it decides something only when there is a body to
request. <LS to="e,j,c,r">A `hierarchyContent()` with no nested `entityFetch` constraint</LS><LS to="g">A `parents` or
`parentsComplete` selection that asks for nothing but the primary key</LS> requests no parent body at all, nothing can
fail to be fetched, and the whole chain of parent primary keys the entity has - up to the root, or up to a break in
the tree - is returned under either behaviour.

<LS to="e,j,c">

**A caveat on combining two `hierarchyContent` requirements.** Two `hierarchyContent` requirements in a single
`entityFetch` are reduced to one, and the reduction widens rather than
narrows. The `entityFetchAllContent()` shortcut already contains a bare `hierarchyContent()`, so writing
`entityFetchAllContentAnd(hierarchyContent(stopAt(distance(1))))` produces exactly such a pair - and because an absent
bound is the wider of the two, **the `stopAt(distance(1))` bound is dropped** and the whole parent chain is fetched.
This is the same widening that makes [`attributeContentAll`](#attribute-content-all) swallow an
`attributeContent("code")` written beside it. If you need the bound, don't ask for the full entity content next to it.

The parents behaviour, on the other hand, survives the reduction: a requirement that asks for no parent body states no
preference, so `entityFetchAllContentAnd(hierarchyContent(COMPLETE, entityFetch(attributeContentAll())))` really does
fetch the complete chain. Only when **both** requirements ask for parent bodies and name different behaviours does
the query fail - as it also does when both carry a `stopAt` and the two bounds differ. Neither behaviour is a superset
of the other, so evitaDB refuses to guess which one you meant instead of silently picking one.

</LS>

<LS to="g">

The behaviour isn't spelled out as an argument in GraphQL - each of the two values has a field of its own on
the hierarchical entity object:

- **`parents`** reports the axis under `MATCHING`. Its name, type and arguments are the ones it has always had, and
  the elements it returns are entity objects - but it is now honest about that: where a parent couldn't be materialized
  the list ends there, instead of going on with elements carrying nothing but a primary key.
- **`parentsComplete`** reports the same axis under `COMPLETE`. Because its elements are either an entity or a bodyless
  pointer, the field returns a **union** of the non-hierarchical entity object and a parent-pointer object named after
  the collection - for a `Category` entity these are `NonHierarchicalCategory` and `CategoryCompleteParentPointer` - so
  you select from it with inline fragments and can tell the two apart by `__typename`.

Both fields accept the same `stopAt` argument as before. Selecting both at once is allowed and costs a single fetch, but
the two `stopAt` arguments must then be equal - the server builds one `hierarchyContent` requirement from the union of
the two selection sets, and it refuses to guess which of two different bounds you meant.

</LS>

<LS to="r">

The behaviour is an argument of the `hierarchyContent` requirement, named `parentsBehaviour` in the REST query body and
accepting the `COMPLETE` and `MATCHING` values described above. Which of the two you asked for then decides which
property of the returned entity to read:

- **`parentEntity`** always reports the axis under `MATCHING` - the chain of parent bodies cut below the first parent
  that couldn't be materialized. Its name and meaning are the ones it has always had, and it is now honest about its own
  declared type: whenever parent bodies were requested at all, the chain it carries no longer contains a bodyless
  pointer, where before it could. A `hierarchyContent` that asks for **no** parent body has nothing that can fail and
  reports the whole primary-key chain here, so the property is typed as a `oneOf` of the entity object and a bodyless
  parent pointer named after the collection - `Category` and `CategoryParentPointer` for a `Category` entity. The two
  shapes never mix within one response: whichever of them your requirement produces, the whole chain is made of it.
- **`parentEntityComplete`** reports the same axis under `COMPLETE`, and its elements are typed as a `oneOf` of
  the entity object and a bodyless parent pointer - `Category` and `CategoryCompleteParentPointer`. The property is
  written only when the fetched chain really contains such a pointer; when every parent could be materialized the two
  views are identical and only `parentEntity` is returned.

  The two axes nest through the property they are read from, so they cannot share one pointer object: a
  `CategoryParentPointer` carries `parentEntity` and a `CategoryCompleteParentPointer` carries `parentEntityComplete`.
  Both pointer objects are closed (`additionalProperties: false`), which is what makes each `oneOf` unambiguous -
  a materialized parent carries a `version` the pointer branch refuses, and a bodyless one lacks the `version`, `scope`
  and locale properties the entity branch requires.

Watch out for the shape a `MATCHING` cut takes when it is the **direct parent** that can't provide a body: the cut then
yields nothing at all, and `parentEntity` is **absent from the response entirely** - the same as for a root entity that
genuinely has no parent. If you need to tell those two apart, or need the parents above the direct one, read the chain
through `parentEntityComplete`.

</LS>

</Note>

## Price content

<LS to="e,j,c,r">

```evitaql-syntax
priceContent(
    argument:enum(NONE|RESPECTING_FILTER|ALL),
    argument:string*
)
```

<dl>
    <dt>argument:enum(NONE|RESPECTING_FILTER|ALL)</dt>
    <dd>
        optional argument of type <LS to="e,j,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/PriceContentMode.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/PriceContentMode.cs</SourceClass></LS>
        enum allowing you to specify whether to fetch all, selected or no price records for the entity:

        - **NONE**: no prices will be fetched for the entity (even if the filter contains a price constraint)
        - **RESPECTING_FILTER**: only a prices in price lists selected by a filter constraint will be fetched
        - **ALL**: all prices of the entity will be fetched (regardless of the price constraint in a filter)

    </dd>
    <dt>argument:string*</dt>
    <dd>
        optional one or more string arguments representing price list names to add to the list of price lists passed in
        a filter price constraint, which together form a set of price lists for which to fetch prices for the entity
    </dd>
</dl>

The `priceContent` (<LS to="e,j,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/PriceContent.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/PriceContent.cs</SourceClass></LS>)
requirement allows you to access the information about the prices of the entity.

If the `RESPECTING_FILTER` mode is used, the `priceContent` requirement will only retrieve the prices selected by
the [`priceInPriceLists`](../filtering/price.md#price-in-price-lists) constraint. If the enum `NONE` is specified, no
prices are returned at all, if the enum `ALL` is specified, all prices of the entity are returned regardless of the
`priceInPriceLists` constraint in the filter (the constraint still controls whether the entity is returned at all).

You can also add additional price lists to the list of price lists passed in the `priceInPriceLists` constraint by
specifying the price list names as string arguments to the `priceContent` requirement. This is useful if you want to
fetch non-indexed prices of the entity that cannot (and are not intended to) be used to filter the entities, but you
still want to fetch them to display in the UI for the user.

<LS to="r">

For entities that have either `LOWEST_PRICE` or `SUM` inner record handling, the `multiplePricesForSaleAvailable` 
property is returned, indicating whether there are multiple _unique_ prices for sale (grouped by the `innerRecordId`). 
It is important to note that it doesn't simply return the count of all prices for sale.
Instead, it uses the [`priceType`](../requirements/price.md#price-type) constraint to determine the uniqueness of each
price value. This means that even if there are, say, 3 prices for sale, but they all have the same value, this property
will return `false`. This is especially useful for the
UI to determine whether to display a price range or just a single price without having to fetch all prices for sale.

</LS>

To get an entity with prices that you filter by, use the following query:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Getting entity with prices and reference price](/documentation/user/en/query/requirements/examples/fetching/priceContent.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetched with its selected prices
</NoteTitle>

The query returns the following list of prices of the `Product` entity:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[The result of an entity fetched with its selected prices](/documentation/user/en/query/requirements/examples/fetching/priceContent.evitaql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[The result of an entity fetched with its selected prices](/documentation/user/en/query/requirements/examples/fetching/priceContent.rest.json.md)</MDInclude>

</LS>

As you can see, the prices for the filtered price lists *employee-basic-price* and *basic* are returned. This query is
equivalent to using the [`priceContentRespectingFilter`](#price-content-respecting-filter) alias.

</Note>

### Price content respecting filter

```evitaql-syntax
priceContentRespectingFilter(
    argument:string*
)
```

<dl>
    <dt>argument:string*</dt>
    <dd>
        optional one or more string arguments representing price list names to add to the list of price lists passed in
        a filter price constraint, which together form a set of price lists for which to fetch prices for the entity
    </dd>
</dl>

The `priceContentRespectingFilter` (<LS to="e,j,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/PriceContent.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/PriceContent.cs</SourceClass></LS>)
requirement allows you to access the information about the prices of the entity. It fetches only the prices selected by
the [`priceInPriceLists`](../filtering/price.md#price-in-price-lists) constraint.

You can also add additional price lists to the list of price lists passed in the `priceInPriceLists` constraint by
specifying the price list names as string arguments to the `priceContent` requirement. This is useful if you want to
fetch non-indexed prices of the entity that cannot (and are not intended to) be used to filter the entities, but you
still want to fetch them to display in the UI for the user.

This requirement is only a variation of the generic [`priceContent`](#price-content) requirement.

To get an entity with prices that you filter by and a *reference* price on top of it, use the following query:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Getting entity with filtered prices and reference price](/documentation/user/en/query/requirements/examples/fetching/priceContentRespectingFilter.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetched with its selected prices and reference price
</NoteTitle>

The query returns the following list of prices of the `Product` entity:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[The result of an entity fetched with its selected prices and reference price](/documentation/user/en/query/requirements/examples/fetching/priceContentRespectingFilter.evitaql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[The result of an entity fetched with its selected prices and reference price](/documentation/user/en/query/requirements/examples/fetching/priceContentRespectingFilter.rest.json.md)</MDInclude>

</LS>

As you can see, the prices for the filtered price lists *employee-basic-price* and *basic* are returned, as well as
the price in the *reference* price lists requested by the `priceContent` requirement.

</Note>

### Price content all

```evitaql-syntax
priceContentAll()
```

The `priceContentAll` (<LS to="e,j,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/PriceContent.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/PriceContent.cs</SourceClass></LS>)
requirement allows you to access all of the entity's price information regardless of the filtering constraints specified
in the query.

This requirement is only a variation of the generic [`priceContent`](#price-content) requirement.

To get an entity with all of the entity's prices, use the following query:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Getting entity with prices and reference price](/documentation/user/en/query/requirements/examples/fetching/priceContentAll.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetched with all its prices
</NoteTitle>

The query returns the following list of prices of the `Product` entity:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[The result of an entity fetched with all its prices](/documentation/user/en/query/requirements/examples/fetching/priceContentAll.evitaql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[The result of an entity fetched with all its prices](/documentation/user/en/query/requirements/examples/fetching/priceContentAll.rest.json.md)</MDInclude>

</LS>

As you can see, all prices of the entity are returned in all available currencies - not only the filtered price lists
*employee-basic-price* and *basic*. Thanks to `priceContentAll` you have an overview of all prices of the entity.

</Note>

</LS>
<LS to="g">

To fetch price information for an entity, there are several different fields available within an entity: `priceForSale`, 
`allPricesForSale`, `multiplePricesForSaleAvailable` and `prices`.
Each has a different purpose and returns different information.

The price object returns various data that can be formatted by the server for you to display to the user. Specifically,
the actual price numbers within the price object can be retrieved formatted according to the specified locale and can even
include the currency symbol. This is controlled by the `formatted` and `withCurrency` arguments on the respective price object fields.
The locale is either resolved from the context of the query
(either from a localized unique attribute in the filter or from the `entityLocaleEquals` constraint in the filter) or can be specified
directly on the parent price field by the `locale` argument.

### Prices for sale

The `priceForSale` field returns a single price object representing the price for sale of the entity.
By default, this price is [computed based on input filter constraints](../filtering/price.md), more specifically:
`priceInPriceLists`, `priceInCurrency` and `priceValidIn`. This is expected to be the most common use case, as
it also filters returned entities by these conditions.

<SourceCodeTabs langSpecificTabOnly>

[Getting entity with price for sale](/documentation/user/en/query/requirements/examples/fetching/priceForSaleField.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetched with its price for sale based on filter constraints
</NoteTitle>

The query returns the following price for sale of the `Product` entity:

<MDInclude sourceVariable="data.queryProduct.recordPage">[The result of an entity fetched with its price for sale](/documentation/user/en/query/requirements/examples/fetching/priceForSaleField.graphql.json.md)</MDInclude>

As you can see, the price for sale matching the filter constraints is returned.

</Note>

Alternatively, if you don't want to filter entities by the price filter constraints, but you still want to compute and fetch
specific price for sale, you can specify which price for sale you want to compute by using the `priceLists`, `currency` and
`validIn`/`validNow` arguments directly on the `priceForSale` field. You can even combine these two approaches,
in which case the arguments on the `priceForSale` fields simply override the corresponding price constraints used in the filter.
Theoretically, you can then filter entities by different price conditions than you use to compute the returned price for sale.

<SourceCodeTabs langSpecificTabOnly>

[Getting entity with price for sale based on custom arguments](/documentation/user/en/query/requirements/examples/fetching/priceForSaleFieldWithArguments.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetched with its price for sale based on custom arguments
</NoteTitle>

The query returns the following price for sale of the `Product` entity:

<MDInclude sourceVariable="data.queryProduct.recordPage">[The result of an entity fetched with its price for sale](/documentation/user/en/query/requirements/examples/fetching/priceForSaleFieldWithArguments.graphql.json.md)</MDInclude>

As you can see, the price for sale matching the custom arguments is returned.

</Note>

Similarly, you can use `allPricesForSale`, which is almost the same as `priceForSale`, but returns all prices for sale
of the entity grouped by the `innerRecordId`. This usually only makes sense for master products with variants 
(i.e. `LOWEST_PRICE` inner record handling) where the master product has prices for all of its variants, where you may 
want to know (and display) prices for sale for each variant (or some kind of range). For the `NONE` inner record handling,
this will always return at most the actual single price for sale. For the `SUM` inner record handling, this will return prices for sale
for each `innerRecordId` in the same way as for the `FIRST_OCCURRENCE`, but the use cases are limited.

The returned list of prices is sorted by the price value from the lowest to the highest depending on the [`priceType`](../requirements/price.md#price-type)
constraint used.

There is also the simpler `multiplePricesForSaleAvailable` field, which returns a boolean indicating whether there are 
multiple _unique_ prices for sale. It is important to note that it doesn't simply return the count of `allPricesForSale`. 
Instead, it uses the [`priceType`](../requirements/price.md#price-type) constraint to determine the uniqueness of each 
price value. This means that even if there are, say, 3 prices for sale, but they all have the same value, this field 
will return `false` (as opposed to `allPricesForSale`, which would return all prices). This is especially useful for the 
UI to determine whether to display a price range or just a single price without having to fetch all prices for sale.

<SourceCodeTabs langSpecificTabOnly>

[Getting entity with all prices for sale](/documentation/user/en/query/requirements/examples/fetching/allPricesForSaleField.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetched with all of its prices for sale based on filter constraints
</NoteTitle>

The query returns the following prices for sale of the `Product` entity:

<MDInclude sourceVariable="data.queryProduct.recordPage">[The result of an entity fetched with all of its prices for sale](/documentation/user/en/query/requirements/examples/fetching/allPricesForSaleField.graphql.json.md)</MDInclude>

As you can see, the price for sale matching the filter constraints is returned, as well as all other prices for sale and
flag indicating that there are multiple prices for sale available.

</Note>

</LS>
<LS to="g,r">

### Price for sale range

When rendering category listings or master-product cards, a typical front store wants to show the canonical selling
price together with a "from / to" span across the variants (e.g. _"iPad 10 — from €479 to €528"_) without paging
through `allPricesForSale` and folding it client-side. Two sibling fields, `priceForSaleMin` and `priceForSaleMax`,
return exactly that pair of bounds — both computed from the same currency / valid-in / price-list filters that produce
`priceForSale`, so all three values are directly comparable.

The semantics depend on the [inner record handling](../filtering/price.md#price-for-sale-selection-in-a-nutshell)
strategy of the entity:

- **`NONE`** — `priceForSaleMin == priceForSaleMax == priceForSale` (a single selling price candidate).
- **`LOWEST_PRICE`** — `priceForSaleMin == priceForSale` (the cheapest per-inner-record selling price),
  `priceForSaleMax` is the most expensive per-inner-record selling price.
- **`SUM`** — `priceForSaleMin` and `priceForSaleMax` are the cheapest and most expensive per-inner-record components;
  `priceForSale` is the cumulated (summed) price across all components.

The bounds reuse the same internal computation as `priceForSale`, so asking for all three siblings on the same entity
costs the same as asking for `priceForSale` alone.

</LS>
<LS to="g">

Both fields accept the same arguments (`priceLists`, `currency`, `validIn`, `validNow`, `locale`) as `priceForSale`;
when omitted, they fall back to the surrounding query's price constraints.

<SourceCodeTabs langSpecificTabOnly>

[Getting entity with price for sale and its variant range](/documentation/user/en/query/requirements/examples/fetching/priceForSaleRangeField.graphql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetched with its price for sale range

</NoteTitle>

The query returns the canonical selling price together with the lowest and highest variant prices:

<MDInclude sourceVariable="data.queryProduct.recordPage">[The result of an entity fetched with its price for sale range](/documentation/user/en/query/requirements/examples/fetching/priceForSaleRangeField.graphql.json.md)</MDInclude>

The bounds reflect the cheapest and most expensive per-variant prices, while `priceForSale` is the resolved selling
price for the master entity itself.

</Note>

</LS>
<LS to="r">

Both fields are emitted alongside `priceForSale` whenever a `priceContent` (e.g. `priceContentRespectingFilter`)
requirement is present in the entity fetch; the bounds reflect the price constraints in the surrounding `filterBy`
clause.

<SourceCodeTabs langSpecificTabOnly>

[Getting entity with price for sale and its variant range](/documentation/user/en/query/requirements/examples/fetching/priceForSaleRangeField.rest)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetched with its price for sale range

</NoteTitle>

The response carries the canonical selling price together with the lowest and highest variant prices as siblings of
`priceForSale`:

<MDInclude sourceVariable="recordPage">[The result of an entity fetched with its price for sale range](/documentation/user/en/query/requirements/examples/fetching/priceForSaleRangeField.rest.json.md)</MDInclude>

The bounds reflect the cheapest and most expensive per-variant prices, while `priceForSale` is the resolved selling
price for the master entity itself.

</Note>

</LS>
<LS to="g">

### Accompanying prices

There may be times when you need not only the concrete [price for sale](#prices-for-sale), but also it's accompanying prices, e.g.
reference price (used only for comparison because it's usually higher than the price for sale). 
This calculation becomes quite complex when we need to handle prices with different inner record handling 
([LOWEST_PRICE, SUM](https://evitadb.io/documentation/query/filtering/price#price-for-sale-selection-in-a-nutshell)).
In such cases, the accompanying prices must correctly reflect the prices for sale for each inner record. Prices can be 
calculated from both indexed and non-indexed price lists. They follow the same [calculation rules](/documentation/user/en/deep-dive/price-for-sale-calculation.md) as the price for sale,
but are calculated only from the entities that are involved in the price for sale calculation.

You can easily calculate these prices with the `accompanyingPrice` field within the `priceForSale` or `allPricesForSale` fields.
This way the requested accompanying price will always refer to the parent price for sale (even a custom one). The only 
possible argument is `priceLists`, which defines for which price lists the accompanying price should be calculated 
(the order of the price lists defines a priority in the same way as for the `priceForSale` and `allPricesForSale` fields).
Other parameters will be inherited from the parent price for sale request.

You may calculate multiple accompanying prices at once, but you must specify the name of each accompanying price in order
to distinguish them one from another.

The following query requests calculation of price for sale as well as a reference price for the calculated price for sale:

Let's demonstrate this principle with a complex example:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Example query to calculate different accompanying prices](/documentation/user/en/query/requirements/examples/fetching/accompanying-price-content.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Results of calculating different accompanying prices

</NoteTitle>

For our example, we selected a product using the `LOWEST_PRICE` inner record handling strategy to calculate the sale price.
We also requested two accompanying prices.

1. the first has no name and no price lists specified, it will be calculated as the `default` accompanying price using the price list sequence defined in the `defaultAccompanyingPriceLists` requirement;
2. the second has the name `special` and uses the price lists `employee-basic-price` and `b2b-basic-price` to calculate the price;

The results of the query that calculates these prices are shown below:

<MDInclude sourceVariable="data.queryProduct.recordPage">[Results of calculating different accompanying prices](/documentation/user/en/query/requirements/examples/fetching/accompanying-price-content.graphql.json.md)</MDInclude>

Because the `LOWEST_PRICE` strategy was used, the sale price is calculated separately for each inner record of the product,
and then the lowest price is selected. Then, the accompanying prices are calculated, but only from prices that share
the same inner record as the sale price.

If the `SUM` strategy was used, the accompanying prices would only be calculated for prices relating to inner records
that are part of the price-for-sale calculation. Therefore, even if there are prices for price lists used in the
`default` or `special` accompanying prices, they would not be part of the `default` or `special` sum price because their
price-for-sale counterpart does not exist.

</Note>

The next query is almost identical to the previous one, except that it calculates all the prices for sale and their reference prices for
inner records:

<SourceCodeTabs langSpecificTabOnly>

[Getting entity with all prices for sale as well as reference prices](/documentation/user/en/query/requirements/examples/fetching/allPricesForSaleFieldWithReferencePrices.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetched with its prices for sale and reference prices
</NoteTitle>

The query returns the following all prices for sale and references price of the `Product` entity:

<MDInclude sourceVariable="data.queryProduct.recordPage">[The result of an entity fetched with its prices for sale and reference prices](/documentation/user/en/query/requirements/examples/fetching/allPricesForSaleFieldWithReferencePrices.graphql.json.md)</MDInclude>

As you can see, the prices for sale as well as custom reference prices are returned.

</Note>

### Prices

The `prices` field returns all prices of the entity. Both indexed and non-indexed.

<SourceCodeTabs langSpecificTabOnly>

[Getting entity with all prices](/documentation/user/en/query/requirements/examples/fetching/pricesField.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetched with all its prices
</NoteTitle>

The query returns the following list of all prices of the `Product` entity:

<MDInclude sourceVariable="data.queryProduct.recordPage">[The result of an entity fetched with all its prices](/documentation/user/en/query/requirements/examples/fetching/pricesField.graphql.json.md)</MDInclude>

As you can see, the price list is returned.

</Note>

However, if you only need a specific list of prices, you can filter the returned prices with `priceLists` and `currency` arguments.
Unlike the other price fields, this field doesn't fall back to data from filter constraints because that would make it
difficult to return all the prices.

<SourceCodeTabs langSpecificTabOnly>

[Getting entity with filtered all prices](/documentation/user/en/query/requirements/examples/fetching/pricesFieldFiltered.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetched with filtered all its prices
</NoteTitle>

The query returns the following list of all prices of the `Product` entity:

<MDInclude sourceVariable="data.queryProduct.recordPage">[The result of an entity fetched with all its prices](/documentation/user/en/query/requirements/examples/fetching/pricesFieldFiltered.graphql.json.md)</MDInclude>

As you can see, the filtered price list is returned.

</Note>

</LS>

## Reference content

<LS to="e,j,c,r">

```evitaql-syntax
referenceContent(
    argument:enum(ANY|EXISTING)?,
    argument:string+,
    filterConstraint:filterBy?,
    orderConstraint:orderBy?,
    requireConstraint:entityFetch?,
    requireConstraint:entityGroupFetch?,
    requireConstraint:(page|strip)?
)
```

<dl>
    <dt>argument:enum(ANY|EXISTING)?</dt>
    <dd>
        <p>**Default:** `ANY`</p>

        <p>
        optional argument, if set to `EXISTING` only existing references to managed entities are returned;
        the default behavior is set to `ANY`, which returns all references set to the entity, regardless of whether 
        they point to to existing or non-existing entities (see [managed references behaviour](#managed-references-behaviour) chapter for more details)
        </p>
    </dd>
    <dt>argument:string+</dt>
    <dd>
        one or more string arguments representing the names of the references to fetch for the entity;
        if more than one name is given in the argument, any corresponding constraints in the same `referenceContent`
        container will apply to all of them;
        if none are given, all references are fetched and any corresponding constraints in the same `referenceContent`
        container will apply to all of them
    </dd>
    <dt>filterConstraint:filterBy?</dt>
    <dd>
        <p>
        optional filter constraint that allows you to filter the references to be fetched for the entity;
        the filter constraint is targeted at the reference attributes, so if you want to filter by properties of the referenced
        entity, you must use the [`entityHaving`](../filtering/references.md#entity-having) constraint
        </p>
        <p>
        the filter is evaluated on each reference of each returned entity on its own and needs no index, see
        [filtering references](#filtering-references)
        </p>
        <p>
        a bare [`entityLocaleEquals`](../filtering/locale.md#entity-locale-equals) in this filter is evaluated against
        the locales of the entity owning the references. An entity without data in that locale gets no references at all,
        while an entity with data in it keeps even the references to entities that have none. To filter the references
        by the locale of the referenced entity, wrap the constraint in `entityHaving`.
        </p>
        <p>
        referenced entity bodies and their ordering use the locale named by an `entityHaving` of this filter that no
        `or`, `not` or `inScope` encloses; group bodies and their ordering use the locale named by such a
        `groupHaving`. A level without its own opinion inherits the reference filter's locale, then the enclosing
        owner's locale. Each body fetch can also use
        [`dataInLocales`](#data-in-locales) to specify which localized data to fetch
        </p>
    </dd>
    <dt>orderConstraint:orderBy?</dt>
    <dd>
        optional ordering constraint that allows you to sort the fetched references; the ordering constraint is targeted
        at the reference attributes, so if you want to order by properties of the referenced entity, you must use the
        [`entityProperty`](../ordering/reference.md#entity-property) constraint
    </dd>
    <dt>requireConstraint:entityFetch?</dt>
    <dd>
        optional requirement constraint that allows you to fetch the referenced entity body; the `entityFetch`
        constraint can contain nested `referenceContent` with an additional `entityFetch` / `entityGroupFetch`
        constraints that allows you to fetch the entities in a graph-like manner to an "infinite" depth
    </dd>
    <dt>requireConstraint:entityGroupFetch?</dt>
    <dd>
        optional requirement constraint that allows you to fetch the referenced entity group body; the `entityGroupFetch`
        constraint can contain nested `referenceContent` with an additional `entityFetch` / `entityGroupFetch`
        constraints that allows you to fetch the entities in a graph-like manner to an "infinite" depth
    </dd>
    <dt>requireConstraint:(page|strip)?</dt>
    <dd>
        optional requirement constraint that allows you to limit the number of returned references if there is
        a large number of them; the `page` constraint allows you to paginate the references, while the `strip`
        constraint allows you specify offset and limit for the returned references
    </dd>
</dl>

An empty list in the Java factory or a bound EvitaQL list requests **all references**. A null Java array has
this same meaning. In EvitaQL, bind an empty list explicitly; a lone list parameter bound to null is a syntax
error. Use `referenceContentAll()` when no selection is needed.
Null name items are rejected by both the Java factory and EvitaQL.
A null scalar reference name is also rejected. The literal `referenceContent()` does not parse.

The `referenceContent` (<LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/ReferenceContent.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/ReferenceContent.cs</SourceClass></LS>)
requirement allows you to access the information about the references the entity has towards other entities (either
managed by evitaDB itself or by any other external system). This variant of `referenceContent` doesn't return
the attributes set on the reference itself - if you need those attributes, use the [`referenceContentWithAttributes`](#reference-content-with-attributes)
variant of it.

</LS>
<LS to="g">

Reference fields allow you to access the information about the references the entity has towards other entities (either
managed by evitaDB itself or by any other external system). However, reference fields are a bit different from the other
entity fields. They are dynamically generated based on the reference schemas, so you can access them directly from
the entity object by a schema-defined name, and also, each reference object has a slightly different structure based on
the specific reference schema.

</LS>

To get an entity with reference to categories and brand, use the following query:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Getting entity category and brand references](/documentation/user/en/query/requirements/examples/fetching/referenceContent.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetched with category and brand references
</NoteTitle>

The returned `Product` entity will contain primary keys of all categories and brand it references:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[The result of an entity fetched with category and brand references](/documentation/user/en/query/requirements/examples/fetching/referenceContent.evitaql.json.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.recordPage">[The result of an entity fetched with category and brand references](/documentation/user/en/query/requirements/examples/fetching/referenceContent.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[The result of an entity fetched with category and brand references](/documentation/user/en/query/requirements/examples/fetching/referenceContent.rest.json.md)</MDInclude>

</LS>

</Note>

#### Referenced entity (group) fetching

In many scenarios, you'll need to fetch not only the primary keys of the referenced entities, but also their bodies and
the bodies of the groups the references refer to. One such common scenario is fetching the parameters of a product:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Getting entity parameter values](/documentation/user/en/query/requirements/examples/fetching/referenceContentBodies.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetched with referenced parameter bodies and group bodies
</NoteTitle>

The returned `Product` entity will contain a list of all parameter codes it references and the code of the group to
which each parameter belongs:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[The result of an entity fetched with referenced parameter bodies and group bodies](/documentation/user/en/query/requirements/examples/fetching/referenceContentBodies.evitaql.json.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.recordPage">[The result of an entity fetched with referenced parameter bodies and group bodies](/documentation/user/en/query/requirements/examples/fetching/referenceContentBodies.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[The result of an entity fetched with referenced parameter bodies and group bodies](/documentation/user/en/query/requirements/examples/fetching/referenceContentBodies.rest.json.md)</MDInclude>

</LS>

The example lists only a *code* attribute for each referenced entity and group for brevity, but you can retrieve any of
their content - associated data, prices, hierarchies, or nested references as well.

</Note>

To demonstrate graph-like fetching of multiple referenced levels, let's fetch a product with its group assignment and
for each group fetch the group's tags and for each tag fetch the tag's category name. The query contains 4 levels of
related entities: product → group → tag → tag category. The query looks like this:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Getting entity groups and their tags](/documentation/user/en/query/requirements/examples/fetching/referenceContentNested.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetched with referenced groups, their tags and tag categories
</NoteTitle>

The returned `Product` entity will contain a list of all groups it references, for each group a list of all its tags and
for each tag its category assignment:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[The result of an entity fetched with referenced parameter bodies and group bodies](/documentation/user/en/query/requirements/examples/fetching/referenceContentNested.evitaql.json.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.recordPage">[The result of an entity fetched with referenced parameter bodies and group bodies](/documentation/user/en/query/requirements/examples/fetching/referenceContentNested.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[The result of an entity fetched with referenced parameter bodies and group bodies](/documentation/user/en/query/requirements/examples/fetching/referenceContentNested.rest.json.md)</MDInclude>

</LS>

The tag category is not an entity managed by evitaDB and that's why we retrieve only its primary key.

</Note>

<LS to="g">

#### Reference attributes fetching

Besides fetching the referenced entity bodies, you can also fetch the attributes set on the reference itself. Attributes
of each reference can be fetched using `attributes` field where all possible attributes of particular reference are
available, similarly to entity attributes.

To obtain an entity with reference to a parameter value that reveals which association defines the unique product-variant
combination and which parameter values are merely informative, use the following query:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Getting entity with references and their attributes](/documentation/user/en/query/requirements/examples/fetching/referenceContentWithAttributes.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetched with parameter references and their attributes
</NoteTitle>

The returned `Product` entity will contain references to parameter values and for each of it, it specifies the type
of the relation between the product and the parameter value:

<LS to="g">

<MDInclude sourceVariable="data.queryProduct.recordPage">[The result of an entity fetched with all references](/documentation/user/en/query/requirements/examples/fetching/referenceContentWithAttributes.graphql.json.md)</MDInclude>

</LS>

As you can see, the *cellular-true*, *display-size-10-2*, *ram-memory-4*, *rom-memory-256* and *color-yellow* parameter
values define the product variant, while the other parameters only describe the additional properties of the product.

</Note>

</LS>

<LS to="e,j,c,r">

#### Managed References Behaviour

evitaDB is meant to be a secondary database for fast read access, so it doesn't enforce foreign key constraints on
references. This means that you can have references to entities that don't exist in evitaDB - maybe because they will be
indexed later. In certain situations and clients, it may be cumbersome to handle references pointing to non-existent
entities, and that's why you can instruct evitaDB to do it for you. If you set the first optional argument of
the `referenceContent` constraint to `EXISTING`, evitaDB will ensure that only references to existing entities are
returned.

Additional filtering of these references is not free, so it's not the default behavior. Even if you fetch the entity to
make some changes to it, you may want to see all references, even those pointing to non-existing entities. Otherwise,
you might send unnecessary upsert mutations to the server.

</LS>

#### Filtering references

Sometimes your entities have a lot of references and you don't need all of them in certain scenarios. In this case, you
can use the filter constraint to filter out the references you don't need.

<Note type="info">

The <LS to="e,j,r,c">`referenceContent`</LS> filter
<LS to="g">on reference fields</LS>
implicitly targets the attributes on the same reference it points to, so you don't need to
specify a [`referenceHaving`](../filtering/references.md#reference-having) constraint. However, if you need to declare
constraints on referenced entity attributes, you must wrap them in the [`entityHaving`](../filtering/references.md#entity-having)
container constraint.

</Note>

For example, your product has got a lot of parameters, but on product detail page you need to fetch only those that are
part of group which contains an attribute *isVisibleInDetail* set to *TRUE*.To fetch only those parameters, use the
following query:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Getting entity parameter values visible on detail page](/documentation/user/en/query/requirements/examples/fetching/referenceContentFilter.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetched with referenced parameter bodies that belong to group visible on detail page
</NoteTitle>

The returned `Product` entity will contain a list of all parameter codes it references and the code of the group to
which each parameter belongs:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[The result of an entity fetched with referenced parameter bodies that belong to group visible on detail page](/documentation/user/en/query/requirements/examples/fetching/referenceContentFilter.evitaql.json.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.recordPage">[The result of an entity fetched with referenced parameter bodies that belong to group visible on detail page](/documentation/user/en/query/requirements/examples/fetching/referenceContentFilter.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[The result of an entity fetched with referenced parameter bodies that belong to group visible on detail page](/documentation/user/en/query/requirements/examples/fetching/referenceContentFilter.rest.json.md)</MDInclude>

</LS>

As you can see only the parameters of the groups having *isVisibleInDetail* set to *TRUE* are returned.

</Note>

<LS to="e,j,c">

The filter is evaluated reference by reference on the entities the query returns: each reference of each returned entity
is judged on its own, by the data of that reference and by the scope and the locales of the entity that owns it. Nothing
is looked up in an index, so the filter works the same way whatever the schema allows the main query to do:

- a reference attribute used in the filter doesn't have to be [filterable or unique](../../use/data-model.md#attributes-unique-filterable-sortable-localized),
- the reference doesn't have to be indexed in the scope the owning entity lives in (or in any scope at all),
- the reference doesn't have to index the `REFERENCED_ENTITY` and `REFERENCED_GROUP_ENTITY` components for the
  `entityHaving` and `groupHaving` constraints to work.

<Note type="info">

<NoteTitle toggles="true">

##### Which constraints can the filter contain?
</NoteTitle>

The filter may combine the [`and`](../filtering/logical.md#and), [`or`](../filtering/logical.md#or) and
[`not`](../filtering/logical.md#not) containers, the `inScope` container, the attribute constraints,
[`entityPrimaryKeyInSet`](../filtering/constant.md#entity-primary-key-in-set),
[`entityLocaleEquals`](../filtering/locale.md#entity-locale-equals), [`entityHaving`](../filtering/references.md#entity-having),
`groupHaving` and one [`scope`](../filtering/constant.md#scope) constraint, at the root of the `filterBy` container or
in `and` there. Any other constraint has no meaning on a single reference and the query is refused with an
`EvitaInvalidUsageException` naming the constraint and the reference - so is a `scope` constraint nested in any other
container, a second `scope` constraint, an attribute that the reference doesn't define, and a range where the lower
bound of an `attributeBetween` is greater than the upper bound. All of that is refused whether or not the returned
entities hold any reference to filter.

The `entityHaving` and `groupHaving` constraints read the referenced entity and the group entity, so the entity types
must be managed by evitaDB, otherwise the query is refused. A filter outside of any `inScope` container is applied to
the references of the entities in all the queried scopes; wrap its part in [`inScope`](../filtering/behavioral.md#in-scope)
to apply it to the references of the entities living in a single scope only. Such a filter is evaluated on
the fetched references themselves and doesn't need the references or their attributes to be indexed in the scope of
their owner - but the referenced entities an `entityHaving` filters by are searched in every scope the owners are
queried in. An `entityHaving` by an attribute filterable in one scope only is therefore refused, unless it names
that scope in its own `scope` constraint, which searches the referenced entities in that scope for the owners of
every scope, or it is wrapped in `inScope`, which applies it to the references of the owners in that scope only.
An ordering of references that aren't indexed in every queried scope is accepted only inside
an [`inScope`](../ordering/behavioral.md#in-scope) container of the ordering.

The referenced entities fetched by `entityFetch` are fetched in the [`scope`](../filtering/constant.md#scope) named
by an `entityHaving` of the filter that no `or`, `not` or `inScope` encloses, and the groups fetched by
`entityGroupFetch` in the `scope` named by such a `groupHaving`. Otherwise they are fetched in the scopes of every way
a reference can pass the filter: the scope each enclosed `entityHaving` (or `groupHaving`) names, and the scopes the
entities owning the references are fetched in for every way that names none. So
`or(entityHaving(and(scope(ARCHIVED), …)), attributeEquals("rank", 1))` fetches the referenced entities in the
archived scope and in the scopes of their owners, and a filter that names no scope for the level fetches them in the
scopes of their owners. A `referenceContent` nested in that `entityFetch` or `entityGroupFetch` filters the
references of the fetched entities, so an `inScope` in its filter may name the scopes they are fetched in - even a
scope the query itself doesn't request - and a scope its own filter names, at its root or in its own `entityHaving`.
Any other scope is refused, whether or not some reference reaches the filter.

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### How are the reference attributes compared, and in which locale?
</NoteTitle>

The reference attributes are compared exactly as an index would compare them: decimal numbers at the number of decimal
places of the attribute schema, strings and dates in their normalized form, localized strings by the collation of the
locale, an array attribute matches when any of its elements does, and a range attribute by its overlap with the
requested range.

A localized reference attribute is read in the reference filter's own locale. This level excludes opinions inside
`entityHaving` and `groupHaving`, which belong to the referenced entity and group respectively. Equal
`entityLocaleEquals` opinions may repeat within one level; different opinions at that level are refused.

Without its own opinion, the reference filter inherits the resolved locale of its immediately enclosing owner body.
A nested entity or group opinion does not choose the locale of the reference attributes. If no locale is resolved,
the query is refused unless the attribute is unique across all locales.

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### What happens to the references to missing entities or groups?
</NoteTitle>

When the `referenceContent` has a filter, only the references to entities that exist in the queried scopes or in a
scope the filter names (and in the required locale, if the entity type has localized data) can match; a reference to a
missing entity is not returned.
A reference to a group that doesn't exist or was removed has no group, and `groupHaving` doesn't match it.

</Note>

</LS>

#### Ordering references

By default, the references are ordered by the primary key of the referenced entity. If you want to order the references
by a different property - either the attribute set on the reference itself or the property of the referenced entity -
you can use the order constraint inside the `referenceContent` requirement.

Each ordering in the `orderBy` ranks the references that have a value for it. A reference without one - the
attribute is not set on it, the referenced entity or its group lacks the ordered property, or a `Predecessor` /
`ReferencedEntityPredecessor` attribute gives it no place in the chain - passes to the next ordering, and the
references no ordering ranks come last, in ascending referenced primary key order.

An [`inScope`](../ordering/behavioral.md#in-scope) ordering applies to the references of owners in the named scope.
The references of other owners pass to the next ordering in the same `orderBy`, with ascending referenced primary
key as the final fallback. When combining `entityGroupProperty` and `entityProperty`, put `entityGroupProperty` first
and put both in the same `inScope` container or leave both unwrapped.

<Note type="info">

The <LS to="e,j,r,c">`referenceContent`</LS> ordering
<LS to="g">on reference fields</LS> implicitly targets the attributes on the same reference
it points to, so you don't need to specify a [`referenceProperty`](../ordering/reference.md#reference-property) constraint.
However, if you need to declare
constraints on referenced entity attributes, you must wrap them in the [`entityProperty`](../ordering/reference.md#entity-property)
container constraint.

</Note>

Let's say you want your parameters to be ordered by an English name of the parameter. To do this, use the following
query:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Getting entity parameter values ordered by name](/documentation/user/en/query/requirements/examples/fetching/referenceContentOrder.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetched with referenced parameter ordered by name
</NoteTitle>

The returned `Product` entity will contain a list of all parameters in the expected order:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[The result of an entity fetched with referenced parameter ordered by name](/documentation/user/en/query/requirements/examples/fetching/referenceContentOrder.evitaql.json.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.recordPage">[The result of an entity fetched with referenced parameter ordered by name](/documentation/user/en/query/requirements/examples/fetching/referenceContentOrder.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[The result of an entity fetched with referenced parameter ordered by name](/documentation/user/en/query/requirements/examples/fetching/referenceContentOrder.rest.json.md)</MDInclude>

</LS>

</Note>

#### Paging / limiting fetched reference count

By default, all references of the entity with the requested reference name are returned with the entity. If the possible 
number of references is large, you can limit the number of references returned by using [`page`](paging.md#page) or 
[`strip`](paging.md#strip) as the last constraint of the `referenceContent` container and access them in a paginated
manner. You can combine paging with `filterBy` and `orderBy` constraints to your advantage.

<Note type="info">

Avoid fetching too much data if you don't need it; your queries will be faster if you only fetch the data you really 
need. In server/client communication over the network, every byte counts. So if you only need to know if there are 
references of a certain type, use `strip` with `limit: 0` or `page` with `size: 0` to fetch only the number of 
references and avoid fetching the actual data.

</Note>

Let's say you need only to check whether there is any parameter for the product. To do this, use the following query:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Getting entity parameter values count without fetching them](/documentation/user/en/query/requirements/examples/fetching/referenceContentPageEmpty.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetched with parameter count only
</NoteTitle>

The returned `Product` entity will only contain a total number of parameter values and no actual data:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[The result of an entity fetched with parameter count only](/documentation/user/en/query/requirements/examples/fetching/referenceContentPageEmpty.evitaql.json.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.recordPage">[The result of an entity fetched with parameter count only](/documentation/user/en/query/requirements/examples/fetching/referenceContentPageEmpty.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[The result of an entity fetched with parameter count only](/documentation/user/en/query/requirements/examples/fetching/referenceContentPageEmpty.rest.json.md)</MDInclude>

</LS>

</Note>

If the number of possible parameter values is large, you'd better limit the returned count to the size that can actually 
be processed/rendered by the client. In this situation you'd probably want to list the most important ones first, so 
the `orderBy` constraint should be handy:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Getting entity parameter values count without fetching them](/documentation/user/en/query/requirements/examples/fetching/referenceContentPage.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetched with top 3 parameters only
</NoteTitle>

The returned `Product` entity will contain a maximum of 3 parameters and provide access to a total number of parameter values:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[The result of an entity fetched with top 3 parameters only](/documentation/user/en/query/requirements/examples/fetching/referenceContentPage.evitaql.json.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.recordPage">[The result of an entity fetched with top 3 parameters only](/documentation/user/en/query/requirements/examples/fetching/referenceContentPage.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[The result of an entity fetched with top 3 parameters only](/documentation/user/en/query/requirements/examples/fetching/referenceContentPage.rest.json.md)</MDInclude>

</LS>

</Note>

<LS to="e,j,c">

### Reference content all

```evitaql-syntax
referenceContentAll(
    filterConstraint:filterBy?,
    orderConstraint:orderBy?,
    requireConstraint:entityFetch?,
    requireConstraint:entityGroupFetch?,
    requireConstraint:(page|strip)?
)
```

<dl>
    <dt>filterConstraint:filterBy?</dt>
    <dd>
        optional filter constraint that allows you to filter the references to be fetched for the entity;
        the filter constraint is targeted at the reference attributes, so if you want to filter by properties of the referenced
        entity, you must use the [`entityHaving`](../filtering/references.md#entity-having) constraint
    </dd>
    <dt>orderConstraint:orderBy?</dt>
    <dd>
        optional ordering constraint that allows you to sort the fetched references; the ordering constraint is targeted
        at the reference attributes, so if you want to order by properties of the referenced entity, you must use the
        [`entityProperty`](../ordering/reference.md#entity-property) constraint
    </dd>
    <dt>requireConstraint:entityFetch?</dt>
    <dd>
        optional requirement constraint that allows you to fetch the referenced entity body; the `entityFetch`
        constraint can contain nested `referenceContent` with an additional `entityFetch` / `entityGroupFetch`
        constraints that allows you to fetch the entities in a graph-like manner to an "infinite" depth
    </dd>
    <dt>requireConstraint:entityGroupFetch?</dt>
    <dd>
        optional requirement constraint that allows you to fetch the referenced entity group body; the `entityGroupFetch`
        constraint can contain nested `referenceContent` with an additional `entityFetch` / `entityGroupFetch`
        constraints that allows you to fetch the entities in a graph-like manner to an "infinite" depth
    </dd>
    <dt>requireConstraint:(page|strip)?</dt>
    <dd>
        optional requirement constraint that allows you to limit the number of returned references if there is
        a large number of them; the `page` constraint allows you to paginate the references, while the `strip`
        constraint allows you specify offset and limit for the returned references
    </dd>
</dl>

The `referenceContentAll` (<LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/ReferenceContent.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/ReferenceContent.cs</SourceClass></LS>)
is a variation of the [`referenceContent`](#reference-content) requirement that allows you to access the information
about the references the entity has towards other entities (either managed by evitaDB itself or by any other external
system). The `referenceContentAll` is a shortcut that simply targets all references defined for the entity. It can be
used to quickly discover all the possible references of an entity.

For detail information, see the [`referenceContent`](#reference-content) requirement chapter.

To get an entity with all the references available, use the following query:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Getting entity with all references](/documentation/user/en/query/requirements/examples/fetching/referenceContentAll.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetched with all references
</NoteTitle>

The returned `Product` entity will contain primary keys and codes of all its references:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[The result of an entity fetched with all references](/documentation/user/en/query/requirements/examples/fetching/referenceContentAll.evitaql.json.md)</MDInclude>

</LS>

</Note>

</LS>

<LS to="e,j,c,r">

### Reference content with attributes

```evitaql-syntax
referenceContentWithAttributes(
    argument:string*,
    filterConstraint:filterBy?,
    orderConstraint:orderBy?,
    requireConstraint:attributeContent?,
    requireConstraint:entityFetch?,
    requireConstraint:entityGroupFetch?,
    requireConstraint:(page|strip)?
)
```

<dl>
    <dt>argument:string*</dt>
    <dd>
        optional zero or more string arguments representing the names of the references to fetch for the entity;
        if more than one name is given in the argument, any corresponding constraints in the same `referenceContent`
        container will apply to all of them;
        if none are given, all references are fetched and any corresponding constraints in the same `referenceContent`
        container will apply to all of them
    </dd>
    <dt>filterConstraint:filterBy?</dt>
    <dd>
        optional filter constraint that allows you to filter the references to be fetched for the entity;
        the filter constraint is targeted at the reference attributes, so if you want to filter by properties of the referenced
        entity, you must use the [`entityHaving`](../filtering/references.md#entity-having) constraint
    </dd>
    <dt>orderConstraint:orderBy?</dt>
    <dd>
        optional ordering constraint that allows you to sort the fetched references; the ordering constraint is targeted
        at the reference attributes, so if you want to order by properties of the referenced entity, you must use the
        [`entityProperty`](../ordering/reference.md#entity-property) constraint
    </dd>
    <dt>requireConstraint:attributeContent?</dt>
    <dd>
        optional requirement constraint that allows you to limit the set of reference attributes to be fetched;
        if no `attributeContent` constraint is specified, all attributes of the reference will be fetched
    </dd>
    <dt>requireConstraint:entityFetch?</dt>
    <dd>
        optional requirement constraint that allows you to fetch the referenced entity body; the `entityFetch`
        constraint can contain nested `referenceContent` with an additional `entityFetch` / `entityGroupFetch`
        constraints that allows you to fetch the entities in a graph-like manner to an "infinite" depth
    </dd>
    <dt>requireConstraint:entityGroupFetch?</dt>
    <dd>
        optional requirement constraint that allows you to fetch the referenced entity group body; the `entityGroupFetch`
        constraint can contain nested `referenceContent` with an additional `entityFetch` / `entityGroupFetch`
        constraints that allows you to fetch the entities in a graph-like manner to an "infinite" depth
    </dd>
    <dt>requireConstraint:(page|strip)?</dt>
    <dd>
        optional requirement constraint that allows you to limit the number of returned references if there is
        a large number of them; the `page` constraint allows you to paginate the references, while the `strip`
        constraint allows you specify offset and limit for the returned references
    </dd>
</dl>

The `referenceContentWithAttributes` (<LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/ReferenceContent.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/ReferenceContent.cs</SourceClass></LS>)
is a variation of the [`referenceContent`](#reference-content) requirement that allows you to access the information
about the references the entity has towards other entities (either managed by evitaDB itself or by any other external
system) and the attributes set on those references. The `referenceContentWithAttributes` allows you to specify the list
of attributes to fetch, but by default it fetches all attributes on the reference.

For detail information, see the [`referenceContent`](#reference-content) requirement chapter.

To obtain an entity with reference to a parameter value that reveals which association defines the unique product-variant
combination and which parameter values are merely informative, use the following query:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Getting entity with references and their attributes](/documentation/user/en/query/requirements/examples/fetching/referenceContentWithAttributes.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetched with parameter references and their attributes
</NoteTitle>

The returned `Product` entity will contain references to parameter values and for each of it, it specifies the type
of the relation between the product and the parameter value:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[The result of an entity fetched with all references](/documentation/user/en/query/requirements/examples/fetching/referenceContentWithAttributes.evitaql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[The result of an entity fetched with all references](/documentation/user/en/query/requirements/examples/fetching/referenceContentWithAttributes.rest.json.md)</MDInclude>

</LS>

As you can see, the *cellular-true*, *display-size-10-2*, *ram-memory-4*, *rom-memory-256* and *color-yellow* parameter
values define the product variant, while the other parameters only describe the additional properties of the product.

</Note>

</LS>

<LS to="e,j,c">

### Reference content all with attributes

```evitaql-syntax
referenceContentAllWithAttributes(
    filterConstraint:filterBy?,
    orderConstraint:orderBy?,
    requireConstraint:attributeContent?,
    requireConstraint:entityFetch?,
    requireConstraint:entityGroupFetch?,
    requireConstraint:(page|strip)?
)
```

<dl>
    <dt>filterConstraint:filterBy?</dt>
    <dd>
        optional filter constraint that allows you to filter the references to be fetched for the entity;
        the filter constraint is targeted at the reference attributes, so if you want to filter by properties of the referenced
        entity, you must use the [`entityHaving`](../filtering/references.md#entity-having) constraint
    </dd>
    <dt>orderConstraint:orderBy?</dt>
    <dd>
        optional ordering constraint that allows you to sort the fetched references; the ordering constraint is targeted
        at the reference attributes, so if you want to order by properties of the referenced entity, you must use the
        [`entityProperty`](../ordering/reference.md#entity-property) constraint
    </dd>
    <dt>requireConstraint:attributeContent?</dt>
    <dd>
        optional requirement constraint that allows you to limit the set of reference attributes to be fetched;
        if no `attributeContent` constraint is specified, all attributes of the reference will be fetched
    </dd>
    <dt>requireConstraint:entityFetch?</dt>
    <dd>
        optional requirement constraint that allows you to fetch the referenced entity body; the `entityFetch`
        constraint can contain nested `referenceContent` with an additional `entityFetch` / `entityGroupFetch`
        constraints that allows you to fetch the entities in a graph-like manner to an "infinite" depth
    </dd>
    <dt>requireConstraint:entityGroupFetch?</dt>
    <dd>
        optional requirement constraint that allows you to fetch the referenced entity group body; the `entityGroupFetch`
        constraint can contain nested `referenceContent` with an additional `entityFetch` / `entityGroupFetch`
        constraints that allows you to fetch the entities in a graph-like manner to an "infinite" depth
    </dd>
    <dt>requireConstraint:(page|strip)?</dt>
    <dd>
        optional requirement constraint that allows you to limit the number of returned references if there is
        a large number of them; the `page` constraint allows you to paginate the references, while the `strip`
        constraint allows you specify offset and limit for the returned references
    </dd>
</dl>

The `referenceContentAllWithAttributes` (<LS to="e,j,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/ReferenceContent.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/ReferenceContent.cs</SourceClass></LS>)
is a variation of the [`referenceContent`](#reference-content) requirement that allows you to access the information
about the references the entity has towards other entities (either managed by evitaDB itself or by any other external
system) and the attributes set on those references. The `referenceContentAllWithAttributes` allows you to specify the list
of attributes to fetch, but by default it fetches all attributes on the reference. It doesn't allow you to specify
the reference names - because it targets all of them, and so you can specify the constraints and the attributes that are
shared by all of the references. This constraint is only useful in exploration scenarios.

</LS>

For detail information, see the [`referenceContent`](#reference-content) requirement chapter.

<LS to="g">

<Note type="question">

<NoteTitle toggles="true">

##### Need different configurations of the same reference?
</NoteTitle>

If you need different configurations of the same reference, you can leverage [GraphQL aliases](https://graphql.org/learn/queries/#aliases)
to define multiple reference fields with different parameters.

To get media files distinguished by a gallery as separate collections, you can define multiple reference fields with
unique aliases and custom filtering: 

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Example query to request different configurations of the same reference type](/documentation/user/en/query/requirements/examples/fetching/namedReferenceContent.graphql)

</SourceCodeTabs>

This will produce the following result:

<MDInclude sourceVariable="data.listProduct">[The result of an entity fetched with different configurations of the same reference](/documentation/user/en/query/requirements/examples/fetching/namedReferenceContent.graphql.json.md)</MDInclude>

</Note>

</LS>

<LS to="e,j,c,r">

To obtain an entity with all the references and their attributes, use the following query:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Getting entity with all of the references and their attributes](/documentation/user/en/query/requirements/examples/fetching/referenceContentAllWithAttributes.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### The result of an entity fetched with all the references and their attributes
</NoteTitle>

The returned `Product` entity will contain all the references and the attributes set on this relation:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[The result of an entity fetched with all references](/documentation/user/en/query/requirements/examples/fetching/referenceContentAllWithAttributes.evitaql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[The result of an entity fetched with all references](/documentation/user/en/query/requirements/examples/fetching/referenceContentAllWithAttributes.rest.json.md)</MDInclude>

</LS>

</Note>

</LS>

<LS to="e,j,c,r">

## Accompanying price content

```evitaql-syntax
accompanyingPriceContent(
    argument:string?,
    argument:string*
)
```

<dl>
    <dt>argument:string?</dt>
    <dd>
        Optional specification of an accompanying price name that should be used to distinguish this accompanying price
        from others. If not specified, the `default` accompanying price name is used.
    </dd>
    <dt>argument:string*</dt>
    <dd>
        An optional prioritized list of price list names, that should be used to calculate the accompanying price.
        If not specified, the [`defaultAccompanyingPriceLists`](price.md#default-accompanying-price-lists) requirement is used to 
        specify this prioritized list of price lists. Otherwise, an error will occur.
    </dd>
</dl>

The <LS to="j,e,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/AccompanyingPriceContent.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/AccompanyingPriceContent.cs</SourceClass></LS> requirement
defines which other prices should be calculated beside the price for sale. These prices are closely tied to the price for 
sale and cannot be calculated independently. Prices can be calculated from both indexed and non-indexed price lists. They
follow the same [calculation rules](/documentation/user/en/deep-dive/price-for-sale-calculation.md) as the price for sale, 
but are calculated only from the entities that are involved in the price for sale calculation.

You may calculate multiple accompanying prices at once, but you must specify the name of each accompanying price in order
to distinguish them one from another.

<LS to="r">

<Note type="warning">

Right now in the REST API, only one default accompanying price and one custom named accompanying price is supported 
simultaneously due to the JSON query limitations. 
You can check details in [the issue](https://github.com/FgForrest/evitaDB/issues/895#issuecomment-2958723100).

</Note>

</LS>

Let's demonstrate this principle with a complex example:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Example query to calculate different accompanying prices](/documentation/user/en/query/requirements/examples/fetching/accompanying-price-content.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Results of calculating different accompanying prices

</NoteTitle>

For our example, we selected a product using the `LOWEST_PRICE` inner record handling strategy to calculate the sale price.
We also requested two accompanying prices.

1. the first has no name and no price lists specified, it will be calculated as the `default` accompanying price using the price list sequence defined in the `defaultAccompanyingPriceLists` requirement;
2. the second has the name `special` and uses the price lists `employee-basic-price` and `b2b-basic-price` to calculate the price;

The results of the query that calculates these prices are shown below:

<LS to="e,j,c">

<MDInclude>[Results of calculating different accompanying prices](/documentation/user/en/query/requirements/examples/fetching/accompanying-price-content.evitaql.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Results of calculating different accompanying prices](/documentation/user/en/query/requirements/examples/fetching/accompanying-price-content.rest.json.md)</MDInclude>

</LS>

Because the `LOWEST_PRICE` strategy was used, the sale price is calculated separately for each inner record of the product,
and then the lowest price is selected. Then, the accompanying prices are calculated, but only from prices that share 
the same inner record as the sale price.

If the `SUM` strategy was used, the accompanying prices would only be calculated for prices relating to inner records 
that are part of the price-for-sale calculation. Therefore, even if there are prices for price lists used in the 
`default` or `special` accompanying prices, they would not be part of the `default` or `special` sum price because their
price-for-sale counterpart does not exist.

</Note>

</LS>
