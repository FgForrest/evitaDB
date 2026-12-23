---
title: Filtrování podle ceny
date: '11.5.2026'
perex: 'V oblasti e-commerce uživatelé očekávají, že uvidí ceny přizpůsobené jejich kontextu: místní měnu pro snadné porozumění, přesné prodejní ceny ze správného ceníku a aktuální nabídky, které mohou být platné pouze v určitých obdobích. Splnění těchto očekávání pomocí sofistikovaného filtrování v databázi nejen zlepšuje uživatelský zážitek, ale také zjednodušuje nákupní proces, což zvyšuje spokojenost i prodeje.'
author: Ing. Jan Novotný
proofreading: done
preferredLang: evitaql
translated: 'true'
commit: '0ab841a7baabfd773b73979fa8915b23035fc2bc'
---
Tato kapitola obsahuje popis omezení evitaDB, která vám pomáhají kontrolovat výběr prodejní ceny a filtrovat produkty podle ceny.

## Rychlý průvodce filtrováním podle ceny

### Typické použití cenových omezení

Ve většině scénářů bude váš dotaz na entity s cenami vypadat takto:

<SourceCodeTabs requires="/evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Výpis produktů s platnou cenou v EUR](/documentation/user/en/query/filtering/examples/price/price.evitaql)

</SourceCodeTabs>

