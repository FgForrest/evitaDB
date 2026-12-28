---
title: Souhrn referencí
date: '11.5.2026'
perex: 'Souhrny referencí — historicky nazývané *filtrování podle faset* — jsou základní datovou strukturou, která pohání uživatelská rozhraní pro parametrizované filtrování. Dotaz požaduje, aby evitaDB spolu s nalezenými entitami vrátila také strom všech souvisejících referencí (značka, parametr, skupina, …) s počty výskytů, volitelnými predikcemi dopadu a volitelnými číselnými histogramy. Přepínání těchto referencí v uživatelském rozhraní umožňuje uživatelům v reálném čase a s ohledem na počty výskytů upřesňovat výslednou množinu. Výhody jsou dvojí: zlepšuje uživatelský zážitek díky mnohem cílenějšímu vyhledávání a měřitelně zvyšuje konverzi na e-commerce webech tím, že pomáhá zákazníkům rychleji najít produkty odpovídající jejich kritériím.'
author: Ing. Jan Novotný
proofreading: done
preferredLang: evitaql
translated: 'true'
commit: '1f23bdccf66b7d6ddcf0d3ad274be774035312a4'
---
![Příklad filtrování podle faset](../../../en/query/requirements/assets/facet-filtering.png "Příklad filtrování podle faset")

Při vyhledávání podle referencí (faset) je důležité, aby se uživatelé vyhnuli kombinacím, které nevrátí žádné výsledky. Uživatelské rozhraní může postupně omezovat možnosti, které vzhledem k dosavadnímu výběru nedávají smysl, a hned ukazovat, o kolik výsledků přibude nebo ubude po výběru další možnosti.

Reference se obvykle zobrazují ve skupinách jako zaškrtávací políčka, přepínače, rozbalovací nabídky nebo posuvníky. V jedné skupině další možnost obvykle rozšíří výběr (logická disjunkce), mezi skupinami se možnosti obvykle kombinují logickou konjunkcí. Některé možnosti lze také negovat a vyloučit tak entity, které jim odpovídají.

Pokud je možností hodně, hodí se vyhledávací pole nebo intervalový posuvník, často s histogramem rozložení hodnot. Uživatel tak může zadat přesnou hodnotu nebo číselný rozsah. Všechny tyto varianty evitaDB podporuje pomocí omezení popsaných v této kapitole.

## Vizualizace v evitaLab

