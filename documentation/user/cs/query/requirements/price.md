---
title: Cena
date: '9.6.2025'
perex: Tato kapitola se zabývá zpracováním cen s daní i bez daně pro B2C a B2B scénáře a také nastavením výchozích priorit ceníků pro zajištění konzistentních cen ve vašich dotazech.
author: Ing. Jan Novotný
proofreading: done
preferredLang: evitaql
translated: 'true'
commit: '3081ea7579f746b7c43c2945d09c3e547bb3ca82'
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
        typ ceny pro výpočet prodejní ceny a pro filtrování
        nebo řazení podle ní
    </dd>
</dl>

Při prodeji spotřebitelům (B2C) se ceny obvykle zobrazují s daní, aby zákazníci v souladu s maloobchodními
standardy a předpisy hned viděli celkovou cenu nákupu. Při prodeji firmám (B2B) jsou důležité ceny bez daně,
protože odpovídají jejich finančním procesům a umožňují jim řešit odpočet DPH samostatně.

Výsledky dotazu se tedy mohou lišit podle toho, s jakým typem ceny pracuje. Typ ceny můžete zvolit požadavkem
[`priceType`](price.md#typ-ceny).

Požadavek <LS to="j,e,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/PriceType.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/PriceType.cs</SourceClass></LS>
určuje, jaký typ ceny se použije při výpočtu prodejní ceny a filtrování nebo řazení podle ní. Pokud požadavek
neuvedete, **použije se cena s daní**.

U produktu s variantami (`LOWEST_PRICE`
[způsob zpracování vnitřních záznamů](../../deep-dive/price-for-sale-calculation.md#rozšíření-pro-produktové-varianty))
rozhoduje typ ceny o tom, která varianta se použije jako prodejní a kde budou hranice cenového rozpětí.
Při výběru se porovnávají uložené částky s plnou přesností. Doprovodné ceny pocházejí z vybrané varianty.
V každém ceníku se kandidáti řadí vzestupně podle uložené částky bez daně a při shodě podle ID ceny.

Při volání `getPriceForSale` na načtené entitě se použije typ ceny z dotazu, i když výslovně zadáte měnu,
čas vyhodnocení a pořadí ceníků. Kapitola o
[uložených a indexovaných cenách](../../deep-dive/price-for-sale-calculation.md#uložené-a-indexované-ceny)
popisuje rozdíl mezi přesností porovnávání v dotazu a přesností cen vracených entitou.

Následující dotaz vybere produkty s indexovanou cenou s daní v rozpětí od `€100` do `€103` včetně.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad dotazu pro filtrování produktů s cenou mezi `€100` a `€103`](/documentation/user/en/query/requirements/examples/price/price-type.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledky filtrované podle ceny mezi €100 a €103

</NoteTitle>

Produkty, které dotaz vrátí, najdete v následující tabulce:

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

Pokud je však zákazník právnickou osobou a může si odečíst DPH, pravděpodobně bude hledat produkty, jejichž cena
bez daně spadá do tohoto rozpětí. K tomu stačí do dotazu přidat požadavek `priceType`:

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
        povinný seznam jednoho nebo více názvů ceníků v pořadí od nejvyšší priority po nejnižší
    </dd>
</dl>

Požadavek <LS to="j,e,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/DefaultAccompanyingPriceLists.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/DefaultAccompanyingPriceLists.cs</SourceClass></LS>
nastavuje v rámci dotazu prioritu ceníků pro požadavky [`accompanyingPriceContent`](fetching.md#načítání-doprovodných-cen),
které neuvádějí vlastní pořadí ceníků. Nastavte jej na nejvyšší úrovni dotazu, abyste mohli stejné pořadí použít
i ve vnořených požadavcích [`entityFetch`](fetching.md#entity-fetch).