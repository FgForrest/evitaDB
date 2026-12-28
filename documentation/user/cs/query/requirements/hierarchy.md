---
title: Hierarchie – další výsledky
perex: |
  Požadavky na hierarchii umožňují vypočítat datové struktury ze stromově orientovaných dat, které jsou relevantní pro vykreslování menu.
  V e-commerce projektech je hierarchická struktura reprezentována stromem kategorií a položky, které na něj odkazují, jsou obvykle produkty nebo nějaký druh „inventáře“.
date: '5.5.2023'
author: Ing. Jan Novotný
proofreading: done
preferredLang: evitaql
translated: 'true'
commit: '1caae07d834ffb048038dae546f90e8a1bb42f2b'
---
E-shopy používají různé typy menu. Od různých podob velkých rozbalovacích menu…

![Příklad velkého rozbalovacího menu](../../../en/query/requirements/assets/mega-menu.png "Mega-menu example")

… přes menu s přímými podkategoriemi…

![Menu s přímými podkategoriemi](../../../en/query/requirements/assets/category-listing.png "Direct subcategories menu")

… přes dynamické menu, jehož větve lze postupně rozbalovat a sbalovat tlačítky plus a minus. Výpis položek vpravo
se změní až po výběru kategorie…

![Příklad dynamického stromu](../../../en/query/requirements/assets/dynamic-tree.png "Highly dynamic tree example")

… až po hybridní menu, které částečně rozbalí větev k vybrané kategorii a podél cesty k jejím předkům zobrazí
jen přímé sourozenecké kategorie:

![Příklad hybridního menu](../../../en/query/requirements/assets/hybrid-menu.png "Hybrid menu example")

Možných variant je mnoho a jediné omezení by je těžko pokrylo všechny. Pomocí rozšiřitelné sady požadavků si proto
můžete nechat vypočítat několik různých částí stromu podle toho, co vaše uživatelské rozhraní potřebuje.

<LS to="e,j,c,r">

Pro práci s hierarchií existují dva požadavky nejvyšší úrovně:

