---
title: Souhrn referencí
date: '11.5.2026'
perex: 'Souhrny referencí — historicky nazývané *filtrování podle faset* — jsou základní datovou strukturou, která pohání uživatelská rozhraní pro parametrizované filtrování. Dotaz požaduje, aby evitaDB spolu s nalezenými entitami vrátila také strom všech souvisejících referencí (značka, parametr, skupina, …) s počty výskytů, volitelnými predikcemi dopadu a volitelnými číselnými histogramy. Přepínání těchto referencí v uživatelském rozhraní umožňuje uživatelům v reálném čase a s ohledem na počty výskytů upřesňovat výslednou množinu. Výhody jsou dvojí: zlepšuje uživatelský zážitek díky mnohem cílenějšímu vyhledávání a měřitelně zvyšuje konverzi na e-commerce webech tím, že pomáhá zákazníkům rychleji najít produkty odpovídající jejich kritériím.'
author: Ing. Jan Novotný
proofreading: done
preferredLang: evitaql
translated: 'true'
commit: '3d21b4294f6d14152a267beab6f0488c1187e991'
---
![Příklad filtrování podle facety](../../../en/query/requirements/assets/facet-filtering.png "Facet filter example")

Klíčovým faktorem úspěchu referenčně řízeného (facetového) vyhledávání je pomoci uživatelům vyhnout se kombinacím, které vracejí nulové výsledky. Nejlépe funguje, když uživatelské rozhraní postupně omezuje možnosti, které by vzhledem k již zvoleným nedávaly smysl, a poskytuje přesnou, okamžitou a průběžnou zpětnou vazbu o tom, o kolik by výběr další možnosti rozšířil nebo omezil aktuální výsledek.

Reference jsou obvykle prezentovány jako seznamy zaškrtávacích políček, přepínačů, rozbalovacích nabídek nebo posuvníků a jsou organizovány do skupin. Možnosti v rámci jedné skupiny obvykle rozšiřují aktuální výběr (logická disjunkce) a skupiny jsou obvykle kombinovány logickou konjunkcí. Některé možnosti lze negovat (logická negace) pro vyloučení entit, které jim odpovídají.

Možnosti s vysokou kardinalitou jsou někdy prezentovány jako vyhledávací pole nebo intervalový posuvník, často ve spojení s histogramem rozložení hodnot, aby uživatel mohl zadat přesnou hodnotu nebo číselný rozsah. evitaDB podporuje všechny tyto tvary prostřednictvím omezení popsaných v této kapitole.

## Vizualizace v evitaLab