Pro výběr prodejní ceny zkombinujte [`priceInCurrency`](#cena-v-měně) a
[`priceInPriceLists`](#cena-v-cenových-seznamech) ve stejné konjunkci. Uveďte zákazníkovy cenové seznamy od nejvyšší po
nejnižší prioritu. Pro výběr cen platných v čase vyhodnocení přidejte do konjunkce [`priceValidIn`](#cena-platná-v-čase) nebo
[`priceValidInNow`](#cena-platná-nyní).

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek výpisu produktů s platnou cenou v EUR

</NoteTitle>

Výsledná množina obsahuje pouze produkty, které mají platnou cenu pro prodej v měně EUR:

<LS to="e,j,c">

<MDInclude>[Výsledek výpisu produktů s platnou cenou v EUR](/documentation/user/en/query/filtering/examples/price/price.evitaql.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.recordPage">[Výsledek výpisu produktů s platnou cenou v EUR](/documentation/user/en/query/filtering/examples/price/price.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek výpisu produktů s platnou cenou v EUR](/documentation/user/en/query/filtering/examples/price/price.rest.json.md)</MDInclude>

</LS>
</Note>

### Výběr prodejní ceny v kostce

<Note type="warning">

Pokud vám některá tvrzení v této kapitole nejsou jasná, přečtěte si [dokumentaci k algoritmu výpočtu prodejní ceny](/documentation/user/en/deep-dive/price-for-sale-calculation.md), kde najdete více příkladů a podrobný rozbor postupu krok za krokem.

</Note>

Výběr prodejní ceny závisí na <LS to="e,j,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/PriceInnerRecordHandling.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Data/PriceInnerRecordHandling.cs</SourceClass></LS>
režimu, který má [entita nastavený](../../use/data-model.md#entita). V každém režimu výběr prodejní ceny zohledňuje
[ceny](../../use/data-model.md#ceny) označené jako `indexed` v požadované [měně](#cena-v-měně) a
[cenových seznamech](#cena-v-cenových-seznamech). Vyhodnocovací [čas](#cena-platná-v-čase) omezuje výběr na ceny platné v tomto okamžiku.
Bez vyhodnocovacího času jsou způsobilá všechna okna platnosti. První způsobilý cenový seznam v dodaném pořadí
vítězí pro entitu, variantu nebo komponentu podle režimu. Opakované seznamy si zachovávají svou první pozici.
V rámci vítězného seznamu vítězí nejnižší čistá částka, při shodě rozhoduje nižší ID ceny. Engine porovnává
indexované částky a entita porovnává uložené částky. Viz
[uložené a indexované ceny](../../deep-dive/price-for-sale-calculation.md#uložené-a-indexované-ceny).

Pro `NONE` soutěží o jednu prodejní cenu všechny způsobilé ceny v seznamu bez ohledu na ID vnitřního záznamu.
[`priceBetween`](#cena-v-rozmezí) testuje, že jedna vybraná indexovaná částka ceny odpovídá [typu ceny](../requirements/price.md#typ-ceny) v dotazu.

Pro nedefaultní režimy zpracování vnitřních záznamů ceny se cena počítá takto:

<dl>
   <dt>LOWEST_PRICE</dt>
   <dd>
      Engine vybere prodejní cenu pro každou způsobilou variantu. Produkt odpovídá [`priceBetween`](#cena-v-rozmezí),
      pokud indexovaná prodejní částka jakékoli varianty v typu ceny dotazu spadá do rozsahu. Entita vrací
      nejlevnější způsobilou variantu v tomto typu ceny s plnou uloženou přesností, i když její cena je mimo rozsah.
   </dd>
   <dt>SUM</dt>
   <dd>
      Engine vybere prodejní cenu pro každou způsobilou komponentu. Entita vrací přesný součet vybraných cen komponent.
      [`priceBetween`](#cena-v-rozmezí) testuje součet jednotlivých indexovaných částek komponent v typu ceny dotazu.
   </dd>
</dl>

## Cena v měně

```evitaql-syntax
priceInCurrency(
    argument:string!
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        Povinná specifikace měny, které musí všechny ceny cílené dotazem odpovídat.

        Kód měny musí být [třímístný kód podle ISO 4217](https://en.wikipedia.org/wiki/ISO_4217).
    </dd>
</dl>

<LS to="j">

Pokud pracujete s evitaDB v Javě, můžete použít [`Currency`](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Currency.html)
místo [String](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/String.html) ISO kódu.
To je přirozený způsob práce s lokalizovanými daty na této platformě.

</LS>
<LS to="c">

Pokud pracujete s evitaDB v C#, můžete použít vlastní třídu <SourceClass>EvitaDB.Client/DataTypes/Currency.cs</SourceClass>,
která byla vytvořena pro kompatibilitu s Java API evitaDB. Je to jednoduchý wrapper kolem [string](https://docs.microsoft.com/en-us/dotnet/api/system.string) ISO kódu,
který může být zadán v surové podobě bez nutnosti vytvářet instanci třídy.

</LS>

Omezení <LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/PriceInCurrency.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Filter/PriceInCurrency.cs</SourceClass></LS>
lze použít k omezení výsledné množiny na entity, které mají cenu ve zvolené měně. Kromě [standardního použití](#typické-použití-cenových-omezení)
můžete také vytvořit dotaz pouze s tímto omezením:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Výpis produktů s jakoukoli cenou v měně EUR](/documentation/user/en/query/filtering/examples/price/price-in-currency.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek výpisu produktů s jakoukoli cenou v měně EUR

</NoteTitle>

Výsledná množina obsahuje pouze produkty, které mají alespoň jednu cenu v měně EUR:

<LS to="e,j,c">

<MDInclude>[Výsledek výpisu produktů s jakoukoli cenou v měně EUR](/documentation/user/en/query/filtering/examples/price/price-in-currency.evitaql.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.recordPage">[Výsledek výpisu produktů s jakoukoli cenou v měně EUR](/documentation/user/en/query/filtering/examples/price/price-in-currency.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek výpisu produktů s jakoukoli cenou v měně EUR](/documentation/user/en/query/filtering/examples/price/price-in-currency.rest.json.md)</MDInclude>

</LS>

</Note>

## Cena v cenových seznamech

```evitaql-syntax
priceInPriceLists(
    argument:string+
)
```

<dl>
    <dt>argument:string+</dt>
    <dd>
        Povinná specifikace jednoho nebo více názvů cenových seznamů v pořadí od nejvyšší po nejnižší prioritu.
    </dd>
</dl>

Omezení <LS to="j,e,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/PriceInPriceLists.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Filter/PriceInPriceLists.cs</SourceClass></LS>
definuje povolené množiny cenových seznamů, které musí entita mít, aby byla zahrnuta do výsledné množiny. Pořadí
cenových seznamů v argumentu je důležité pro finální výpočet prodejní ceny – viz
[dokumentace k algoritmu výpočtu prodejní ceny](/documentation/user/en/deep-dive/price-for-sale-calculation.md).
Názvy cenových seznamů jsou reprezentovány prostým <LS to="j,e,r,g">[String](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/String.html)</LS><LS to="c">[string](https://docs.microsoft.com/en-us/dotnet/api/system.string)</LS>
a rozlišují malá a velká písmena. Ceny tyto názvy ukládají nezávisle na jakýchkoli entitách cenových seznamů, které definujete.

Kromě [standardního použití](#typické-použití-cenových-omezení) můžete také vytvořit dotaz pouze s tímto omezením:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Výpis produktů s jakýmikoli VIP cenovými seznamy](/documentation/user/en/query/filtering/examples/price/price-in-price-lists.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek výpisu produktů s jakoukoli cenou v některém z VIP cenových seznamů

</NoteTitle>

Výsledná množina obsahuje pouze produkty, které mají alespoň jednu cenu v některém z uvedených VIP cenových seznamů:

<LS to="e,j,c">

<MDInclude>[Výsledek výpisu produktů s jakoukoli cenou v některém z VIP cenových seznamů](/documentation/user/en/query/filtering/examples/price/price-in-price-lists.evitaql.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.recordPage">[Výsledek výpisu produktů s jakoukoli cenou v některém z VIP cenových seznamů](/documentation/user/en/query/filtering/examples/price/price-in-price-lists.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek výpisu produktů s jakoukoli cenou v některém z VIP cenových seznamů](/documentation/user/en/query/filtering/examples/price/price-in-price-lists.rest.json.md)</MDInclude>

</LS>

</Note>

## Cena platná v čase

```evitaql-syntax
priceValidIn(
    argument:offsetDateTime!
)
```

<dl>
    <dt>argument:offsetDateTime!</dt>
    <dd>
        Povinný argument data a času (s offsetem) ve formátu `yyyy-MM-ddTHH:mm:ssXXX`, například
        `2007-12-03T10:15:30+01:00`. <LS to="j,e,r,g">V jazyce Java můžete přímo použít [OffsetDateTime](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/time/OffsetDateTime.html)</LS><LS to="c">V jazyce C# můžete přímo použít [DateTimeOffset](https://learn.microsoft.com/en-us/dotnet/api/system.datetimeoffset)</LS>
    </dd>
</dl>

Omezení <LS to="j,e,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/PriceValidIn.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Filter/PriceValidIn.cs</SourceClass></LS> vylučuje všechny
entity, které nemají platnou cenu pro prodej ve zvoleném datu a čase. Pokud cena nemá vlastnost platnosti
uvedenou, projde všemi kontrolami platnosti.

Pro ukázku efektu platnosti cen si vytvořme dotaz, který vypíše produkty v kategorii *Vánoční elektronika* a pokusí se získat ceny z jejich *Vánočního cenového seznamu*, s fallbackem na *Základní cenový seznam*, přičemž jako referenční čas pro kontrolu platnosti ceny použije datum a čas jarních svátků:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Výpis produktů s vánočními cenami v květnu](/documentation/user/en/query/filtering/examples/price/price-valid-in.evitaql)

</SourceCodeTabs>

Další dotaz použije prosincový čas vyhodnocení a zachová stejné pořadí cenových seznamů.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Výpis produktů s vánočními cenami v prosinci](/documentation/user/en/query/filtering/examples/price/price-valid-in-correct.evitaql)

</SourceCodeTabs>

Prosincové vyhodnocení spadá do okna platnosti vánočních cen. Tyto ceny mají `indexed` nastaveno na
`false`, takže zobrazené prodejní ceny pocházejí ze Základního cenového seznamu.

<LS to="e,j,c">

<MDInclude>[Porovnání prosincových cen s květnovými](/documentation/user/en/query/filtering/examples/price/price-valid-in-correct.evitaql.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.recordPage">[Porovnání prosincových cen s květnovými](/documentation/user/en/query/filtering/examples/price/price-valid-in-correct.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Porovnání prosincových cen s květnovými](/documentation/user/en/query/filtering/examples/price/price-valid-in-correct.rest.json.md)</MDInclude>

</LS>

<Note type="info">

<NoteTitle toggles="true">

##### Porovnání prosincových cen s květnovými

</NoteTitle>

Květnové vyhodnocení spadá mimo okno platnosti vánočních cen.

<LS to="e,j,c">

<MDInclude>[Porovnání prosincových cen s květnovými](/documentation/user/en/query/filtering/examples/price/price-valid-in.evitaql.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.recordPage">[Porovnání prosincových cen s květnovými](/documentation/user/en/query/filtering/examples/price/price-valid-in.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Porovnání prosincových cen s květnovými](/documentation/user/en/query/filtering/examples/price/price-valid-in.rest.json.md)</MDInclude>

</LS>

</Note>

## Cena platná nyní

```evitaql-syntax
priceValidInNow()
```

Toto je varianta omezení [`priceValidIn`](#cena-platná-v-čase), která používá aktuální datum a čas jako
referenční bod pro kontrolu platnosti ceny. Omezení [`priceValidIn`](#cena-platná-v-čase) vám umožňuje zadat
libovolné datum a čas v budoucnosti nebo minulosti jako referenční bod.

## Cena v rozmezí

```evitaql-syntax
priceBetween(
    argument:bigDecimal,
    argument:bigDecimal
)
```

Každou hranici lze vynechat a ponechat tak rozsah na této straně otevřený. V Javě použijte `null`, v evitaQL zavažte parametr `null` nebo použijte `null` na odpovídající pozici v dvouprvkovém poli v GraphQL nebo REST.
Engine každou zadanou hranici zaokrouhluje na `indexedPricePlaces` směrem nahoru.

<LS to="j,e,r,g">

<dl>
    <dt>argument:bigDecimal</dt>
    <dd>
        Dolní hranice (včetně) cenového rozsahu. Lze ji vynechat a ponechat rozsah neomezený směrem dolů.
    </dd>
    <dt>argument:bigDecimal</dt>
    <dd>
        Horní hranice (včetně) cenového rozsahu. Lze ji vynechat a ponechat rozsah neomezený směrem nahoru.
    </dd>
</dl>

Omezení <SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/PriceBetween.java</SourceClass>
testuje inkluzivní rozsah na indexované přesnosti podle
[pravidel výběru prodejní ceny](#výběr-prodejní-ceny-v-kostce).
Testuje jednu prodejní cenu pro `NONE`, jakoukoli prodejní cenu varianty pro `LOWEST_PRICE` a součet vybraných částek komponent pro `SUM`. Toto omezení umístěte do [`userFilter`](behavioral.md#uživatelský-filtr), pokud představuje
aktivní cenový filtr zákazníka pro [referenční přehled](../requirements/reference.md) nebo
[histogram](../requirements/histogram.md).

</LS>

<LS to="c">

<dl>
    <dt>argument:decimal</dt>
    <dd>
        Dolní hranice (včetně) cenového rozsahu. Lze ji vynechat a ponechat rozsah neomezený směrem dolů.
    </dd>
    <dt>argument:decimal</dt>
    <dd>
        Horní hranice (včetně) cenového rozsahu. Lze ji vynechat a ponechat rozsah neomezený směrem nahoru.
    </dd>
</dl>

Omezení <SourceClass>EvitaDB.Client/Queries/Filter/PriceBetween.cs</SourceClass>
testuje inkluzivní rozsah na indexované přesnosti podle
[pravidel výběru prodejní ceny](#výběr-prodejní-ceny-v-kostce).
Testuje jednu prodejní cenu pro `NONE`, jakoukoli prodejní cenu varianty pro `LOWEST_PRICE` a součet vybraných částek komponent pro `SUM`. Toto omezení umístěte do [`userFilter`](behavioral.md#uživatelský-filtr), pokud představuje
aktivní cenový filtr zákazníka pro [referenční přehled](../requirements/reference.md) nebo
[histogram](../requirements/histogram.md).

</LS>

Pro ukázku omezení cenového rozsahu si vytvořme dotaz, který vypíše produkty v kategorii *E-čtečky* a
vyfiltruje pouze ty, které jsou mezi `€150` a `€170.5`:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Výpis E-čteček s cenou mezi `€150` a `€170.5`](/documentation/user/en/query/filtering/examples/price/price-between.evitaql)

</SourceCodeTabs>

Rozsah je poměrně úzký, takže výsledná množina obsahuje pouze jediný produkt:

<LS to="e,j,c">

<MDInclude>[Výsledek pro E-čtečku v cenovém rozsahu €150–€170.50](/documentation/user/en/query/filtering/examples/price/price-between.evitaql.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.recordPage">[Výsledek pro E-čtečku v cenovém rozsahu €150–€170.50](/documentation/user/en/query/filtering/examples/price/price-between.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek pro E-čtečku v cenovém rozsahu €150–€170.50](/documentation/user/en/query/filtering/examples/price/price-between.rest.json.md)</MDInclude>

</LS>