Jak se souhrn referencí počítá, si můžete vyzkoušet na záložce s vizualizací v [evitaLab](https://demo.evitadb.io):

![Vizualizace souhrnu referencí v konzoli evitaLab](../../../en/query/requirements/assets/facet-visualization.png "Vizualizace souhrnu referencí v konzoli evitaLab")

Vizualizace odráží strukturu samotného souhrnu:

| Ikona                                                                                         | Význam                                                                                                                                                                                                                 |
|-----------------------------------------------------------------------------------------------|------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| ![Reference](../../../en/query/requirements/assets/link-variant-custom.png)                                                  | Na nejvyšší úrovni vidíte reference, označené ikonou řetězu.                                                                                                                                                          |
| ![Skupina referencí](../../../en/query/requirements/assets/format-list-group-custom.png)                                       | Pod nimi jsou skupiny nalezené uvnitř těchto referencí, označené ikonou skupiny, a pod skupinami jsou jednotlivé referenční možnosti.                                           |
| ![Počet výsledků odpovídajících dané možnosti](../../../en/query/requirements/assets/counter-custom.png)                                     | Počet vrácených entit, které odpovídají této referenční možnosti, když uživatel nemá vybránu žádnou jinou možnost (tj. [`userFilter`](../filtering/behavioral.md#uživatelský-filtr) je prázdný). |
| ![Aktuální počet výsledků / změna po výběru možnosti](../../../en/query/requirements/assets/set-right-custom.png)          | Aktuální počet entit odpovídajících filtračním omezením; lomítko odděluje tento počet od rozdílu v počtu výsledků, pokud by byla tato možnost přidána do uživatelského filtru.   |
| ![Celkový počet výsledků po výběru možnosti](../../../en/query/requirements/assets/set-all-custom.png)               | Celkový počet entit, které by výsledek obsahoval, pokud by byla tato možnost vybrána (tj. velikost datové sady, která této možnosti odpovídá).                                  |

### Výchozí pravidla výpočtu referencí

1. Souhrn referencí počítá evitaDB pouze z entit, které by aktuální dotaz vrátil bez části [`userFilter`](../filtering/behavioral.md#uživatelský-filtr).
2. Výpočet respektuje každé filtrační omezení umístěné mimo kontejner [`userFilter`](../filtering/behavioral.md#uživatelský-filtr).
3. Výchozí vztah mezi možnostmi v jedné skupině je logická disjunkce (logické NEBO), pokud není změněn.
4. Výchozí vztah mezi možnostmi v různých skupinách jedné reference je logická konjunkce (logické A), pokud není změněn.
5. Možnosti různých referencí jsou vždy kombinovány logickou konjunkcí (logické A), protože [`userFilter`](../filtering/behavioral.md#uživatelský-filtr) kombinuje svá omezení stejným způsobem jako [`and`](../filtering/logical.md#and). Vztah mezi skupinami platí pouze mezi skupinami jedné reference.

<Note type="info">

Výchozí vztahy můžete změnit pomocí [`facetCalculationRules`](#pravidla-výpočtu-faset) v části require dotazu. Omezení `facet*` (`facetGroupsConjunction`, `facetGroupsDisjunction`, `facetGroupsNegation`, `facetGroupsExclusivity`, `facetCalculationRules`) si kvůli zpětné kompatibilitě ponechávají původní názvy a platí pro reference. Pokud v omezení `facetGroups*` uvedete referenci, kterou dotazovaný typ entity nemá, dotaz selže.

</Note>

<Note type="question">

<NoteTitle toggles="true">

##### Mohu kombinovat možnosti různých referencí logickým NEBO?
</NoteTitle>

Zatím ne. Ani [`facetCalculationRules`](#pravidla-výpočtu-faset), ani omezení `facetGroups*` nemění vztah mezi referencemi: výběr značky a hodnoty parametru vždy vrací pouze entity, které mají obojí, i když je každá skupina obou referencí nastavena na logickou disjunkci (logické NEBO).

Návrh, jak možnosti skupiny kombinovat s výběrem ze všech ostatních referencí logickým NEBO, najdete v [issue #1698](https://github.com/FgForrest/evitaDB/issues/1698). Pokud takový filtr potřebujete, přidejte reakci 👍 a popište, jak ho chcete použít. Pomůže nám to určit jeho prioritu.

</Note>

## Souhrn referencí

<LS to="e,j,c">

```evitaql-syntax
referenceSummary(
    argument:enum(COUNTS|IMPACT)?,
    filterConstraint:filterBy,
    filterConstraint:filterGroupBy,
    orderConstraint:orderBy,
    orderConstraint:orderGroupBy,
    requireConstraint:entityFetch,
    requireConstraint:entityGroupFetch,
    requireConstraint:histogramStatistics*
)
```

<dl>
    <dt>argument:enum(COUNTS|IMPACT)?</dt>
    <dd>
        <p>**Výchozí:** `COUNTS`</p>
        <p>volitelný argument typu <LS to="j,e,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/FacetStatisticsDepth.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/FacetStatisticsDepth.cs</SourceClass></LS>
            určující rozsah statistik pro jednotlivé možnosti:</p>
        <p>
        - **COUNTS** *(výchozí)*: u každé možnosti uvádí počet entit, které jí odpovídají
            bez části [`userFilter`](../filtering/behavioral.md#uživatelský-filtr).
            V [negované](#negace-skupin-faset) skupině počítá entity, které tuto možnost nemají.
        - **IMPACT**: každá nevybraná možnost navíc obsahuje predikci dopadu (`matchCount`,
            `difference`, `hasSense`), která ukazuje, co by se stalo, kdyby ji uživatel vybral. Výpočet se řídí
            [konjunkcí](#konjunkce-skupin-faset), [disjunkcí](#disjunkce-skupin-faset),
            [negací](#negace-skupin-faset) a [pravidly výpočtu](#pravidla-výpočtu-faset)
        </p>
    </dd>
    <dt>filterConstraint:filterBy</dt>
    <dd>
        volitelný filtr omezující, které **jednotlivé možnosti referencí** se objeví v souhrnu; může cílit pouze na
        vlastnosti sdílené **všemi** typy referencovaných entit — pro filtry specifické pro konkrétní reference použijte
        místo toho [`referenceSummaryOfReference`](#souhrn-pro-konkrétní-referenci)
    </dd>
    <dt>filterConstraint:filterGroupBy</dt>
    <dd>
        volitelný filtr omezující, které **skupiny referencí** se objeví v souhrnu; platí stejná omezení napříč referencemi jako výše
    </dd>
    <dt>orderConstraint:orderBy</dt>
    <dd>
        volitelné omezení řazení, které určuje pořadí možností referencí v každé skupině
    </dd>
    <dt>orderConstraint:orderGroupBy</dt>
    <dd>
        volitelné omezení řazení, které určuje pořadí skupin referencí
    </dd>
    <dt>requireConstraint:entityFetch</dt>
    <dd>
        nejvýše jeden požadavek `entityFetch`, který určuje, která pole **referencované entity představující možnost**
        se načtou. Chová se stejně jako [`entityFetch`](fetching.md#entity-fetch) jinde a podporuje vnořený
        `referenceContent` s dalším `entityFetch` / `entityGroupFetch` pro sledování grafu entit
    </dd>
    <dt>requireConstraint:entityGroupFetch</dt>
    <dd>
        maximálně jeden požadavek `entityGroupFetch`, který určuje, která pole **entity skupiny referencí** budou
        načtena
    </dd>
    <dt>requireConstraint:histogramStatistics*</dt>
    <dd>
        nula nebo více požadavků [`histogramStatistics`](#histogramové-statistiky), po jednom pro každý
        **pojmenovaný histogramový index** ve schématu reference (`bucketed` na referenci). Požadavek vytváří
        histogramy jednotlivých skupin pod primárními klíči entit skupin. Histogramy poskytují data pro posuvníky řízené
        omezením [`histogramHaving`](../filtering/references.md#histogram-having). Pokud reference nemá indexy
        `bucketed`, evitaDB požadavek při sestavení odmítne.
    </dd>
</dl>

</LS>
<LS to="r">

```evitaql-syntax
referenceSummary(
    argument:enum(COUNTS|IMPACT)?,
    requireConstraint:entityFetch,
    requireConstraint:histogramStatistics*
)
```

<dl>
    <dt>argument:enum(COUNTS|IMPACT)?</dt>
    <dd>
        <p>**Výchozí:** `COUNTS`</p>
        <p>hloubka statistik — pro úplnou sémantiku viz záložku *Java/EvitaQL/C#*</p>
    </dd>
    <dt>requireConstraint:entityFetch</dt>
    <dd>
        volitelné načtení referencované entity
    </dd>
    <dt>requireConstraint:histogramStatistics*</dt>
    <dd>
        nula nebo více požadavků [`histogramStatistics`](#histogramové-statistiky), po jednom pro každý pojmenovaný histogramový index ve schématu reference. Histogram každé skupiny se vrací pod primárním klíčem její entity.
    </dd>
</dl>

</LS>

<LS to="e,j,r,c">

Požadavek <LS to="j,e,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/ReferenceSummary.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/ReferenceSummary.cs</SourceClass></LS>
spouští výpočet <LS to="j,e,r">
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/extraResult/ReferenceSummary.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Models/ExtraResults/FacetSummary.cs</SourceClass></LS> extra výsledku.
Souhrn vzniká **vždy jako doplňkový výsledek hlavního dotazu na entity** a vychází ze stejného
filtru jako hlavní výsledek s výjimkou části [`userFilter`](../filtering/behavioral.md#uživatelský-filtr). Pokrývá
každou referenci označenou ve schématu jako `faceted`. Načítání, filtrování, řazení nebo histogramy
pro jednotlivé reference můžete nastavit pomocí
[`referenceSummaryOfReference`](#souhrn-pro-konkrétní-referenci). Pro uvedenou referenci požadavek **nahrazuje**
obecný `referenceSummary`, takže v něm musíte uvést všechna požadovaná nastavení. Výjimkou jsou histogramy
popsané níže. Obecné omezení dál platí pro ostatní reference s podporou faset.

</LS>

<LS to="g">

Souhrn referencí najdete v poli `referenceSummary` uvnitř `extraResults`. Na každou referenci s podporou
faset se dotazujete zvlášť, takže načítání, filtrování, řazení i histogramy nastavíte přímo na jejím poli.
V GraphQL k tomu samostatný `referenceSummaryOfReference` nepotřebujete.

</LS>

Pro demonstraci výpočtu si vyžádejme souhrn pro produkty v kategorii *e-čtečky*:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Výpočet souhrnu referencí pro produkty v kategorii *e-čtečky*](/documentation/user/en/query/requirements/examples/facet/reference-summary.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Souhrn referencí v kategorii *e-čtečky*

</NoteTitle>

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.ReferenceSummary">[Souhrn referencí v kategorii *e-čtečky*](/documentation/user/en/query/requirements/examples/facet/reference-summary.evitaql.string.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.referenceSummary">[Souhrn referencí v kategorii *e-čtečky*](/documentation/user/en/query/requirements/examples/facet/reference-summary.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="extraResults.referenceSummary">[Souhrn referencí v kategorii *e-čtečky*](/documentation/user/en/query/requirements/examples/facet/reference-summary.rest.json.md)</MDInclude>

</LS>

</Note>

### Struktura souhrnu referencí

Souhrn zahrnuje jen entity, na které odkazují výsledky aktuálního dotazu po vyloučení vlivu části
`userFilter`. Má tři úrovně:

- **[reference](#1-úroveň-reference)**: nejvyšší úroveň — názvy referencí označených jako `faceted` ve
  [schématu entity](../../use/schema.md)
- **[skupina referencí](#2-úroveň-skupina-referencí)**: druhá úroveň — skupiny specifikované ve vrácených
  [referencích entity](../../use/data-model.md#reference)
- **[možnost reference](#3-úroveň-možnost-reference)** je na třetí úrovni a představuje entitu, na kterou
  ukazuje [reference](../../use/data-model.md#reference) vrácené entity.

#### 1. úroveň: reference

Pro každou referenci označenou jako `faceted` existuje samostatný kontejner obsahující
[skupiny referencí druhé úrovně](#2-úroveň-skupina-referencí). Pokud možnosti této reference nejsou organizovány do
skupin (reference postrádá informace o skupině), souhrn obsahuje jednu skupinu pojmenovanou *nezařazené možnosti*.

#### 2. úroveň: skupina referencí

Skupina referencí uvádí všechny [možnosti referencí](#3-úroveň-možnost-reference) dostupné pro danou kombinaci
skupiny a reference. Pole `count` udává počet entit, které by dotaz vrátil bez části
[`userFilter`](../filtering/behavioral.md#uživatelský-filtr) a které odpovídají alespoň jedné možnosti
v této skupině dané reference.
<LS to="e,j,c,r">
Volitelně obsahuje tělo entity skupiny, pokud je zadán požadavek [`entityGroupFetch`](#načítání-entity-skupiny).
</LS>
<LS to="g">
Volitelně obsahuje tělo entity skupiny, pokud je zadáno pole `groupEntity`.
</LS>

Možnosti bez přiřazené skupiny mohou tvořit zvláštní skupinu.
<LS to="e,j,c">
Tato skupina je v souhrnu jako vlastnost `nonGroupedStatistics`.
</LS>
<LS to="g,r">
Tato skupina je vrácena jako jedna skupina uvnitř reference.
</LS>

Skupina patří referenci. Pokud různé entity odkazují na stejnou možnost v různých skupinách nebo i bez skupiny, souhrn ji uvádí ve všech těchto skupinách. Každý záznam počítá entity, které na možnost odkazují v dané skupině. V negované skupině naopak počítá entity, které na ni v této skupině neodkazují. Počty u stejné možnosti se tak mohou lišit a záznamy s nulovým počtem se vynechávají. Výběr možnosti platí pro všechny její skupiny (viz
[skupiny faset patří referencím](../filtering/references.md#skupiny-faset-patří-referencím)), a proto všechny záznamy předpovídají dopad stejného výběru.

#### 3. úroveň: možnost reference

Možnost reference obsahuje statistiky pro danou možnost:

<dl>
  <dt>count</dt>
  <dd>
    Počet entit v aktuálním výsledku dotazu, bez vlivu části
    [`userFilter`](../filtering/behavioral.md#uživatelský-filtr), které mají tuto možnost (tj. referencují entitu
    s tímto primárním klíčem).

    Ve skupině, kterou dotaz neguje — pomocí [`facetGroupsNegation`](#negace-skupin-faset) na jakékoliv úrovni, nebo pokud je
    NEGATION nastavena jako výchozí v [`facetCalculationRules`](#pravidla-výpočtu-faset) — je počet roven počtu
    těch entit, které tuto možnost **nemají**.
  </dd>
  <dt>requested</dt>
  <dd>
    `TRUE`, pokud se tato možnost vyskytuje v kontejneru [`userFilter`](../filtering/behavioral.md#uživatelský-filtr) tohoto
    dotazu, jinak `FALSE`. Podle této hodnoty může uživatelské rozhraní zaškrtnout příslušné políčko.
  </dd>
</dl>

<LS to="e,j,c,r">
Pomocí [`entityFetch`](#načítání-entity) si můžete vyžádat také tělo referencované entity.
Pokud si v souhrnu vyžádáte statistiky `IMPACT`, u každé možnosti najdete také analýzu dopadu
s následujícími údaji:
</LS>
<LS to="g">
Výběrem pole `facetEntity` si můžete vyžádat také tělo referencované entity.
Pokud si vyžádáte objekt `impact`, u každé možnosti dostanete také analýzu dopadu
s následujícími údaji:
</LS>

<dl>
  <dt>matchCount</dt>
  <dd>
    Počet entit, které by dotaz vrátil, kdybyste vybrali tuto možnost (referenci na entitu s tímto primárním
    klíčem). Pro výpočet hypotetického dopadu se možnost přidá do kopie aktuálního dotazu včetně jeho části
    [`userFilter`](../filtering/behavioral.md#uživatelský-filtr).
    Původní dotaz se tím nemění.
  </dd>
  <dt>difference</dt>
  <dd>
    Rozdíl mezi `matchCount` (hypotetický výsledek) a aktuálním počtem vrácených entit — velikost dopadu. Může být
    kladný (možnost by výsledek rozšířila), záporný (možnost by ho omezila),
    nebo `0` (žádná změna).
  </dd>
  <dt>hasSense</dt>
  <dd>
    Pokud by výběr možnosti vedl k prázdnému výsledku, má `hasSense` hodnotu `false`. Pokud alespoň jedna entita
    zůstane a počet výsledků se změní, má `hasSense` hodnotu `true`. Když se počet výsledků nezmění, evitaDB
    ponechá v každé skupině, do které daná možnost patří, vybranou pouze tuto možnost. Ostatní filtry zachová.
    Pokud takto upravenému dotazu vyhovuje alespoň jedna entita, má `hasSense` hodnotu `true`, jinak `false`.
  </dd>
</dl>

Představte si, že jste vybrali značku *Apple* a materiál *Titanium*. Zobrazí se některé produkty značky
Apple. Žádný produkt značky Fitbit ale nemá požadovaný materiál. Když jako další značku přidáte *Fitbit*,
ve výsledcích zůstanou produkty Apple, takže `matchCount` je kladný a `difference` je nula. Pokud jako jedinou značku
ponecháte *Fitbit* a materiál *Titanium* zůstane vybraný, dotazu nevyhoví žádný produkt. Proto pro značku
*Fitbit* vrátí evitaDB `hasSense: false`.

### Načítání referencovaných entit a entit skupin

<LS to="e,j,c,r">

Samotný souhrn bez dat referencovaných entit a entit skupin má omezené využití. Jejich data načtete pomocí
[`entityFetch`](#načítání-entity) nebo [`entityGroupFetch`](#načítání-entity-skupiny). V následujícím příkladu
si navíc vyžádáme *kódy* možností a jejich skupin:

</LS>
<LS to="g">

Samotný souhrn bez dat referencovaných entit a entit skupin má omezené využití. Jejich data načtete výběrem polí
[`facetEntity`](#načítání-entity) nebo [`groupEntity`](#načítání-entity-skupiny). V následujícím příkladu
si navíc vyžádáme *kódy* možností a jejich skupin:

</LS>

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Souhrn referencí s těly pro produkty v kategorii *e-čtečky*](/documentation/user/en/query/requirements/examples/facet/reference-summary-bodies.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Souhrn referencí v kategorii *e-čtečky* včetně těl referencovaných entit

</NoteTitle>

Nyní souhrn obsahuje nejen primární klíče, ale také čitelné kódy možností a jejich skupin:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.ReferenceSummary">[Souhrn referencí včetně těl referencovaných entit](/documentation/user/en/query/requirements/examples/facet/reference-summary-bodies.evitaql.string.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.referenceSummary">[Souhrn referencí včetně těl referencovaných entit](/documentation/user/en/query/requirements/examples/facet/reference-summary-bodies.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="extraResults.referenceSummary">[Souhrn referencí včetně těl referencovaných entit](/documentation/user/en/query/requirements/examples/facet/reference-summary-bodies.rest.json.md)</MDInclude>

</LS>

</Note>

Pokud do dotazu přidáte požadovaný jazyk a vyžádáte si lokalizovaná jména místo kódů, získáte
výsledek, který je velmi blízký tomu, co by uživatel viděl v UI:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Souhrn referencí s lokalizovanými názvy pro produkty v kategorii *e-čtečky*](/documentation/user/en/query/requirements/examples/facet/reference-summary-localized-bodies.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Souhrn referencí s lokalizovanými názvy

</NoteTitle>

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.ReferenceSummary">[Souhrn referencí s lokalizovanými názvy](/documentation/user/en/query/requirements/examples/facet/reference-summary-localized-bodies.evitaql.string.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.referenceSummary">[Souhrn referencí s lokalizovanými názvy](/documentation/user/en/query/requirements/examples/facet/reference-summary-localized-bodies.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="extraResults.referenceSummary">[Souhrn referencí s lokalizovanými názvy](/documentation/user/en/query/requirements/examples/facet/reference-summary-localized-bodies.rest.json.md)</MDInclude>

</LS>

</Note>

### Filtrování souhrnu referencí

Souhrn může být rozsáhlý a jeho výpočet náročný. Pokud ho nechcete zobrazovat celý, zúžíte jej pomocí omezení
[`filterBy`](../basics.md#filtrování) a `filterGroupBy`. V porovnání s `filterBy` pracuje druhé omezení s celými skupinami referencí.

<LS to="g">

`filterGroupBy` můžete zadat na každém poli reference, které vrací skupiny. Omezení `filterBy` patří
na pole `facetStatistics` uvnitř skupiny, protože toto pole vrací jednotlivé možnosti.

</LS>

<Note type="warning">

<LS to="e,j,c">

Pokud vložíte filtrování do obecného požadavku `referenceSummary`, mohou omezení cílit pouze na filtrovatelné
vlastnosti **sdílené všemi** typy referencovaných entit. Pokud to není možné, rozdělte obecný `referenceSummary`
na jeden nebo více požadavků [`referenceSummaryOfReference`](#souhrn-pro-konkrétní-referenci), každý s vlastními
filtry specifickými pro referenci.

</LS>

<LS to="r">

Možnosti a skupiny můžete filtrovat pouze přes `referenceXxxSummary` (pole pro jednotlivé reference v REST), protože kontejner filtru je specifický pro konkrétní kolekci entit — a ta není předem známa pro obecný
`referenceSummary`.

</LS>

<MDInclude>[Chování filtrování na referencovaných entitách](/documentation/user/en/query/requirements/assets/referenced-filter-note.md)</MDInclude>

</Note>

Přirozený příklad filtrování *obecného* souhrnu referencí se hledá těžko i na našich ukázkových datech,
proto použijeme umělý příklad. Zobrazíme jen možnosti, jejichž atribut *code* obsahuje podřetězec
*ar*, a pouze ve skupinách, jejichž *code* začíná písmenem *o*:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Filtrování možností souhrnu referencí](/documentation/user/en/query/requirements/examples/facet/reference-summary-filtering.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek filtrování souhrnu referencí

</NoteTitle>

Hledání neomezujeme na konkrétní hierarchii — samotný filtr je dostatečně selektivní:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.ReferenceSummary">[Výsledek filtrování souhrnu referencí](/documentation/user/en/query/requirements/examples/facet/reference-summary-filtering.evitaql.string.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.referenceSummary">[Výsledek filtrování souhrnu referencí](/documentation/user/en/query/requirements/examples/facet/reference-summary-filtering.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="extraResults.referenceSummary">[Výsledek filtrování souhrnu referencí](/documentation/user/en/query/requirements/examples/facet/reference-summary-filtering.rest.json.md)</MDInclude>

</LS>

</Note>

### Řazení souhrnu referencí

V souhrnu se obvykle řadí na první místo nejrelevantnější možnosti i skupiny. Možnosti můžete seřadit omezením
[`orderBy`](../basics.md#řazení) a skupiny omezením `orderGroupBy`, které má stejný zápis.

<LS to="g">

`orderGroupBy` můžete zadat na každém poli reference, které vrací skupiny. Omezení `orderBy` patří
na pole `facetStatistics` uvnitř skupiny, protože toto pole vrací jednotlivé možnosti.

</LS>

<Note type="warning">

<LS to="e,j,c">

Při řazení uvnitř obecného `referenceSummary` mohou omezení cílit pouze na řaditelné vlastnosti **sdílené
všemi** typy referencovaných entit. Pokud to není možné, rozdělte obecný `referenceSummary` na jeden nebo více
požadavků [`referenceSummaryOfReference`](#souhrn-pro-konkrétní-referenci) s řazením specifickým pro referenci.

</LS>

<LS to="r">

Možnosti a skupiny můžete řadit pouze přes `referenceXxxSummary` (pole pro jednotlivé reference v REST), protože kontejner řazení je specifický pro konkrétní kolekci entit — a ta není předem známa pro obecný
`referenceSummary`.

</LS>

<MDInclude>[Chování řazení na referencovaných entitách](/documentation/user/en/query/requirements/assets/referenced-order-note.md)</MDInclude>

</Note>

Seřaďme skupiny referencí i možnosti abecedně podle jejich anglických názvů:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Řazení možností souhrnu referencí](/documentation/user/en/query/requirements/examples/facet/reference-summary-ordering.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek řazení souhrnu referencí

</NoteTitle>

Souhrn je nyní seřazen tam, kde to dává smysl:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.ReferenceSummary">[Výsledek řazení souhrnu referencí](/documentation/user/en/query/requirements/examples/facet/reference-summary-ordering.evitaql.string.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.referenceSummary">[Výsledek řazení souhrnu referencí](/documentation/user/en/query/requirements/examples/facet/reference-summary-ordering.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="extraResults.referenceSummary">[Výsledek řazení souhrnu referencí](/documentation/user/en/query/requirements/examples/facet/reference-summary-ordering.rest.json.md)</MDInclude>

</LS>

</Note>

### Histogramové statistiky

```evitaql-syntax
histogramStatistics(
    argument:int!,
    argument:enum(STANDARD|OPTIMIZED|EQUALIZED|EQUALIZED_OPTIMIZED)?,
    requireConstraint:entityFetch?,
    argument:string!+
)
```

<dl>
    <dt>argument:int!</dt>
    <dd>
        povinný parametr `requestedBucketCount` udává požadovaný počet sloupců histogramu. Zvolte hodnotu podle
        šířky histogramu v uživatelském rozhraní v pixelech. Obvyklé hodnoty jsou **10–50**. Skutečný počet sloupců může být podle nastavení a dat nižší.
    </dd>
    <dt>argument:enum(STANDARD|OPTIMIZED|EQUALIZED|EQUALIZED_OPTIMIZED)?</dt>
    <dd>
        <p>**Výchozí:** `STANDARD`</p>

        <p>volitelný <LS to="j,e,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/HistogramBehavior.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/HistogramBehavior.cs</SourceClass></LS>
        určující hranice sloupců histogramu a to, zda se zachovají i prázdné sloupce:</p>

        <p>
        - **STANDARD** rozdělí hodnoty do nejvýše `requestedBucketCount` stejně širokých sloupců včetně prázdných.
          Jediná hodnota vytvoří jeden sloupec. Počet sloupců může snížit i rozsah úzký vzhledem k přesnosti indexu.
        - **OPTIMIZED**: stejné jako `STANDARD`, ale pro kompaktnější zobrazení vynechá prázdné sloupce (skutečný počet ≤
            požadovaný)
        - **EQUALIZED**: hranice na skutečných hodnotách dat nastaví tak, aby měl každý sloupec **přibližně stejný počet výskytů**. Žádný sloupec není prázdný a sloupců může být méně, než jste požadovali. `relativeFrequency` vyjadřuje vyhlazenou hustotu hodnot. Podrobnosti najdete v části [vyrovnané histogramy v praxi](histogram.md#vyrovnané-histogramy-v-praxi).
        - **EQUALIZED_OPTIMIZED**: *zastaralé od verze 2026.2, použijte `EQUALIZED`*. Chová se stejně jako `EQUALIZED`, protože vyrovnaný histogram prázdné sloupce nemá.
        </p>
    </dd>
    <dt>requireConstraint:entityFetch?</dt>
    <dd>
        volitelný požadavek určuje, jaká data se načtou pro dvě **hraniční entity** histogramu, tedy možnosti
        odpovídající minimu a maximu. Bez něj obsahují jen identitu a standardní metadata. Pokud lze načíst entitu pro obě hranice, dotaz vrátí obě. Jinak nevrátí žádnou.
        Přednost má referencovaná entita s hraniční hodnotou, na kterou odkazuje některá z entit započítaných
        do histogramu. Pokud taková entita chybí nebo ji nelze načíst, vybírá se ze všech kandidátů s danou hodnotou.
        Kandidáti se řadí podle pořadí rozsahů v `scope(...)`, s entitami mimo prohledávané rozsahy na konci.
        Dál rozhoduje řazení faset v souhrnu, případně nejnižší primární klíč, pokud souhrn řazení neurčuje.
        V EvitaQL umístěte [`entityFetch`](fetching.md#entity-fetch) před nebo za názvy indexů.
        Pokud požadavek na načtení stojí před názvy, volbu chování můžete uvést před ním i za ním.
    </dd>
    <dt>argument:string!+</dt>
    <dd>
        jeden nebo více **názvů histogramových indexů** z klauzule `bucketed` ve schématu reference. Každému názvu
        odpovídá samostatná položka ve výsledku, kde název slouží jako klíč. Požadavek bez názvu indexu evitaDB při sestavení odmítne.
    </dd>
</dl>

Požadavek <LS to="j,e,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/ReferenceHistogramStatistics.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/ReferenceHistogramStatistics.cs</SourceClass></LS>
může být pouze potomkem [`referenceSummary`](#souhrn-referencí) nebo
[`referenceSummaryOfReference`](#souhrn-pro-konkrétní-referenci) a pouze na referencích, které deklarují alespoň jeden
`bucketed` index. Každý histogram je vypočítán **pro skupinu** cílené reference: pokud je reference
`parameterValues` a bucketed index je `intervalParameterValues`, získáte jeden histogram na skupinu parametrů
(*výška*, *hmotnost*, *tloušťka*, …) uvnitř odpovídající skupiny reference v souhrnu.

Souhrn bez omezení rozsahu počítá pro každou skupinu jeden histogram z referencí entit ve všech prohledávaných rozsazích.
Pokud souhrn vložíte do [`inScope`](behavioral.md#požadavky-v-určitém-rozsahu), použijí se reference odpovídajících entit
jen ze zadaného rozsahu. Platí [pravidla pro výběr dat do histogramu](../filtering/behavioral.md#jak-userfilter-ovlivňuje-predikce).
Pro každý pojmenovaný histogram reference můžete v jednom dotazu použít jedinou množinu rozsahů. Pokud pro stejný
histogram zadáte různé množiny rozsahů, evitaDB dotaz odmítne. Histogram spočítá pouze pro reference, které ho definují
ve všech pokrytých rozsazích. U souhrnu konkrétní reference jinak dotaz odmítne. Obecný souhrn takovou referenci
přeskočí a dotaz odmítne, pokud histogramu daného názvu nevyhoví žádná reference. Histogram jen z jednoho rozsahu vyžádejte pomocí `inScope`.

Číselné hodnoty pro histogram určuje `valueExpression` v histogramovém indexu ve schématu reference. Typicky jde o číselný atribut reference nebo referencované entity, například `basicUnitValue`.
Výstupní histogram obsahuje:

- interval `[min, max]` hodnot v rozsazích pokrytých histogramem (krajní polohy posuvníku)
- seznam sloupců s `threshold` (dolní hranice včetně), `occurrences` a `relativeFrequency`
- příznak `requested` s hodnotou true, pokud dolní hranice sloupce leží v uzavřeném intervalu určeném příslušným
  omezením [`histogramHaving`](../filtering/references.md#histogram-having). Bez takového intervalu jsou vybrané všechny sloupce.

<Note type="info">

Pokud `valueExpression` vrací **číselný interval** (`ByteNumberRange`, `ShortNumberRange`,
`IntegerNumberRange`, `LongNumberRange`, `BigDecimalNumberRange`), histogram se počítá nad intervaly.
Každá instance reference přispěje do **každého sloupce, který její uzavřený interval `[from, to]` překrývá**.
`overallCount` i počet výskytů v jednotlivých sloupcích proto počítají *přiřazení*. Pokud interval jedné instance
překrývá N sloupců, přičte se jednička v každém z nich. Hodnoty `[min, max]` odpovídají krajním mezím
všech intervalů. Podrobnosti najdete v části
[Histogramy s typem rozsahu ve schématu](../../use/schema.md#histogramy-referencí).

Pokud histogram používá podmínku pro výběr oddílu `assignedWhen`, zahrne jen instance, které ji splní
a projdou také podmínkou `bucketedPartially` na úrovni reference. Dva histogramy nad stejnou referencí
tak mohou ukazovat rozložení téže veličiny v různých částech dat.

</Note>

Při výpočtu `[min, max]` se z `userFilter` **vynechají** všechna omezení hodnotového intervalu z dané skupiny,
tedy `histogramHaving` i příslušná omezení `attributeBetween`. Posunutí posuvníku tak nezmění jeho krajní polohy
a související posuvníky si ponechají své intervaly v rozsazích histogramu. Povinný filtr, ostatní omezení `userFilter`
a rozsahy pokryté histogramem interval dál zužují. Celý přehled popisuje
[pravidlo peel-by-family v behaviorálním filtrování](../filtering/behavioral.md#jak-userfilter-ovlivňuje-predikce).

V Javě a C# připojíte histogramy k souhrnu referencí pomocí továrních metod `withHistograms`
(`referenceSummaryWithHistograms` / `referenceSummaryOfReferenceWithHistograms`). Díky nim není volání nejednoznačné
kvůli přetížení s varargs `EntityFetchRequire...`. Do EvitaQL se dál zapisují běžná omezení `referenceSummary` / `referenceSummaryOfReference`:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Souhrn referencí e-čteček s histogramy hmotnosti, výšky a tloušťky](/documentation/user/en/query/requirements/examples/facet/reference-summary-histograms.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Histogramové statistiky pro e-čtečky

</NoteTitle>

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.ReferenceSummary">[Histogramové statistiky pro e-čtečky](/documentation/user/en/query/requirements/examples/facet/reference-summary-histograms.evitaql.string.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.referenceSummary">[Histogramové statistiky pro e-čtečky](/documentation/user/en/query/requirements/examples/facet/reference-summary-histograms.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="extraResults.referenceSummary">[Histogramové statistiky pro e-čtečky](/documentation/user/en/query/requirements/examples/facet/reference-summary-histograms.rest.json.md)</MDInclude>

</LS>

</Note>

## Souhrn pro konkrétní referenci

```evitaql-syntax
referenceSummaryOfReference(
    argument:string!,
    argument:enum(COUNTS|IMPACT)?,
    filterConstraint:filterBy,
    filterConstraint:filterGroupBy,
    orderConstraint:orderBy,
    orderConstraint:orderGroupBy,
    requireConstraint:entityFetch,
    requireConstraint:entityGroupFetch,
    requireConstraint:histogramStatistics*
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
      povinný název reference, jak je deklarován ve [schématu entity](../../use/schema.md#reference); reference musí být označena jako `faceted`
    </dd>
    <dt>argument:enum(COUNTS|IMPACT)?</dt>
    <dd>
        hloubka statistik, stejné chování jako v [`referenceSummary`](#souhrn-referencí); výchozí je `COUNTS`
    </dd>
    <dt>filterConstraint:filterBy</dt>
    <dd>
        filtr na **referencovanou entitu představující možnost**. Omezení platí pro jedinou referenci, takže můžete použít libovolnou filtrovatelnou vlastnost této entity.
    </dd>
    <dt>filterConstraint:filterGroupBy</dt>
    <dd>
        filtr na **entitu skupiny reference**; stejná volnost jako výše pro každou referenci zvlášť
    </dd>
    <dt>orderConstraint:orderBy</dt>
    <dd>
        řazení možností reference v rámci každé skupiny; lze použít jakoukoli řaditelnou vlastnost referenční entity
    </dd>
    <dt>orderConstraint:orderGroupBy</dt>
    <dd>
        řazení skupin referencí podle řaditelných vlastností skupinové entity
    </dd>
    <dt>requireConstraint:entityFetch / entityGroupFetch</dt>
    <dd>
        nejvýše jeden z každého, stejné chování jako v [`referenceSummary`](#souhrn-referencí)
    </dd>
    <dt>requireConstraint:histogramStatistics*</dt>
    <dd>
        nula nebo více [`histogramStatistics`](#histogramové-statistiky) — stejná pravidla jako pro `referenceSummary`, pouze v rozsahu této reference
    </dd>
</dl>

Požadavek <LS to="e,j,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/ReferenceSummaryOfReference.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/ReferenceSummaryOfReference.cs</SourceClass></LS>
můžete použít samostatně, pokud chcete souhrn pro jednu referenci. Spolu s obecným
[`referenceSummary`](#souhrn-referencí) **nahradí jeho nastavení pro zadanou referenci**.
S výjimkou histogramů se z obecného souhrnu žádné nastavení nepřebírá. Požadované volby proto uveďte znovu
přímo u dané reference. Obecné omezení dál platí pro všechny reference bez vlastního požadavku.
Můžete tak jedním zápisem nastavit společná pravidla a upravit je jen pro ty reference,
které to potřebují.

Výjimkou jsou histogramy. Požadavek [`histogramStatistics`](#histogramové-statistiky) z obecného souhrnu platí
i pro referenci s vlastním souhrnem, pokud daný histogram definuje. Jestliže má reference vlastní souhrn,
použije každý její histogram jeho řazení faset, filtr skupiny a nastavení načítání skupiny. Rozsahy a požadavek `entityFetch` pro hraniční entity si histogram bere z vlastního nastavení.

<Note type="info">

<NoteTitle toggles="true">

##### Co se stane s požadavkem, který u konkrétní reference nezopakuji?
</NoteTitle>

Pro danou referenci se požadavek nepoužije. Z obecného omezení se nepřebírá `entityFetch`,
`entityGroupFetch`, `filterBy` / `filterGroupBy` ani `orderBy` / `orderGroupBy`.
Pokud tedy `referenceSummaryOfReference` neobsahuje `entityFetch`, vrátí jen odkazy na entity, i když obecný
`referenceSummary` v témže dotazu požaduje atributy. Jedinou výjimkou je `histogramStatistics` z obecného
omezení, jak je popsáno výše.

</Note>

Pro produkty v kategorii *e-čtečky* spočítáme souhrn pouze pro reference `brand`
a `parameterValues`. Možnosti v `brand` seřadíme abecedně podle názvu. V `parameterValues` seřadíme
skupiny i možnosti podle atributu `order` a zobrazíme jen skupiny (`parameter`),
které mají příznak `isVisibleInFilter` nastavený na `TRUE`:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Referenční souhrn pro vybrané reference](/documentation/user/en/query/requirements/examples/facet/reference-summary-of-reference.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek souhrnu vybraných referencí

</NoteTitle>

Příklad využívá všechny hlavní možnosti souhrnu pro konkrétní referenci:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.ReferenceSummary">[Výsledek souhrnu vybraných referencí](/documentation/user/en/query/requirements/examples/facet/reference-summary-of-reference.evitaql.string.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.referenceSummary">[Výsledek souhrnu vybraných referencí](/documentation/user/en/query/requirements/examples/facet/reference-summary-of-reference.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="extraResults.referenceSummary">[Výsledek souhrnu vybraných referencí](/documentation/user/en/query/requirements/examples/facet/reference-summary-of-reference.rest.json.md)</MDInclude>

</LS>

</Note>

## Načítání entity skupiny

<LS to="e,j,c,r">

Omezení `entityGroupFetch` použité uvnitř [`referenceSummary`](#souhrn-referencí) nebo
[`referenceSummaryOfReference`](#souhrn-pro-konkrétní-referenci) je totožné s
[`entityFetch`](fetching.md#entity-fetch). Omezení `entityGroupFetch` ovšem používá schéma entity skupiny
uvedené ve [schématu reference](../../use/schema.md#reference) s podporou faset. Odlišný název rozlišuje
požadavek na referencovanou entitu a požadavek na entitu její skupiny.

</LS>
<LS to="g">

Pole `groupEntity` použité uvnitř objektu skupiny reference v [`referenceSummary`](#souhrn-referencí) má stejný význam jako [standardní načítání entity](fetching.md#entity-fetch). Jediný rozdíl je v tom, že `groupEntity`
používá schéma entity skupiny uvedené ve [schématu reference](../../use/schema.md#reference) s podporou faset.

</LS>

## Načítání entity

<LS to="e,j,c,r">

Omezení `entityFetch` použité uvnitř [`referenceSummary`](#souhrn-referencí) nebo
[`referenceSummaryOfReference`](#souhrn-pro-konkrétní-referenci) je totožné s
[`entityFetch`](fetching.md#entity-fetch). Jediný rozdíl je v tom, že `entityFetch` odkazuje na schéma entity
uvedené ve [schématu reference](../../use/schema.md#reference) s podporou faset.

</LS>

<LS to="g">

Pole `facetEntity` použité uvnitř objektu volby reference v [`referenceSummary`](#souhrn-referencí) má stejný význam jako [standardní načítání entity](fetching.md#entity-fetch). Jediný rozdíl je v tom, že `facetEntity`
používá schéma entity uvedené ve [schématu reference](../../use/schema.md#reference) s podporou faset.

</LS>

## Konjunkce skupin faset

```evitaql-syntax
facetGroupsConjunction(
    argument:string!,
    argument:enum(WITH_DIFFERENT_FACETS_IN_GROUP|WITH_DIFFERENT_GROUPS),
    filterConstraint:filterBy
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        Povinný argument určující název [reference](../../use/schema.md#reference), ke které se toto omezení vztahuje.
    </dd>
    <dt>argument:enum(WITH_DIFFERENT_FACETS_IN_GROUP|WITH_DIFFERENT_GROUPS)</dt>
    <dd>
        <p>**Výchozí: `WITH_DIFFERENT_FACETS_IN_GROUP`**</p>
        <p>Volitelný argument výčtového typu určuje, zda se vztah použije uvnitř jedné skupiny, nebo mezi skupinami téže reference.</p>
    </dd>
    <dt>filterConstraint:filterBy</dt>
    <dd>
        Volitelné filtrační omezení vybírá skupiny referencí, jejichž možnosti se mají spojit logickým A namísto výchozího logického NEBO.

        Bez filtru platí pravidlo pro všechny skupiny dané reference včetně možností bez skupiny.

        Filtr, který nelze vyhodnotit, způsobí selhání dotazu: filtr na referenci, která nemá typ skupiny,
        filtr na typ skupiny nespravovaný evitaDB, který cílí na cokoli jiného než primární klíče skupiny
        (omezení `entityPrimaryKey*`, také uvnitř `and`, `or` a `not`), nebo filtr na atribut skupiny, který není filtrovatelný.

        Skupiny se hledají v rozsazích dotazu. Omezení [`scope`](../filtering/constant.md#rozsah) na kořeni filtru je zužuje, stejně jako v [`groupHaving`](../filtering/references.md#group-having):
        `filterBy(scope(LIVE), attributeEquals("op", "AND"))` vybírá pouze živé skupiny a atribut musí být filtrovatelný pouze v živém rozsahu. Kontejner [`inScope`](../filtering/behavioral.md#v-rozsahu) omezuje pouze skupiny svého rozsahu a ostatní skupiny propouští, takže uvnitř tohoto filtru vybírá všechny skupiny ostatních rozsahů.
    </dd>
</dl>

<LS to="j,e,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/FacetGroupsConjunction.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/FacetGroupsConjunction.cs</SourceClass></LS>
mění výpočet souhrnu referencí pro skupiny vybrané omezením `filterBy`. Možnosti v těchto skupinách
na dané úrovni spojuje logickým A bez ohledu na [výchozí nastavení systému](#výchozí-pravidla-výpočtu-referencí)
nebo [vlastní výchozí nastavení](#pravidla-výpočtu-faset).

<Note type="warning">

<MDInclude>[Filtrování referencovaných entit při konjunkci skupin faset](/documentation/user/en/query/requirements/assets/referenced-filter-note.md)</MDInclude>

</Note>

Pro porovnání s výchozím chováním spustíme stejný dotaz s tímto požadavkem a bez něj. Použijeme referenci
`groups` a do dotazu zadáme několik možností, jako by je uživatel zaškrtl.
Když si vyžádáme `IMPACT` pro zbývající možnosti ve skupině, uvidíme rozdíl v odhadu počtu výsledků:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad konjunkce skupin faset](/documentation/user/en/query/requirements/examples/facet/facet-groups-conjunction.evitaql)

</SourceCodeTabs>

<Note type="info">

`facetGroupsConjunction` v tomto příkladu nenese `filterBy`, takže platí pro každou skupinu v souhrnu — nebo, v tomto konkrétním případě, pro možnosti v referenci `groups`, které nejsou součástí žádné skupiny.
Také nespecifikujeme úroveň, takže výchozí je `WITH_DIFFERENT_FACETS_IN_GROUP`.

</Note>

| Výchozí chování                                        | Změněné chování                                      |
|--------------------------------------------------------|------------------------------------------------------|
| ![Před](../../../en/query/requirements/assets/facet-conjunction-before.png "Před")    | ![Po](../../../en/query/requirements/assets/facet-conjunction-after.png "Po")       |

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek po změně vztahu mezi možnostmi

</NoteTitle>

Místo zvýšení počtu výsledků nyní analýza dopadu předpovídá snížení:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.ReferenceSummary">[Výsledek s obráceným chováním vztahu mezi možnostmi](/documentation/user/en/query/requirements/examples/facet/facet-groups-conjunction.evitaql.string.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.referenceSummary">[Výsledek s obráceným chováním vztahu mezi možnostmi](/documentation/user/en/query/requirements/examples/facet/facet-groups-conjunction.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="extraResults.referenceSummary">[Výsledek s obráceným chováním vztahu mezi možnostmi](/documentation/user/en/query/requirements/examples/facet/facet-groups-conjunction.rest.json.md)</MDInclude>

</LS>

</Note>

## Disjunkce skupin faset

```evitaql-syntax
facetGroupsDisjunction(
    argument:string!,
    argument:enum(WITH_DIFFERENT_FACETS_IN_GROUP|WITH_DIFFERENT_GROUPS),
    filterConstraint:filterBy
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        Povinný argument určující název [reference](../../use/schema.md#reference), ke které se toto omezení vztahuje.
    </dd>
    <dt>argument:enum(WITH_DIFFERENT_FACETS_IN_GROUP|WITH_DIFFERENT_GROUPS)</dt>
    <dd>
        <p>**Výchozí: `WITH_DIFFERENT_GROUPS`**</p>
        <p>Volitelný argument výčtového typu určuje, zda se vztah použije uvnitř jedné skupiny, nebo mezi skupinami téže reference.</p>
        <p>Toto je jediné ze čtyř omezení s výchozí hodnotou `WITH_DIFFERENT_GROUPS`. Ostatní mají výchozí hodnotu `WITH_DIFFERENT_FACETS_IN_GROUP`. Každé se standardně uplatňuje na úrovni, kde něco mění. Logické NEBO je
        [výchozí vztah](#výchozí-pravidla-výpočtu-referencí) *uvnitř* skupiny. Omezení tam tedy něco změní jen tehdy, pokud jste výchozí vztah předtím přepsali pomocí [`facetCalculationRules`](#pravidla-výpočtu-faset). Jde o platné, ale méně obvyklé použití.</p>
    </dd>
    <dt>filterConstraint:filterBy</dt>
    <dd>
        Volitelné filtrační omezení vybírá skupiny, jejichž možnosti se mají spojit s možnostmi jiných skupin logickým NEBO namísto výchozího logického A.

        Bez filtru platí pravidlo pro všechny skupiny dané reference včetně možností bez skupiny.

        Filtr, který nelze vyhodnotit, způsobí selhání dotazu: filtr na referenci, která nemá typ skupiny,
        filtr na typ skupiny nespravovaný evitaDB, který cílí na cokoli jiného než primární klíče skupiny
        (omezení `entityPrimaryKey*`, také uvnitř `and`, `or` a `not`), nebo filtr na atribut skupiny, který není filtrovatelný.
    </dd>
</dl>

<LS to="j,e,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/FacetGroupsDisjunction.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/FacetGroupsDisjunction.cs</SourceClass></LS>
mění výpočet souhrnu referencí pro skupiny vybrané omezením `filterBy`. Možnosti v těchto skupinách
na dané úrovni spojuje logickým NEBO bez ohledu na [výchozí nastavení systému](#výchozí-pravidla-výpočtu-referencí)
nebo [vlastní výchozí nastavení](#pravidla-výpočtu-faset).

<Note type="warning">

<MDInclude>[Filtrování referencovaných entit při disjunkci skupin faset](/documentation/user/en/query/requirements/assets/referenced-filter-note.md)</MDInclude>

</Note>

Pro porovnání s výchozím chováním použijeme dotaz na referenci `parameterValues` a zadáme několik možností, jako by je uživatel už vybral. Analýza `IMPACT` pro druhou skupinu pak předpovídá nárůst místo poklesu počtu výsledků:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad disjunkce skupin faset](/documentation/user/en/query/requirements/examples/facet/facet-groups-disjunction.evitaql)

</SourceCodeTabs>

| Výchozí chování                                        | Změněné chování                                      |
|--------------------------------------------------------|------------------------------------------------------|
| ![Před](../../../en/query/requirements/assets/facet-disjunction-before.png "Před")    | ![Po](../../../en/query/requirements/assets/facet-disjunction-after.png "Po")       |

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek po změně vztahu mezi skupinami

</NoteTitle>

Místo snížení počtu výsledků nyní analýza dopadu předpovídá rozšíření:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.ReferenceSummary">[Výsledek s obráceným chováním vztahu mezi skupinami](/documentation/user/en/query/requirements/examples/facet/facet-groups-disjunction.evitaql.string.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.referenceSummary">[Výsledek s obráceným chováním vztahu mezi skupinami](/documentation/user/en/query/requirements/examples/facet/facet-groups-disjunction.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="extraResults.referenceSummary">[Výsledek s obráceným chováním vztahu mezi skupinami](/documentation/user/en/query/requirements/examples/facet/facet-groups-disjunction.rest.json.md)</MDInclude>

</LS>

</Note>

## Negace skupin faset

```evitaql-syntax
facetGroupsNegation(
    argument:string!,
    argument:enum(WITH_DIFFERENT_FACETS_IN_GROUP|WITH_DIFFERENT_GROUPS),
    filterConstraint:filterBy
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        Povinný argument určující název [reference](../../use/schema.md#reference), ke které se toto omezení vztahuje.
    </dd>
    <dt>argument:enum(WITH_DIFFERENT_FACETS_IN_GROUP|WITH_DIFFERENT_GROUPS)</dt>
    <dd>
        <p>**Výchozí: `WITH_DIFFERENT_FACETS_IN_GROUP`**</p>
        <p>Volitelný argument výčtového typu určuje, zda se vztah použije uvnitř jedné skupiny, nebo mezi skupinami téže reference.</p>
    </dd>
    <dt>filterConstraint:filterBy</dt>
    <dd>
        Volitelné filtrační omezení, které vybírá jednu nebo více skupin referencí, jejichž možnosti jsou negovány. Místo
        vrácení položek, které referencují danou entitu, výsledek vrací položky, které ji **nereferencují**.

        Bez filtru platí pravidlo pro všechny skupiny dané reference včetně možností bez skupiny.

        Filtr, který nelze vyhodnotit, způsobí selhání dotazu: filtr na referenci, která nemá typ skupiny,
        filtr na typ skupiny nespravovaný evitaDB, který cílí na cokoli jiného než primární klíče skupiny
        (omezení `entityPrimaryKey*`, také uvnitř `and`, `or` a `not`), nebo filtr na atribut skupiny, který není filtrovatelný.
    </dd>
</dl>

<LS to="j,e,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/FacetGroupsNegation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/FacetGroupsNegation.cs</SourceClass></LS>
mění chování možností ve všech skupinách vybraných pomocí `filterBy`. Dotaz pak vrací entity,
které na danou entitu neodkazují.

<Note type="info">

<NoteTitle toggles="true">

##### Záleží na tom, na jaké úrovni negaci nastavím?
</NoteTitle>

Pokud na druhé úrovni platí výchozí systémový vztah, nastavení NEGATION uvnitř skupiny i mezi skupinami
vede ke stejnému výsledku. Podle [De Morganových zákonů](https://cs.wikipedia.org/wiki/De_Morganovy_zákony)
je `!a && !b` ekvivalentní zápisu `!(a || b)`.

Protože jsou obě varianty rovnocenné, evitaDB uplatní `facetGroupsNegation` na **obou** úrovních bez ohledu na to, kterou uvedete. Pokud zadáte jedno omezení `facetGroupsNegation` pro každou úroveň, skupina se neguje, jakmile ji vybere kterýkoli z obou filtrů.
Negace je jedinou výjimkou z pravidla, že obě úrovně jsou nezávislé.
Pokud pomocí [`facetCalculationRules`](#pravidla-výpočtu-faset) změníte výchozí vztah na druhé úrovni, ekvivalence přestane platit. V takovém dotazu uveďte, na které úrovni má negace platit.

</Note>

<Note type="warning">

<MDInclude>[Filtrování referencovaných entit při negaci skupin faset](/documentation/user/en/query/requirements/assets/referenced-filter-note.md)</MDInclude>

</Note>

Pro demonstraci efektu použijeme dotaz cílící na nějakou referenci (například `parameterValues`) a označíme některé její skupiny jako negované:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad negace skupin faset](/documentation/user/en/query/requirements/examples/facet/facet-groups-negation.evitaql)

</SourceCodeTabs>

| Výchozí chování                                     | Změněné chování                                      |
|-----------------------------------------------------|------------------------------------------------------|
| ![Před](../../../en/query/requirements/assets/facet-negation-before.png "Před")    | ![Po](../../../en/query/requirements/assets/facet-negation-after.png "Po")          |

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek po negaci možností ve skupině

</NoteTitle>

V negovaných skupinách vychází odhad počtu výsledků výrazně vyšší. Výběr jakékoli možnosti ve skupině RAM
by vedl k tisícům výsledků, zatímco u skupiny ROM s výchozím chováním vychází zhruba tucet:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.ReferenceSummary">[Výsledek s negovaným chováním vztahu mezi možnostmi ve skupině](/documentation/user/en/query/requirements/examples/facet/facet-groups-negation.evitaql.string.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.referenceSummary">[Výsledek s negovaným chováním vztahu mezi možnostmi ve skupině](/documentation/user/en/query/requirements/examples/facet/facet-groups-negation.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="extraResults.referenceSummary">[Výsledek s negovaným chováním vztahu mezi možnostmi ve skupině](/documentation/user/en/query/requirements/examples/facet/facet-groups-negation.rest.json.md)</MDInclude>

</LS>

</Note>

## Exkluzivita skupin faset

```evitaql-syntax
facetGroupsExclusivity(
    argument:string!,
    argument:enum(WITH_DIFFERENT_FACETS_IN_GROUP|WITH_DIFFERENT_GROUPS),
    filterConstraint:filterBy
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        Povinný argument určující název [reference](../../use/schema.md#reference), ke které se toto omezení vztahuje.
    </dd>
    <dt>argument:enum(WITH_DIFFERENT_FACETS_IN_GROUP|WITH_DIFFERENT_GROUPS)</dt>
    <dd>
        <p>**Výchozí: `WITH_DIFFERENT_FACETS_IN_GROUP`**</p>
        <p>Volitelný argument výčtového typu určuje, zda se vztah použije uvnitř jedné skupiny, nebo mezi skupinami téže reference.</p>
    </dd>
    <dt>filterConstraint:filterBy</dt>
    <dd>
        Volitelné filtrační omezení, které vybírá jednu nebo více skupin referencí, jejichž možnosti jsou vzájemně exkluzivní.

        Bez filtru platí pravidlo pro všechny skupiny dané reference včetně možností bez skupiny. Vztah v obou případech ovlivňuje pouze souhrn referencí.

        Filtr, který nelze vyhodnotit, způsobí selhání dotazu, i když vztah neovlivňuje výsledek dotazu: filtr na referenci, která nemá typ skupiny, filtr na typ skupiny nespravovaný evitaDB, který cílí na cokoli jiného než primární klíče skupiny (omezení `entityPrimaryKey*`, také uvnitř `and`, `or` a `not`), nebo filtr na atribut skupiny, který není filtrovatelný.
    </dd>
</dl>

<LS to="j,e,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/FacetGroupsExclusivity.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/FacetGroupsExclusivity.cs</SourceClass></LS>
mění chování možností ve všech skupinách vybraných pomocí `filterBy`. Tento vztah neovlivňuje výstup dotazu.
Klient musí zajistit výběr jediné možnosti na dané úrovni. Pokud jich zadá víc, použijí se [výchozí vztahy systému](#výchozí-pravidla-výpočtu-referencí), tedy logické NEBO uvnitř skupiny a logické A mezi skupinami.

[Statistiky dopadu](#3-úroveň-možnost-reference) počítají s výběrem jediné možnosti na dané úrovni, ať už uvnitř skupiny, nebo mezi skupinami téže reference. Výpočet dál zahrnuje dosavadní výběr z ostatních referencí i ostatní omezení `userFilter`.

<Note type="info">

Tento operátor slouží pouze k výpočtu dopadu výběru jediné možnosti na dané úrovni.

</Note>

Pro demonstraci efektu použijeme dotaz cílící na nějakou referenci (například `parameterValues`) a označíme některé její skupiny jako exkluzivní:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad exkluzivity skupin faset](/documentation/user/en/query/requirements/examples/facet/facet-groups-exclusivity.evitaql)

</SourceCodeTabs>

| Výchozí chování                                      | Změněné chování                                    |
|------------------------------------------------------|----------------------------------------------------|
| ![Před](../../../en/query/requirements/assets/facet-exclusion-before.png "Před")    | ![Po](../../../en/query/requirements/assets/facet-exclusion-after.png "Po")       |

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek při vzájemně se vylučujících možnostech ve skupině

</NoteTitle>

Ve skupinách se vzájemně se vylučujícími možnostmi se odhady liší od výchozího chování, jakmile už uživatel nějakou možnost vybral. Ve skupině RAM vycházejí stejné odhady jako bez předchozího výběru:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.ReferenceSummary">[Výsledek s exkluzivním chováním vztahu mezi možnostmi ve skupině](/documentation/user/en/query/requirements/examples/facet/facet-groups-exclusivity.evitaql.string.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.referenceSummary">[Výsledek s exkluzivním chováním vztahu mezi možnostmi ve skupině](/documentation/user/en/query/requirements/examples/facet/facet-groups-exclusivity.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="extraResults.referenceSummary">[Výsledek s exkluzivním chováním vztahu mezi možnostmi ve skupině](/documentation/user/en/query/requirements/examples/facet/facet-groups-exclusivity.rest.json.md)</MDInclude>

</LS>

</Note>

## Pravidla výpočtu faset

```evitaql-syntax
facetCalculationRules(
    argument:enum(DISJUNCTION|CONJUNCTION|NEGATION|EXCLUSIVITY)!,
    argument:enum(DISJUNCTION|CONJUNCTION|NEGATION|EXCLUSIVITY)!
)
```

<dl>
    <dt>argument:enum(DISJUNCTION|CONJUNCTION|NEGATION|EXCLUSIVITY)!</dt>
    <dd>
        Povinný argument určuje výchozí vztah mezi možnostmi v jedné skupině reference.
        Výchozí logickou disjunkci (logické NEBO) můžete změnit na jinou hodnotu.
    </dd>
    <dt>argument:enum(DISJUNCTION|CONJUNCTION|NEGATION|EXCLUSIVITY)!</dt>
    <dd>
        Povinný argument určuje výchozí vztah mezi možnostmi v různých skupinách téže reference.
        Výchozí logickou konjunkci (logické A) můžete změnit na jinou hodnotu.
        Možnosti různých referencí jsou vždy kombinovány logickou konjunkcí (logické A).
    </dd>
</dl>

Požadavek <LS to="j,e,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/FacetCalculationRules.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/FacetCalculationRules.cs</SourceClass></LS>
mění [výchozí chování](#výchozí-pravidla-výpočtu-referencí) výpočtu souhrnu referencí na zadané logické operátory. První argument nastavuje výchozí vztah pro možnosti v rámci stejné referenční skupiny; druhý jej nastavuje pro možnosti mezi různými skupinami stejné reference. Možnosti různých referencí jsou vždy kombinovány logickou konjunkcí (logické A), bez ohledu na druhý argument, protože [`userFilter`](../filtering/behavioral.md#uživatelský-filtr) kombinuje své podmínky stejně jako [`and`](../filtering/logical.md#and).

**Podporované logické operátory:**

<dl>
    <dt>DISJUNCTION</dt>
    <dd>
        Logické NEBO.

        Při [filtrování podle faset](../filtering/references.md#facet-having) se ve výsledku objeví entity, které mají alespoň jednu z vybraných možností na dané úrovni (uvnitř skupiny nebo mezi skupinami).

        Ve [statistikách dopadu](#3-úroveň-možnost-reference) logické NEBO obvykle zvýší odhad počtu výsledků.
    </dd>
    <dt>CONJUNCTION</dt>
    <dd>
        Logické A.

        Při [filtrování podle faset](../filtering/references.md#facet-having) se ve výsledku objeví entity, které mají všechny vybrané možnosti na dané úrovni (uvnitř skupiny nebo mezi skupinami).

        Ve [statistikách dopadu](#3-úroveň-možnost-reference) logické A obvykle sníží odhad počtu výsledků.
    </dd>
    <dt>NEGATION</dt>
    <dd>
        Logické A NE.

        Při [filtrování podle faset](../filtering/references.md#facet-having) se ve výsledku objeví entity bez kterékoli z vybraných možností na dané úrovni. Pokud má druhá úroveň výchozí systémový vztah, NEGATION uvnitř skupiny i mezi skupinami dává stejný výsledek. Podle [De Morganových zákonů](https://en.wikipedia.org/wiki/De_Morgan%27s_laws) je `!a && !b` ekvivalentní zápisu `!(a || b)`.

        NEGATION uvnitř skupiny má účinek jen s CONJUNCTION nebo NEGATION mezi skupinami. Při druhém argumentu DISJUNCTION nebo EXCLUSIVITY dotaz selže. Negace skupiny totiž závisí na jejím vztahu k ostatním skupinám a s těmito operátory mezi skupinami nelze žádnou možnost negovat. V takovém případě nastavte NEGATION mezi skupinami.

        Ve [statistikách dopadu](#3-úroveň-možnost-reference) logické A NE nejspíš zvýší počet výsledků, pokud mají entity obvykle jen malou část dostupných možností.
    </dd>
    <dt>EXCLUSIVITY</dt>
    <dd>
        Speciální operátor určující, že na dané úrovni (v rámci stejné referenční skupiny / mezi různými skupinami) může být vybrána pouze jedna možnost. Užitečné pro vzájemně se vylučující reference.

        Operátor [filtrování podle faset](../filtering/references.md#facet-having) neovlivní. Výběr jediné možnosti na dané úrovni musí zajistit klient. Pokud jich zadá víc, použije se výchozí logické NEBO uvnitř skupiny a logické A mezi skupinami.

        Počet shod a [dopad](#3-úroveň-možnost-reference) se počítají pro výběr jediné možnosti na dané úrovni, tedy uvnitř jedné skupiny nebo mezi skupinami téže reference. Do výpočtu dál vstupuje výběr možností z ostatních referencí.

        **Poznámka:** Operátor slouží pouze k výpočtu dopadu výběru jediné možnosti na dané úrovni.
    </dd>
</dl>

<Note type="info">

Výchozí pravidla výpočtu souhrnu referencí fungují podobně jako požadavky, kterými určíte vztah pro jednotlivé skupiny:

- [Konjunkce skupin faset](#konjunkce-skupin-faset)
- [Disjunkce skupin faset](#disjunkce-skupin-faset)
- [Negace skupin faset](#negace-skupin-faset)
- [Exkluzivita skupin faset](#exkluzivita-skupin-faset)

Vztah nastavený některým z těchto požadavků má pro danou skupinu a úroveň přednost před výchozím vztahem z `facetCalculationRules`. Pokud při nastavování vztahu mezi skupinami vybere stejnou skupinu více požadavků, přednost má negace, po ní disjunkce, exkluzivita a nakonec konjunkce. Pro výsledek dotazu i souhrn referencí se vztah určí stejně.

</Note>

Ukázkový dotaz, který mění výchozí pravidla výpočtu:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad změny výchozích pravidel výpočtu](/documentation/user/en/query/requirements/examples/facet/change-default-calculation-rules.evitaql)

</SourceCodeTabs>