---
title: Cena
date: '9.6.2025'
perex: Tato kapitola se zabývá zpracováním cen s daní i bez daně pro B2C a B2B scénáře a také nastavením priorit výchozích ceníků pro zajištění konzistentních cen ve vašich dotazech.
author: Ing. Jan Novotný
proofreading: done
preferredLang: evitaql
translated: 'true'
commit: '0ab841a7baabfd773b73979fa8915b23035fc2bc'
---
## Typ ceny

```evitaql-syntax
priceType(
    argument:enum(WITH_TAX|WITHOUT_TAX)!
)
```

<dl>
    <dt>argument:enum(WITH_TAX|WITHOUT_TAX)!</dt>
    <dd>
        výběr typu ceny, který by měl být zohledněn při výpočtu prodejní ceny a
        filtrování nebo řazení podle ní
    </dd>
</dl>

Ve scénářích B2C jsou ceny obvykle zobrazovány s daní, aby spotřebitelé ihned viděli celkovou cenu nákupu,
v souladu s maloobchodními standardy a předpisy. Pro segment B2B je zobrazení cen bez daně zásadní, protože to
odpovídá jejich finančním procesům a umožňuje jim samostatně spravovat vratky DPH.

Proto je potřeba mít možnost řídit, s jakým typem ceny v dotazech pracujeme, protože by to vedlo k různým
výsledkům v různých nastaveních. Požadavek [`priceType`](price.md#typ-ceny) nám to umožňuje.

Požadavek <LS to="j,e,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/PriceType.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/PriceType.cs</SourceClass></LS>
určuje, jaký typ ceny se použije při výpočtu prodejní ceny a filtrování nebo řazení podle ní. Pokud není
tento požadavek specifikován, **výchozí je cena s daní**.

U produktu s variantami (`LOWEST_PRICE`
[práce s vnitřními záznamy](../../deep-dive/price-for-sale-calculation.md#rozšíření-pro-produktové-varianty)), typ ceny
určuje prodávanou variantu a hranice cenového rozpětí porovnáním uložených částek s plnou přesností.
Doprovodné ceny pocházejí z vybrané varianty, přičemž konkurenční ceny v rámci každého ceníku jsou řazeny podle
uložené čisté částky a poté podle ID ceny, od nejnižší.

Načtená entita také používá typ ceny z dotazu, když voláte `getPriceForSale` s explicitní měnou,
časem vyhodnocení a seřazenými ceníky. Viz
[uložené a indexované ceny](../../deep-dive/price-for-sale-calculation.md#uložené-a-indexované-ceny) pro informace,
jak dotazová porovnání a reportování entit používají různou přesnost.

Následující dotaz vybere produkty, které odpovídají inkluzivnímu indexovanému rozpětí od `€100` do `€103` s daní.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad dotazu pro filtrování produktů s cenou mezi `€100` a `€103`](/documentation/user/en/query/requirements/examples/price/price-type.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledky filtrované podle ceny mezi €100 a €103

</NoteTitle>

Výsledek obsahuje některé produkty, které můžete vidět v následující tabulce:

<LS to="e,j,c">

<MDInclude>[Výsledky filtrované podle ceny mezi €100 a €103](/documentation/user/en/query/requirements/examples/price/price-type.evitaql.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.recordPage">[Výsledky filtrované podle ceny mezi €100 a €103](/documentation/user/en/query/requirements/examples/price/price-type.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledky filtrované podle ceny mezi €100 a €103](/documentation/user/en/query/requirements/examples/price/price-type.rest.json.md)</MDInclude>

</LS>

`alcatel-3` je produkt s variantami. Jeho varianta za €100 odpovídá zadanému rozsahu a produkt uvádí svou nejlevnější
variantu za €80.

</Note>

Pokud je však uživatel právnickou osobou a může si odečíst DPH z ceny, pravděpodobně bude chtít najít všechny produkty
v tomto rozsahu s cenou bez daně. K tomu je potřeba upravit dotaz a přidat požadavek `priceType`:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad dotazu pro filtrování produktů s cenou mezi `€100` a `€103` bez daně](/documentation/user/en/query/requirements/examples/price/price-type-without-tax.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Odlišné výsledky filtrované podle ceny mezi €100 a €103 bez daně

</NoteTitle>

S `WITHOUT_TAX` dotaz najde tyto produkty za €102,48 bez daně. Výsledek také ukazuje jejich cenu €124,00
s daní.

<LS to="e,j,c">

<MDInclude>[Odlišné výsledky filtrované podle ceny mezi €100 a €103 bez daně](/documentation/user/en/query/requirements/examples/price/price-type-without-tax.evitaql.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.recordPage">[Odlišné výsledky filtrované podle ceny mezi €100 a €103 bez daně](/documentation/user/en/query/requirements/examples/price/price-type-without-tax.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Odlišné výsledky filtrované podle ceny mezi €100 a €103 bez daně](/documentation/user/en/query/requirements/examples/price/price-type-without-tax.rest.json.md)</MDInclude>

</LS>

</Note>

## Výchozí doprovodné ceníky

```evitaql-syntax
defaultAccompanyingPriceLists(
    argument:string+
)
```

<dl>
    <dt>argument:string+</dt>
    <dd>
        Povinné určení jednoho nebo více názvů ceníků v pořadí od nejpreferovanějšího po nejméně preferovaný.
    </dd>
</dl>

Požadavek <LS to="j,e,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/DefaultAccompanyingPriceLists.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/DefaultAccompanyingPrice.cs</SourceClass></LS>
nastavuje v rámci dotazu prioritu ceníků pro požadavky [`accompanyingPriceContent`](fetching.md#doprovodný-obsah-ceny),
které neuvádějí vlastní pořadí ceníků. Nastavte jej na nejvyšší úrovni dotazu, abyste mohli stejné pořadí znovu použít
vnořených požadavcích [`entityFetch`](fetching.md#entity-fetch).