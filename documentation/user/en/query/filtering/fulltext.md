---
title: Fulltext filtering
date: '18.11.2026'
perex: |
  Fulltext filtering finds entities by the text a user typed into a search box. The search looks into every place
  of the entity that the schema marks as searchable, tolerates typos and completes the word the user is still typing.
author: 'Ing. Jan Novotný'
proofreading: 'needed'
preferredLang: 'evitaql'
---

<!-- DRAFT QUESTION: the examples on this page are plain fenced blocks that are not executed, because the demo
     dataset has no searchable place yet. Replace them with executable examples once the demo dataset has some. -->

This chapter uses a few terms with a fixed meaning:

- A **searchable place** (or just a *place*) is one piece of entity data that the schema marks as searchable: an
  entity attribute, an associated data item or an attribute of a reference.
- An **analyzer** turns a text into words. The same analyzer processes the stored text when it is indexed and the
  searched text when you query, so both sides are compared in the same form. Depending on its settings, an analyzer
  may lowercase the text, remove diacritics, drop stop words or reduce words to their stems.
- A **processed scope** is a [scope](constant.md#scope) the query asks for. A query without the `scope` constraint
  processes the live scope only.

## Text matches

```evitaql-syntax
textMatches(
    argument:string!,
    filterConstraint:(inAttribute|inAttributeAll|inAssociatedData|inAssociatedDataAll|inReference)*
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        the text to search for, typically the content of a search box; the text is mandatory and must not be blank
    </dd>
    <dt>filterConstraint:(inAttribute|inAttributeAll|inAssociatedData|inAssociatedDataAll|inReference)*</dt>
    <dd>
        optional [place selectors](#place-selectors) that restrict the search to the named places; without any
        selector, every searchable place of the queried collection is searched
    </dd>
</dl>

The
<LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/TextMatches.java</SourceClass></LS>
constraint matches the entities whose searchable places contain **every word** of the searched text. The words do not
have to be in the same place: one word may be found in the name of a product and another one in its description.
The order of the words in the text does not matter.

```evitaql
query(
    collection("Product"),
    filterBy(
        entityLocaleEquals("en"),
        textMatches("black leather jacket")
    ),
    orderBy(
        relevanceText()
    )
)
```

The query returns the products that contain all three words *black*, *leather* and *jacket*. The
[`relevanceText`](../ordering/relevance.md#relevance-text) ordering constraint sorts them from the most relevant
to the least relevant one. Without it, the matched entities are returned in the usual default order.

The constraint combines with other filtering constraints and with the logical containers `and`, `or` and `not` in
the same way as any other constraint.

### Locale is required

The fulltext index is kept separately for each locale. The query must therefore state its locale with the
[`entityLocaleEquals`](locale.md#entity-locale-equals) constraint. A query without the locale is refused:

```plain
Constraint `textMatches` requires the query locale - add `entityLocaleEquals` to the filter, the fulltext index is
kept per locale!
```

### Which places are searched

Without selectors, `textMatches` searches every searchable place of the queried collection in the query locale:

- the searchable attributes of the entity,
- the searchable associated data of the entity,
- the searchable attributes of its references,
- the searchable places of referenced entities, when the reference
  [composes their text](#searching-the-text-of-referenced-entities).

The [place selectors](#place-selectors) restrict the search to some of these places.

### Words, typos and the unfinished last word

The analyzer of each searched place splits the text into words. The search then treats the words in two ways:

- A **finished word** is every word except the last one, and also the last word when a separator such as a space
  or a punctuation mark follows it. A finished word matches the same word in the index. A longer word also matches
  an indexed word that differs by a small number of typos.
- An **unfinished word** is the last word of a text that ends without a separator. The user is probably still
  typing it, so it also matches longer indexed words that begin with it.

For example, the text `blac` matches an entity that contains *blackberry*, while the text `blac ` (with a trailing
space) does not, because the trailing space finishes the word. The text `blakcberry jacxet ` matches an entity that
contains *blackberry jacket*: each word has one typo.

<Note type="info">

The trailing separator is significant. If your application trims the content of the search box, the last word is
always treated as unfinished. Pass the text exactly as the user typed it.

</Note>

The length a word needs to tolerate one or two typos, the shortest unfinished word that is completed, and the other
limits of this behavior are server settings. They are described in the
[fulltext configuration](../../operate/configure.md#fulltext-configuration) chapter.

A few more rules apply to the searched text:

- When the analyzers remove every word of the text, for example because the text consists of stop words only, the
  constraint matches nothing.
- The text may contain at most 255 words. A longer text is refused.
- In Java, the `textMatches` factory method returns `null` for a `null` or blank text, so the constraint is left out
  of the query. An empty search box therefore needs no special handling in the client code.

<!-- DRAFT QUESTION: a word such as `abc123` is split into its letter and number parts and matches by the whole
     word or by any of its parts. The behavior is implemented and tested, but it depends on the analyzer. Should
     this page describe it, or does it belong to the analyzer documentation? -->

## Place selectors

The place selectors restrict a `textMatches` search to some of the searchable places. They are valid only inside
`textMatches`; anywhere else the query is refused.

Selectors combine as a **union**: the search looks into all the places that any of the selectors names. A place
named more than once is searched and scored only once. For example, both of the following constraints search
the attributes `name` and `description`, and they return the same entities with the same relevance:

```evitaql
textMatches("black leather jacket", inAttribute("name", "description"))
```

```evitaql
textMatches("black leather jacket", inAttribute("name"), inAttribute("description"))
```

Selectors may be nested only in the following way:

| Where | Selectors allowed there |
|---|---|
| in `textMatches` | `inAttribute`, `inAttributeAll`, `inAssociatedData`, `inAssociatedDataAll`, `inReference` |
| in `inReference` | `inAttribute`, `inAttributeAll`, `inEntity` |
| in `inEntity` | `inAttribute`, `inAttributeAll`, `inAssociatedData`, `inAssociatedDataAll` |
| in a `textMatches` placed inside `referenceHaving` | `inAttribute`, `inAttributeAll` |

The level decides whose places a selector names. Directly in `textMatches`, `inAttribute("name")` names
an attribute of the queried entity. In `inReference`, it names an attribute of that reference. In `inEntity`, it
names an attribute of the entity the reference points to.

A few more rules hold for the selectors:

- A selector that names a place must name a place that exists and that is searchable in every processed scope.
  Otherwise the query is refused.
- A wildcard selector (`inAttributeAll`, `inAssociatedDataAll`, `inReference` without children, `inEntity` without
  children) may select nothing in some of the processed scopes, but it must select at least one place in one of
  them. All selectors of a `textMatches` together must select at least one place in every processed scope.
- As soon as a `textMatches` has any selector, it no longer searches the text of referenced entities on its own.
  To include it, select it explicitly with [`inReference(..., inEntity(...))`](#in-entity).

<Note type="warning">

<NoteTitle toggles="true">

##### A restricted search may return an entity that the unrestricted search does not

</NoteTitle>

A `textMatches` with selectors behaves exactly as it would on a schema where only the selected places are
searchable. The places you did not select have no influence on the search at all, not even through their analyzers.

You might expect a restricted search to always return a subset of the unrestricted one. That is not guaranteed.
The analyzers of all searched places take part in deciding which words of the text are mandatory and where the text
is split into words. When you leave a place out, its analyzer no longer takes part in that decision. The two
examples below show the difference. The trailing space in the searched texts finishes the last word.

**Example 1: stop words.** A collection has two searchable places:

- the attribute `literal`, whose analyzer lowercases the words and keeps all of them,
- the associated data `body`, whose analyzer lowercases the words and drops the stop word *the*.

An entity has `literal` = *plain* and `body` = *quartz*.

- `textMatches("the quartz ")` does not return the entity. The analyzer of `literal` keeps the word *the*, so
  the word stays mandatory, and the entity does not contain it in any place.
- `textMatches("the quartz ", inAssociatedData("body"))` returns the entity. Only the analyzer of `body` is used.
  It drops the word *the*, so the search asks for *quartz* only.

**Example 2: splitting the text into words.** The attribute `literal` is the same as above. The analyzer of the
associated data `body` removes hyphens from the text before it splits the text into words, and then lowercases
the words. An entity has `body` = *USB-TYPEC*, which is indexed as the single word *usbtypec*.

- `textMatches("USB-TYPEC ")` does not return the entity. The two places disagree on how to prepare the text, so
  the text is split as it was typed, into the words *usb* and *typec*. The entity contains neither of them.
- `textMatches("USB-TYPEC ", inAssociatedData("body"))` returns the entity. Only the analyzer of `body` is used.
  It removes the hyphen first, so the search asks for *usbtypec*.

The same holds for the limit on the number of indexed words that one typed word may expand to through typos and
completion: the places you did not select do not take any of that limit.

A restricted search is sure to return a subset of the unrestricted one only when all searched places share one
analyzer and no typed word reaches that limit.

</Note>

## In attribute

```evitaql-syntax
inAttribute(
    argument:string+
)
```

<dl>
    <dt>argument:string+</dt>
    <dd>
        one or more names of searchable attributes; each name is mandatory and must not be blank
    </dd>
</dl>

```evitaql-syntax
inAttributeAll()
```

The
<LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/AttributeIn.java</SourceClass></LS>
selector restricts the enclosing search to the named searchable attributes of its level: attributes of the queried
entity directly in `textMatches`, attributes of the reference in `inReference`, and attributes of the referenced
entity in `inEntity`.

The `inAttributeAll` form takes no arguments and selects every searchable attribute of its level. The `inAttribute`
form without any name is refused. The selector is never silently left out, because that would widen the search to
every searchable place.

```evitaql
query(
    collection("Product"),
    filterBy(
        entityLocaleEquals("en"),
        textMatches("black leather jacket", inAttribute("name", "description"))
    )
)
```

The query returns the products that contain all three words in the attributes `name` and `description`. A word
found only in another searchable place, for example in the associated data, does not count.

An unknown attribute name and an attribute that is not searchable in every processed scope are both refused.

## In associated data

```evitaql-syntax
inAssociatedData(
    argument:string+
)
```

<dl>
    <dt>argument:string+</dt>
    <dd>
        one or more names of searchable associated data; each name is mandatory and must not be blank
    </dd>
</dl>

```evitaql-syntax
inAssociatedDataAll()
```

The
<LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/AssociatedDataIn.java</SourceClass></LS>
selector restricts the enclosing search to the named searchable associated data of its level: associated data of
the queried entity directly in `textMatches`, and associated data of the referenced entity in `inEntity`.
References have no associated data, so the selector is valid neither directly in `inReference` nor in
a `textMatches` placed inside `referenceHaving`.

The `inAssociatedDataAll` form takes no arguments and selects every searchable associated data item of its level.
The `inAssociatedData` form without any name is refused.

```evitaql
textMatches("black leather jacket", inAttribute("name"), inAssociatedData("description"))
```

The constraint searches the attribute `name` and the associated data `description` together.

## In reference

```evitaql-syntax
inReference(
    argument:string!,
    filterConstraint:(inAttribute|inAttributeAll|inEntity)*
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        the name of the [entity reference](../../use/schema.md#reference) whose places are searched; the name is
        mandatory and must not be blank
    </dd>
    <dt>filterConstraint:(inAttribute|inAttributeAll|inEntity)*</dt>
    <dd>
        optional selectors that restrict the search to some attributes of the reference, or that select places of
        the referenced entity
    </dd>
</dl>

The
<LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/ReferenceIn.java</SourceClass></LS>
selector selects the searchable attributes of the named reference:

- `inReference("brand")` without children selects all searchable attributes of the reference,
- `inReference("brand", inAttribute("label"))` selects only the named attributes of the reference,
- `inReference("brand", inEntity(...))` selects places of the referenced entity and no attribute of the reference
  itself; see [`inEntity`](#in-entity).

Several `inReference` selectors with the same reference name merge their selected places.

```evitaql
textMatches(
    "organic",
    inAttribute("name"),
    inReference("categories", inAttribute("label"))
)
```

The constraint searches the attribute `name` of the queried entity and the attribute `label` of its `categories`
references.

<Note type="info">

With `inReference`, the words of the text are still collected over the whole entity: one word may come from one
reference and another word from a different reference or from another selected place. To require all words
within a single reference, use [`textMatches` inside `referenceHaving`](#text-matches-inside-reference-having).

</Note>

An unknown reference name is refused. A reference that has no searchable attribute in any processed scope is
refused as well when it is selected without `inEntity`.

## In entity

```evitaql-syntax
inEntity(
    filterConstraint:(inAttribute|inAttributeAll|inAssociatedData|inAssociatedDataAll)*
)
```

<dl>
    <dt>filterConstraint:(inAttribute|inAttributeAll|inAssociatedData|inAssociatedDataAll)*</dt>
    <dd>
        optional selectors that restrict the search to some attributes and associated data of the referenced entity
    </dd>
</dl>

The
<LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/EntityIn.java</SourceClass></LS>
selector is valid only in `inReference`. It selects searchable places of the entity the reference points to, and
the matches found there count for the entity that owns the reference.

The enclosing reference must
[compose the text of its referenced entities](#searching-the-text-of-referenced-entities) in every processed scope,
and it must point to an entity collection of the same catalog. Otherwise the query is refused.

- `inEntity()` without children selects exactly the places the search reaches through this reference when it has
  no selectors at all: the searchable attributes and associated data of the referenced entity, and the searchable
  attributes of its references.
- `inEntity(inAttribute("name"))` and the other forms with children select the named attributes and associated data
  of the referenced entity. The attributes of the references of the referenced entity cannot be named; only
  the form without children includes them.

```evitaql
textMatches(
    "samsung",
    inAttribute("name"),
    inReference("brand", inEntity(inAttribute("name")))
)
```

The constraint searches the attribute `name` of the queried entity and the attribute `name` of the entity that
its `brand` reference points to.

The search never continues further than one reference away: the references of the referenced entity are not followed
to their own targets.

## Text matches inside reference having

A `textMatches` placed in the [`referenceHaving`](references.md#reference-having) container searches the searchable
attributes of that reference. Like every other constraint in `referenceHaving`, it describes **a single reference**:
the entity matches when one of its references contains every word of the text. The words may be spread over several
searchable attributes of that one reference.

```evitaql
query(
    collection("Product"),
    filterBy(
        entityLocaleEquals("en"),
        referenceHaving(
            "categories",
            textMatches("winter jackets")
        )
    )
)
```

The query returns the products that have a `categories` reference containing both words *winter* and *jackets* in
its searchable attributes. A product that has the word *winter* on one `categories` reference and the word *jackets*
on another one does not match. The same text in `textMatches("winter jackets", inReference("categories"))` would match
such a product, because there the words are collected over the whole entity.

<!-- DRAFT QUESTION: when an entity has several references of the same name to the SAME target entity (duplicate
     references), the words and the sibling constraints may combine across those duplicates, and a negation may miss
     the entity. The tests pin this as a known limitation. Should the page mention it, and in what words? -->

The following rules apply there:

- Only `inAttribute` and `inAttributeAll` selectors are accepted, and they name attributes of the reference.
  Without a selector, all searchable attributes of the reference are searched.
- The reference must have at least one searchable attribute in every processed scope. Otherwise the query is
  refused.
- Typos and the unfinished last word are handled in the same way as in the entity-level search.

To search the text of the *referenced entity* instead, wrap the constraint in
[`entityHaving`](references.md#entity-having) or [`groupHaving`](references.md#group-having). The search then runs
in the collection of the referenced entity or of the group, with that collection's own searchable places:

```evitaql
referenceHaving(
    "brand",
    entityHaving(
        textMatches("samsung")
    )
)
```

## Searching the text of referenced entities

Users often search for words that are not stored in the entity itself but in an entity it refers to: a product by
the name of its brand, or an article by the text of its content blocks. A reference can make the text of
the referenced entities part of the search. The reference schema declares this with the setting
`searchableThrough(COMPOSITION)`.

<!-- DRAFT QUESTION: the schema documentation has no chapter about `searchable` places, search weights, analyzers
     or `searchableThrough` yet. Link the terms in this section and at the top of the page once it exists. -->

When a reference declares it, a `textMatches` without selectors also searches the searchable places of the entities
that the reference points to, and counts the matches for the entity that owns the reference:

- The words of the text may be spread over the entity's own places and the places of its referenced entities.
- The search goes one reference away only. It does not continue through the references of the referenced entity,
  even when they declare the same setting.
- The matches found in referenced entities take part in the [relevance](../ordering/relevance.md) of the owning
  entity. The reference schema sets how much they count compared to the entity's own places.
- A `textMatches` with selectors searches referenced entities only through
  [`inReference(..., inEntity(...))`](#in-entity).

## Where the constraint cannot be used

evitaDB checks the following rules when it plans the query, before it reads any data. A query that breaks one of
them is always refused, no matter what data the collection holds.

- **Without a locale or a collection.** The query must name its collection and state its locale with
  `entityLocaleEquals`.
- **In a collection that has nothing to search.** The queried collection must have at least one searchable
  attribute or associated data item, or a reference that composes the text of its referenced entities, in every
  processed scope.
- **Inside [`userFilter`](behavioral.md#user-filter), at any depth.** The fulltext search belongs to the mandatory
  part of the filter, so that the facet statistics and histograms describe the search result.
- **Directly inside [`facetHaving`](references.md#facet-having).** A facet is selected by its reference, not by
  searching words. Inside `facetHaving`, the constraint is allowed only within `entityHaving` or `groupHaving`,
  where it searches the facet entity or its group.
- **In the filter of fetched references**, that is in the `filterBy` of the `referenceContent` requirement, unless
  it is wrapped in `entityHaving` or `groupHaving` there.

<!-- DRAFT QUESTION: the last bullet. The refusal of a direct `textMatches` in the `referenceContent` filter is
     tested. That `entityHaving(textMatches(...))` is accepted there is taken from the refusal message and from
     one test that plans such a query; confirm that it is the intended, documented behavior. -->

A `textMatches` placed in the [`having`](hierarchy.md#having), `anyHaving` or `excluding` constraint of a hierarchy
filter is accepted. It decides which nodes of the tree are visible, but it gives no relevance to order by; see
[`relevanceText`](../ordering/relevance.md#relevance-text).
