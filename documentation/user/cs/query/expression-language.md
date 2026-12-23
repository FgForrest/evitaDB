---
translated: 'true'
commit: '1caae07d834ffb048038dae546f90e8a1bb42f2b'
---
# Výrazový jazyk (EvitaEL)

EvitaEL je jednoduchý výrazový jazyk evitaDB bez vedlejších účinků. Každý vložený výraz vrací
jednu hodnotu. Výrazy využijete v omezeních dotazů a ve vzorcích pro výpočet atributů,
kde je potřeba hodnotu určit až při vyhodnocení. Ve výrazech můžete počítat, porovnávat hodnoty,
volat matematické funkce, procházet složité objektové struktury a ošetřit chybějící hodnoty (null).

## Datové typy

V EvitaEL můžete jako literály zapsat hodnoty následujících typů:

| Typ | Popis | Příklady |
|---|---|---|
| `long` | 64bitové celé číslo se znaménkem | `123`, `-42`, `0` |
| `decimal` | Desetinné číslo s libovolnou přesností (BigDecimal) | `3.14`, `-0.5`, `100.0` |
| `boolean` | Pravdivostní hodnota | `true`, `false` |
| `string` | Text v jednoduchých nebo dvojitých uvozovkách | `'hello'`, `"world"` |

Při vyhodnocování výrazů umí EvitaEL pracovat se všemi datovými typy, které evitaDB podporuje.

Kolekce (seznamy, pole, mapy) nelze zapsat jako literály. Běžně je získáte z proměnných
nebo přístupem k vlastnostem či prvkům objektu.

## Proměnné

Na proměnnou odkážete tak, že před její identifikátor napíšete `$`.

```
$pageNumber
$entity
$price
```

Identifikátory proměnných musí začínat malým písmenem a mohou obsahovat písmena a číslice
(`[a-z][a-zA-Z0-9]*`). Proměnné poskytuje vyhodnocovací kontext a nelze je definovat
přímo ve výrazu.

