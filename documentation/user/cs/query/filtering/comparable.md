---
title: Porovnatelné filtrování
date: '29.5.2023'
perex: Všechny datové typy atributů v evitaDB mají vzájemně porovnatelné hodnoty – vždy je možné jednoznačně určit, zda jsou dvě hodnoty stejné, jedna je menší než druhá, nebo naopak. Tato skutečnost je základem základní sady filtračních omezení, která běžně používáte při vytváření dotazů.
author: Ing. Jan Novotný
proofreading: done
preferredLang: evitaql
translated: 'true'
commit: ecc9ddd4a929f8020bca123be8bf4b2ed9b635b7
---
<Note type="info">
Obecná pravidla pro práci s datovými typy a poli najdete v [základech dotazovacího jazyka](../basics.md#obecná-pravidla-dotazů).
</Note>

<Note type="warning">
Řetězce typu <LS to="e,j,r,g">**[String](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/String.html)**</LS><LS to="c">**[string](https://learn.microsoft.com/en-us/dotnet/api/system.string)**</LS>
porovnává evitaDB abecedně od začátku řetězce. Například *Walther* je větší než *Adam*, ale *Jasmine* není větší než
*Joanna*. U lokalizovaného řetězcového atributu použije odpovídající <LS to="e,j,r,g">[collator](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/text/Collator.html)</LS><LS to="c">[culture info](https://learn.microsoft.com/en-us/dotnet/api/system.globalization.cultureinfo)</LS>,
takže pořadí odpovídá zvyklostem daného jazyka.

U dvou rozsahů typu **[Range](../../use/data-types.md#numberrange)** je větší ten s vyšší dolní mezí. Pokud jsou dolní
meze stejné, rozhoduje vyšší horní mez.

Hodnoty typu <LS to="e,j,r,g">**[boolean](https://docs.oracle.com/javase/tutorial/java/nutsandbolts/datatypes.html)**</LS><LS to="c">**[bool](https://learn.microsoft.com/en-us/dotnet/csharp/language-reference/builtin-types/bool)**</LS>
porovnává evitaDB jako čísla. Hodnota *true* odpovídá 1 a *false* odpovídá 0.
</Note>

## Primární klíč entity větší než

```evitaql-syntax
entityPrimaryKeyGreaterThan(
    argument:int!
)
```

<dl>
    <dt>argument:int!</dt>
    <dd>
        mez, kterou musí primární klíč vrácené entity překročit
    </dd>
</dl>

`entityPrimaryKeyGreaterThan` filtruje entity podle jejich primárního klíče a vrací pouze ty,
jejichž primární klíč je větší než zadaná hodnota.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Produkty s primárním klíčem větším než 50](/documentation/user/en/query/filtering/examples/comparable/entity-primary-key-greater-than.evitaql)
</SourceCodeTabs>

## Primární klíč entity větší nebo roven

```evitaql-syntax
entityPrimaryKeyGreaterThanEquals(
    argument:int!
)
```

<dl>
    <dt>argument:int!</dt>
    <dd>
        nejnižší přípustná hodnota primárního klíče vrácené entity
    </dd>
</dl>

`entityPrimaryKeyGreaterThanEquals` filtruje entity podle jejich primárního klíče a vrací pouze ty,
jejichž primární klíč dosahuje alespoň zadané hodnoty.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Produkty s primárním klíčem větším nebo rovným 50](/documentation/user/en/query/filtering/examples/comparable/entity-primary-key-greater-than-equals.evitaql)
</SourceCodeTabs>

## Primární klíč entity menší než

```evitaql-syntax
entityPrimaryKeyLessThan(
    argument:int!
)
```

<dl>
    <dt>argument:int!</dt>
    <dd>
        mez, pod kterou musí ležet primární klíč vrácené entity
    </dd>
</dl>

`entityPrimaryKeyLessThan` filtruje entity podle jejich primárního klíče a vrací pouze ty,
jejichž primární klíč je menší než zadaná hodnota.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Produkty s primárním klíčem menším než 50](/documentation/user/en/query/filtering/examples/comparable/entity-primary-key-less-than.evitaql)
</SourceCodeTabs>

## Primární klíč entity menší nebo roven

```evitaql-syntax
entityPrimaryKeyLessThanEquals(
    argument:int!
)
```

<dl>
    <dt>argument:int!</dt>
    <dd>
        nejvyšší přípustná hodnota primárního klíče vrácené entity
    </dd>
</dl>

`entityPrimaryKeyLessThanEquals` filtruje entity podle jejich primárního klíče a vrací pouze ty,
jejichž primární klíč nepřesahuje zadanou hodnotu.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Produkty s primárním klíčem menším nebo rovným 50](/documentation/user/en/query/filtering/examples/comparable/entity-primary-key-less-than-equals.evitaql)
</SourceCodeTabs>

## Primární klíč entity v rozmezí

```evitaql-syntax
entityPrimaryKeyBetween(
    argument:int,
    argument:int
)
```

<dl>
    <dt>argument:int</dt>
    <dd>
        dolní mez rozsahu primárního klíče včetně. Pokud ji vynecháte (`null` v API pro Javu, GraphQL
        nebo REST), rozsah nebude mít dolní mez.
    </dd>
    <dt>argument:int</dt>
    <dd>
        horní mez rozsahu primárního klíče včetně. Pokud ji vynecháte (`null` v API pro Javu, GraphQL
        nebo REST), rozsah nebude mít horní mez.
    </dd>
</dl>

`entityPrimaryKeyBetween` filtruje entity podle jejich primárního klíče a vrací pouze ty,
jejichž primární klíč leží v rozsahu od první do druhé zadané hodnoty včetně obou mezí.
Zadejte alespoň jednu z obou mezí. Když jednu vynecháte, rozsah bude z této strany neomezený. Výsledek odpovídá
použití `entityPrimaryKeyGreaterThanEquals` nebo `entityPrimaryKeyLessThanEquals`.

Rozsah omezený jen z jedné strany můžete zadat pouze přes API pro Javu, GraphQL nebo REST. Textový zápis evitaQL
vyžaduje obě meze. Pokud v něm potřebujete zadat jen jednu mez, použijte
`entityPrimaryKeyGreaterThanEquals` nebo `entityPrimaryKeyLessThanEquals`.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Produkty s primárním klíčem v rozmezí 10 až 50](/documentation/user/en/query/filtering/examples/comparable/entity-primary-key-between.evitaql)
</SourceCodeTabs>

