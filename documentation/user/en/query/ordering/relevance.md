---
title: Relevance ordering
date: '18.11.2026'
perex: |
  Relevance ordering sorts the result of a fulltext search so that the entities matching the searched text best come
  first. The query can also say how much a match in each searched place counts.
author: 'Ing. Jan Novotný'
proofreading: 'needed'
preferredLang: 'evitaql'
---

<!-- DRAFT QUESTION: the examples on this page are plain fenced blocks that are not executed, because the demo
     dataset has no searchable place yet. Replace them with executable examples once the demo dataset has some. -->

This chapter builds on the [fulltext filtering](../filtering/fulltext.md) chapter and uses its terms. A *searchable
place* is an entity attribute, an associated data item or a reference attribute that the schema marks as searchable.
The **relevance** of an entity is a score that the [`textMatches`](../filtering/fulltext.md#text-matches) filter
computes for every entity it matches. It says how well the entity matches the searched text.

## Relevance text

```evitaql-syntax
relevanceText(
    orderConstraint:(attributeWeight|associatedDataWeight|referenceWeight)*
)
```

<dl>
    <dt>orderConstraint:(attributeWeight|associatedDataWeight|referenceWeight)*</dt>
    <dd>
        optional [place weights](#place-weights) that replace the search weights from the schema for this ordering
    </dd>
</dl>

The
<LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/order/RelevanceText.java</SourceClass></LS>
constraint sorts the entities matched by the `textMatches` filter of the same query from the most relevant to
the least relevant one.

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

The query returns the products that contain all three words, the best matches first.

<!-- DRAFT QUESTION: how much of the ranking model should this page describe? The tests establish at least these
     facts: an entity matching more words of a split word ranks higher; an exact match of a word ranks above
     a completed or typo-corrected one, even when the latter is in a place with a higher weight; among matches of
     the same quality the place weight and the length of the matched value decide. This draft states none of them. -->

### Where the relevance comes from

A `relevanceText` reads the relevance from these `textMatches` constraints:

- the `textMatches` constraints of the main `filterBy` of the query, including those wrapped in
  [`referenceHaving`](../filtering/references.md#reference-having),
  [`entityHaving`](../filtering/references.md#entity-having) or
  [`groupHaving`](../filtering/references.md#group-having); an entity found through the text of a referenced entity
  or group gets the best relevance among the entities or groups it refers to,
- inside a [`segment`](segment.md#segment), also every `textMatches` of the `entityHaving` filter of that segment.

Some `textMatches` constraints only filter and give no relevance to this ordering:

- a `textMatches` in another segment or in a requirement, for example in the filter of fetched references,
- a `textMatches` negated with `not` directly inside `referenceHaving`, because it selects the entities by
  the references that do *not* contain the text,
- a `textMatches` inside a hierarchy filter, as described below.

Entities without a relevance are not dropped. The constraint passes them on to the next ordering constraint of
the same `orderBy`, or leaves them in the default order after the sorted ones:

- When the query has no scored `textMatches` at all, `relevanceText` sorts nothing and passes every entity on.
  A query that uses the same `orderBy` with and without a searched text therefore stays valid.
- When the filter combines the text with another condition, for example
  `or(textMatches("coffee"), entityPrimaryKeyInSet(1, 2))`, the entities that entered the result only through
  the other condition follow the entities matched by the text.

```evitaql
orderBy(
    relevanceText(),
    attributeNatural("code", DESC)
)
```

With this ordering, the entities matched by the text come first, sorted by relevance. The other entities follow,
sorted by the attribute `code`.

A `textMatches` placed in the [`having`](../filtering/hierarchy.md#having), `anyHaving` or `excluding` constraint
of a hierarchy filter only decides which nodes of the tree are visible, and it computes no relevance. When that is
the only text the `relevanceText` could read, the query is refused:

```plain
Constraint `relevanceText()` text in hierarchy having / anyHaving / excluding filters the tree and is not scored!
```

### Where the constraint can be used

The constraint can be used:

- in the top-level `orderBy` of the query,
- in the `orderBy` of a [`segment`](segment.md#segment),
- in the ordering [`inScope`](behavioral.md#in-scope) container placed in such an `orderBy`.

It cannot be used in the ordering containers that sort by the properties of references or referenced entities:
[`referenceProperty`](reference.md#reference-property), [`entityProperty`](reference.md#entity-property),
[`entityGroupProperty`](reference.md#entity-group-property),
[`traverseByEntityProperty`](reference.md#traverse-by-entity-property) and
[`pickFirstByEntityProperty`](reference.md#pick-first-by-entity-property). It also cannot be used in the `orderBy`
of the `referenceContent` requirement. Such a query is refused:

```plain
Constraint `relevanceText()` can only be used in the top-level `orderBy` or inside `segment`!
```

### Scopes

When the query processes several [scopes](../filtering/constant.md#scope), `relevanceText` sorts the entities of
all of them into one sequence. Inside the ordering [`inScope`](behavioral.md#in-scope) container, it sorts only
the entities of that scope:

```evitaql
orderBy(
    inScope(LIVE, relevanceText())
)
```

With this ordering, the live entities come first, sorted by relevance. The archived entities follow in the default
order.

## Place weights

Every searchable place has a **search weight** in the schema. The weight says how much a match in that place counts
in the relevance: a match in a place with a higher weight makes the entity more relevant than the same match in
a place with a lower weight.

The place weights let a single query replace these schema weights. They are children of `relevanceText`, and they
affect only the order of the entities, never which entities the query returns. The places that the `relevanceText`
gives no weight keep their weights from the schema.

```evitaql
query(
    collection("Product"),
    filterBy(
        entityLocaleEquals("en"),
        textMatches("black leather jacket")
    ),
    orderBy(
        relevanceText(
            attributeWeight("name", 3),
            associatedDataWeight("description", 0.5),
            referenceWeight(
                "brand",
                entityWeight(attributeWeight("name", 2))
            )
        )
    )
)
```

The query sorts the products by relevance. For this ordering, a match in the attribute `name` has the weight 3,
a match in the associated data `description` has the weight 0.5, and a match in the attribute `name` of the brand
that the product refers to has the weight 2.

The weight constraints may be nested only in the following way. Anywhere else the query is refused.

| Where | Weights allowed there |
|---|---|
| in `relevanceText` | `attributeWeight`, `associatedDataWeight`, `referenceWeight` |
| in `referenceWeight` | `attributeWeight`, `entityWeight` |
| in `entityWeight` | `attributeWeight`, `associatedDataWeight` |

### The value of a weight

A weight is a decimal number. In EvitaQL it is written as an integer or with a decimal point, such as `3` or
`0.5`. In Java it is a `BigDecimal`.

- The weight must not be negative.
- **Zero is allowed.** An entity matched only in a place with the weight zero stays in the result, and that match
  adds nothing to the strength of its relevance.
- The number may have at most 100 significant digits. Its scale, after the trailing zeros are removed, must be
  between -100 and 100. In practice this means that the number must not be absurdly long, large or small.
- The number must fit the range of the single-precision floating-point number evitaDB computes with. A weight
  that is too large, such as the Java value `new BigDecimal("1E+39")`, is refused. So is a weight that is not zero
  but too small to be told apart from zero, such as `new BigDecimal("1E-100")`.
- Numbers that differ only in trailing zeros are the same weight: `2`, `2.0` and `2.00` are equal.

### Rules for all weights

evitaDB checks the following rules when it plans the query, before it reads any data. A query that breaks one of
them is always refused, no matter what data the collection holds.

- **The weighted place must exist and must be searchable** in every scope the `relevanceText` covers. See
  [weights and scopes](#weights-and-scopes) for a way to cover fewer scopes.
- **A place may be given a weight only once** in one `relevanceText`. A second weight for the same place is refused
  even when the number is the same.
- **The weighted place must be searched.** When the query contains a `textMatches`, every weighted place must be
  among the places searched by a `textMatches` this `relevanceText` reads its relevance from. A weight for
  a place that those constraints do not search is refused. For example, a weight for the attribute `name` is refused
  when the only `textMatches` of the query is restricted to other places with
  [selectors](../filtering/fulltext.md#place-selectors).
- When the query contains no `textMatches` anywhere, the weights are only checked against the schema, and they
  order nothing.

<!-- DRAFT QUESTION: the third rule is simplified. The engine also has a middle case: a `relevanceText` that can
     read no scored text itself, while another part of the query (another segment, a requirement) does contain
     a `textMatches`. The weights are then checked against the places searched anywhere in the main filter and in
     the segments. Is the simplified wording enough for the user documentation? -->

### Attribute weight

```evitaql-syntax
attributeWeight(
    argument:string!,
    argument:number!
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        the name of the searchable attribute; the name is mandatory and must not be blank
    </dd>
    <dt>argument:number!</dt>
    <dd>
        the [weight](#the-value-of-a-weight) that replaces the search weight of the attribute
    </dd>
</dl>

The
<LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/order/AttributeWeight.java</SourceClass></LS>
constraint replaces the search weight of one searchable attribute. Its parent decides whose attribute it is:

- directly in `relevanceText`, an attribute of the queried entity,
- in `referenceWeight`, an attribute of that reference,
- in `entityWeight`, an attribute of the entity the reference points to.

```evitaql
relevanceText(
    attributeWeight("name", 2.5),
    referenceWeight("brand", attributeWeight("label", 2))
)
```

### Associated data weight

```evitaql-syntax
associatedDataWeight(
    argument:string!,
    argument:number!
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        the name of the searchable associated data item; the name is mandatory and must not be blank
    </dd>
    <dt>argument:number!</dt>
    <dd>
        the [weight](#the-value-of-a-weight) that replaces the search weight of the associated data item
    </dd>
</dl>

The
<LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/order/AssociatedDataWeight.java</SourceClass></LS>
constraint replaces the search weight of one searchable associated data item. Directly in `relevanceText`,
the associated data belongs to the queried entity. In `entityWeight`, it belongs to the entity the reference points
to. References have no associated data, so the constraint is not valid directly in `referenceWeight`.

```evitaql
relevanceText(
    associatedDataWeight("description", 0.5)
)
```

### Reference weight

```evitaql-syntax
referenceWeight(
    argument:string!,
    orderConstraint:(attributeWeight|entityWeight)+
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        the name of the [entity reference](../../use/schema.md#reference) whose places are given weights; the name
        is mandatory and must not be blank
    </dd>
    <dt>orderConstraint:(attributeWeight|entityWeight)+</dt>
    <dd>
        one or more weights of the attributes of the reference, or of the places of the referenced entity
    </dd>
</dl>

The
<LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/order/ReferenceWeight.java</SourceClass></LS>
constraint groups the weights of the places reached through one reference of the queried entity. It is valid only
directly in `relevanceText`.

- Its `attributeWeight` children replace the search weights of the searchable attributes of the reference. These
  weights also apply to the relevance computed by a
  [`textMatches` inside `referenceHaving`](../filtering/fulltext.md#text-matches-inside-reference-having) of
  the same reference.
- Its `entityWeight` children give weights to the places of the referenced entity.

The reference must exist in the schema of the queried entity, and the container must hold at least one weight.
Several `referenceWeight` constraints with the same reference name combine their weights, but they must not give
a weight to the same place twice.

```evitaql
relevanceText(
    referenceWeight(
        "brand",
        attributeWeight("label", 2),
        entityWeight(attributeWeight("name", 3))
    )
)
```

### Entity weight

```evitaql-syntax
entityWeight(
    orderConstraint:(attributeWeight|associatedDataWeight)+
)
```

<dl>
    <dt>orderConstraint:(attributeWeight|associatedDataWeight)+</dt>
    <dd>
        one or more weights of the attributes and associated data of the referenced entity
    </dd>
</dl>

The
<LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/order/EntityWeight.java</SourceClass></LS>
constraint gives weights to the places of the entity that the enclosing `referenceWeight` points to. It concerns
the places that the query searches because the reference
[composes the text of its referenced entities](../filtering/fulltext.md#searching-the-text-of-referenced-entities).
It is valid only directly in `referenceWeight`, and it must hold at least one weight.

The reference must compose the text of its referenced entities in every scope the `relevanceText` covers, and it
must point to an entity collection of the same catalog. Each weighted place must be searchable in the referenced
collection in every such scope.

<Note type="info">

A weight in `entityWeight` is the **final** weight of the place. Without it, the weight of a place of a referenced
entity is the search weight of that place multiplied by the weight the reference gives to composed text. A weight
in `entityWeight` replaces the whole product, not only one of its two factors.

</Note>

Only the attributes and associated data of the referenced entity can be given a weight. The attributes of
the references of the referenced entity keep their weights.

```evitaql
referenceWeight(
    "brand",
    entityWeight(
        attributeWeight("name", 3),
        associatedDataWeight("description", 0.5)
    )
)
```

### Each relevance text has its own weights

The weights belong to the `relevanceText` that holds them. When a query contains several `relevanceText`
constraints, each of them sorts with its own weights, and they do not have to agree. Two segments can therefore
order the same search result by different weights:

```evitaql
query(
    collection("Product"),
    filterBy(
        entityLocaleEquals("en"),
        textMatches("apple phone")
    ),
    orderBy(
        segments(
            segment(
                orderBy(relevanceText(attributeWeight("name", 5))),
                limit(3)
            ),
            segment(
                orderBy(relevanceText())
            )
        )
    )
)
```

The first three positions go to the products that are the most relevant when a match in the attribute `name` has
the weight 5. The remaining products follow, sorted by the relevance computed with the weights from the schema.

### Weights and scopes

A `relevanceText` covers all the scopes the query processes, unless an ordering
[`inScope`](behavioral.md#in-scope) container around it narrows them to one. Every weighted place must be
searchable in every covered scope. This is the same rule that applies to filterable and sortable attributes.

Suppose the attribute `motto` is searchable in the live scope only and the query processes both the live and
the archived scope. The first ordering below is refused, because the `relevanceText` covers the archived scope,
where `motto` is not searchable. The second ordering is accepted:

```evitaql
orderBy(
    relevanceText(attributeWeight("motto", 3))
)
```

```evitaql
orderBy(
    inScope(LIVE, relevanceText(attributeWeight("motto", 3))),
    inScope(ARCHIVED, relevanceText())
)
```

The refusal names the scopes in which the place is not searchable and ends with the advice
`narrow the ordering with inScope`.
