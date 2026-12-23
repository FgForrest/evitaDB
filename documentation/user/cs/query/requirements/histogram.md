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
Histogramy se v e-commerce používají jen v několika situacích. Nejčastěji slouží k filtrování produktů podle ceny. Příklad takového histogramu najdete na webu Booking.com:

![Cenový filtr s histogramem na Booking.com](../../../en/query/requirements/assets/price-histogram.png "Booking.com price histogram filter")

Je škoda, že se histogram nepoužívá častěji. Dobře ukazuje rozložení atributů s mnoha různými hodnotami, jako je hmotnost, výška nebo šířka produktu.

Datová struktura histogramu usnadňuje vykreslování na frontendu. Obsahuje následující pole:

- **`min`** - minimální hodnota atributu v aktuálním kontextu filtru
- **`max`** - maximální hodnota atributu v aktuálním kontextu filtru
- **`overallCount`** - součet výskytů ve všech bucketech
- **`buckets`** - *seřazené* pole bucketů, z nichž každý obsahuje následující pole:
  - **`threshold`** - dolní hranice bucketu. Horní hranicí je dolní hranice následujícího bucketu, u posledního bucketu je to `max`
  - **`occurrences`** - počet prvků, jejichž hodnota atributu spadá do bucketu
  - **`relativeFrequency`** - výška sloupce na stupnici od 0 do 100. Hodnota slouží pouze k vykreslení. Pro číselné údaje uživateli použijte `occurrences` a pro podíl `occurrences / overallCount`:
    - U **standardních histogramů** jde o procento z celkového počtu výskytů, vypočtené jako `(occurrences / overallCount) * 100`. Hodnoty dávají dohromady 100 a prázdné buckety mají hodnotu 0.
    - U **vyrovnaných histogramů** jde o vyhlazenou **hustotu hodnot** v bucketu, normalizovanou vůči maximu křivky hustoty. Hodnota leží v `(0, 100]`, kde 100 odpovídá nejvyššímu bodu křivky. Součet hodnot obecně není 100 a žádný bucket není prázdný. Použití při vykreslování popisuje část [Vyrovnané histogramy v praxi](#vyrovnané-histogramy-v-praxi).
  - **`requested`**:
    - obsahuje `true`, pokud dotaz neobsahoval žádné omezení [attributeBetween](../filtering/comparable.md#hodnota-atributu-v-rozsahu) nebo [priceBetween](../filtering/price.md#cena-v-rozmezí)
    - obsahuje `true`, pokud dotaz obsahoval omezení [attributeBetween](../filtering/comparable.md#hodnota-atributu-v-rozsahu) nebo [priceBetween](../filtering/price.md#cena-v-rozmezí) pro daný atribut nebo cenu a dolní hranice bucketu spadá do rozsahu omezení (včetně krajních hodnot)
    - obsahuje `false` v ostatních případech

<Note type="info">

Rovnost `overallCount = součet výskytů v bucketech` platí vždy. Pokud jsou vstupní hodnoty **rozsahy** (viz [histogramy referencí](../../use/schema.md#histogramy-referencí), jediné, které je podporují), může jeden prvek spadat do více bucketů. Hodnota `overallCount` pak může přesáhnout počet různých prvků zahrnutých do histogramu. U histogramů se skalárními vstupy se obě hodnoty rovnají.

Hodnota `relativeFrequency` slouží k vykreslení na stupnici 0–100 v obou případech. U standardního histogramu vychází z poměru `occurrences` ku `overallCount`. Pokud jsou vstupem rozsahy, čitatel i jmenovatel počítají dvojice **(prvek, bucket, do kterého zasahuje)**. Výška sloupce je tedy úměrná tomu, kolik takových dvojic na bucket připadá. Ve vyrovnaném histogramu se výška odvozuje přímo z hustoty na ose hodnot a na `overallCount` nezávisí. Toto upozornění se na něj tedy nevztahuje.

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
        počet sloupců (bucketů) v histogramu. Zvolte ho tak, aby se histogram vešel do prostoru na obrazovce
    </dd>
    <dt>argument:enum(STANDARD|OPTIMIZED|EQUALIZED|EQUALIZED_OPTIMIZED)</dt>
    <dd>
        Režim výpočtu histogramu:
        <ul>
            <li><strong>STANDARD</strong> (výchozí): Vrací přesně požadovaný počet bucketů se stejně širokými intervaly v celém rozsahu hodnot.</li>
            <li><strong>OPTIMIZED</strong>: U řídkých dat vrací méně bucketů, aby v histogramu nevznikaly velké mezery tvořené prázdnými buckety.</li>
            <li><strong>EQUALIZED</strong>: Hranice bucketů určuje podle empirické kvantilové funkce, aby na každý bucket připadal přibližně stejný podíl záznamů. Usnadňuje tak práci se silně nesouměrně rozloženými daty. Vrací nejvýše požadovaný počet bucketů. Pokud jedna velmi častá hodnota zabere několik kvantilových intervalů, sloučí je a vrátí méně bucketů.</li>
            <li><strong>EQUALIZED_OPTIMIZED</strong>: <em>Od verze 2026.2 zastaralé. Použijte EQUALIZED.</em> Oba režimy fungují stejně. Algoritmus umisťuje hranice na hodnoty, které se v datech skutečně vyskytují, takže prázdné buckety nevznikají a další optimalizace není potřeba.</li>
        </ul>
    </dd>
    <dt>argument:string+</dt>
    <dd>
        jeden nebo více názvů [atributů entity](../../use/schema.md#atributy), z jejichž hodnot se vypočítají histogramy
    </dd>
</dl>

</LS>

<LS to="e,j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/extraResult/AttributeHistogram.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/ExtraResults/AttributeHistogram.cs</SourceClass></LS>
<LS to="g,r">histogram atributu</LS>
lze vypočítat z libovolného číselného [filtrovatelného atributu](../../use/data-model.md#atributy-unikátní-filtrovatelné-řaditelné-lokalizované).
Do výpočtu vstupují jen hodnoty prvků, které splňují povinnou část filtru. Při výpočtu histogramu atributu
evitaDB **vynechá** omezení rozsahu uvnitř [`userFilter`](../filtering/behavioral.md#uživatelský-filtr),
tedy [`attributeBetween`](../filtering/comparable.md#hodnota-atributu-v-rozsahu)
a [`histogramHaving`](../filtering/references.md#histogram-having), aby posun jezdce nezúžil dráhu posuvníku.
Výběr faset ([`facetHaving`](../filtering/references.md#facet-having)) i cenový rozsah
([`priceBetween`](../filtering/price.md#cena-v-rozmezí)) dál platí. Histogram tak ukazuje rozsah hodnot atributu
dostupný při aktuálním nastavení faset a ceny. Důvody a příklad najdete v části o
[vynechávání filtrů při výpočtu histogramu](#vynechávání-filtrů-při-výpočtu-histogramu).

<Note type="info">

<NoteTitle toggles="true">

##### Mohu požadovat více histogramů s různým počtem bucketů?
</NoteTitle>

Ano. Můžete zadat několik požadavků `attributeHistogram` vedle sebe a u každého nastavit počet bucketů a režim pro atributy, které uvádí. Pro jeden atribut tak můžete požadovat 20 bucketů a pro druhý 3.

Pro každý atribut může být ve výsledku jen jeden histogram. Požadavek na stejný atribut můžete zopakovat, pokud se shoduje počet bucketů, režim i sada rozsahů. Při neshodě evitaDB dotaz odmítne. Samostatný požadavek zahrnuje všechny prohledávané rozsahy. Pokud požadavek vložíte do [`inScope`](behavioral.md#požadavky-v-určitém-rozsahu), histogram se podle [pravidel výpočtu histogramu](#vynechávání-filtrů-při-výpočtu-histogramu) vypočítá z odpovídajících entit v uvedeném rozsahu.

</Note>

V následujícím příkladu vypočítáme histogramy šířky a výšky:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Histogramy atributů `width` a `height`](/documentation/user/en/query/requirements/examples/histogram/attribute-histogram.evitaql)

</SourceCodeTabs>

Zjednodušený výsledek vypadá takto:

<MDInclude sourceVariable="extraResults.AttributeHistogram">[Výsledek histogramů atributů `width` a `height`](/documentation/user/en/query/requirements/examples/histogram/attribute-histogram.evitaql.string.md)</MDInclude>

<Note type="info">

<NoteTitle toggles="true">

##### Histogramy atributů `width` a `height` ve formátu JSON

</NoteTitle>

Výsledek histogramu ve formátu JSON je o něco obsáhlejší, ale stále poměrně čitelný:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.AttributeHistogram">[Histogramy atributů `width` a `height` ve formátu JSON](/documentation/user/en/query/requirements/examples/histogram/attribute-histogram.evitaql.json.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.attributeHistogram">[Histogramy atributů `width` a `height` ve formátu JSON](/documentation/user/en/query/requirements/examples/histogram/attribute-histogram.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="extraResults.attributeHistogram">[Histogramy atributů `width` a `height` ve formátu JSON](/documentation/user/en/query/requirements/examples/histogram/attribute-histogram.rest.json.md)</MDInclude>

</LS>

</Note>

### Optimalizace obsahu histogramu atributu

Při uživatelském testování jsme zjistili, že histogramy s řídkými daty nejsou příliš užitečné. Hůř se čtou i ovládají, pokud posuvník přeskakuje mezi hranicemi bucketů. Proto jsme zavedli režim `OPTIMIZED`. Pokud by mezi obsazenými buckety vznikly velké mezery, algoritmus počet bucketů sníží. Výsledný histogram je kompaktnější a lépe se s ním pracuje.

V příkladu optimalizujeme histogram šířky:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Optimalizovaný histogram atributu `width`](/documentation/user/en/query/requirements/examples/histogram/attribute-histogram-optimized.evitaql)

</SourceCodeTabs>

Zjednodušený výsledek vypadá takto:

<MDInclude sourceVariable="extraResults.AttributeHistogram">[Výsledek optimalizovaného histogramu atributu `width`](/documentation/user/en/query/requirements/examples/histogram/attribute-histogram-optimized.evitaql.string.md)</MDInclude>

<Note type="info">

<NoteTitle toggles="true">

##### Optimalizované histogramy atributů `width` a `height` ve formátu JSON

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

Počet bucketů se v tomto režimu přizpůsobí datům.

### Vyrovnání histogramu atributu

Standardní histogramy používají stejně široké buckety v celém rozsahu hodnot. To funguje dobře u rovnoměrně rozložených dat. Má-li však například 90 % produktů šířku 10–50 cm a jen 10 % šířku 50–500 cm, většina produktů se vejde do prvních několika bucketů a ve vyšší části rozsahu jich mnoho zůstane prázdných.

Režim **EQUALIZED** určuje hranice bucketů podle kumulativního rozdělení četností. Pracuje se skupinami *záznamů* přibližně stejné velikosti. Každý bucket tak zahrnuje zhruba stejný počet položek a histogram je vyváženější a lépe čitelný.

Technika vychází z [ekvalizace histogramu při zpracování obrazu](https://www.howdoi.me/blog/slider-scale.html) a je přizpůsobená filtrům s posuvníkem. Algoritmus:

1. Spočítá celkovou váhu (součet všech počtů záznamů)
2. Spočítá kumulativní četnost pro každou unikátní hodnotu
3. Pro každou kvantilovou úroveň `k / bucketCount` umístí hranici na první hodnotu, jejíž relativní kumulativní četnost tuto úroveň dosáhne. Získá tak hodnoty empirické kvantilové funkce v pravidelných rozestupech.
4. Vynechá duplicitní hranice. Pokud na jednu hodnotu připadnou dvě nebo více kvantilových úrovní, vloží další hranici na *následující* hodnotu, aby záznamy s touto častou hodnotou zůstaly v samostatném bucketu.
5. Spočítá skutečné výskyty v každém výsledném bucketu

Krok 4 je důležitý u skutečných maloobchodních dat. Třeba cenu 999 mohou mít stovky produktů a hranice musí ležet na hodnotě, která v datech existuje. Pozorování se stejnou cenou nejde rozdělit do různých bucketů. Když algoritmus zohlední všechny kvantilové úrovně, na které tato cena připadá, mohou i následující buckety pokrýt smysluplnou část dat. Výsledných bucketů ale může být méně. **Vykreslete vždy tolik bucketů, kolik jich odpověď skutečně obsahuje. Počet se může lišit od `bucketCount`.**

V následujícím příkladu vypočítáme vyrovnaný histogram šířky:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Vyrovnaný histogram atributu `width`](/documentation/user/en/query/requirements/examples/histogram/attribute-histogram-equalized.evitaql)

</SourceCodeTabs>

Zjednodušený výsledek vypadá takto:

<MDInclude sourceVariable="extraResults.AttributeHistogram">[Vyrovnaný histogram atributu `width`](/documentation/user/en/query/requirements/examples/histogram/attribute-histogram-equalized.evitaql.string.md)</MDInclude>

<Note type="info">

<NoteTitle toggles="true">

##### Vyrovnaný histogram atributu `width` ve formátu JSON

</NoteTitle>

Výsledek vyrovnaného histogramu ve formátu JSON je o něco obsáhlejší, ale stále poměrně čitelný:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.AttributeHistogram">[Vyrovnaný histogram atributu `width`](/documentation/user/en/query/requirements/examples/histogram/attribute-histogram-equalized.evitaql.json.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.attributeHistogram">[Vyrovnaný histogram atributu `width`](/documentation/user/en/query/requirements/examples/histogram/attribute-histogram-equalized.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="extraResults.attributeHistogram">[Vyrovnaný histogram atributu `width`](/documentation/user/en/query/requirements/examples/histogram/attribute-histogram-equalized.rest.json.md)</MDInclude>

</LS>

</Note>

Vyrovnaný histogram volí šířku bucketů tak, aby v nich byly záznamy rozložené rovnoměrněji. To usnadňuje filtrování, pokud jsou hodnoty v datech rozložené nesouměrně.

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
        počet sloupců (bucketů) v histogramu. Zvolte ho tak, aby se histogram vešel do prostoru na obrazovce
    </dd>
    <dt>argument:enum(STANDARD|OPTIMIZED|EQUALIZED|EQUALIZED_OPTIMIZED)</dt>
    <dd>
        Režim výpočtu histogramu:
        <ul>
            <li><strong>STANDARD</strong> (výchozí): Vrací přesně požadovaný počet bucketů se stejně širokými intervaly v celém rozsahu hodnot.</li>
            <li><strong>OPTIMIZED</strong>: U řídkých dat vrací méně bucketů, aby v histogramu nevznikaly velké mezery tvořené prázdnými buckety.</li>
            <li><strong>EQUALIZED</strong>: Hranice bucketů určuje podle empirické kvantilové funkce, aby na každý bucket připadal přibližně stejný podíl záznamů. Usnadňuje tak práci se silně nesouměrně rozloženými daty. Vrací nejvýše požadovaný počet bucketů. Pokud jedna velmi častá hodnota zabere několik kvantilových intervalů, sloučí je a vrátí méně bucketů.</li>
            <li><strong>EQUALIZED_OPTIMIZED</strong>: <em>Od verze 2026.2 zastaralé. Použijte EQUALIZED.</em> Oba režimy fungují stejně. Algoritmus umisťuje hranice na hodnoty, které se v datech skutečně vyskytují, takže prázdné buckety nevznikají a další optimalizace není potřeba.</li>
        </ul>
    </dd>
</dl>

</LS>

<LS to="e,j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/extraResult/PriceHistogram.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/ExtraResults/PriceHistogram.cs</SourceClass></LS>
<LS to="g,r">cenový histogram</LS>
vychází z [prodejní ceny](../filtering/price.md). Při výpočtu evitaDB **vynechá** pouze omezení
[`priceBetween`](../filtering/price.md#cena-v-rozmezí) uvnitř
[`userFilter`](../filtering/behavioral.md#uživatelský-filtr), aby posun jezdce nezúžil dráhu cenového posuvníku.
Omezení rozsahu atributů
([`attributeBetween`](../filtering/comparable.md#hodnota-atributu-v-rozsahu),
[`histogramHaving`](../filtering/references.md#histogram-having)) i výběr faset
([`facetHaving`](../filtering/references.md#facet-having)) dál platí. Cenový histogram tak ukazuje ceny
dostupné při aktuálním výběru rozsahu atributů a faset.

Požadavek [`priceType`](price.md#typ-ceny) určuje, ze které hodnoty ceny se histogram vypočítá. Pokud požadavek neuvedete, histogram zobrazí cenu s daní.

### Vnitřní záznamy v cenovém histogramu

Histogram ukazuje, které ceny jsou dostupné v množině entit zahrnutých do výpočtu. Co se počítá jako jedna cena
v histogramu, určuje způsob zpracování vnitřních záznamů (`PriceInnerRecordHandling`):

| Zpracování vnitřních záznamů | Ceny zahrnuté do histogramu za jednu entitu |
|------------------------------|---------------------------------|
| `NONE`                       | Jedna cena, prodejní cena entity |
| `SUM`                        | Jedna cena, součet cen všech vnitřních záznamů |
| `LOWEST_PRICE`               | **Jedna cena na ID vnitřního záznamu**, vybraná cena každé varianty |

Každá entita se řídí **vlastním nastavením**. Pokud kategorie obsahuje jednoduché produkty i produkty s variantami,
přispěje každý produkt s `LOWEST_PRICE` jednou cenou za každou variantu. Každý produkt s `NONE` nebo `SUM`
přispěje jedinou prodejní cenou.

Následující příklad ukazuje dotaz na cenový histogram:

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

Při uživatelském testování jsme zjistili, že histogramy s řídkými daty nejsou příliš užitečné. Hůř se čtou i ovládají, pokud posuvník přeskakuje mezi hranicemi bucketů. Proto jsme zavedli režim `OPTIMIZED`. Pokud by mezi obsazenými buckety vznikly velké mezery, algoritmus počet bucketů sníží. Výsledný histogram je kompaktnější a lépe se s ním pracuje.

Následující příklad vypočítá optimalizovaný cenový histogram:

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

Počet bucketů se v tomto režimu přizpůsobí datům.

### Vyrovnání cenového histogramu

Standardní cenové histogramy mají stejně jako standardní histogramy atributů stejně široké buckety. Pokud na tržišti většina položek stojí 10–50 dolarů a několik luxusních výrobků 500–5 000 dolarů, zabírá část s drahými a málo zastoupenými položkami většinu dráhy posuvníku.

Režim **EQUALIZED** volí hranice bucketů podle kumulativního rozdělení četností, aby každý bucket zahrnoval přibližně stejný počet produktů. To usnadňuje filtrování zejména v katalozích s velkými cenovými rozdíly.

Následující příklad vypočítá vyrovnaný cenový histogram:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Vyrovnaný cenový histogram](/documentation/user/en/query/requirements/examples/histogram/price-histogram-equalized.evitaql)

</SourceCodeTabs>

Zjednodušený výsledek vypadá takto:

<MDInclude sourceVariable="extraResults.PriceHistogram">[Výsledek vyrovnaného cenového histogramu](/documentation/user/en/query/requirements/examples/histogram/price-histogram-equalized.evitaql.string.md)</MDInclude>

<Note type="info">

<NoteTitle toggles="true">

##### Vyrovnaný cenový histogram ve formátu JSON

</NoteTitle>

Výsledek vyrovnaného histogramu ve formátu JSON je o něco obsáhlejší, ale stále poměrně čitelný:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.PriceHistogram">[Vyrovnaný cenový histogram](/documentation/user/en/query/requirements/examples/histogram/price-histogram-equalized.evitaql.json.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.priceHistogram">[Vyrovnaný cenový histogram](/documentation/user/en/query/requirements/examples/histogram/price-histogram-equalized.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="extraResults.priceHistogram">[Vyrovnaný cenový histogram](/documentation/user/en/query/requirements/examples/histogram/price-histogram-equalized.rest.json.md)</MDInclude>

</LS>

</Note>

Hranice bucketů rozkládají produkty po dráze posuvníku rovnoměrněji.

## Vyrovnané histogramy v praxi

Vyrovnané histogramy řeší dva problémy, které se projevují při práci zákazníků s posuvníkem ve skutečných katalozích. Druhý problém vznikl při řešení prvního.

### Problém 1 – lineární posuvník věnuje většinu dráhy málo zastoupeným cenám

V maloobchodních katalozích bývá většina produktů v úzkém cenovém pásmu a několik drahých výjimek protáhne rozsah daleko za něj. Lineární posuvník věnuje stejně širokým intervalům hodnot stejně dlouhé úseky dráhy. Většinu dráhy tak zabírá rozpětí cen, za které se prodává jen máloco.

Tomuto problému s použitelností se věnoval výzkum posuvníků institutu Baymard:

> Lineární stupnice posuvníků se k filtrování v e-shopech často nehodí, zejména při výběru ceny nebo rozpočtu. Naprostá většina produktů se obvykle soustředí v poměrně úzkém rozsahu a na obou koncích stupnice je jen několik výjimek.
>
> — Christian Holst, [*Improve Form Slider UX With These 5 Requirements for Slider Interfaces*](https://baymard.com/blog/slider-interfaces),
> Baymard Institute, 2015

Ve zkoumaném e-shopu odpovídalo **50 % dráhy posuvníku jen 2 % produktů**, zatímco 5 % dráhy odpovídalo polovině produktů. Posuvník byl „zbytečně citlivý“ právě tam, kde zákazník potřeboval přesnost. Podle stejné studie navíc více než polovina účastníků testu nesprávně pochopila už samotné ovládání cenového posuvníku se dvěma jezdci. Nepřesnost jim práci dále komplikovala. Baymard doporučuje „nerovnoměrnou stupnici, logaritmickou stupnici nebo podobné řešení“.

Produkční katalog evitaDB s 3 237 produkty v cenách od 9 do 2 990 vykazuje téměř totožné rozložení:

| Na lineární dráze | Podíl katalogu |
|---|---|
| první polovina dráhy | **90,9 %** produktů |
| druhá polovina dráhy | **8,2 %** produktů |
| dráha obsazená prostředními 80 % produktů | **36,6 %** |

Na jedné polovině dráhy se výběr mění jen málo, na druhé je posuvník pro přesnou volbu příliš citlivý. Režim `EQUALIZED` používá místo lineární stupnice kvantilovou funkci katalogu. Přechod mezi sousedními pozicemi tak mění výběr přibližně o stejný počet produktů.

<Note type="info">

Baymard také doporučuje doplnit každý cenový posuvník poli pro zadání přesné hodnoty. Vyrovnaná stupnice usnadňuje práci s posuvníkem, ale konkrétní číslo zadáte rychleji přímo.

</Note>

### Problém 2 – počty po vyrovnání osy neukazují rozložení

Vyrovnání dráhy má dopad na graf nad posuvníkem. Jakmile každý bucket obsahuje přibližně stejný počet produktů, dostanete při vykreslení těchto počtů **řadu stejně vysokých sloupců**. Histogram pak neukazuje, ve kterých částech cenového rozpětí je produktů víc.

`relativeFrequency` proto na vyrovnané ose vyjadřuje, jak hustě jsou v každé části osy ceny zastoupené.

Nabízí se vypočítat hustotu jako `occurrences / bucketWidth`, protože mnoho produktů v úzkém rozpětí znamená vysokou hustotu. Šířku bucketu ale určuje **jediná dvojice sousedních cen** a jejich rozestupy nejsou pravidelné. Přecenění jednoho produktu může změnit výšku jednoho sloupce o několik řádů, i když se katalog z pohledu zákazníka prakticky nezměnil. Ve výše uvedeném katalogu dává tento postup bucketu s 81 produkty výšku `35,15` a bucketu s 338 produkty výšku `6,03`. Sloupec s přibližně čtvrtinovým počtem produktů je tedy skoro šestkrát vyšší.

evitaDB proto odhaduje hustotu **jednou pro celou cenovou osu** a pro každý bucket odečte hodnotu z této křivky. Výšky sloupců tak vycházejí z rozložení cen v katalogu, při přecenění se výrazně nemění a v rámci grafu je můžete přímo vykreslit i porovnat.

### Co tím získáte

- **Podobná přesnost po celé dráze.** Přechod mezi sousedními pozicemi mění výběr přibližně o stejný počet produktů. Na lineární stupnici výše připadá na polovinu dráhy zhruba 91 % produktů.
- **Každá pozice mění výběr.** Hranice bucketů odpovídají cenám, které se v datech skutečně vyskytují, takže na každé pozici vyberete jinou množinu produktů.
- **Stabilní výšky sloupců.** Výšky ukazují, kde se ceny soustřeďují. Přecenění jediného produktu změní výšku nejvyššího sloupce asi o 0,01 %.
- **Přímé vykreslení.** Poměr nejvyššího a nejnižšího sloupce je v produkčním katalogu přibližně 13:1. Graf je tak čitelný i bez komprese hodnot na straně klienta.
- **Případně méně bucketů.** Pokud stejnou cenu má více produktů, než má bucket pojmout, hranici mezi nimi nelze umístit. Vykreslete tolik bucketů, kolik jich odpověď obsahuje.

<Note type="info">

<NoteTitle toggles="true">

##### Jak vykreslit vyrovnaný histogram

</NoteTitle>

Vyrovnáním osy se mění význam čísel v odpovědi, takže postup pro standardní histogram dá chybný graf. Pro histogramy atributů i cen v režimu `EQUALIZED` a v jeho zastaralém aliasu `EQUALIZED_OPTIMIZED` platí stejná pravidla.

`relativeFrequency` slouží pouze k určení **výšky sloupce v rozmezí `(0, 100]`**. Hodnota `100` odpovídá maximu křivky hustoty.

**Vykreslení a hodnoty pro uživatele**

- Výšku sloupce počítejte vůči **konstantě `100`** podle vzorce `height = chartHeight * relativeFrequency / 100`.
- Každý sloupec vykreslete přes interval `[bucket.threshold, nextBucket.threshold)`, poslední až do `max`. Hodnota platí pro **celý bucket**.
- **Poslednímu sloupci nastavte minimální šířku.** Pokud nejvyšší hodnota připadne celá do samostatného bucketu, jeho dolní hranice se rovná `max`. Při přesném dodržení měřítka by měl sloupec nulovou šířku, i kdyby byl v grafu nejvyšší.
- Pozice posuvníku určujte podle `threshold`. Každá hranice je skutečná hodnota, kterou lze vybrat, takže na každé pozici dostanete jinou množinu výsledků.
- Při zobrazení počtu uživateli (například „142 produktů“) použijte `occurrences`, pro podíl použijte `occurrences / overallCount`.

**Měřítko a počet bucketů**

- **Nepoužívejte `sqrt` ani `log`.** Hodnota už přímo vyjadřuje výšku a má přiměřený dynamický rozsah. Nejvyšší sloupec je zhruba 1,2–2krát vyšší než sloupec s mediánovou výškou. Komprese by čitelný profil zbytečně zploštila.
- **Nedělte součtem hodnot v bucketech.** Výšky jsou normalizované vůči maximu křivky a jejich součet obecně není 100.
- **Nepřepočítávejte výšky vůči `max()` z vrácených bucketů.** Výšky by pak závisely na `bucketCount`. Požadavek na více bucketů by změnil výšku všech sloupců, i kdyby rozložení zůstalo stejné.
- **Nečekejte právě jeden bucket s hodnotou `100`.** Ve jmenovateli je maximum křivky přes všechny pozorované hodnoty. Odpověď tak může mít několik bucketů s hodnotou 100 nebo žádný. Zaručeno je pouze `0 < relativeFrequency <= 100`.
- **Nečekejte přesně `bucketCount` bucketů.** Běžně se může vrátit méně.
- **Nesrovnávejte `relativeFrequency` mezi režimy ani mezi různými histogramy.** Měřítko platí pro každou odpověď zvlášť.

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Jak se vyrovnaný histogram počítá

</NoteTitle>

Pro vyžádání a vykreslení vyrovnaného histogramu stačí předchozí pravidla. Tato část popisuje použité statistické metody a důvody, proč jsme upravili jejich učebnicovou podobu.

Při vyrovnání osy odečítáme hodnoty *kvantilové funkce*, tedy inverze distribuční funkce `Q(u) = F⁻¹(u)`, v pravidelných rozestupech `u = k / bucketCount`. Standardní histogram rozděluje na stejné díly osu hodnot. Vyrovnaný histogram rozděluje osu kvantilových úrovní, takže na každý bucket připadá přibližně stejný počet položek.

U vyrovnaného histogramu **musí hranice ležet na hodnotě, která v datech skutečně existuje**. Mezi dvěma sousedními cenami vybere posuvník stejné produkty jako na té nižší, takže další pozice není potřeba. V reálných katalozích má stejnou cenu často mnoho produktů. Například cenu 999 mohou mít stovky položek, tedy víc, než má jeden bucket pojmout. Pokud na jednu hodnotu připadá několik kvantilových úrovní, můžeme ji buď nechat zasáhnout do dalších bucketů, nebo ji uzavřít do vlastního bucketu a vrátit bucketů méně. Přesah by zmenšil zastoupení pozdějších hodnot, takže započítáváme každou pokrytou kvantilovou úroveň ve prospěch téže hodnoty. **Proto běžně vracíme méně bucketů, než bylo požadováno.**

Hranice bucketů volíme tak, aby obsahovaly přibližně stejný počet položek. Vykreslení `occurrences` na vyrovnané ose proto vytvoří přibližně rovnou čáru, ze které se rozložení hodnot nedá poznat. Pro každý bod vyrovnané osy můžeme místo toho určit hustotu hodnot na původní ose. Ve statistice tuto veličinu popisuje Parzenova **kvantilová funkce hustoty** (density-quantile function) `f(F⁻¹(u))`. Hodnoty `relativeFrequency` vycházejí z hustoty odečtené v bodech vyrovnané osy.

Hustotu počítáme běžným neparametrickým postupem, *jádrovým odhadem hustoty* (kernel density estimation):

```
f̂(x) = 1 / (n · h) · Σ K( (x − xᵢ) / h )
```

Každé pozorování přispívá malým vrcholem s poloviční šířkou `h` a středem v místě pozorování. Příspěvky se sčítají.
Jádro `K` je trojúhelníkové a má tvar `K(u) = max(0, 1 − |u|)`. Má *kompaktní nosič*, takže každé pozorování
ovlivňuje jen hodnoty do vzdálenosti `h`. Celou křivku tak lze vypočítat v jediném lineárním průchodu daty.

Rozhodujícím parametrem je šířka pásma `h`. Určuje ji **Silvermanovo empirické pravidlo**:

```
h ≈ 0.9 · min(σ, IQR / 1.34) · n^(−1/5)
```

Výběr menší hodnoty pomocí `min` zvyšuje odolnost odhadu vůči odlehlým hodnotám. Jediná odlehlá hodnota může výrazně změnit `σ`, kdežto interkvartilové rozpětí obvykle neovlivní. Výběr minima tak brání zploštění křivky. Konstanta `1.34` převádí interkvartilové rozpětí na měřítko směrodatné odchylky, protože pro normální rozdělení platí `IQR ≈ 1.34 σ`. Pravidlo vyjadřuje šířku jádra ve směrodatných odchylkách, zatímco `h` v našem výpočtu označuje *poloviční šířku*. Trojúhelníkové jádro s poloviční šířkou `h` má rozptyl `h² / 6`, takže platí `h = √6 · σ`.

Histogram se při změnách filtru překresluje, takže odhad musí být **spojitou** funkcí dat. Kdyby se graf výrazně změnil po přidání nebo přecenění jediného produktu, působilo by to jako chyba bez ohledu na statistickou správnost. Proto jsme učebnicové pravidlo upravili na třech místech.

- *Počítáme **různé hodnoty**.* Silvermanův člen `n^(−1/5)` vychází z odhadu neznámého rozdělení ze vzorku. S více pozorováními si odhad může dovolit méně vyhlazovat. My známe celý katalog a vyhlazujeme rozložení dostupných dat. Přidání kopie každého produktu tvar rozložení nezmění a křivka by tedy měla zůstat stejná. Kdybychom počítali záznamy, křivka by se po zdvojnásobení katalogu zostřila asi o 13 %.
- *Před odhadem rozptýlení omezujeme váhu velmi častých hodnot.* Pokud více než polovina celkové váhy připadá na jedinou hodnotu, může tato hodnota pokrýt celé interkvartilové rozpětí. `IQR` se pak blíží nule a s ním i šířka pásma. Váhu plynule omezujeme vzorcem `min(w, (N − w) / 2)`. Podmínka `if (w > N / 2)` by způsobila skok právě v oblasti, kde reálná data často leží. Třeba v katalogu s 50,1 % produktů na jedné hodnotě by mohl celý graf změnit jediný produkt, kvůli němuž podíl překročí hranici 50 %. Omezení váhy mění jen odhad rozptýlení. Obsah bucketů zůstává stejný.
- *Kvartily počítáme průměrováním v okolí příslušné kvantilové úrovně.* Kvantil odečtený v jediném bodě se s vahami mění skokově. Jakmile jedno pozorování překročí hranici kvantilové úrovně, může se hodnota posunout přes celou mezeru. Průměrování funkce v úzkém pásmu kolem kvartilu (*L-odhadce* `Q̄(p) = 1/(2r) · ∫ Q(u) du`) zajistí spojitost. Spojitá by byla i lineární interpolace mezi sousedními pořadovými statistikami. U katalogu s jednou velmi drahou položkou by ale mohla vrátit hodnotu uvnitř mezery, kde se nenachází žádný produkt.

Výšky sloupců normalizujeme vůči nejvyššímu bodu křivky hustoty. Kdybychom je normalizovali podle vrácených bucketů, závisely by na `bucketCount`. Při požadavku na více sloupců by se změnila výška i těch stávajících, přestože katalog zůstal stejný. Díky měřítku odvozenému z křivky závisí tvar jen na datech. Ze stejného důvodu nemůžete hodnoty ze dvou různých histogramů přímo srovnávat.

Původní myšlenku popisuje článek [Histogram equalization in image processing](https://www.howdoi.me/blog/slider-scale.html). Kvantilovou funkci hustoty uvádí Parzen (1979) v práci *Nonparametric statistical data modeling* a pravidlo pro šířku pásma Silverman (1986) v knize *Density Estimation for Statistics and Data Analysis*.

</Note>

## Vynechávání filtrů při výpočtu histogramu

Každý histogram ukazuje, které hodnoty by byly dostupné, kdybyste jezdce posunuli až na krajní pozice. Kdyby se při každém posunu jezdce dovnitř zúžil i rozsah histogramu `[min, max]`, měli byste při dalším posunu méně prostoru. K širšímu výběru byste se pak dostali jen resetováním posuvníku. Při výpočtu rozsahu `[min, max]` proto evitaDB **vynechá omezení z příslušného posuvníku**, ale zohlední volby z ostatních ovládacích prvků filtru, například z tlačítek faset nebo cenového posuvníku.

### Které filtry evitaDB vynechává

Při výpočtu se vynechává jedna ze tří skupin omezení uvnitř [`userFilter`](../filtering/behavioral.md#uživatelský-filtr):

1. **Posuvníky rozsahu atributů** — [`attributeBetween`](../filtering/comparable.md#hodnota-atributu-v-rozsahu) a
   [`histogramHaving`](../filtering/references.md#histogram-having). Tato omezení přísluší histogramům běžných atributů
   entity i histogramům referencí.
2. **Výběr faset** – [`facetHaving`](../filtering/references.md#facet-having). Tato omezení přísluší souhrnu faset
   a výpočtu dopadu jejich výběru.
3. **Cenový rozsah** – [`priceBetween`](../filtering/price.md#cena-v-rozmezí). Toto omezení přísluší cenovému histogramu.

Při výpočtu doplňkového výsledku (histogram atributu, dopad výběru fasety nebo cenový histogram) evitaDB z filtru
vynechá **pouze skupinu omezení příslušnou k tomuto výpočtu**. Všechna ostatní omezení se do výpočtu promítnou.
Na hlavní stránku výsledných entit se dál uplatňují všechny filtry.

### Praktický příklad

Představte si, že uživatel prochází kolekci `Product` a nastaví tři nezávislá omezení:

```evitaql
userFilter(
    facetHaving("brand", entityHaving(attributeEquals("code", "amazon"))),
    attributeBetween("height", 50, 120),
    priceBetween(100, 500)
)
```

Dotaz zároveň požaduje `attributeHistogram(20, "height", "width")`, `priceHistogram(20)` a souhrn faset s `IMPACT`.
evitaDB připraví vstupní data pro všechny čtyři výpočty v jediném průchodu:

| Doplňkový výsledek | Vynechaná omezení | Použitá omezení |
|------------------|-------------------------|---------------------------------|
| **histogram výšky** | všechna omezení rozsahu atributů, tedy `attributeBetween("height", …)` a všechna další `attributeBetween` nebo `histogramHaving` v témže `userFilter` | `facetHaving("brand", …)`, `priceBetween(100, 500)` |
| **histogram šířky** | totéž, protože pro každý histogram atributu v dotazu se vynechávají všechna omezení rozsahu atributů | `facetHaving("brand", …)`, `priceBetween(100, 500)` |
| **dopad výběru fasety** pro jiné značky | všechna omezení `facetHaving` | `attributeBetween("height", …)`, `priceBetween(100, 500)` |
| **cenový histogram** | `priceBetween(100, 500)` | `facetHaving("brand", …)`, `attributeBetween("height", …)` |

Přidání druhého posuvníku pro rozsah atributu nezúží dráhu prvního. Pokud dotaz obsahuje
`attributeBetween("height", 50, 120)` i `attributeBetween("width", 10, 40)`, evitaDB při výpočtu každého
histogramu atributu vynechá *obě* omezení. Posunutí jednoho jezdce tedy nezmění rozsah `[min, max]` druhého posuvníku.

### Doporučená omezení pro ovládací prvky filtru

Do `userFilter` vložte omezení podle toho, jakou hodnotu ovládací prvek vybírá. Při výpočtu příslušného
histogramu nebo souhrnu evitaDB omezení vynechá:

| Co ovládací prvek vybírá | Doporučené omezení v `userFilter` |
|-------------------|--------------------------------|
| běžný atribut entity (`Product.width`, `Product.height`, …) | [`attributeBetween`](../filtering/comparable.md#hodnota-atributu-v-rozsahu) |
| rozsah hodnot z histogramu reference (např. `parameterValues.height` u `Product`) | [`histogramHaving`](../filtering/references.md#histogram-having), které umí rozlišit i více histogramů téže reference |
| prodejní cena | [`priceBetween`](../filtering/price.md#cena-v-rozmezí) |
| fasetu | [`facetHaving`](../filtering/references.md#facet-having) |

Běžné omezení [`referenceHaving`](../filtering/references.md#reference-having) uvnitř `userFilter` použít nelze.
Nezastupuje posuvník a při výpočtu histogramu by se nevynechalo. Pro posuvníky nad referencemi použijte
[`histogramHaving`](../filtering/references.md#histogram-having).