<LS to="e,j,c,r">
<dl>
    <dt>[`hierarchyOfSelf`](#hierarchie-dotazované-entity)</dt>
    <dd>
        požadavek <LS to="e,j,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/HierarchyOfSelf.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/HierarchyOfSelf.cs</SourceClass></LS>
        počítá datové struktury z dat přímo dotazované hierarchické entity
    </dd>
    <dt>[`hierarchyOfReference`](#hierarchie-reference)</dt>
    <dd>
        požadavek <LS to="e,j,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/HierarchyOfReference.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/HierarchyOfReference.cs</SourceClass></LS>
        počítá datové struktury z dat entit odkazujících na hierarchickou entitu
    </dd>
</dl>
</LS>

Tyto požadavky musí obsahovat alespoň jedno z následujících vnořených omezení hierarchie:
</LS>
<LS to="g">

Datové struktury hierarchie si vyžádáte polem `hierarchy` v doplňkových výsledcích dotazu. Mohou vycházet z dat
přímo dotazované hierarchické entity nebo z dat entit, které na hierarchickou entitu odkazují.
V obou případech si můžete vyžádat jednu nebo více z následujících struktur:

</LS>

- [`fromRoot`](#od-kořene)
- [`fromNode`](#od-uzlu)
- [`siblings`](#sourozenci)
- [`children`](#potomci)
- [`parents`](#předci)

#### Přiřazení výsledku k omezení

<LS to="e,j,r,c">

Můžete zadat více vnořených omezení a každé zopakovat, obvykle s jiným nastavením.
Každé vnořené omezení má argument typu <LS to="e,j,r">[String](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/String.html)</LS><LS to="c">[string](https://learn.microsoft.com/en-us/dotnet/api/system.string)</LS>
s názvem, pod kterým vypočtenou datovou strukturu najdete v doplňkovém výsledku
<LS to="e,j,r"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/extraResult/Hierarchy.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/ExtraResults/Hierarchy.cs</SourceClass></LS>.
</LS>
<LS to="g">
Můžete si vyžádat více datových struktur a každou i opakovaně, obvykle s jiným nastavením. V takovém případě každé
přiřaďte jedinečný alias (viz příklady níže). Každá struktura pak vrací seznam uzlů hierarchie.

<Note type="warning">

V GraphQL je obtížné pohodlně vracet stromové struktury, jejichž hloubku předem neznáme. Strom proto vracíme jako
plochý seznam uzlů. Každý uzel obsahuje údaj o úrovni v původním stromu, takže klient může strom znovu sestavit.

Uzly jsou seřazené v pořadí [průchodu do hloubky](https://en.wikipedia.org/wiki/Depth-first_search), což klientovi
usnadňuje sestavení stromu.

</Note>
</LS>

<Note type="info">

<NoteTitle toggles="true">

##### Jak přiřadit výsledek k požadavku
</NoteTitle>

Následující dotaz vypíše všechny podkategorie kategorie *Audio* včetně nepřímých. Zároveň vrátí položky menu
s přímými podkategoriemi *Audio* a s její přímo nadřazenou kategorií *Accessories*:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Přiřazení výsledku k požadavku na hierarchii](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-data-structure-association.java)
</SourceCodeTabs>

<LS to="e,j,r,c">

Obě části menu najdete v doplňkovém výsledku <LS to="e,j,r"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/extraResult/Hierarchy.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/ExtraResults/Hierarchy.cs</SourceClass></LS>
pod názvy uvedenými v požadavcích.
</LS>
<LS to="g">
Pomocí aliasů hierarchie si můžete sestavit datové struktury menu podle potřeby.
</LS>

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.Hierarchy.selfHierarchy">[Výstup s více částmi menu](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-data-structure-association.evitaql.json.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude sourceVariable="data.queryCategory.extraResults.hierarchy.self">[Výstup s více částmi menu](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-data-structure-association.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude sourceVariable="extraResults.hierarchy.self">[Výstup s více částmi menu](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-data-structure-association.rest.json.md)</MDInclude>

</LS>

</Note>

## Hierarchie dotazované entity

<LS to="e,j,c,r">

```evitaql-syntax
hierarchyOfSelf(
    orderConstraint:any,
    requireConstraint:(fromRoot|fromNode|siblings|children|parents)+
)
```

<dl>
    <dt>orderConstraint:any</dt>
    <dd>
        volitelné omezení určující pořadí
        <LS to="e,j,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/extraResult/Hierarchy.java</SourceClass></LS>
        <LS to="c"><SourceClass>EvitaDB.Client/Models/ExtraResults/Hierarchy.cs</SourceClass></LS>
        prvků `LevelInfo` ve výsledné hierarchické datové struktuře
    </dd>
    <dt>requireConstraint:(fromRoot|fromNode|siblings|children|parents)+</dt>
    <dd>
        alespoň jedno z následujících omezení, která určují, které části menu má evitaDB vypočítat:
        <ul>
            <li>[fromRoot](#od-kořene)</li>
            <li>[fromNode](#od-uzlu)</li>
            <li>[siblings](#sourozenci)</li>
            <li>[children](#potomci)</li>
            <li>[parents](#předci)</li>
        </ul>
    </dd>
</dl>

Požadavek vypočítá datovou strukturu
<LS to="e,j,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/extraResult/Hierarchy.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Models/ExtraResults/Hierarchy.cs</SourceClass></LS> pro hierarchii,
do které dotazovaná entita patří.

Požadavek můžete kombinovat s [`hierarchyOfReference`](#hierarchie-reference), pokud dotazovaná hierarchická entita
zároveň odkazuje na jinou hierarchickou entitu. V praxi jde spíše o výjimku.

<Note type="info">

<NoteTitle toggles="true">

##### Lze `hierarchyOfSelf` zopakovat v jednom dotazu?
</NoteTitle>

Ano, takto si můžete vyžádat několik částí menu najednou. Všechny výskyty přidají pojmenované výsledky
do jednoho kontejneru hierarchie v odpovědi. Ten má společné řazení, takže výskyt bez `orderConstraint` přebírá
řazení z ostatních výskytů a dvě různá nastavení řazení databáze odmítne. Uveďte stejné `orderConstraint`
u všech výskytů, nebo ho zadejte jen u jednoho.

</Note>

</LS>
<LS to="g">

Struktury hierarchie dotazované entity si v `extraResult` → `hierarchy` vyžádáte rezervovaným polem `self`,
podobně jako [struktury hierarchie reference](#hierarchie-reference). Databáze je vypočítá pro hierarchii,
do které přímo dotazovaná entita patří.

Struktura pole `self` v `extraResult` → `hierarchy` vychází z přímo dotazované hierarchické entity.
Při načítání entit pro jednotlivé uzly můžete použít stejná [pole pro načítání](fetching.md) jako v hlavním dotazu.

### Datové struktury

V rámci pole `self` pak můžete požadovat jednu nebo více z následujících hierarchických datových struktur:

- [`fromRoot`](#od-kořene)
- [`fromNode`](#od-uzlu)
- [`siblings`](#sourozenci)
- [`children`](#potomci)
- [`parents`](#předci)

### Řazení

V poli `self` můžete volitelným argumentem určit pořadí uzlů ve výsledné hierarchii.

</LS>

## Hierarchie reference

<LS to="e,j,c,r">

```evitaql-syntax
hierarchyOfReference(
    argument:string+,
    argument:enum(LEAVE_EMPTY|REMOVE_EMPTY),
    orderConstraint:any,
    requireConstraint:(fromRoot|fromNode|siblings|children|parents)+
)
```

<dl>
    <dt>argument:string+</dt>
    <dd>
        jeden nebo více [názvů referencí](../../use/schema.md#reference) na cílové hierarchické entity, pro které
        se má vypočítat menu. Obvykle stačí jediný název. Stejně jako u podobných omezení můžete v evitaQL zadat
        více názvů, pokud má stejný požadavek platit pro různé reference dotazované entity.
    </dd>
    <dt>argument:enum(LEAVE_EMPTY|REMOVE_EMPTY)</dt>
    <dd>
        volitelný argument typu <LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/EmptyHierarchicalEntityBehaviour.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/EmptyHierarchicalEntityBehaviour.cs</SourceClass></LS>
        určuje, zda se ve výsledku ponechají prázdné hierarchické entity. Prázdný je například uzel, ke kterému
        přímo ani nepřímo nepatří žádná dotazovaná entita vyhovující aktuálnímu filtru:

        - **LEAVE_EMPTY**: prázdné hierarchické uzly zůstanou ve vypočtených datových strukturách
        - **REMOVE_EMPTY**: prázdné hierarchické uzly se z vypočtených struktur vynechají (výchozí chování)
    </dd>
    <dt>orderConstraint:any</dt>
    <dd>
        volitelné omezení určující pořadí
                <LS to="e,j,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/extraResult/Hierarchy.java</SourceClass></LS>
                <LS to="c"><SourceClass>EvitaDB.Client/Models/ExtraResults/Hierarchy.cs</SourceClass></LS>
                prvků `LevelInfo` ve výsledné hierarchické datové struktuře

    </dd>
    <dt>requireConstraint:(fromRoot|fromNode|siblings|children|parents)+</dt>
    <dd>
        alespoň jedno z následujících omezení, která určují, které části menu má evitaDB vypočítat:
        <ul>
            <li>[fromRoot](#od-kořene)</li>
            <li>[fromNode](#od-uzlu)</li>
            <li>[siblings](#sourozenci)</li>
            <li>[children](#potomci)</li>
            <li>[parents](#předci)</li>
        </ul>
    </dd>
</dl>

Požadavek vypočítá datovou strukturu
<LS to="e,j,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/extraResult/Hierarchy.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Models/ExtraResults/Hierarchy.cs</SourceClass></LS>
pro hierarchie [referencovaného typu entity](../../use/schema.md#reference).

Požadavek můžete kombinovat s [`hierarchyOfSelf`](#hierarchie-dotazované-entity), pokud dotazovaná hierarchická entita
zároveň odkazuje na jinou hierarchickou entitu. V praxi jde spíše o výjimku.

Požadavek `hierarchyOfReference` můžete v dotazu zopakovat, pokud potřebujete různá nastavení výpočtu
pro různé typy referencí.

<Note type="info">

<NoteTitle toggles="true">

##### Co když dva výskyty uvádějí *stejnou* referenci?
</NoteTitle>

I to je možné. Pojmenované výsledky se sloučí do jednoho kontejneru hierarchie dané reference. Stejně jako
u [`hierarchyOfSelf`](#hierarchie-dotazované-entity) má kontejner společné řazení. Výskyt bez `orderConstraint` použije
řazení z ostatních výskytů a dvě různá nastavení řazení databáze odmítne.

</Note>

</LS>
<LS to="g">

Datové struktury pro [referencované hierarchické entity](../../use/schema.md#reference) si můžete vyžádat v poli
`extraResult` → `hierarchy` → `{reference name}`. Databáze je vypočítá z dat entit odkazujících na hierarchickou entitu.

Každá taková reference má v `extraResult` → `hierarchy` vlastní pole, jehož struktura vychází z referencované entity.
Při načítání entit pro jednotlivé uzly můžete použít stejná [pole pro načítání](fetching.md)
jako při přímém dotazu na referencovanou entitu.

### Datové struktury

V rámci pole `{reference name}` pak můžete požadovat jednu nebo více z následujících hierarchických datových struktur:

- [`fromRoot`](#od-kořene)
- [`fromNode`](#od-uzlu)
- [`siblings`](#sourozenci)
- [`children`](#potomci)
- [`parents`](#předci)

### Řazení

V poli `{reference name}` můžete volitelným argumentem určit pořadí uzlů ve výsledné hierarchii.

### Zahrnutí prázdných hierarchických entit

Volitelný argument pole `{reference name}` určuje, zda se ve výsledku ponechají prázdné hierarchické entity.
Prázdný je například uzel, ke kterému přímo ani nepřímo nepatří žádná dotazovaná entita vyhovující aktuálnímu filtru:

- **LEAVE_EMPTY**: prázdné hierarchické uzly zůstanou ve vypočtených datových strukturách
- **REMOVE_EMPTY**: prázdné hierarchické uzly se z vypočtených struktur vynechají (výchozí chování)

</LS>

## Od kořene

<LS to="e,j,c,r">

```evitaql-syntax
fromRoot(
    argument:string!,
    requireConstraint:(entityFetch|stopAt|statistics)*
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        povinný argument <LS to="e,j,r,g">[String](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/String.html)</LS>
        <LS to="c">[string](https://learn.microsoft.com/en-us/dotnet/api/system.string)</LS>
        určující název výsledné datové struktury
        (viz [přiřazení výsledku k omezení](#přiřazení-výsledku-k-omezení))
    </dd>
    <dt>requireConstraint:(entityFetch|stopAt|statistics)*</dt>
    <dd>
        volitelná omezení určují, které údaje se načtou pro entity v hierarchii, jaká část stromu se projde
        a které statistiky se přitom vypočítají. Použít můžete libovolnou kombinaci:
        <ul>
            <li>[entityFetch](fetching.md#entity-fetch)</li>
            <li>[stopAt](#zastavení-průchodu)</li>
            <li>[statistics](#statistiky)</li>
        </ul>
    </dd>
</dl>

</LS>

<LS to="e,j,r,c">Požadavek</LS><LS to="g">Datová struktura</LS> `fromRoot`
vychází z neviditelného virtuálního kořene hierarchie bez ohledu na omezení `hierarchyWithin`
ve filtru dotazu. Kde se průchod zastaví, určuje <LS to="e,j,r,c">omezení</LS><LS to="g">argument</LS> [`stopAt`](#zastavení-průchodu).
Bez něj se strom prochází až k listům. Pokud potřebujete statistiky,
použijte <LS to="e,j,r,c">omezení [`statistics`](#statistiky)</LS><LS to="g">pole [`childrenCount` a `queriedEntityCount`](#statistiky) v objektu uzlu</LS>.
Samotné omezení `hierarchyWithin` výsledek nemění. Dotaz může například pomocí `hierarchyWithin` filtrovat entity
z kategorie *Accessories* a zároveň vypočítat menu od kořene.

Úplný výpočet statistik pro `fromRoot` může být zvlášť náročný, protože obvykle vyžaduje agregaci celé dotazované
datové sady (viz [náročnost výpočtu statistik](#náročnost-výpočtu-statistik)).

<Note type="info">

<NoteTitle toggles="true">

##### Jak bude vypadat výsledek při použití `hierarchyWithin` a `fromRoot` v jednom dotazu?
</NoteTitle>

Následující dotaz vypíše produkty v kategorii *Audio* a jejích podkategoriích. Zároveň vypočítá strukturu
*megaMenu* s prvními dvěma úrovněmi hierarchie *Category*. U každé položky menu uvede počet podkategorií
a celkový počet produktů, které vyhovují filtru a spadají do dané kategorie.

<SourceCodeTabs  requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad použití `hierarchyWithin` a `fromRoot` v jednom dotazu](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-from-root.java)
</SourceCodeTabs>

Výsledné *megaMenu* vypadá takto:

![První dvě úrovně kategorií](../../../en/query/requirements/assets/hierarchy-top-two-menu.png "Top 2 categories visualization")

Stejný výsledek ve formátu JSON:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.Hierarchy.referenceHierarchies.categories.megaMenu">[Příklad použití `hierarchyWithin` a `fromRoot` v jednom dotazu](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-from-root.evitaql.json.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.hierarchy.categories.megaMenu">[Příklad použití `hierarchyWithin` a `fromRoot` v jednom dotazu](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-from-root.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude sourceVariable="extraResults.hierarchy.categories.megaMenu">[Příklad použití `hierarchyWithin` a `fromRoot` v jednom dotazu](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-from-root.rest.json.md)</MDInclude>

</LS>

</Note>

Výchozí uzel filtru [`hierarchyWithin`](../filtering/hierarchy.md#hierarchywithin) výsledek `fromRoot` neovlivní.
Pokud [`hierarchyWithin`](../filtering/hierarchy.md#hierarchywithin) obsahuje vnitřní omezení
[`having`](../filtering/hierarchy.md#having) nebo [`excluding`](../filtering/hierarchy.md#excluding), `fromRoot` je respektuje.
[Statistiky](#statistiky) v menu tak respektují stejná pravidla [`hierarchyWithin`](../filtering/hierarchy.md#hierarchywithin)
jako výpis výsledků a uživatel vidí odpovídající počty.

## Od uzlu

<LS to="e,j,c,r">

```evitaql-syntax
fromNode(
    argument:string!,
    requireConstraint:node!,
    requireConstraint:(entityFetch|stopAt|statistics)*
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        povinný argument <LS to="e,j,r,g">[String](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/String.html)</LS>
        <LS to="c">[string](https://learn.microsoft.com/en-us/dotnet/api/system.string)</LS>
        určující název výsledné datové struktury
        (viz [přiřazení výsledku k omezení](#přiřazení-výsledku-k-omezení))
    </dd>
    <dt>requireConstraint:node!</dt>
    <dd>
        povinné omezení [`node`](#uzel), kterému musí vyhovět právě jedna hierarchická entita. Ta bude kořenem
        procházeného podstromu.
    </dd>
    <dt>requireConstraint:(entityFetch|stopAt|statistics)*</dt>
    <dd>
        volitelná omezení určují, které údaje se načtou pro entity v hierarchii, jaká část stromu se projde
        a které statistiky se přitom vypočítají. Použít můžete libovolnou kombinaci:
        <ul>
            <li>[entityFetch](fetching.md#entity-fetch)</li>
            <li>[stopAt](#zastavení-průchodu)</li>
            <li>[statistics](#statistiky)</li>
        </ul>
    </dd>
</dl>

</LS>

<LS to="e,j,r,c">Požadavek</LS><LS to="g">Datová struktura</LS> `fromNode`
vychází z výchozího uzlu určeného <LS to="e,j,c,r">vnořeným omezením</LS><LS to="g">argumentem</LS> [`node`](#uzel).
Požadavek `fromNode` počítá výsledek bez ohledu na případné použití omezení `hierarchyWithin` ve filtru dotazu.
Kde se průchod zastaví, určuje <LS to="e,j,c,r">omezení</LS><LS to="g">argument</LS> [`stopAt`](#zastavení-průchodu).
Bez něj se strom prochází až k listům. Samotné omezení `hierarchyWithin` výsledek nemění. Dotaz může pomocí
`hierarchyWithin` filtrovat entity z kategorie *Accessories* a zároveň vypočítat menu od jiného uzlu
určeného požadavkem `fromNode`. Pro statistiky použijte
<LS to="e,j,r,c">omezení [`statistics`](#statistiky)</LS><LS to="g">pole [`childrenCount` a `queriedEntityCount`](#statistiky) v objektu uzlu</LS>.

<Note type="info">

<NoteTitle toggles="true">

##### Jak vypočítat různé podmenu pomocí `hierarchyWithin` a `fromNode` v jednom dotazu?
</NoteTitle>

Následující dotaz vypíše produkty v kategorii *Audio* a jejích podkategoriích. Zároveň vrátí struktury
*sideMenu1* a *sideMenu2* s plochými seznamy kategorií pro *Portables* a *Laptops*. U každé položky menu uvede
počet podkategorií a celkový počet produktů, které do dané kategorie spadají.

<SourceCodeTabs  requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad použití `hierarchyWithin` a `fromNode` v jednom dotazu](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-from-node.java)
</SourceCodeTabs>

Výsledná menu *sideMenu1* a *sideMenu2* vypadají takto:

![Výsledek dotazu od vybraných uzlů](../../../en/query/requirements/assets/hierarchy-from-node.png "From node query visualization")

Stejný výsledek ve formátu JSON:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.Hierarchy.referenceHierarchies.categories">[Příklad použití `hierarchyWithin` a `fromNode` v jednom dotazu](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-from-node.evitaql.json.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.hierarchy.categories">[Příklad použití `hierarchyWithin` a `fromNode` v jednom dotazu](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-from-node.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude sourceVariable="extraResults.hierarchy.categories">[Příklad použití `hierarchyWithin` a `fromNode` v jednom dotazu](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-from-node.rest.json.md)</MDInclude>

</LS>

</Note>

Výchozí uzel filtru [`hierarchyWithin`](../filtering/hierarchy.md#hierarchywithin) výsledek `fromNode` neovlivní.
Pokud [`hierarchyWithin`](../filtering/hierarchy.md#hierarchywithin) obsahuje vnitřní omezení
[`having`](../filtering/hierarchy.md#having) nebo [`excluding`](../filtering/hierarchy.md#excluding), `fromNode` je respektuje.
[Statistiky](#statistiky) v menu tak respektují stejná pravidla [`hierarchyWithin`](../filtering/hierarchy.md#hierarchywithin)
jako výpis výsledků a uživatel vidí odpovídající počty.

## Potomci

<LS to="e,j,c,r">

```evitaql-syntax
children(
    argument:string!,
    requireConstraint:(entityFetch|stopAt|statistics)*
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        povinný argument <LS to="e,j,r,g">[String](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/String.html)</LS>
        <LS to="c">[string](https://learn.microsoft.com/en-us/dotnet/api/system.string)</LS>
        určující název výsledné datové struktury
        (viz [přiřazení výsledku k omezení](#přiřazení-výsledku-k-omezení))
    </dd>
    <dt>requireConstraint:(entityFetch|stopAt|statistics)*</dt>
    <dd>
        volitelná omezení určují, které údaje se načtou pro entity v hierarchii, jaká část stromu se projde
        a které statistiky se přitom vypočítají. Použít můžete libovolnou kombinaci:
        <ul>
            <li>[entityFetch](fetching.md#entity-fetch)</li>
            <li>[stopAt](#zastavení-průchodu)</li>
            <li>[statistics](#statistiky)</li>
        </ul>
    </dd>
</dl>

</LS>

<LS to="e,j,r,c">Požadavek</LS><LS to="g">Datová struktura</LS> `children`
vychází ze stejného uzlu, který ve filtru dotazu určuje omezení
[`hierarchyWithin`](../filtering/hierarchy.md#hierarchywithin) nebo
[`hierarchyWithinRoot`](../filtering/hierarchy.md#hierarchywithinroot). Kde se průchod zastaví, určuje
<LS to="e,j,c,r">omezení</LS><LS to="g">argument</LS> [`stopAt`](#zastavení-průchodu). Bez něj se strom prochází
až k listům. Pro statistiky použijte
<LS to="e,j,r,c">omezení [`statistics`](#statistiky)</LS><LS to="g">pole [`childrenCount` a `queriedEntityCount`](#statistiky) v objektu uzlu</LS>.

<Note type="info">

<NoteTitle toggles="true">

##### Jak získat přímé podkategorie aktuální kategorie pomocí požadavku `children`?
</NoteTitle>

Následující dotaz vypíše produkty v kategorii *Audio* a jejích podkategoriích. Zároveň vrátí strukturu
*subcategories* s plochým seznamem podkategorií aktuálně zvolené kategorie *Audio*. U každé položky menu uvede
počet podkategorií a celkový počet produktů, které do dané kategorie spadají.

<SourceCodeTabs  requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad použití požadavku `children`](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-children.java)
</SourceCodeTabs>

Výsledek *subcategories* vypadá takto:

![Výpis podkategorií](../../../en/query/requirements/assets/hierarchy-children.png "Children listing visualization")

Stejný výsledek ve formátu JSON:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.Hierarchy.referenceHierarchies.categories.subcategories">[Příklad použití požadavku `children`](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-children.evitaql.json.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.hierarchy.categories.subcategories">[Příklad použití požadavku `children`](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-children.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude sourceVariable="extraResults.hierarchy.categories.subcategories">[Příklad použití požadavku `children`](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-children.rest.json.md)</MDInclude>

</LS>

</Note>

Výsledek `children` vychází z výchozího uzlu filtru [`hierarchyWithin`](../filtering/hierarchy.md#hierarchywithin)
nebo z neviditelného virtuálního kořene, na který odkazuje omezení
[`hierarchyWithinRoot`](../filtering/hierarchy.md#hierarchywithinroot).
Pokud [`hierarchyWithin`](../filtering/hierarchy.md#hierarchywithin) obsahuje vnitřní omezení
[`having`](../filtering/hierarchy.md#having) nebo [`excluding`](../filtering/hierarchy.md#excluding), `children`
je také respektuje. [Statistiky](#statistiky) v menu tak respektují stejná pravidla
[`hierarchyWithin`](../filtering/hierarchy.md#hierarchywithin) jako výpis výsledků a uživatel vidí odpovídající počty.

## Předci

<LS to="e,j,c,r">

```evitaql-syntax
parents(
    argument:string!,
    requireConstraint:(siblings|entityFetch|stopAt|statistics)*
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        povinný argument <LS to="e,j,r,g">[String](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/String.html)</LS>
        <LS to="c">[string](https://learn.microsoft.com/en-us/dotnet/api/system.string)</LS>
        určující název výsledné datové struktury
        (viz [přiřazení výsledku k omezení](#přiřazení-výsledku-k-omezení))
    </dd>
    <dt>requireConstraint:(siblings|entityFetch|stopAt|statistics)*</dt>
    <dd>
        volitelná omezení určují, které údaje se načtou pro entity v hierarchii, jaká část stromu se projde
        a které statistiky se přitom vypočítají. Použít můžete libovolnou kombinaci:
        <ul>
            <li>[siblings](#sourozenci)</li>
            <li>[entityFetch](fetching.md#entity-fetch)</li>
            <li>[stopAt](#zastavení-průchodu)</li>
            <li>[statistics](#statistiky)</li>
        </ul>
    </dd>
</dl>

</LS>

<LS to="e,j,r,c">Požadavek</LS><LS to="g">Datová struktura</LS> `parents`
vychází z průchodu stromem směrem ke kořeni od uzlu určeného omezením
[`hierarchyWithin`](../filtering/hierarchy.md#hierarchywithin) ve filtru téhož dotazu. Kde se průchod zastaví,
určuje <LS to="e,j,c,r">omezení</LS><LS to="g">argument</LS> [`stopAt`](#zastavení-průchodu).
Bez něj se postupuje až ke kořeni. Pro statistiky použijte
<LS to="e,j,r,c">omezení [`statistics`](#statistiky)</LS><LS to="g">pole [`childrenCount` a `queriedEntityCount`](#statistiky) v objektu uzlu</LS>.

<Note type="info">

<NoteTitle toggles="true">

##### Jak získat předky aktuální kategorie pomocí požadavku `parents`?
</NoteTitle>

Následující dotaz vypíše produkty v kategorii *Audio* a jejích podkategoriích. Zároveň vrátí strukturu *parentAxis*
se všemi předky aktuálně zvolené kategorie *True wireless*. U každé položky menu uvede počet podkategorií
a celkový počet produktů, které do dané kategorie spadají.

<SourceCodeTabs  requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad použití požadavku `parents`](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-parents.java)
</SourceCodeTabs>

Výsledek *parentAxis* vypadá takto:

![Výpis předků](../../../en/query/requirements/assets/hierarchy-parents.png "Vizualizace výpisu rodičů")

Stejný výsledek ve formátu JSON:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.Hierarchy.referenceHierarchies.categories.parentAxis">[Příklad použití požadavku `parents`](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-parents.evitaql.json.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.hierarchy.categories.parentAxis">[Příklad použití požadavku `parents`](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-parents.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude sourceVariable="extraResults.hierarchy.categories.parentAxis">[Příklad použití požadavku `parents`](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-parents.rest.json.md)</MDInclude>

</LS>

Při průchodu ke kořeni můžete u každého předka vypsat i jeho sourozence:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad použití požadavku `parents`](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-parents-siblings.java)
</SourceCodeTabs>

Výsledek *parentAxis* se sourozenci vypadá takto:

![Výpis předků se sourozenci](../../../en/query/requirements/assets/hierarchy-parents-siblings.png "Vizualizace výpisu rodičů se sourozenci")

Stejný výsledek ve formátu JSON:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.Hierarchy.referenceHierarchies.categories.parentAxis">[Příklad použití požadavku `parents`](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-parents-siblings.evitaql.json.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.hierarchy.categories.parentAxis">[Příklad použití požadavku `parents`](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-parents-siblings.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude sourceVariable="extraResults.hierarchy.categories.parentAxis">[Příklad použití požadavku `parents`](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-parents-siblings.rest.json.md)</MDInclude>

</LS>

Pokud potřebujete u každého sourozence načíst i jeho potomky v jedné nebo více úrovních, přidejte
<LS to="e,j,c,r">omezení</LS>
<LS to="g">argument</LS> `stopAt` do <LS to="e,j,c,r">kontejneru</LS><LS to="g">datové struktury</LS> `siblings`.
Takto složitý případ už tato dokumentace nepopisuje.

</Note>

Výsledek `parents` vychází z výchozího uzlu filtru [`hierarchyWithin`](../filtering/hierarchy.md#hierarchywithin).
Pokud [`hierarchyWithin`](../filtering/hierarchy.md#hierarchywithin) obsahuje vnitřní omezení
[`having`](../filtering/hierarchy.md#having) nebo [`excluding`](../filtering/hierarchy.md#excluding), `parents`
je zohlední i při výpočtu počtu potomků a dotazovaných entit. [Statistiky](#statistiky) v menu tak respektují
stejná pravidla [`hierarchyWithin`](../filtering/hierarchy.md#hierarchywithin) jako výpis výsledků
a uživatel vidí odpovídající počty.

## Sourozenci

<LS to="e,j,c,r">

```evitaql-syntax
siblings(
    argument:string!,
    requireConstraint:(entityFetch|stopAt|statistics)*
)
```

</LS>

<Note type="warning">

<NoteTitle toggles="false">

##### Syntaxe `siblings` uvnitř omezení `parents`
</NoteTitle>

<LS to="e,j,c,r">

```evitaql-syntax
siblings(
    requireConstraint:(entityFetch|stopAt|statistics)*
)
```

</LS>

<LS to="e,j,c,r">Omezení</LS><LS to="g">Datovou strukturu</LS> `siblings`
lze použít samostatně <LS to="e,j,c,r">uvnitř `hierarchyOfSelf` nebo `hierarchyOfReference`</LS><LS to="g">v poli `hierarchy`</LS>
nebo jako <LS to="e,j,c,r">vnořené omezení</LS><LS to="g">argument</LS>
<LS to="e,j,c,r">omezení</LS><LS to="g">datové struktury</LS> [`parents`](#předci).
<LS to="e,j,c,r">
V takovém případě se v omezení `siblings` vynechává první řetězcový argument s názvem výsledné datové struktury.
Název už určuje nadřazené omezení `parents` a `siblings` pouze rozšiřuje data v jeho výsledku.
</LS>
<LS to="g">
V takovém případě argument `siblings` pouze rozšíří data ve struktuře `parent`, pokud je přítomna. Pro sourozence
můžete i tak zadat vlastní argument [`stopAt`](#zastavení-průchodu) uvnitř argumentu `siblings`.
</LS>

</Note>

<LS to="e,j,c,r">

<dl>
    <dt>argument:string!</dt>
    <dd>
        povinný argument <LS to="e,j,r,g">[String](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/String.html)</LS>
        <LS to="c">[string](https://learn.microsoft.com/en-us/dotnet/api/system.string)</LS>
        určující název výsledné datové struktury
        (viz [přiřazení výsledku k omezení](#přiřazení-výsledku-k-omezení))
    </dd>
    <dt>requireConstraint:(entityFetch|stopAt|statistics)*</dt>
    <dd>
        volitelná omezení určují, které údaje se načtou pro entity v hierarchii, jaká část stromu se projde
        a které statistiky se přitom vypočítají. Použít můžete libovolnou kombinaci:
        <ul>
            <li>[entityFetch](fetching.md#entity-fetch)</li>
            <li>[stopAt](#zastavení-průchodu)</li>
            <li>[statistics](#statistiky)</li>
        </ul>
    </dd>
</dl>

</LS>

<LS to="e,j,r,c">Požadavek</LS><LS to="g">Datová struktura</LS> `siblings`
vychází z uzlu určeného omezením [`hierarchyWithin`](../filtering/hierarchy.md#hierarchywithin)
ve filtru téhož dotazu. Databáze vypíše všechny sourozence uzlu zadaného v `hierarchyWithin`. Požadavek
`siblings` s omezením `hierarchyWithinRoot` nemá smysl, protože virtuální kořen žádné sourozence nemá.
Výchozím výsledkem je plochý seznam sourozenců. Chcete-li projít i jejich podstromy, zadejte [`stopAt`](#zastavení-průchodu)
<LS to="e,j,c,r">(omezení)</LS><LS to="g">(argument)</LS>
<LS to="e,j,c,r">jako vnořené omezení</LS><LS to="g">v poli `siblings`</LS>.
S <LS to="e,j,c,r">omezením</LS><LS to="g">argumentem</LS> [`stopAt`](#zastavení-průchodu)
se hierarchie prochází shora dolů od každého sourozence, dokud uzel nesplní podmínku
[`stopAt`](#zastavení-průchodu). Pro statistiky použijte
<LS to="e,j,r,c">omezení [`statistics`](#statistiky)</LS><LS to="g">pole [`childrenCount` a `queriedEntityCount`](#statistiky) v objektu uzlu</LS>.

<Note type="info">

<NoteTitle toggles="true">

##### Jak získat sourozenecké uzly aktuální kategorie pomocí požadavku `siblings`?
</NoteTitle>

Následující dotaz vypíše produkty v kategorii *Audio* a jejích podkategoriích. Zároveň vrátí strukturu
*audioSiblings* s plochým seznamem sourozeneckých kategorií kategorie *Audio*. U každé položky menu uvede počet
podkategorií a celkový počet produktů, které do dané kategorie spadají.

<SourceCodeTabs  requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad použití požadavku `siblings`](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-siblings.java)
</SourceCodeTabs>

Výsledek *audioSiblings* vypadá takto:

![Vizualizace výpisu sourozenců](../../../en/query/requirements/assets/hierarchy-siblings.png "Vizualizace výpisu sourozenců")

Stejný výsledek ve formátu JSON:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.Hierarchy.referenceHierarchies.categories.audioSiblings">[Příklad použití požadavku `siblings`](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-siblings.evitaql.json.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.hierarchy.categories.audioSiblings">[Příklad použití požadavku `siblings`](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-siblings.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude sourceVariable="extraResults.hierarchy.categories.audioSiblings">[Příklad použití požadavku `siblings`](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-siblings.rest.json.md)</MDInclude>

</LS>

Pokud potřebujete všechny sourozence i jejich přímé potomky, pomocí
<LS to="e,j,c,r">omezení</LS><LS to="g">argumentu</LS> `stopAt` rozšiřte výchozí rozsah
<LS to="e,j,c,r">omezení</LS><LS to="g">datové struktury</LS> `siblings`.

<SourceCodeTabs  requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad použití požadavku `siblings` s podstromem](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-siblings-with-subtree.java)
</SourceCodeTabs>

Výsledek *audioSiblings* s přímými potomky sourozenců ve formátu JSON:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.Hierarchy.referenceHierarchies.categories.audioSiblings">[Příklad použití požadavku `siblings` s podstromem](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-siblings-with-subtree.evitaql.json.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.hierarchy.categories.audioSiblings">[Příklad použití požadavku `siblings` s podstromem](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-siblings-with-subtree.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude sourceVariable="extraResults.hierarchy.categories.audioSiblings">[Příklad použití požadavku `siblings` s podstromem](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-siblings-with-subtree.rest.json.md)</MDInclude>

</LS>

</Note>

Výsledek `siblings` vychází z výchozího uzlu filtru [`hierarchyWithin`](../filtering/hierarchy.md#hierarchywithin).
Pokud [`hierarchyWithin`](../filtering/hierarchy.md#hierarchywithin) obsahuje vnitřní omezení
[`having`](../filtering/hierarchy.md#having) nebo [`excluding`](../filtering/hierarchy.md#excluding), `children`
je také respektuje. [Statistiky](#statistiky) v menu tak respektují stejná pravidla
[`hierarchyWithin`](../filtering/hierarchy.md#hierarchywithin) jako výpis výsledků a uživatel vidí odpovídající počty.

## Zastavení průchodu

```evitaql-syntax
stopAt(
    requireConstraint:(distance|level|node)!
)
```

<dl>
    <dt>requireConstraint:(distance|level|node)!</dt>
    <dd>
        povinné omezení určující, kdy se průchod stromem zastaví. Jakmile aktuální uzel podmínku splní, průchod
        nepokračuje. Zadejte jedno z následujících omezení:
        <ul>
            <li>[distance](#vzdálenost)</li>
            <li>[level](#úroveň)</li>
            <li>[node](#uzel)</li>
        </ul>
    </dd>
</dl>

<LS to="e,j,c,r">Kontejnerové omezení</LS><LS to="g">Argument</LS> `stopAt`
má smysl jen <LS to="e,j,c,r">s jedním z povolených vnořených omezení</LS><LS to="g">jako argument některé z datových struktur</LS>.
Podrobnosti ukazují příklady pro jednotlivá <LS to="e,j,c,r">vnořená omezení</LS><LS to="g">pole datových struktur</LS>.

## Vzdálenost

```evitaql-syntax
distance(
    argument:int!
)
```

<dl>
    <dt>argument:int!</dt>
    <dd>
        největší vzdálenost, kterou lze od výchozího uzlu projít. Výchozí uzel má vzdálenost nula, jeho přímý potomek
        nebo rodič vzdálenost jedna. Každý další krok přidá jedničku. Při vzdálenosti `0` se průchod zastaví přímo
        ve výchozím uzlu. Dotaz vrátí tento uzel (u `siblings` každého sourozence) bez potomků.
    </dd>
</dl>

Omezení `distance` lze použít jen uvnitř
<LS to="e,j,c,r">kontejneru</LS><LS to="g">argumentu</LS> `stopAt`
a zastaví průchod, jakmile počet prošlých úrovní dosáhne zadané hodnoty. Vzdálenost se vždy měří od uzlu,
ve kterém průchod začíná, ať se strom prochází shora dolů, nebo zdola nahoru. Na přímé cestě mezi předkem
a potomkem se vzdálenost rovná `abs(level(node) - level(pivot))`. Tento výpočet platí právě pro uzly na jedné
cestě. Sourozenci například leží v různých větvích a dělí je dvě hrany, i když jsou na stejné úrovni.
Při průchodu pomocí `siblings` se vzdálenost měří vždy od příslušného sourozence, který je výchozím uzlem
vlastního podstromu. Výchozím uzlem v následujícím příkladu je *Audio*:

<Note type="info">

<NoteTitle toggles="true">

##### Příklady použití omezení `distance`
</NoteTitle>

Následující dotaz vypíše produkty v kategorii *Audio* a jejích podkategoriích. Zároveň vrátí strukturu
*subcategories* s plochým seznamem podkategorií zvolené kategorie *Audio*.

<SourceCodeTabs  requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad použití `distance` s požadavkem `children`](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-direct-children.java)
</SourceCodeTabs>

Dotaz vrátí tento výsledek:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.Hierarchy.referenceHierarchies.categories.subcategories">[Přímé podkategorie](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-direct-children.evitaql.json.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.hierarchy.categories.subcategories">[Přímé podkategorie](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-direct-children.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude sourceVariable="extraResults.hierarchy.categories.subcategories">[Přímé podkategorie](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-direct-children.rest.json.md)</MDInclude>

</LS>

Následující dotaz vypíše produkty v kategorii *Audio* a jejích podkategoriích. Zároveň vrátí strukturu *parent*
s jedinou přímo nadřazenou kategorií zvolené kategorie *Audio*.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad použití `distance` s požadavkem `parents`](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-parent.java)
</SourceCodeTabs>

Dotaz vrátí tento výsledek:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.Hierarchy.referenceHierarchies.categories.parent">[Přímý rodič](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-parent.evitaql.json.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.hierarchy.categories.parent">[Přímý rodič](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-parent.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude sourceVariable="extraResults.hierarchy.categories.parent">[Přímý rodič](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-parent.rest.json.md)</MDInclude>

</LS>

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Proč bych měl použít `distance(0)`?
</NoteTitle>

Omezení `distance` určuje hloubku průchodu. Hodnota `distance(0)` ho zastaví přímo ve výchozím uzlu,
takže získáte jen tento uzel bez potomků. Omezení [`statistics`](#statistiky) přitom stále počítá položky
z celého podstromu. Uzel tak můžete zobrazit třeba v záhlaví menu nebo v drobečkové navigaci s počtem položek
pod ním, aniž byste museli vypisovat jeho potomky:

```evitaql
children(
    "currentCategory",
    entityFetch(attributeContent("code")),
    stopAt(distance(0)),
    statistics(CHILDREN_COUNT, QUERIED_ENTITY_COUNT)
)
```

Při průchodu pomocí [`siblings`](#sourozenci) vrátí `distance(0)` pouze samotné sourozence bez rozbalení podstromů.
Výsledek je stejný, jako když vynecháte `stopAt`.

</Note>

## Úroveň

```evitaql-syntax
level(
    argument:int!
)
```

<dl>
    <dt>argument:int!</dt>
    <dd>
        absolutní číslo úrovně, na které se průchod zastaví. Při průchodu shora dolů skončí hned, pokud je zadaná
        úroveň stejná nebo nižší než úroveň výchozího uzlu. Při průchodu zdola nahoru skončí hned, pokud je stejná
        nebo vyšší.
    </dd>
</dl>

Omezení `level` lze použít jen uvnitř
<LS to="e,j,c,r">kontejneru</LS><LS to="g">argumentu</LS> `stopAt`.
Průchod se zastaví, jakmile se úroveň procházeného uzlu rovná zadané hodnotě. Neviditelný virtuální kořen
má úroveň nula, nejvyšší uzly (s rodičem `NULL`) mají úroveň jedna, jejich potomci mají úroveň dvě atd.
Ukazuje to následující příklad:

<Note type="info">

<NoteTitle toggles="true">

##### Příklady použití omezení `level`
</NoteTitle>

Následující dotaz vypíše produkty v kategorii *Audio* a jejích podkategoriích. Zároveň vrátí strukturu *megaMenu*
s prvními dvěma úrovněmi celé hierarchie.

<SourceCodeTabs  requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad použití `level` s požadavkem `fromRoot`](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-level.java)
</SourceCodeTabs>

Dotaz vrátí tento výsledek:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.Hierarchy.referenceHierarchies.categories.megaMenu">[První 2 úrovně kategorií](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-level.evitaql.json.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.hierarchy.categories.megaMenu">[První 2 úrovně kategorií](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-level.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude sourceVariable="extraResults.hierarchy.categories.megaMenu">[První 2 úrovně kategorií](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-level.rest.json.md)</MDInclude>

</LS>

Následující dotaz vypíše produkty v kategorii *Audio* a jejích podkategoriích. Zároveň vrátí strukturu *parent*
se všemi předky aktuálně zvolené kategorie *True wireless* až po druhou úroveň.

<SourceCodeTabs  requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad použití `level` s požadavkem `parents`](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-level-parent.java)
</SourceCodeTabs>

Dotaz vrátí tento výsledek:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.Hierarchy.referenceHierarchies.categories.parents">[Předci až po druhou úroveň](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-level-parent.evitaql.json.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.hierarchy.categories.parents">[Předci až po druhou úroveň](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-level-parent.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude sourceVariable="extraResults.hierarchy.categories.parents">[Předci až po druhou úroveň](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-level-parent.rest.json.md)</MDInclude>

</LS>

</Note>

## Uzel

```evitaql-syntax
node(
    filterConstraint:any+
)
```

<dl>
    <dt>filterConstraint:any+</dt>
    <dd>
        průchod se zastaví u prvního uzlu, který vyhoví filtrační podmínce zadané v kontejneru
    </dd>
</dl>

Filtrační kontejner `node` je pružnější alternativou k omezením [`distance`](#vzdálenost) a [`level`](#úroveň).
Podmínku filtru mohou splnit uzly v různých hloubkách, takže výsledný strom může mít různě hluboké větve.

<Note type="info">

<NoteTitle toggles="true">

##### Jak dynamicky omezit procházení hierarchie pomocí filtračního omezení `node`?
</NoteTitle>

Takový průchod se hodí jen výjimečně a v ukázkových datech pro něj nemáme přirozený příklad. Pro ilustraci proto
projdeme hierarchii *Accessories* a zastavíme se u uzlů, jejichž kód začíná písmenem *w*.

<SourceCodeTabs  requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad použití `node` s požadavkem `children`](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-node.java)
</SourceCodeTabs>

Výsledek *subMenu* ve formátu JSON:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.Hierarchy.referenceHierarchies.categories.subMenu">[Příklad použití požadavku `node`](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-node.evitaql.json.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.hierarchy.categories.subMenu">[Příklad použití požadavku `node`](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-node.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude sourceVariable="extraResults.hierarchy.categories.subMenu">[Příklad použití požadavku `node`](/documentation/user/en/query/requirements/examples/hierarchy/hierarchy-node.rest.json.md)</MDInclude>

</LS>

</Note>

## Statistiky

<LS to="e,j,c,r">

```evitaql-syntax
statistics(
    argument:enum(COMPLETE_FILTER|WITHOUT_USER_FILTER|COMPLETE_FILTER_EXCLUDING_SELF_IN_USER_FILTER),
    argument:enum(CHILDREN_COUNT|QUERIED_ENTITY_COUNT)+
)
```

<dl>
    <dt>argument:enum(COMPLETE_FILTER|WITHOUT_USER_FILTER|COMPLETE_FILTER_EXCLUDING_SELF_IN_USER_FILTER)</dt>
    <dd>
        volitelný argument typu <LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/StatisticsBase.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/StatisticsBase.cs</SourceClass></LS>
        určuje výchozí množinu dotazovaných entit pro výpočet statistik:
        - **COMPLETE_FILTER**: použije celý filtr dotazu
        - **WITHOUT_USER_FILTER**: použije filtr dotazu bez obsahu volitelného
            [`userFilter`](../filtering/behavioral.md#uživatelský-filtr)
        - **COMPLETE_FILTER_EXCLUDING_SELF_IN_USER_FILTER**: použije celý filtr dotazu včetně volitelného
            [`userFilter`](../filtering/behavioral.md#uživatelský-filtr), v němž vynechá filtr podle reference
            na entitu, pro kterou počítá statistiky

        Část stromu, pro kterou se statistiky počítají, určuje požadavek, takže výpočet nepřebírá výchozí uzel
        z `hierarchyWithin`. Nadále však zohledňuje vnořená omezení having a excluding. Ta mají přímý vliv
        na výpočet `queriedEntityCount` a nepřímo ovlivňují i hodnotu `childrenCount`.
    </dd>
    <dt>argument:enum(CHILDREN_COUNT|QUERIED_ENTITY_COUNT)+</dt>
    <dd>
        povinný argument typu <LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/StatisticsType.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/StatisticsType.cs</SourceClass></LS>
        určuje, které statistiky se vypočítají pro každý uzel ve výsledné hierarchii:

        - **CHILDREN_COUNT**: vypočítá počet potomků daného uzlu, i když je dotaz nepožaduje nebo při průchodu
            stromem nenavštíví. Respektuje nastavení [`hierarchyOfReference`](#hierarchie-reference) pro automatické
            vynechání uzlů bez dotazovaných entit (`REMOVE_EMPTY`).
        - **QUERIED_ENTITY_COUNT**: vypočítá celkový počet entit, které by dotaz vrátil, kdybyste jeho omezení
            `hierarchyWithin` vztáhli k tomuto uzlu. Případná zpřesňující omezení
            [`directRelation`](../filtering/hierarchy.md#directrelation) a
            [`excluding-root`](../filtering/hierarchy.md#excludingroot) se při výpočtu nezohledňují.

        můžete zadat jednu nebo obě hodnoty výčtu
    </dd>
</dl>

</LS>

<LS to="g">

### Výchozí množina pro statistiky

Volitelný argument polí datové struktury určuje výchozí množinu dotazovaných entit pro výpočet statistik:

- **COMPLETE_FILTER**: použije celý filtr dotazu
- **WITHOUT_USER_FILTER**: použije filtr dotazu bez obsahu volitelného [`userFilter`](../filtering/behavioral.md#uživatelský-filtr)

Část stromu, pro kterou se statistiky počítají, určuje požadavek, takže výpočet nepřebírá výchozí uzel
z `hierarchyWithin`. Nadále však zohledňuje vnořená omezení having a excluding. Ta mají přímý vliv
na výpočet `queriedEntityCount` a nepřímo ovlivňují i hodnotu `childrenCount`.

### Typy statistik

- `childrenCount` vypočítá počet potomků daného uzlu, i když je dotaz nepožaduje nebo při průchodu stromem
    nenavštíví. Respektuje nastavení [`hierarchyOfReference`](#hierarchie-reference) pro automatické vynechání uzlů
    bez dotazovaných entit (`REMOVE_EMPTY`).
- `queriedEntityCount` vypočítá celkový počet entit, které by dotaz vrátil, kdybyste jeho omezení
    `hierarchyWithin` vztáhli k tomuto uzlu. Případná zpřesňující omezení
    [`directRelation`](../filtering/hierarchy.md#directrelation) a [`excluding-root`](../filtering/hierarchy.md#excludingroot)
    se při výpočtu nezohledňují.

</LS>

<LS to="e,j,c,r">Omezení `statistics` s `CHILDREN_COUNT`</LS>
<LS to="g">Pole `childrenCount` v uzlu hierarchie</LS> umožňuje ve sbaleném menu označit uzly, které lze rozbalit,
aniž byste museli načítat jejich potomky:

![Příklad dynamického stromu Accessories](../../../en/query/requirements/assets/accessories-tree.png "Accessories dynamic tree example")

U kategorií *Smart wearable*, *Audio* a *Keyboards* je znaménko plus, které označuje, že je uživatel může rozbalit.

<LS to="e,j,c,r">Omezení `statistics` s `QUERIED_ENTITY_COUNT`</LS>
<LS to="g">Pole `queriedEntityCount` v hierarchii</LS> umožňuje zobrazit počet položek, které do daného uzlu
(kategorie) spadají:

![Příklad počtů dotazovaných entit](../../../en/query/requirements/assets/category-queried-entity-counts.png "Queried entity counts example")

Uživatel ve výpisu vidí, kolik produktů patří do dané série, bez ohledu na počet jejích podkategorií.

<Note type="warning">

<NoteTitle toggles="false">

##### Náročnost výpočtu statistik
</NoteTitle>

Výpočet statistik může být náročný. Výpočet
<LS to="e,j,c,r">`CHILDREN_COUNT`</LS><LS to="g">`childrenCount`</LS>
je levnější, protože větve bez výsledků může vynechat už na začátku. Výpočet
<LS to="e,j,c,r">`QUERIED_ENTITY_COUNT`</LS><LS to="g">`queriedEntityCount`</LS>
je náročnější, protože vyžaduje přesný počet všech odpovídajících položek.

**U velkých datových sad důrazně doporučujeme nepoužívat <LS to="e,j,c,r">`QUERIED_ENTITY_COUNT`</LS><LS to="g">`queriedEntityCount`</LS>
pro kořenové uzly hierarchie.**

Takový dotaz musí filtrovat a agregovat všechny záznamy v databázi. To je náročné, i když jsou všechny indexy
v paměti. Pokud tato čísla opravdu potřebujete, pravděpodobně se neobejdete bez ukládání výsledků do cache.

</Note>