---
title: Filtrování podle rozsahu
date: '17.1.2023'
perex: Filtrování podle rozsahu se používá k filtrování entit podle hodnoty jejich atributů, které jsou typu rozsah. Umožňuje zúžit množinu entit na ty, jejichž atribut rozsahu zahrnuje hodnotu parametru. Pokud je hodnota parametru sama o sobě rozsahem, budou vybrány pouze ty entity, jejichž rozsahový atribut se překrývá s tímto rozsahem.
author: Ing. Jan Novotný
proofreading: done
preferredLang: evitaql
translated: 'true'
commit: ecc9ddd4a929f8020bca123be8bf4b2ed9b635b7
---
<Note type="info">
Pro omezení v této kapitole platí obecná pravidla pro práci s datovými typy a poli ze
[základů dotazovacího jazyka](../basics.md#obecná-pravidla-dotazů).
</Note>

## Atribut v rozsahu

```evitaql-syntax
attributeInRange(
    argument:string!,
    argument:comparable!
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        název [atributu entity](../../use/schema.md#atributy), jehož hodnota je [číselný rozsah](../../use/data-types.md#numberrange)
        nebo [časový rozsah](../../use/data-types.md#datetimerange). Hodnota druhého argumentu musí ležet uvnitř
        rozsahu nebo na jeho hranici
    </dd>
    <dt>argument:comparable!</dt>
    <dd>
        hodnota, která musí spadat do rozsahu atributu, aby entita vyhověla omezení
    </dd>
</dl>

`attributeInRange` ověřuje, zda hodnota druhého argumentu spadá do rozsahu atributu.
Započítávají se i hodnoty na začátku a na konci rozsahu.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Produkty platné v prosinci 2023](/documentation/user/en/query/filtering/examples/range/attribute-in-range.evitaql)
</SourceCodeTabs>

Dotaz vrátí produkty, jejichž *rozsah platnosti* zahrnuje okamžik „2023-12-05T12:00:00+01:00“. Jde o produkty
určené pro vánoční výprodej. V praxi byste toto omezení nejspíš spojili pomocí
[logického operátoru OR](logical.md#or) s [ověřením, zda je hodnota atributu](comparable.md#atribut-existuje) `NULL`.
Zahrnuli byste tak i produkty, které atribut s časovým rozsahem nemají.

<Note type="info">

<NoteTitle toggles="true">

##### Produkty platné v prosinci 2023
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Produkty platné v prosinci 2023](/documentation/user/en/query/filtering/examples/range/attribute-in-range.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Produkty platné v prosinci 2023](/documentation/user/en/query/filtering/examples/range/attribute-in-range.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Produkty platné v prosinci 2023](/documentation/user/en/query/filtering/examples/range/attribute-in-range.rest.json.md)</MDInclude>

</LS>

</Note>

## Aktuální čas v rozsahu atributu

```evitaql-syntax
attributeInRangeNow(
    argument:string!
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        název [atributu entity](../../use/schema.md#atributy), jehož hodnota je [číselný rozsah](../../use/data-types.md#numberrange)
        nebo [časový rozsah](../../use/data-types.md#datetimerange). Aktuální datum a čas musí ležet uvnitř rozsahu
        nebo na jeho hranici
    </dd>
</dl>

`attributeInRangeNow` ověřuje, zda aktuální datum a čas spadají do rozsahu atributu.
Do rozsahu se počítá i okamžik přesně na jeho začátku nebo konci.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Produkty platné nyní](/documentation/user/en/query/filtering/examples/range/attribute-in-range-now.evitaql)
</SourceCodeTabs>

Dotaz vrátí seznam produktů, jejichž *rozsah platnosti* zahrnuje aktuální datum a čas. Výsledek ukázkového dotazu
tu neuvádíme, protože závisí na okamžiku spuštění a může se měnit.