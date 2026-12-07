---
title: Price ordering
date: '2.7.2023'
perex: |
  Ordering by selling price is one of the basic requirements for e-commerce applications. The price ordering constraint
  allows to sort the output entities by their selling price in ascending or descending order.
author: 'Ing. Jan Novotný'
proofreading: 'done'
preferredLang: 'evitaql'
---

## Price natural

```evitaql-syntax
priceNatural(
    argument:enum(ASC|DESC)
)
```

<dl>
    <dt>argument:enum(ASC|DESC)</dt>
    <dd>
        the ordering direction (ascending or descending), **default value** is `ASC`
    </dd>
</dl>


The <LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/order/PriceNatural.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Order/PriceNatural.cs</SourceClass></LS> constraint
allows output entities to be sorted by their [selling price](../../deep-dive/price-for-sale-calculation.md)
in their natural numeric order. It requires only the order direction and the price constraints in the `filterBy` section
of the query. The price variant (with or without tax) is determined by the [`priceType`](../requirements/price.md#price-type)
requirement of the query (price with tax is used by default). Ordering uses
[amounts indexed](../../deep-dive/price-for-sale-calculation.md#stored-and-indexed-prices) at the schema's
`indexedPricePlaces`.

To sort products by their selling price (currently considering only `basic` price list and `EUR`), we can use
the following query:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[List of products sorted by selling price](/documentation/user/en/query/ordering/examples/price/price-natural.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### List of products sorted by selling price
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[List of products sorted by selling price](/documentation/user/en/query/ordering/examples/price/price-natural.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[List of products sorted by selling price](/documentation/user/en/query/ordering/examples/price/price-natural.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[List of products sorted by selling price](/documentation/user/en/query/ordering/examples/price/price-natural.rest.json.md)</MDInclude>

</LS>

</Note>

## Price discount

```evitaql-syntax
priceDiscount(
    argument:enum(ASC|DESC)?
    argument:string+
)
```

<dl>
    <dt>argument:enum(ASC|DESC)?</dt>
    <dd>
        the ordering direction (ascending or descending), **default value** is `DESC`
    </dd>
    <dt>argument:string+</dt>
    <dd>
        A mandatory specification of one or more price list names in order of priority from most preferred to least
        preferred from which the reference price should be taken into account for the discount calculation.
    </dd>
</dl>


The <LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/order/PriceDiscount.java</SourceClass></LS> constraint
allows output entities to be sorted by the difference between their [selling price](../../deep-dive/price-for-sale-calculation.md)
and any calculated alternative, in their natural numeric order. It requires the definition of the prioritized set 
of price list names that define the rules for calculating the alternative price and optionally the order direction 
(default is `DESC`). The price variant (with or without tax) is determined by the [`priceType`](../requirements/price.md#price-type) 
requirement of the query (price with tax is used by default).

<Note type="info">

<NoteTitle toggles="true">

##### How the discount is calculated?

</NoteTitle>

The engine selects reference prices using the same
[eligibility and price-list rules as for selling prices](../../deep-dive/price-for-sale-calculation.md), with the
list priority supplied to `priceDiscount`. It considers indexed reference prices in the selling currency that are valid
at the query's evaluation time, when specified. Within the first eligible list, the lowest indexed net amount wins,
with ties going to the lower price ID.

The engine subtracts the indexed selling amount from the indexed reference amount in the query's
[price type](../requirements/price.md#price-type). A reference amount at or below the selling amount gives a discount
of zero. The entity reports selling and accompanying prices at full stored precision.

If the reference price is not found, the entity / product is considered not sortable by this constraint and will be 
sorted by the next sort constraint in the query (or by its primary key in ascending order at the end of the list).

###### Lowest price strategy

The `LOWEST_PRICE` strategy is typically used for products that represent several variants. For discount ordering,
the engine selects the variant with the lowest indexed selling amount and looks up the reference on that same
variant. [`priceBetween`](../filtering/price.md#price-between) can match a dearer variant while the discount still
uses the cheapest indexed variant and its reference. Accompanying prices follow the entity's full-precision selection.

###### Sum price strategy

With `SUM`, the engine looks up a reference separately for each component that contributed to the selling total.
A component without an eligible selling price contributes to neither total, even if it has a reference price.
If a selling component has no reference price, its selling price also contributes to the reference total.
At least one selling component must have a reference price for the bundle to be sortable by discount.
Both totals add the individually indexed component amounts.

</Note>

<Note type="warning">

<NoteTitle toggles="true">

##### Do prices have to be indexed to calculate the discount?

</NoteTitle>

Yes, prices must be indexed in the database in order to sort products by discount amount. Non-indexed prices are 
accessible only when the entity body is fetched from disk, which would be very inefficient for sorting large datasets. 
Therefore, even the "non-indexed" prices must be indexed and kept in memory indexes to be able to calculate the discount 
amount in an efficient way.

</Note>

To sort products by their discount amount (i.e. to compare how much discount you'll get with `b2b-basic-price` compared
to `basic` price list and `EUR`), we can use the following query:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[List products with largest discount first](/documentation/user/en/query/ordering/examples/price/price-discount.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### List products with largest discount first
</NoteTitle>

<LS to="e,j">

<MDInclude>[List products with largest discount first](/documentation/user/en/query/ordering/examples/price/price-discount.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[List products with largest discount first](/documentation/user/en/query/ordering/examples/price/price-discount.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[List products with largest discount first](/documentation/user/en/query/ordering/examples/price/price-discount.rest.json.md)</MDInclude>

</LS>

</Note>
