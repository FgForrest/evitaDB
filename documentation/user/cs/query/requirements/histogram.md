---
title: Histogram
date: '7.11.2023'
perex: Histogramy hrají klíčovou roli v parametrickém filtrování v e-commerce tím, že vizuálně zobrazují rozložení produktových atributů, což zákazníkům umožňuje efektivně upravovat kritéria vyhledávání. Usnadňují interaktivnější a přesnější filtrování, kdy uživatelé mohou měnit rozsah vlastností, jako je cena nebo velikost, na základě skutečné dostupnosti položek.
author: Ing. Jan Novotný
proofreading: done
preferredLang: evitaql
translated: 'true'
commit: '3d21b4294f6d14152a267beab6f0488c1187e991'
---
Ve skutečnosti existuje jen několik případů použití histogramů na e-commerce webech. Nejčastějším je cenový histogram, který slouží k filtrování produktů podle ceny. Příklad takového histogramu můžete vidět na webu Booking.com:

![Booking.com price histogram filter](../../../en/query/requirements/assets/price-histogram.png "Booking.com price histogram filter")

Je škoda, že se histogram nepoužívá častěji, protože je to velmi užitečný nástroj pro získání přehledu o rozložení hodnot atributů produktů s vysokou kardinalitou, jako je hmotnost, výška, šířka a podobně.

Datová struktura histogramu je optimalizována pro vykreslování na frontendu. Obsahuje následující pole:

