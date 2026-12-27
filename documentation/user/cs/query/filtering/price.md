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
Tato kapitola popisuje omezení, kterými v evitaDB určujete výběr prodejní ceny a filtrujete produkty podle ceny.

## Rychlý průvodce filtrováním podle ceny

### Typické použití cenových omezení

Dotaz na entity s cenami nejčastěji vypadá takto:

<SourceCodeTabs requires="/evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Výpis produktů s platnou cenou v EUR](/documentation/user/en/query/filtering/examples/price/price.evitaql)

</SourceCodeTabs>

Pro výběr prodejní ceny zkombinujte [`priceInCurrency`](#cena-v-měně) a
[`priceInPriceLists`](#cena-v-ceníku) ve stejné konjunkci. Uveďte ceníky zákazníka od nejvyšší po nejnižší
prioritu. Chcete-li vybrat jen ceny platné v určitém okamžiku, přidejte do konjunkce [`priceValidIn`](#cena-platná-v-čase) nebo
[`priceValidInNow`](#cena-platná-nyní).

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek výpisu produktů s platnou cenou v EUR

</NoteTitle>

Dotaz vrátí jen produkty s platnou prodejní cenou v eurech:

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
režimu, který má [entita nastavený](../../use/data-model.md#entita). V každém režimu připadají v úvahu pouze
[ceny](../../use/data-model.md#ceny) označené jako `indexed` v požadované [měně](#cena-v-měně) a
[cenících](#cena-v-ceníku). Zadaný [čas](#cena-platná-v-čase) omezí výběr na ceny platné v daném okamžiku.
Pokud čas nezadáte, při výběru se k období platnosti nepřihlíží. Podle režimu se pro entitu, variantu nebo
komponentu použije první ceník v zadaném pořadí, který obsahuje odpovídající cenu. Pokud se ceník opakuje, počítá
se jeho první výskyt. Z vybraného ceníku se použije nejnižší částka bez daně. Při shodě rozhodne nižší ID ceny.
Databázový stroj porovnává indexované částky, zatímco entita vychází z uložených částek. Viz
[uložené a indexované ceny](../../deep-dive/price-for-sale-calculation.md#uložené-a-indexované-ceny).

V režimu `NONE` se jedna prodejní cena vybírá ze všech vyhovujících cen v ceníku bez ohledu na ID vnitřního záznamu.
Omezení [`priceBetween`](#cena-v-rozmezí) ověří, zda se indexovaná částka vybrané ceny vejde do rozsahu podle
zadaného [typu ceny](../requirements/price.md#typ-ceny).

V ostatních režimech zpracování vnitřních záznamů ceny výpočet probíhá takto:

<dl>
   <dt>LOWEST_PRICE</dt>
   <dd>
      Databázový stroj vybere prodejní cenu pro každou vyhovující variantu. Produkt splní [`priceBetween`](#cena-v-rozmezí),
      pokud do rozsahu spadá indexovaná prodejní částka alespoň jedné varianty v typu ceny zadaném v dotazu.
      Entita vrátí nejlevnější vyhovující variantu podle téhož typu ceny a s plnou přesností uložené ceny,
      i když její cena leží mimo rozsah.
   </dd>
   <dt>SUM</dt>
   <dd>
      Databázový stroj vybere prodejní cenu pro každou vyhovující komponentu. Entita vrátí přesný součet vybraných cen
      komponent. Omezení [`priceBetween`](#cena-v-rozmezí) porovná s rozsahem součet indexovaných částek jednotlivých
      komponent v typu ceny zadaném v dotazu.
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
        Povinný údaj o měně, ve které musí být všechny ceny, s nimiž dotaz pracuje.

        Použijte [třípísmenný kód měny podle ISO 4217](https://en.wikipedia.org/wiki/ISO_4217).
    </dd>
</dl>

<LS to="j">

Pokud pracujete s evitaDB v Javě, můžete použít [`Currency`](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Currency.html)
místo kódu ISO typu [String](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/String.html).
V Javě je to běžný způsob práce s lokalizovanými daty.

</LS>
<LS to="c">

Pokud pracujete s evitaDB v C#, můžete použít vlastní třídu <SourceClass>EvitaDB.Client/DataTypes/Currency.cs</SourceClass>,
která zajišťuje kompatibilitu s API evitaDB pro Javu. Obaluje kód ISO typu [string](https://docs.microsoft.com/en-us/dotnet/api/system.string).
Kód můžete zadat i přímo bez vytváření instance třídy.

</LS>

Omezení <LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/PriceInCurrency.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Filter/PriceInCurrency.cs</SourceClass></LS>
vybere jen entity, které mají cenu ve zvolené měně. Kromě [typického použití](#typické-použití-cenových-omezení)
v kombinaci s dalšími omezeními ho můžete použít i samostatně:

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

## Cena v ceníku

```evitaql-syntax
priceInPriceLists(
    argument:string+
)
```

<dl>
    <dt>argument:string+</dt>
    <dd>
        Jeden nebo více názvů ceníků od nejvyšší po nejnižší prioritu. Alespoň jeden název je povinný.
    </dd>
</dl>

Omezení <LS to="j,e,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/PriceInPriceLists.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Filter/PriceInPriceLists.cs</SourceClass></LS>
určuje, ve kterých cenících může mít entita cenu, aby ji dotaz vrátil. Pořadí ceníků v argumentu ovlivňuje výběr
prodejní ceny. Podrobnosti najdete v
[dokumentaci k algoritmu výpočtu prodejní ceny](/documentation/user/en/deep-dive/price-for-sale-calculation.md).
Názvy ceníků jsou řetězce typu <LS to="j,e,r,g">[String](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/String.html)</LS><LS to="c">[string](https://docs.microsoft.com/en-us/dotnet/api/system.string)</LS>
a rozlišují malá a velká písmena. Ceny tyto názvy ukládají nezávisle na entitách ceníků, které si definujete.

Vedle [typického použití](#typické-použití-cenových-omezení) v kombinaci s dalšími omezeními ho můžete použít i samostatně:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Výpis produktů s cenou v některém z VIP ceníků](/documentation/user/en/query/filtering/examples/price/price-in-price-lists.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Produkty s cenou v některém z VIP ceníků

</NoteTitle>

Dotaz vrátí jen produkty, které mají alespoň jednu cenu v některém z uvedených VIP ceníků:

<LS to="e,j,c">

<MDInclude>[Produkty s cenou v některém z VIP ceníků](/documentation/user/en/query/filtering/examples/price/price-in-price-lists.evitaql.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.recordPage">[Produkty s cenou v některém z VIP ceníků](/documentation/user/en/query/filtering/examples/price/price-in-price-lists.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Produkty s cenou v některém z VIP ceníků](/documentation/user/en/query/filtering/examples/price/price-in-price-lists.rest.json.md)</MDInclude>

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
        Povinný údaj o datu a času s posunem vůči UTC ve formátu `yyyy-MM-ddTHH:mm:ssXXX`, například
        `2007-12-03T10:15:30+01:00`. <LS to="j,e,r,g">V jazyce Java můžete přímo použít [OffsetDateTime](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/time/OffsetDateTime.html)</LS><LS to="c">V jazyce C# můžete přímo použít [DateTimeOffset](https://learn.microsoft.com/en-us/dotnet/api/system.datetimeoffset)</LS>
    </dd>
</dl>

Omezení <LS to="j,e,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/PriceValidIn.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Filter/PriceValidIn.cs</SourceClass></LS> vylučuje všechny
entity, které nemají v zadaném okamžiku platnou prodejní cenu. Cena bez zadaného období platnosti projde
všemi kontrolami platnosti.

Platnost cen si ukážeme na dotazu, který vypíše produkty z kategorie *Vánoční elektronika*. Nejprve hledá ceny
ve *Vánočním ceníku*, a když v něm vhodnou cenu nenajde, sáhne do *Základního ceníku*. Platnost ověří k datu
a času, které připadají na jarní svátky:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Výpis produktů s vánočními cenami v květnu](/documentation/user/en/query/filtering/examples/price/price-valid-in.evitaql)

</SourceCodeTabs>

Další dotaz ověří platnost v prosinci a zachová pořadí ceníků.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Výpis produktů s vánočními cenami v prosinci](/documentation/user/en/query/filtering/examples/price/price-valid-in-correct.evitaql)

</SourceCodeTabs>

Zadaný prosincový okamžik spadá do období platnosti vánočních cen. Ty však mají `indexed` nastavené na
`false`, takže dotaz zobrazí prodejní ceny ze *Základního ceníku*.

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

V zadaném květnovém okamžiku vánoční ceny neplatí.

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

Tato varianta omezení [`priceValidIn`](#cena-platná-v-čase) ověřuje platnost ceny k aktuálnímu datu a času.
Pomocí [`priceValidIn`](#cena-platná-v-čase) můžete zadat libovolný okamžik v budoucnosti nebo v minulosti.

## Cena v rozmezí

```evitaql-syntax
priceBetween(
    argument:bigDecimal,
    argument:bigDecimal
)
```

Pokud některou hranici vynecháte, zůstane rozsah na dané straně neomezený. V Javě předejte `null`, v evitaQL
nastavte hodnotu parametru na `null` a v GraphQL nebo REST uveďte `null` na příslušné pozici dvouprvkového pole.
Databázový stroj každou zadanou hranici matematicky zaokrouhlí (při polovině směrem od nuly) na počet desetinných
míst podle `indexedPricePlaces`.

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
ověřuje, zda cena s přesností indexu spadá do rozsahu včetně obou hranic. Řídí se přitom
[pravidel výběru prodejní ceny](#výběr-prodejní-ceny-v-kostce).
V režimu `NONE` posuzuje jednu prodejní cenu, v režimu `LOWEST_PRICE` cenu kterékoli varianty a v režimu `SUM`
součet vybraných částek komponent. Pokud omezení odpovídá cenovému filtru, který zákazník právě zvolil, vložte ho
do [`userFilter`](behavioral.md#uživatelský-filtr) pro výpočet [souhrnu referencí](../requirements/reference.md) nebo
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
ověřuje, zda cena s přesností indexu spadá do rozsahu včetně obou hranic. Řídí se přitom
[pravidel výběru prodejní ceny](#výběr-prodejní-ceny-v-kostce).
V režimu `NONE` posuzuje jednu prodejní cenu, v režimu `LOWEST_PRICE` cenu kterékoli varianty a v režimu `SUM`
součet vybraných částek komponent. Pokud omezení odpovídá cenovému filtru, který zákazník právě zvolil, vložte ho
do [`userFilter`](behavioral.md#uživatelský-filtr) pro výpočet [souhrnu referencí](../requirements/reference.md) nebo
[histogram](../requirements/histogram.md).

</LS>

V příkladu vybereme produkty z kategorie *E-čtečky*, jejichž cena leží mezi `€150` a `€170.5`:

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