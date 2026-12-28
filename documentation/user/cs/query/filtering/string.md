---
title: Filtrování řetězců
date: '17.1.2023'
perex: Existuje několik filtračních omezení navržených speciálně pro práci s řetězcovými atributy. Jsou užitečná pro vyhledávání entit s atributy, které obsahují konkrétní řetězec.
author: Ing. Jan Novotný
proofreading: done
preferredLang: evitaql
translated: 'true'
commit: '044b3d295fbf419acd145e3f373e656a32e2aa16'
---
<Note type="info">
Při práci s omezeními v této kapitole se vám mohou hodit obecná pravidla pro práci s datovými typy a poli ze [základů dotazovacího jazyka](../basics.md#obecná-pravidla-dotazů).
</Note>

## Atribut obsahuje

```evitaql-syntax
attributeContains(
    argument:string!,
    argument:string!
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        název [atributu entity](../../use/schema.md#atributy), v jehož hodnotě se hledá řetězec z druhého argumentu
    </dd>
    <dt>argument:string!</dt>
    <dd>
        libovolná hodnota, kterou chcete v hodnotě atributu vyhledat (rozlišuje malá a velká písmena)
    </dd>
</dl>

Omezení `attributeContains` hledá zadaný řetězec v hodnotě filtrovatelného nebo unikátního [atributu](../../use/data-model.md#atributy-unikátní-filtrovatelné-řaditelné-lokalizované) entity. Chová se stejně jako <LS to="e,j,r,g">[metoda `contains` v Javě](https://www.javatpoint.com/java-string-contains)</LS><LS to="c">[metoda `Contains` v C#](https://learn.microsoft.com/en-us/dotnet/api/system.string.contains)</LS>.
Rozlišuje malá a velká písmena, díky UTF-8 pracuje i se znaky národních abeced a hledá přesnou shodu kdekoli v hodnotě atributu.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Produkty obsahující řetězec `epix` v atributu `code`](/documentation/user/en/query/filtering/examples/string/attribute-contains.evitaql)

</SourceCodeTabs>

Dotaz vrátí několik produktů, které mají v atributu *code* řetězec *epix*.

<Note type="info">

<NoteTitle toggles="true">

##### Produkty obsahující řetězec `epix` v atributu `code`

</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Produkty obsahující řetězec `epix` v atributu `code`](/documentation/user/en/query/filtering/examples/string/attribute-contains.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Produkty obsahující řetězec `epix` v atributu `code`](/documentation/user/en/query/filtering/examples/string/attribute-contains.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Produkty obsahující řetězec `epix` v atributu `code`](/documentation/user/en/query/filtering/examples/string/attribute-contains.rest.json.md)</MDInclude>

</LS>

</Note>

<Note type="info">

<NoteTitle toggles="false">

##### Výkon na velkých kolekcích

</NoteTitle>

Běžný index řadí celé hodnoty. Co je *uvnitř* těchto hodnot, z něj evitaDB přímo nezjistí.
Při vyhodnocení omezení proto musí otestovat každou z různých hodnot atributu.
Pro několik tisíc různých hodnot je to dost rychlé. U stovek tisíc hodnot už jde o nejpomalejší část dotazu.

V takovém případě můžete atributu nastavit
[akcelerátor filtrování `SUBSTRING_SEARCH`](../../use/schema.md#vyhledávání-podřetězců). Tento dodatečný index najde
odpovídající hodnoty přímo, bez testování všech hodnot. Ovlivňuje jen rychlost dotazu. Při hledání vzoru kratšího než tři
znaky evitaDB dál testuje jednotlivé hodnoty.

Akcelerátor zabírá paměť a **musíte ho nastavit u atributu před vložením první entity**.
U kolekce, která už obsahuje data, ho zapnout nelze. U dotazů spuštěných v relaci pro čtení a zápis evitaDB vždy prochází
jednotlivé hodnoty. Podrobnosti najdete v části [Akcelerátory filtrování](../../use/schema.md#akcelerátory-filtrování).

</Note>

## Atribut začíná řetězcem

```evitaql-syntax
attributeStartsWith(
    argument:string!,
    argument:string!
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        název [atributu entity](../../use/schema.md#atributy), jehož hodnota má začínat řetězcem z druhého argumentu
    </dd>
    <dt>argument:string!</dt>
    <dd>
        libovolná hodnota, kterou chcete v hodnotě atributu vyhledat (rozlišuje malá a velká písmena)
    </dd>
</dl>

Omezení `attributeStartsWith` ověřuje, zda hodnota filtrovatelného nebo unikátního [atributu](../../use/data-model.md#atributy-unikátní-filtrovatelné-řaditelné-lokalizované) entity začíná zadaným řetězcem. Chová se stejně jako <LS to="e,j,r,g">[metoda `startsWith` v Javě](https://www.javatpoint.com/java-string-startswith)</LS><LS to="c">[metoda `StartsWith` v C#](https://learn.microsoft.com/en-us/dotnet/api/system.string.startswith)</LS>.
Rozlišuje malá a velká písmena, díky UTF-8 pracuje i se znaky národních abeced a vyžaduje přesnou shodu na začátku hodnoty atributu.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Produkty s řetězcem `garmin` na začátku hodnoty atributu `code`](/documentation/user/en/query/filtering/examples/string/attribute-starts-with.evitaql)

</SourceCodeTabs>

Dotaz vrátí několik stránek produktů, u kterých hodnota atributu *code* začíná řetězcem *garmin*.

<Note type="info">

<NoteTitle toggles="true">

##### Produkty s řetězcem `garmin` na začátku hodnoty atributu `code`

</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Produkty s řetězcem `garmin` na začátku hodnoty atributu `code`](/documentation/user/en/query/filtering/examples/string/attribute-starts-with.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Produkty s řetězcem `garmin` na začátku hodnoty atributu `code`](/documentation/user/en/query/filtering/examples/string/attribute-starts-with.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Produkty s řetězcem `garmin` na začátku hodnoty atributu `code`](/documentation/user/en/query/filtering/examples/string/attribute-starts-with.rest.json.md)</MDInclude>

</LS>

</Note>

<Note type="info">

Na rozdíl od [`attributeContains`](#atribut-obsahuje) a [`attributeEndsWith`](#atribut-končí-řetězcem) je toto omezení
rychlé i u velkých kolekcí a nepotřebuje
[akcelerátor filtrování](../../use/schema.md#akcelerátory-filtrování). evitaDB udržuje hodnoty seřazené, takže hodnoty
se stejným prefixem leží vedle sebe. Přejde rovnou na první hodnotu s hledaným prefixem a čte dál, dokud se prefix shoduje.
Zbytek hodnot přeskočí. Akcelerátor `SUBSTRING_SEARCH` proto omezení `attributeStartsWith` záměrně nepodporuje.
Mohl by ho jen zpomalit.

</Note>

## Atribut končí řetězcem

```evitaql-syntax
attributeEndsWith(
    argument:string!,
    argument:string!
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        název [atributu entity](../../use/schema.md#atributy), jehož hodnota má končit řetězcem z druhého argumentu
    </dd>
    <dt>argument:string!</dt>
    <dd>
        libovolná hodnota, kterou chcete v hodnotě atributu vyhledat (rozlišuje malá a velká písmena)
    </dd>
</dl>

Omezení `attributeEndsWith` ověřuje, zda hodnota filtrovatelného nebo unikátního [atributu](../../use/data-model.md#atributy-unikátní-filtrovatelné-řaditelné-lokalizované) entity končí zadaným řetězcem. Chová se stejně jako
<LS to="e,j,r,g">[metoda `endsWith` v Javě](https://www.javatpoint.com/java-string-endswith)</LS><LS to="c">[metoda `EndsWith` v C#](https://learn.microsoft.com/en-us/dotnet/api/system.string.endswith)</LS>.
Rozlišuje malá a velká písmena, díky UTF-8 pracuje i se znaky národních abeced a vyžaduje přesnou shodu na konci hodnoty atributu.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Produkty s řetězcem `solar` na konci hodnoty atributu `code`](/documentation/user/en/query/filtering/examples/string/attribute-ends-with.evitaql)

</SourceCodeTabs>

Dotaz vrátí několik produktů, u kterých hodnota atributu *code* končí řetězcem *solar*.

<Note type="info">

<NoteTitle toggles="true">

##### Produkty s řetězcem `solar` na konci hodnoty atributu `code`
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Produkty s řetězcem `solar` na konci hodnoty atributu `code`](/documentation/user/en/query/filtering/examples/string/attribute-ends-with.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Produkty s řetězcem `solar` na konci hodnoty atributu `code`](/documentation/user/en/query/filtering/examples/string/attribute-ends-with.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Produkty s řetězcem `solar` na konci hodnoty atributu `code`](/documentation/user/en/query/filtering/examples/string/attribute-ends-with.rest.json.md)</MDInclude>

</LS>

</Note>

<Note type="info">

<NoteTitle toggles="false">

##### Výkon na velkých kolekcích

</NoteTitle>

Běžný index řadí celé hodnoty. Co je *uvnitř* těchto hodnot, z něj evitaDB přímo nezjistí.
Při vyhodnocení omezení proto musí otestovat každou z různých hodnot atributu.
Pro několik tisíc různých hodnot je to dost rychlé. U stovek tisíc hodnot už jde o nejpomalejší část dotazu.

V takovém případě můžete atributu nastavit
[akcelerátor filtrování `SUBSTRING_SEARCH`](../../use/schema.md#vyhledávání-podřetězců). Tento dodatečný index najde
odpovídající hodnoty přímo, bez testování všech hodnot. Ovlivňuje jen rychlost dotazu. Při hledání vzoru kratšího než tři
znaky evitaDB dál testuje jednotlivé hodnoty.

Akcelerátor zabírá paměť a **musíte ho nastavit u atributu před vložením první entity**.
U kolekce, která už obsahuje data, ho zapnout nelze. U dotazů spuštěných v relaci pro čtení a zápis evitaDB vždy prochází
jednotlivé hodnoty. Podrobnosti najdete v části [Akcelerátory filtrování](../../use/schema.md#akcelerátory-filtrování).

</Note>