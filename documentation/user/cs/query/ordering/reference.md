---
title: Řazení referencí / podle atributu reference
perex: Můžete řadit entity podle atributů na referencích a také můžete řadit načtené referencované entity podle jejich atributů nebo podle atributů referencí, které na ně ukazují. Přestože se jedná o zásadně odlišné scénáře, oba jsou popsány v této sekci.
date: '25.6.2023'
author: Ing. Jan Novotný
proofreading: needed
preferredLang: evitaql
translated: 'true'
commit: '1caae07d834ffb048038dae546f90e8a1bb42f2b'
---
## Reference property

```evitaql-syntax
referenceProperty(
    argument:string!
    constraint:(traverseByEntityProperty|pickFirstByEntityProperty)?,
    constraint:orderingConstraint+
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        povinný název reference, podle jejíhož atributu se řadí
    </dd>
    <dt>constraint:(traverseByEntityProperty|pickFirstByEntityProperty)?</dt>
    <dd>
        volitelné omezení určující způsob řazení entit. Podrobnosti popisují omezení
        [`pickFirstByEntityProperty`](#pick-first-by-entity-property) a [`traverseByEntityProperty`](#traverse-by-entity-property)
    </dd>
    <dt>constraint:orderingConstraint+</dt>
    <dd>
        jedno nebo více [omezení řazení](comparable.md), která určují řazení podle atributu reference
    </dd>
</dl>

<Note type="info">

<NoteTitle toggles="false">

##### `referenceProperty` platí v požadavku `referenceContent` implicitně

</NoteTitle>

V klauzuli `orderBy` uvnitř požadavku [`referenceContent`](../requirements/fetching.md#obsah-referencí)
platí omezení `referenceProperty` implicitně, takže ho nesmíte uvádět znovu. Všechna omezení řazení podle atributů
v `referenceContent` se automaticky vztahují na atributy reference, pokud nepoužijete kontejner [`entityProperty`](#entity-property).

`ReferencedEntityPredecessor` deklarovaný přímo na referenci řadí reference vlastníka podle řetězce tvořeného jeho
referenčními řádky. Pořadí určuje celý řetězec ještě před filtrováním referencí a stránkováním. Chcete-li načíst reference
v tomto pořadí,
použijte `referenceContent(..., orderBy(attributeNatural(...)))`. Podle seznamu referencí jednoho vlastníka
nelze pomocí `referenceProperty` řadit samotné vlastníky.

`ReferencedEntityPredecessor`, který zdědí reflektovaná reference, se v jednom rozsahu řídí řetězcem `Predecessor`
původní reference.
Pokud použijete `scope(LIVE, ARCHIVED)` a zděděné řazení podle řetězce neomezíte na jediný rozsah, dotaz skončí chybou
`Chain sort cannot be executed in multiple scopes (LIVE, ARCHIVED) simultaneously.` Obalte řazení do `inScope`,
například `orderBy(inScope(LIVE, attributeNatural('position')))`.

</Note>

Řazení podle atributů reference je méně běžné než řazení podle atributů entity. Hodí se třeba tehdy,
když chcete entity v kategorii nebo skupině seřadit podle priority či pořadí v daném vztahu.

Chcete-li seřadit produkty ze skupiny „sale“ podle atributu `orderInGroup` na referenci, použijte
následující dotaz:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Dotaz na produkty ve skupině „sale“ seřazené podle řetězce předchůdců](/documentation/user/en/query/ordering/examples/reference/reference-attribute-natural.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Produkty ve skupině „sale“ seřazené podle řetězce předchůdců
</NoteTitle>

V příkladu má produkt nejvýše jednu referenci na entitu skupiny. Dotaz vrátí pouze produkty s referencí
na skupinu „sale“. Všechny tyto reference obsahují atribut `orderInGroup`, protože jeho hodnota nesmí být null.
Výsledek tohoto jednoduchého dotazu lze snadno předvídat:

<LS to="e,j,c">

<MDInclude>[Produkty ve skupině „sale“ seřazené podle řetězce předchůdců](/documentation/user/en/query/ordering/examples/reference/reference-attribute-natural.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Produkty ve skupině „sale“ seřazené podle řetězce předchůdců](/documentation/user/en/query/ordering/examples/reference/reference-attribute-natural.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Produkty ve skupině „sale“ seřazené podle řetězce předchůdců](/documentation/user/en/query/ordering/examples/reference/reference-attribute-natural.rest.json.md)</MDInclude>

</LS>

</Note>

<Note type="warning">

<NoteTitle toggles="false">

##### Řazení referencí 1:N

</NoteTitle>

Při řazení podle atributu reference s kardinalitou 1:N může v relační databázi dojít k násobení řádků.
V evitaDB pracujete s entitami, takže násobení řádků řešit nemusíte. Výběr reference pro řazení závisí na tom,
zda je referencovaná entita hierarchická.

Rozdělme si to na dva případy:

**Nehirarchická entita**

Pokud vrácená entita odkazuje na více nehierarchických entit, evitaDB pro řazení vybere referenci s nejnižším
primárním klíčem referencované entity z těch referencí, které mají hodnotu pro řazení.
To je stejné, jako kdybyste použili omezení [`pickFirstByEntityProperty`](#pick-first-by-entity-property)
v kontejneru `referenceProperty`:

```evitaql
pickFirstByEntityProperty(   
    primaryKeyNatural(ASC),   
)
```

**Hierarchická entita**

Pokud vrácená entita odkazuje na více **hierarchických** entit, evitaDB pro řazení vybere referenci,
která má hodnotu pro řazení a ukazuje na uzel nejblíže kořeni filtrované části hierarchie.

Představte si, že vypisujete produkty z kategorie a řadíte je podle atributu `orderInCategory` na referenci
na kategorii. V odpovědi nejprve dostanete produkty přímo z této kategorie, seřazené podle `orderInCategory`.
Pak následují produkty z první podkategorie a další podle pořadí ve stromu kategorií. Stejně funguje omezení
[`traverseByEntityProperty`](#traverse-by-entity-property) v kontejneru `referenceProperty`:

```evitaql
traverseByEntityProperty(  
    DEPTH_FIRST,  
    primaryKeyNatural(ASC),    
)
```

**Poznámka:**

Chování můžete upravit omezením `pickFirstByEntityProperty` nebo `traverseByEntityProperty` v kontejneru
`referenceProperty`. Omezení `traverseByEntityProperty` můžete použít i pro nehierarchické entity a pro reference
s kardinalitou 1:1. Řadí nejprve podle vlastnosti referencované entity a pak podle vlastnosti samotné reference.
Podrobnosti i příklady najdete u omezení [`traverseByEntityProperty`](#traverse-by-entity-property).

</Note>

## Pick first by entity property

```evitaql-syntax
pickFirstByEntityProperty(
    constraint:orderingConstraint+
)
```

<dl>
    <dt>constraint:orderingConstraint+</dt>
    <dd>
        jedno nebo více [omezení řazení](comparable.md), která určují pořadí referencí pro výběr první použitelné
        reference dané entity, podle níž řadí `referenceProperty`
    </dd>
</dl>

Omezení řazení `pickFirstByEntityProperty` lze použít pouze v rámci omezení řazení [`referenceProperty`](#reference-property).
Smysl má pouze u referencí s kardinalitou 1:N, ačkoli evitaDB kardinalitu při vyhodnocování dotazu nekontroluje.
Omezení určuje, v jakém pořadí se procházejí reference dané entity při výběru první použitelné reference
pro řazení pomocí `referenceProperty`.

evitaDB vybírá referenci pro řazení entity podle těchto pravidel:

1. Reference entity se procházejí v pořadí podle omezení `pickFirstByEntityProperty`. Pokud omezení neuvedete,
   řadí se vzestupně podle primárního klíče referencované entity. Pokud kardinalita umožňuje odkazovat na tutéž
   entitu vícekrát, pořadí těchto referencí určí hodnoty jejich reprezentativních atributů.
2. Vybere se první reference, která má hodnotu pro řazení. Reference bez hodnoty se přeskočí. Entita, která
   žádnou takovou referenci nemá, přijde až za všechny seřazené entity. O její pozici rozhodne další omezení řazení.
3. Omezení [`referenceHaving`](../filtering/references.md#reference-having) zaměřené na stejnou referenci rozhoduje,
   které entity dotaz vrátí. Výběr jejich referencí pro řazení ovlivní až filtr hierarchie. Omezení
   [`hierarchyWithin`](../filtering/hierarchy.md#hierarchywithin) nebo
   [`hierarchyWithinRoot`](../filtering/hierarchy.md#hierarchywithinroot) na řazené referenci se řídí stejnými
   pravidly pro rozsahy, modifikátory a filtrační kontejnery jako [řazení při procházení hierarchie](#zařazování-entit-do-bloků).
   Reference mimo takto vymezenou část se při výběru první reference s hodnotou přeskočí.
4. Při shodě hodnot vybraných referencí určuje pořadí primární klíč entity ve stejném směru jako při řazení
   podle atributu (vzestupně nebo sestupně).

Tato pravidla platí pro atributy, jejichž hodnoty lze vzájemně porovnávat. Atributy typu
[`Predecessor`](../../use/data-types.md#predecessor) tvoří řetězce vlastníků zvlášť pro každou referencovanou entitu.
Řadit je lze po jednotlivých referencovaných entitách, stejně jako to dělá omezení
[`traverseByEntityProperty`](#traverse-by-entity-property).

<Note type="info">

<NoteTitle toggles="true">

##### Řetězce a přesné řazení při výběru první reference

</NoteTitle>

Pokud neuvedete `pickFirstByEntityProperty` a řadíte podle atributu s řetězcem, pořadí řetězců určují
nejprve referencované entity a pak hodnoty reprezentativních atributů referencí na stejnou entitu.
Při shodě reprezentativních hodnot má řetězec živých entit přednost před řetězcem archivovaných.

[`attributeSetExact`](constant.md#přesné-pořadí-hodnot-atributů-entit) při výběru první reference a
[`attributeSetInFilter`](constant.md#přesné-pořadí-hodnot-atributů-entit-použité-ve-filtru) uvnitř jakéhokoli řazení
referencí fungují pouze tehdy, když dotaz zúží řazenou referenci na jedinou referencovanou entitu, například filtrováním
pomocí `referenceHaving`. Jinak dotaz skončí chybou, která upozorní, že je potřeba právě jeden index.
Přesné řazení po blocích [`traverseByEntityProperty`](#zařazování-entit-do-bloků) takové omezení nemá.

</Note>

Rozšiřme předchozí příklad o produkty, které odkazují jak na skupinu „sale“, tak na „new“:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Dotaz na produkty ve skupinách „sale“ nebo „new“ seřazené podle řetězce předchůdců](/documentation/user/en/query/ordering/examples/reference/reference-attribute-natural-multiple.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Produkty ve skupinách „sale“ nebo „new“ seřazené podle řetězce předchůdců
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Produkty ve skupinách „sale“ nebo „new“ seřazené podle řetězce předchůdců](/documentation/user/en/query/ordering/examples/reference/reference-attribute-natural-multiple.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Produkty ve skupinách „sale“ nebo „new“ seřazené podle řetězce předchůdců](/documentation/user/en/query/ordering/examples/reference/reference-attribute-natural-multiple.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Produkty ve skupinách „sale“ nebo „new“ seřazené podle řetězce předchůdců](/documentation/user/en/query/ordering/examples/reference/reference-attribute-natural-multiple.rest.json.md)</MDInclude>

</LS>

</Note>

Výsledek začne produkty ze skupiny „new“, která má nejnižší primární klíč. Potom následují produkty ze skupiny
„sale“. Pořadí produktů v každé skupině určuje atribut `orderInGroup`. Jde o běžné chování u referencí
na nehierarchické entity.

Pořadí skupin můžeme zadat přímo pomocí omezení `pickFirstByEntityProperty`. Pokud například chceme
vypsat nejprve produkty ze skupiny „sale“, použijeme
následující dotaz:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Dotaz na produkty ve skupinách „sale“ nebo „new“ řazené podle řetězce předchůdců, s výslovně určeným pořadím skupin](/documentation/user/en/query/ordering/examples/reference/reference-attribute-natural-multiple-explicit.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Produkty ze skupin „sale“ a „new“ podle řetězce předchůdců a zadaného pořadí skupin
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Produkty ze skupin „sale“ a „new“ podle řetězce předchůdců a zadaného pořadí skupin](/documentation/user/en/query/ordering/examples/reference/reference-attribute-natural-multiple-explicit.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Produkty ze skupin „sale“ a „new“ podle řetězce předchůdců a zadaného pořadí skupin](/documentation/user/en/query/ordering/examples/reference/reference-attribute-natural-multiple-explicit.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Produkty ze skupin „sale“ a „new“ podle řetězce předchůdců a zadaného pořadí skupin](/documentation/user/en/query/ordering/examples/reference/reference-attribute-natural-multiple-explicit.rest.json.md)</MDInclude>

</LS>

Pokud je produkt v obou skupinách, pro řazení má přednost skupina „sale“. Pořadí můžete přizpůsobit
dalšími omezeními řazení.

</Note>

## Traverse by entity property

```evitaql-syntax
traverseByEntityProperty(
    argument:enum(DEPTH_FIRST|BREADTH_FIRST)?,
    constraint:orderingConstraint+
)
```

<dl>
    <dt>argument:enum(DEPTH_FIRST|BREADTH_FIRST)?</dt>
    <dd>
        volitelný argument určující režim procházení referencí. Výchozí hodnota je `DEPTH_FIRST`
    </dd>
    <dt>constraint:orderingConstraint+</dt>
    <dd>
        jedno nebo více [omezení řazení](comparable.md), která mění pořadí procházení referencí řazené entity
        před použitím omezení `referenceProperty`
    </dd>
</dl>

Omezení řazení `traverseByEntityProperty` lze použít pouze s omezením [`referenceProperty`](#reference-property).
Vrácené entity řadí nejprve podle entit, na které odkazují, a teprve poté podle hodnoty vlastnosti reference.
Pokud je referencovaná entita hierarchická, můžete určit, zda se hierarchie prochází
[do hloubky](https://en.wikipedia.org/wiki/Depth-first_search) nebo [do šířky](https://en.wikipedia.org/wiki/Breadth-first_search).

### Zařazování entit do bloků

Výsledek si představte jako posloupnost *bloků*, po jednom pro každou referencovanou entitu. Můžete určit jak pořadí
bloků, tak pořadí entit uvnitř nich:

- **Pořadí bloků** odpovídá pořadí referencovaných entit. Řadí je omezení uvnitř
  `traverseByEntityProperty`, například podle primárního klíče nebo atributu referencované entity.
  V hierarchii režim procházení také určuje, zda se na potomky uzlu přejde hned po něm
  (`DEPTH_FIRST`), nebo až po všech uzlech jeho úrovně (`BREADTH_FIRST`).
- **Pořadí uvnitř bloku** určuje omezení řazení, které v `referenceProperty` následuje za
  `traverseByEntityProperty`. Obvykle řadí podle atributu reference, například `orderInCategory`.
  Při shodě rozhodne primární klíč entity ve stejném směru řazení.

Dotaz vrátí každou entitu jen jednou, i když odkazuje na více entit. Zařadí ji do **prvního bloku, ve kterém má
referenci s hodnotou pro řazení**. Pokud reference hodnotu nemá, může se entita zařadit v některém z dalších bloků.
Entity, které se nezařadí do žádného bloku, následují až za nimi. Jejich pořadí určuje další omezení řazení v dotazu.

Pouze hierarchický filtr omezuje, které referencované entity dostanou blok:

- Pokud dotaz filtruje podle [`hierarchyWithin`](../filtering/hierarchy.md#hierarchywithin) nebo
  [`hierarchyWithinRoot`](../filtering/hierarchy.md#hierarchywithinroot) na stejné referenci, blok dostanou pouze entity
  z filtrované části hierarchie. Produkt se pak řadí v rámci podstromu vybrané kategorie, i když
  patří také do kategorie, která je ve stromu dříve.
- Bez takového filtru dostane blok každá referencovaná entita. Zejména
  [`referenceHaving`](../filtering/references.md#reference-having) vybírá jen entity, které dotaz vrátí.
  Entita se může zařadit i podle reference na entitu, kterou filtr nevyžadoval.

Entita může také odkazovat na *stejnou* entitu vícekrát, pokud kardinalita reference umožňuje duplikáty.
Všechny tyto reference patří do jednoho bloku. Pro řazení se použije jediná, která má mezi referencemi s hodnotou
pro řazení nejnižší hodnoty [reprezentativních atributů](../../use/schema.md#kardinalita-referencí).
O výběru rozhodují data. Pokud chcete použít konkrétní referenci, nastavte atribut pro řazení pouze na ní.

Následující příklady ukazují každé z těchto pravidel na několika produktech v tomto stromu kategorií, kde primární klíče
kategorií jsou v závorkách:

```
Accessories (1)
├── Cables (2)
└── Cases (3)
Phones (4)
```

Není-li uvedeno jinak, příklady řadí podle `orderInCategory`, což je atribut reference `categories`:

```evitaql
orderBy(
    referenceProperty(
        "categories",
        traverseByEntityProperty(DEPTH_FIRST, entityPrimaryKeyNatural(ASC)),
        attributeNatural("orderInCategory", ASC)
    )
)
```

<Note type="info">

<NoteTitle toggles="true">

##### Pořadí bloků u entit ve více kategoriích

</NoteTitle>

| Produkt | `orderInCategory` jeho referencí |
|---------|----------------------------------|
| A       | Cables: 2                        |
| B       | Accessories: 1, Phones: 1        |
| C       | Cables: 1, Phones: 2             |
| D       | Phones: 3                        |

S `DEPTH_FIRST` následují bloky v pořadí Accessories, Cables, Cases, Phones:

- Do bloku *Accessories* se zařadí B.
- Do bloku *Cables* se zařadí C (1) a pak A (2).
- Blok *Cases* zůstane prázdný.
- Do bloku *Phones* se zařadí D. B a C také odkazují na Phones, ale už jsou v dřívějších blocích.

Výsledek je **B, C, A, D**.

S `BREADTH_FIRST` jsou první kořenové kategorie. Pořadí bloků je Accessories, Phones, Cables, Cases.
Do bloku *Phones* se teď C (2) a D (3) zařadí dříve, než přijde na řadu *Cables*. Výsledek je **B, C, D, A**.
Stejná data dají jiný výsledek, protože se změnilo pořadí bloků.

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Reference bez hodnoty pro řazení

</NoteTitle>

| Produkt | `orderInCategory` jeho referencí |
|---------|----------------------------------|
| A       | Cables: 1                        |
| E       | Cables: *(žádná)*, Phones: 2     |
| F       | Cases: *(žádná)*                 |

Za omezením řazení podle reference je v dotazu ještě řazení podle primárního klíče:
`orderBy(referenceProperty("categories", ...), entityPrimaryKeyNatural(ASC))`.

- Do bloku *Cables* se zařadí A. E také odkazuje na Cables, ale tato reference nemá `orderInCategory`,
  takže se E zatím nezařadí.
- Do bloku *Phones* se E zařadí podle své druhé reference.
- F nemá referenci s hodnotou pro řazení. Objeví se až za všemi bloky, kde pořadí určuje primární klíč.

Výsledek je **A, E, F**.

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Omezení bloků hierarchickým filtrem a chování `referenceHaving`

</NoteTitle>

| Produkt | `orderInCategory` jeho referencí |
|---------|----------------------------------|
| G       | Cables: 1, Cases: 3              |
| H       | Cases: 2                         |

Chcete vypsat produkty z kategorie *Cases* podle jejich pořadí v této kategorii.

S `filterBy(hierarchyWithin("categories", entityPrimaryKeyInSet(3)))` vznikne blok pouze pro *Cases*.
Nejprve se do něj zařadí H (2) a pak G (3), takže výsledek je **H, G**.

S `filterBy(referenceHaving("categories", entityPrimaryKeyInSet(3)))` dotaz vrátí stejné dva produkty, ale blok
vznikne pro každou kategorii. Do dřívějšího bloku *Cables* se zařadí G podle své reference na Cables. Do bloku
*Cases* se zařadí H. Výsledek je **G, H**, protože G se řadí podle pozice v jiné než vyžádané kategorii.
Chcete-li řadit produkty jedné kategorie podle pořadí v této kategorii, filtrujte podle `hierarchyWithin`.

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Více referencí na stejnou entitu

</NoteTitle>

Zde produkt odkazuje na skupinu *Sale* přes referenci `groups`, jejíž kardinalita umožňuje duplikáty. Její
reprezentativní atribut `channel` rozlišuje reference a dotaz řadí podle `orderInGroup`:

```evitaql
orderBy(
    referenceProperty(
        "groups",
        traverseByEntityProperty(entityPrimaryKeyNatural(ASC)),
        attributeNatural("orderInGroup", ASC)
    )
)
```

| Produkt | Reference na *Sale* (`channel`: `orderInGroup`) |
|---------|-------------------------------------------------|
| K       | `app`: 5, `web`: 1                              |
| L       | `web`: 2                                        |
| M       | `app`: *(žádná)*, `web`: 3                      |

evitaDB prochází reference produktu na *Sale* v pořadí podle hodnoty `channel`, takže `app` předchází `web`.
Použije první referenci s hodnotou `orderInGroup`:

- K se řadí podle hodnoty 5 z reference `app`. Reference `web` s hodnotou 1 se nepoužije.
- L se řadí podle hodnoty 2.
- Reference `app` produktu M nemá hodnotu, takže se M řadí podle hodnoty 3 z reference `web`.

Výsledek je **L, M, K**. Pokud mají rozhodovat reference `web`, nastavte `orderInGroup` pouze na nich.

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Podrobná pravidla řazení

</NoteTitle>

*Vlastník* je entita, kterou dotaz vrátí. *Řádek* je jedna z jejích referencí a *cíl* je entita, na kterou tato
reference ukazuje. Stejná pravidla platí při procházení indexů i při řazení předem načtených entit. Platí také
pro stránky výsledků, které zasahují do více bloků.

1. Filtrovaná hierarchie omezuje procházení. [`hierarchyWithin`](../filtering/hierarchy.md#hierarchywithin) nebo
   [`hierarchyWithinRoot`](../filtering/hierarchy.md#hierarchywithinroot) na řazené referenci určuje výslednou
   množinu uzlů se zohledněním [`excluding`](../filtering/hierarchy.md#excluding),
   [`excludingRoot`](../filtering/hierarchy.md#excludingroot), [`having`](../filtering/hierarchy.md#having),
   [`anyHaving`](../filtering/hierarchy.md#anyhaving) a
   [`directRelation`](../filtering/hierarchy.md#directrelation). U reference zahrnuje
   `hierarchyWithin(..., directRelation())` i samotné nadřazené uzly. Od [`filterBy`](../basics.md#filtrování)
   smí cesta k omezení vést pouze přes [`and`](../filtering/logical.md#and),
   [`inScope`](../filtering/behavioral.md#v-rozsahu) nebo [`userFilter`](../filtering/behavioral.md#uživatelský-filtr);
   omezení pod [`or`](../filtering/logical.md#or) nebo [`not`](../filtering/logical.md#not) neomezují
   procházení. Omezení uvnitř `inScope` platí pouze pro daný rozsah. Ostatní rozsahy může zúžit jejich vlastní
   omezení. U více hierarchických omezení spojených logickou spojkou AND se množiny uzlů sjednotí, protože každé
   omezení může splnit jiný řádek. Bez odpovídajícího hierarchického omezení se bere v úvahu každý cíl,
   na který vedou reference ve zpracovávaných rozsazích. [`referenceHaving`](../filtering/references.md#reference-having)
   vybírá vlastníky. Procházení nezužuje ani toto omezení, ani [`facetHaving`](../filtering/references.md#facet-having).
2. Na každý cíl připadá jeden blok. Obsahuje všechny řádky odkazující na tento cíl ze zpracovávaných rozsahů
   bez ohledu na jejich reprezentativní atributy. Omezení řazení [`inScope`](behavioral.md#in-scope) přenechá
   vlastníky z jiných rozsahů dalšímu omezení řazení. Každý cíl se prochází ve stromu hierarchie svého rozsahu,
   i když jeho vlastníci patří do jiného rozsahu. Přednost má živý strom před archivním. Vnořené řazení cílů
   pracuje se všemi navštívenými cíli včetně předků potřebných k průchodu hierarchií.
3. V každém bloku zastupuje vlastníka první z jeho řádků odkazujících na daný cíl, který má hodnotu pro řazení.
   Tyto řádky evitaDB prochází vzestupně podle hodnot reprezentativních atributů a řádky bez hodnoty pro řazení
   přeskočí. Vlastníky seřadí podle hodnot pro řazení z vybraných řádků, při shodě podle primárního klíče vlastníka
   ve stejném směru řazení. Podle těchto pravidel sloučí i vlastníky z různých rozsahů.
   Pro [`entityPrimaryKeyNatural`](comparable.md#přirozené-řazení-podle-primárního-klíče) mají všichni vlastníci v bloku stejný primární
   klíč cíle, takže jejich vlastní primární klíče určují pořadí v požadovaném směru.
4. Pokud žádný řádek vlastníka nemá hodnotu pro dané vnořené omezení řazení, rozhodne další vnořené omezení
   v bloku. Stejně se postupuje u vlastníka mimo rozsah kontejneru `inScope`, který toto omezení obsahuje, nebo
   u vlastníka z rozsahu bez indexu pro daný [složený atribut pro řazení](../../use/schema.md#složené-atributy-pro-řazení).
   Pokud ho nezařadí žádné vnořené omezení, přijde na řadu v dalších blocích. Vlastníka zařazeného do bloku
   dotaz vrátí jen jednou. Pro vlastníky mimo všechny bloky rozhodne další omezení řazení po procházení.
   Stejná pravidla platí i v bloku s jediným vlastníkem.
5. [`attributeSetExact`](constant.md#přesné-pořadí-hodnot-atributů-entit) funguje blok po bloku. Používá první
   řádek s hodnotou podle pravidla 3, i když jeho hodnota v seznamu není a hodnota z pozdějšího řádku v něm je.
   Hodnoty ze seznamu mají přednost a řadí se podle něj. Při shodě rozhoduje primární klíč vlastníka vzestupně.
   S hodnotou mimo seznam nebo bez hodnoty vlastník přejde k dalšímu vnořenému omezení, případně do pozdějších
   bloků. Pokud atribut nemá v celém bloku žádnou hodnotu, tento blok nikoho nezařadí.
6. Řetězce [`Predecessor`](../../use/data-types.md#predecessor) zachovávají své pořadí v rámci každého bloku.
   Pokud do bloku přispívají řetězce řádků s různými hodnotami reprezentativních atributů, vlastníka zastupuje
   první řádek, podle něhož ho lze v řetězci zařadit. Nižší hodnoty reprezentativních atributů mají přednost
   a při shodě má živý řetězec přednost před archivním.

</Note>

V následujícím příkladu vypíšeme produkty v kategorii „Accessories“ podle atributu `orderInCategory`
na referenci na kategorii:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Dotaz na produkty v kategorii „Accessories“ seřazené podle řetězce předchůdců](/documentation/user/en/query/ordering/examples/reference/reference-attribute-natural-hierarchy.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Produkty v kategorii „Accessories“ seřazené podle řetězce předchůdců

</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Produkty v kategorii „Accessories“ seřazené podle řetězce předchůdců](/documentation/user/en/query/ordering/examples/reference/reference-attribute-natural-hierarchy.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Produkty v kategorii „Accessories“ seřazené podle řetězce předchůdců](/documentation/user/en/query/ordering/examples/reference/reference-attribute-natural-hierarchy.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Produkty v kategorii „Accessories“ seřazené podle řetězce předchůdců](/documentation/user/en/query/ordering/examples/reference/reference-attribute-natural-hierarchy.rest.json.md)</MDInclude>

</LS>

Ve výsledku budou nejprve produkty v kategorii *Accessories*, seřazené sestupně podle `orderInCategory`.
Pak následují produkty z kategorie *Christmas electronics*, prvního potomka kategorie *Accessories* s nejnižším
primárním klíčem. Dále je na řadě *Smart wearable*, kam přímo nepatří žádný produkt, za ní její první
podkategorie *Bands* a tak dále.
Pořadí odpovídá pořadí kategorií na následujícím obrázku:

![dynamic-tree.png](../../../en/query/requirements/assets/dynamic-tree.png)

Pokud produkt patří do kategorií **Christmas** electronics i **Smart wearable**, dotaz ho vrátí jen jednou.
V tomto dotazu procházíme hierarchii podle primárního klíče kategorie.

</Note>

V dalším příkladu opět vypíšeme produkty z kategorie *Accessories* podle atributu `orderInCategory`
na referenci na kategorii. Hierarchii tentokrát projdeme [do šířky](https://en.wikipedia.org/wiki/Breadth-first_search).
Na každé úrovni nejprve seřadíme kategorie podle jejich atributu `order`:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Produkty podle pořadí v kategoriích procházených do šířky](/documentation/user/en/query/ordering/examples/reference/reference-traverse-by.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek řazení produktů při procházení kategorií do šířky
</NoteTitle>

<LS to="e,j">

<MDInclude sourceVariable="recordData">[Výsledek řazení produktů při procházení kategorií do šířky](/documentation/user/en/query/ordering/examples/reference/reference-traverse-by.evitaql.json.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Výsledek řazení produktů při procházení kategorií do šířky](/documentation/user/en/query/ordering/examples/reference/reference-traverse-by.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Výsledek řazení produktů při procházení kategorií do šířky](/documentation/user/en/query/ordering/examples/reference/reference-traverse-by.rest.json.md)</MDInclude>

</LS>

Pořadí entit i referencí v hierarchii tak můžete přizpůsobit svým potřebám.

</Note>

## Entity property

```evitaql-syntax
entityProperty(
    constraint:orderingConstraint+
)
```

<dl>
    <dt>constraint:orderingConstraint+</dt>
    <dd>
        jedno nebo více [omezení řazení](comparable.md), která určují řazení podle atributů referencované entity
    </dd>
</dl>

Omezení řazení `entityProperty` lze použít pouze v požadavku [`referenceContent`](../requirements/fetching.md#obsah-referencí).
Přepíná řazení z atributů samotné reference na atributy referencované entity.

Pokud má například entita `Product` více referencí na entity `ParameterValue`, můžete je seřadit
podle atributu `order` nebo `name` entity `ParameterValue`:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Dotaz na produkt s hodnotami parametrů seřazenými podle názvu](/documentation/user/en/query/ordering/examples/reference/entity-property.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Produkt s hodnotami parametrů seřazenými podle názvu
</NoteTitle>

<LS to="e,j">

<MDInclude sourceVariable="recordData.0">[Produkt s hodnotami parametrů seřazenými podle názvu](/documentation/user/en/query/ordering/examples/reference/entity-property.evitaql.json.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Produkt s hodnotami parametrů seřazenými podle názvu](/documentation/user/en/query/ordering/examples/reference/entity-property.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Produkt s hodnotami parametrů seřazenými podle názvu](/documentation/user/en/query/ordering/examples/reference/entity-property.rest.json.md)</MDInclude>

</LS>

</Note>

## Entity group property

```evitaql-syntax
entityGroupProperty(
    constraint:orderingConstraint+
)
```

<dl>
    <dt>constraint:orderingConstraint+</dt>
    <dd>
        jedno nebo více [omezení řazení](comparable.md), která určují řazení podle atributů referencované skupiny entit
    </dd>
</dl>

Omezení řazení `entityGroupProperty` lze použít pouze v požadavku [`referenceContent`](../requirements/fetching.md#obsah-referencí).
Přepíná řazení z atributů samotné reference na atributy entity, která danou referenci seskupuje.

Pokud má například entita `Product` více referencí na entity `ParameterValue` seskupené podle přiřazení
k entitě `Parameter`, můžete reference řadit nejprve podle atributu `name` skupiny a pak podle atributu `name`
referencované entity:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Dotaz na produkt s řazením hodnot parametrů podle názvu skupiny a názvu hodnoty](/documentation/user/en/query/ordering/examples/reference/entity-group-property.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Řazení hodnot parametrů podle názvu skupiny a názvu hodnoty
</NoteTitle>

<LS to="e,j,c">

<MDInclude sourceVariable="recordData.0">[Produkt s řazením hodnot parametrů podle názvu skupiny a názvu hodnoty](/documentation/user/en/query/ordering/examples/reference/entity-group-property.evitaql.json.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Produkt s řazením hodnot parametrů podle názvu skupiny a názvu hodnoty](/documentation/user/en/query/ordering/examples/reference/entity-group-property.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Produkt s řazením hodnot parametrů podle názvu skupiny a názvu hodnoty](/documentation/user/en/query/ordering/examples/reference/entity-group-property.rest.json.md)</MDInclude>

</LS>

</Note>