Pokud si chcete vyzkoušet, jak se referenční souhrn počítá, zkuste záložku vizualizace v [evitaLab](https://demo.evitadb.io):

![Vizualizace referenčního souhrnu v konzoli evitaLab](../../../en/query/requirements/assets/facet-visualization.png "Reference summary visualization in the evitaLab console")

Vizualizace odráží strukturu samotného souhrnu:

| Ikona                                                                                         | Význam                                                                                                                                                                                                                 |
|-----------------------------------------------------------------------------------------------|------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| ![Reference](../../../en/query/requirements/assets/link-variant-custom.png)                                                  | Na nejvyšší úrovni vidíte reference, označené ikonou řetězu.                                                                                                                                                          |
| ![Reference group](../../../en/query/requirements/assets/format-list-group-custom.png)                                       | Pod nimi jsou skupiny nalezené uvnitř těchto referencí, označené ikonou skupiny, a pod skupinami jsou jednotlivé referenční možnosti.                                           |
| ![Results matching the option](../../../en/query/requirements/assets/counter-custom.png)                                     | Počet vrácených entit, které odpovídají této referenční možnosti, když uživatel nemá vybránu žádnou jinou možnost (tj. [`userFilter`](../filtering/behavioral.md#uživatelský-filtr) je prázdný). |
| ![Current number of results / difference when selected](../../../en/query/requirements/assets/set-right-custom.png)          | Aktuální počet entit odpovídajících filtračním omezením; lomítko odděluje tento počet od rozdílu v počtu výsledků, pokud by byla tato možnost přidána do uživatelského filtru.   |
| ![Total number of results with this option selected](../../../en/query/requirements/assets/set-all-custom.png)               | Celkový počet entit, které by výsledek obsahoval, pokud by byla tato možnost vybrána (tj. velikost datové sady, která této možnosti odpovídá).                                  |

### Výchozí pravidla výpočtu referencí

1. Referenční souhrn je počítán pouze pro entity vrácené aktuálním dotazem (bez vlivu části [`userFilter`](../filtering/behavioral.md#uživatelský-filtr), pokud je přítomna).
2. Výpočet respektuje každé filtrační omezení umístěné mimo kontejner [`userFilter`](../filtering/behavioral.md#uživatelský-filtr).
3. Výchozí vztah mezi možnostmi v jedné skupině je logická disjunkce (logické NEBO), pokud není změněn.
4. Výchozí vztah mezi možnostmi v různých skupinách jedné reference je logická konjunkce (logické A), pokud není změněn.
5. Možnosti různých referencí jsou vždy kombinovány logickou konjunkcí (logické A), protože [`userFilter`](../filtering/behavioral.md#uživatelský-filtr) kombinuje svá omezení stejným způsobem jako [`and`](../filtering/logical.md#and). Vztah mezi skupinami platí pouze mezi skupinami jedné reference.

<Note type="info">

Výchozí vztahy výpočtu můžete změnit pomocí [`facetCalculationRules`](#pravidla-výpočtu-faset) v části require dotazu. Historické pojmenování `facet*` je zachováno u čtyř omezujících pravidel (`facetGroupsConjunction`, `facetGroupsDisjunction`, `facetGroupsNegation`, `facetGroupsExclusivity`, `facetCalculationRules`) kvůli zpětné kompatibilitě — platí pro reference bez ohledu na název omezení. Omezení `facetGroups*`, které pojmenovává referenci, kterou dotazovaný typ entity nemá, způsobí selhání dotazu.

</Note>

<Note type="question">

<NoteTitle toggles="true">

##### Mohu kombinovat možnosti různých referencí logickým NEBO?
</NoteTitle>

Zatím ne. Ani [`facetCalculationRules`](#pravidla-výpočtu-faset), ani omezení `facetGroups*` nemění vztah mezi referencemi: výběr značky a hodnoty parametru vždy vrací pouze entity, které mají obojí, i když je každá skupina obou referencí nastavena na logickou disjunkci (logické NEBO).

Nová úroveň vztahu, která kombinuje možnosti skupiny s výběry všech ostatních referencí logickým NEBO, je navržena v [issue #1698](https://github.com/FgForrest/evitaDB/issues/1698). Pokud tento filtr potřebujete, hlasujte pro issue pomocí reakce 👍 a popište tam svůj use case — pomůže nám to s jeho prioritizací.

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
            určující, jak hluboké budou statistiky pro jednotlivé možnosti:</p>
        <p>
        - **COUNTS** *(výchozí, implicitní)*: každá možnost obsahuje pouze počet entit, které ji obsahují, z
            entit, které dotaz vrací bez části [`userFilter`](../filtering/behavioral.md#uživatelský-filtr)
            (počet entit, které ji neobsahují, ve [záporné](#negace-skupin-facetů) skupině)
        - **IMPACT**: každá nevybraná možnost navíc obsahuje predikci dopadu (`matchCount`,
            `difference`, `hasSense`), která ukazuje, co by se stalo, kdyby ji uživatel vybral; ovlivněno
            [konjunkcí](#konjunkce-skupin-facetů), [disjunkcí](#disjunkce-skupin-facetů),
            [negací](#negace-skupin-facetů) a [pravidly výpočtu](#pravidla-výpočtu-faset)
        </p>
    </dd>
    <dt>filterConstraint:filterBy</dt>
    <dd>
        volitelný filtr omezující, které **jednotlivé možnosti referencí** se objeví v souhrnu; může cílit pouze na
        vlastnosti sdílené **všemi** typy referencovaných entit — pro filtry specifické pro konkrétní reference použijte
        místo toho [`referenceSummaryOfReference`](#souhrn-referenčního-souhrnu)
    </dd>
    <dt>filterConstraint:filterGroupBy</dt>
    <dd>
        volitelný filtr omezující, které **skupiny referencí** se objeví v souhrnu; platí stejná omezení napříč referencemi jako výše
    </dd>
    <dt>orderConstraint:orderBy</dt>
    <dd>
        volitelná podmínka řazení, která určuje pořadí možností referencí v rámci každé skupiny
    </dd>
    <dt>orderConstraint:orderGroupBy</dt>
    <dd>
        volitelná podmínka řazení, která určuje pořadí skupin referencí
    </dd>
    <dt>requireConstraint:entityFetch</dt>
    <dd>
        maximálně jeden požadavek `entityFetch`, který určuje, která pole **referencované (možnosti) entity** budou
        načtena; identická sémantika jako [`entityFetch`](fetching.md#entity-fetch) jinde — podporuje vnořený
        `referenceContent` s dalším `entityFetch` / `entityGroupFetch` pro sledování grafu entit
    </dd>
    <dt>requireConstraint:entityGroupFetch</dt>
    <dd>
        maximálně jeden požadavek `entityGroupFetch`, který určuje, která pole **entity skupiny referencí** budou
        načtena
    </dd>
    <dt>requireConstraint:histogramStatistics*</dt>
    <dd>
        nula nebo více potomků [`histogramStatistics`](#histogramové-statistiky), jeden pro každý **pojmenovaný index s rozdělením do skupin**
        deklarovaný ve schématu reference (`bucketed` na referenci). Každý potomek vytvoří histogram pro skupinu,
        klíčovaný primárním klíčem entity skupiny, a je zdrojem dat pro posuvníkové widgety řízené
        [`histogramHaving`](../filtering/references.md#histogram-having). Povolené pouze pokud je cílená reference
        nakonfigurována s `bucketed` indexy; jinak je požadavek při sestavení odmítnut.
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
        nula nebo více potomků [`histogramStatistics`](#histogramové-statistiky), jeden pro každý pojmenovaný index s rozdělením do skupin ve schématu reference; vytváří histogramy pro skupiny klíčované primárním klíčem entity skupiny
    </dd>
</dl>

</LS>

<LS to="e,j,r,c">

Požadavek <LS to="j,e,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/ReferenceSummary.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/ReferenceSummary.cs</SourceClass></LS>
spouští výpočet <LS to="j,e,r">
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/extraResult/ReferenceSummary.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Models/ExtraResults/FacetSummary.cs</SourceClass></LS> extra výsledku.
Souhrn je **vždy vypočítán jako vedlejší efekt hlavního dotazu na entity** a respektuje stejný
filtrační rozsah jako hlavní výsledek (s výjimkou části [`userFilter`](../filtering/behavioral.md#uživatelský-filtr)). Pokrývá
každou referenci, jejíž schéma ji označuje jako `faceted`. Přepsání pro jednotlivé reference — odlišné nastavení načítání / filtrování /
řazení nebo jiné požadavky na histogram — lze zadat pomocí
[`referenceSummaryOfReference`](#souhrn-referenčního-souhrnu); omezení pro jednotlivé reference **zcela
nahrazuje** obecný `referenceSummary` pro referenci, kterou jmenuje, místo aby se s ním slučovalo, takže musí
definovat všechny své vlastní požadavky. Obecné omezení nadále řídí všechny ostatní faceted reference.

</LS>

<LS to="g">

Souhrn referencí je zpřístupněn jako pole `referenceSummary` v rámci `extraResults`. Každá faceted reference je
dotazována zvlášť, takže konfigurace načítání / filtrování / řazení / histogramu pro jednotlivé reference je přímo na odpovídajícím
poli reference (není potřeba samostatný `referenceSummaryOfReference` v GraphQL).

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

Souhrn obsahuje pouze entity referencované entitami vrácenými v aktuální odpovědi na dotaz (bez vlivu části
`userFilter`) a je organizován do tříúrovňové struktury:

- **[reference](#1-úroveň-reference)**: nejvyšší úroveň — názvy referencí označených jako `faceted` ve
  [schématu entity](../../use/schema.md)
- **[skupina referencí](#2-úroveň-skupina-referencí)**: druhá úroveň — skupiny specifikované ve vrácených
  [referencích entity](../../use/data-model.md#reference)
- **[možnost reference](#3-úroveň-možnost-reference)**: třetí úroveň — entity referencí vrácené entity
  [references](../../use/data-model.md#reference)

#### 1. úroveň: reference

Pro každou referenci označenou jako `faceted` existuje samostatný kontejner obsahující
[skupiny referencí druhé úrovně](#2-úroveň-skupina-referencí). Pokud možnosti této reference nejsou organizovány do
skupin (reference postrádá informace o skupině), souhrn obsahuje jednu skupinu pojmenovanou *nezařazené možnosti*.

#### 2. úroveň: skupina referencí

Skupina referencí uvádí všechny [možnosti referencí](#3-úroveň-možnost-reference) dostupné pro danou kombinaci skupina /
reference. Obsahuje také `count` všech entit v aktuálním výsledku dotazu, bez vlivu části
[`userFilter`](../filtering/behavioral.md#uživatelský-filtr), které odpovídají alespoň jedné možnosti ve skupině /
referenci.
<LS to="e,j,c,r">
Volitelně obsahuje tělo entity skupiny, pokud je zadán požadavek [`entityGroupFetch`](#načítání-skupiny-entit).
</LS>
<LS to="g">
Volitelně obsahuje tělo entity skupiny, pokud je zadáno pole `groupEntity`.
</LS>

Může zde být také speciální "skupina" pro možnosti, které nejsou přiřazeny ke skupině.
<LS to="e,j,c">
Tato skupina je v souhrnu jako vlastnost `nonGroupedStatistics`.
</LS>
<LS to="g,r">
Tato skupina je vrácena jako jedna skupina uvnitř reference.
</LS>

Skupina patří referenci, ne možnosti: možnost referencovaná pod více skupinami — nebo pod skupinou u některých entit a bez skupiny u jiných — je uvedena v každé z těchto skupin. Každý z těchto záznamů počítá entity referencující možnost pod vlastní skupinou (ve skupině se záporným znaménkem entity, které ji nereferencují pod touto skupinou), takže záznamy jedné možnosti mohou mít různé počty a záznam s nulovým počtem je vynechán. Výběr možnosti ji vybere ve všech jejích skupinách (viz
[skupiny faceted patří referencím](../filtering/references.md#skupiny-facetů-patří-referencím)), takže dopad každého záznamu předpovídá stejný výběr.

#### 3. úroveň: možnost reference

Možnost reference obsahuje statistiky pro danou možnost:

<dl>
  <dt>count</dt>
  <dd>
    Počet entit v aktuálním výsledku dotazu, bez vlivu části
    [`userFilter`](../filtering/behavioral.md#uživatelský-filtr), které mají tuto možnost (tj. referencují entitu
    s tímto primárním klíčem).

    Ve skupině, kterou dotaz neguje — pomocí [`facetGroupsNegation`](#negace-skupin-facetů) na jakékoliv úrovni, nebo pokud je
    NEGATION nastavena jako výchozí v [`facetCalculationRules`](#pravidla-výpočtu-faset) — je počet roven počtu
    těch entit, které tuto možnost **nemají**.
  </dd>
  <dt>requested</dt>
  <dd>
    `TRUE`, pokud se tato možnost vyskytuje v kontejneru [`userFilter`](../filtering/behavioral.md#uživatelský-filtr) tohoto
    dotazu, jinak `FALSE` (aby UI mohla vykreslit odpovídající zaškrtávací políčko jako zaškrtnuté).
  </dd>
</dl>

<LS to="e,j,c,r">
Volitelně tělo entity možnosti, pokud je zadán požadavek [`entityFetch`](#načítání-entity).
Pokud je v souhrnu požadována hloubka statistik `IMPACT`, statistiky pro možnost obsahují také analýzu dopadu
s následujícími údaji:
</LS>
<LS to="g">
Volitelně tělo entity možnosti, pokud je zadáno pole `facetEntity`.
Pokud je požadován objekt `impact`, statistiky pro možnost obsahují také analýzu dopadu s
následujícími údaji:
</LS>

<dl>
  <dt>matchCount</dt>
  <dd>
    Počet entit, které by odpovídaly novému dotazu odvozenému z aktuálního, pokud by byla tato možnost vybrána
    (měla referenci na entitu s tímto primárním klíčem). Aktuální dotaz zůstává nezměněn, včetně
    [`userFilter`](../filtering/behavioral.md#uživatelský-filtr), ale možnost je do něj virtuálně přidána pro výpočet
    hypotetického dopadu.
  </dd>
  <dt>difference</dt>
  <dd>
    Rozdíl mezi `matchCount` (hypotetický výsledek) a aktuálním počtem vrácených entit — velikost dopadu. Může být
    kladný (možnost by výsledek rozšířila), záporný (možnost by ho omezila),
    nebo `0` (žádná změna).
  </dd>
  <dt>hasSense</dt>
  <dd>
    `TRUE`, pokud možnost v kombinaci s aktuálním dotazem stále vrací nějaké výsledky (matchCount > 0), jinak `FALSE`.
    Umožňuje UI označit odpovídající zaškrtávací políčko jako *neaktivní*, pokud by jeho výběr vedl k nulovému výsledku.
  </dd>
</dl>

### Načítání těl referencí (skupin)

<LS to="e,j,c,r">

Samotný souhrn nedává příliš smysl bez těl možností referencí a jejich skupin. Pro jejich načtení přidejte do dotazu
[`entityFetch`](#načítání-entity) nebo [`entityGroupFetch`](#načítání-skupiny-entit). Rozšiřme základní
příklad tak, abychom získali *kódy* možností a jejich skupin:

</LS>
<LS to="g">

Samotný souhrn nedává příliš smysl bez těl možností referencí a jejich skupin. Pro jejich načtení
vyžádejte pole [`facetEntity`](#načítání-entity) nebo [`groupEntity`](#načítání-skupiny-entit). Rozšiřme základní
příklad tak, abychom získali *kódy* možností a jejich skupin:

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

Souhrn může být velmi rozsáhlý; kromě toho, že je zbytečné jej zobrazovat celý, je také náročný na výpočet. Pro
zúžení použijte omezení [`filterBy`](../basics.md#filtrování) a `filterGroupBy` (druhé je stejné jako `filterBy`, ale pracuje s celými skupinami referencí místo jednotlivých možností).

<LS to="g">

`filterGroupBy` lze zadat na každé poli pro jednotlivé reference vracející skupiny; `filterBy` je hlouběji uvnitř
definice skupiny na poli `facetStatistics`, které vrací skutečné možnosti.

</LS>

<Note type="warning">

<LS to="e,j,c">

Pokud vložíte filtrování do obecného požadavku `referenceSummary`, mohou omezení cílit pouze na filtrovatelné
vlastnosti **sdílené všemi** typy referencovaných entit. Pokud to není možné, rozdělte obecný `referenceSummary`
na jeden nebo více požadavků [`referenceSummaryOfReference`](#souhrn-referenčního-souhrnu), každý s vlastními
filtry specifickými pro referenci.

</LS>

<LS to="r">

Možnosti a skupiny můžete filtrovat pouze přes `referenceXxxSummary` (pole pro jednotlivé reference v REST), protože kontejner filtru je specifický pro konkrétní kolekci entit — a ta není předem známa pro obecný
`referenceSummary`.

</LS>

<MDInclude>[Chování filtrování na referencovaných entitách](/documentation/user/en/query/requirements/assets/referenced-filter-note.md)</MDInclude>

</Note>

Je těžké najít nepřikrášlený příklad filtrování *obecného* souhrnu referencí i na našem demo datasetu,
takže příklad je záměrně umělý. Zobrazme pouze možnosti, jejichž atribut *code* obsahuje podřetězec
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

Obvykle je souhrn seřazen tak, aby byly nejrelevantnější možnosti na začátku; totéž platí pro řazení skupin referencí. Použijte [`orderBy`](../basics.md#řazení) pro řazení možností a `orderGroupBy` (stejný tvar, aplikovaný na skupiny
místo možností) pro úroveň skupin.

<LS to="g">

`orderGroupBy` lze zadat na každé poli pro jednotlivé reference vracející skupiny; `orderBy` je hlouběji uvnitř
definice skupiny na poli `facetStatistics`, které vrací skutečné možnosti.

</LS>

<Note type="warning">

<LS to="e,j,c">

Při řazení uvnitř obecného `referenceSummary` mohou omezení cílit pouze na řaditelné vlastnosti **sdílené
všemi** typy referencovaných entit. Pokud to není možné, rozdělte obecný `referenceSummary` na jeden nebo více
požadavků [`referenceSummaryOfReference`](#souhrn-referenčního-souhrnu) s řazením specifickým pro referenci.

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
        povinný `requestedBucketCount` — požadovaný počet sloupců histogramu k výpočtu. Zvolte hodnotu, která
        odpovídá šířce histogramového widgetu v UI v pixelech. Typické hodnoty jsou **10–50**. Skutečný počet skupin může být nižší než požadovaný, v závislosti na chování a datech.
    </dd>
    <dt>argument:enum(STANDARD|OPTIMIZED|EQUALIZED|EQUALIZED_OPTIMIZED)?</dt>
    <dd>
        <p>**Výchozí:** `STANDARD`</p>

        <p>volitelný <LS to="j,e,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/HistogramBehavior.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/HistogramBehavior.cs</SourceClass></LS>
        určující, jak budou stanoveny hranice skupin a zda budou ponechány prázdné skupiny:</p>

        <p>
        - **STANDARD** používá síť se stejnou šířkou skupin s maximálně `requestedBucketCount` skupinami, včetně prázdných.
          Rozsah s jedinou hodnotou vytvoří jednu skupinu. Úzký rozsah na indexované přesnosti může také snížit počet skupin.
        - **OPTIMIZED**: stejné jako `STANDARD`, ale prázdné skupiny jsou odstraněny pro hustší zobrazení (skutečný počet ≤
            požadovaný)
        - **EQUALIZED**: **frekvenčně vyrovnané** hranice (každá skupina má přibližně stejný počet výskytů), stanovené na hodnotách, které data skutečně obsahují — takže žádná skupina není nikdy prázdná a skutečný počet může být nižší než požadovaný. `relativeFrequency` nese vyhlazenou hustotu hodnot místo podílu; viz [vyrovnané histogramy v praxi](histogram.md#equalizované-histogramy-v-praxi)
        - **EQUALIZED_OPTIMIZED**: *zastaralé od verze 2026.2, použijte `EQUALIZED`* — identické s `EQUALIZED`, protože vyrovnaný algoritmus nevytváří prázdné skupiny a není co potlačovat
        </p>
    </dd>
    <dt>requireConstraint:entityFetch?</dt>
    <dd>
        volitelný fetch popisující, jak bohatě budou načteny dvě **hraniční entity** histogramu - referencované
        (možnosti) entity ukotvující jeho minimum a maximum. Bez něj nesou pouze svou identitu a standardní metadata. Obě jsou vráceny, pokud lze pro každou hranici načíst entitu, jinak ani jedna.
        Každá hranice preferuje referencovanou entitu na této hodnotě, kterou některá z entit započítaných do histogramu
        referencuje; pokud žádná není, vybírá mezi všemi kandidáty na této hodnotě. Pokud preferovanou entitu nelze načíst, hranice vybírá mezi všemi kandidáty.
        Kandidáti jsou řazeni podle pořadí dotazu `scope(...)`, entity mimo hledané rozsahy jsou poslední, a
        pak podle řazení faceted v souhrnu, nebo podle nejnižšího primárního klíče, pokud souhrn neřadí.
        V EvitaQL umístěte [`entityFetch`](fetching.md#entity-fetch) před nebo za názvy indexů.
        Pokud je fetch před názvy, volitelné chování může být na obou stranách fetch.
    </dd>
    <dt>argument:string!+</dt>
    <dd>
        jeden nebo více **názvů histogramových indexů** deklarovaných v klauzuli `bucketed` schématu reference. Každý název
        vytvoří samostatný záznam histogramu ve výsledku, klíčovaný názvem histogramu; instance bez názvů indexů je při sestavení odmítnuta.
    </dd>
</dl>

Požadavek <LS to="j,e,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/ReferenceHistogramStatistics.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/ReferenceHistogramStatistics.cs</SourceClass></LS>
může být pouze potomkem [`referenceSummary`](#souhrn-referencí) nebo
[`referenceSummaryOfReference`](#souhrn-referenčního-souhrnu) a pouze na referencích, které deklarují alespoň jeden
`bucketed` index. Každý histogram je vypočítán **pro skupinu** cílené reference: pokud je reference
`parameterValues` a bucketed index je `intervalParameterValues`, získáte jeden histogram na skupinu parametrů
(*výška*, *hmotnost*, *tloušťka*, …) uvnitř odpovídající skupiny reference v souhrnu.

Nezabalený souhrn vypočítá jeden histogram na skupinu pomocí referencí entit ze všech prohledávaných rozsahů.
Zabalte souhrn do [`inScope`](behavioral.md#v-rozsahu) pro výpočet histogramů z referencí odpovídajících entit
v pojmenovaném rozsahu. Platí [pravidla základny histogramu](../filtering/behavioral.md#jak-userfilter-ovlivňuje-predikce).
Každý pojmenovaný histogram reference lze požadovat pro jednu množinu rozsahů na dotaz. Požadavky na stejný pojmenovaný
histogram s různými množinami rozsahů jsou odmítnuty. Histogram je vypočítán pouze pro referenci, která jej definuje ve
všech rozsazích, které histogram pokrývá: souhrn pro konkrétní referenci dotaz odmítne, obecný souhrn takovou referenci
přeskočí a odmítne název histogramu, pro který žádná reference nevyhovuje. Zabalte souhrn do `inScope` pro požadavek histogramu definovaného pouze v jednom rozsahu.

Číselná hodnota vykreslená v každé skupině pochází z `valueExpression` deklarovaného na bucketed indexu schématu reference (typicky číselný atribut na referenci nebo její referencované entitě, například `basicUnitValue`).
Výstupní histogram obsahuje:

- rozsah `[min, max]` základní hodnoty v rámci rozsahů histogramu (vnější úchyty posuvníku)
- seznam skupin s `threshold` (dolní hranice, včetně), `occurrences` a `relativeFrequency`
- příznak `requested`, který je true, pokud je hranice skupiny včetně v rozsahu nastaveném použitelným
  [`histogramHaving`](../filtering/references.md#histogram-having). Pokud není použitelný rozsah, každá skupina je požadována.

<Note type="info">

Pokud `valueExpression` odkazuje na **číselný rozsah** atributu (`ByteNumberRange`, `ShortNumberRange`,
`IntegerNumberRange`, `LongNumberRange`, `BigDecimalNumberRange`) místo skaláru, histogram je vypočítán
nad intervaly: každá přispívající instance reference je započítána do **každé skupiny, kterou její rozsah `[from, to]` překrývá**
(uzavřený interval). Pro zdroje rozsahů tedy `overallCount` i výskyty na skupinu počítají *přiřazení*,
nikoli různé instance referencí — jedna instance pokrývající N skupin přidá 1 do každé z těchto N skupin — a
`[min, max]` je určeno z extrémních konců rozsahů. Viz
[Histogramy s typem rozsahu ve schématu](../../use/schema.md#histogramy-referencí) pro detaily na straně schématu.

Pokud cílený histogram deklaruje selektor oddílu `assignedWhen`, přispívají do něj pouze instance odpovídající tomuto selektoru
(a referenčnímu přepínači `bucketedPartially`), takže dva histogramy na stejné referenci mohou
prezentovat různé řezy stejné základní hodnoty.

</Note>

Rozsah `[min, max]` je vypočítán **odloupnutím** každého nositele hodnotového rozsahu pod `userFilter` - jak
`histogramHaving`, tak sourozenců `attributeBetween` - takže posunutí posuvníku nezmenšuje jeho vlastní vnější úchyty a
sourozenecké posuvníky ve stejné rodině si udržují své rozsahy nad rozsahy histogramu. Vše ostatní rozsah zužuje: povinný filtr, ostatní omezení `userFilter` a rozsahy, které histogram pokrývá. Viz
[pravidlo peel-by-family v behaviorálním filtrování](../filtering/behavioral.md#jak-userfilter-ovlivňuje-predikce)
pro úplnou matici.

Pro připojení histogramů k souhrnu referencí použijte speciální tovární varianty `withHistograms` v Java / C#
(`referenceSummaryWithHistograms` / `referenceSummaryOfReferenceWithHistograms`), které existují pro obejití nejednoznačnosti varargs přetížení s továrnami `EntityFetchRequire...` — omezení vysílaná do EvitaQL jsou stále
běžná `referenceSummary` / `referenceSummaryOfReference`:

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

## Souhrn referenčního souhrnu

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
        filtr na **referencovanou (volitelnou) entitu** — protože omezení cílí přesně na jeden typ reference, můžete použít jakoukoli filtrovatelnou vlastnost této entity, nejen vlastnosti sdílené všemi faceted referencemi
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
může stát samostatně (pokud je třeba souhrn pouze pro jednu referenci) nebo koexistovat s obecným
[`referenceSummary`](#souhrn-referencí) pro **přepsání jeho výchozího chování pro tuto konkrétní referenci**. Přepsání
se týká všeho kromě histogramů: žádné nastavení zapsané na obecném omezení se nevztahuje na referenci, kterou
per-referenční varianta pojmenuje, takže tato varianta musí definovat všechny své požadavky sama. Obecné omezení
nadále řídí všechny reference, pro které neexistuje per-referenční varianta, což vám umožňuje mít jednorázové obecné
nastavení a upravit pouze ty reference, které to vyžadují.

Výjimkou jsou histogramy. [`histogramStatistics`](#histogramové-statistiky) z obecného omezení je stále
vypočítán pro referenci, která má per-referenční variantu, pokud tato reference daný histogram definuje. Každý histogram
reference – ať už jej požaduje obecné omezení nebo per-referenční varianta – používá řazení facetů, filtr skupiny a načítání skupiny z per-referenční varianty, pokud je k dispozici, a zachovává své vlastní rozsahy a vlastní hranici `entityFetch`.

<Note type="info">

<NoteTitle toggles="true">

##### Co se stane s požadavkem, který v per-referenční variantě neopakuji?
</NoteTitle>

Pro tuto referenci se jednoduše nevypočítá. Nic se nepřenáší z obecného omezení — žádný `entityFetch`,
žádný `entityGroupFetch`, žádný `filterBy` / `filterGroupBy` a žádný `orderBy` / `orderGroupBy` — takže
`referenceSummaryOfReference` bez `entityFetch` vrací pouze odkazy na entity, i když obecný
`referenceSummary` vedle něj požaduje atributy. Jedinou výjimkou je `histogramStatistics` z obecného
omezení, jak je popsáno výše.

</Note>

Zobrazme referenční souhrn pro produkty v kategorii *e-readery*, ale vypočítejme jej pouze pro reference `brand`
a `parameterValues`. Možnosti uvnitř `brand` by měly být seřazeny abecedně podle názvu; možnosti uvnitř
`parameterValues` by měly být seřazeny podle atributu `order` (na úrovni skupiny i možnosti) a zobrazit se mají pouze
skupiny (`parameter`), jejichž příznak `isVisibleInFilter` je `TRUE`:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Referenční souhrn pro vybrané reference](/documentation/user/en/query/requirements/examples/facet/reference-summary-of-reference.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek souhrnu vybraných referencí

</NoteTitle>

Poměrně komplexní scénář, který využívá všechny klíčové vlastnosti per-referenčního souhrnu:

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

## Načítání skupiny entit

<LS to="e,j,c,r">

Omezení `entityGroupFetch` použité uvnitř [`referenceSummary`](#souhrn-referencí) nebo
[`referenceSummaryOfReference`](#souhrn-referenčního-souhrnu) je totožné s
[`entityFetch`](fetching.md#entity-fetch). Jediný rozdíl je v tom, že `entityGroupFetch` odkazuje na schéma skupinové entity
deklarované ve faceted [schématu reference](../../use/schema.md#reference), a je pojmenováno odlišně, aby bylo možné
rozlišit požadavek na referencovanou entitu od požadavku na její skupinu.

</LS>
<LS to="g">

Pole `groupEntity` použité uvnitř objektu skupiny reference v [`referenceSummary`](#souhrn-referencí) má stejný význam jako [standardní načítání entity](fetching.md#entity-fetch). Jediný rozdíl je v tom, že `groupEntity`
odkazuje na schéma skupinové entity deklarované ve faceted [schématu reference](../../use/schema.md#reference).

</LS>

## Načítání entity

<LS to="e,j,c,r">

Omezení `entityFetch` použité uvnitř [`referenceSummary`](#souhrn-referencí) nebo
[`referenceSummaryOfReference`](#souhrn-referenčního-souhrnu) je totožné s
[`entityFetch`](fetching.md#entity-fetch). Jediný rozdíl je v tom, že `entityFetch` odkazuje na schéma entity
deklarované ve faceted [schématu reference](../../use/schema.md#reference).

</LS>

<LS to="g">

Pole `facetEntity` použité uvnitř objektu volby reference v [`referenceSummary`](#souhrn-referencí) má stejný význam jako [standardní načítání entity](fetching.md#entity-fetch). Jediný rozdíl je v tom, že `facetEntity`
odkazuje na schéma entity deklarované ve faceted [schématu reference](../../use/schema.md#reference).

</LS>

## Konjunkce skupin facetů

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
        <p>Volitelný výčtový argument určující, zda má být typ vztahu aplikován na možnosti na určité úrovni (v rámci stejné skupiny reference, nebo na možnosti v různých skupinách téže reference).</p>
    </dd>
    <dt>filterConstraint:filterBy</dt>
    <dd>
        Volitelné filtrační omezení, které vybírá jednu nebo více skupin referencí, jejichž možnosti budou kombinovány logickou AND místo výchozí logické OR.

        Pokud filtr není definován, chování platí pro všechny skupiny dané reference, včetně možností, které nepatří do žádné skupiny.

        Filtr, který nelze vyhodnotit, způsobí selhání dotazu: filtr na referenci, která nemá typ skupiny,
        filtr na typ skupiny nespravovaný evitaDB, který cílí na cokoli jiného než primární klíče skupiny
        (omezení `entityPrimaryKey*`, také uvnitř `and`, `or` a `not`), nebo filtr na atribut skupiny, který není filtrovatelný.

        Skupiny se hledají v rozsazích dotazu. Omezení [`scope`](../filtering/constant.md#scope) na kořeni filtru je zužuje, stejně jako v [`groupHaving`](../filtering/references.md#group-having):
        `filterBy(scope(LIVE), attributeEquals("op", "AND"))` vybírá pouze živé skupiny a atribut musí být filtrovatelný pouze v živém rozsahu. Kontejner [`inScope`](../filtering/behavioral.md#in-scope) omezuje pouze skupiny svého rozsahu a ostatní skupiny propouští, takže uvnitř tohoto filtru vybírá všechny skupiny ostatních rozsahů.
    </dd>
</dl>

<LS to="j,e,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/FacetGroupsConjunction.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/FacetGroupsConjunction.cs</SourceClass></LS>
mění výchozí chování výpočtu referenčního souhrnu pro skupiny určené v omezení `filterBy`.
Místo výchozího vztahu ([buď systémové výchozí hodnoty](#výchozí-pravidla-výpočtu-referencí) nebo
[přepsané výchozí hodnoty](#pravidla-výpočtu-faset)) jsou možnosti v cílených skupinách na dané úrovni kombinovány logickou AND.

<Note type="warning">

<MDInclude>[Chování filtrování na referencovaných entitách v omezení konjunkce skupin facetů](/documentation/user/en/query/requirements/assets/referenced-filter-note.md)</MDInclude>

</Note>

Pro zobrazení rozdílu oproti výchozímu stavu porovnejte stejný dotaz s tímto požadavkem a bez něj. Potřebujeme dotaz,
který cílí na nějakou referenci (například `groups`) a předstírá, že některé možnosti již byly požadovány (zaškrtnuty).
Pokud nyní vypočítáme analýzu `IMPACT` pro zbytek možností ve skupině, uvidíme, že se čísla mění:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad konjunkce skupin facetů](/documentation/user/en/query/requirements/examples/facet/facet-groups-conjunction.evitaql)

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

##### Výsledek s obráceným chováním vztahu mezi možnostmi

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

## Disjunkce skupin facetů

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
        <p>Volitelný výčtový argument určující, zda má být typ vztahu aplikován na možnosti na určité úrovni (v rámci stejné skupiny reference, nebo na možnosti v různých skupinách téže reference).</p>
        <p>Toto je jediné z těchto čtyř omezení, jehož výchozí hodnota je `WITH_DIFFERENT_GROUPS`, a to ze stejného důvodu, proč ostatní výchozí na `WITH_DIFFERENT_FACETS_IN_GROUP`: omezení výchozí na úroveň, na které něco mění. Disjunkce je již
        [systémovým výchozím](#výchozí-pravidla-výpočtu-referencí) *uvnitř* skupiny, takže na této úrovni omezení nic nemění, pokud [`facetCalculationRules`](#pravidla-výpočtu-faset) nejprve nezměnilo výchozí chování uvnitř skupiny — což je legitimní použití, jen ne běžné.</p>
    </dd>
    <dt>filterConstraint:filterBy</dt>
    <dd>
        Volitelné filtrační omezení, které vybírá jednu nebo více skupin referencí, jejichž možnosti budou kombinovány logickou disjunkcí (logickou OR) s možnostmi z různých skupin místo výchozí logické konjunkce (logické AND).

        Pokud filtr není definován, chování platí pro všechny skupiny dané reference, včetně možností, které nepatří do žádné skupiny.

        Filtr, který nelze vyhodnotit, způsobí selhání dotazu: filtr na referenci, která nemá typ skupiny,
        filtr na typ skupiny nespravovaný evitaDB, který cílí na cokoli jiného než primární klíče skupiny
        (omezení `entityPrimaryKey*`, také uvnitř `and`, `or` a `not`), nebo filtr na atribut skupiny, který není filtrovatelný.
    </dd>
</dl>

<LS to="j,e,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/FacetGroupsDisjunction.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/FacetGroupsDisjunction.cs</SourceClass></LS>
mění výchozí chování výpočtu referenčního souhrnu pro skupiny určené v omezení `filterBy`.
Místo výchozího vztahu ([buď systémové výchozí hodnoty](#výchozí-pravidla-výpočtu-referencí) nebo
[přepsané výchozí hodnoty](#pravidla-výpočtu-faset)) jsou možnosti v cílených skupinách na dané úrovni kombinovány logickou OR.

<Note type="warning">

<MDInclude>[Chování filtrování na referencovaných entitách v omezení disjunkce skupin facetů](/documentation/user/en/query/requirements/assets/referenced-filter-note.md)</MDInclude>

</Note>

Pro porovnání s výchozím chováním použijeme dotaz, který cílí na nějakou referenci (například `parameterValues`) a předstírá, že uživatel již požadoval některé možnosti. Analýza `IMPACT` pro druhou skupinu pak předpovídá rozšíření místo snížení:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad disjunkce skupin facetů](/documentation/user/en/query/requirements/examples/facet/facet-groups-disjunction.evitaql)

</SourceCodeTabs>

| Výchozí chování                                        | Změněné chování                                      |
|--------------------------------------------------------|------------------------------------------------------|
| ![Před](../../../en/query/requirements/assets/facet-disjunction-before.png "Před")    | ![Po](../../../en/query/requirements/assets/facet-disjunction-after.png "Po")       |

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek s obráceným chováním vztahu mezi skupinami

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

## Negace skupin facetů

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
        <p>Volitelný výčtový argument určující, zda má být typ vztahu aplikován na možnosti na určité úrovni (v rámci stejné skupiny reference, nebo na možnosti v různých skupinách téže reference).</p>
    </dd>
    <dt>filterConstraint:filterBy</dt>
    <dd>
        Volitelné filtrační omezení, které vybírá jednu nebo více skupin referencí, jejichž možnosti jsou negovány. Místo
        vrácení položek, které referencují danou entitu, výsledek vrací položky, které ji **nereferencují**.

        Pokud filtr není definován, chování platí pro všechny skupiny dané reference, včetně možností, které nepatří do žádné skupiny.

        Filtr, který nelze vyhodnotit, způsobí selhání dotazu: filtr na referenci, která nemá typ skupiny,
        filtr na typ skupiny nespravovaný evitaDB, který cílí na cokoli jiného než primární klíče skupiny
        (omezení `entityPrimaryKey*`, také uvnitř `and`, `or` a `not`), nebo filtr na atribut skupiny, který není filtrovatelný.
    </dd>
</dl>

<LS to="j,e,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/FacetGroupsNegation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/FacetGroupsNegation.cs</SourceClass></LS>
mění chování možností ve všech skupinách vybraných pomocí `filterBy`. Místo vrácení položek, které
referencují danou entitu, dotaz vrací položky, které ji nereferencují.

<Note type="info">

<NoteTitle toggles="true">

##### Záleží na tom, na jaké úrovni negaci nastavím?
</NoteTitle>

Pokud druhý argument zůstává na systémové výchozí hodnotě, nezáleží na tom, zda nastavíte NEGATION na úrovni
uvnitř stejné skupiny reference nebo mezi různými skupinami: podle [De Morganových zákonů](https://cs.wikipedia.org/wiki/De_Morganovy_zákony) je výsledek stejný (`!a && !b` je ekvivalentní
`!(a || b)`).

Protože jsou tyto dvě varianty ekvivalentní, evitaDB uplatňuje `facetGroupsNegation` na **obou** úrovních bez ohledu na to, kterou jste napsali, takže úroveň, kterou zvolíte, nemůže změnit odpověď. Pokud napíšete jednu `facetGroupsNegation` pro každou úroveň, platí obě: skupina je negována, pokud ji vybere filtr kterékoliv z nich. Toto je jediná výjimka z
pravidla, že tyto dvě úrovně jsou ortogonální, a existuje pouze proto, že negace je jediný vztah, u kterého to prokazatelně neplatí.
Pokud [`facetCalculationRules`](#pravidla-výpočtu-faset) posune druhou úroveň od její systémové výchozí hodnoty, ekvivalence již neplatí a dotaz, který mění výchozí hodnoty, by měl uvádět úroveň, kterou má na mysli.

</Note>

<Note type="warning">

<MDInclude>[Chování filtrování na referencovaných entitách v omezení negace skupin facetů](/documentation/user/en/query/requirements/assets/referenced-filter-note.md)</MDInclude>

</Note>

Pro demonstraci efektu použijeme dotaz cílící na nějakou referenci (například `parameterValues`) a označíme některé její skupiny jako negované:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad negace skupin facetů](/documentation/user/en/query/requirements/examples/facet/facet-groups-negation.evitaql)

</SourceCodeTabs>

| Výchozí chování                                     | Změněné chování                                      |
|-----------------------------------------------------|------------------------------------------------------|
| ![Před](../../../en/query/requirements/assets/facet-negation-before.png "Před")    | ![Po](../../../en/query/requirements/assets/facet-negation-after.png "Po")          |

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek s negovaným chováním vztahu mezi možnostmi ve skupině

</NoteTitle>

Predikované výsledky v negovaných skupinách jsou výrazně větší než při výchozím chování: výběr jakékoli možnosti
ve skupině RAM nyní předpovídá tisíce výsledků, zatímco skupina ROM s výchozím chováním předpovídá jen několik desítek:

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

## Exkluzivita skupin facetů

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
        <p>Volitelný výčtový argument určující, zda má být typ vztahu aplikován na možnosti na určité úrovni (v rámci stejné skupiny reference, nebo na možnosti v různých skupinách téže reference).</p>
    </dd>
    <dt>filterConstraint:filterBy</dt>
    <dd>
        Volitelné filtrační omezení, které vybírá jednu nebo více skupin referencí, jejichž možnosti jsou vzájemně exkluzivní.

        Pokud filtr není definován, chování platí pro všechny skupiny dané reference, včetně možností, které nepatří do žádné skupiny. V každém případě se vztah mění pouze na referenční souhrn, nikdy na výsledek dotazu.

        Filtr, který nelze vyhodnotit, způsobí selhání dotazu, i když vztah neovlivňuje výsledek dotazu: filtr na referenci, která nemá typ skupiny, filtr na typ skupiny nespravovaný evitaDB, který cílí na cokoli jiného než primární klíče skupiny (omezení `entityPrimaryKey*`, také uvnitř `and`, `or` a `not`), nebo filtr na atribut skupiny, který není filtrovatelný.
    </dd>
</dl>

<LS to="j,e,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/FacetGroupsExclusivity.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/FacetGroupsExclusivity.cs</SourceClass></LS>
mění chování možností ve všech skupinách vybraných pomocí `filterBy`. Tento vztah neovlivňuje výstup dotazu.
Je na klientovi, aby zajistil, že na dané úrovni bude vybrána pouze jedna možnost. Pokud klient zadá více než jednu, systém se vrací k [systémovým výchozím hodnotám](#výchozí-pravidla-výpočtu-referencí) (logická OR uvnitř stejné skupiny, logická AND mezi různými skupinami).

[Statistiky dopadu](#3-úroveň-možnost-reference) jsou počítány pro situaci, kdy je vybrána pouze tato konkrétní možnost a žádná jiná ve stejné skupině / různých skupinách téže reference. Vybrané možnosti ostatních referencí a ostatní omezení `userFilter` zůstávají beze změny.

<Note type="info">

Protože tento operátor neovlivňuje skutečný výstup výsledné množiny, lze jej použít pouze pro výpočet dopadu, když chcete vidět efekt výběru pouze jedné možnosti na určité úrovni.

</Note>

Pro demonstraci efektu použijeme dotaz cílící na nějakou referenci (například `parameterValues`) a označíme některé její skupiny jako exkluzivní:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad exkluzivity skupin facetů](/documentation/user/en/query/requirements/examples/facet/facet-groups-exclusivity.evitaql)

</SourceCodeTabs>

| Výchozí chování                                      | Změněné chování                                    |
|------------------------------------------------------|----------------------------------------------------|
| ![Před](../../../en/query/requirements/assets/facet-exclusion-before.png "Před")    | ![Po](../../../en/query/requirements/assets/facet-exclusion-after.png "Po")       |

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek s exkluzivním chováním vztahu mezi možnostmi ve skupině

</NoteTitle>

Predikované výsledky v exkluzivních skupinách se liší od výchozího stavu vždy, když již existuje nějaký výběr. S exkluzivitou výběr možnosti ve skupině RAM neovlivňuje predikované počty — zůstávají shodné s případem bez výběru:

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
        Povinný argument určující výchozí chování vztahu pro možnosti v rámci stejné referenční skupiny.
        Výchozí logickou disjunkci (logické NEBO) můžete změnit na jinou hodnotu.
    </dd>
    <dt>argument:enum(DISJUNCTION|CONJUNCTION|NEGATION|EXCLUSIVITY)!</dt>
    <dd>
        Povinný argument určující výchozí chování vztahu pro možnosti mezi různými skupinami stejné reference.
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

        Efekt na [chování při vlastnictví fasety](../filtering/references.md#facet-having): entita je ve výsledku přítomna, pokud má alespoň jednu z vybraných možností na dané úrovni (v rámci stejné referenční skupiny / mezi různými skupinami).

        Efekt na [statistiky dopadu](#3-úroveň-možnost-reference): logické NEBO pravděpodobně rozšíří počet výsledků ve finální množině.
    </dd>
    <dt>CONJUNCTION</dt>
    <dd>
        Logické A.

        Efekt na [chování při vlastnictví fasety](../filtering/references.md#facet-having): entita je ve výsledku přítomna, pokud má všechny vybrané možnosti na dané úrovni (v rámci stejné referenční skupiny / mezi různými skupinami).

        Efekt na [statistiky dopadu](#3-úroveň-možnost-reference): logické A pravděpodobně sníží počet výsledků ve finální množině.
    </dd>
    <dt>NEGATION</dt>
    <dd>
        Logické A NE.

        Efekt na [chování při vlastnictví fasety](../filtering/references.md#facet-having): entita je ve výsledku přítomna, pokud nemá žádnou z vybraných možností na dané úrovni. Pokud druhý argument zůstává na systémové výchozí hodnotě, nezáleží na tom, zda je NEGATION nastaveno v rámci stejné referenční skupiny nebo mezi různými skupinami: podle [De Morganových zákonů](https://en.wikipedia.org/wiki/De_Morgan%27s_laws) je výsledek stejný (`!a && !b` je ekvivalentní `!(a || b)`).

        NEGATION v rámci stejné referenční skupiny má efekt pouze společně s CONJUNCTION nebo NEGATION mezi různými skupinami. Dotaz selže, pokud je druhý argument DISJUNCTION nebo EXCLUSIVITY, protože skupina je negována svým vztahem k ostatním skupinám, a s těmito operátory mezi nimi by nebylo možné žádnou možnost negovat. Nastavte NEGATION mezi skupinami místo toho.

        Efekt na [statistiky dopadu](#3-úroveň-možnost-reference): logické A NE pravděpodobně rozšíří počet výsledků, pokud entity obvykle obsahují pouze malou část všech možných možností.
    </dd>
    <dt>EXCLUSIVITY</dt>
    <dd>
        Speciální operátor určující, že na dané úrovni (v rámci stejné referenční skupiny / mezi různými skupinami) může být vybrána pouze jedna možnost. Užitečné pro vzájemně se vylučující reference.

        Efekt na [chování při vlastnictví fasety](../filtering/references.md#facet-having): žádný — je na klientovi, aby zajistil, že na dané úrovni bude vybrána pouze jedna možnost. Pokud klient poskytne více než jednu, systém se vrátí k systémovým výchozím hodnotám (logické NEBO v rámci stejné skupiny, logické A mezi různými skupinami).

        Efekt na [statistiky dopadu](#3-úroveň-možnost-reference): vypočítaný počet shod a dopad budou spočítány pro situaci, kdy je vybrána pouze tato konkrétní možnost a žádná jiná ve stejné skupině / v různých skupinách stejné reference. Vybrané možnosti ostatních referencí zůstávají.

        **Poznámka**: protože tento operátor neovlivňuje skutečný výstup výsledné množiny, lze jej použít pouze pro konkrétní výpočet dopadu, pokud chcete vidět dopad výběru pouze jedné možnosti na určité úrovni.
    </dd>
</dl>

<Note type="info">

Změna výchozích pravidel výpočtu souhrnu referencí je podobná konfiguraci vztahu každé jednotlivé skupiny pomocí dedikovaných požadavků:

- [Konjunkce skupin faset](#konjunkce-skupin-facetů)
- [Disjunkce skupin faset](#disjunkce-skupin-facetů)
- [Negace skupin faset](#negace-skupin-facetů)
- [Exkluzivita skupin faset](#exkluzivita-skupin-facetů)

Vztah, který některý z těchto požadavků nastaví pro skupinu na dané úrovni, má přednost před výchozími hodnotami nastavenými pomocí `facetCalculationRules`, které platí pouze pro skupiny, které žádný z nich na této úrovni nevybere. Pokud několik z nich vybere stejnou skupinu mezi různými skupinami, má přednost negace před disjunkcí, disjunkce před exkluzivitou a exkluzivita před konjunkcí. Výsledek dotazu i souhrn referencí řeší vztah stejným způsobem.

</Note>

Ukázkový dotaz, který mění výchozí pravidla výpočtu:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad změny výchozích pravidel výpočtu](/documentation/user/en/query/requirements/examples/facet/change-default-calculation-rules.evitaql)

</SourceCodeTabs>