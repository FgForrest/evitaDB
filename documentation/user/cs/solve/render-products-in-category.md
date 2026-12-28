---
title: Zobrazení produktů v kategorii
perex: Výpis a filtrování produktů přiřazených k hierarchické entitě (obvykle kategorii) patří mezi nejběžnější úkoly v katalogových e-commerce systémech. Zároveň však patří mezi nejnáročnější z hlediska výkonu a použitelnosti. Tento článek přináší sadu osvědčených postupů a příkladů pro implementaci této funkcionality ve vaší aplikaci.
date: '11.5.2026'
author: Ing. Jan Novotný
proofreading: done
translated: 'true'
commit: c86f591d9e8eed4689939f543a989ccfdce87c24
---
Typická stránka s výpisem produktů může vypadat takto:

[![Stránka s výpisem produktů v kategorii na Alzashop.com](../../en/solve/assets/filtering-products-in-category/category-listing.png "Stránka s výpisem kategorií z Alzashop.com")](../../en/solve/assets/filtering-products-in-category/category-listing.png)

Obvykle se skládá z těchto částí:

1. podrobný [popis kategorie](#popis-kategorie)
2. výpis produktů, někdy v několika variantách:
    - [běžný stránkovaný seznam](#výpis-produktů)
    - [N nejprodávanějších produktů](#nejprodávanější-produkty)
    - naposledy prohlížené produkty
3. menu kategorií na několika místech:
    - [drobečková navigace](#drobečková-navigace)
    - [strom kategorií](render-category-menu.md#hybridní-menu)
    - [výpis podkategorií](render-category-menu.md#výpis-podkategorií)
4. možnosti filtrování a řazení:
    - [cenový filtr](#cenový-filtr)
    - [fasetové filtrování](#fasetové-filtrování)
    - [vyhledávací pole](external-fulltext.md)
    - [možnosti řazení](#možnosti-řazení)

Na schématu naší ukázkové datové sady si ukážeme dotazy, kterými získáte potřebná data. Menu kategorií je obsáhlejší téma, kterému se věnujeme v [samostatném článku](render-category-menu.md).

## Popis kategorie

Stránka s výpisem produktů obvykle začíná názvem a popisem kategorie. Obojí získáte, když podle jedinečné URL načtete entitu kategorie v požadovaném jazyce:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání popisu kategorie](/documentation/user/en/solve/examples/filtering-products-in-category/category-description.evitaql)

</SourceCodeTabs>

Dotaz vrátí tato data:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek pro popis kategorie](/documentation/user/en/solve/examples/filtering-products-in-category/category-description.evitaql.json.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Výsledek pro popis kategorie](/documentation/user/en/solve/examples/filtering-products-in-category/category-description.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Výsledek pro popis kategorie](/documentation/user/en/solve/examples/filtering-products-in-category/category-description.rest.json.md)</MDInclude>

</LS>

## Drobečková navigace

Drobečková navigace se v e-shopech běžně používá k návratu do nadřazených kategorií, i když sama o sobě netvoří klasické menu kategorií. Data pro ni získáte ze dvou zdrojů:

1. přímo z entity kategorie, z referencí na entity a jejich údajů o nadřazených kategoriích
2. z výpisu produktů pomocí požadavku [`parents`](../query/requirements/hierarchy.md#předci)

První možnost využijete na stránce kategorie s výpisem produktů i na detailu produktu. Na detailu produktu druhá možnost obvykle nepřipadá v úvahu, protože tam filtr [`hierarchyWithin`](../query/filtering/hierarchy.md#hierarchywithin) není potřeba, a dotaz ho tedy neobsahuje.

Nejprve se podívejme, jak získat drobečkovou navigaci z entity kategorie:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání dat pro drobečkovou navigaci](/documentation/user/en/solve/examples/filtering-products-in-category/breadcrumb-category.evitaql)

</SourceCodeTabs>

Údaje o nadřazené kategorii najdete přímo v entitě kategorie:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek pro drobečkovou navigaci kategorie](/documentation/user/en/solve/examples/filtering-products-in-category/breadcrumb-category.evitaql.json.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Výsledek pro drobečkovou navigaci kategorie](/documentation/user/en/solve/examples/filtering-products-in-category/breadcrumb-category.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Výsledek pro drobečkovou navigaci kategorie](/documentation/user/en/solve/examples/filtering-products-in-category/breadcrumb-category.rest.json.md)</MDInclude>

</LS>

Dotaz filtruje podle jazykového nastavení, takže drobečková navigace sahá jen k nejvyšší kategorii, která v daném jazyce poskytuje požadované atributy. Pokud potřebujete i kategorie nad ní, podívejte se na [chování nadřazených uzlů v hierarchii](../query/requirements/fetching.md#chování-rodičů-v-hierarchii).

U konkrétního produktu je získání drobečkové navigace složitější. Produkt totiž může patřit do více kategorií, stejně jako v našem příkladu:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání dat pro drobečkovou navigaci](/documentation/user/en/solve/examples/filtering-products-in-category/breadcrumb-product.evitaql)

</SourceCodeTabs>

Údaje o nadřazených kategoriích jsou v referenci *categories*. Produkt patří do dvou kategorií, *Macbooks* a *Produkty v přípravě*, a každá má v hierarchii úplně jinou cestu. Pro drobečkovou navigaci musíte jednu z nich vybrat, například nejdelší cestu nebo cestu k naposledy navštívené kategorii.

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek pro drobečkovou navigaci produktu](/documentation/user/en/solve/examples/filtering-products-in-category/breadcrumb-product.evitaql.json.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Výsledek pro drobečkovou navigaci produktu](/documentation/user/en/solve/examples/filtering-products-in-category/breadcrumb-product.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Výsledek pro drobečkovou navigaci produktu](/documentation/user/en/solve/examples/filtering-products-in-category/breadcrumb-product.rest.json.md)</MDInclude>

</LS>

## Výpis produktů

Pro výpis produktů v kategorii vyhledejte entity typu `product` a omezte je podle reference `categories`. Ta odkazuje na kategorii s jedinečnou URL *„/en/smartwatches“*:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání výpisu produktů](/documentation/user/en/solve/examples/filtering-products-in-category/product-listing.evitaql)

</SourceCodeTabs>

Dotaz vedle filtru reference `categories` obsahuje další filtry a požadavky. Nejprve si projdeme filtry:

1. <LS to="e,j,c">**`entityLocaleEquals("en")`**</LS><LS to="g,r">**`entityLocaleEquals: en`**</LS> – vybere jen produkty s anglickou lokalizací.
2. <LS to="e,j,c">**`hierarchyWithin("categories", attributeEquals("url", "/en/smartwatches"))`**</LS><LS to="g,r">**`hierarchyCategoriesWithin: { ofParent: { attributeUrlEquals: "/en/smartwatches" } }`**</LS> – vybere jen produkty z kategorie s URL *„/en/smartwatches“* a jejích podkategorií.
3. <LS to="e,j,c">**`attributeEquals("status", "ACTIVE")`**</LS><LS to="g,r">**`attributeStatusEquals: "ACTIVE"`**</LS> – vybere jen veřejné produkty. Produkty ve stavu *PRIVATE* vidí jen zaměstnanci, kteří je připravují ke zveřejnění.
4. <LS to="e,j,c">**`or(attributeInRangeNow("validity"), attributeIsNull("validity"))`**</LS><LS to="g,r">**`or: [ { attributeValidityInRangeNow: true }, { attributeValidityIs: NULL } ]`**</LS> – vybere jen produkty, jejichž platnost zahrnuje aktuální okamžik nebo které nemají platnost nastavenou.
5. <LS to="e,j,c">**`referenceHaving("stocks", attributeGreaterThan("quantityOnStock", 0))`**</LS><LS to="g,r">**`referenceStocksHaving: [ { attributeQuantityOnStockGreaterThan: 0 } ]`**</LS> – vybere jen produkty s kladným množstvím alespoň v jednom skladu.
6. <LS to="e,j,c">**`priceInCurrency("EUR"), priceInPriceLists("basic"), priceValidInNow()`**</LS><LS to="g,r">**`priceInCurrency: EUR, priceInPriceLists: ["basic"], priceValidInNow: true`**</LS> – vybere jen produkty s platnou cenou v eurech v ceníku *basic*.

Požadavek `entityFetch` načte také údaje potřebné pro zobrazení dlaždic produktů:

1. <LS to="e,j,c">**`attributeContent("name")`**</LS><LS to="r">**`attributeContent: ["name"]`**</LS><LS to="g">**`attributes { name }`**</LS> – získá název produktu
2. <LS to="e,j,c">**`referenceContentWithAttributes("stocks", attributeContent("quantityOnStock"))`**</LS><LS to="r">**`referenceStocksContentWithAttributes: { attributeContent: ["quantityOnStock"] }`**</LS><LS to="g">**`stocks { attributes { quantityOnStock } }`**</LS> – získá množství skladem
3. <LS to="e,j,c">**`priceContentRespectingFilter("reference")`**</LS><LS to="r">**`priceContentRespectingFilter: ["reference"]`**</LS><LS to="g">**`priceForSale { ... reference: accompanyingPrice(priceLists: ["reference"]) { ... } }`**</LS> – získá prodejní cenu a referenční cenu pro výpočet slevy

Omezení `page(1, 16)` vyžádá jen první stránku s 16 produkty.

Dotaz vychází z modelu produktů v ukázkové datové sadě. Ve své aplikaci budete nejspíš používat jiný model, ale dotaz můžete sestavit podle stejného principu.

Výsledkem dotazu je seznam produktů s jejich atributy a referencemi:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek pro výpis produktů](/documentation/user/en/solve/examples/filtering-products-in-category/product-listing.evitaql.json.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Výsledek pro výpis produktů](/documentation/user/en/solve/examples/filtering-products-in-category/product-listing.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Výsledek pro výpis produktů](/documentation/user/en/solve/examples/filtering-products-in-category/product-listing.rest.json.md)</MDInclude>

</LS>

### Nejprodávanější produkty

Pro výpis nejprodávanějších produktů použijte podobný dotaz s jiným řazením a pravděpodobně i jinou velikostí stránky. Pro přehlednost v příkladu uvádíme jen nezbytné části dotazu:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání nejprodávanějších produktů](/documentation/user/en/solve/examples/filtering-products-in-category/top-selling-products.evitaql)

</SourceCodeTabs>

V praxi nejspíš přidáte podobná omezení jako u běžného výpisu produktů.

<Note type="info">

Plánujeme umožnit, aby jeden dotaz mohl vrátit několik sad výsledků s různým řazením. Podrobnosti najdete v [issue #479](https://github.com/FgForrest/evitaDB/issues/479). Až funkci doplníme, aktualizujeme i tento článek.

</Note>

Výsledek dotazu je následující:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek pro nejprodávanější produkty](/documentation/user/en/solve/examples/filtering-products-in-category/top-selling-products.evitaql.json.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Výsledek pro nejprodávanější produkty](/documentation/user/en/solve/examples/filtering-products-in-category/top-selling-products.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Výsledek pro nejprodávanější produkty](/documentation/user/en/solve/examples/filtering-products-in-category/top-selling-products.rest.json.md)</MDInclude>

</LS>

## Fasetové filtrování

Stránka s výpisem produktů obvykle obsahuje fasetové filtry, kterými uživatel může zúžit seznam produktů. evitaDB je sestavuje z referencí na entity, které mají zapnuté fasetování (*faceted*). Můžete si je vyžádat pro všechny dostupné reference, obvykle ale stačí vybrat ty, které se hodí pro danou stránku, a určit pořadí hlavních skupin faset. V naší datové sadě má například reference `categories` zapnuté fasetování. Filtr kategorií se hodí na detail značky, zatímco filtr značek na detail kategorie.

Na detailu kategorie chceme zobrazit filtry `brand` a `parameterValues`. Začneme jednodušším filtrem značek, na kterém hned uvidíme případ, kdy už uživatel některé fasety vybral:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání fasetových filtrů značek](/documentation/user/en/solve/examples/filtering-products-in-category/faceted-search-brand.evitaql)

</SourceCodeTabs>

Dotaz vrátí značky vzestupně podle názvu. Značka *Apple* je označená jako vybraná, protože ji uživatel vybral v kontejneru `userFilter`. Odpověď obsahuje i vypočítané údaje pro zobrazení filtru. V rozhraní je použijte takto:

1. Fasety označené jako `requested` zobrazte jako *zaškrtnuté*.
2. Fasety s hodnotou `impact.hasSense` nastavenou na `false` zobrazte jako *neaktivní*. Jejich výběr by nevrátil žádný výsledek.
3. Pokud uživatel ve skupině vybral alespoň jednu fasetu označenou jako `requested`, uvádějte u faset této skupiny za názvem v závorce `impact.difference`. Udává, kolik produktů by výběr dané reference přidal do výsledné množiny. Někdy se zobrazuje jen kladná změna.
4. U ostatních faset uvádějte za názvem v závorce `count`, tedy počet produktů, které danou referenci mají.

Při uživatelském testování se tento způsob zobrazení filtru ukázal jako nejsrozumitelnější. Můžete ale vyzkoušet i vlastní nastavení. Podle těchto pravidel by filtr vypadal takto:

<MDInclude sourceVariable="extraResults.ReferenceSummary">[Výsledek pro fasetové filtry značek](/documentation/user/en/solve/examples/filtering-products-in-category/faceted-search-brand.evitaql.string.md)</MDInclude>

Reference na značku je jednoduchá. U hodnot parametrů navíc potřebujeme seskupit příbuzné hodnoty, například *modrou* a *červenou* pod parametr *barva*. Zobrazení parametru ve filtru chceme řídit vlastností na entitě parametru. Správce pak může jednotlivé parametry do filtru zařadit nebo z něj odebrat přepínačem v administraci.

Ve filtru chceme také zobrazit lokalizované názvy referencovaných entit a řadit podle jejich vlastnosti `order`. I proto evitaDB staví fasetové filtry na referencích. Některé databázové stroje je staví na atributech entit.

Výsledný dotaz na fasety vypadá takto:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání fasetových filtrů](/documentation/user/en/solve/examples/filtering-products-in-category/faceted-search.evitaql)

</SourceCodeTabs>

Podle stejných pravidel zobrazíme výsledek takto:

<MDInclude sourceVariable="extraResults.ReferenceSummary">[Výsledek pro fasetové filtry značek a parametrů](/documentation/user/en/solve/examples/filtering-products-in-category/faceted-search.evitaql.string.md)</MDInclude>

<Note type="question">

<NoteTitle toggles="true">

##### Proč jsou barvy jako *Red*, *Gold* a *Pink* neaktivní?
</NoteTitle>

V ukázkové datové sadě jsou tyto hodnoty referencované ve dvou různých skupinách parametrů s názvem *Color*. Samostatně vybraná faseta odpovídá jen produktům, které na ni odkazují ve všech jejích skupinách (viz [skupiny faset patří referencím](../query/filtering/references.md#skupiny-faset-patří-referencím)). Žádné chytré hodinky na tyto hodnoty neodkazují v obou skupinách. Výběr kterékoli z nich by tedy nevrátil žádný produkt, jak ukazuje odhad dopadu. Pokud má hodnota ve filtru tvořit jedinou volbu, odkazujte na ni pouze v jedné skupině.

</Note>

Oba požadavky nakonec použijete v jednom dotazu. Než [vše spojíme](#kompletní-dotazy-na-výpis-produktů-včetně-filtrování-a-řazení), projdeme si ještě další požadavky pro detail kategorie.

## Cenový filtr

Cena často rozhoduje o tom, zda si uživatel produkt koupí. Řazení podle ceny a cenový filtr proto na stránce s výpisem produktů patří k nejdůležitějším funkcím. Cenový filtr doporučujeme zobrazit jako posuvník pro výběr rozsahu s histogramem, který ukáže rozložení cen produktů.

Podívejme se, jak dotaz vypadá, když už uživatel vybral cenový rozsah:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání cenového filtru](/documentation/user/en/solve/examples/filtering-products-in-category/price-filter.evitaql)

</SourceCodeTabs>

<Note type="warning">

V kontejneru `userFilter` je jen `priceBetween`. Ostatní cenová omezení jsou proto povinná a platí při každém výpočtu výsledných dat.

</Note>

Výsledek dotazu je následující:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.PriceHistogram">[Výsledek pro cenový filtr](/documentation/user/en/solve/examples/filtering-products-in-category/price-filter.evitaql.json.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.priceHistogram">[Výsledek pro cenový filtr](/documentation/user/en/solve/examples/filtering-products-in-category/price-filter.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude sourceVariable="extraResults.priceHistogram">[Výsledek pro cenový filtr](/documentation/user/en/solve/examples/filtering-products-in-category/price-filter.rest.json.md)</MDInclude>

</LS>

Minimální a maximální cenu najdete přímo v objektu `priceHistogram` (`min` a `max`) a jednotlivé buckety s dolní hranicí najdete v poli `buckets`. Údaj `overallCount` udává celkový počet produktů v histogramu. V našem případě odpovídá počtu produktů v kategorii, protože všechna omezení pro výběr produktů jsou povinná.

Buckety, které se překrývají s rozsahem vybraným uživatelem, jsou označené jako `requested`. Můžete je zvýraznit třeba jinou barvou.

## Jak spojit fasety s cenovým histogramem

Na úvodní stránce evitaDB je ve výpisu chytrých hodinek předem vybraná značka *Apple*. V ukázkovém katalogu
jí odpovídá primární klíč `66465`. Dotaz načte první čtyři hodinky a jejich aktuální ceny v eurech z ceníku
`basic`. V ukázkových datech odpovídá filtru celkem 85 produktů.

Ze stejné odpovědi můžete vykreslit i panel filtrů. U každé značky a materiálu zjistíte, jak by se po výběru
dané možnosti změnil počet výsledků. Pro cenový filtr dotaz požaduje histogram s deseti intervaly.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Chytré hodinky Apple s filtry značky a materiálu](/documentation/user/en/solve/examples/filtering-products-in-category/smartwatch-faceted-search.evitaql)

</SourceCodeTabs>

## Možnosti řazení

Poslední částí stránky s výpisem produktů je řazení. Volby řazení se obvykle zobrazují v rozbalovacím seznamu nebo jako záložky. Mezi nejčastější patří:

1. **Relevance** je výchozí volba a obvykle vychází z vlastnosti, která u produktu určuje jeho pořadí. V našem příkladu použijeme <LS to="e,j,c">`orderBy(attributeNatural("order", ASC))`</LS><LS to="g,r">`orderBy: [ { attributeOrderNatural: ASC } ]`</LS>.
2. **Cena** umožňuje řadit od nejnižší nebo nejvyšší ceny. Pro sestupné řazení použijeme <LS to="e,j,c">`orderBy(priceNatural(DESC))`</LS><LS to="g,r">`orderBy: [ { priceNatural: DESC } ]`</LS>.
3. **Oblíbenost** řadí například podle počtu prodejů nebo zobrazení. V našem příkladu použijeme <LS to="e,j,c">`orderBy(attributeNatural("rating", DESC))`</LS><LS to="g,r">`orderBy: [ { attributeRatingNatural: DESC } ]`</LS>.
4. **Abecedně** řadí podle názvu vzestupně nebo sestupně. Pro vzestupné řazení použijeme <LS to="e,j,c">`orderBy(attributeNatural("name", ASC))`</LS><LS to="g,r">`orderBy: [ { attributeNameNatural: ASC } ]`</LS>.

Řazení je poměrně jednoduché, proto si celé dotazy ukážeme až v následující části, kde spojíme všechny údaje pro stránku s výpisem produktů.

## Kompletní dotazy na výpis produktů včetně filtrování a řazení

Z předchozích ukázek sestavíme dva dotazy. První načte detail kategorie s drobečkovou navigací:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Detail kategorie s drobečkovou navigací](/documentation/user/en/solve/examples/filtering-products-in-category/category-details-with-breadcrumb.evitaql)

</SourceCodeTabs>

Druhý načte výpis produktů. Dotaz na nejprodávanější produkty by byl jen jednodušší variantou s jiným řazením:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Výpis produktů s fasetovými filtry a možnostmi řazení](/documentation/user/en/solve/examples/filtering-products-in-category/product-listing-with-facets-and-sorting.evitaql)

</SourceCodeTabs>

K zobrazení detailu kategorie s výpisem produktů tedy stačí dva nebo tři dotazy. Dotaz na výpis produktů působí složitě, ale ve srovnání s dotazy, které byste potřebovali v jiných databázových strojích, je poměrně přímočarý.