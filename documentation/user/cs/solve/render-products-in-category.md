---
title: Zobrazení produktů v kategorii
perex: Výpis a filtrování produktů přiřazených k hierarchické entitě (obvykle kategorii) patří mezi nejběžnější úkoly v katalogových e-commerce systémech. Zároveň však patří mezi nejnáročnější z hlediska výkonu a použitelnosti. Tento článek přináší sadu osvědčených postupů a příkladů pro implementaci této funkcionality ve vaší aplikaci.
date: '11.5.2026'
author: Ing. Jan Novotný
proofreading: done
translated: 'true'
commit: db22fc3114a674fa1d094ea1840cd6e6f3959f88
---
Typická stránka s výpisem produktů může vypadat takto:

[![Stránka s výpisem kategorií z Alzashop.com](../../en/solve/assets/filtering-products-in-category/category-listing.png "Stránka s výpisem kategorií z Alzashop.com")](assets/filtering-products-in-category/category-listing.png)

Obvykle se skládá z následujících typických bloků:

1. [popis kategorie](#popis-kategorie) s bohatým obsahem
2. výpis produktů — někdy v různých variantách:
    - [běžný stránkovaný seznam](#výpis-produktů)
    - [N nejprodávanějších produktů](#nejprodávanější-produkty)
    - naposledy navštívené produkty
3. menu kategorií - na více místech:
    - [drobečková navigace](#drobečková-navigace)
    - [strom kategorií](render-category-menu.md#hybridní-menu)
    - [výpis podkategorií](render-category-menu.md#výpis-podkategorií)
4. možnosti filtrování a řazení:
    - [cenový filtr](#cenový-filtr)
    - [filtrování podle facety](#filtrování-podle-facety)
    - [vyhledávací pole](external-fulltext.md)
    - [možnosti řazení](#možnosti-řazení)

V tomto článku vysvětlíme, jaké dotazy lze použít k získání všech potřebných dat na základě schématu našeho demo datasetu. Pouze třetí blok - výpis kategorií - bude pokryt v [samostatném článku](render-category-menu.md), protože jeho rozsah je poměrně velký a zaslouží si vlastní analýzu.

## Popis kategorie

Stránka s výpisem produktů obvykle začíná názvem a popisem kategorie. Tyto informace jsou snadno dostupné načtením entity kategorie v konkrétním jazyce prostřednictvím její unikátní URL:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání popisu kategorie](/documentation/user/en/solve/examples/filtering-products-in-category/category-description.evitaql)

</SourceCodeTabs>

To vrátí požadovaná data:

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

Drobečková navigace není typické menu kategorií, ale často se používá v e-commerce aplikacích. Pomáhá uživateli vrátit se zpět do nadřazených kategorií. Lze ji získat ze dvou zdrojů:

1. z entity kategorie samotné – prostřednictvím referencí na entity a jejich informací o rodiči
2. z výpisu produktů – jako požadavek menu [`parents`](../query/requirements/hierarchy.md#parents)

První možnost je univerzálnější a lze ji použít nejen pro stránku detailu kategorie s výpisem produktů, ale také pro stránku detailu produktu, kde druhá možnost není použitelná, protože dotaz na detail produktu obvykle neobsahuje filtr [`hierarchyWithin`](../query/filtering/hierarchy.md#hierarchy-within) (protože ho tam nepotřebujeme).

Nejprve se podívejme, jak získat drobečkovou navigaci z entity kategorie:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání dat pro drobečkovou navigaci](/documentation/user/en/solve/examples/filtering-products-in-category/breadcrumb-category.evitaql)

</SourceCodeTabs>

Jak vidíte, požadované informace o rodiči jsou součástí samotné entity kategorie:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek pro drobečkovou navigaci kategorie](/documentation/user/en/solve/examples/filtering-products-in-category/breadcrumb-category.evitaql.json.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Výsledek pro drobečkovou navigaci kategorie](/documentation/user/en/solve/examples/filtering-products-in-category/breadcrumb-category.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Výsledek pro drobečkovou navigaci kategorie](/documentation/user/en/solve/examples/filtering-products-in-category/breadcrumb-category.rest.json.md)</MDInclude>

</LS>

Protože je dotaz filtrován podle lokalizace, drobečková navigace sahá pouze tak vysoko, jak kategorie, které v ní mohou dodat požadované atributy – pokud potřebujete i ty nad nimi, podívejte se na [chování rodičů v hierarchii](../query/requirements/fetching.md#chování-rodičů-v-hierarchii).

Nyní se podívejme, jak získat drobečkovou navigaci pro konkrétní produkt. Zde je situace složitější, protože produkt může (a v našem příkladu i skutečně) patřit do více kategorií:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání dat pro drobečkovou navigaci](/documentation/user/en/solve/examples/filtering-products-in-category/breadcrumb-product.evitaql)

</SourceCodeTabs>

V tomto případě jsou informace o rodičích součástí reference *categories* produktu a můžete vidět, že produkt patří do dvou takových kategorií: *Macbooks* a *Produkty v přípravě*. Obě mají zcela odlišné cesty rodičovských kategorií. Pro vykreslení drobečkové navigace byste museli zvolit jednu z těchto cest pomocí nějaké heuristiky (například nejdelší cesta, naposledy navštívená kategorie apod.).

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

Pro výpis produktů v kategorii je potřeba provést dotaz, který získá všechny produkty přiřazené ke kategorii. To se provádí dotazem na entitu `product` a filtrováním podle reference `categories` – která ukazuje na kategorii podle její unikátní URL *"/en/smartwatches"*:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání výpisu produktů](/documentation/user/en/solve/examples/filtering-products-in-category/product-listing.evitaql)

</SourceCodeTabs>

Dotaz je pravděpodobně složitější, než byste čekali. Nejde jen o jednoduchý filtr reference `categories`, ale obsahuje mnoho dalších filtrů a požadavků. Pojďme si je rozebrat:

1. <LS to="e,j,c">entityLocaleEquals("en")</LS><LS to="g,r">entityLocaleEquals: en</LS> – omezuje pouze produkty s anglickou lokalizací
2. <LS to="e,j,c">hierarchieV("kategorie", atributRovnáSe("url", "/en/smartwatches"))</LS><LS to="g,r">hierarchieKategorieUvnitř: { rodič: { atributUrlRovnáSe: "/en/smartwatches" } }</LS> – filtruje pouze produkty, které patří do kategorie s URL *"/en/smartwatches"* nebo do jejích podkategorií
3. <LS to="e,j,c">attributeEquals("status", "ACTIVE")</LS><LS to="g,r">attributeStatusEquals: "AKTIVNÍ"</LS> – filtruje pouze veřejné produkty, mohou zde být i produkty ve stavu *PRIVATE*, které vidí pouze zaměstnanci připravující produkt k publikaci.
4. <LS to="e,j,c">**`or(attributeInRangeNow("validity"), attributeIsNull("validity"))`**</LS><LS to="g,r">nebo: [ { attributeValidityInRangeNow: true }, { attributeValidityIs: NULL } ]</LS> – filtruje pouze produkty, které jsou aktuálně platné, nebo nemají platnost vůbec nastavenou
5. <LS to="e,j,c">referenceHaving("stocks", attributeGreaterThan("quantityOnStock", 0))</LS><LS to="g,r">referenceStocksHaving: [ { attributeQuantityOnStockGreaterThan: 0 } ]</LS> – filtruje pouze produkty, které jsou skutečně skladem (mají kladné množství skladem) – nezáleží na tom, ve kterém skladu (v systému může být více skladů)
6. <LS to="e,j,c">priceInCurrency("EUR"), priceInPriceLists("basic"), priceValidInNow()</LS><LS to="g,r">priceInCurrency: EUR, priceInPriceLists: ["basic"], priceValidInNow: true</LS> – filtruje pouze produkty, které mají platnou cenu v měně EUR a v ceníku *"basic"*

Pro vykreslení dlaždic produktů dotaz také zahrnuje následující obsah v požadavku `entityFetch`:

1. <LS to="e,j,c">attributeContent("name")</LS><LS to="r">attributeContent: ["name"]</LS><LS to="g">atributy { název }</LS> – získá název produktu
2. <LS to="e,j,c">referenceContentWithAttributes("stocks", attributeContent("quantityOnStock"))</LS><LS to="r">referenceStocksContentWithAttributes: { attributeContent: ["quantityOnStock"] }</LS><LS to="g">stocks { attributes { quantityOnStock } }</LS> – získá množství skladem
3. <LS to="e,j,c">priceContentRespectingFilter("reference")</LS><LS to="r">priceContentRespectingFilter: ["reference"]</LS><LS to="g">priceForSale { ... reference: accompanyingPrice(priceLists: ["reference"]) { ... } }</LS> – získá prodejní cenu a referenční cenu pro výpočet slevy

Dotaz také požaduje pouze první stránku s 16 produkty pomocí požadavku `page(1, 16)`.

Dotaz je založen na modelu produktů demo sady. Ve vašem business doméně budete pravděpodobně mít jiný model, ale principy dotazu budou stejné, takže tento dotaz můžete použít jako inspiraci.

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

Pro výpis nejprodávanějších produktů byste použili podobný dotaz, ale s jinými možnostmi řazení a pravděpodobně i jinou velikostí stránky. Pro lepší přehlednost chceme dotaz na produkty zjednodušit na minimum:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání nejprodávanějších produktů](/documentation/user/en/solve/examples/filtering-products-in-category/top-selling-products.evitaql)

</SourceCodeTabs>

Samozřejmě byste pravděpodobně potřebovali přidat podobnou sadu omezení jako ve standardním dotazu na výpis produktů.

<Note type="info">

Plánujeme zjednodušit řešení tohoto případu použití tím, že umožníme vracet různé sady alternativně seřazených výsledků v jednom dotazu. Tato funkce je popsána v [issue #479](https://github.com/FgForrest/evitaDB/issues/479), a tento článek aktualizujeme, jakmile bude funkce implementována.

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

## Filtrování podle facety

Stránka s výpisem produktů obvykle obsahuje sadu filtrů, které uživateli umožňují zúžit seznam produktů. Tyto filtry se nazývají facetové filtry a evitaDB takové filtry sestavuje na základě referencí na entity označených jako *faceted*. Ačkoliv můžete požadovat automaticky vypočítané facetové filtry ze všech dostupných referencí, obvykle požadujeme jen některé z nich. Důvodem je, že chceme ovlivnit pořadí hlavních skupin facet a také chceme vybírat pouze ty reference, které jsou relevantní pro daný pohled. Například v našem datasetu je reference `categories` faceted, ale nedává smysl zobrazovat facety kategorií na stránce detailu kategorie. Zato na stránce detailu značky to smysl dává. Samozřejmě pro referenci značky platí opačné potřeby.

Řekněme, že chceme na stránce detailu kategorie zobrazit filtry `brand` a `parameterValues`. Začneme nejprve filtrem značky, protože je poměrně jednoduchý a ihned ukazuje situaci, kdy už má uživatel některé facety vybrané:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání facetových filtrů značky](/documentation/user/en/solve/examples/filtering-products-in-category/faceted-search-brand.evitaql)

</SourceCodeTabs>

Vrácené značky jsou seřazeny podle názvu vzestupně, značka *Apple* je označena jako vybraná, což odkazuje na uživatelský výběr jedné ze značek v kontejneru `userFilter`, a výpočet obsahuje mnoho vypočítaných čísel. Pro správné vykreslení UI filtru je potřeba dodržet tato pravidla:

1. facety označené jako `requested` by měly být vykresleny jako *zaškrtnuté*.
2. facety s `impact.hasSense` nastaveným na `false` by měly být vykresleny jako *neaktivní* (protože pokud by byly vybrány, filtr by nevrátil žádné výsledky, takže nemá smysl je vybírat)
3. facety ve skupině, která má alespoň jednu `requested`, by měly vykreslovat `impact.difference` v závorce za názvem facety (někdy se uživateli ukazuje jen pozitivní dopad) – to představuje počet produktů, které by byly přidány do výsledné množiny výběrem této konkrétní reference.
4. ostatní facety by měly vykreslovat `count` v závorce za názvem facety – což představuje počet produktů, které tuto konkrétní referenci mají.

Tato pravidla vzešla z uživatelského testování jako nejintuitivnější a nejpřátelštější způsob vykreslení filtru. Klidně ale experimentujte s vlastním nastavením. Vykreslený filtr podle výše uvedených pravidel by vypadal takto:

<MDInclude sourceVariable="extraResults.ReferenceSummary">[Výsledek pro facetové filtry značky](/documentation/user/en/solve/examples/filtering-products-in-category/faceted-search-brand.evitaql.string.md)</MDInclude>

Vztah značky je jednoduchý, ale hodnoty parametrů jsou jiná kapitola. Hodnota parametru (např. *modrá* nebo *červená*) patří k parametru, který slouží ke skupinování podobných hodnot (např. *barva*). Také chceme ovlivnit přítomnost parametru ve filtru pomocí vlastnosti nastavené na entitě parametru, aby administrátor mohl jednoduše rozhodnout, které parametry jsou relevantní pro filtrování a které ne, jednoduchým přepínačem v administračním rozhraní.

Nakonec chceme vykreslit filtr se správně lokalizovanými názvy referencovaných entit a seřadit filtry podle vlastnosti `order` těchto entit. To je jeden z důvodů, proč stavíme naše facetové filtry nad referencemi na entity a ne nad atributy entit (což je přístup, který můžete vidět v některých databázových enginech).

Finální dotaz na facety vypadá takto:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání facetových filtrů](/documentation/user/en/solve/examples/filtering-products-in-category/faceted-search.evitaql)

</SourceCodeTabs>

Na odpověď aplikujeme stejnou logiku vykreslení a výsledek je následující:

<MDInclude sourceVariable="extraResults.ReferenceSummary">[Výsledek pro facetové filtry značky](/documentation/user/en/solve/examples/filtering-products-in-category/faceted-search.evitaql.string.md)</MDInclude>

<Note type="question">

<NoteTitle toggles="true">

##### Proč jsou barvy jako *Red*, *Gold* a *Pink* vykresleny jako neaktivní?
</NoteTitle>

Demo dataset odkazuje tyto hodnoty pod dvěma různými skupinami parametrů s názvem *Color* a facet vybraný samostatně odpovídá pouze produktům, které jej referencují ve všech svých skupinách (viz [facetové skupiny patří referencím](../query/filtering/references.md#skupiny-facetů-patří-referencím)). Žádné chytré hodinky je nereferencují v obou skupinách, takže výběr kterékoliv z nich by nevrátil žádný produkt – přesně to předpovídá jejich impact. Pokud chcete mít hodnotu jako jednu možnost filtru, referencujte ji pouze v jedné skupině.

</Note>

Nakonec budete chtít mít oba požadavky v jednom dotazu, ale projdeme si ještě další požadavky pro stránku detailu kategorie [než vše spojíme](#kompletní-dotazy-na-výpis-produktů-včetně-filtrování-a-řazení).

## Cenový filtr

Cena je obvykle jedním z hlavních faktorů při rozhodování uživatele o koupi produktu. Proto je řazení podle ceny a cenový filtr jedním z nejdůležitějších filtrů na stránce s výpisem produktů. Věříme, že cenový filtr by měl být vykreslen jako rozsahový posuvník s histogramem zobrazujícím rozložení produktů v cenovém rozsahu.

Předveďme si situaci, kdy uživatel již vybral určitý cenový rozsah:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání cenového filtru](/documentation/user/en/solve/examples/filtering-products-in-category/price-filter.evitaql)

</SourceCodeTabs>

<Note type="warning">

Všimněte si, že pouze `priceBetween` je uvnitř kontejneru `userFilter`, což znamená, že ostatní podmínky týkající se ceny jsou povinné a systém je nesmí vynechat při žádném výpočtu výsledných dat.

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

Při vykreslování histogramu najdete minimální cenu v odpovědi přímo v objektu `priceHistogram` (`min` a `max`) a jednotlivé "bucket" s dolní hranicí v poli `buckets`. `overallCount` představuje celkový počet produktů v histogramu (a v našem případě je roven počtu produktů v kategorii, protože všechny filtry produktů jsou povinné).

Bucket, které jsou překryty uživatelským výběrem, jsou označeny jako `requested` a můžete je vizualizovat jinak (například jinou barvou), abyste zvýraznili uživatelský výběr.

## Možnosti řazení

Poslední částí stránky s výpisem produktů jsou možnosti řazení. Možnosti řazení jsou obvykle zobrazeny jako rozbalovací seznam nebo tabulátorové rozhraní. Nejčastější možnosti řazení jsou:

1. **Relevance** – výchozí možnost řazení, která je obvykle založena na nějaké předdefinované vlastnosti řazení produktu. V našem případě by ji reprezentovalo řazení: <LS to="e,j,c">`orderBy(attributeNatural("order", ASC))`</LS><LS to="g,r">`orderBy: [ { attributeOrderNatural: ASC } ]`</LS>.
2. **Cena** – Řazení podle ceny vzestupně nebo sestupně. V našem případě by ji reprezentovalo řazení: <LS to="e,j,c">`orderBy(priceNatural(DESC))`</LS><LS to="g,r">`orderBy: [ { priceNatural: DESC } ]`</LS>.
3. **Oblíbenost** – Řazení podle počtu prodejů nebo zobrazení. V našem případě by ji reprezentovalo řazení: <LS to="e,j,c">`orderBy(attributeNatural("rating", DESC))`</LS><LS to="g,r">`orderBy: [ { attributeRatingNatural: DESC } ]`</LS>.
4. **Abecedně** – Řazení podle názvu vzestupně nebo sestupně. V našem případě by ji reprezentovalo řazení: <LS to="e,j,c">`orderBy(attributeNatural("name", ASC))`</LS><LS to="g,r">`orderBy: [ { attributeNameNatural: ASC } ]`</LS>.

Protože je řazení poměrně jednoduché, přeskočíme v této kapitole celé dotazy a přejdeme k poslední, kde uvidíme všechny aspekty stránky s výpisem produktů pohromadě.

## Kompletní dotazy na výpis produktů včetně filtrování a řazení

Kombinací všech výše uvedených dotazů získáte následující dva dotazy:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Detail kategorie s drobečkovou navigací](/documentation/user/en/solve/examples/filtering-products-in-category/category-details-with-breadcrumb.evitaql)

</SourceCodeTabs>

A dotaz na výpis produktů (dotaz na nejprodávanější produkty vynecháváme, protože by šlo jen o jednodušší verzi stejného dotazu s jiným řazením):

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Výpis produktů s facetovými filtry a možnostmi řazení](/documentation/user/en/solve/examples/filtering-products-in-category/product-listing-with-facets-and-sorting.evitaql)

</SourceCodeTabs>

Takže nakonec, pro vykreslení stránky detailu kategorie s výpisem produktů, budete muset provést dva nebo tři dotazy. Dotaz vypadá složitě, ale ve srovnání se složitostí dotazů, které byste museli provádět v jiných databázových enginech, je poměrně jednoduchý a přímočarý.