Samotný symbol `$` (bez identifikátoru) zastupuje `this` v aktuálním kontextu. Nejčastěji
jím odkážete na právě zpracovávanou položku kolekce uvnitř [rozšiřovacího výrazu](#rozšiřovací-operátor-expr).

## Aritmetické operátory

| Operátor | Popis | Příklad | Výsledek |
|---|---|---|---|
| `+` | Sčítání | `1 + 3 + 5` | `9` |
| `-` | Odčítání | `2 - 5` | `-3` |
| `*` | Násobení | `2 * (8 - 4)` | `8` |
| `/` | Dělení | `$pageNumber / 2` | polovina čísla stránky |
| `%` | Modulo (zbytek) | `$pageNumber % 2` | `0` nebo `1` |
| `+` (unární) | Kladné znaménko | `+1` | `1` |
| `-` (unární) | Negace | `-(1 + 2)` | `-3` |
| `()` | Seskupování | `(2 + 4) * 2` | `12` |

Násobení, dělení a modulo mají přednost před sčítáním a odčítáním. Operátory se stejnou prioritou
se vyhodnocují zleva doprava, takže výraz `10 - 2 + 3` má hodnotu `11`.
Pořadí vyhodnocování můžete změnit závorkami.

## Porovnávací operátory

| Operátor | Popis | Příklad | Výsledek |
|---|---|---|---|
| `==` | Rovnost | `5 == 5` | `true` |
| `!=` | Nerovnost | `5 != 4` | `true` |
| `>` | Větší než | `10 > 5` | `true` |
| `>=` | Větší nebo rovno | `$pageNumber >= 5` | závisí na proměnné |
| `<` | Menší než | `5 < 10` | `true` |
| `<=` | Menší nebo rovno | `$pageNumber <= 5` | závisí na proměnné |

Porovnávací operátory fungují s číselnými hodnotami i řetězci. Rovnost řetězců ověříte
například výrazem `'abc' == 'abc'`.

## Logické operátory

| Operátor | Popis | Příklad | Výsledek |
|---|---|---|---|
| `&&` | Logické AND | `true && false` | `false` |
| `\|\|` | Logické OR | `true \|\| false` | `true` |
| `!` | Logické NOT | `!true` | `false` |
| `^` | Logické XOR | `true ^ false` | `true` |

Logické operátory lze kombinovat s porovnávacími operátory pro tvorbu složitých predikátů:

```
$pageNumber > 2 && $pageNumber < 10 && $pageNumber % 2 == 0
```

## Matematické funkce

K dispozici jsou následující vestavěné matematické funkce:

| Funkce | Popis | Příklad | Výsledek |
|---|---|---|---|
| `abs(x)` | Absolutní hodnota | `abs(-4)` | `4` |
| `ceil(x)` | Zaokrouhlení nahoru na nejbližší celé číslo | `ceil($n / 2)` | zaokrouhlení nahoru |
| `floor(x)` | Zaokrouhlení dolů na nejbližší celé číslo | `floor($n / 2)` | zaokrouhlení dolů |
| `round(x)` | Zaokrouhlení na nejbližší celé číslo (uprostřed mezi dvěma celými čísly směrem od nuly) | `round(2.5)` | `3` |
| `sqrt(x)` | Druhá odmocnina | `sqrt(3 + 13)` | `4` |
| `log(x)` | Přirozený logaritmus | `round(log(20))` | `3` |
| `pow(x, y)` | Umocnění základu x na exponent y | `pow(2, 6)` | `64` |
| `max(x, y)` | Větší ze dvou hodnot | `max(4, 8)` | `8` |
| `min(x, y)` | Menší ze dvou hodnot | `min(4, 8)` | `4` |
| `random()` | Náhodné 64bitové celé číslo | `random()` | náhodné 64bitové celé číslo |
| `random(x)` | Náhodné 64bitové celé číslo v rozsahu [0, x) | `random(5)` | `0`..`4` |

Funkce lze vnořovat:

```
floor(sqrt($pageNumber))
round(log(20))
```

## Přístup k objektům

Při procházení složitých objektových struktur v EvitaEL se k vlastnostem dostanete pomocí tečky
a k prvkům pomocí hranatých závorek.

### Přístup k vlastnostem (tečková notace)

K pojmenovaným vlastnostem objektu přistoupíte pomocí operátoru tečky (`.`).

```
$entity.attributes
$entity.references
```

### Přístup k prvkům (hranaté závorky)

K prvkům přistoupíte pomocí hranatých závorek (`[]`), do kterých zapíšete klíč nebo index.

```
$entity.attributes['code']
$entity.references['tags'][0]
```

Výraz v hranatých závorkách musí vrátit řetězec jako klíč nebo celé číslo jako index.

### Řetězení přístupu

Přístupy k vlastnostem a prvkům můžete řetězit a procházet tak i hluboce vnořené struktury.

```
$entity.references['brand'].attributes['distributor']
$entity.references['brand'].referencedPrimaryKey
```

### Specifické přístupy pro entity

K atributům, asociovaným datům a referencím entit evitaDB přistoupíte přes následující vlastnosti.

**Vlastnosti entity:**

| Vlastnost | Popis |
|---|---|
| `$entity.attributes` | Přístup k nelokalizovaným (globálním) atributům |
| `$entity.localizedAttributes` | Přístup k lokalizovaným atributům (vrací mapu hodnot podle jazykového nastavení) |
| `$entity.associatedData` | Přístup k nelokalizovaným asociovaným datům |
| `$entity.localizedAssociatedData` | Přístup k lokalizovaným asociovaným datům |
| `$entity.references` | Přístup k referencím entity podle názvu |

**Přístup k atributům:**

```
$entity.attributes['code']                   // global attribute value
$entity.attributes['tags']                   // global array attribute
$entity.attributes['tags'][0]                // first element of global array attribute
$entity.localizedAttributes['url']           // map of locale -> localized value
$entity.localizedAttributes['url']['en']     // localized value for locale 'en'
```

Přístup k lokalizovanému atributu přes `.attributes` (nebo ke globálnímu atributu přes
`.localizedAttributes`) vyvolá chybu. Pro každý typ atributu použijte odpovídající vlastnost.

**Přístup k referencím:**

```
$entity.references['brand']                              // single reference
$entity.references['brand'].referencedPrimaryKey         // referenced entity PK
$entity.references['brand'].attributes['distributor']    // reference attribute
$entity.references['categories']                         // list of references
```

Pokud pod daným názvem existuje právě jedna reference, výraz vrátí objekt této reference.
Pokud je referencí více (např. `categories`), vrátí seznam.

**Vlastnosti reference:**

| Vlastnost | Popis |
|---|---|
| `$ref.referencedPrimaryKey` | Primární klíč referencované entity |
| `$ref.attributes` | Přístup k nelokalizovaným atributům reference |
| `$ref.localizedAttributes` | Přístup k lokalizovaným atributům reference |

## Volání metod

Metody objektů můžete v EvitaEL volat přes tečku ve tvaru
`object.method(args)`. Pokud jako argument předáte predikát, samotné `$` v něm odkazuje na
právě testovaný prvek (stejně jako ve [výrazech s rozšiřovacím operátorem](#rozšiřovací-operátor-expr)).

### Metody kolekcí

| Metoda | Typy kolekcí | Počet argumentů | Popis |
|---|---|---|---|
| `size()` | seznamy, pole, mapy | 0 | Vrací počet prvků nebo položek mapy |
| `any(predicate)` | seznamy, pole | 1 | Vrací `true`, pokud alespoň jeden prvek splňuje predikát |
| `all(predicate)` | seznamy, pole | 1 | Vrací `true`, pokud všechny prvky splňují predikát |
| `none(predicate)` | seznamy, pole | 1 | Vrací `true`, pokud žádný prvek nesplňuje predikát |

### Příklady

**Velikost:**

```
$entity.references['categories'].size()
$entity.attributes['tags'].size()
```

**Metody s predikátem nad seznamy:**

```
$entity.references['categories'].any($.referencedPrimaryKey > 5)
// true if any category reference has a primary key greater than 5

$entity.references['categories'].all($.attributes['priority'] < 100)
// true if all category references have priority below 100

$entity.references['categories'].none($.referencedPrimaryKey == 0)
// true if no category reference has a primary key of 0
```

**Metody s predikátem nad poli:**

```
$entity.attributes['tags'].any($ == 'sale')
// true if any tag equals 'sale'

$entity.attributes['scores'].all($ > 0)
// true if all scores are positive
```

**Přístup k vlastnostem objektu v predikátu:**

```
$entity.references['categories'].any($.attributes['name'] != null)
// true if any category reference has a non-null name attribute
```

### Null-safe volání metod

Pokud objekt, na kterém voláte metodu, může mít hodnotu `null`, použijte `?.` před názvem metody.

```
$entity.attributes['tags']?.size()
// returns null if the attribute is not set, otherwise returns the number of its items
```

## Rozšiřovací operátor (`.*[expr]`)

Rozšiřovací operátor vyhodnotí mapovací výraz pro každý prvek kolekce nebo hodnotu mapy.
Samotné `$` v tomto výrazu odkazuje na právě zpracovávanou položku.

### Základní rozšiřování

```
$entity.references['categories'].*[$.referencedPrimaryKey]
// extracts referencedPrimaryKey from each category reference -> [1, 2]

$entity.references['categories'].*[$.attributes['categoryPriority']]
// extracts categoryPriority from each reference -> [16, 17]
```

### Rozšiřování s transformacemi

Mapovací výraz může obsahovat libovolný platný výraz EvitaEL:

```
$entity.references['categories'].*[-$.attributes['categoryPriority']]
// negates each priority -> [-16, -17]

$obj.mapWithNumbers.*[max($, 7)]
// clamps each value to a minimum of 7
```

### Kompaktní varianta (`.*![expr]`)

Kompaktní varianta odfiltruje hodnoty `null` z výsledku:

```
$entity.references['categories'].*![$.attributes['categoryTag']]
// extracts categoryTag, skipping nulls -> ['new']
```

Porovnejte s nekompaktní variantou:

```
$entity.references['categories'].*[$.attributes['categoryTag']]
// includes nulls -> ["new", null]
```

### Rozšiřování map

U map rozšiřovací operátor vyhodnotí výraz pro každou **hodnotu** a zachová původní klíče.

```
$obj.map.*[$]
// identity: returns the same map -> {"a": 5, "b": 6, "c": 7, "d": 8}

$obj.map.*[max($, 7)]
// clamps values -> {"a": 7, "b": 7, "c": 7, "d": 8}
```

### Položky mapy

Pokud potřebujete pracovat s klíči i hodnotami mapy, použijte vlastnost `.entries`. Ta mapu převede
na seznam položek, nad kterým můžete použít rozšiřovací operátor. Každá položka má vlastnosti `.key` a `.value`.

```
$obj.map.entries.*[$.key]
// extracts all keys -> ["a", "b", "c", "d"]

$obj.map.entries.*[$.value]
// extracts all values -> [5, 6, 7, 8]

$obj.map.entries.*[min($.value, 6)]
// clamps values with min -> [5, 6, 6, 6]
```

## Null-bezpečnost (bezpečná navigace)

Běžný přístup k vlastnosti nebo prvku vyvolá chybu, pokud pracuje s hodnotou `null`.
Operátory bezpečného přístupu v takovém případě ukončí vyhodnocování a vrátí `null`.

| Syntaxe | Popis |
|---|---|
| `?.` | Bezpečný přístup k vlastnosti |
| `?[` | Bezpečný přístup k prvku |
| `?.*` | Bezpečná varianta rozšiřovacího operátoru |

Příklady:

```
$obj.optionalNested?.map['c'].list[0]   // returns null if optionalNested is null
$obj.optionalList?[0]                   // returns null if optionalList is null
$obj.optionalMap?['b']                  // returns null if optionalMap is null
```

Pokud operátor bezpečného přístupu narazí na chybějící hodnotu, přeskočí zbytek řetězce. V příkladu
`$obj.optionalNested?.map['c'].list[0]` stačí, aby `optionalNested` mělo hodnotu `null`, a celý výraz
vrátí `null` bez přístupu k `map`, `'c'`, `list` nebo `[0]`.

**Kdy použít bezpečnou variantu:** Pokud operand vlevo od `.`, `[` nebo `.*`
může mít hodnotu `null`, použijte bezpečnou variantu. Běžný operátor by v takovém případě vyvolal chybu.

```
// ERROR: throws ExpressionEvaluationException if optionalNested is null
$obj.optionalNested.map['c']

// SAFE: returns null if optionalNested is null
$obj.optionalNested?.map['c']
```

Pokud kolekce může obsahovat položky s hodnotou null, může mít tuto hodnotu i `$` (this)
uvnitř rozšiřovacího výrazu. K vlastnostem položky pak bezpečně přistoupíte pomocí `$?`.

```
$obj.listWithMissingValues.*[$?.attribute]
```


Pokud může mít hodnotu null celá kolekce, použijte `?.*`.

```
$obj.optionalList?.*[$ + 1]
// returns null if optionalList is null, otherwise maps each item
```

### Operátor null-koalescence (`??`)

Operátor null-koalescence umožňuje zadat výchozí hodnotu pro případ, že výraz vrátí `null`.

```
expression ?? defaultValue
```

Při hodnotě `null` na levé straně operátor vyhodnotí pravou stranu a vrátí její výsledek.
Jinak vrátí hodnotu levé strany.

Příklady:

```
$entity.attributes['ean'] ?? '1234'
// returns the ean attribute value, or '1234' if ean is null

$entity.references['brand'].attributes['brandTag'] ?? 'new'
// returns the brandTag, or 'new' if it is null
```

Operátor `??` má vyšší prioritu než porovnávací operátory, takže tuto část výrazu můžete zapsat
i bez závorek. Oba následující výrazy se vyhodnotí stejně.

```
$entity.attributes['isActive'] ?? false == true
($entity.attributes['isActive'] ?? false) == true
// both parse as (isActive ?? false) == true
```

Operátor `??` lze použít i uvnitř rozšiřovacích výrazů:

```
$obj.items.*[$?.name ?? 'unknown']
```

#### Rozšiřovací null-koalescence (`*?` a `?*?`)

Rozšiřovací operátor null-koalescence nahrazuje hodnoty `null` uvnitř kolekce nebo mapy
výchozí hodnotou. Operátor `??` pracuje s jednou hodnotou, zatímco `*?` zpracuje každý prvek
kolekce zvlášť.

```
collection *? defaultValue
```

Operátor projde všechny prvky a za každý `null` dosadí výchozí hodnotu.

```
$entity.references['categories'].*[$.attributes['categoryTag']] *? 'new'
// replaces null categoryTags with 'new' -> ["new", "new"]

$obj.objectListWithMissingValues.*[$?.attribute] *? 10
// replaces null attributes with 10 -> ["basic attribute", 10]
```

U map operátor nahrazuje pouze hodnoty a zachovává klíče.

```
$obj.mapWithPrimitiveMissingValues *? 10
// {"a": 1, "b": null} -> {"a": 1, "b": 10}
```

Pokud může mít hodnotu `null` celá kolekce, použijte `?*?`. Operátor v takovém případě
vrátí `null`.

```
$entity.localizedAttributes['prevUrl'] *? 'https://example.com'
// replaces null locale values with the default URL

$maybeNullList ?*? 0
// returns null if the list is null, otherwise coalesces null items with 0
```

Bez `?` vyvolá použití `*?` na operand `null` chybu. V kombinaci s operátorem null-koalescence
můžete zadat i výchozí hodnotu pro celou kolekci.

## Priorita operátorů

Operátory jsou seřazeny od nejvyšší po nejnižší prioritu:

| Priorita | Operátory | Popis |
|---|---|---|
| 1 | `()` | Seskupení pomocí závorek |
| 2 | `.` `?.` `[]` `?[]` `.*[]` `?.*[]` `.method()` `?.method()` | Přístup k objektu, přístup k prvku, rozšíření, volání metody |
| 3 | `!` `+` (unární) `-` (unární) | Negace, unární plus/mínus |
| 4 | `*` `/` `%` | Násobení, dělení, modulo |
| 5 | `+` `-` | Sčítání, odčítání |
| 6 | `??` | Null-koalescence |
| 7 | `>` `>=` `<` `<=` | Relační porovnání |
| 8 | `==` `!=` | Porovnání rovnosti |
| 9 | `^` | Logický XOR |
| 10 | `&&` | Logické AND |
| 11 | `\|\|` | Logické OR |
| 12 | `*?` `?*?` | Rozšiřovací null-koalescence |

Operátory na stejném řádku tabulky mají stejnou prioritu a vyhodnocují se zleva doprava. Výraz `8 / 2 * 2` má hodnotu `8`
a výraz `$a != $b == $c` porovnává výsledek `$a != $b` s `$c`. Ve verzích před 2026.3 měl každý aritmetický operátor,
operátor relačního porovnání i operátor pro porovnání rovnosti vlastní prioritu. Uložený výraz, který kombinuje operátory
ze stejného řádku, proto může po upgradu dát jiný výsledek. Pokud výraz spoléhá na dřívější pořadí vyhodnocování, doplňte závorky.
