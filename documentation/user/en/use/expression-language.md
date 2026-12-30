# Expression Language (EvitaEL)

An EvitaEL expression computes a single value. A [spacing rule](../query/requirements/paging.md#spacing)
can use the page number to reserve space for an ad.
A [condition on a reference index](schema.md#conditional-indexing-with-expressions) selects which references
to include. Each context determines which variables and data you can read.

## Data Types

EvitaEL supports the following literal data types:

| Type | Description | Examples |
|---|---|---|
| `long` | 64-bit signed integer | `123`, `-42`, `0` |
| `decimal` | Arbitrary-precision decimal (BigDecimal) | `3.14`, `-0.5`, `100.0` |
| `boolean` | Boolean value | `true`, `false` |
| `string` | Text in single or double quotes | `'hello'`, `"world"` |
| `null` | Missing value | `null` |

Escape the enclosing quote and a backslash with `\`, as in `'it\'s'` and `"C:\\data"`.
Strings also support escapes such as `\n`, `\t` and `\u00E9`.

Collections (lists, arrays, maps) cannot be defined as literals but are commonly encountered as
values returned from variables and object access expressions.

## Variables

To refer to a variable, prefix its name with `$`.

A spacing rule supplies `$pageNumber`. A condition on a reference index supplies `$entity` (the owner)
and `$reference` (the link being indexed). Names such as `$items` in later examples stand for values supplied
by the caller. For instance, substitute `$entity.attributes['tags']` for `$items` to work with an array of tags.

Variable identifiers must start with a lowercase letter and can contain letters and digits
(`[a-z][a-zA-Z0-9]*`). Variables are provided by the evaluation context and cannot be defined
within the expression itself.

The bare `$` refers to the current object. Inside a [spread expression](#spread-operator-expr) or a
[collection predicate](#collection-methods), it refers to the item being processed.

## Arithmetic Operators

| Operator | Description | Example | Result |
|---|---|---|---|
| `+` | Addition | `1 + 3 + 5` | `9` |
| `-` | Subtraction | `2 - 5` | `-3` |
| `*` | Multiplication | `2 * (8 - 4)` | `8` |
| `/` | Division | `$pageNumber / 2` | half of pageNumber |
| `%` | Modulo (remainder) | `$pageNumber % 2` | `0` or `1` |
| `+` (unary) | Positive sign | `+1` | `1` |
| `-` (unary) | Negation | `-(1 + 2)` | `-3` |
| `()` | Grouping | `(2 + 4) * 2` | `12` |

Standard mathematical precedence applies: multiplication, division, and modulo are evaluated before
addition and subtraction, and operators of the same level are evaluated from left to right, so `10 - 2 + 3` is `11`.
Use parentheses to override precedence.

## Comparison Operators

| Operator | Description | Example | Result |
|---|---|---|---|
| `==` | Equal to | `5 == 5` | `true` |
| `!=` | Not equal to | `5 != 4` | `true` |
| `>` | Greater than | `10 > 5` | `true` |
| `>=` | Greater than or equal | `$pageNumber >= 5` | depends on variable |
| `<` | Less than | `5 < 10` | `true` |
| `<=` | Less than or equal | `$pageNumber <= 5` | depends on variable |

Compare numbers or strings directly, for example `'abc' == 'abc'`. Use `== null` or `!= null` to test for a
missing value. Before an ordered comparison, supply a default such as `($entity.attributes['stock'] ?? 0) > 0`.

For mixed numeric comparisons, EvitaEL currently converts the right operand to the type of the left one.
For example, `2 == 2.5` fails because `2.5` cannot be converted to a `long`, while `2.5 == 2` returns `false`.
Use decimal literals on both sides when comparing fractions, as in `2.0 < 2.5`.

## Logical Operators

| Operator | Description | Example | Result |
|---|---|---|---|
| `&&` | Logical AND | `true && false` | `false` |
| `\|\|` | Logical OR | `true \|\| false` | `true` |
| `!` | Logical NOT | `!true` | `false` |
| `^` | Logical XOR | `true ^ false` | `true` |

Logical operators can be combined with comparison operators to build complex predicates:

```
$pageNumber > 2 && $pageNumber < 10 && $pageNumber % 2 == 0
```

EvitaEL evaluates both operands of `&&` and `||`. Use [safe navigation](#null-safety-safe-navigation) for optional
data even when the first operand checks for `null`.

## Math Functions

The following built-in math functions are available:

| Function | Description | Example | Result |
|---|---|---|---|
| `abs(x)` | Absolute value | `abs(-4)` | `4` |
| `ceil(x)` | Round up to nearest integer | `ceil($n / 2)` | ceiling |
| `floor(x)` | Round down to nearest integer | `floor($n / 2)` | floor |
| `round(x)` | Currently rounds to one significant digit (half-up) | `round(12.5)` | `10` |
| `sqrt(x)` | Square root | `sqrt(3 + 13)` | `4` |
| `log(x)` | Natural logarithm | `round(log(20))` | `3` |
| `pow(x, y)` | Raise x to the power of y | `pow(2, 6)` | `64` |
| `max(x, y)` | Larger of two values | `max(4, 8)` | `8` |
| `min(x, y)` | Smaller of two values | `min(4, 8)` | `4` |
| `random()` | Random long value | `random()` | random long |
| `random(x)` | Random long in range [0, x) | `random(5)` | `0`..`4` |

Functions can be nested:

```
floor(sqrt($pageNumber))
round(log(20))
```

## Object Access

EvitaEL supports navigating complex object structures using dot notation for properties and bracket
notation for elements.

### Property Access (Dot Notation)

Access named properties on objects using the dot (`.`) operator:

```
$entity.attributes
$entity.references
```

### Element Access (Bracket Notation)

Access elements by string key or integer index using brackets (`[]`):

```
$entity.attributes['code']
$entity.references['categories'][0]
```

Use a string key for a map and a zero-based `long` index for a list or array. Integer literals such as `0`
work directly. Arithmetic such as `$items.size() - 1` yields a decimal, which cannot serve as an index.
To test whether a collection contains a matching item, use [a predicate](#collection-methods).

### Chained Access

Property and element access can be chained to navigate deeply nested structures:

```
$entity.references['brand'].attributes['distributor']
$entity.references['brand'].referencedPrimaryKey
```

### Entity-Specific Accessors

The properties you can read depend on the evaluation context and the data loaded for the entity.
[Conditions on reference indexes](schema.md#conditional-indexing-with-expressions) can read only a subset of them.

**Entity properties:**

| Property | Description |
|---|---|
| `$entity.attributes` | Access to non-localized (global) attributes |
| `$entity.localizedAttributes` | Access to localized attributes (returns map of locale to value) |
| `$entity.associatedData` | Access to non-localized associated data |
| `$entity.localizedAssociatedData` | Access to localized associated data |
| `$entity.references` | Access to entity references by name |
| `$entity.primaryKey` | Primary key |
| `$entity.parentEntity` | Parent in the hierarchy, or `null` if unavailable |
| `$entity.locales`, `$entity.allLocales` | Language tags for the loaded data and for the entire entity, respectively |
| `$entity.scope` | Scope name |
| `$entity.version`, `$entity.dropped` | Entity version and deletion flag |

**Attribute access:**

| Expression | Result |
|---|---|
| `$entity.attributes['code']` | Global attribute value |
| `$entity.attributes['tags']` | Array of tags |
| `$entity.attributes['tags'][0]` | First tag |
| `$entity.localizedAttributes['url']` | URL by locale |
| `$entity.localizedAttributes['url']['en']` | URL for the language tag `en` |

Accessing a localized attribute via `.attributes` (or a global attribute via
`.localizedAttributes`) will throw an error. Use the correct accessor for each attribute type.

**Reference access:**

| Expression | Result |
|---|---|
| `$entity.references['brand']` | Brand reference |
| `$entity.references['brand'].referencedPrimaryKey` | Primary key of the brand |
| `$entity.references['brand'].attributes['distributor']` | Attribute of the reference |
| `$entity.references['categories']` | List of category references |

The cardinality in the schema determines the result. `EXACTLY_ONE` returns one reference and `ZERO_OR_ONE`
returns a reference or `null`. With `ZERO_OR_MORE` or `ONE_OR_MORE` you get a collection even when
only one reference matches. Use `$entity.references['brand']?.referencedPrimaryKey` for an optional brand.
The `$entity.references` accessor currently rejects `ZERO_OR_MORE_WITH_DUPLICATES` and
`ONE_OR_MORE_WITH_DUPLICATES`.

**Reference properties:**

| Property | Description |
|---|---|
| `$reference.referencedEntity`, `$reference.groupEntity` | Referenced entity and group entity, each `null` if unavailable |
| `$reference.referencedPrimaryKey` | Primary key of the referenced entity |
| `$reference.attributes` | Access to non-localized reference attributes |
| `$reference.localizedAttributes` | Access to localized reference attributes |

**Prices**

Where the context provides prices, use `$entity.prices` for the loaded prices and `$entity.allPricesForSale`
for the prices that qualify for sale. The selling price and accompanying price depend on the pricing context.
For example, `$entity.priceForSale?.priceWithTax` returns the selling price including tax when available.
You can also read `$entity.accompanyingPrice` and `$entity.priceInnerRecordHandling`.

Each price exposes `priceId`, `priceList`, `currency` (also `currencyCode`), `innerRecordId`, `priceWithoutTax`,
`taxRate`, `priceWithTax`, `validity`, `indexed`, `version` and `dropped`. Read the bounds of a date and time range
with `.from` and `.to`, for example `$entity.priceForSale?.validity?.from`. An open bound returns `null`.

## Method Invocation

EvitaEL supports invoking methods on objects using the dot-notation syntax
`object.method(args)`. Inside predicate arguments, the bare `$` variable refers to the
current element being tested (same as in [spread expressions](#spread-operator-expr)).

### Collection Methods

| Method | Supported on | Args | Description |
|---|---|---|---|
| `size()` | lists, arrays, maps | 0 | Returns the number of elements/entries |
| `any(predicate)` | lists, arrays | 1 | Returns `true` if any element matches the predicate |
| `all(predicate)` | lists, arrays | 1 | Returns `true` if all elements match the predicate |
| `none(predicate)` | lists, arrays | 1 | Returns `true` if no element matches the predicate |

For an empty list or array, `any` returns `false` and both `all` and `none` return `true`.

### Examples

**Size:**

```
$entity.references['categories'].size()
$entity.attributes['tags'].size()
```

**Predicate methods on lists:**

```
$entity.references['categories'].any($.referencedPrimaryKey > 5)

$entity.references['categories'].all($.attributes['categoryPriority'] < 100)

$entity.references['categories'].none($.referencedPrimaryKey == 0)
```

**Predicate methods on arrays:**

```
$entity.attributes['tags'].any($ == 'sale')

$entity.attributes['scores'].all($ > 0)
```

**Methods with object navigation:**

```
$entity.references['categories'].any($.attributes['categoryTag'] != null)
```

### Null-Safe Method Invocation

Use `?.` before a method when the target might be `null`. The following expression returns `null` for missing tags
and the number of items otherwise.

```
$entity.attributes['tags']?.size()
```

## Spread Operator (`.*[expr]`)

The spread operator maps each item of a collection or object array, or each value of a map.
The bare `$` refers to the current item. For primitive arrays, use [collection methods](#collection-methods)
such as `any` to test their contents.

### Basic Spreading

Suppose a product references categories 1 and 2, with priorities 16 and 17 respectively.

| Expression | Result |
|---|---|
| `$entity.references['categories'].*[$.referencedPrimaryKey]` | `[1, 2]` |
| `$entity.references['categories'].*[$.attributes['categoryPriority']]` | `[16, 17]` |

### Spreading with Transformations

You can also compute a new value for each item.

| Expression | Result |
|---|---|
| `$entity.references['categories'].*[-$.attributes['categoryPriority']]` | `[-16, -17]` |
| `$entity.references['categories'].*[max($.attributes['categoryPriority'], 17)]` | `[17, 17]` |

### Compact Variant (`.*![expr]`)

Compact spread removes `null` results from lists and drops map entries whose new value is `null`.
Object arrays keep their original length and retain `null` entries even in the compact form.
For two categories where only the first has a tag, the two forms give these results.

| Expression | Result |
|---|---|
| `$entity.references['categories'].*![$.attributes['categoryTag']]` | `["new"]` |
| `$entity.references['categories'].*[$.attributes['categoryTag']]` | `["new", null]` |

### Spreading Maps

On a map, the spread operator transforms the **values** and preserves the keys.

If the result can contain `null`, provide a fallback inside the mapping expression or use compact spread
to omit the entry. For example, take `$scoresByCode` with values `{"a": 5, "b": 6, "c": 7, "d": 8}`.

| Expression | Result |
|---|---|
| `$scoresByCode.*[$]` | `{"a": 5, "b": 6, "c": 7, "d": 8}` |
| `$scoresByCode.*[max($, 7)]` | `{"a": 7, "b": 7, "c": 7, "d": 8}` |

### Map Entries

To access both keys and values of a map, use the `.entries` property to convert the map into a
list of entry objects, then spread over those entries. Each entry has `.key` and `.value`
properties. The order follows the input map.

| Expression | Result |
|---|---|
| `$scoresByCode.entries.*[$.key]` | `["a", "b", "c", "d"]` |
| `$scoresByCode.entries.*[$.value]` | `[5, 6, 7, 8]` |
| `$scoresByCode.entries.*[min($.value, 6)]` | `[5, 6, 6, 6]` |

## Null-Safety (Safe Navigation)

By default, accessing a property or element on a `null` value throws an error. Use the safe
navigation operators to short-circuit to `null` instead:

| Syntax | Description |
|---|---|
| `?.` | Safe property access |
| `?[` | Safe element access |
| `?.*` | Safe spread access |

Examples:

```
$entity.parentEntity?.attributes['tags'][0]
$optionalList?[0]
$optionalMap?['b']
```

The null-safety operator short-circuits the entire remaining access chain. In
`$entity.parentEntity?.attributes['tags'][0]`, if `parentEntity` is `null`, the whole expression
evaluates to `null` without attempting to access `attributes`, `'tags'` or `[0]`.

For example, `$entity.parentEntity.attributes['code']` fails if the parent is missing.
Use `$entity.parentEntity?.attributes['code']` to get `null` instead.

The index must still be in bounds. If `$items` is `null`, `$items?[0]` returns `null`. If it is an empty list,
the same expression raises an error.

When dealing with nullable items in collections, the `$` (this) reference inside a spread
expression may itself be null. Use `$?.` to safely access its properties:

```
$references.*[$?.referencedPrimaryKey]
```

Use `?.*` when the collection itself might be null:

```
$optionalList?.*[$ + 1]
```

### Null Coalescing Operator (`??`)

The null coalescing operator provides a default value when an expression evaluates to `null`:

```
$entity.attributes['stock'] ?? 0
```

EvitaEL evaluates both operands, then returns the left value if present or the right value otherwise.
Use safe navigation in the fallback too if it reads optional data.

Examples:

```
$entity.attributes['ean'] ?? '1234'

$entity.references['brand']?.attributes['brandTag'] ?? 'new'
```

The `??` operator binds tighter than the comparison operators, so parentheses around the
coalesced value are optional — the following two expressions are equivalent:

```
$entity.attributes['isActive'] ?? false == true
($entity.attributes['isActive'] ?? false) == true
```

For a list of maps, supply a fallback for each missing name inside the spread expression.

```
$items.*[$?['name'] ?? 'unknown']
```

#### Spread Null Coalescing (`*?` and `?*?`)

Use `*?` to replace individual `null` values in a collection, array or map. Use `??` for a single value.

```
$scores *? 0
```

EvitaEL evaluates the default once for the whole collection and uses it for each `null` element.

```
$entity.references['categories'].*[$.attributes['categoryTag']] *? 'new'

$references.*[$?.referencedPrimaryKey] *? 10
```

For maps, the operator preserves the keys. The following example turns `{"a": 1, "b": null}` into `{"a": 1, "b": 10}`.

```
$scoresByCode *? 10
```

If the collection itself might be `null`, use `?*?` to return `null` instead of throwing an error:

```
$entity.localizedAttributes['prevUrl'] ?*? 'https://example.com'

$maybeNullList ?*? 0
```

Without the `?`, applying `*?` to a `null` operand throws an error. You can combine this with the null coalescing
operator to return a default value for the entire collection.

## Operator Precedence

Operators are listed from highest to lowest precedence:

| Precedence | Operators | Description |
|---|---|---|
| 1 | `()` | Parenthesized grouping |
| 2 | `.` `?.` `[]` `?[]` `.*[]` `?.*[]` `.method()` `?.method()` | Object access, element access, spread, method invocation |
| 3 | `!` `+` (unary) `-` (unary) | Negation, unary plus/minus |
| 4 | `*` `/` `%` | Multiplication, division, modulo |
| 5 | `+` `-` | Addition, subtraction |
| 6 | `??` | Null coalescing |
| 7 | `>` `>=` `<` `<=` | Relational comparisons |
| 8 | `==` `!=` | Equality comparisons |
| 9 | `^` | Logical XOR |
| 10 | `&&` | Logical AND |
| 11 | `\|\|` | Logical OR |
| 12 | `*?` `?*?` | Spread null coalescing |

Operators on the same line of the table bind equally and are evaluated from left to right: `8 / 2 * 2` is `8` and
`$a != $b == $c` compares the result of `$a != $b` with `$c`. Versions before 2026.3 ranked each of the arithmetic,
relational and equality operators on a level of its own, so a stored expression mixing operators of one line may
evaluate differently after an upgrade - add parentheses where it relied on the old grouping.