- **`min`** - minimální hodnota atributu v aktuálním kontextu filtru
- **`max`** - maximální hodnota atributu v aktuálním kontextu filtru
- **`overallCount`** - počet prvků, jejichž hodnota atributu spadá do některého z bucketů (v podstatě součet všech výskytů v bucketech)
- **`buckets`** - *seřazené* pole bucketů, z nichž každý obsahuje následující pole:
  - **`threshold`** - minimální hodnota atributu v bucketu, maximální hodnota je threshold následujícího bucketu (nebo `max` pro poslední bucket)
  - **`occurrences`** - počet prvků, jejichž hodnota atributu spadá do bucketu
  - **`relativeFrequency`** - výška, na kterou má být sloupec vykreslen, ve škále 0-100. Jedná se o *intenzitu vykreslení*, nikdy o počet a nikdy o pravděpodobnost – pro jakýkoli číselný údaj, který zobrazujete uživateli, použijte `occurrences` a pro podíl `occurrences / overallCount`:
    - Pro **standardní histogramy**: procento z celkového počtu výskytů, vypočtené jako `(occurrences / overallCount) * 100`. Hodnoty dávají dohromady 100 a prázdné buckety mají hodnotu 0.
    - Pro **equalized histogramy**: vyhlazená **hustota hodnot** v bucketu, normalizovaná vůči maximu hustotní křivky, takže hodnota leží v `(0, 100]`, kde 100 je nejvyšší bod rozdělení. Hodnoty **nesčítají** 100 a nejsou zde prázdné buckety. Viz [equalized histograms in practice](#equalizované-histogramy-v-praxi) pro to, co klient musí a nesmí s těmito hodnotami dělat.
  - **`requested`**:
    - obsahuje `true`, pokud dotaz neobsahoval žádné omezení [attributeBetween](../filtering/comparable.md#atribut-mezi) nebo [priceBetween](../filtering/price.md#cena-v-rozmezí)
    - obsahuje `true`, pokud dotaz obsahoval omezení [attributeBetween](../filtering/comparable.md#atribut-mezi) nebo [priceBetween](../filtering/price.md#cena-v-rozmezí) pro konkrétní atribut / cenu a threshold bucketu leží v rozsahu (včetně) tohoto omezení
    - obsahuje `false` v ostatních případech

<Note type="info">

Identita `overallCount = součet výskytů v bucketech` vždy platí. U histogramů postavených nad **zdrojem typu rozsah** (pouze referenční histogramy — viz [reference histograms](../../use/schema.md#histogramy-referencí)), může jeden prvek spadat do více bucketů najednou, takže `overallCount` může přesáhnout počet unikátních přispívajících prvků. U každého histogramu nad skalárním zdrojem jsou tyto hodnoty stejné.

`relativeFrequency` zůstává platnou vizualizací 0–100 v obou případech. U standardního histogramu je to poměr `occurrences` ku `overallCount` a u zdroje typu rozsah oba čitatele i jmenovatele počítají stejná překrytí — výška bucketu u zdroje typu rozsah tedy odráží podíl **(prvek × překrytý bucket)** přiřazení, nikoli podíl unikátních prvků, takže pozice pokryté více překrývajícími se rozsahy se zobrazí úměrně vyšší. U equalized histogramu je hodnota hustotou odečtenou z hodnotové osy a vůbec není odvozena z `overallCount`, takže se na něj výše uvedené upozornění pro zdroj typu rozsah nevztahuje.

</Note>

## Histogram atributu

<LS to="e,j,r,c">

```evitaql-syntax
attributeHistogram(
    argument:int!,
    argument:enum(STANDARD|OPTIMIZED|EQUALIZED|EQUALIZED_OPTIMIZED),
    argument:string+
)
```

<dl>
    <dt>argument:int!</dt>
    <dd>
        počet sloupců (bucketů) v histogramu; počet by měl být zvolen tak, aby se histogram dobře vešel do dostupného prostoru na obrazovce
    </dd>
    <dt>argument:enum(STANDARD|OPTIMIZED|EQUALIZED|EQUALIZED_OPTIMIZED)</dt>
    <dd>
        Chování výpočtu histogramu:
        <ul>
            <li><strong>STANDARD</strong> (výchozí): Vrací přesně požadovaný počet bucketů se stejně širokými intervaly v celém rozsahu hodnot.</li>
            <li><strong>Optimalizováno</strong>: Vrací méně bucketů, když jsou data řídká, aby se předešlo velkým mezerám (prázdným bucketům).</li>
            <li><strong>Vyrovnáno</strong>: Umisťuje hranice bucketů na empirickou kvantilovou funkci tak, aby každý bucket pokrýval přibližně stejný podíl záznamů. To poskytuje lepší uživatelský zážitek při silně vychýlených datech. Nikdy nevrací více bucketů, než bylo požadováno, a vrací méně vždy, když jediná hodnota je sdílena tolika záznamy, že pohltí několik kvantilových intervalů do jednoho.</li>
            <li><strong>EQUALIZED_OPTIMIZED</strong>: <em>Od verze 2026.2 zastaralé – použijte EQUALIZED.</em> Identické s EQUALIZED. Equalized algoritmus umisťuje každou hranici na hodnotu, kterou data skutečně obsahují, a proto nikdy nevytváří prázdný bucket, takže už není co optimalizovat.</li>
        </ul>
    </dd>
    <dt>argument:string+</dt>
    <dd>
        jeden nebo více názvů [atributů entity](../../use/schema.md#atributy), jejichž hodnoty budou použity pro generování histogramů
    </dd>
</dl>

</LS>

<LS to="e,j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/extraResult/AttributeHistogram.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/ExtraResults/AttributeHistogram.cs</SourceClass></LS>
<LS to="g,r">histogram atributu</LS>
lze vypočítat z libovolného [filtrovatelného atributu](../../use/data-model.md#atributy-unikátní-filtrovatelné-řaditelné-lokalizované), jehož typ je číselný. Histogram je vypočítán pouze z atributů prvků, které splňují aktuální povinnou část filtru. Výběry rozsahu atributů umístěné uvnitř kontejneru
[`userFilter`](../filtering/behavioral.md#uživatelský-filtr) — jak
[`attributeBetween`](../filtering/comparable.md#atribut-mezi), tak
[`histogramHaving`](../filtering/references.md#histogram-having) — jsou **vyloučeny** ze základny histogramu atributu, aby se jezdec nesmršťoval pod vlastní rukojetí při jeho posouvání uživatelem. Výběry facety
([`facetHaving`](../filtering/references.md#facet-having)) a cenový rozsah
([`priceBetween`](../filtering/price.md#cena-v-rozmezí)) zůstávají aplikovány, takže histogram odráží rozsah hodnot atributu, které jsou skutečně dosažitelné při aktuálním výběru facet a cen uživatele. Důvody a příklad jsou popsány v [Baseline relaxation](#uvolnění-základny--posuvníky-se-nesmršťují-pod-vlastními-úchyty) níže.

<Note type="info">

<NoteTitle toggles="true">

##### Mohu požadovat více histogramů s různým počtem bucketů?
</NoteTitle>

Ano. Lze zapsat několik požadavků `attributeHistogram` vedle sebe a každý z nich použije svůj vlastní počet bucketů a chování na atributy, které jmenuje – dotaz požadující 20 bucketů pro jeden atribut a 3 pro jiný dostane přesně to.

Každý atribut má ve výsledku jednu slot pro histogram. Opakování požadavku na stejný atribut je povoleno, pokud se shodují počet bucketů, chování a sada scope. Dotaz odmítne konfliktní požadavky. Neobalený požadavek používá všechny prohledávané scope. Obalte požadavek do [`inScope`](behavioral.md#v-rozsahu), chcete-li vypočítat histogram pro entity v pojmenovaném scope, které dotaz odpovídá, podle [pravidel základny histogramu](#uvolnění-základny--posuvníky-se-nesmršťují-pod-vlastními-úchyty).

</Note>

Pro ukázku použití histogramu použijeme následující příklad:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Histogram atributu nad atributy `width` a `height`](/documentation/user/en/query/requirements/examples/histogram/attribute-histogram.evitaql)

</SourceCodeTabs>

Zjednodušený výsledek vypadá takto:

<MDInclude sourceVariable="extraResults.AttributeHistogram">[Výsledek histogramu atributu `width` a `height`](/documentation/user/en/query/requirements/examples/histogram/attribute-histogram.evitaql.string.md)</MDInclude>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek histogramu atributu `width` a `height` ve formátu JSON

</NoteTitle>

Výsledek histogramu ve formátu JSON je o něco obsáhlejší, ale stále poměrně čitelný:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.AttributeHistogram">[Výsledek histogramu atributu `width` a `height` ve formátu JSON](/documentation/user/en/query/requirements/examples/histogram/attribute-histogram.evitaql.json.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.attributeHistogram">[Výsledek histogramu atributu `width` a `height` ve formátu JSON](/documentation/user/en/query/requirements/examples/histogram/attribute-histogram.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="extraResults.attributeHistogram">[Výsledek histogramu atributu `width` a `height` ve formátu JSON](/documentation/user/en/query/requirements/examples/histogram/attribute-histogram.rest.json.md)</MDInclude>

</LS>

</Note>

### Optimalizace obsahu histogramu atributu

Při uživatelském testování jsme zjistili, že histogramy s řídkými daty nejsou příliš užitečné. Kromě toho, že nevypadají dobře, jsou často obtížněji ovladatelné widgetem, který histogram ovládá a snaží se držet hranic bucketů. Proto jsme zavedli nový režim výpočtu histogramu – `OPTIMIZED`. V tomto režimu se algoritmus výpočtu histogramu snaží snížit počet bucketů, když jsou data řídká a mezi buckety by byly velké mezery (prázdné buckety). Výsledkem jsou kompaktnější histogramy, které poskytují lepší uživatelský zážitek.

Pro ukázku optimalizace histogramu použijeme následující příklad:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Optimalizovaný histogram atributu nad atributem `width`](/documentation/user/en/query/requirements/examples/histogram/attribute-histogram-optimized.evitaql)

</SourceCodeTabs>

Zjednodušený výsledek vypadá takto:

<MDInclude sourceVariable="extraResults.AttributeHistogram">[Výsledek optimalizovaného histogramu atributu `width`](/documentation/user/en/query/requirements/examples/histogram/attribute-histogram-optimized.evitaql.string.md)</MDInclude>

<Note type="info">

<NoteTitle toggles="true">

##### Optimalizovaný výsledek histogramu atributu `width` a `height` ve formátu JSON

</NoteTitle>

Optimalizovaný výsledek histogramu ve formátu JSON je o něco obsáhlejší, ale stále poměrně čitelný:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.AttributeHistogram">[Výsledek optimalizovaného histogramu atributu `width`](/documentation/user/en/query/requirements/examples/histogram/attribute-histogram-optimized.evitaql.json.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.attributeHistogram">[Výsledek optimalizovaného histogramu atributu `width`](/documentation/user/en/query/requirements/examples/histogram/attribute-histogram-optimized.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="extraResults.attributeHistogram">[Výsledek optimalizovaného histogramu atributu `width`](/documentation/user/en/query/requirements/examples/histogram/attribute-histogram-optimized.rest.json.md)</MDInclude>

</LS>

</Note>

Jak vidíte, počet bucketů byl upraven podle dat, na rozdíl od výchozího chování.

### Equalizace histogramu atributu

Standardní histogramy používají stejně široké buckety v celém rozsahu hodnot. To funguje dobře pro rovnoměrně rozložená data, ale může být problematické, když jsou data silně vychýlená. Například pokud 90 % produktů má šířku mezi 10–50 cm a pouze 10 % mezi 50–500 cm, stejně široké buckety by natlačily většinu produktů do prvních několika bucketů a v horním rozsahu by zůstalo mnoho prázdných bucketů.

Chování **EQUALIZED** toto řeší tím, že hranice bucketů umisťuje podle kumulativního rozdělení četností. Místo dělení rozsahu hodnot na stejně široké intervaly dělí *záznamy* do přibližně stejně velkých skupin. Každý bucket tak pokrývá zhruba stejný počet položek, což poskytuje vyváženější a informativnější histogram.

Tato technika je inspirována [equalizací histogramu v obrazovém zpracování](https://www.howdoi.me/blog/slider-scale.html), upravenou pro UX filtrů s jezdcem. Algoritmus:

1. Spočítá celkovou váhu (součet všech počtů záznamů)
2. Spočítá kumulativní četnost pro každou unikátní hodnotu
3. Umístí hranici na první hodnotu, jejíž kumulativní četnost dosáhne každého pořadí `k / bucketCount` — to je empirická kvantilová funkce, vzorkovaná v rovnoměrně rozložených pořadích
4. Vynechá duplicitní hranice a pokud jedna hodnota pohltila dvě nebo více pořadí, navíc otevře bucket na *další* hodnotě, aby byly záznamy těžké hodnoty uzavřeny do vlastního bucketu
5. Spočítá skutečné výskyty v každém výsledném bucketu

Krok 4 zajišťuje, že výsledek je poctivý na reálných maloobchodních datech. Cena jako 999 může sdílet stovky produktů a hranici lze vždy umístit pouze *na* hodnotu, kterou data obsahují — cenu nelze rozdělit napůl. Přičtení této hodnoty ke každému pořadí, které pohltila, udržuje buckety za ní od vyhladovění, za cenu vrácení menšího počtu bucketů, než bylo požadováno. **To je normální a správné: vždy vykreslete tolik bucketů, kolik jich přišlo, nikdy nepředpokládejte, že jich je `bucketCount`.**

Pro ukázku equalizovaného histogramu použijeme následující příklad:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Equalizovaný histogram atributu nad atributem `width`](/documentation/user/en/query/requirements/examples/histogram/attribute-histogram-equalized.evitaql)

</SourceCodeTabs>

Zjednodušený výsledek vypadá takto:

<MDInclude sourceVariable="extraResults.AttributeHistogram">[Výsledek equalizovaného histogramu atributu `width`](/documentation/user/en/query/requirements/examples/histogram/attribute-histogram-equalized.evitaql.string.md)</MDInclude>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek equalizovaného histogramu atributu `width` ve formátu JSON

</NoteTitle>

Výsledek equalizovaného histogramu ve formátu JSON je o něco obsáhlejší, ale stále poměrně čitelný:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.AttributeHistogram">[Výsledek equalizovaného histogramu atributu `width`](/documentation/user/en/query/requirements/examples/histogram/attribute-histogram-equalized.evitaql.json.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.attributeHistogram">[Výsledek equalizovaného histogramu atributu `width`](/documentation/user/en/query/requirements/examples/histogram/attribute-histogram-equalized.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="extraResults.attributeHistogram">[Výsledek equalizovaného histogramu atributu `width`](/documentation/user/en/query/requirements/examples/histogram/attribute-histogram-equalized.rest.json.md)</MDInclude>

</LS>

</Note>

Jak vidíte, na rozdíl od standardních histogramů, kde jsou šířky bucketů stejné, equalizované histogramy upravují šířky bucketů tak, aby rozložily záznamy rovnoměrněji. Díky tomu je histogram užitečnější pro filtrování při vychýleném rozdělení dat.

## Cenový histogram

<LS to="e,j,r,c">

```evitaql-syntax
priceHistogram(
    argument:int!,
    argument:enum(STANDARD|OPTIMIZED|EQUALIZED|EQUALIZED_OPTIMIZED)
)
```

<dl>
    <dt>argument:int!</dt>
    <dd>
        počet sloupců (bucketů) v histogramu; počet by měl být zvolen tak, aby se histogram dobře vešel do dostupného prostoru na obrazovce
    </dd>
    <dt>argument:enum(STANDARD|OPTIMIZED|EQUALIZED|EQUALIZED_OPTIMIZED)</dt>
    <dd>
        Chování výpočtu histogramu:
        <ul>
            <li><strong>STANDARD</strong> (výchozí): Vrací přesně požadovaný počet bucketů se stejně širokými intervaly v celém rozsahu hodnot.</li>
            <li><strong>Optimalizováno</strong>: Vrací méně bucketů, když jsou data řídká, aby se předešlo velkým mezerám (prázdným bucketům).</li>
            <li><strong>Vyrovnáno</strong>: Umisťuje hranice bucketů na empirickou kvantilovou funkci tak, aby každý bucket pokrýval přibližně stejný podíl záznamů. To poskytuje lepší uživatelský zážitek při silně vychýlených datech. Nikdy nevrací více bucketů, než bylo požadováno, a vrací méně vždy, když jediná hodnota je sdílena tolika záznamy, že pohltí několik kvantilových intervalů do jednoho.</li>
            <li><strong>EQUALIZED_OPTIMIZED</strong>: <em>Od verze 2026.2 zastaralé – použijte EQUALIZED.</em> Identické s EQUALIZED. Equalized algoritmus umisťuje každou hranici na hodnotu, kterou data skutečně obsahují, a proto nikdy nevytváří prázdný bucket, takže už není co optimalizovat.</li>
        </ul>
    </dd>
</dl>

</LS>

<LS to="e,j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/extraResult/PriceHistogram.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/ExtraResults/PriceHistogram.cs</SourceClass></LS>
<LS to="g,r">cenový histogram</LS>
je vypočítáván z [ceny k prodeji](../filtering/price.md). Pouze
[`priceBetween`](../filtering/price.md#cena-v-rozmezí) umístěné uvnitř
[`userFilter`](../filtering/behavioral.md#uživatelský-filtr) je **vyloučeno** ze základny cenového histogramu, aby se cenový jezdec nesmršťoval pod vlastní rukojetí při jeho posouvání uživatelem. Výběry rozsahu atributů
([`attributeBetween`](../filtering/comparable.md#atribut-mezi),
[`histogramHaving`](../filtering/references.md#histogram-having)) a výběry facet
([`facetHaving`](../filtering/references.md#facet-having)) zůstávají aplikovány, takže cenový histogram odráží ceny, které jsou skutečně dosažitelné při aktuálním výběru rozsahu atributů a facet uživatele.

Požadavek [`priceType`](price.md#typ-ceny) určuje zdrojovou vlastnost ceny pro výpočet histogramu. Pokud není požadavek uveden, histogram vizualizuje cenu s daní.

### Granularita cenového histogramu a zpracování vnitřních záznamů

Histogram odpovídá na otázku *"jaké ceny jsou dosažitelné v kandidátském poolu?"* Odpověď závisí na tom, jak kolekce zpracovává vnitřní záznamy (`PriceInnerRecordHandling`), protože to určuje, co představuje jeden datový bod ceny:

| Zpracování vnitřních záznamů | Datový bod histogramu na entitu |
|------------------------------|---------------------------------|
| `NONE`                       | Jeden — cena k prodeji entity   |
| `SUM`                        | Jeden — součtová cena všech vnitřních záznamů |
| `LOWEST_PRICE`               | **Jeden na id vnitřního záznamu** — vítězná cena každé varianty |

Pravidlo se aplikuje **na každou entitu**, podle jejího vlastního zpracování. Kandidátský pool, který míchá režimy zpracování — například kategorie obsahující jak jednoduché produkty, tak master/variant produkty — tedy přispívá sjednocením obou pravidel: každý `LOWEST_PRICE` master se rozvine na jeden datový bod za variantu, zatímco jeho sousedé s `NONE` a `SUM` přispějí jednou cenou k prodeji každý.

Pro ukázku použití histogramu použijeme následující příklad:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Cenový histogram](/documentation/user/en/query/requirements/examples/histogram/price-histogram.evitaql)

</SourceCodeTabs>

Zjednodušený výsledek vypadá takto:

<MDInclude sourceVariable="extraResults.PriceHistogram">[Výsledek cenového histogramu](/documentation/user/en/query/requirements/examples/histogram/price-histogram.evitaql.string.md)</MDInclude>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek cenového histogramu ve formátu JSON

</NoteTitle>

Výsledek histogramu ve formátu JSON je o něco obsáhlejší, ale stále poměrně čitelný:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.PriceHistogram">[Výsledek cenového histogramu ve formátu JSON](/documentation/user/en/query/requirements/examples/histogram/price-histogram.evitaql.json.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.priceHistogram">[Výsledek cenového histogramu ve formátu JSON](/documentation/user/en/query/requirements/examples/histogram/price-histogram.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="extraResults.priceHistogram">[Výsledek cenového histogramu ve formátu JSON](/documentation/user/en/query/requirements/examples/histogram/price-histogram.rest.json.md)</MDInclude>

</LS>

</Note>

### Optimalizace obsahu cenového histogramu

Při uživatelském testování jsme zjistili, že histogramy s řídkými daty nejsou příliš užitečné. Kromě toho, že nevypadají dobře, jsou často obtížněji ovladatelné widgetem, který histogram ovládá a snaží se držet hranic bucketů. Proto jsme zavedli nový režim výpočtu histogramu – `OPTIMIZED`. V tomto režimu se algoritmus výpočtu histogramu snaží snížit počet bucketů, když jsou data řídká a mezi buckety by byly velké mezery (prázdné buckety). Výsledkem jsou kompaktnější histogramy, které poskytují lepší uživatelský zážitek.

Pro ukázku optimalizace histogramu použijeme následující příklad:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Optimalizovaný cenový histogram](/documentation/user/en/query/requirements/examples/histogram/price-histogram-optimized.evitaql)

</SourceCodeTabs>

Zjednodušený výsledek vypadá takto:

<MDInclude sourceVariable="extraResults.PriceHistogram">[Výsledek optimalizovaného cenového histogramu](/documentation/user/en/query/requirements/examples/histogram/price-histogram-optimized.evitaql.string.md)</MDInclude>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek optimalizovaného cenového histogramu ve formátu JSON

</NoteTitle>

Optimalizovaný výsledek histogramu ve formátu JSON je o něco obsáhlejší, ale stále poměrně čitelný:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.PriceHistogram">[Výsledek optimalizovaného cenového histogramu](/documentation/user/en/query/requirements/examples/histogram/price-histogram-optimized.evitaql.json.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.priceHistogram">[Výsledek optimalizovaného cenového histogramu](/documentation/user/en/query/requirements/examples/histogram/price-histogram-optimized.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="extraResults.priceHistogram">[Výsledek optimalizovaného cenového histogramu](/documentation/user/en/query/requirements/examples/histogram/price-histogram-optimized.rest.json.md)</MDInclude>

</LS>

</Note>

Jak vidíte, počet bucketů byl upraven podle dat, na rozdíl od výchozího chování.

### Equalizace cenového histogramu

Stejně jako u histogramů atributů používají standardní cenové histogramy stejně široké buckety, což může být problém u vychýlených rozdělení cen. Například na tržišti, kde většina položek stojí 10–50 dolarů, ale několik luxusních položek stojí 500–5000 dolarů, by stejně široké buckety plýtvaly místem na jezdci na drahém (ale řídkém) konci.

Chování **EQUALIZED** pro cenové histogramy umisťuje hranice bucketů podle kumulativního rozdělení četností, takže každý bucket pokrývá přibližně stejný počet produktů. To poskytuje lepší zážitek při filtrování, zejména pro e-commerce katalogy s rozmanitými cenovými rozsahy.

Pro ukázku equalizovaného cenového histogramu použijeme následující příklad:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Equalizovaný cenový histogram](/documentation/user/en/query/requirements/examples/histogram/price-histogram-equalized.evitaql)

</SourceCodeTabs>

Zjednodušený výsledek vypadá takto:

<MDInclude sourceVariable="extraResults.PriceHistogram">[Výsledek equalizovaného cenového histogramu](/documentation/user/en/query/requirements/examples/histogram/price-histogram-equalized.evitaql.string.md)</MDInclude>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek equalizovaného cenového histogramu ve formátu JSON

</NoteTitle>

Výsledek equalizovaného histogramu ve formátu JSON je o něco obsáhlejší, ale stále poměrně čitelný:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.PriceHistogram">[Výsledek equalizovaného cenového histogramu](/documentation/user/en/query/requirements/examples/histogram/price-histogram-equalized.evitaql.json.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.priceHistogram">[Výsledek equalizovaného cenového histogramu](/documentation/user/en/query/requirements/examples/histogram/price-histogram-equalized.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="extraResults.priceHistogram">[Výsledek equalizovaného cenového histogramu](/documentation/user/en/query/requirements/examples/histogram/price-histogram-equalized.rest.json.md)</MDInclude>

</LS>

</Note>

Jak vidíte, hranice bucketů jsou umístěny tak, aby produkty byly rozloženy rovnoměrněji v rozsahu jezdce.

## Equalizované histogramy v praxi

Equalizované chování existuje k vyřešení dvou konkrétních problémů, které se objevují ve skutečných katalozích, přičemž jeden vznikl opravou druhého. Ani jeden není zřejmý, dokud nepoložíte posuvník před zákazníka.

### Problém 1 — lineární posuvník využívá svou dráhu na špatné produkty

Maloobchodní katalogy jsou silně vychýlené: většina produktů se nachází v úzkém pásmu a několik drahých výjimek protahuje rozsah daleko za něj. Posuvník vykreslený na lineární škále dává stejnou *šířku* stejným *hodnotám*, což znamená, že téměř celou svou šířku věnuje části rozsahu, kde téměř nic není k prodeji.

Toto je dobře zdokumentované selhání použitelnosti, nikoli teoretický problém. Výzkum posuvníků Baymard Institute to říká jasně:

> Lineární škály posuvníků budou velmi často nevhodné pro e-commerce filtrování, zejména pro cenu a rozpočet. Obvykle je naprostá většina produktů shluknuta v relativně úzkém rozsahu s pouze několika výjimkami na obou koncích škály.
>
> — Christian Holst, [*Improve Form Slider UX With These 5 Requirements for Slider Interfaces*](https://baymard.com/blog/slider-interfaces),
> Baymard Institute, 2015

Jejich praktický příklad ukázal web, kde **50 % šířky posuvníku ovládalo jen 2 % produktů**, zatímco 5 % šířky ovládalo 50 % z nich — což zanechalo posuvník „zbytečně citlivý“ právě tam, kde zákazník potřebuje přesnost. Stejná studie zjistila, že více než polovina testovaných uživatelů si dvoubodové cenové posuvníky špatně vyložila už na začátku, takže jakákoli další nepřesnost dopadá na uživatele, kteří už mají potíže. Doporučení Baymardu je použít „zaujatou škálu, logaritmickou škálu nebo podobné řešení“.

Produkční katalog evitaDB s 3 237 produkty v cenách od 9 do 2 990 vykazuje téměř totožné rozložení:

| Na lineární dráze | Podíl katalogu |
|---|---|
| první polovina dráhy | **90,9 %** produktů |
| druhá polovina dráhy | **8,2 %** produktů |
| dráha obsazená prostředními 80 % produktů | **36,6 %** |

Polovina ovládacího prvku nedělá nic a ta polovina, která dělá vše, je příliš citlivá na přesné nastavení. `EQUALIZED` nahrazuje lineární škálu kvantilovou funkcí katalogu, takže každá pozice na dráze posune zákazníka přibližně přes stejný počet produktů.

<Note type="info">

Baymard také doporučuje kombinovat jakýkoli cenový posuvník s textovými vstupy, aby bylo možné zadat přesnou hodnotu. To je doplňkem této funkce, nikoli její náhradou — equalizovaná dráha umožňuje smysluplné tažení, ale psaní je stále rychlejší cestou ke konkrétnímu číslu.

</Note>

### Problém 2 — equalizace dráhy znehodnocuje sloupce

Oprava posuvníku rozbije graf nad ním. Jakmile jsou hranice segmentů zvoleny tak, aby každý segment obsahoval přibližně stejný počet produktů, vykreslení počtu produktů na segment nakreslí **rovnou řadu identických sloupců** — je to konstantní z podstaty konstrukce a zákazníkovi to nic neřekne. Úkolem histogramu je ukázat, kde produkty jsou, a equalizace osy je právě ta operace, která tuto informaci z počtů odstraní.

`relativeFrequency` proto musí nést něco jiného. Na equalizované ose čtenář ve skutečnosti vnímá, jak jsou hodnoty *nahuštěné* na každé pozici — hustotu cen, nikoli počet produktů.

Lákavým způsobem, jak toto číslo získat, je odvodit jej z šířky každého segmentu: segment obsahující mnoho produktů v úzkém rozpětí je hustý, takže `occurrences / bucketWidth` vypadá jako odpověď. Není tomu tak a důvod je důležitý. Šířka segmentu je vzdálenost mezi dvěma sousedními cenami, takže takový odhad stojí na **jediném páru sousedních hodnot** — a cenové mřížky jsou libovolné. Přecenění jednoho produktu může změnit sloupec, do kterého spadá, o řády, zatímco katalog se pro zákazníka vůbec nezměnil. Na výše uvedeném produkčním katalogu odhad odvozený ze šířky vykreslí segment s 81 produkty na `35,15` a segment s 338 produkty na `6,03` — segment se čtvrtinou produktů je téměř šestkrát vyšší než ten se čtyřnásobkem produktů.

evitaDB proto odhaduje hustotu **jednou, napříč celou cenovou osou**, a tuto křivku čte v každém segmentu. Výška sloupců se tak stává vlastností katalogu, nikoli náhodného rozdělení hranic, což je činí stabilními při změně cen, srovnatelnými napříč grafem a bezpečnými pro přímé vykreslení.

### Co tím získáte

- **Uniformní přesnost po celé dráze.** Každá pozice posuvníku posune přibližně přes stejný počet produktů, místo aby polovina ovládacího prvku dělala 91 % práce.
- **Žádné mrtvé pozice posuvníku.** Každý práh je cena, která skutečně existuje, takže každé zastavení vybírá jinou sadu produktů.
- **Sloupce, které něco znamenají a zůstávají na místě.** Výšky ukazují, kde se ceny skutečně shlukují, a přecenění jediného produktu posune nejvyšší sloupec asi o 0,01 %.
- **Profil, který můžete vykreslit přímo.** Poměr nejvyššího a nejnižšího sloupce v produkčním katalogu je přibližně 13:1 — čitelný graf bez kompresní transformace na klientu.
- **Kompromis:** můžete dostat méně segmentů, než jste požadovali. Pokud jednu cenu sdílí více produktů, než kolik má segment pojmout, není možné ji rozdělit. Vykreslete tolik segmentů, kolik jich přišlo.

<Note type="info">

<NoteTitle toggles="true">

##### Vykreslení equalizovaného histogramu — co klient musí a nesmí dělat

</NoteTitle>

Equalizace osy mění význam čísel v odpovědi a klient, který je vykreslí stejně jako standardní histogram, nakreslí chybný obrázek. Níže uvedená pravidla platí jak pro `EQUALIZED`, tak pro jeho zastaralý alias `EQUALIZED_OPTIMIZED`, a to pro histogramy atributů i cen.

`relativeFrequency` je **intenzita vykreslení v rozmezí `(0, 100]`**, kde `100` je maximum podkladové hustotní křivky. Není to počet, podíl ani pravděpodobnost.

**Dělejte**

- Škálujte výšku sloupce vůči **konstantě `100`** — `height = chartHeight * relativeFrequency / 100`.
- Každý sloupec vykreslete přes `[bucket.threshold, nextBucket.threshold)`, poslední až do `max`. Hodnota popisuje **celý segment**, ne bod uvnitř něj.
- **Dejte poslednímu sloupci minimální šířku.** Jeho práh může být roven `max` — to nastává, když je největší hodnota natolik četná, že je uzavřena do samostatného segmentu — takže sloupec vykreslený striktně podle měřítka by byl nulově široký, i když je nejvyšší v grafu.
- Zastavení posuvníku berte z `threshold`. Každý práh je reálná, volitelná hodnota, takže každá pozice posuvníku dává jinou výslednou množinu.
- Pro cokoli číselného zobrazovaného uživateli ("142 produktů") použijte `occurrences` a pro podíl `occurrences / overallCount`.

**Nedělejte**

- **Nepoužívejte `sqrt` ani `log`.** Hodnota je již lineární intenzita vykreslení s mírným dynamickým rozsahem — nejvyšší vůči mediánu je přibližně 1,2–2,0 — takže kompresní transformace zplošťuje profil, který je legitimně čitelný tak, jak je. Vykreslete jej přímo.
- **Nedělte součtem segmentů.** Equalizované hodnoty jsou normalizovány vůči nejvyššímu bodu křivky, ne vůči sobě navzájem, takže jejich součet není 100.
- **Neškálujte vůči `max()` z vrácených segmentů.** To by opět svázalo vykreslení s `bucketCount` — požádejte o více segmentů a každý sloupec by změnil výšku, i když rozdělení zůstalo stejné.
- **Nepředpokládejte, že přesně jeden segment má hodnotu `100`.** Jmenovatel je maximum křivky přes všechny pozorované hodnoty, ne přes vrácené segmenty, takže odpověď může legitimně obsahovat žádný segment na 100, nebo několik. Jediné, co je zaručeno, je `0 < relativeFrequency <= 100`.
- **Nepředpokládejte, že přišlo přesně `bucketCount` segmentů.** Méně je běžné a správné, jak bylo vysvětleno výše.
- **Nesrovnávejte `relativeFrequency` mezi různými chováními nebo různými histogramy.** Je to škála vykreslení pro každou odpověď zvlášť.

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Matematika za výpočtem

</NoteTitle>

**K použití funkce nic z toho nepotřebujete.** Vše výše je dostatečné k vyžádání equalizovaného histogramu a jeho správnému vykreslení. Tato sekce je pro čtenáře, kteří chtějí vědět, jaké zavedené statistické metody jsou použity a proč bylo nutné standardní učebnicové tvary upravit — je to pozadí, ne návod.

**Kde jsou hranice.** Equalizace osy znamená vzorkování *kvantilové funkce* — inverzní kumulativní distribuční funkce, `Q(u) = F⁻¹(u)` — v rovnoměrně rozložených pořadích `u = k / bucketCount`. Zatímco standardní histogram rozděluje *hodnotový* rozsah na stejné díly, toto rozděluje *pořadový* rozsah na stejné díly, což způsobí, že každý segment obsahuje přibližně stejný počet položek.

Existuje jedno omezení, které nemá u standardního histogramu obdobu: **hranici lze umístit pouze na hodnotu, která skutečně existuje.** Zastavení posuvníku mezi dvěma sousedními cenami vybere přesně stejné produkty jako cena pod ním, takže to není samostatná pozice. V reálných katalozích je to běžné, protože maloobchodní ceny jsou plné duplicit — jediná cena jako 999 může být sdílena stovkami produktů, což je více, než kolik má segment pojmout. Když jedna hodnota pokrývá několik kvantilových pořadí, jsou pouze dvě poctivé možnosti: nechat ji přesáhnout do následujících segmentů, nebo ji uzavřít do samostatného segmentu a vrátit méně segmentů, než bylo požadováno. Přesahování ochuzuje vše, co následuje, takže hodnota je započítána za každé pořadí, které pokrývá, a počet segmentů se vrací nižší. **To je důvod, proč je méně segmentů běžné, nikoli výjimečné.**

**Proč výška sloupce není počet.** Hranice byly zvoleny právě tak, aby každý segment obsahoval přibližně stejný počet položek, takže vykreslení `occurrences` na equalizované ose nakreslí rovnou čáru — nenese žádnou informaci o rozdělení. To, co čtenář na equalizované ose vnímá, je, jak *nahuštěné* jsou hodnoty na každé pozici. Tato veličina má ve statistické literatuře jméno: **density-quantile function** `f(F⁻¹(u))`, zavedená Parzenem. Je to hustota podkladových hodnot, vzorkovaná podél equalizované osy, a to je to, co `relativeFrequency` udává.

**Jak se hustota odhaduje.** Pomocí *odhadování hustoty jádrem* (kernel density estimation), standardního neparametrického přístupu:

```
f̂(x) = 1 / (n · h) · Σ K( (x − xᵢ) / h )
```

Každé pozorování přispívá malým hrbolkem šířky `h` se středem v sobě, a hrbolky se sčítají. Jádro `K` je trojúhelníkové, `K(u) = max(0, 1 − |u|)`: má *kompaktní podporu*, takže pozorování ovlivňuje pouze hodnoty v okruhu `h`, což umožňuje výpočet celé křivky v jednom lineárním průchodu daty.

Jediným důležitým parametrem je šířka pásma `h`. Řídí se **Silvermanovým pravidlem palce**:

```
h ≈ 0.9 · min(σ, IQR / 1.34) · n^(−1/5)
```

`min` zajišťuje robustnost: `σ` je citlivé na jedinou výjimku, interkvartilové rozpětí nikoli, a použití menší z těchto dvou hodnot zabrání tomu, aby jedna vzdálená hodnota zploštila celou křivku. `1.34` je konstanta pro normalitu — pro normální rozdělení platí `IQR ≈ 1.34 σ` — takže oba kandidáti jsou ve stejných jednotkách. Pravidlo je uvedeno pro jádro měřené ve směrodatných odchylkách, zatímco `h` je zde *poloviční šířka*; trojúhelníkové jádro s poloviční šířkou `h` má rozptyl `h² / 6`, takže platí `h = √6 · σ`.

**Tři záměrné odchylky od učebnicového pravidla.** Každá existuje proto, že histogram, který je *překreslován* při filtrování zákazníkem, má požadavek, který běžný statistický odhad nemá: musí být **spojitou** funkcí dat. Graf, který se viditelně změní, protože byl přidán nebo přeceněn jeden produkt, působí jako chyba, bez ohledu na statistickou správnost.

- *Počet je počet **odlišných** hodnot, ne počet záznamů.* Silvermanovo `n^(−1/5)` předpokládá, že odhadujete neznámé rozdělení ze vzorku, takže více pozorování ospravedlňuje ostřejší odhad. Zde je katalog známý celý — jde o vyhlazení již dostupných dat, ne o odhad populace za nimi. Klonování každého produktu by tvar rozdělení nezměnilo, takže ani křivku; počítání záznamů místo toho by ji při zdvojnásobení nezměněného katalogu zostřilo asi o 13 %.
- *Hodnota s velkým podílem dat je omezena před měřením rozptylu.* Jediná hodnota s více než polovinou váhy pokrývá celé interkvartilové rozpětí sama, což žene `IQR` téměř k nule a s ním i šířku pásma. Omezování je provedeno plynulým `min(w, (N − w) / 2)` místo přepínače `if (w > N / 2)`, protože práh je nespojitý právě tam, kde se reálná data často vyskytují — katalog s 50,1 % na jedné hodnotě by jinak překreslil jediný produkt překračující 50 %. Omezování ovlivňuje pouze odhad rozptylu, nikdy obsah segmentů.
- *Kvartily jsou průměrovány přes pásmo pořadí, ne čteny v bodě.* Kvantil v bodě je skoková funkce vah: skočí o celý skok, jakmile jedno pozorování překročí hranici pořadí. Průměrování kvantilové funkce přes úzké pásmo kolem každého kvartilu — *L-odhadce*, `Q̄(p) = 1/(2r) · ∫ Q(u) du` — ji činí spojitou. Lineární interpolace mezi sousedními pořadovými statistikami by byla také spojitá, ale může vrátit hodnotu *uvnitř* mezery, kde žádný produkt není, což u katalogu s jednou velmi drahou položkou posune odhad někam, kde žádná data nejsou.

**Proč je měřítkem maximum křivky.** Sloupce jsou normalizovány vůči nejvyššímu bodu hustotní křivky, nikoli vůči sobě navzájem. Normalizace vůči vráceným segmentům by svázala obrázek s `bucketCount`: požádání o více sloupců by změnilo výšku všech existujících sloupců, i když se katalog nijak nezměnil. Ukotvení ke křivce činí tvar vlastností pouze dat — což je také důvod, proč nelze hodnotu srovnávat mezi dvěma různými histogramy.

**Další čtení.** [Histogram equalization in image processing](https://www.howdoi.me/blog/slider-scale.html) pro původní myšlenku; Parzen (1979), *Nonparametric statistical data modeling*, pro density-quantile funkci; Silverman (1986), *Density Estimation for Statistics and Data Analysis*, pro pravidlo šířky pásma.

</Note>

## Uvolnění základny — posuvníky se nesmršťují pod vlastními úchyty

Každý histogram odpovídá na otázku „co by bylo dosažitelné, kdybych pustil tento posuvník a posunul jej na krajní hodnoty?“ Histogram, jehož `[min, max]` by se pokaždé, když uživatel posune posuvník dovnitř, zmenšil, by uživatele uvěznil v zužujícím se rozsahu — každý posun by zmenšil prostor pro další posun a návrat k širšímu rozsahu by byl nemožný bez resetování posuvníku na plný rozsah. Aby se tomu zabránilo, musí každý histogram udržovat `[min, max]` základnu, která **skryje uživatelovy vlastní výběry rozsahu**, ale stále respektuje výběry provedené na jiných filtračních plochách (tlačítka facety, cenový posuvník atd.).

### Jak evitaDB uplatňuje uvolnění základny

Tři rodiny filtrů uvnitř [`userFilter`](../filtering/behavioral.md#uživatelský-filtr) se účastní uvolnění základny:

1. **Posuvníky rozsahu atributů** — [`attributeBetween`](../filtering/comparable.md#atribut-mezi) a
   [`histogramHaving`](../filtering/references.md#histogram-having). Tyto ovládají histogramy atributů, jak na
   běžných atributech entity, tak na histogramy na úrovni referencí.
2. **Výběry facety** — [`facetHaving`](../filtering/references.md#facet-having). Tyto ovládají souhrn facety
   a jeho výpočty dopadu.
3. **Cenový rozsah** — [`priceBetween`](../filtering/price.md#cena-v-rozmezí). Tento ovládá cenový histogram.

Když se počítá projekce mimo výsledek (histogram atributů, souhrn facety s dopadem, cenový histogram), evitaDB
odstraní **pouze rodinu filtrů pro tuto projekci**. Ostatní filtry, včetně těch mimo tyto tři rodiny, zůstávají v základně. Všechny filtry se stále uplatňují na hlavní stránce entity.

### Praktický příklad

Předpokládejme, že uživatel prochází `Product` a provedl tři nezávislé výběry:

```evitaql
userFilter(
    facetHaving("brand", entityHaving(attributeEquals("code", "amazon"))),
    attributeBetween("height", 50, 120),
    priceBetween(100, 500)
)
```

a dotaz také požaduje `attributeHistogram(20, "height", "width")`, `priceHistogram(20)` a souhrn facety s `IMPACT`. evitaDB vypočítá čtyři základny v jednom průchodu:

| Vlastní výpočet | Co základna skryje | Co základna ponechá použité |
|------------------|-------------------------|---------------------------------|
| **histogram výšky** | všechny posuvníky rozsahu atributů — `attributeBetween("height", …)` a všechny ostatní `attributeBetween` nebo `histogramHaving` ve stejném `userFilter` | `facetHaving("brand", …)`, `priceBetween(100, 500)` |
| **histogram šířky** | totéž — všechny posuvníky rozsahu atributů jsou odstraněny pro jakýkoli histogram atributu v dotazu | `facetHaving("brand", …)`, `priceBetween(100, 500)` |
| **dopad facety** pro jiné značky | každý výběr `facetHaving` | `attributeBetween("height", …)`, `priceBetween(100, 500)` |
| **cenový histogram** | `priceBetween(100, 500)` | `facetHaving("brand", …)`, `attributeBetween("height", …)` |

To také znamená, že **přidání druhého posuvníku na stejnou filtrační plochu nezmenší rozsah prvního**: pokud dotaz obsahuje jak `attributeBetween("height", 50, 120)`, tak `attributeBetween("width", 10, 40)`, každý histogram atributu je vypočítán s *oběma* posuvníky odstraněnými, takže žádný posuvník nezmenšuje `[min, max]` druhého při tažení uživatelem.

### Doporučené nosiče rozsahu

Vyberte podřízený prvek `userFilter`, který odpovídá tomu, kde posuvník žije — každý z nich je evitaDB rozpoznán jako nosič rozsahu a je odstraněn z příslušné základny histogramu:

| Posuvník je na … | Doporučený podřízený prvek `userFilter` |
|-------------------|--------------------------------|
| běžný atribut entity (`Product.width`, `Product.height`, …) | [`attributeBetween`](../filtering/comparable.md#atribut-mezi) |
| histogram na úrovni reference (např. `parameterValues.height` na `Product`) | [`histogramHaving`](../filtering/references.md#histogram-having) — hlavní nosič pro histogramy na referencích; také rozlišuje mezi více histogramy na stejné referenci |
| prodejní cena | [`priceBetween`](../filtering/price.md#cena-v-rozmezí) |
| výběr facety | [`facetHaving`](../filtering/references.md#facet-having) |

Běžný [`referenceHaving`](../filtering/references.md#reference-having) **není** uvnitř `userFilter` akceptován —
nemá význam posuvníku a neúčastnil by se uvolnění základny. Pro nosiče posuvníků na referencích použijte
[`histogramHaving`](../filtering/references.md#histogram-having).