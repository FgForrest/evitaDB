---
title: Filtrování referencí
date: '11.5.2026'
perex: Filtrování referencí slouží k filtrování entit na základě jejich odkazů na jiné entity v katalogu nebo atributů specifikovaných v těchto vztazích.
author: Ing. Jan Novotný
proofreading: done
preferredLang: evitaql
translated: 'true'
commit: '3d21b4294f6d14152a267beab6f0488c1187e991'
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
        název [entity reference](../../use/schema.md#reference), která bude podrobena filtračním
        podmínkám ve druhém a následujících argumentech
    </dd>
    <dt>filterConstraint:any+</dt>
    <dd>
        jedna nebo více filtračních podmínek, které musí být splněny jednou z referencí s názvem
        uvedeným v prvním argumentu
    </dd>
</dl>

Omezení <LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/ReferenceHaving.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Filter/ReferenceHaving.cs</SourceClass></LS>
vylučuje entity, které nemají žádnou referenci daného názvu splňující sadu filtračních podmínek. Můžete zkoumat
buď atributy definované přímo na relaci, zabalit filtrační podmínku
do omezení [`entityHaving`](#entity-having) pro zkoumání atributů referencované entity,
nebo do omezení [`groupHaving`](#group-having) pro zkoumání atributů skupinové entity spojené
s referencí. Toto omezení je podobné
SQL operátoru [`EXISTS`](https://www.w3schools.com/sql/sql_exists.asp).

### Jak jsou vyhodnocovány vnořené podmínky

Každá podmínka vnořená do `referenceHaving` popisuje **jednu referenci**. Entita odpovídá, pokud alespoň jedna její reference
s daným názvem splňuje všechny tyto podmínky najednou. To je v praxi význam podobnosti se SQL operátorem `EXISTS`:
dotaz se ptá, zda taková reference existuje, nikoliv zda entita jako celek má danou vlastnost.

Tento rozdíl se projeví, jakmile entita obsahuje více než jednu referenci se stejným názvem.
Představte si produkt se dvěma referencemi `relatedProducts` – jedna má `category` nastavenou na `alternativeProduct`
a druhá na `sparePart`:

- podmínka vyžadující, aby `category` byla rovna `alternativeProduct`, odpovídá tomuto produktu, protože jeho první
  reference ji splňuje,
- podmínka vyžadující, aby `category` **nebyla** rovna `alternativeProduct`, ji také splňuje, protože jeho druhá
  reference tuto podmínku splňuje.

Obě odpovědi jsou správné. Tyto dva dotazy se ptají na různé reference téhož produktu, takže není v rozporu, že produkt
odpovídá oběma.

Stejné pravidlo platí pro podmínky kombinované pomocí `and` – všechny musí být splněny jednou a tou samou referencí.
Produkt, jehož první reference splňuje jednu podmínku a *jiná* reference splňuje druhou, neodpovídá jejich spojení.
Stejně tak [`entityHaving`](#entity-having) a
[`groupHaving`](#group-having) popisují referencovanou entitu a skupinu téže jediné reference.

<Note type="warning">

**Negace uvnitř omezení se liší od negace okolo něj.** Protože každá vnořená podmínka popisuje jednu referenci,
negace uvnitř `referenceHaving` zjišťuje, zda **některá** reference podmínku nesplňuje.
Chcete-li zjistit, zda **žádná** reference podmínku nesplňuje, negujte celé omezení `referenceHaving`.

`referenceHaving("relatedProducts", not(attributeEquals("category", "alternativeProduct")))` odpovídá entitám,
které mají alespoň jeden související produkt, který není alternativní produkt.

`not(referenceHaving("relatedProducts", attributeEquals("category", "alternativeProduct")))` odpovídá entitám,
které nemají žádný související produkt, který je alternativním produktem.

Entita může odpovídat oběma těmto dotazům, nebo žádnému z nich.

</Note>

Pro ukázku, jak omezení `referenceHaving` funguje, si dotazem vyhledáme produkty, které mají alespoň jeden alternativní
produkt. Alternativní produkty jsou uloženy v referenci `relatedProducts` na entitě `Product` a mají atribut
`category` nastavený na `alternativeProduct`. Mohou existovat i jiné typy souvisejících produktů než alternativní,
například náhradní díly atd. – proto je třeba ve filtrační podmínce specifikovat atribut `category`.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Produkt s alespoň jednou referencí `relatedProducts` kategorie `alternativeProduct`](/documentation/user/en/query/filtering/examples/references/reference-having.evitaql)

</SourceCodeTabs>

Vrací následující výsledek:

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

Pokud bychom chtěli dotazovat produkty, které mají alespoň jednu referenci na související produkt jakéhokoliv typu
`category`, můžeme použít následující zjednodušený dotaz:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Produkt s alespoň jednou referencí `relatedProducts` jakékoliv kategorie](/documentation/user/en/query/filtering/examples/references/reference-having-any.evitaql)

</SourceCodeTabs>

Který vrací následující výsledek:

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

Dalším často používaným případem je dotazování entit, které mají alespoň jednu referenci na jinou entitu s určitým
primárním klíčem. Například chceme vyhledat produkty, které souvisejí se značkou `brand` s primárním klíčem `66465`.
To lze provést následujícím dotazem:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Produkty odkazující na `brand` s konkrétním primárním klíčem](/documentation/user/en/query/filtering/examples/references/reference-having-exact-id.evitaql)

</SourceCodeTabs>

Který vrací následující výsledek:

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
        jedna nebo více filtračních podmínek spojených logickým AND, které musí být všechny splněny stejnou
        cílovou referencovanou entitou jakékoliv zdrojové entity reference určené nadřazeným omezením `referenceHaving`
    </dd>
</dl>

Omezení `entityHaving` slouží ke zkoumání atributů nebo jiných filtrovatelných vlastností referencované entity.
Lze jej použít pouze uvnitř omezení [`referenceHaving`](#reference-having), které určuje název entity reference,
identifikující cílovou entitu, na kterou se mají vztahovat filtrační omezení v `entityHaving`.
Více podmínek je spojeno logickým AND. Filtrační podmínky pro entitu mohou využívat celou škálu
[filtračních operátorů](../basics.md#filtrování).

Použijme předchozí příklad a dotazujme produkty, které souvisejí se značkou `brand` s konkrétním atributem `code`:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Produkty odkazující na `brand` s kódem `apple`](/documentation/user/en/query/filtering/examples/references/entity-having.evitaql)

</SourceCodeTabs>

Který vrací následující výsledek:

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
        jedna nebo více filtračních podmínek spojených logickým AND, které musí být všechny splněny stejnou
        skupinovou entitou jakékoliv zdrojové entity reference určené nadřazeným omezením `referenceHaving`
    </dd>
</dl>

Omezení <LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/GroupHaving.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Filter/GroupHaving.cs</SourceClass></LS>
slouží ke zkoumání atributů nebo jiných filtrovatelných vlastností **skupinové entity** spojené s referencí.
Lze jej použít pouze uvnitř omezení [`referenceHaving`](#reference-having), které určuje název entity reference,
jejíž skupinová entita je podrobena filtračním omezením v `groupHaving`. Filtrační podmínky pro skupinovou entitu
jsou spojeny logickým AND a mohou využívat celou škálu
[filtračních operátorů](../basics.md#filtrování).

Toto omezení vyžaduje, aby reference byla nakonfigurována s typem skupiny a aby měla povolenou komponentu
`REFERENCED_GROUP_ENTITY` [indexované komponenty](../../use/schema.md#indexované-komponenty).
Tři sourozenecká omezení cílí na různé "vrstvy" jedné reference a mohou být libovolně kombinována uvnitř `referenceHaving`:

| Filtrační omezení                 | Cílí na                                  |
|-----------------------------------|------------------------------------------|
| (bez obalu, prostý atribut…)      | atributy na **referenční relaci**        |
| [`entityHaving`](#entity-having)  | atributy na **referencované entitě**     |
| `groupHaving`                     | atributy na **skupinové entitě**         |

V demo datasetu reference `parameterValues` ukazuje na entitu `ParameterValue` (např. *RAM 16 GB*) a je
**seskupena** entitou `Parameter` (např. *RAM paměť*). Chcete-li najít MacBooky, které vůbec vystavují parametr
*RAM paměť* – bez ohledu na to, kolik paměti mají – vybíráte referenci podle **skupiny**, nikoliv podle jednotlivých
hodnot parametru:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[MacBooky, jejichž reference `parameterValues` je seskupena parametrem *RAM paměť*](/documentation/user/en/query/filtering/examples/references/group-having.evitaql)

</SourceCodeTabs>

Všimněte si, jak `groupHaving` filtruje na **úrovni skupiny**, zatímco sourozenecký filtr `referenceContentWithAttributes`
na úrovni fetch používá `entityHaving` k promítnutí odpovídajících individuálních hodnot zpět do výsledku.
Tato dvojice – *"vybrat podle skupiny, promítnout podle entity"* – je typickým tvarem dotazu s `groupHaving`:
příklad zužuje výsledek na MacBooky, které mají alespoň jednu referenci `parameterValues`, jejíž skupinová entita je
parametr `ram-memory`, a pak pro každý přeživší MacBook načte pouze ty hodnoty parametru, jejichž vlastní kód začíná
na `ram-memory` (takže odpověď ukáže skutečnou velikost paměti bez výpisu všech ostatních parametrů, které produkt nabízí).

<Note type="info">

<NoteTitle toggles="true">

##### MacBooky vystavující skupinu parametrů *RAM paměť*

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
        název [entity reference](../../use/schema.md#reference), která bude podrobena filtračním
        omezením ve druhém a následujících argumentech
    </dd>
    <dt>filterConstraint:any*</dt>
    <dd>
        žádné nebo více filtračních omezení, která určují facet (referenci), která musí být přítomna na entitách
        ve výsledné množině
    </dd>
</dl>

Filtrační omezení <LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/FacetHaving.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Filter/FacetHaving.cs</SourceClass></LS>
je obvykle umístěno uvnitř kontejneru omezení [`userFilter`](behavioral.md#uživatelský-filtr) a reprezentuje požadavek uživatele
zúžit výslednou množinu podle určitého facetu. Omezení `facetHaving` vybírá facety —
referencované entity — a vrací entity, které je referencují, kombinované podle vztahů skupin facetů:
ve výchozím nastavení jsou vybrané facety jedné skupiny kombinovány logickým OR a skupiny logickým AND, a negovaná
skupina vylučuje entity, které referencují její vybrané facety (viz
[výchozí pravidla výpočtu referencí](../requirements/reference.md#výchozí-pravidla-výpočtu-referencí)). Funguje
ve spojení s požadavkem [`referenceSummary`](../requirements/reference.md#souhrn-referencí) pro správný výpočet
statistik facetů a predikcí dopadů.

<Note type="info">

<NoteTitle toggles="true">

##### Jak vnořená omezení vybírají facet
</NoteTitle>

Vnořená omezení `facetHaving` rozhodují, které facety jsou vybrány, nikoliv které reference odpovídají. Zde se
`facetHaving` liší od [`referenceHaving`](#reference-having), jehož vnořená omezení jsou
[vyhodnocována vůči každé jednotlivé referenci](#jak-jsou-vyhodnocovány-vnořené-podmínky).

Omezení na atribut reference je vyhodnoceno nad všemi referencemi směřujícími na facet dohromady, napříč
entitami, které je drží. `attributeEquals` vybere facet, pokud alespoň jedna reference na něj nese hodnotu,
a `attributeIsNull` vybere facet, pokud žádná z referencí na něj nenese atribut (pro referenci, která dovoluje
duplikáty, jsou reference se stejnými reprezentativními hodnotami atributů sdruženy). Entita je
spárována přes vybraný facet bez ohledu na to, zda její vlastní reference splňuje omezení.

Čtení omezení po facetu udržuje výsledek konzistentní se statistikami facetů, které se počítají po facetu.
Použijte [`referenceHaving`](#reference-having), pokud omezení musí platit pro vlastní referenci entity.

Přímé `entityLocaleEquals` testuje **vlastníka** reference. Například
`facetHaving('brand', entityLocaleEquals('cs'), entityPrimaryKeyInSet(1))` vyžaduje, aby produkt měl česká data
a referencoval značku 1. Pouze s `entityLocaleEquals('cs')` musí produkt mít česká data a referencovat libovolný
facet `brand`. Pod `or` a `not` si list locale zachovává svůj booleovský význam: neomezuje sourozeneckou větev
`or`. Locale je názor na úrovni vlastníka; `entityHaving` a `groupHaving` zakládají nezávislé úrovně entity,
jejichž názory proudí pouze dolů ke svým dětem. Filtry `includingChildrenHaving` a
`includingChildrenExcept` také zakládají úroveň podkategorie: locale uvnitř nich platí pro uzly hierarchie,
ponechává locale produktu nezměněné a nevyžaduje, aby produkt držel toto locale.

Počty facetů a predikce dopadů zachovávají podmínku locale vlastníka při vyhodnocování výběru facetu.

Pokud typ referencované entity není spravován evitaDB, lze facety vybírat pouze podle jejich primárních klíčů a
podle atributů reference, a vnořené `entityHaving` způsobí selhání dotazu.

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Skupiny facetů patří referencím
</NoteTitle>

Skupina facetu je vlastností reference, nikoli facetu: každá reference uvádí svou vlastní skupinu, takže jeden
facet může být referencován pod několika skupinami — jeden produkt ho referencuje ve skupině *A*, jiný ve skupině *B*
nebo bez skupiny. Vybraný facet se účastní každé skupiny, pod kterou je referencován v prohledávaných scopech, pokaždé
s entitami, které ho referencují pod touto skupinou, a tyto skupiny jsou kombinovány podle jejich vztahů jako skupiny
jakéhokoliv jiného vybraného facetu. S výchozími vztahy facet referencovaný ve skupinách *A* a *B* vybraný samostatně
odpovídá pouze entitám, které ho referencují v obou skupinách. Souhrn referencí uvádí takový facet v každé z jeho skupin:
každý z těchto záznamů počítá entity, které facet referencují pod jeho vlastní skupinou, a dopad každého záznamu
predikuje stejný výběr. Pokud má facet fungovat jako jediná volba, referencujte ho pod jedinou skupinou.

Vybraný facet, který žádná entita v prohledávaném scope nereferencuje, nemá referenci, ze které by převzal skupinu,
takže je facetu bez skupiny v daném scope. Neodpovídá žádné entitě a řídí se vztahy facetů bez skupiny: s výchozí
konjunkcí mezi skupinami vyprázdní výsledek, s disjunkcí nic nezmění a s negací nic nevyloučí. Vztahy skupiny,
kterou má facet v jiném scope, se neuplatní. Pokud dotaz přes více scopů vybere facet jednou pro všechny, facet
převezme skupiny každého scope, který ho referencuje. Pokud je stejný výběr umístěn do kontejnerů [`inScope`](behavioral.md#in-scope),
každý scope skládá facet podle svých vlastních skupin, takže dva dotazy mohou vrátit různé entity.

Pouze vnořený filtr složený přesně z jednoho `entityPrimaryKeyInSet` — způsob, jakým klient vybírá možnosti podle
jejich primárních klíčů — vybere facet, který prohledávaný scope nereferencuje. Jakýkoli jiný vnořený filtr (atributy
reference, `entityHaving`, logické kontejnery, množina primárních klíčů vedle jiného omezení, nebo filtr včetně
dětí hierarchických facetů) vybírá pouze mezi facety, které prohledávaný scope referencuje.

</Note>

Pro ukázku spolupráce mezi omezením `facetHaving` uvnitř `userFilter` a požadavkem `referenceSummary`
si dotazem vyžádejme produkty v kategorii *e-readers* a požadujme souhrn facetů pro referenci `brand`.
Zároveň si představme, že uživatel již zaškrtl facet *amazon*:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad facet having](/documentation/user/en/query/filtering/examples/references/facet-having.evitaql)

</SourceCodeTabs>

Jak vidíte, když je v dotazu detekováno omezení `facetHaving` a odpovídající výsledek statistik facetů je
označen jako `requested`, náš vizualizátor zvolí zobrazit facet jako zaškrtnutý. Statistiky ostatních možností
facetu odrážejí skutečnost, že uživatel již zaškrtl možnost facetu *amazon* a predikovaná čísla se podle toho
změnila:

| Souhrn facetů bez požadavku na facet              | Souhrn facetů po požadavku na facet             |
|----------------------------------------------------|-------------------------------------------------|
| ![Before](../../../en/query/filtering/assets/facet-having-before.png "Before") | ![After](../../../en/query/filtering/assets/facet-having-after.png "After") |

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek filtračního omezení facet having

</NoteTitle>

Protože JSON souhrnu facetů je poměrně dlouhý a ne příliš přehledný, ukážeme v této dokumentaci pouze zjednodušenou
verzi výsledku souhrnu facetů. Jak vidíte, vybraný facet je zaškrtnutý a predikovaná čísla se podle toho změnila:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.ReferenceSummary">[Výsledek filtračního omezení facet having](/documentation/user/en/query/filtering/examples/references/facet-having.evitaql.string.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.referenceSummary">[Výsledek filtračního omezení facet having](/documentation/user/en/query/filtering/examples/references/facet-having.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude sourceVariable="extraResults.referenceSummary">[Výsledek filtračního omezení facet having](/documentation/user/en/query/filtering/examples/references/facet-having.rest.json.md)</MDInclude>

</LS>

</Note>

### Including children

```evitaql-syntax
includingChildren()
```

Filtrační omezení <LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/FacetIncludingChildren.java</SourceClass></LS>
lze umístit pouze do nadřazeného omezení `facetHaving` a pouze pokud nadřazené omezení odkazuje na hierarchickou entitu.
Toto omezení automaticky propaguje všechny podřízené entity jakékoliv entity, která odpovídá omezení `facetHaving`,
do tohoto nadřazeného omezení, jako by `facetHaving` obsahoval děti přímo.

Ukažme si tuto situaci na reálných datech. Představte si, že máte kategorii `Laptops` s podkategoriemi `Netbooks`,
`Ultrabooks` a dalšími:

![Laptops category listing](../../../en/query/filtering/assets/laptops-category-listing.png "Laptops category listing")

Produkty mohou být přiřazeny k některé z těchto podkategorií, nebo přímo ke kategorii `Laptops` (pokud neodpovídají
žádné z podkategorií). Pokud byste vygenerovali souhrn facetů pro referenci `category`, získali byste všechny kategorie
s odpovídajícími produkty na stejné úrovni. Můžete však chtít zobrazit část souhrnu facetů pro kategorii jako strom
pomocí požadavku [`hierarchy`](../requirements/hierarchy.md#hierarchie-reference). Když uživatel vybere jednu z
možností kategorie, měly by se automaticky vybrat i všechny podkategorie a také změnit predikované
[statistiky referencí](../requirements/reference.md#souhrn-referenčního-souhrnu) podle toho.

K tomu můžete použít omezení `includingChildren` uvnitř omezení `facetHaving`. Dotaz je také omezen na produkty
výrobce `ASUS`, aby souhrn facetů nebyl příliš dlouhý:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad facet including children](/documentation/user/en/query/filtering/examples/references/facet-including-children.evitaql)

</SourceCodeTabs>

| Souhrn facetů bez požadavku na including children             | Souhrn facetů po požadavku na facet including children      |
|----------------------------------------------------------------|-------------------------------------------------------------|
| ![Before](../../../en/query/filtering/assets/facet-including-children-before.png "Before") | ![After](../../../en/query/filtering/assets/facet-including-children-after.png "After") |

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek filtračního omezení facet having including children

</NoteTitle>

Protože JSON souhrnu facetů je poměrně dlouhý a ne příliš přehledný, ukážeme v této dokumentaci pouze zjednodušenou
verzi výsledku souhrnu facetů. Jak vidíte, nejen facet `laptops` odpovídající funkci equals je zaškrtnutý,
ale také všechny jeho děti. Predikovaná čísla se podle toho změnila:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.ReferenceSummary">[Výsledek facet having including children](/documentation/user/en/query/filtering/examples/references/facet-including-children.evitaql.string.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.referenceSummary">[Výsledek facet having including children](/documentation/user/en/query/filtering/examples/references/facet-including-children.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude sourceVariable="extraResults.referenceSummary">[Výsledek facet having including children](/documentation/user/en/query/filtering/examples/references/facet-including-children.rest.json.md)</MDInclude>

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
        jedno nebo více filtračních omezení, která dále zužují podřízené entity, které budou zahrnuty
        do nadřazeného omezení `facetHaving`
    </dd>
</dl>

Filtrační omezení <LS to="e,j,r,g">
<SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/FacetIncludingChildren.java</SourceClass></LS>
je specializací [`includingChildren`](#including-children), která vám umožňuje omezit
podřízené entity, které jsou zahrnuty do nadřazeného omezení `facetHaving`. To může být užitečné, pokud používáte
filtry v [`referenceSummary`](../requirements/reference.md#souhrn-referenčního-souhrnu) a vaše logika výběru
je potřebuje zohlednit.

Filtr pro děti řeší své vlastní locale. Například dotaz na produkty v angličtině může použít
`includingChildrenHaving(entityLocaleEquals('cs'))` pro zahrnutí českých podkategorií při vracení anglických produktů.
Bez locale produktu toto locale děti ponechá produkty bez locale. Lokalizovaný filtr atributu podkategorie bez
vlastního locale dědí locale dotazu na produkty.

Pro lepší pochopení, jak omezení `includingChildrenHaving` funguje, se podívejme na příklad (dotaz je také
omezen na produkty výrobce `ASUS`, aby souhrn facetů nebyl příliš dlouhý):

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad facet including children having](/documentation/user/en/query/filtering/examples/references/facet-including-children-having.evitaql)

</SourceCodeTabs>

| Souhrn facetů se standardním požadavkem including children              | Souhrn facetů s omezeným facet including children having requested |
|-----------------------------------------------------------------------|----------------------------------------------------------------------|
| ![Before](../../../en/query/filtering/assets/facet-including-children-having-before.png "Before") | ![After](../../../en/query/filtering/assets/facet-including-children-having-after.png "After")   |

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek filtračního omezení facet having including children having

</NoteTitle>

Protože JSON souhrnu facetů je poměrně dlouhý a ne příliš přehledný, ukážeme v této dokumentaci pouze zjednodušenou
verzi výsledku souhrnu facetů. Jak vidíte, nejen facet `laptops` odpovídající funkci equals je zaškrtnutý,
ale také všechny jeho děti, jejichž atribut `code` obsahuje řetězec `books`. Predikovaná čísla se podle toho změnila:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.ReferenceSummary">[Výsledek facet having including children having](/documentation/user/en/query/filtering/examples/references/facet-including-children-having.evitaql.string.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.referenceSummary">[Výsledek facet having including children having](/documentation/user/en/query/filtering/examples/references/facet-including-children-having.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude sourceVariable="extraResults.referenceSummary">[Výsledek facet having including children having](/documentation/user/en/query/filtering/examples/references/facet-including-children-having.rest.json.md)</MDInclude>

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
        jedno nebo více filtračních omezení, která vylučují konkrétní podřízené entity z toho, aby byly zahrnuty
        do nadřazeného omezení `facetHaving`
    </dd>
</dl>

Filtrační omezení <LS to="e,j,r,g">
<SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/FacetIncludingChildrenExcept.java</SourceClass></LS>
je specializací [`includingChildren`](#including-children) a přesným opakem
[`includingChildrenHaving`](#including-children-having),
která vám umožňuje vyloučit odpovídající podřízené entity z toho, aby byly zahrnuty do nadřazeného omezení `facetHaving`.
To může být užitečné, pokud používáte filtry v
[`referenceSummary`](../requirements/reference.md#souhrn-referenčního-souhrnu) a vaše logika výběru je potřebuje
zohlednit.

Omezení `includingChildrenExcept` můžete také kombinovat s omezením `includingChildrenHaving`.
V tomto případě je nejprve vyhodnoceno omezení `includingChildrenHaving` a omezení `includingChildrenExcept`
je aplikováno na výsledek omezení `includingChildrenHaving`.

Vylučovací filtr má svou vlastní úroveň locale podkategorie, se stejným děděním jako
[`includingChildrenHaving`](#including-children-having). Například
`includingChildrenExcept(entityLocaleEquals('cs'))` vyloučí české podkategorie, aniž by změnil locale produktu.

Pro lepší pochopení, jak omezení `includingChildrenExcept` funguje, se podívejme na příklad (dotaz je také
omezen na produkty výrobce `ASUS`, aby souhrn facetů nebyl příliš dlouhý):

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad facet including children except](/documentation/user/en/query/filtering/examples/references/facet-including-children-except.evitaql)

</SourceCodeTabs>

| Souhrn facetů se standardním požadavkem including children              | Souhrn facetů s omezeným facet including children except requested |
|-----------------------------------------------------------------------|----------------------------------------------------------------------|
| ![Before](../../../en/query/filtering/assets/facet-including-children-except-before.png "Before") | ![After](../../../en/query/filtering/assets/facet-including-children-except-after.png "After")   |

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek filtračního omezení facet except including children except

</NoteTitle>

Protože JSON souhrnu facetů je poměrně dlouhý a ne příliš přehledný, ukážeme v této dokumentaci pouze zjednodušenou
verzi výsledku souhrnu facetů. Jak vidíte, nejen facet `laptops` odpovídající funkci equals je zaškrtnutý,
ale také všechny jeho děti, jejichž atribut `code` neobsahuje řetězec `books`. Predikovaná čísla se podle toho změnila:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.ReferenceSummary">[Výsledek facet except including children except](/documentation/user/en/query/filtering/examples/references/facet-including-children-except.evitaql.string.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.referenceSummary">[Výsledek facet except including children except](/documentation/user/en/query/filtering/examples/references/facet-including-children-except.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude sourceVariable="extraResults.referenceSummary">[Výsledek facet except including children except](/documentation/user/en/query/filtering/examples/references/facet-including-children-except.rest.json.md)</MDInclude>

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
        název [entity reference](../../use/schema.md#reference), která hostuje histogram, který má být zúžen
    </dd>
    <dt>argument:string?</dt>
    <dd>
        volitelný název histogramu v rámci reference; může být vynechán (nebo předán jako `null` / prázdný řetězec),
        pokud reference hostuje právě jeden histogram
    </dd>
    <dt>argument:any?</dt>
    <dd>
        volitelná inkluzivní dolní mez (`from`) rozsahu; `null` ponechá rozsah otevřený směrem dolů
    </dd>
    <dt>argument:any?</dt>
    <dd>
        volitelná inkluzivní horní mez (`to`) rozsahu; `null` ponechá rozsah otevřený směrem nahoru;
        alespoň jedna z hodnot `from` / `to` musí být nenulová
    </dd>
    <dt>filterConstraint:groupHaving?</dt>
    <dd>
        volitelné jediné omezení [`groupHaving`](#group-having) vybírající **skupinovou** entitu pro slot skupinového
        histogramu (například "parametr `height`" v rámci reference `parameterValues`); vynecháno pro
        neskupinové sloty
    </dd>
</dl>

<Note type="warning">

**Primární klíč skupiny `0` je rezervován.** Referenční histogramy používají hodnotu `0` jako rezervovaný sentinel
bez skupiny v celém subsystému (v mapách rozsahů `histogramHaving`, v klíči slotu skupinového vs. neskupinového histogramu
a v nosiči `ResolvedHistogramHaving`). Protože evitaDB přijímá klientem dodané primární klíče libovolné hodnoty `int`
(včetně záporných), **nesmíte** použít `0` jako primární klíč pro žádnou entitu, která se může objevit jako **skupina**
reference hostující histogram. Skutečná skupinová entita s PK `0` bude při dotazu odmítnuta s interní chybou.
Pro takové entity použijte libovolné nenulové celé číslo (kladné nebo záporné).

</Note>

Omezení <LS to="e,j,r,g">
<SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/HistogramHaving.java</SourceClass></LS>
filtruje entity podle inkluzivního rozsahu `[from, to]` na referenci. Použijte jej pro výběr rozsahu pomocí posuvníku
na **referencích** — například reference produktu `parameterValues`, která hostuje jeden
histogram na každý parametr (`height`, `weight`, `depth`, …). Jedno `histogramHaving` identifikuje jednu
čtveřici `(referenceName, histogramName, groupSelector, [from, to])`.

Uvnitř kontejneru [`userFilter`](behavioral.md#uživatelský-filtr) hraje `histogramHaving` dvojí roli:

1. aplikuje se na filtrační formuli jako jakékoliv jiné dítě `userFilter` — výsledná množina je zúžena podle rozsahu;
2. jako **nosič rozsahu** je obvykle odtržen od baseline atributových a referenčních histogramů, takže pohyb jednoho
   posuvníku ponechá rozsah `[min, max]` sourozeneckých posuvníků nedotčený (viz
   [pravidlo peel-by-family v behaviorálním filtrování](behavioral.md#jak-userfilter-ovlivňuje-predikce)).

Mimo `userFilter` se `histogramHaving` chová jako ekvivalentní přepis [`referenceHaving`](#reference-having) —
zúží výslednou množinu a neúčastní se relaxace baseline histogramu.

V obou případech rozsah určuje příznaky `requested` pro odpovídající referenční histogram.

### Vyjádření nezávislých rozsahů na stejné referenci

Dva sourozenci `histogramHaving` uvnitř jednoho `userFilter` vyjadřují nezávislé rozsahy na úrovni jednotlivých
histogramů, které jsou kombinovány logickým AND — každý posuvník má svou vlastní čtveřici
`(histogramName, groupSelector, from, to)`. Příklad níže zužuje kategorii *e-readers* na produkty, které zároveň
spadají do váhového intervalu *200–400 g* **a** tloušťkového intervalu *6–10 mm*. Oba posuvníky ukazují na stejnou
referenci `parameterValues` a stejný fyzický index histogramu (`intervalParameterValues`); **výběr skupiny** —
`groupHaving` proti entitě skupiny parametrů — určuje evitaDB, ke kterému slotu (`weight` vs. `thickness`) se
každé `histogramHaving` vztahuje. Sourozenecký `referenceSummaryOfReferenceWithHistograms` v `require()` pak žádá
server o výpočet jednoho plného histogramu na každou skupinu parametrů, a protože `histogramHaving` je registrován
jako *nosič rozsahu* uvnitř `userFilter`, rozsah `[min, max]` každého posuvníku zůstává na rozsahu všech *e-readers*
v prohledávaném scope, místo aby se zúžil na aktuální rozsah uživatele:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Dva sourozenci `histogramHaving` na stejné referenci](/documentation/user/en/query/filtering/examples/references/histogram-having.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### E-readery zúžené nezávislými posuvníky váhy a tloušťky

</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Dva sourozenci `histogramHaving` na stejné referenci](/documentation/user/en/query/filtering/examples/references/histogram-having.evitaql.md)</MDInclude>

</LS>

</Note>