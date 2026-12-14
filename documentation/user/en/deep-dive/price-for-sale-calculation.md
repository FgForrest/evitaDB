---
title: Price for sale computation algorithm
date: '7.11.2023'
perex: |
  Learn how evitaDB selects selling prices by currency, evaluation time and price-list priority. The examples show
  how the engine uses prices to match standard products, products with variants and bundles.
author: 'Ing. Jan Novotný'
proofreading: 'needed'
---

<UsedTerms>
    <h4>Terms used in this document</h4>
    <dl>
        <dt>ERP</dt>
        <dd>
            Enterprise Resource Planning (ERP) is a type of software system that helps organizations automate and manage
            core business processes for optimal performance. ERP software coordinates the flow of data between an 
            organization's business processes, providing a single source of truth and streamlining operations across 
            the enterprise. It's capable of linking a company's financial, supply chain, operations, trading, reporting, 
            manufacturing, and human resources activities on one platform.

            [Read more here](https://en.wikipedia.org/wiki/Enterprise_resource_planning)
        </dd>
        <dt>product</dt>
		<dd>A product is an entity that represents the item sold at an e-commerce store. The products represent the very core of each e-commerce
			application.</dd>	
		<dt>product with variants</dt>
		<dd>A product with a variant is a "virtual product" that cannot be bought directly. A customer must choose one of its variants
			instead. Products with variants are very often seen in e-commerce fashion stores where clothes come in various sizes
			and colors. A single product can have dozens combinations of size and color. If each combination represented standard
			product, a product listing in a category and other places would become unusable.
			In this situation, products with variants become very handy. This &quot;virtual product&quot; can be listed instead of variants
			and a variant selection is performed at the time of placing the goods into the cart. Let's have an example:			
			We have a T-Shirt with a unicorn picture on it. The T-Shirt is produced in different sizes and colors - namely:<br/><br/>
			&ndash; size: S, M, L, XL, XXL<br/>
			&ndash; color: blue, pink, violet<br/><br/>			
			That represents 15 possible combinations (variants). Because we only want a single unicorn T-Shirt in our listings, we
			create a product with variants and enclose all variant combinations to this virtual product.</dd>
		<dt>product set</dt>
		<dd>A product set is a product that consists of several sub products, but is purchased as a whole. A real life example of such
			product set is a drawer - it consists of the body, the door and handles. A customer could even choose which type of doors
			or handles they want in the set - but there always be some defaults.<br/>			
			When displaying and filtering by a product set in the listings on the e-commerce site, we need some price assigned for it
			but there may be a none exact price assigned to the set and the e-commerce owner expects that price would be computed
			as an aggregation of the prices of sub-products. Set the bundle's
			[inner record handling to `SUM`](#product-sets-extension) to calculate a price from its selected components.</dd>
    </dl>

</UsedTerms>

The primary source of pricing information is typically a company's <Term>ERP</Term> system. There is a wide variety of
such <Term>ERP</Term> systems, often specific to the country in which the e-commerce business operates. These systems
have their own ways of modeling and calculating prices, and B2B pricing strategies are sometimes very "creative".

The price calculation logic in evitaDB is designed in a very simple way that supports common pricing mechanisms and
allows adaptation to even uncommon ones.

The structure of the individual price is defined by the
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/PriceContract.java</SourceClass> interface.

The [query](../query/basics.md) allows you to search for prices:

- in a specific currency ([`priceInCurrency`](../query/filtering/price.md#price-in-currency))
- that are valid at a certain time ([`priceValidIn`](../query/filtering/price.md#price-valid-in))
- that belong to some defined sets or price lists to which the end user has
  access ([`priceInPriceLists`](../query/filtering/price.md#price-in-price-lists))

A product query selects products and can also fetch their stored prices. Selling-price selection considers
indexed prices in the requested currency and price lists. When the query supplies an evaluation time, a price
qualifies if its validity window covers that time or it has no validity window. The engine considers
[`priceInPriceLists`](../query/filtering/price.md#price-in-price-lists) in the supplied order. The first eligible
list supplies one selling price for a product with `NONE` handling, regardless of inner record ID. For
`LOWEST_PRICE` and `SUM`, each variant or component has its own selling-price selection.

<Note type="warning">

An entity can hold several prices in one price list and currency with separate validity windows, for example the
current price and a scheduled price change. Without [`priceValidIn`](../query/filtering/price.md#price-valid-in),
all otherwise eligible prices in the first eligible list compete within each variant or component, or across the
entity for `NONE`. In either [price type](../query/requirements/price.md#price-type), the lowest net amount wins,
with ties going to the lower price ID. The entity compares stored amounts and the engine compares indexed amounts.
Specify an evaluation date and time when the intended price depends on validity.

</Note>

A price list named more than once in the [`priceInPriceLists`](../query/filtering/price.md#price-in-price-lists)
constraint keeps the priority of its first position.

<Note type="info">

<NoteTitle toggles="true">

##### What if you need to define validity for the entire price list?

</NoteTitle>

Model price-list validity on separate price-list entities with a filterable `DateTimeRange` validity attribute and a
sortable priority attribute. Query the shopper's price-list entities with
[`attributeInRange`](../query/filtering/range.md#attribute-in-range) on their validity attribute at the evaluation time
and order them by priority with `attributeNatural`. Pass the list names in that order to
[`priceInPriceLists`](../query/filtering/price.md#price-in-price-lists) and use the same evaluation time for
[`priceValidIn`](../query/filtering/price.md#price-valid-in) if the product query also checks price validity.

To cache price lists for an hour, query the lists whose validity overlaps that hour and store them in priority order.
Before each product query, use `isValidFor(OffsetDateTime)` on the cached ranges to select the lists that cover the
evaluation time.

</Note>

You can import existing <Term>ERP</Term> price lists directly. If your <Term>ERP</Term> calculates individual quotes
using pricing rules, evaluate the rules when importing prices and store the results in price lists. The engine can
then select those stored quotes through its price indexes. Group customers by shared pricing rules when possible.

<Note type="warning">

The [Cartesian product](https://en.wikipedia.org/wiki/Cartesian_product) of one million customers and one million
products has one trillion pairs. Storing one quote per pair would require one trillion prices. If customers can share
four discount tiers such as 1%, 2.5%, 5% and 10%, the catalog needs four million tier prices, plus any separate
baseline prices.

</Note>

## Stored and indexed prices

The entity compares amounts at full stored precision when it reports the selling price, accompanying prices and
price range. The [query's price type](../query/requirements/price.md#price-type), with tax by default, determines
which amounts are compared across variants, which amounts define the reported range bounds and which amounts the
query filters and orders by. Query filtering, ordering and price histograms use amounts rounded to the schema's
`indexedPricePlaces`. [`priceBetween`](../query/filtering/price.md#price-between) rounds both bounds half-up to
that precision and compares them inclusively. For example, a stored €10.004 can pass a €10.00 ceiling at two indexed
places. When amounts differ only below that precision, filtering and ordering may use a different price from the one
the entity reports. Set `indexedPricePlaces` high enough for the price comparisons and range bounds your
application needs.

## Model examples for standard cases

All examples use indexed EUR prices shown with tax, two indexed decimal places and UTC evaluation times. Prices
with no stated validity window can be used at any evaluation time.

| Product       | Baseline price | Price list A | Price list B                                               | Price list C |
|---------------|----------------|--------------|------------------------------------------------------------|--------------|
| Honor 10      | €10000         |              | €9000<br/>(valid 1.1.2020 00:00:00 - 31.1.2020 23:59:59)   | €7500        |
| HUAWEI 20 Pro | €12000         | €14000       |                                                            | €8500        |
| iPhone Xs Max | €21000         | €23000       | €19000<br/>(valid 1.1.2020 01:00:00 - 31.1.2020 22:59:59)  |              |

These results are expected for the following queries:

#### First query

- **price lists:** `A`, `Baseline` (argument order controls price list priority)
- **valid in:** `1.11.2020 13:00:00`

**Expected result:**

| Product       | Price for sale |
|---------------|----------------|
| Honor 10      | €10000         |
| HUAWEI 20 Pro | €14000         |
| iPhone Xs Max | €23000         |

The engine selects from `A` first because it has the highest priority. Honor 10 has no price in `A`, so the engine
selects its price from `Baseline`.

#### Second query

- **price lists:** `B`, `A`, `Baseline`, `C` (argument order controls price list priority)
- **valid in:** `1.11.2020 13:00:00`

**Expected result:**

| Product       | Price for sale |
|---------------|----------------|
| Honor 10      | €10000         |
| HUAWEI 20 Pro | €14000         |
| iPhone Xs Max | €23000         |

Price list `B` has the highest priority, but none of its prices is valid in November. Honor 10 takes its price from
`Baseline`, and the other two products take theirs from `A`. Every product finds a price before the engine reaches
`C`, so the result is the same as in the first query.

#### Third query

- **price lists:** `B`, `A`, `Baseline`, `C` (argument order controls price list priority)
- **valid in:** `2.1.2020 13:00:00`

**Expected result:**

| Product       | Price for sale |
|---------------|----------------|
| Honor 10      | €9000          |
| HUAWEI 20 Pro | €14000         |
| iPhone Xs Max | €19000         |

Price list `B` has the highest priority, and its prices are valid in January. Honor 10 and iPhone Xs Max take their
prices from `B`. HUAWEI 20 Pro has no price in `B` and takes its price from `A`. No product needs `Baseline` or `C`.

#### Fourth query

- **price lists:** `B`, `A`, `Baseline`, `C` (argument order controls price list priority)
- **valid in:** `2.1.2020 13:00:00`
- **price between:** `€8000` and `€10000` (both inclusive)

**Expected result:**

| Product  | Price for sale |
|----------|----------------|
| Honor 10 | €9000          |

The fourth query adds a range to the third query. Only Honor 10 passes, with its €9000 selling price from `B`.
HUAWEI 20 Pro has an €8500 quote in `C`, but `A` supplies its €14000 selling price. The iPhone Xs Max has no quote
in the interval.

## Product variants extension

On a <Term name="product with variants">product with variants</Term>, store each variant's prices on the master
product and assign a distinct `innerRecordId` (see
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/PriceContract.java</SourceClass>)
to each variant. Set the master's price inner record handling
(<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/PriceInnerRecordHandling.java</SourceClass>)
to `LOWEST_PRICE`.

The entity reports the cheapest eligible variant at full stored precision in the query's price type. Ties go to the
lower price ID, then the lower inner record ID. A product matches
[`priceBetween`](../query/filtering/price.md#price-between) when any variant's indexed selling amount falls in the
range. The entity still reports the cheapest eligible variant,
and selling-price ordering still uses the lowest indexed selling amount, even if only a dearer variant matches.

The entity selects one selling price per eligible variant using the price-list rules above.
`getAllPricesForSale()` returns those individual prices, which you can use to calculate an average.
`getPriceRangeForSale()` gives you the lowest and highest eligible variant prices in the query's price type, even
when only one variant matches `priceBetween`. You can display those bounds on product listings, for example as
“€5 to €6.50”.

### Model example

Let's have the following products:

| Product        | Master product    | Baseline price | Price list A | Price list B                                            | Price list C |
|----------------|-------------------|----------------|--------------|---------------------------------------------------------|--------------|
| Variant: blue  | T-Shirt I Rock    | €10            |              | €9<br/>(valid 1.1.2020 00:00:00 - 31.1.2020 23:59:59)   | €7.5         |
| Variant: red   | T-Shirt I Rock    | €12            | €14          |                                                         | €8.5         |
| Variant: green | T-Shirt I Rock    | €21            | €23          | €19<br/>(valid 1.1.2020 01:00:00 - 31.1.2020 22:59:59)  |              |
| Variant: blue  | Jumper X-Mas Deer | €26            |              | €19<br/>(valid 1.1.2020 02:00:00 - 31.1.2020 21:59:59)  | €9           |
| Variant: red   | Jumper X-Mas Deer | €26            | €22          |                                                         | €9           |
| Variant: green | Jumper X-Mas Deer | €26            | €21          | €18<br/>(valid 1.1.2020 03:00:00 - 31.1.2020 20:59:59)  |              |

These results are expected for the following queries:

#### First query

- **price lists:** `Baseline`
- **valid in:** `1.11.2020 13:00:00`

**Expected result:**

| Product           | Price for sale | Variant price range |
|-------------------|---------------:|---------------------|
| T-Shirt I Rock    | €10            | €10 to €21          |
| Jumper X-Mas Deer | €26            | €26 to €26          |

In `Baseline`, all three Jumper X-Mas Deer variants sell for €26. T-Shirt I Rock sells from €10 and its most
expensive variant is €21.

#### Second query

- **price lists:** `B`, `Baseline`, `C` (argument order controls price list priority)
- **valid in:** `1.11.2020 13:00:00`

**Expected result:**

| Product           | Price for sale | Variant price range |
|-------------------|---------------:|---------------------|
| T-Shirt I Rock    | €10            | €10 to €21          |
| Jumper X-Mas Deer | €26            | €26 to €26          |

No price in `B` is valid in November. The engine finds a price in `Baseline` before considering `C` for every
variant, so the selling prices and ranges match the first query.

#### Third query

- **price lists:** `B`, `A`, `Baseline`, `C` (argument order controls price list priority)
- **valid in:** `2.1.2020 13:00:00`

**Expected result:**

| Product           | Price for sale | Variant price range |
|-------------------|---------------:|---------------------|
| T-Shirt I Rock    | €9             | €9 to €19           |
| Jumper X-Mas Deer | €18            | €18 to €22          |

The engine selects the January prices in `B` for the blue and green variants and falls back to `A` for each red
variant. Every variant finds its selling price before the engine reaches `Baseline` or `C`.

#### Fourth query

- **price lists:** `B`, `A`, `Baseline`, `C` (argument order controls price list priority)
- **valid in:** `2.1.2020 13:00:00`
- **price range between:** `€8` and `€11` (both inclusive)

**Expected result:**

| Product        | Price for sale | Variant price range |
|----------------|---------------:|---------------------|
| T-Shirt I Rock | €9             | €9 to €19           |

The fourth query adds a range to the third query. The blue T-shirt variant passes at €9. The engine selects
higher-priority prices for the Jumper's blue and red variants, so their €9 quotes in `C` are ineligible for the
range comparison.

With the same lists and evaluation time and an inclusive €13 to €15 range, the red T-shirt variant passes at €14.
The T-shirt still reports €9 with a range of €9 to €19. All three of the Jumper's variant prices are above €15.

## Product sets extension

On a <Term name="product set">product set</Term>, store the component prices on the bundle and assign a distinct
`innerRecordId` (see
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/PriceContract.java</SourceClass>)
to each component. Set the bundle's price inner record handling
(<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/PriceInnerRecordHandling.java</SourceClass>)
to `SUM`. The entity selects one selling price per eligible component using the price-list rules above.

The entity calculates the bundle's selling price by adding the stored amounts of its selected component prices.
Filtering, ordering and price histograms use the sum of the individually indexed component amounts.
In `getPriceRangeForSale()`, the bounds are the cheapest and most expensive selected components in the query's
price type, and the selling price is the bundle total.

<Note type="warning">

The total omits any component that has no eligible selling price. To quote a complete bundle, make sure every
required component has an eligible indexed price for the currencies, lists and times you offer.

</Note>

### Model example

Let's have the following products:

| Product             | Product set | Baseline price | Price list A | Price list B                                             | Price list C |
|---------------------|-------------|----------------|--------------|----------------------------------------------------------|--------------|
| Frame               | Drawer      | €100           |              | €90<br/>(valid 1.1.2020 00:00:00 - 31.1.2020 23:59:59)   | €75          |
| Set of knobs        | Drawer      | €120           | €140         |                                                          | €85          |
| Hinges              | Drawer      | €210           | €230         | €190<br/>(valid 1.1.2020 01:00:00 - 31.1.2020 22:59:59)  |              |
| Head/footboard slat | Bed         | €260           |              | €190<br/>(valid 1.1.2020 02:00:00 - 31.1.2020 21:59:59)  | €90          |
| Torso               | Bed         | €260           | €220         |                                                          | €90          |
| Drawers             | Bed         | €260           | €210         | €180<br/>(valid 1.1.2020 03:00:00 - 31.1.2020 20:59:59)  |              |

These results are expected for the following queries:

#### First query

- **price lists:** `Baseline`
- **valid in:** `1.11.2020 13:00:00`

**Expected result:**

| Product | Price for sale            |
|---------|---------------------------|
| Drawer  | €430 (€100 + €120 + €210) |
| Bed     | €780 (€260 + €260 + €260) |

Product sets have a selling price that is the sum of the selling prices of their parts.

#### Second query

- **price lists:** `B`, `A`, `Baseline`, `C` (argument order controls price list priority)
- **valid in:** `1.11.2020 13:00:00`

**Expected result:**

| Product | Price for sale            |
|---------|---------------------------|
| Drawer  | €470 (€100 + €140 + €230) |
| Bed     | €690 (€260 + €220 + €210) |

No price in `B` is valid in November. The frame and the head/footboard slat take their prices from `Baseline`, and
every other part takes its price from `A`. Every part finds a price before the engine reaches `C`.

#### Third query

- **price lists:** `B`, `A`, `Baseline`, `C` (argument order controls price list priority)
- **valid in:** `2.1.2020 13:00:00`

**Expected result:**

| Product | Price for sale            |
|---------|---------------------------|
| Drawer  | €420 (€90 + €140 + €190)  |
| Bed     | €590 (€190 + €220 + €180) |

The January evaluation uses the valid prices in `B` and falls back to `A` for the knobs and torso.

#### Fourth query

- **price lists:** `B`, `A`, `Baseline`, `C` (argument order controls price list priority)
- **valid in:** `2.1.2020 13:00:00`
- **price between:** `€0` and `€500`

**Expected result:**

| Product | Price for sale           |
|---------|--------------------------|
| Drawer  | €420 (€90 + €140 + €190) |

The fourth query adds a range to the third query. The indexed component amounts add up to €420 for Drawer and €590
for Bed, so only Drawer passes the inclusive €0 to €500 range. Drawer also reports €420 because its component
prices are whole euro amounts.
