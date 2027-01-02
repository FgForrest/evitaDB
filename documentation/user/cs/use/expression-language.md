---
translated: 'true'
commit: 'ce8cdf64327f340e1c902ba64a135f8b1c86dc8c'
---
# Výrazový jazyk (EvitaEL)

Výraz v jazyce EvitaEL vrací jednu hodnotu. V [pravidle pro mezery](../query/requirements/paging.md#mezery-na-stránkách)
můžete podle čísla stránky určit, kde vynechat místo pro reklamu.
[Podmínkou pro index referencí](schema.md#podmíněné-indexování-pomocí-výrazů) vyberete reference, které do něj patří.
Kontext určuje, jaké proměnné a údaje máte ve výrazu k dispozici.

## Datové typy

V EvitaEL můžete jako literály zapsat hodnoty následujících typů:

| Typ | Popis | Příklady |
|---|---|---|
| `long` | 64bitové celé číslo se znaménkem | `123`, `-42`, `0` |
| `decimal` | Desetinné číslo s libovolnou přesností (BigDecimal) | `3.14`, `-0.5`, `100.0` |
| `boolean` | Pravdivostní hodnota | `true`, `false` |
| `string` | Text v jednoduchých nebo dvojitých uvozovkách | `'hello'`, `"world"` |
| `null` | Chybějící hodnota | `null` |

Před uvozovku, kterou jste řetězec ohraničili, i před zpětné lomítko vložte `\`, například `'it\'s'` nebo
`"C:\\data"`. V řetězcích můžete použít i zápisy jako `\n`, `\t` a `\u00E9`.

Kolekce (seznamy, pole, mapy) nelze zapsat jako literály. Běžně je získáte z proměnných
nebo přístupem k vlastnostem či prvkům objektu.

## Proměnné

Na proměnnou odkážete tak, že před její identifikátor napíšete `$`.

V pravidle pro mezery máte k dispozici `$pageNumber`. V podmínce pro index referencí označuje `$entity`
vlastníka reference a `$reference` samotnou referenci. Názvy jako `$items` v dalších příkladech zastupují
hodnoty předané při vyhodnocení. Pro práci s polem štítků můžete místo `$items` použít `$entity.attributes['tags']`.

Identifikátory proměnných musí začínat malým písmenem a mohou obsahovat písmena a číslice
(`[a-z][a-zA-Z0-9]*`). Proměnné poskytuje vyhodnocovací kontext a nelze je definovat
přímo ve výrazu.

Samotný symbol `$` označuje aktuální objekt. V [rozšiřovacím výrazu](#rozšiřovací-operátor-expr) nebo
[predikátu nad kolekcí](#metody-kolekcí) odkazuje na právě zpracovávanou položku.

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
například výrazem `'abc' == 'abc'`. Chybějící hodnotu ověříte pomocí `== null` nebo `!= null`.
Před porovnáním velikosti doplňte vhodnou výchozí hodnotu, například `($entity.attributes['stock'] ?? 0) > 0`.

Při porovnávání čísel různých typů EvitaEL v současnosti převádí pravý operand na typ levého.
Výraz `2 == 2.5` vyvolá chybu, protože `2.5` nelze převést na `long`. Výraz `2.5 == 2` vrátí `false`.
Při porovnávání desetinných čísel použijte na obou stranách desetinný zápis, například `2.0 < 2.5`.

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

Operátory `&&` a `||` vyhodnotí oba operandy. U nepovinných údajů použijte
[bezpečný přístup](#null-bezpečnost-bezpečná-navigace), i když v prvním operandu testujete hodnotu `null`.

## Matematické funkce

K dispozici jsou následující vestavěné matematické funkce:

| Funkce | Popis | Příklad | Výsledek |
|---|---|---|---|
| `abs(x)` | Absolutní hodnota | `abs(-4)` | `4` |
| `ceil(x)` | Zaokrouhlení nahoru na nejbližší celé číslo | `ceil($n / 2)` | zaokrouhlení nahoru |
| `floor(x)` | Zaokrouhlení dolů na nejbližší celé číslo | `floor($n / 2)` | zaokrouhlení dolů |
| `round(x)` | V současnosti zaokrouhluje na jednu platnou číslici (při shodě směrem od nuly) | `round(12.5)` | `10` |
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
$entity.references['categories'][0]
```

Pro mapu použijte řetězcový klíč, pro seznam či pole index typu `long` počítaný od nuly.
Můžete přímo zapsat celé číslo, například `0`. Výsledkem výpočtu `$items.size() - 1` je desetinné číslo,
které jako index nelze použít. Prvek splňující podmínku můžete vyhledat [predikátem](#metody-kolekcí).

### Řetězení přístupu

Přístupy k vlastnostem a prvkům můžete řetězit a procházet tak i hluboce vnořené struktury.

```
$entity.references['brand'].attributes['distributor']
$entity.references['brand'].referencedPrimaryKey
```

### Specifické přístupy pro entity

Dostupnost následujících vlastností závisí na datech, která má EvitaEL při vyhodnocení k dispozici.
V [podmínkách pro indexy referencí](schema.md#podmíněné-indexování-pomocí-výrazů) můžete použít jen některé z nich.

**Vlastnosti entity:**

| Vlastnost | Popis |
|---|---|
| `$entity.attributes` | Přístup k nelokalizovaným (globálním) atributům |
| `$entity.localizedAttributes` | Přístup k lokalizovaným atributům (vrací mapu hodnot podle jazykového nastavení) |
| `$entity.associatedData` | Přístup k nelokalizovaným asociovaným datům |
| `$entity.localizedAssociatedData` | Přístup k lokalizovaným asociovaným datům |
| `$entity.references` | Přístup k referencím entity podle názvu |
| `$entity.primaryKey` | Primární klíč |
| `$entity.parentEntity` | Nadřazená entita v hierarchii, případně `null`, pokud není k dispozici |
| `$entity.locales`, `$entity.allLocales` | Jazykové značky načtených dat (`locales`) a celé entity (`allLocales`) |
| `$entity.scope` | Název rozsahu |
| `$entity.version`, `$entity.dropped` | Verze entity a příznak odstranění |

**Přístup k atributům:**

| Výraz | Výsledek |
|---|---|
| `$entity.attributes['code']` | Hodnota globálního atributu |
| `$entity.attributes['tags']` | Pole štítků |
| `$entity.attributes['tags'][0]` | První štítek |
| `$entity.localizedAttributes['url']` | Mapa URL podle jazykového nastavení |
| `$entity.localizedAttributes['url']['en']` | URL pro jazykovou značku `en` |

Přístup k lokalizovanému atributu přes `.attributes` (nebo ke globálnímu atributu přes
`.localizedAttributes`) vyvolá chybu. Pro každý typ atributu použijte odpovídající vlastnost.

**Přístup k referencím:**

| Výraz | Výsledek |
|---|---|
| `$entity.references['brand']` | Reference na značku |
| `$entity.references['brand'].referencedPrimaryKey` | Primární klíč značky |
| `$entity.references['brand'].attributes['distributor']` | Atribut reference |
| `$entity.references['categories']` | Seznam referencí na kategorie |

O výsledku rozhoduje kardinalita ve schématu. Pro `EXACTLY_ONE` získáte jednu referenci,
pro `ZERO_OR_ONE` referenci nebo `null`. Pro `ZERO_OR_MORE` a `ONE_OR_MORE` získáte kolekci,
i když obsahuje jedinou referenci. U nepovinné značky použijte `$entity.references['brand']?.referencedPrimaryKey`.
Přístup přes `$entity.references` v současnosti nepodporuje kardinality `ZERO_OR_MORE_WITH_DUPLICATES`
a `ONE_OR_MORE_WITH_DUPLICATES`.

**Vlastnosti reference:**

| Vlastnost | Popis |
|---|---|
| `$reference.referencedEntity`, `$reference.groupEntity` | Referencovaná entita a entita skupiny, případně `null`, pokud nejsou k dispozici |
| `$reference.referencedPrimaryKey` | Primární klíč referencované entity |
| `$reference.attributes` | Přístup k nelokalizovaným atributům reference |
| `$reference.localizedAttributes` | Přístup k lokalizovaným atributům reference |

**Ceny**

Pokud máte v daném kontextu k dispozici ceny, načtené ceny najdete v `$entity.prices` a ceny splňující
podmínky prodeje v `$entity.allPricesForSale`. Prodejní a doprovodná cena závisí na cenovém kontextu.
Například výraz `$entity.priceForSale?.priceWithTax` vrátí prodejní cenu včetně daně, pokud je k dispozici.
Můžete také číst `$entity.accompanyingPrice` a `$entity.priceInnerRecordHandling`.

Každá cena má vlastnosti `priceId`, `priceList`, `currency` (také `currencyCode`), `innerRecordId`,
`priceWithoutTax`, `taxRate`, `priceWithTax`, `validity`, `indexed`, `version` a `dropped`. K mezím časového
intervalu přistoupíte pomocí `.from` a `.to`, například `$entity.priceForSale?.validity?.from`.
Pokud interval nemá dolní nebo horní mez, příslušná vlastnost vrátí `null`.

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

U prázdného seznamu nebo pole vrátí `any` hodnotu `false`, zatímco `all` i `none` vrátí `true`.

### Příklady

**Velikost:**

```
$entity.references['categories'].size()
$entity.attributes['tags'].size()
```

**Metody s predikátem nad seznamy:**

```
$entity.references['categories'].any($.referencedPrimaryKey > 5)

$entity.references['categories'].all($.attributes['categoryPriority'] < 100)

$entity.references['categories'].none($.referencedPrimaryKey == 0)
```

**Metody s predikátem nad poli:**

```
$entity.attributes['tags'].any($ == 'sale')

$entity.attributes['scores'].all($ > 0)
```

**Přístup k vlastnostem objektu v predikátu:**

```
$entity.references['categories'].any($.attributes['categoryTag'] != null)
```

### Null-safe volání metod

Pokud objekt, na kterém voláte metodu, může mít hodnotu `null`, použijte `?.` před názvem metody.
Když atribut `tags` chybí, následující výraz vrátí `null`. Jinak vrátí počet štítků.

```
$entity.attributes['tags']?.size()
```

## Rozšiřovací operátor (`.*[expr]`)

Rozšiřovací operátor vyhodnotí mapovací výraz pro každý prvek kolekce či pole objektů nebo pro každou
hodnotu mapy. Samotné `$` označuje právě zpracovávanou položku. U polí primitivních typů můžete obsah
otestovat pomocí [metod kolekcí](#metody-kolekcí), například `any`.

### Základní rozšiřování

Předpokládejme, že produkt odkazuje na kategorie 1 a 2. První reference má prioritu 16 a druhá 17.

| Výraz | Výsledek |
|---|---|
| `$entity.references['categories'].*[$.referencedPrimaryKey]` | `[1, 2]` |
| `$entity.references['categories'].*[$.attributes['categoryPriority']]` | `[16, 17]` |

### Rozšiřování s transformacemi

Pro každou položku můžete také vypočítat novou hodnotu.

| Výraz | Výsledek |
|---|---|
| `$entity.references['categories'].*[-$.attributes['categoryPriority']]` | `[-16, -17]` |
| `$entity.references['categories'].*[max($.attributes['categoryPriority'], 17)]` | `[17, 17]` |

### Kompaktní varianta (`.*![expr]`)

Kompaktní varianta vynechá v seznamu výsledky s hodnotou `null` a v mapě položky, jejichž nová hodnota je
`null`. Pole objektů si i v kompaktní variantě zachová původní délku včetně položek s hodnotou `null`.
Předpokládejme, že ze dvou kategorií má štítek pouze první.

| Výraz | Výsledek |
|---|---|
| `$entity.references['categories'].*![$.attributes['categoryTag']]` | `["new"]` |
| `$entity.references['categories'].*[$.attributes['categoryTag']]` | `["new", null]` |

### Rozšiřování map

U map rozšiřovací operátor vyhodnotí výraz pro každou **hodnotu** a zachová původní klíče.

Pokud může být výsledkem mapování `null`, zadejte přímo v mapovacím výrazu výchozí hodnotu nebo položku
vynechte pomocí kompaktní varianty. Mějme mapu `$scoresByCode` s hodnotami `{"a": 5, "b": 6, "c": 7, "d": 8}`.

| Výraz | Výsledek |
|---|---|
| `$scoresByCode.*[$]` | `{"a": 5, "b": 6, "c": 7, "d": 8}` |
| `$scoresByCode.*[max($, 7)]` | `{"a": 7, "b": 7, "c": 7, "d": 8}` |

### Položky mapy

Pokud potřebujete pracovat s klíči i hodnotami mapy, použijte vlastnost `.entries`. Ta mapu převede
na seznam položek, nad kterým můžete použít rozšiřovací operátor. Každá položka má vlastnosti `.key` a `.value`.

Pořadí položek odpovídá pořadí ve vstupní mapě.

| Výraz | Výsledek |
|---|---|
| `$scoresByCode.entries.*[$.key]` | `["a", "b", "c", "d"]` |
| `$scoresByCode.entries.*[$.value]` | `[5, 6, 7, 8]` |
| `$scoresByCode.entries.*[min($.value, 6)]` | `[5, 6, 6, 6]` |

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
$entity.parentEntity?.attributes['tags'][0]
$optionalList?[0]
$optionalMap?['b']
```

Pokud operátor bezpečného přístupu narazí na chybějící hodnotu, přeskočí zbytek řetězce. V příkladu
`$entity.parentEntity?.attributes['tags'][0]` stačí, aby `parentEntity` mělo hodnotu `null`, a celý výraz
vrátí `null` bez přístupu k `attributes`, `'tags'` nebo `[0]`.

Například výraz `$entity.parentEntity.attributes['code']` vyvolá chybu, pokud nadřazená entita chybí.
Výraz `$entity.parentEntity?.attributes['code']` v takovém případě vrátí `null`.

I při bezpečném přístupu musí být index v mezích seznamu či pole. Pokud má `$items` hodnotu `null`,
výraz `$items?[0]` vrátí `null`. U prázdného seznamu stejný výraz vyvolá chybu.

Pokud kolekce může obsahovat položky s hodnotou `null`, může mít tuto hodnotu i `$`
uvnitř rozšiřovacího výrazu. K vlastnostem položky pak bezpečně přistoupíte pomocí `$?.`.

```
$references.*[$?.referencedPrimaryKey]
```

Pokud může mít hodnotu `null` celá kolekce, použijte `?.*`.

```
$optionalList?.*[$ + 1]
```

### Operátor null-koalescence (`??`)

Operátor null-koalescence umožňuje zadat výchozí hodnotu pro případ, že výraz vrátí `null`.

```
$entity.attributes['stock'] ?? 0
```

EvitaEL vyhodnotí oba operandy. Pokud je vlevo `null`, vrátí hodnotu pravého operandu, jinak levého.
Pokud výchozí hodnota závisí na nepovinných údajích, použijte bezpečný přístup i vpravo.

Příklady:

```
$entity.attributes['ean'] ?? '1234'

$entity.references['brand']?.attributes['brandTag'] ?? 'new'
```

Operátor `??` má vyšší prioritu než porovnávací operátory, takže tuto část výrazu můžete zapsat
i bez závorek. Oba následující výrazy se vyhodnotí stejně.

```
$entity.attributes['isActive'] ?? false == true
($entity.attributes['isActive'] ?? false) == true
```

Při procházení seznamu map můžete přímo v rozšiřovacím výrazu doplnit každé chybějící jméno.

```
$items.*[$?['name'] ?? 'unknown']
```

#### Rozšiřovací null-koalescence (`*?` a `?*?`)

Rozšiřovací operátor null-koalescence nahrazuje hodnoty `null` uvnitř kolekce nebo mapy
výchozí hodnotou. Operátor `??` pracuje s jednou hodnotou, zatímco `*?` zpracuje každý prvek
kolekce zvlášť.

```
$scores *? 0
```

EvitaEL vyhodnotí výchozí hodnotu jednou pro celou kolekci a dosadí ji za každý prvek s hodnotou `null`.

```
$entity.references['categories'].*[$.attributes['categoryTag']] *? 'new'

$references.*[$?.referencedPrimaryKey] *? 10
```

U map operátor nahrazuje pouze hodnoty a zachovává klíče. Z mapy `{"a": 1, "b": null}` tak získáte `{"a": 1, "b": 10}`.

```
$scoresByCode *? 10
```

Pokud může mít hodnotu `null` celá kolekce, použijte `?*?`. Operátor v takovém případě
vrátí `null`.

```
$entity.localizedAttributes['prevUrl'] ?*? 'https://example.com'

$maybeNullList ?*? 0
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