## Shoda hodnoty atributu

```evitaql-syntax
attributeEquals(
    argument:string!,
    argument:comparable!
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        název [atributu entity](../../use/schema.md#atributy), jehož hodnotu dotaz porovná s druhým argumentem
    </dd>
    <dt>argument:comparable!</dt>
    <dd>
        libovolná hodnota, se kterou se musí hodnota [atributu entity](../../use/schema.md#atributy) přesně shodovat
    </dd>
</dl>

`attributeEquals` ověří, zda se hodnota filtrovatelného nebo unikátního [atributu entity](../../use/data-model.md#atributy-unikátní-filtrovatelné-řaditelné-lokalizované)
přesně shoduje se zadanou hodnotou.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Produkt s hodnotou `apple-iphone-13-pro-3` v atributu `code`](/documentation/user/en/query/filtering/examples/comparable/attribute-equals.evitaql)
</SourceCodeTabs>

Dotaz vrátí právě jeden produkt s hodnotou *apple-iphone-13-pro-3* v atributu *code*.

<Note type="info">

<NoteTitle toggles="true">

##### Produkt nalezený podle atributu `code`
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Produkt s hodnotou `apple-iphone-13-pro-3` v atributu `code`](/documentation/user/en/query/filtering/examples/comparable/attribute-equals.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Produkt s hodnotou `apple-iphone-13-pro-3` v atributu `code`](/documentation/user/en/query/filtering/examples/comparable/attribute-equals.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Produkt s hodnotou `apple-iphone-13-pro-3` v atributu `code`](/documentation/user/en/query/filtering/examples/comparable/attribute-equals.rest.json.md)</MDInclude>

</LS>

</Note>

## Atribut větší než

```evitaql-syntax
attributeGreaterThan(
    argument:string!,
    argument:comparable!
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        název [atributu entity](../../use/schema.md#atributy), jehož hodnotu dotaz porovná s druhým argumentem
    </dd>
    <dt>argument:comparable!</dt>
    <dd>
        libovolná hodnota, kterou musí hodnota [atributu entity](../../use/schema.md#atributy) překročit
    </dd>
</dl>

Omezení `attributeGreaterThan` porovnává hodnotu filtrovatelného nebo unikátního [atributu entity](../../use/data-model.md#atributy-unikátní-filtrovatelné-řaditelné-lokalizované)
s druhým argumentem. Vyhoví jen entity s hodnotou atributu větší, než je zadaná hodnota.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Produkty s atributem `battery-life` větším než 40 hodin](/documentation/user/en/query/filtering/examples/comparable/attribute-greater-than.evitaql)
</SourceCodeTabs>

Dotaz vrátí několik produktů s výdrží baterie (*battery-life*) delší než *40* hodin.

<Note type="info">

<NoteTitle toggles="true">

##### Produkty s atributem `battery-life` větším než 40 hodin
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Produkty s atributem `battery-life` větším než 40 hodin](/documentation/user/en/query/filtering/examples/comparable/attribute-greater-than.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Produkty s atributem `battery-life` větším než 40 hodin](/documentation/user/en/query/filtering/examples/comparable/attribute-greater-than.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Produkty s atributem `battery-life` větším než 40 hodin](/documentation/user/en/query/filtering/examples/comparable/attribute-greater-than.rest.json.md)</MDInclude>

</LS>

</Note>

## Atribut větší nebo roven

```evitaql-syntax
attributeGreaterThanEquals(
    argument:string!,
    argument:comparable!
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        název [atributu entity](../../use/schema.md#atributy), jehož hodnotu dotaz porovná s druhým argumentem
    </dd>
    <dt>argument:comparable!</dt>
    <dd>
        nejnižší přípustná hodnota [atributu entity](../../use/schema.md#atributy)
    </dd>
</dl>

Omezení `attributeGreaterThanEquals` porovnává hodnotu filtrovatelného nebo unikátního [atributu entity](../../use/data-model.md#atributy-unikátní-filtrovatelné-řaditelné-lokalizované)
s druhým argumentem. Vyhoví jen entity, u kterých hodnota atributu dosahuje alespoň zadané hodnoty.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Produkty s hodnotou atributu `battery-life` nejméně 40 hodin](/documentation/user/en/query/filtering/examples/comparable/attribute-greater-than-equals.evitaql)

</SourceCodeTabs>

Dotaz vrátí několik produktů s výdrží baterie (*battery-life*) alespoň *40* hodin.

<Note type="info">

<NoteTitle toggles="true">

##### Produkty s hodnotou atributu `battery-life` nejméně 40 hodin
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Produkty s hodnotou atributu `battery-life` nejméně 40 hodin](/documentation/user/en/query/filtering/examples/comparable/attribute-greater-than-equals.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Produkty s hodnotou atributu `battery-life` nejméně 40 hodin](/documentation/user/en/query/filtering/examples/comparable/attribute-greater-than-equals.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Produkty s hodnotou atributu `battery-life` nejméně 40 hodin](/documentation/user/en/query/filtering/examples/comparable/attribute-greater-than-equals.rest.json.md)</MDInclude>

</LS>

</Note>

## Atribut menší než

```evitaql-syntax
attributeLessThan(
    argument:string!,
    argument:comparable!
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        název [atributu entity](../../use/schema.md#atributy), jehož hodnotu dotaz porovná s druhým argumentem
    </dd>
    <dt>argument:comparable!</dt>
    <dd>
        libovolná hodnota, pod kterou musí ležet hodnota [atributu entity](../../use/schema.md#atributy)
    </dd>
</dl>

Omezení `attributeLessThan` porovnává hodnotu filtrovatelného nebo unikátního [atributu entity](../../use/data-model.md#atributy-unikátní-filtrovatelné-řaditelné-lokalizované)
s druhým argumentem. Vyhoví jen entity s hodnotou atributu menší, než je zadaná hodnota.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Produkty s atributem `battery-life` menším než 125 mWH](/documentation/user/en/query/filtering/examples/comparable/attribute-less-than.evitaql)
</SourceCodeTabs>

Dotaz vrátí několik produktů s kapacitou baterie (*battery-capacity*) menší než *125* mWH.

<Note type="info">

<NoteTitle toggles="true">

##### Produkty s atributem `battery-capacity` menším než 125 mWH
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Produkty s atributem `battery-life` menším než 125 mWH](/documentation/user/en/query/filtering/examples/comparable/attribute-less-than.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Produkty s atributem `battery-life` menším než 125 mWH](/documentation/user/en/query/filtering/examples/comparable/attribute-less-than.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Produkty s atributem `battery-life` menším než 125 mWH](/documentation/user/en/query/filtering/examples/comparable/attribute-less-than.rest.json.md)</MDInclude>

</LS>

</Note>

## Atribut menší nebo roven

```evitaql-syntax
attributeLessThanEquals(
    argument:string!,
    argument:comparable!
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        název [atributu entity](../../use/schema.md#atributy), jehož hodnotu dotaz porovná s druhým argumentem
    </dd>
    <dt>argument:comparable!</dt>
    <dd>
        nejvyšší přípustná hodnota [atributu entity](../../use/schema.md#atributy)
    </dd>
</dl>

Omezení `attributeLessThanEquals` porovnává hodnotu filtrovatelného nebo unikátního [atributu entity](../../use/data-model.md#atributy-unikátní-filtrovatelné-řaditelné-lokalizované)
s druhým argumentem. Vyhoví jen entity, u kterých hodnota atributu nepřesahuje zadanou hodnotu.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Produkty s hodnotou atributu `battery-life` nejvýše 125 mWH](/documentation/user/en/query/filtering/examples/comparable/attribute-less-than-equals.evitaql)
</SourceCodeTabs>

Dotaz vrátí několik produktů s kapacitou baterie (*battery-capacity*) nejvýše *125* mWH.

<Note type="info">

<NoteTitle toggles="true">

##### Produkty s hodnotou atributu `battery-capacity` nejvýše 125 mWH
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Produkty s hodnotou atributu `battery-life` nejvýše 125 mWH](/documentation/user/en/query/filtering/examples/comparable/attribute-less-than-equals.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Produkty s hodnotou atributu `battery-life` nejvýše 125 mWH](/documentation/user/en/query/filtering/examples/comparable/attribute-less-than-equals.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Produkty s hodnotou atributu `battery-life` nejvýše 125 mWH](/documentation/user/en/query/filtering/examples/comparable/attribute-less-than-equals.rest.json.md)</MDInclude>

</LS>

</Note>

## Hodnota atributu v rozsahu

```evitaql-syntax
attributeBetween(
    argument:string!,
    argument:comparable!,
    argument:comparable!
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        název [atributu entity](../../use/schema.md#atributy), jehož hodnotu dotaz porovná s oběma mezemi
    </dd>
    <dt>argument:comparable!</dt>
    <dd>
        mez, která musí být větší nebo rovna hodnotě [atributu entity](../../use/schema.md#atributy)
    </dd>
    <dt>argument:comparable!</dt>
    <dd>
        mez, která musí být menší nebo rovna hodnotě [atributu entity](../../use/schema.md#atributy)
    </dd>
</dl>

Omezení `attributeBetween` porovnává hodnotu filtrovatelného nebo unikátního [atributu entity](../../use/data-model.md#atributy-unikátní-filtrovatelné-řaditelné-lokalizované)
se dvěma mezemi. Vyhoví jen entity, u kterých hodnota atributu nepřekračuje první mez a dosahuje alespoň druhé meze.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Produkty s hodnotou atributu `battery-life` nejvýše 125 mWH](/documentation/user/en/query/filtering/examples/comparable/attribute-between.evitaql)
</SourceCodeTabs>

Dotaz vrátí několik produktů s kapacitou baterie (*battery-capacity*) v rozsahu *125* až *160* mWH.

<Note type="info">

<NoteTitle toggles="true">

##### Produkty s atributem `battery-capacity` mezi 125 mWH a 160 mWH
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Produkty s hodnotou atributu `battery-life` nejvýše 125 mWH](/documentation/user/en/query/filtering/examples/comparable/attribute-between.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Produkty s hodnotou atributu `battery-life` nejvýše 125 mWH](/documentation/user/en/query/filtering/examples/comparable/attribute-between.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Produkty s hodnotou atributu `battery-life` nejvýše 125 mWH](/documentation/user/en/query/filtering/examples/comparable/attribute-between.rest.json.md)</MDInclude>

</LS>

</Note>

## Hodnota atributu v množině

```evitaql-syntax
attributeInSet(
    argument:string!,
    argument:comparable+
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        název [atributu entity](../../use/schema.md#atributy), jehož hodnotu dotaz porovná se zadanými hodnotami
    </dd>
    <dt>argument:comparable+</dt>
    <dd>
        jedna nebo více hodnot, z nichž se alespoň jedna musí přesně shodovat s hodnotou
        [atributu entity](../../use/schema.md#atributy)
    </dd>
</dl>

`attributeInSet` ověří, zda se hodnota filtrovatelného nebo unikátního [atributu entity](../../use/data-model.md#atributy-unikátní-filtrovatelné-řaditelné-lokalizované)
přesně shoduje s některou ze zadaných hodnot.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Produkt nalezený podle atributu `code` v dané množině](/documentation/user/en/query/filtering/examples/comparable/attribute-in-set.evitaql)
</SourceCodeTabs>

Dotaz vrátí právě tři produkty, jejichž atribut *code* odpovídá některé ze zadaných hodnot. Produkt s posledním zadaným
kódem v databázi chybí, a proto se ve výsledku neobjeví.

<Note type="info">

<NoteTitle toggles="true">

##### Produkt nalezený podle atributu `code` v dané množině
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Produkt nalezený podle atributu `code` v dané množině](/documentation/user/en/query/filtering/examples/comparable/attribute-in-set.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Produkt nalezený podle atributu `code` v dané množině](/documentation/user/en/query/filtering/examples/comparable/attribute-in-set.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Produkt nalezený podle atributu `code` v dané množině](/documentation/user/en/query/filtering/examples/comparable/attribute-in-set.rest.json.md)</MDInclude>

</LS>

</Note>

## Atribut existuje

```evitaql-syntax
attributeIs(
    argument:string!
    argument:enum(NULL|NOT_NULL)
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        název [atributu entity](../../use/schema.md#atributy), u kterého dotaz ověří, zda má hodnotu
    </dd>

</dl>

Pomocí `attributeIs` můžete ověřit, zda má entita pro zadaný
[atribut](../../use/data-model.md#atributy-unikátní-filtrovatelné-řaditelné-lokalizované) hodnotu.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Produkt s přítomným atributem `catalogNumber`](/documentation/user/en/query/filtering/examples/comparable/attribute-is-not-null.evitaql)
</SourceCodeTabs>

Dotaz vrátí stovky produktů, které mají vyplněný atribut *catalogNumber*.

<Note type="info">

<NoteTitle toggles="true">

##### Produkty s přítomným atributem `catalogNumber`
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Produkt s přítomným atributem `catalogNumber`](/documentation/user/en/query/filtering/examples/comparable/attribute-is-not-null.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Produkt s přítomným atributem `catalogNumber`](/documentation/user/en/query/filtering/examples/comparable/attribute-is-not-null.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Produkt s přítomným atributem `catalogNumber`](/documentation/user/en/query/filtering/examples/comparable/attribute-is-not-null.rest.json.md)</MDInclude>

</LS>

</Note>

Pokud se pokusíte vypsat produkty bez tohoto atributu:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Produkt s chybějícím atributem `catalog-number`](/documentation/user/en/query/filtering/examples/comparable/attribute-is-null.evitaql)
</SourceCodeTabs>

… dostanete jediný produkt:

<Note type="info">

<NoteTitle toggles="true">

##### Produkty s chybějícím atributem `catalog-number`
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Produkt s chybějícím atributem `catalog-number`](/documentation/user/en/query/filtering/examples/comparable/attribute-is-null.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Produkt s chybějícím atributem `catalog-number`](/documentation/user/en/query/filtering/examples/comparable/attribute-is-null.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Produkt s chybějícím atributem `catalog-number`](/documentation/user/en/query/filtering/examples/comparable/attribute-is-null.rest.json.md)</MDInclude>

</LS>

</Note>