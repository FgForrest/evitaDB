---
title: Reference filtering
date: '11.5.2026'
perex: |
  Reference filtering is used to filter entities based on their references to other entities in the catalog or
  attributes specified in those relations.
author: 'Ing. Jan Novotný'
proofreading: 'done'
preferredLang: 'evitaql'
---

## Reference having

```evitaql-syntax
referenceHaving(
    argument:string!,
    filterConstraint:any+
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        the name of the [entity reference](../../use/schema.md#reference) that will be subjected to the filtering
        constraints in the second and subsequent arguments
    </dd>
    <dt>filterConstraint:any+</dt>
    <dd>
        one or more filter constraints that must be satisfied by one of the entity references with name specified in
        the first argument
    </dd>
</dl>

The <LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/ReferenceHaving.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Filter/ReferenceHaving.cs</SourceClass></LS> constraint
eliminates entities which has no reference of particular name satisfying set of filtering constraints. You can examine
either the attributes specified on the relation itself, wrap the filtering constraint
in [`entityHaving`](#entity-having) constraint to examine the attributes of the referenced entity,
or in [`groupHaving`](#group-having) constraint to examine the attributes of the group entity associated
with the reference. The constraint is similar to
SQL [`EXISTS`](https://www.w3schools.com/sql/sql_exists.asp) operator.

### How the nested constraints are evaluated

Every constraint nested inside `referenceHaving` describes **a single reference**. An entity matches when at
least one of its references with the given name satisfies all of those constraints at once. This is what the
similarity to the SQL `EXISTS` operator means in practice: the query asks whether such a reference exists, not
whether the entity as a whole has a particular property.

The distinction becomes visible as soon as an entity carries more than one reference of the same name.
Consider a product with two `relatedProducts` references - one whose `category` is `alternativeProduct`, and
another whose `category` is `sparePart`:

- a constraint requiring `category` to equal `alternativeProduct` matches this product, because its first
  reference satisfies it,
- a constraint requiring `category` **not** to equal `alternativeProduct` matches it as well, because its
  second reference satisfies that.

Both answers are correct. The two queries ask about different references of the same product, so there is
nothing contradictory about a product matching both of them.

The same rule governs constraints combined with `and` - all of them must be satisfied by one and the same
reference. A product whose first reference satisfies one condition while a *different* reference satisfies the
other does not match their conjunction. Likewise, [`entityHaving`](#entity-having) and
[`groupHaving`](#group-having) describe the referenced entity and the group of that same single reference.

<Note type="warning">

**Negating inside the constraint differs from negating around it.** Because every nested constraint describes
one reference, a negation placed inside `referenceHaving` asks whether **some** reference fails the condition.
To ask whether **no** reference satisfies it, negate the entire `referenceHaving` constraint instead.

`referenceHaving("relatedProducts", not(attributeEquals("category", "alternativeProduct")))` matches entities
that have at least one related product which is not an alternative product.

`not(referenceHaving("relatedProducts", attributeEquals("category", "alternativeProduct")))` matches entities
that have no related product which is an alternative product.

An entity may match both of these queries, or neither of them.

</Note>

To demonstrate how the `referenceHaving` constraint works, let's query for products that have at least one alternative
product specified. The alternative products are stored in the `relatedProducts` reference on the `Product` entity and
have the `category` attribute set to `alternativeProduct`. There can be different types of related products other than
alternative products, for example spare parts and so on - that's why we need to specify the `category` attribute in
the filtering constraint.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Product with at least one `relatedProducts` reference of `alternativeProduct` category](/documentation/user/en/query/filtering/examples/references/reference-having.evitaql)

</SourceCodeTabs>

Returns the following result:

<Note type="info">

<NoteTitle toggles="true">

##### Products with at least one `relatedProducts` reference of `alternativeProduct` category

</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Products with at least one `relatedProducts` reference of `alternativeProduct` category](/documentation/user/en/query/filtering/examples/references/reference-having.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Products with at least one `relatedProducts` reference of `alternativeProduct` category](/documentation/user/en/query/filtering/examples/references/reference-having.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Products with at least one `relatedProducts` reference of `alternativeProduct` category](/documentation/user/en/query/filtering/examples/references/reference-having.rest.json.md)</MDInclude>

</LS>

</Note>

If we wanted to query for products that have at least one related product reference of any `category` type, we could use
the following simplified query:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Product with at least one `relatedProducts` reference of any category](/documentation/user/en/query/filtering/examples/references/reference-having-any.evitaql)

</SourceCodeTabs>

Which returns the following result:

<Note type="info">

<NoteTitle toggles="true">

##### Products with at least one `relatedProducts` reference of any category

</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Products with at least one `relatedProducts` reference of any category](/documentation/user/en/query/filtering/examples/references/reference-having-any.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Products with at least one `relatedProducts` reference of any category](/documentation/user/en/query/filtering/examples/references/reference-having-any.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Products with at least one `relatedProducts` reference of any category](/documentation/user/en/query/filtering/examples/references/reference-having-any.rest.json.md)</MDInclude>

</LS>

</Note>

Another frequently used use-case is to query for entities that have at least one reference to another entity with
certain primary key. For example, we want to query for products that are related to `brand` with primary key `66465`.
This can be achieved by following query:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Products referencing `brand` of particular primary key](/documentation/user/en/query/filtering/examples/references/reference-having-exact-id.evitaql)

</SourceCodeTabs>

Which returns the following result:

<Note type="info">

<NoteTitle toggles="true">

##### Products with at least one `relatedProducts` reference of any category

</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Products referencing `brand` of particular primary key](/documentation/user/en/query/filtering/examples/references/reference-having-exact-id.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Products referencing `brand` of particular primary key](/documentation/user/en/query/filtering/examples/references/reference-having-exact-id.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Products referencing `brand` of particular primary key](/documentation/user/en/query/filtering/examples/references/reference-having-exact-id.rest.json.md)</MDInclude>

</LS>

</Note>

## Entity having

```evitaql-syntax
entityHaving(
    filterConstraint:any+
)
```

<dl>
    <dt>filterConstraint:any+</dt>
    <dd>
        one or more filter constraints combined with logical AND that must all be satisfied by the same target
        referenced entity of any source entity reference identified by the parent `referenceHaving` constraint
    </dd>
</dl>

The `entityHaving` constraint is used to examine the attributes or other filterable properties of the referenced entity.
It is used mainly within the [`referenceHaving`](#reference-having) or [`facetHaving`](#facet-having) constraint, which
defines the name of the entity reference that identifies the target entity to be subjected to the filtering
restrictions in the `entityHaving` constraint. Several children are combined with logical AND. The filtering constraints for the entity can use the entire
range of [filtering operators](../basics.md#filter-by).

Let's use our previous example to query for products that relate to `brand` with particular attribute `code`:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Products referencing `brand` of with code `apple`](/documentation/user/en/query/filtering/examples/references/entity-having.evitaql)

</SourceCodeTabs>

Which returns the following result:

<Note type="info">

<NoteTitle toggles="true">

##### Products with at least one `relatedProducts` reference of any category

</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Products referencing `brand` of with code `apple`](/documentation/user/en/query/filtering/examples/references/entity-having.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Products referencing `brand` of with code `apple`](/documentation/user/en/query/filtering/examples/references/entity-having.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Products referencing `brand` of with code `apple`](/documentation/user/en/query/filtering/examples/references/entity-having.rest.json.md)</MDInclude>

</LS>

</Note>

## Group having

```evitaql-syntax
groupHaving(
    filterConstraint:any+
)
```

<dl>
    <dt>filterConstraint:any+</dt>
    <dd>
        one or more filter constraints combined with logical AND that must all be satisfied by the same group entity
        of any source entity reference identified by the parent `referenceHaving` constraint
    </dd>
</dl>

The <LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/GroupHaving.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Filter/GroupHaving.cs</SourceClass></LS> constraint
is used to examine the attributes or other filterable properties of the **group entity** associated with a reference.
It is used mainly within the [`referenceHaving`](#reference-having) or [`facetHaving`](#facet-having) constraint, which
defines the name of the entity reference whose group entity is subjected to the filtering restrictions in the
`groupHaving` constraint. The filtering constraints for the group entity are combined with logical AND and can use the entire range
of [filtering operators](../basics.md#filter-by).

This constraint requires the reference to be configured with a group type and to have the `REFERENCED_GROUP_ENTITY`
[indexed component](../../use/schema.md#indexed-components) enabled. The three sibling constraints address different
"layers" of a single reference and can be combined freely inside `referenceHaving`:

| Filter constraint                 | Targets                                  |
|-----------------------------------|------------------------------------------|
| (no wrapper, plain attribute…)    | attributes on the **reference relation** |
| [`entityHaving`](#entity-having)  | attributes on the **referenced entity**  |
| `groupHaving`                     | attributes on the **group entity**       |

In the demo dataset, the `parameterValues` reference points to a `ParameterValue` entity (e.g. *RAM 16 GB*) and is
**grouped** by a `Parameter` entity (e.g. *RAM memory*). To find MacBooks that expose the *RAM memory* parameter at
all — regardless of how much memory each one has — you select the reference by its **group**, not by the individual
parameter values:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[MacBooks whose `parameterValues` reference is grouped by the *RAM memory* parameter](/documentation/user/en/query/filtering/examples/references/group-having.evitaql)

</SourceCodeTabs>

Note how `groupHaving` filters at the **group level** while the sibling `referenceContentWithAttributes` filter at the
fetch level uses `entityHaving` to project the matching individual values back into the result. This pairing —
*"select by group, project by entity"* — is the typical shape of a `groupHaving` query: the example narrows the
result to MacBooks that have at least one `parameterValues` reference whose group entity is the `ram-memory`
parameter, and then for each surviving MacBook fetches only those parameter values whose own code begins with
`ram-memory` (so the response shows the actual memory size without listing every other parameter the product exposes).

<Note type="info">

<NoteTitle toggles="true">

##### MacBooks exposing the *RAM memory* parameter group

</NoteTitle>

<LS to="e,j,c">

<MDInclude>[MacBooks whose `parameterValues` reference is grouped by the *RAM memory* parameter](/documentation/user/en/query/filtering/examples/references/group-having.evitaql.md)</MDInclude>

</LS>

</Note>

## Facet having

```evitaql-syntax
facetHaving(
    argument:string!,
    filterConstraint:any+
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        the name of the [entity reference](../../use/schema.md#reference) that will be subject to the filtering
        constraints in the second and subsequent arguments
    </dd>
    <dt>filterConstraint:any+</dt>
    <dd>
        one or more filter constraints that identify the facet (reference) that must be present on the entities in
        the result set
    </dd>
</dl>

The <LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/FacetHaving.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Filter/FacetHaving.cs</SourceClass></LS> filtering
constraint is typically placed inside the [`userFilter`](behavioral.md#user-filter) constraint container and represents
the user's request to drill down the result set by a particular facet. The `facetHaving` constraint selects facets —
the referenced entities — and returns the entities referencing them, combined by the relations of the facet groups:
by default the selected facets of one group are combined by logical OR and the groups by logical AND, and a negated
group excludes the entities referencing its selected facets (see the
[default reference calculation rules](../requirements/reference.md#default-reference-calculation-rules)). It works in
conjunction with the [`referenceSummary`](../requirements/reference.md#reference-summary) requirement to correctly
calculate the facet statistics and impact predictions.

<Note type="info">

<NoteTitle toggles="true">

##### How the nested constraints select a facet
</NoteTitle>

The nested constraints of `facetHaving` decide which facets are selected, not which references match. This is where
`facetHaving` differs from [`referenceHaving`](#reference-having), whose nested constraints are
[evaluated against each single reference](#how-the-nested-constraints-are-evaluated).

A constraint on a reference attribute is evaluated over all references pointing to the facet together, pooled across
the entities that hold them. `attributeEquals` selects a facet when at least one reference to it carries the value,
and `attributeIsNull` selects a facet when none of the references to it carries the attribute (for a reference that
allows duplicates, the references sharing the same representative attribute values are pooled instead). An entity is
matched through a selected facet whether or not its own reference satisfies the constraint.

Reading the constraints per facet keeps the result consistent with the facet statistics, which are counted per facet.
Use [`referenceHaving`](#reference-having) when the constraint has to hold for the entity's own reference.

A direct `entityLocaleEquals` tests the **owner** of the reference. For example,
`facetHaving('brand', entityLocaleEquals('cs'), entityPrimaryKeyInSet(1))` requires the product to hold Czech data
and to reference brand 1. With only `entityLocaleEquals('cs')`, the product must hold Czech data and reference any
facet of `brand`. Under `or` and `not`, the locale leaf retains its boolean meaning: it does not restrict a sibling
branch of an `or`. The locale is an owner-level opinion; `entityHaving` and `groupHaving` establish independent
entity levels whose opinions flow only down to their children. The filters of `includingChildrenHaving` and
`includingChildrenExcept` also establish a subcategory level: a locale inside them applies to the hierarchy nodes,
leaves the product's locale unchanged, and does not require the product to hold that locale.

Facet counts and impact predictions retain the owner-locale condition when evaluating a facet selection.

When the referenced entity type is not managed by evitaDB, the facets can be selected only by their primary keys and
by the reference attributes, and a nested `entityHaving` makes the query fail.

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Facet groups belong to references
</NoteTitle>

The group of a facet is a property of the reference, not of the facet: each reference names its own group, so one
facet may be referenced under several groups — one product referencing it in group *A*, another one in group *B* or
without a group. A selected facet takes part in every group it is referenced under in the searched scopes, each time
with the entities referencing it under that group, and these groups are combined by their relations like the groups of
any other selected facet. With the default relations, a facet referenced in groups *A* and *B* selected alone matches
only the entities that reference it in both groups. The reference summary lists such a facet in each of its groups:
each of these entries counts the entities that reference the facet under its own group, and the impact of every entry
predicts the same selection. If a facet is meant to act as a single option, reference it under a single group.

A selected facet that no entity of the searched scope references has no reference to take a group from, so it is
a facet without a group there. It matches no entity and follows the relations of the facets without a group: with the
default conjunction between groups it empties the result, with a disjunction it changes nothing, and with a negation
it excludes nothing. The relations of the group the facet has in another scope do not apply. When a query over several
scopes selects the facet once for all of them, the facet takes the groups of every scope that references it. When the
same selection is placed in [`inScope`](behavioral.md#in-scope) containers, each scope composes the facet by its own
groups, so the two queries may return different entities.

Only a nested filter consisting of exactly one `entityPrimaryKeyInSet` — the way a client selects options by their
primary keys — selects a facet that the searched scope does not reference. Any other nested filter (reference
attributes, `entityHaving`, logical containers, a primary key set next to another constraint, or a filter including
the children of hierarchical facets) selects only among the facets that the searched scope references.

</Note>

To demonstrate the cooperation between the `facetHaving` constraint inside `userFilter` and the `referenceSummary`
requirement, let's query for products in category *e-readers* and request the facet summary for reference `brand`.
At the same time, let's pretend that the user has already checked the *amazon* facet:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Facet having example](/documentation/user/en/query/filtering/examples/references/facet-having.evitaql)

</SourceCodeTabs>

As you can see, when the `facetHaving` constraint is detected in the query and the corresponding facet statistics result
is marked as `requested`, our visualizer chooses to display the facet as checked. The other facet option statistics
reflect the fact that the user has already checked the *amazon* facet option and the predicted numbers are changed
accordingly:

| Facet summary without facet requested              | Facet summary after facet requested             |
|----------------------------------------------------|-------------------------------------------------|
| ![Before](assets/facet-having-before.png "Before") | ![After](assets/facet-having-after.png "After") |

<Note type="info">

<NoteTitle toggles="true">

##### The result of facet having filtering constraint

</NoteTitle>

Because the facet summary JSON is quite long and not very readable, we will only show a simplified version of the facet
summary result in this documentation. As you can see, the selected facet is checked and the predicted numbers have
changed accordingly:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.ReferenceSummary">[The result of facet having filtering constraint](/documentation/user/en/query/filtering/examples/references/facet-having.evitaql.string.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.referenceSummary">[The result of facet having filtering constraint](/documentation/user/en/query/filtering/examples/references/facet-having.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude sourceVariable="extraResults.referenceSummary">[The result of facet having filtering constraint](/documentation/user/en/query/filtering/examples/references/facet-having.rest.json.md)</MDInclude>

</LS>

</Note>

### Including children

```evitaql-syntax
includingChildren()
```

The <LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/FacetIncludingChildren.java</SourceClass></LS> 
filtering constraint can only be placed within a `facetHaving` parent constraint and only if the parent constraint refers 
to the hierarchical entity. This constraint will automatically propagate all child entities of any entity that matches
the `facetHaving` constraint to that parent constraint, as if the `facetHaving` contained the children directly.

Let's illustrate this situation with some real data. Imagine you have a category `Laptops` with subcategories `Netbooks`,
`Ultrabooks` and so on:

![Laptops category listing](assets/laptops-category-listing.png "Laptops category listing")

Products can be related to any of these sub-categories, or directly to the `Laptops` category (if they don't match any
of the sub-categories). If you generated a facet summary for the `category` reference, you'd get all the categories with
matching products on the same level. But you may want to visualise the category part of the facet summary as a tree
using the [`hierarchy](../requirements/hierarchy.md#hierarchy-of-reference) requirement. When the user selects one of 
the category options, it should automatically select all subcategories as well, and also change the predicted
[reference statistics](../requirements/reference.md#reference-summary-of-reference) accordingly.

To achieve this, you can use the `includingChildren` constraint within the `facetHaving` constraint. The query is also
restricted to the products of the `ASUS` manufacturer so that the facet summary is not too long:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Facet including children example](/documentation/user/en/query/filtering/examples/references/facet-including-children.evitaql)

</SourceCodeTabs>

| Facet summary without including children requested             | Facet summary after facet including children requested      |
|----------------------------------------------------------------|-------------------------------------------------------------|
| ![Before](assets/facet-including-children-before.png "Before") | ![After](assets/facet-including-children-after.png "After") |

<Note type="info">

<NoteTitle toggles="true">

##### The result of facet having filtering including children constraint

</NoteTitle>

Because the facet summary JSON is quite long and not very readable, we will only show a simplified version of the facet
summary result in this documentation. As you can see, not only the facet `laptops` matched by equals function is checked,
but also all of its children. The predicted numbers have changed accordingly:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.ReferenceSummary">[The result of facet having including children](/documentation/user/en/query/filtering/examples/references/facet-including-children.evitaql.string.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.referenceSummary">[The result of facet having including children](/documentation/user/en/query/filtering/examples/references/facet-including-children.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude sourceVariable="extraResults.referenceSummary">[The result of facet having including children](/documentation/user/en/query/filtering/examples/references/facet-including-children.rest.json.md)</MDInclude>

</LS>

</Note>

### Including children having

```evitaql-syntax
includingChildrenHaving(
    filterConstraint:any+
)
```

<dl>
    <dt>filterConstraint:any+</dt>
    <dd>
        one or more filter constraints that further narrow down the child entities that will be included in 
        the `facetHaving` parent constraint
    </dd>
</dl>

The <LS to="e,j,r,g">
<SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/FacetIncludingChildren.java</SourceClass></LS>
filtering constraint is a specialisation of [`includingChildren`](#including-children) that allows you to restrict
the child entities that are included in the `facetHaving` parent constraint. This can be useful if you are using 
filters in the [`referenceSummary`](../requirements/reference.md#reference-summary-of-reference) and your selection
logic needs to match it.

The child filter resolves its own locale. For example, a product query in English can use
`includingChildrenHaving(entityLocaleEquals('cs'))` to include Czech subcategories while returning English products.
Without a product locale, that child locale leaves the products without a locale. A localized subcategory attribute
filter with no locale of its own inherits the product query's locale.

To better understand how the `includingChildrenHaving` constraint works, let's look at an example (the query is also
restricted to the products of the `ASUS` manufacturer so that the facet summary is not too long):

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Facet including children having example](/documentation/user/en/query/filtering/examples/references/facet-including-children-having.evitaql)

</SourceCodeTabs>

| Facet summary with standard including children requested              | Facet summary with limited facet including children having requested |
|-----------------------------------------------------------------------|----------------------------------------------------------------------|
| ![Before](assets/facet-including-children-having-before.png "Before") | ![After](assets/facet-including-children-having-after.png "After")   |

<Note type="info">

<NoteTitle toggles="true">

##### The result of facet having including children having filtering constraint

</NoteTitle>

Because the facet summary JSON is quite long and not very readable, we will only show a simplified version of the facet
summary result in this documentation. As you can see, not only the `laptops` facet matched by the equals function is 
checked, but also all of its children whose `code` attribute contains the string `books`. The predicted numbers have 
changed accordingly:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.ReferenceSummary">[The result of facet having including children having](/documentation/user/en/query/filtering/examples/references/facet-including-children-having.evitaql.string.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.referenceSummary">[The result of facet having including children having](/documentation/user/en/query/filtering/examples/references/facet-including-children-having.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude sourceVariable="extraResults.referenceSummary">[The result of facet having including children having](/documentation/user/en/query/filtering/examples/references/facet-including-children-having.rest.json.md)</MDInclude>

</LS>

</Note>

### Including children except

```evitaql-syntax
includingChildrenExcept(
    filterConstraint:any+
)
```

<dl>
    <dt>filterConstraint:any+</dt>
    <dd>
        one or more filter constraints that excludes specific child entities from being included in 
        the `facetHaving` parent constraint
    </dd>
</dl>

The <LS to="e,j,r,g">
<SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/FacetIncludingChildrenExcept.java</SourceClass></LS>
filtering constraint is a specialisation of [`includingChildren`](#including-children) and exact opposite to
[`includingChildrenHaving`](#including-children-having)
that allows you to exclude the matched child entities from being included in the `facetHaving` parent constraint.
This can be useful if you are using filters in the
[`referenceSummary`](../requirements/reference.md#reference-summary-of-reference) and your selection logic needs to
match it.

You can also combine the `includingChildrenExcept` constraint with the `includingChildrenHaving` constraint. 
In this case, the `includingChildrenHaving` constraint is evaluated first and the `includingChildrenExcept` constraint 
is applied to the result of the `includingChildrenHaving` constraint.

The exclusion filter has its own subcategory locale level, with the same inheritance as
[`includingChildrenHaving`](#including-children-having). For example,
`includingChildrenExcept(entityLocaleEquals('cs'))` excludes Czech subcategories without changing the product's locale.

To better understand how the `includingChildrenExcept` constraint works, let's look at an example (the query is also
restricted to the products of the `ASUS` manufacturer so that the facet summary is not too long):

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Facet including children except example](/documentation/user/en/query/filtering/examples/references/facet-including-children-except.evitaql)

</SourceCodeTabs>

| Facet summary with standard including children requested              | Facet summary with limited facet including children except requested |
|-----------------------------------------------------------------------|----------------------------------------------------------------------|
| ![Before](assets/facet-including-children-except-before.png "Before") | ![After](assets/facet-including-children-except-after.png "After")   |

<Note type="info">

<NoteTitle toggles="true">

##### The result of facet except including children except filtering constraint

</NoteTitle>

Because the facet summary JSON is quite long and not very readable, we will only show a simplified version of the facet
summary result in this documentation. As you can see, not only the `laptops` facet matched by the equals function is
checked, but also all of its children whose `code` attribute doesn't contain the string `books`. The predicted numbers 
have changed accordingly:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.ReferenceSummary">[The result of facet except including children except](/documentation/user/en/query/filtering/examples/references/facet-including-children-except.evitaql.string.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.referenceSummary">[The result of facet except including children except](/documentation/user/en/query/filtering/examples/references/facet-including-children-except.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude sourceVariable="extraResults.referenceSummary">[The result of facet except including children except](/documentation/user/en/query/filtering/examples/references/facet-including-children-except.rest.json.md)</MDInclude>

</LS>

</Note>

## Histogram having

```evitaql-syntax
histogramHaving(
    argument:string!,
    argument:string?,
    argument:any?,
    argument:any?,
    filterConstraint:groupHaving?
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        the name of the [entity reference](../../use/schema.md#reference) that hosts the histogram to be narrowed
    </dd>
    <dt>argument:string?</dt>
    <dd>
        optional histogram name within the reference; may be omitted (or passed as `null` / empty string) when
        the reference hosts exactly one histogram
    </dd>
    <dt>argument:any?</dt>
    <dd>
        optional inclusive lower bound (`from`) of the range; `null` leaves the range open-ended on the lower side
    </dd>
    <dt>argument:any?</dt>
    <dd>
        optional inclusive upper bound (`to`) of the range; `null` leaves the range open-ended on the upper side;
        at least one of `from` / `to` must be non-null
    </dd>
    <dt>filterConstraint:groupHaving?</dt>
    <dd>
        optional single [`groupHaving`](#group-having) constraint selecting the **group** entity for a grouped
        histogram slot (for example "the `height` parameter" within the `parameterValues` reference); omitted for
        non-grouped slots
    </dd>
</dl>

<Note type="warning">

**Group primary key `0` is reserved.** Reference histograms use the value `0` as a reserved non-grouped sentinel
across the entire subsystem (in `histogramHaving` range maps, in the grouped-vs-non-grouped slot key, and in the
`ResolvedHistogramHaving` carrier). Because evitaDB accepts client-supplied primary keys of any `int` value
(including negatives), you **must not** use `0` as a primary key for any entity that may appear as the **group**
of a reference hosting a histogram. A real group entity with PK `0` will be rejected with an internal error at
query time. Use any non-zero integer (positive or negative) for such entities.

</Note>

The <LS to="e,j,r,g">
<SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/HistogramHaving.java</SourceClass></LS> constraint
filters entities by an inclusive `[from, to]` range on a reference. Use it for slider-driven range selection on
**references** — for example, a product's `parameterValues` reference that hosts one
histogram per parameter (`height`, `weight`, `depth`, …). A single `histogramHaving` identifies one
`(referenceName, histogramName, groupSelector, [from, to])` tuple.

Inside the [`userFilter`](behavioral.md#user-filter) container, `histogramHaving` plays a dual role:

1. it is applied to the filter formula like any other `userFilter` child — the result set is narrowed by the range;
2. as a **range carrier**, it is normally peeled from attribute and reference histogram baselines, so moving one slider
   leaves the `[min, max]` span of sibling sliders intact (see the
   [peel-by-family rule in behavioral filtering](behavioral.md#how-userfilter-shapes-predictions)).

Outside `userFilter`, `histogramHaving` behaves like an equivalent [`referenceHaving`](#reference-having) rewrite —
it narrows the result set and does not participate in histogram baseline relaxation.

In either position, the range determines the `requested` flags for the corresponding reference histogram.

### Expressing independent ranges on the same reference

Two `histogramHaving` siblings inside one `userFilter` express independent per-histogram ranges that are combined as
a logical AND — each slider has its own `(histogramName, groupSelector, from, to)` tuple. The example below narrows
the *e-readers* category to the products that simultaneously fall into the *200–400 g* weight slice **and** the
*6–10 mm* thickness slice. Both sliders point at the same `parameterValues` reference and the same physical
histogram index (`intervalParameterValues`); the **group selector** — an `groupHaving` against the parameter group
entity — is what tells evitaDB which slot (`weight` vs `thickness`) each `histogramHaving` is talking about. The
sibling `referenceSummaryOfReferenceWithHistograms` in `require()` then asks the server to compute one full
histogram per parameter group, and because `histogramHaving` is registered as a *range carrier* inside `userFilter`,
each slider's own `[min, max]` span stays at the span of all *e-readers* in the searched scope, rather than
collapsing to the user's current range:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Two `histogramHaving` siblings on the same reference](/documentation/user/en/query/filtering/examples/references/histogram-having.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### E-readers narrowed by independent weight and thickness sliders

</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Two `histogramHaving` siblings on the same reference](/documentation/user/en/query/filtering/examples/references/histogram-having.evitaql.md)</MDInclude>

</LS>

</Note>