---
title: Filtrování referencí
date: '11.5.2026'
perex: Filtrování referencí slouží k filtrování entit na základě jejich odkazů na jiné entity v katalogu nebo atributů specifikovaných v těchto vztazích.
author: Ing. Jan Novotný
proofreading: done
preferredLang: evitaql
translated: 'true'
commit: '1caae07d834ffb048038dae546f90e8a1bb42f2b'
---
## Reference having

```evitaql-syntax
referenceHaving(
    argument:string!,
    filterConstraint:any+
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        název [reference entity](../../use/schema.md#reference), na kterou se vztahují filtrační omezení ve druhém
        a dalších argumentech
    </dd>
    <dt>filterConstraint:any+</dt>
    <dd>
        jedno nebo více filtračních omezení, která musí splnit tatáž reference s názvem uvedeným v prvním argumentu
    </dd>
</dl>

Omezení <LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/ReferenceHaving.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Filter/ReferenceHaving.cs</SourceClass></LS>
vyloučí entity, u kterých žádná reference daného názvu nesplňuje všechna filtrační omezení. Můžete filtrovat přímo
podle atributů reference. Pokud chcete filtrovat podle atributů referencované entity, vložte filtr do
[`entityHaving`](#entity-having). Pro atributy skupinové entity spojené s referencí použijte
[`groupHaving`](#group-having). Omezení se chová podobně jako operátor SQL
[`EXISTS`](https://www.w3schools.com/sql/sql_exists.asp).

### Jak jsou vyhodnocovány vnořené podmínky

Každé omezení vnořené do `referenceHaving` popisuje **jednu referenci**. Entita vyhoví, pokud alespoň jedna její
reference daného názvu splní všechna tato omezení současně. Podobně jako u operátoru SQL `EXISTS` dotaz zjišťuje,
zda taková reference existuje.

Tento rozdíl se projeví, jakmile entita obsahuje více než jednu referenci se stejným názvem.
Představte si produkt se dvěma referencemi `relatedProducts` – jedna má `category` nastavenou na `alternativeProduct`
a druhá má `category` nastavenou na `sparePart`:

- Dotaz, v němž se `category` musí rovnat `alternativeProduct`, produkt vrátí, protože podmínku splní první reference.
- Dotaz, v němž se `category` **nesmí** rovnat `alternativeProduct`, produkt také vrátí. Podmínku splní druhá reference.

Oba dotazy mohou vrátit tentýž produkt, protože každý z nich ověřuje jinou referenci.

Všechna omezení spojená pomocí `and` musí splnit tatáž reference. Pokud jednu podmínku splní první reference
a druhou *jiná* reference, produkt oběma podmínkám najednou nevyhoví.
Stejně tak [`entityHaving`](#entity-having) a
[`groupHaving`](#group-having) popisují referencovanou entitu a skupinu téže jediné reference.

<Note type="warning">

**Negace uvnitř omezení se liší od negace okolo něj.** Protože každá vnořená podmínka popisuje jednu referenci,
negace uvnitř `referenceHaving` zjišťuje, zda **některá** reference podmínku nesplňuje.
Chcete-li zjistit, zda **žádná** reference podmínku nesplňuje, negujte celé omezení `referenceHaving`.

`referenceHaving("relatedProducts", not(attributeEquals("category", "alternativeProduct")))` odpovídá entitám,
které mají alespoň jeden související produkt jiného typu než alternativní produkt.

`not(referenceHaving("relatedProducts", attributeEquals("category", "alternativeProduct")))` odpovídá entitám,
které nemají žádný související produkt, který je alternativním produktem.

Entita může odpovídat oběma těmto dotazům, nebo žádnému z nich.

</Note>

Omezení `referenceHaving` si ukážeme na dotazu, který vyhledá produkty s alespoň jedním alternativním produktem.
Na alternativní produkty odkazuje reference `relatedProducts` entity `Product` s atributem
`category` nastaveným na `alternativeProduct`. Stejná reference může odkazovat i na jiné související produkty,
například náhradní díly. Proto ve filtru určujeme hodnotu atributu `category`.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Produkt s alespoň jednou referencí `relatedProducts` kategorie `alternativeProduct`](/documentation/user/en/query/filtering/examples/references/reference-having.evitaql)

</SourceCodeTabs>

Dotaz vrátí následující výsledek:

<Note type="info">

<NoteTitle toggles="true">

##### Produkty s alespoň jednou referencí `relatedProducts` kategorie `alternativeProduct`

</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Produkty s alespoň jednou referencí `relatedProducts` kategorie `alternativeProduct`](/documentation/user/en/query/filtering/examples/references/reference-having.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Produkty s alespoň jednou referencí `relatedProducts` kategorie `alternativeProduct`](/documentation/user/en/query/filtering/examples/references/reference-having.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Produkty s alespoň jednou referencí `relatedProducts` kategorie `alternativeProduct`](/documentation/user/en/query/filtering/examples/references/reference-having.rest.json.md)</MDInclude>

</LS>

</Note>

Pokud chcete najít produkty s alespoň jednou referencí na související produkt bez ohledu na hodnotu atributu
`category`, stačí jednodušší dotaz:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Produkt s alespoň jednou referencí `relatedProducts` jakékoliv kategorie](/documentation/user/en/query/filtering/examples/references/reference-having-any.evitaql)

</SourceCodeTabs>

Dotaz vrátí následující výsledek:

<Note type="info">

<NoteTitle toggles="true">

##### Produkty s alespoň jednou referencí `relatedProducts` jakékoliv kategorie

</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Produkty s alespoň jednou referencí `relatedProducts` jakékoliv kategorie](/documentation/user/en/query/filtering/examples/references/reference-having-any.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Produkty s alespoň jednou referencí `relatedProducts` jakékoliv kategorie](/documentation/user/en/query/filtering/examples/references/reference-having-any.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Produkty s alespoň jednou referencí `relatedProducts` jakékoliv kategorie](/documentation/user/en/query/filtering/examples/references/reference-having-any.rest.json.md)</MDInclude>

</LS>

</Note>

Často také potřebujete najít entity, které alespoň jednou odkazují na entitu s určitým primárním klíčem.
Následující dotaz například vyhledá produkty s referencí `brand` na značku s primárním klíčem `66465`:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Produkty odkazující na `brand` s konkrétním primárním klíčem](/documentation/user/en/query/filtering/examples/references/reference-having-exact-id.evitaql)

</SourceCodeTabs>

Dotaz vrátí následující výsledek:

<Note type="info">

<NoteTitle toggles="true">

##### Produkty s alespoň jednou referencí `relatedProducts` jakékoliv kategorie

</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Produkty odkazující na `brand` s konkrétním primárním klíčem](/documentation/user/en/query/filtering/examples/references/reference-having-exact-id.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Produkty odkazující na `brand` s konkrétním primárním klíčem](/documentation/user/en/query/filtering/examples/references/reference-having-exact-id.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Produkty odkazující na `brand` s konkrétním primárním klíčem](/documentation/user/en/query/filtering/examples/references/reference-having-exact-id.rest.json.md)</MDInclude>

</LS>

</Note>

## Entity having

```evitaql-syntax
entityHaving(
    filterConstraint:any+
)
```

<dl>
    <dt>filterConstraint:any+</dt>
    <dd>
        jedno nebo více filtračních omezení spojených logickým AND. Všechna musí splnit tatáž referencovaná entita,
        na kterou odkazuje některá z referencí určených nadřazeným omezením `referenceHaving`
    </dd>
</dl>

Omezení `entityHaving` filtruje podle atributů nebo jiných filtrovatelných vlastností referencované entity.
Používá se hlavně uvnitř omezení [`referenceHaving`](#reference-having) nebo [`facetHaving`](#facet-having), které určuje název reference na cílovou
entitu. Podmínky v `entityHaving` se vztahují právě na tuto entitu.
Pokud jich zadáte více, spojí se logickým AND. Použít můžete všechny druhy
[filtračních operátorů](../basics.md#filtrování).

V předchozím příkladu jsme hledali produkty odkazující na značku podle primárního klíče. Teď použijeme referenci
`brand` a vyhledáme produkty podle hodnoty atributu značky `code`:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Produkty odkazující na `brand` s kódem `apple`](/documentation/user/en/query/filtering/examples/references/entity-having.evitaql)

</SourceCodeTabs>

Dotaz vrátí následující výsledek:

<Note type="info">

<NoteTitle toggles="true">

##### Produkty s alespoň jednou referencí `relatedProducts` jakékoliv kategorie

</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Produkty odkazující na `brand` s kódem `apple`](/documentation/user/en/query/filtering/examples/references/entity-having.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Produkty odkazující na `brand` s kódem `apple`](/documentation/user/en/query/filtering/examples/references/entity-having.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Produkty odkazující na `brand` s kódem `apple`](/documentation/user/en/query/filtering/examples/references/entity-having.rest.json.md)</MDInclude>

</LS>

</Note>

## Group having

```evitaql-syntax
groupHaving(
    filterConstraint:any+
)
```

<dl>
    <dt>filterConstraint:any+</dt>
    <dd>
        jedno nebo více filtračních omezení spojených logickým AND. Všechna musí splnit tatáž skupinová entita
        jedné z referencí určených nadřazeným omezením `referenceHaving`
    </dd>
</dl>

Omezení <LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/GroupHaving.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Filter/GroupHaving.cs</SourceClass></LS>
filtruje podle atributů nebo jiných filtrovatelných vlastností **skupinové entity** spojené s referencí.
Používá se hlavně uvnitř omezení [`referenceHaving`](#reference-having) nebo [`facetHaving`](#facet-having), které určuje název reference.
Podmínky v `groupHaving` se vztahují na její skupinovou entitu, spojují se logickým AND a můžete v nich použít
všechny druhy
[filtračních operátorů](../basics.md#filtrování).

Reference musí mít nastavený typ skupiny a povolenou [indexovanou komponentu](../../use/schema.md#indexované-komponenty)
`REFERENCED_GROUP_ENTITY`.
Uvnitř `referenceHaving` můžete libovolně kombinovat následující tři způsoby filtrování téže reference:

| Filtrační omezení                 | Cílí na                                  |
|-----------------------------------|------------------------------------------|
| (bez kontejneru, přímo podle atributu) | atributy **reference**                |
| [`entityHaving`](#entity-having)  | atributy na **referencované entitě**     |
| `groupHaving`                     | atributy na **skupinové entitě**         |

V ukázkové datové sadě reference `parameterValues` odkazuje na entitu `ParameterValue` (například *RAM 16 GB*)
a do **skupiny** ji řadí entita `Parameter` (například *RAM paměť*). Pokud hledáte MacBooky, u kterých je uvedená
kapacita paměti RAM bez ohledu na její velikost, vybírejte referenci podle **skupiny**:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[MacBooky, jejichž reference `parameterValues` je seskupena parametrem *RAM paměť*](/documentation/user/en/query/filtering/examples/references/group-having.evitaql)

</SourceCodeTabs>

Omezení `groupHaving` vybírá na **úrovni skupiny**. Požadavek `referenceContentWithAttributes` při načítání
obsahu použije `entityHaving`, aby do výsledku zahrnul jen odpovídající hodnoty.
Pro dotaz s `groupHaving` je tato kombinace běžná. Dotaz vybere MacBooky s alespoň jednou referencí
`parameterValues`, jejíž skupinou je parametr `ram-memory`. U každého nalezeného MacBooku pak načte jen
hodnoty parametrů, jejichž kód začíná na `ram-memory`. V odpovědi tak uvidíte skutečnou velikost paměti bez
ostatních parametrů.

<Note type="info">

<NoteTitle toggles="true">

##### MacBooky s parametrem *RAM paměť*

</NoteTitle>

<LS to="e,j,c">

<MDInclude>[MacBooky, jejichž reference `parameterValues` je seskupena parametrem *RAM paměť*](/documentation/user/en/query/filtering/examples/references/group-having.evitaql.md)</MDInclude>

</LS>

</Note>

## Facet having

```evitaql-syntax
facetHaving(
    argument:string!,
    filterConstraint:any+
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        název [reference entity](../../use/schema.md#reference), na kterou se vztahují filtrační omezení ve druhém
        a dalších argumentech
    </dd>
    <dt>filterConstraint:any+</dt>
    <dd>
        jedno nebo více filtračních omezení, která určují fasetu (referenci), kterou musí mít entity ve výsledku
    </dd>
</dl>

Filtrační omezení <LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/FacetHaving.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Filter/FacetHaving.cs</SourceClass></LS>
obvykle patří do kontejneru [`userFilter`](behavioral.md#uživatelský-filtr) a odpovídá fasetě, podle níž uživatel
zúžil výsledky. Omezení `facetHaving` vybírá fasety (referencované entity) a vrací entity, které na ně odkazují,
podle vztahů mezi skupinami faset. Ve výchozím nastavení spojuje vybrané fasety v jedné skupině logickým OR
a skupiny logickým AND. Negovaná skupina vylučuje entity, které odkazují na její vybrané fasety (viz
[výchozí pravidla výpočtu referencí](../requirements/reference.md#výchozí-pravidla-výpočtu-referencí)). Spolu
s požadavkem [`referenceSummary`](../requirements/reference.md#souhrn-referencí) umožňuje správně vypočítat
statistiky faset i odhad dopadu jejich výběru.

<Note type="info">

<NoteTitle toggles="true">

##### Jak vnořená omezení vybírají fasetu
</NoteTitle>

Vnořená omezení `facetHaving` rozhodují o výběru celých faset. Tím se `facetHaving` liší od omezení
[`referenceHaving`](#reference-having), které vyhodnocuje vnořená omezení
[pro každou referenci zvlášť](#jak-jsou-vyhodnocovány-vnořené-podmínky).

Omezení podle atributu reference se vyhodnocuje společně nad všemi referencemi na fasetu napříč entitami.
`attributeEquals` vybere fasetu, pokud má alespoň jedna reference na ni požadovanou hodnotu. Omezení
`attributeIsNull` ji vybere, pokud žádná reference na fasetu daný atribut nemá. U referencí, které povolují
duplicity, se společně posuzují reference se stejnými reprezentativními hodnotami atributů. Entita vyhoví díky
vybrané fasetě bez ohledu na to, zda její vlastní reference splňuje omezení.

Vyhodnocování omezení po fasetách zajišťuje soulad se statistikami, které se také počítají pro každou fasetu zvlášť.
Použijte [`referenceHaving`](#reference-having), pokud omezení musí platit pro vlastní referenci entity.

Přímo vnořené omezení `entityLocaleEquals` ověřuje jazykové nastavení **vlastníka** reference. Například
`facetHaving('brand', entityLocaleEquals('cs'), entityPrimaryKeyInSet(1))` vyžaduje, aby produkt měl česká data
a odkazoval na značku 1. Se samotným `entityLocaleEquals('cs')` musí mít produkt česká data a odkazovat na
libovolnou fasetu reference `brand`. Uvnitř `or` a `not` je jazykové omezení běžnou logickou podmínkou. Další
větev téhož `or` tedy nijak neomezuje. Jazykové nastavení patří na úroveň vlastníka. Omezení `entityHaving`
a `groupHaving` vytvářejí samostatné úrovně entity, jejichž jazykové nastavení dědí jen jejich potomci.
Filtry `includingChildrenHaving` a `includingChildrenExcept` obdobně vytvářejí samostatnou úroveň podkategorie.
Jazykové nastavení v nich platí pro uzly hierarchie. Nastavení produktu nemění a nevyžaduje, aby produkt měl data
v daném jazyce.

Při výpočtu počtů faset a odhadu dopadu výběru fasety stále platí jazykové omezení vlastníka.

Pokud evitaDB typ referencované entity nespravuje, můžete fasety vybrat jen podle jejich primárních klíčů a atributů
reference. S vnořeným omezením `entityHaving` dotaz selže.

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Skupiny faset patří referencím
</NoteTitle>

Každá reference určuje vlastní skupinu fasety. Jeden produkt proto může na tutéž fasetu odkazovat ve skupině *A*,
jiný ve skupině *B* nebo bez skupiny. Vybraná faseta se v prohledávaných rozsazích započítá v každé skupině, ve
které na ni některé entity odkazují, a to vždy s entitami dané skupiny. Skupiny se pak kombinují podle stejných
pravidel jako u ostatních vybraných faset. Při výchozím nastavení samostatný výběr fasety referencované ve
skupinách *A* a *B* odpovídá jen entitám, které na ni odkazují v obou skupinách. V souhrnu referencí se taková
faseta objeví v každé své skupině. Záznam v každé skupině počítá entity, které na ni odkazují právě v této skupině,
ale všechny záznamy odhadují dopad téhož výběru. Pokud má faseta fungovat jako jediná volba, odkazujte na ni pouze
v jedné skupině.

Pokud na vybranou fasetu v prohledávaném rozsahu neodkazuje žádná entita, nemá od které reference převzít skupinu.
V tomto rozsahu tedy patří mezi fasety bez skupiny a neodpovídá žádné entitě. Při výchozí konjunkci mezi
skupinami proto vyprázdní výsledek, při disjunkci ho nezmění a při negaci nic nevyloučí. Vztahy skupiny, do
které faseta patří v jiném rozsahu, se nepoužijí. Pokud dotaz vybere fasetu společně pro více rozsahů, převezme
faseta skupiny ze všech rozsahů, kde na ni entity odkazují. Pokud stejný výběr vložíte do kontejnerů
[`inScope`](behavioral.md#v-rozsahu), vyhodnocuje se faseta v každém rozsahu podle jeho vlastních skupin. Oba dotazy
proto mohou vrátit různé entity.

Fasetu, na kterou v prohledávaném rozsahu neodkazuje žádná entita, může vybrat jen vnořený filtr složený z jediného
omezení `entityPrimaryKeyInSet`. Takto klient vybírá volby podle primárních klíčů. Ostatní vnořené filtry vybírají
pouze z faset, na které v daném rozsahu odkazují entity. Patří sem atributy reference, `entityHaving`, logické
kontejnery, množina primárních klíčů spolu s jiným omezením i filtr zahrnující potomky hierarchických faset.

</Note>

Použití omezení `facetHaving` uvnitř `userFilter` spolu s požadavkem `referenceSummary` si ukážeme na dotazu
na produkty z kategorie *e-readers* se souhrnem faset pro referenci `brand`. Uživatel už v příkladu zaškrtl
fasetu *amazon*:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad filtrování podle fasety](/documentation/user/en/query/filtering/examples/references/facet-having.evitaql)

</SourceCodeTabs>

Pokud dotaz obsahuje omezení `facetHaving` a příslušná faseta je ve statistikách označená jako `requested`,
vizualizace ji zobrazí jako zaškrtnutou. Statistiky ostatních voleb už zohledňují výběr fasety *amazon*, takže
se odhady dopadu změnily:

| Souhrn faset bez vybrané fasety | Souhrn faset po výběru fasety |
|----------------------------------------------------|-------------------------------------------------|
| ![Před výběrem fasety](../../../en/query/filtering/assets/facet-having-before.png "Before") | ![Po výběru fasety](../../../en/query/filtering/assets/facet-having-after.png "After") |

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek filtrování podle fasety

</NoteTitle>

Výstup souhrnu faset v JSON je dlouhý, proto ukazujeme jen zjednodušenou podobu. Vybraná faseta je zaškrtnutá
a odhady dopadu zohledňují její výběr:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.ReferenceSummary">[Výsledek filtrování podle fasety](/documentation/user/en/query/filtering/examples/references/facet-having.evitaql.string.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.referenceSummary">[Výsledek filtrování podle fasety](/documentation/user/en/query/filtering/examples/references/facet-having.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude sourceVariable="extraResults.referenceSummary">[Výsledek filtrování podle fasety](/documentation/user/en/query/filtering/examples/references/facet-having.rest.json.md)</MDInclude>

</LS>

</Note>

### Including children

```evitaql-syntax
includingChildren()
```

Filtrační omezení <LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/FacetIncludingChildren.java</SourceClass></LS>
můžete vložit jen do nadřazeného omezení `facetHaving`, které odkazuje na hierarchickou entitu.
Omezení automaticky zahrne všechny potomky každé entity, která vyhoví omezení `facetHaving`, jako kdyby
`facetHaving` tyto potomky vybíralo přímo.

Ukažme si tuto situaci na reálných datech. Představte si, že máte kategorii `Laptops` s podkategoriemi `Netbooks`,
`Ultrabooks` a dalšími:

![Výpis produktů v kategorii notebooků](../../../en/query/filtering/assets/laptops-category-listing.png "Laptops category listing")

Produkty mohou patřit do některé z podkategorií nebo přímo do kategorie `Laptops`, pokud se do žádné podkategorie
nehodí. V běžném souhrnu faset pro referenci `category` jsou všechny kategorie s odpovídajícími produkty na stejné
úrovni. Část souhrnu faset věnovanou kategoriím ale můžete zobrazit jako strom pomocí požadavku
[`hierarchy`](../requirements/hierarchy.md#hierarchie-reference). Když uživatel vybere kategorii, měly by se
automaticky vybrat i všechny její podkategorie. Výběr se pak má promítnout do odhadovaných
[statistik referencí](../requirements/reference.md#souhrn-pro-konkrétní-referenci).

K tomu můžete použít omezení `includingChildren` uvnitř omezení `facetHaving`. Příklad zahrnuje jen produkty
výrobce `ASUS`, aby souhrn faset nebyl příliš dlouhý:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad výběru fasety včetně potomků](/documentation/user/en/query/filtering/examples/references/facet-including-children.evitaql)

</SourceCodeTabs>

| Souhrn faset bez potomků vybrané fasety | Souhrn faset včetně potomků vybrané fasety |
|----------------------------------------------------------------|-------------------------------------------------------------|
| ![Před zahrnutím potomků](../../../en/query/filtering/assets/facet-including-children-before.png "Before") | ![Po zahrnutí potomků](../../../en/query/filtering/assets/facet-including-children-after.png "After") |

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek výběru fasety včetně potomků

</NoteTitle>

Výstup souhrnu faset v JSON je dlouhý, proto ukazujeme jen zjednodušenou podobu. Zaškrtnutá je faseta
`laptops`, kterou vybrala podmínka rovnosti, i všichni její potomci. Odhady dopadu se podle toho změnily:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.ReferenceSummary">[Výsledek výběru fasety včetně potomků](/documentation/user/en/query/filtering/examples/references/facet-including-children.evitaql.string.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.referenceSummary">[Výsledek výběru fasety včetně potomků](/documentation/user/en/query/filtering/examples/references/facet-including-children.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude sourceVariable="extraResults.referenceSummary">[Výsledek výběru fasety včetně potomků](/documentation/user/en/query/filtering/examples/references/facet-including-children.rest.json.md)</MDInclude>

</LS>

</Note>

### Including children having

```evitaql-syntax
includingChildrenHaving(
    filterConstraint:any+
)
```

<dl>
    <dt>filterConstraint:any+</dt>
    <dd>
        jedno nebo více filtračních omezení, která zužují výběr potomků zahrnutých do nadřazeného omezení `facetHaving`
    </dd>
</dl>

Filtrační omezení <LS to="e,j,r,g">
<SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/FacetIncludingChildren.java</SourceClass></LS>
je variantou [`includingChildren`](#including-children), která zužuje výběr potomků zahrnutých do nadřazeného omezení
`facetHaving`. Hodí se, pokud výběr potřebujete sladit s filtry v
[`referenceSummary`](../requirements/reference.md#souhrn-pro-konkrétní-referenci).

Filtr potomků může mít vlastní jazykové nastavení. Dotaz na produkty s anglickou lokalizací může například pomocí
`includingChildrenHaving(entityLocaleEquals('cs'))` zahrnout podkategorie s českou lokalizací. Pokud dotaz neurčí
jazykové nastavení produktů, nastavení potomků se na produkty nepřenese. Filtr lokalizovaného atributu podkategorie
bez vlastního jazykového nastavení převezme nastavení dotazu na produkty.

Omezení `includingChildrenHaving` si ukážeme opět na produktech výrobce `ASUS`, aby souhrn faset nebyl příliš dlouhý:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad výběru fasety s filtrem potomků](/documentation/user/en/query/filtering/examples/references/facet-including-children-having.evitaql)

</SourceCodeTabs>

| Souhrn faset se všemi potomky | Souhrn faset s potomky, kteří splňují filtr |
|-----------------------------------------------------------------------|----------------------------------------------------------------------|
| ![Před filtrováním potomků](../../../en/query/filtering/assets/facet-including-children-having-before.png "Before") | ![Po filtrování potomků](../../../en/query/filtering/assets/facet-including-children-having-after.png "After") |

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek výběru fasety s filtrem potomků

</NoteTitle>

Výstup souhrnu faset v JSON je dlouhý, proto ukazujeme jen zjednodušenou podobu. Zaškrtnutá je faseta
`laptops`, kterou vybrala podmínka rovnosti, i všichni její potomci, jejichž atribut `code` obsahuje řetězec
`books`. Odhady dopadu se podle toho změnily:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.ReferenceSummary">[Výsledek výběru fasety s filtrem potomků](/documentation/user/en/query/filtering/examples/references/facet-including-children-having.evitaql.string.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.referenceSummary">[Výsledek výběru fasety s filtrem potomků](/documentation/user/en/query/filtering/examples/references/facet-including-children-having.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude sourceVariable="extraResults.referenceSummary">[Výsledek výběru fasety s filtrem potomků](/documentation/user/en/query/filtering/examples/references/facet-including-children-having.rest.json.md)</MDInclude>

</LS>

</Note>

### Including children except

```evitaql-syntax
includingChildrenExcept(
    filterConstraint:any+
)
```

<dl>
    <dt>filterConstraint:any+</dt>
    <dd>
        jedno nebo více filtračních omezení, která z nadřazeného omezení `facetHaving` vylučují vybrané potomky
    </dd>
</dl>

Filtrační omezení <LS to="e,j,r,g">
<SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/FacetIncludingChildrenExcept.java</SourceClass></LS>
je variantou [`includingChildren`](#including-children) a funguje opačně než
[`includingChildrenHaving`](#including-children-having). Potomky splňující filtr vyloučí z nadřazeného omezení
`facetHaving`. Hodí se, pokud výběr potřebujete sladit s filtry v
[`referenceSummary`](../requirements/reference.md#souhrn-pro-konkrétní-referenci).

Omezení `includingChildrenExcept` můžete také kombinovat s omezením `includingChildrenHaving`.
V takovém případě evitaDB nejprve vyhodnotí `includingChildrenHaving` a potom na jeho výsledek použije
`includingChildrenExcept`. Druhé omezení tedy vyřazuje potomky z výběru podle `includingChildrenHaving`.

Jazykové nastavení vylučovacího filtru má vlastní úroveň podkategorie a řídí se stejným děděním jako
[`includingChildrenHaving`](#including-children-having). Například
`includingChildrenExcept(entityLocaleEquals('cs'))` vyloučí podkategorie s českou lokalizací a ponechá jazykové
nastavení produktu beze změny.

Omezení `includingChildrenExcept` si ukážeme opět na produktech výrobce `ASUS`, aby souhrn faset nebyl příliš dlouhý:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad výběru fasety s vyloučením potomků](/documentation/user/en/query/filtering/examples/references/facet-including-children-except.evitaql)

</SourceCodeTabs>

| Souhrn faset se všemi potomky | Souhrn faset po vyloučení potomků podle filtru |
|-----------------------------------------------------------------------|----------------------------------------------------------------------|
| ![Před vyloučením potomků](../../../en/query/filtering/assets/facet-including-children-except-before.png "Before") | ![Po vyloučení potomků](../../../en/query/filtering/assets/facet-including-children-except-after.png "After") |

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek výběru fasety s vyloučením potomků

</NoteTitle>

Výstup souhrnu faset v JSON je dlouhý, proto ukazujeme jen zjednodušenou podobu. Zaškrtnutá je faseta
`laptops`, kterou vybrala podmínka rovnosti, i všichni její potomci, jejichž atribut `code` neobsahuje řetězec
`books`. Odhady dopadu se podle toho změnily:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.ReferenceSummary">[Výsledek výběru fasety s vyloučením potomků](/documentation/user/en/query/filtering/examples/references/facet-including-children-except.evitaql.string.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.referenceSummary">[Výsledek výběru fasety s vyloučením potomků](/documentation/user/en/query/filtering/examples/references/facet-including-children-except.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude sourceVariable="extraResults.referenceSummary">[Výsledek výběru fasety s vyloučením potomků](/documentation/user/en/query/filtering/examples/references/facet-including-children-except.rest.json.md)</MDInclude>

</LS>

</Note>

## Histogram having

```evitaql-syntax
histogramHaving(
    argument:string!,
    argument:string?,
    argument:any?,
    argument:any?,
    filterConstraint:groupHaving?
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        název [reference entity](../../use/schema.md#reference), jejíž histogram má omezení zúžit
    </dd>
    <dt>argument:string?</dt>
    <dd>
        volitelný název histogramu v rámci reference. Pokud má reference právě jeden histogram, můžete název vynechat
        nebo předat `null` či prázdný řetězec
    </dd>
    <dt>argument:any?</dt>
    <dd>
        volitelná dolní mez rozsahu (`from`) včetně. Hodnota `null` ponechá rozsah směrem dolů neomezený
    </dd>
    <dt>argument:any?</dt>
    <dd>
        volitelná horní mez rozsahu (`to`) včetně. Hodnota `null` ponechá rozsah směrem nahoru neomezený.
        Nejméně jeden z argumentů `from` a `to` musí obsahovat hodnotu
    </dd>
    <dt>filterConstraint:groupHaving?</dt>
    <dd>
        nejvýše jedno omezení [`groupHaving`](#group-having), které vybírá **skupinovou** entitu pro příslušný slot
        histogramu (například parametr `height` v rámci reference `parameterValues`). U slotů bez skupiny omezení
        vynechte
    </dd>
</dl>

<Note type="warning">

**Primární klíč skupiny `0` je rezervovaný.** V celém subsystému referenčních histogramů označuje hodnota `0`
absenci skupiny. Platí to pro mapy rozsahů `histogramHaving`, klíče slotů histogramů se skupinou i bez ní
a objekt `ResolvedHistogramHaving`. evitaDB jinak přijímá od klienta libovolné primární klíče typu `int`,
včetně záporných. Klíč `0` ale **nesmíte** použít pro entitu, která může být **skupinou** některé reference
s histogramem. Pokud dotaz narazí na skutečnou skupinovou entitu s klíčem `0`, skončí interní chybou.
Pro takové entity použijte libovolné nenulové celé číslo (kladné nebo záporné).

</Note>

Omezení <LS to="e,j,r,g">
<SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/HistogramHaving.java</SourceClass></LS>
filtruje entity podle rozsahu `[from, to]` na referenci včetně obou mezí. Hodí se pro výběr rozsahu posuvníkem
nad **referencemi**. Příkladem je reference produktu `parameterValues` s jedním histogramem pro každý
parametr (`height`, `weight`, `depth`, …). Každé omezení `histogramHaving` určuje jednu
čtveřici `(referenceName, histogramName, groupSelector, [from, to])`.

Uvnitř kontejneru [`userFilter`](behavioral.md#uživatelský-filtr) hraje `histogramHaving` dvojí roli:

1. Stejně jako ostatní omezení v `userFilter` vstupuje do filtračního vzorce a zužuje výsledky podle zadaného rozsahu.
2. Nese **vybraný rozsah**, který se při výpočtu výchozího rozsahu atributových a referenčních histogramů obvykle
   vynechává. Pohyb jednoho posuvníku tak nezmění rozsah `[min, max]` ostatních posuvníků (viz
   [pravidlo pro vynechávání omezení stejné rodiny v uživatelském filtrování](behavioral.md#jak-userfilter-ovlivňuje-predikce)).

Mimo `userFilter` se `histogramHaving` chová stejně jako odpovídající omezení
[`referenceHaving`](#reference-having). Zúží výsledky a platí i při výpočtu výchozího rozsahu histogramu.

V obou případech rozsah určuje příznaky `requested` pro odpovídající referenční histogram.

### Vyjádření nezávislých rozsahů na stejné referenci

Dvě omezení `histogramHaving` na stejné úrovni uvnitř jednoho `userFilter` určují nezávislé rozsahy jednotlivých
histogramů, které se spojují logickým AND. Každý posuvník má vlastní čtveřici
`(histogramName, groupSelector, from, to)`. Příklad vybere z kategorie *e-readers* produkty s hmotností *200–400 g*
**a** tloušťkou *6–10 mm*. Oba posuvníky používají stejnou referenci `parameterValues` i stejný fyzický index
histogramu (`intervalParameterValues`). Omezení `groupHaving` vybírá **skupinu parametrů** a tím určuje, ke
kterému slotu (`weight` nebo `thickness`) se každé `histogramHaving` vztahuje. Požadavek
`referenceSummaryOfReferenceWithHistograms` v kontejneru `require()` vyžádá jeden úplný histogram pro každou skupinu
parametrů. Protože `histogramHaving` v `userFilter` nese uživatelem vybraný rozsah, rozsah `[min, max]` každého
posuvníku nadále odpovídá všem čtečkám v prohledávaném rozsahu, i když uživatel vybral užší interval:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Dvě omezení `histogramHaving` pro stejnou referenci](/documentation/user/en/query/filtering/examples/references/histogram-having.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Čtečky vyfiltrované podle hmotnosti a tloušťky

</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Dvě omezení `histogramHaving` pro stejnou referenci](/documentation/user/en/query/filtering/examples/references/histogram-having.evitaql.md)</MDInclude>

</LS>

</Note>