---
title: Schéma
perex: Schéma je logické znázornění katalogu, které určuje typy entit, jež mohou být uloženy, a vztahy mezi nimi. Umožňuje udržovat konzistenci vašich dat a je velmi užitečné pro automatické generování webových API nad tímto schématem.
date: '11.5.2026'
author: Ing. Jan Novotný
proofreading: done
preferredLang: java
translated: 'true'
commit: fab5d5cfdcc3b6a3fa978a8340669b93c290e0d4
---
evitaDB interně udržuje schéma pro každou [entitní kolekci](data-model.md#kolekce) / [katalog](data-model.md#katalog), ačkoliv podporuje [uvolněný přístup](#evoluce), kdy je schéma automaticky vytvářeno na základě dat vložených do databáze.

Schéma není důležité pouze pro udržení konzistence dat, ale je také klíčovým zdrojem pro generování schémat webových API. Umožňuje nám vytvářet schémata [Open API](connectors/rest.md) a [GraphQL](connectors/graphql.md). Pokud věnujete pozornost definici schématu, budete odměněni pěknými, srozumitelnými a samodokumentujícími se API. Každý jednotlivý údaj ve schématu ovlivňuje vzhled webových API. Například kardinalita relace (nula nebo jedna, právě jedna, nula nebo více, jedna nebo více) ovlivňuje, zda API označí relaci jako volitelnou, vrací jednu hodnotu/objekt, nebo pole těchto hodnot. Filtrovatelné atributy jsou propagovány do dokumentovaných bloků dotazovacího jazyka, zatímco nefiltrovatelné atributy nikoliv. Datové typy atributů ovlivňují, jaké dotazovací podmínky lze v souvislosti s tímto atributem použít, a tak dále. Dokumentace, kterou napíšete ve schématu evitaDB, je propagována do všech vašich API. Více o této projekci si můžete přečíst ve specializovaných kapitolách dokumentace o Web API.

## Mutace a verzování

Schéma lze měnit pouze pomocí tzv. *mutací*. Ačkoliv je tento přístup poněkud zdlouhavý, má pro systém několik velkých výhod:

- **mutace představuje izolovanou změnu schématu** – to znamená, že klient provádějící změnu schématu posílá na server pouze rozdíly, což šetří síťový provoz a také umožňuje serverové logice, že nemusí interně řešit rozdíly
- **mutace je přímo použita jako položka [WAL](../deep-dive/transactions.md#2-zápis-do-write-ahead-logu)** – mutace představuje atomickou operaci v transakčním logu, který je distribuován napříč clusterem, a také místo, kde dochází k řešení konfliktů (pokud server obdrží podobné mutace ze dvou paralelních sezení, snadno rozhodne, zda vyhodit výjimku souběžné změny – pokud jsou mutace stejné, není konflikt; pokud jsou různé, první mutace je přijata a druhá odmítnuta s výjimkou)

Schéma je verzované – pokaždé, když je provedena mutace schématu, jeho číslo verze se zvýší o jedna. Pokud máte na straně klienta dvě instance schématu, snadno zjistíte, zda jsou stejné porovnáním jejich čísla verze, a pokud ne, která z nich je novější.

<Note type="question">

<NoteTitle toggles="true">

##### Opravdu musím všechny mutace psát ručně?
</NoteTitle>

Doufejme, že ne. Uvědomujeme si, že psaní mutací je zdlouhavé, a proto poskytujeme lepší podporu v našich driverech. Klientské drivery obalují neměnná schémata do builder objektů, takže můžete jednoduše volat metody pro úpravu a builder na konci vygeneruje seznam mutací. Viz [příklad](api/schema-api.md#deklarativní-definice-schématu).

Pokud však chcete používat evitaDB na platformě, která ještě není podporována konkrétním klientským driverem, musíte pracovat přímo s našimi webovými API, které přijímají pouze mutace, a nezbývá vám nic jiného než psát mutace přímo nebo si napsat vlastní klientský driver. Ale můžete jej dát jako open source a pomoci komunitě. Dejte nám o tom vědět!

</Note>

Všechny mutace schématu implementují rozhraní <LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/SchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/ISchemaMutation.cs</SourceClass></LS>

## Struktura

Existují následující typy schémat:

- [schéma katalogu](#katalog)
- [schéma entity](#entita)
- [schéma atributu](#atributy)
- [schéma složeného atributu pro řazení](#složené-řaditelné-atributy)
- [schéma asociovaných dat](#asociovaná-data)
- [schéma reference](#reference)

### Katalog

Schéma katalogu obsahuje seznam [schémat entit](#entita), `name` a `description` katalogu. Také uchovává
slovník [globálních schémat atributů](#globální-schéma-atributu), která mohou být sdílena mezi více
[schématy entit](#entita).

<Note type="info">

<NoteTitle toggles="true">

##### Požadavky na názvy a varianty názvů
</NoteTitle>

Každý pojmenovaný datový objekt – [katalog](#katalog), [entita](#entita), [atribut](#atributy),
[asociovaná data](#asociovaná-data) a [reference](#reference) musí být v rámci svého nadřazeného rozsahu
jednoznačně identifikovatelný svým názvem.

Logika validace názvů a rezervovaná slova jsou obsaženy ve třídě <LS to="j,e,r,g"><SourceClass>evita_common/src/main/java/io/evitadb/utils/ClassifierUtils.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Utils/ClassifierUtils.cs</SourceClass></LS>.

V každém schématu pojmenovaného objektu existuje také speciální vlastnost `nameVariants`. Obsahuje varianty
názvu objektu v různých "vývojářských" notacích jako *camelCase*, *PascalCase*, *snake_case* a podobně. Kompletní
výčet naleznete v
<LS to="j,e,r,g"><SourceClass>evita_external_api/evita_external_api_core/src/main/java/io/evitadb/externalApi/api/catalog/schemaApi/model/NameVariantsDescriptor.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Utils/NamingConvention.cs</SourceClass></LS>.

</Note>

<Note type="info">

<NoteTitle toggles="false">

##### Seznam mutací souvisejících s katalogem
</NoteTitle>

Mutace na nejvyšší úrovni:

- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/engine/CreateCatalogSchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Catalogs/CreateCatalogSchemaMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/engine/RemoveCatalogSchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Catalogs/RemoveCatalogSchemaMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/engine/ModifyCatalogSchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Catalogs/ModifyCatalogSchemaMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/engine/ModifyCatalogSchemaNameMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Catalogs/ModifyCatalogSchemaNameMutation.cs</SourceClass></LS>**

V rámci `ModifyCatalogSchemaMutation` můžete použít mutace:

- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/catalog/ModifyCatalogSchemaDescriptionMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Catalogs/ModifyCatalogSchemaDescriptionMutation.cs</SourceClass></LS>**

A [mutace entit na nejvyšší úrovni](#entita).

<LS to="j,c">
Schéma katalogu je popsáno ve:
<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/CatalogSchemaContract.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/ICatalogSchema.cs</SourceClass></LS>
</LS>

</Note>

#### Globální schéma atributu

Globální schéma atributu má stejnou strukturu jako [schéma atributu](#atributy) s jednou další
charakteristikou. Globální atribut může být nastaven jako `uniqueGlobally`, což znamená, že hodnoty takového atributu musí být
jedinečné napříč všemi entitami a typy entit v celém katalogu.

<Note type="question">

<NoteTitle toggles="true">

##### K čemu je dobrá globální jedinečnost?
</NoteTitle>

Je užitečná například pro URL entity, které chceme mít přirozeně jedinečné mezi všemi entitami v katalogu. Globálně
jedinečný atribut nám umožňuje požádat evitaDB o entitu s konkrétní hodnotou, aniž bychom předem znali její typ.
To řeší případ, kdy do vaší aplikace dorazí nový požadavek a vy potřebujete zjistit, zda existuje entita,
která mu odpovídá (bez ohledu na to, zda jde o produkt, kategorii, značku, skupinu nebo jakékoliv jiné typy ve vašem projektu).
</Note>

Globální atribut může být také použit jako "definice slovníku" pro atribut, který je využíván ve více kolekcích entit,
a chceme zajistit, že bude ve všech pojmenován a popsán stejně. Kolekce entit nemůže definovat atribut se stejným názvem
jako globální atribut. Může pouze "použít" globální atribut s tímto názvem a tím sdílet jeho kompletní definici.

<Note type="info">

<NoteTitle toggles="false">

##### Seznam mutací souvisejících s globálním atributem
</NoteTitle>

- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/attribute/CreateGlobalAttributeSchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Attributes/CreateGlobalAttributeSchemaMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/attribute/UseGlobalAttributeSchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Attributes/UseGlobalAttributeSchemaMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/attribute/SetAttributeSchemaGloballyUniqueMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Attributes/SetAttributeSchemaGloballyUniqueMutation.cs</SourceClass></LS>**

A samozřejmě všechny [standardní mutace atributů](#atributy).

<LS to="j,c">
Globální schéma atributu je popsáno ve:
<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/GlobalAttributeSchemaContract.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/IGlobalAttributeSchema.cs</SourceClass></LS>
</LS>

</Note>

### Entita

Schéma entity obsahuje informace o `name`, `description` a:

- [povolení generování primárního klíče](#generování-primárního-klíče)
- [limity evoluce](#evoluce)
- [povolené jazyky a měny](#jazyky-a-měny)
- [povolení hierarchické struktury](#umístění-v-hierarchii)
- [povolení cenových informací](#ceny)
- [atributy](#atributy)
- [složené atributy pro řazení](#složené-řaditelné-atributy)
- [asociovaná data](#asociovaná-data)
- [reference](#reference)

Schéma entity může být označeno jako *zastaralé*, což se promítne do generované dokumentace webového API.

<Note type="info">

<NoteTitle toggles="false">

##### Seznam mutací souvisejících s typem entity
</NoteTitle>

<LS to="j,e,r,g">

Mutace entity na nejvyšší úrovni:

- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/catalog/CreateEntitySchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Catalogs/CreateEntitySchemaMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/catalog/RemoveEntitySchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Catalogs/RemoveEntitySchemaMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/catalog/ModifyEntitySchemaNameMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Catalogs/ModifyEntitySchemaNameMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/catalog/ModifyEntitySchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Catalogs/ModifyEntitySchemaMutation.cs</SourceClass></LS>**

V rámci `ModifyEntitySchemaMutation` můžete použít mutace:

- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/entity/ModifyEntitySchemaDescriptionMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Entities/ModifyEntitySchemaDescriptionMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/entity/ModifyEntitySchemaDeprecationNoticeMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Entities/ModifyEntitySchemaDeprecationNoticeMutation.cs</SourceClass></LS>**

</LS>

<LS to="j,c">
Schéma entity je popsáno ve:
<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/EntitySchemaContract.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/IEntitySchema.cs</SourceClass></LS>
</LS>

</Note>

#### Generování primárního klíče

Pokud je povoleno generování primárního klíče, evitaDB přiřadí unikátní
<LS to="j,e,r,g">[int](https://docs.oracle.com/javase/tutorial/java/nutsandbolts/datatypes.html)</LS>
<LS to="c">[int](https://learn.microsoft.com/en-us/dotnet/api/system.int32)</LS> číslo nově vložené entitě.
Primární klíč vždy začíná hodnotou `1` a zvyšuje se o `1`. evitaDB zaručuje jeho jedinečnost v rámci stejného
typu entity. Takto generované primární klíče jsou optimální pro binární operace ve využívaných datových strukturách.

<Note type="info">

<NoteTitle toggles="false">

##### Seznam mutací souvisejících s primárním klíčem
</NoteTitle>

V rámci `ModifyEntitySchemaMutation` můžete použít mutaci:

- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/entity/SetEntitySchemaWithGeneratedPrimaryKeyMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Entities/SetEntitySchemaWithGeneratedPrimaryKeyMutation.cs</SourceClass></LS>**

</Note>

#### Evoluce

Doporučujeme přístup "schema-first", ale existují případy, kdy se nechcete zabývat schématem a chcete pouze
vkládat a dotazovat data (například při rychlém prototypování). Když je vytvořen nový [katalog](data-model.md#katalog), je nastaven
do režimu "automatické evoluce", kdy se schéma přizpůsobuje datům při prvním vložení. Pokud chcete mít nad schématem
přísnou kontrolu, musíte evoluci omezit změnou výchozího schématu. V přísném režimu evitaDB vyhodí výjimku,
pokud vstupní data porušují schéma.

Stále musíte ručně vytvořit [kolekce entit](data-model.md#kolekce), ale poté můžete ihned vkládat
svá data a schéma se podle toho vytvoří. Existující schémata budou při každém vkládání/aktualizaci entity stále validována –
nebude vám dovoleno uložit stejný atribut jednou jako číslo a podruhé jako řetězec. První použití nastaví schéma,
které musí být od té chvíle respektováno.

<Note type="info">
Pokud má první entita svůj primární klíč, evitaDB očekává, že všechny entity budou mít při vkládání nastavený primární klíč.
Pokud má první entita primární klíč nastaven na `NULL`, evitaDB pro vás vygeneruje primární klíče a odmítne
externí primární klíče. Nová schémata atributů jsou implicitně vytvořena jako `nullable`, `filterable` a datové typy,
které nejsou polem, jako `sortable`. To znamená, že klient může ihned filtrovat/řadit téměř podle čehokoliv, ale samotná databáze
bude spotřebovávat mnoho prostředků. Reference budou vytvořeny jako `indexed`, ale ne `faceted`.
</Note>

Existuje několik dílčích uvolněných režimů mezi přísným a plně automatickým režimem evoluce – podrobnosti viz
<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/EvolutionMode.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/EvolutionMode.cs</SourceClass></LS>.
Například – můžete přísně kontrolovat celé schéma, kromě nových definic jazyků nebo měn, které je
povoleno přidávat automaticky při prvním použití.

<Note type="info">

<NoteTitle toggles="false">

##### Seznam mutací souvisejících s režimem evoluce
</NoteTitle>

V rámci `ModifyEntitySchemaMutation` můžete použít mutace:

- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/entity/AllowEvolutionModeInEntitySchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Entities/AllowEvolutionModeInEntitySchemaMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/entity/DisallowEvolutionModeInEntitySchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Entities/DisallowEvolutionModeInEntitySchemaMutation.cs</SourceClass></LS>**

</Note>

#### Jazyky a měny

Schéma určuje seznam povolených měn a jazyků. Předpokládáme, že seznam povolených měn/jazyků bude poměrně krátký
(jednotky, maximálně nižší desítky) a pokud je systém zná předem, může generovat výčty pro každou z nich ve webových API.
To pomáhá vývojářům psát dotazy s automatickým doplňováním. Dalším pozitivním efektem je, že e-commerce systémy
často nerozšiřují seznam používaných měn nebo jazyků (protože je s tím spojeno mnoho manuálních operací) a mít povolenou
množinu hlídanou systémem eliminuje možnost vložení neplatných cen nebo lokalizací omylem.

<Note type="question">

<NoteTitle toggles="true">

##### Proč nejsou v schématu uvedeny ceníky, když měny ano?
</NoteTitle>

Ceníky jsou blíže "datům" než jazyky nebo měny. Sada ceníků se očekává, že se bude měnit velmi často
a jejich počet může dosáhnout vysoké kardinality (tisíce, desetitisíce). Nebylo by praktické generovat
výčtové hodnoty pro každý z nich a měnit schémata Web API pokaždé, když je ceník přidán nebo odebrán.
</Note>

<Note type="info">

<NoteTitle toggles="false">

##### Seznam mutací souvisejících s jazyky & měnami
</NoteTitle>

V rámci `ModifyEntitySchemaMutation` můžete použít mutace:

- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/entity/AllowCurrencyInEntitySchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Entities/AllowCurrencyInEntitySchemaMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/entity/DisallowCurrencyInEntitySchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Entities/DisallowCurrencyInEntitySchemaMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/entity/AllowLocaleInEntitySchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Entities/AllowLocaleInEntitySchemaMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/entity/DisallowLocaleInEntitySchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Entities/DisallowLocaleInEntitySchemaMutation.cs</SourceClass></LS>**

</Note>

#### Umístění v hierarchii

Pokud je povoleno umístění v hierarchii, mohou entity tohoto typu tvořit stromovou strukturu. Každá entita může mít maximálně
jednoho rodiče a nula nebo více potomků. Ani hloubka stromu, ani počet sourozenců na každé úrovni není omezen.

Povolení umístění v hierarchii znamená vytvoření nového
<SourceClass>evita_engine/src/main/java/io/evitadb/index/hierarchy/HierarchyIndex.java</SourceClass> pro daný
typ entity. Pokud jiná entita odkazuje na hierarchickou entitu a reference je označena jako *indexed*, entity
odkazující na každou hierarchickou entitu jsou indexovány zvlášť, což umožňuje rychlé vyhodnocení
[filtračních podmínek `withinHierarchy`](../query/filtering/hierarchy.md). S úrovní indexace `FOR_FILTERING_AND_PARTITIONING`
[indexing level](#indexování-referencí) dostane každá odkazovaná hierarchická entita svůj vlastní
<SourceClass>evita_engine/src/main/java/io/evitadb/index/ReducedEntityIndex.java</SourceClass>, který také obsahuje
redukované indexy atributů a cen odkazujících entit. S úrovní `FOR_FILTERING` dostane hierarchická entita
odkazovaná více entitami také svůj vlastní
<SourceClass>evita_engine/src/main/java/io/evitadb/index/ReducedEntityIndex.java</SourceClass>, zatímco entita
odkazovaná pouze jednou entitou je uchována jako řádek v
<SourceClass>evita_engine/src/main/java/io/evitadb/index/VirtualReferencePartitionIndex.java</SourceClass> reference.

##### Osiřelé uzly hierarchie

Typickým problémem při vytváření stromové struktury je pořadí, ve kterém jsou uzly do stromu připojovány. Aby byl strom
konzistentní, mělo by se začít od kořenových uzlů a postupně sestupovat po ose jejich potomků. To však není vždy snadné,
například při kopírování existujícího stromu do externího systému (pro skriptování je mnohem jednodušší a výkonnější
indexovat dávkově podle přirozeného pořadí záznamů). Podobná situace nastává, když je potřeba odstranit mezilehlý uzel stromu,
ale jeho potomky nikoliv. Můžeme vývojáře nutit, aby před odstraněním rodiče převedli potomky k jiným rodičům, ale často
nemají přímou kontrolu nad pořadím operací a nemohou to snadno udělat.

Proto evitaDB rozpoznává tzv. **osiřelé uzly hierarchie**. Osiřelý uzel je uzel, který se deklaruje jako potomek
rodičovského uzlu s určitým primárním klíčem, který evitaDB zatím nezná (nebo samotný osiřelý uzel). Osiřelé uzly se
neúčastní vyhodnocování [dotazů na hierarchické struktury](../query/filtering/hierarchy.md),
ale jsou přítomny v indexu. Pokud je uzel s odkazovaným primárním klíčem připojen do hlavního stromu hierarchie,
osiřelé uzly (podstromy) jsou také připojeny. Tímto způsobem se strom hierarchie nakonec stane konzistentním.

<Note type="info">

<NoteTitle toggles="false">

##### Seznam mutací souvisejících s umístěním v hierarchii
</NoteTitle>

V rámci `ModifyEntitySchemaMutation` můžete použít mutaci:

- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/entity/SetEntitySchemaWithHierarchyMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Entities/SetEntitySchemaWithHierarchyMutation.cs</SourceClass></LS>**

</Note>

### Ceny

Pokud jsou ceny povoleny, mohou mít entity tohoto typu sadu cen přiřazených a mohou být
[vyfiltrovány](../query/filtering/price.md) a [seřazeny](../query/ordering/price.md) podle cenových omezení. Jedna entita
může mít nula nebo více cen (systém je navržen pro situace, kdy má entita desítky nebo stovky cen přiřazených).
Pro každou kombinaci `priceList` a `currency` existuje speciální
<SourceClass>evita_engine/src/main/java/io/evitadb/index/price/PriceListAndCurrencyPriceSuperIndex.java</SourceClass>.

<Note type="info">

<NoteTitle toggles="false">

##### Seznam mutací souvisejících s umístěním v hierarchii
</NoteTitle>

V rámci `ModifyEntitySchemaMutation` můžete použít mutaci:

- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/entity/SetEntitySchemaWithPriceMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Entities/SetEntitySchemaWithPriceMutation.cs</SourceClass></LS>**

</Note>

### Atributy

Typ entity může mít nula nebo více atributů. Systém je navržen pro situace, kdy má entita desítky atributů. Měli byste věnovat pozornost počtu atributů `filterable` / `sortable` / `unique`. Pro každý filterovatelný atribut existuje samostatná instance
<SourceClass>evita_engine/src/main/java/io/evitadb/index/attribute/FilterIndex.java</SourceClass>, pro každý řaditelný atribut <SourceClass>evita_engine/src/main/java/io/evitadb/index/attribute/SortIndex.java</SourceClass> a pro každý unikátní atribut <SourceClass>evita_engine/src/main/java/io/evitadb/index/attribute/UniqueIndex.java</SourceClass>
nebo <SourceClass>evita_engine/src/main/java/io/evitadb/index/attribute/GlobalUniqueIndex.java</SourceClass>. Atributy, které nejsou `filterable` / `sortable` / `unique`, nespotřebovávají operační paměť.

Atribut, který nese filtr index, může navíc využít [akcelerátor filtru](#akcelerátory-filtru), což přináší rychlejší odpovědi na určité podmínky za cenu větší paměti a vyšší zátěže při zápisu.

<LS to="j,e,r,g">

Schéma atributu může být označeno jako `localized`, což znamená, že má smysl pouze v konkrétním
<LS to="j,e,r,g">[locale](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Locale.html)</LS>
<LS to="c">[locale](https://learn.microsoft.com/en-us/dotnet/api/system.globalization.cultureinfo)</LS>.
</LS>

Schéma atributu může být označeno jako *deprecated* (zastaralé), což se projeví i v generované dokumentaci webového API.

<Note type="info">

<NoteTitle toggles="false">

##### Seznam mutací souvisejících s atributem
</NoteTitle>

V rámci `ModifyEntitySchemaMutation` můžete použít mutace:

- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/attribute/CreateAttributeSchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Attributes/CreateAttributeSchemaMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/attribute/RemoveAttributeSchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Attributes/RemoveAttributeSchemaMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/attribute/ModifyAttributeSchemaNameMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Attributes/ModifyAttributeSchemaNameMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/attribute/ModifyAttributeSchemaDescriptionMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Attributes/ModifyAttributeSchemaDescriptionMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/attribute/ModifyAttributeSchemaDefaultValueMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Attributes/ModifyAttributeSchemaDefaultValueMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/attribute/ModifyAttributeSchemaDeprecationNoticeMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Attributes/ModifyAttributeSchemaDeprecationNoticeMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/attribute/ModifyAttributeSchemaTypeMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Attributes/ModifyAttributeSchemaTypeMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/attribute/SetAttributeSchemaAcceleratedMutation.java</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/attribute/SetAttributeSchemaFilterableMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Attributes/SetAttributeSchemaFilterableMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/attribute/SetAttributeSchemaLocalizedMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Attributes/SetAttributeSchemaLocalizedMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/attribute/SetAttributeSchemaNullableMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Attributes/SetAttributeSchemaNullableMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/attribute/SetAttributeSchemaRepresentativeMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Attributes/SetAttributeSchemaRepresentativeMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/attribute/SetAttributeSchemaSortableMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Attributes/SetAttributeSchemaSortableMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/attribute/SetAttributeSchemaUniqueMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Attributes/SetAttributeSchemaUniqueMutation.cs</SourceClass></LS>**

<LS to="j,c">
Schéma atributu je popsáno zde:
<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/AttributeSchemaContract.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/IAttributeSchema.cs</SourceClass></LS>
</LS>

</Note>

<Note type="warning">

<NoteTitle toggles="false">

##### Přejmenování atributu nepřenáší již uložená data
</NoteTitle>

`ModifyAttributeSchemaNameMutation` přesune atribut na nové jméno ve schématu – katalogu, entity nebo reference – a globální atribut je přejmenován ve všech entitách, které jej používají. Hodnoty entit, které jsou již uloženy, a indexy z nich vytvořené, zůstávají pod starým jménem; jejich přesun spolu se schématem je sledován v [issue #409](https://github.com/FgForrest/evitaDB/issues/409). Pokud kolekce obsahuje entity, přejmenování je přijato a server zapíše varování, ale filtrování a řazení podle nového jména najde jen entity zapsané po přejmenování. Atribut, který deklaruje [akcelerátor filtru](#akcelerátory-filtru), nelze přejmenovat v kolekci, která již obsahuje entity: index akcelerátoru lze spustit pouze pro jméno, pod kterým ještě nejsou žádné hodnoty, a protože přejmenování data nepřesouvá, může nové jméno stále obsahovat hodnoty atributu, který byl přejmenován nebo odstraněn. Spuštění indexu nad nimi by způsobilo selhání každého zápisu atributu i další načtení katalogu, proto je takové přejmenování odmítnuto, dokud issue #409 nepřenese uložená data spolu s ním.

Přejmenujte atribut před vložením první entity. Pro katalog, který již obsahuje data, je postup stejný jako pro [akcelerátory filtru](#tento-akcelerátor-nelze-zapnout-pro-již-existující-data): vytvořte nový katalog s přejmenovaným atributem, nahrajte do něj data a nahraďte jím původní katalog. Verze před 2026.3 ponechávaly atribut pod starým jménem vedle přejmenovaného; takový zbytek lze odstranit pomocí `RemoveAttributeSchemaMutation`.

</Note>

#### Výchozí hodnota

Atribut může mít definovanou výchozí hodnotu. Tato hodnota se použije při vytvoření nové entity, pokud není konkrétnímu atributu přiřazena žádná hodnota. V žádné jiné situaci na výchozí hodnotě nezáleží.

#### Povolený počet desetinných míst

Nastavení povolených desetinných míst (`indexedDecimalPlaces` ve schématu atributu) je optimalizace, která umožňuje převod bohatých číselných typů (například
<LS to="j,e,r,g">[BigDecimal](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/math/BigDecimal.html)</LS><LS to="c">[decimal](https://learn.microsoft.com/en-us/dotnet/api/system.decimal)</LS> pro přesné
zobrazení čísel) na primitivní typ <LS to="j,e,r,g">[int](https://docs.oracle.com/javase/tutorial/java/nutsandbolts/datatypes.html)</LS><LS to="c">[int](https://learn.microsoft.com/en-us/dotnet/api/system.int32)</LS>, který je mnohem kompaktnější a lze jej využít pro rychlé binární vyhledávání v poli/bitsetu. Původní bohatý formát je stále přítomen v kontejneru atributu, ale interně databáze používá primitivní formu, pokud je atribut součástí podmínek filtru nebo řazení.

Pro získání primitivní formy je číslo vynásobeno deseti na hodnotu povolených desetinných míst a zaokrouhleno na nejbližší celé číslo, v případě rovnosti směrem od nuly: při dvou povolených desetinných místech je `1.234` indexováno jako `123` a `1.235` jako `124`. Číslice za povolenými desetinnými místy nejsou odmítnuty – entita uchovává číslo přesně tak, jak bylo zapsáno, a vrací jej nezměněné, pouze indexy tyto číslice nevidí. Dvě čísla, která se zaokrouhlí na stejné celé číslo – při dvou povolených desetinných místech `1.2251` a `1.2349` jsou obě indexovány jako `123` – jsou tedy pro filtrování, řazení a unikátnost jedna hodnota: odpovídají stejným filtračním podmínkám, unikátní atribut přijme pouze jedno z nich a řazení podle atributu je považuje za stejná a řadí je podle primárního klíče. Číslo v podmínce filtru se zaokrouhluje stejným způsobem před porovnáním. Výjimkou je [compound řaditelný atribut](#složené-řaditelné-atributy) – ten řadí podle přesného čísla.

Výchozí hodnota je nula povolených desetinných míst, takže atribut, který je nenastaví, je filtrován a řazen podle celých čísel. Průměrné hodnocení potřebuje alespoň jedno: při nule jsou `4.5` a `4.8` obě indexovány jako `5` a řazení podle hodnocení je nerozliší.

Zaokrouhlování udržuje index malý: atribut může obsahovat velká celá čísla v některých entitách a mnoho desetinných míst v jiných a každé z nich se musí vejít do primitivní formy. Zvolte povolený počet desetinných míst tak, aby každé číslo vynásobené deseti na jejich hodnotu se stále vešlo do rozsahu int. Číslo, které se nevejde, nelze indexovat – zápis do filterovatelného, řaditelného nebo unikátního atributu selže s výjimkou a dotaz, který filtruje entity podle takového čísla, je odmítnut.

Nastavte povolený počet desetinných míst před vložením první entity. evitaDB nepřekóduje hodnoty, které jsou již indexovány, když se nastavení změní. Pro katalog, který již obsahuje data, vytvořte nový katalog se změněným nastavením, nahrajte do něj data a nahraďte jím původní katalog. Přeindexování uložených dat při změně schématu je sledováno v [issue #409](https://github.com/FgForrest/evitaDB/issues/409).

#### Akcelerátory filtru

Označení atributu jako `filterable` nebo `unique` vytvoří index, který najde entity podle přesné hodnoty nebo podle rozsahu hodnot, aniž by procházel ostatní. Ne každý dotaz však může takový index použít. *Podřetězcový* dotaz – „dej mi produkty, jejichž kód obsahuje někde `epix`“ – nemůže, protože index seřazený podle celých hodnot nic neříká o tom, co je uprostřed nich. evitaDB proto odpovídá tak, že zkoumá každou odlišnou hodnotu tohoto atributu jednu po druhé. Na kolekci s několika tisíci odlišnými hodnotami je to zcela rychlé; na kolekci se stovkami tisíc je to nejpomalejší část dotazu.

**Akcelerátor filtru** je dodatečný index, který evitaDB udržuje vedle běžného indexu, aby na takový dotaz mohla odpovědět přímo. Akcelerátory nejsou nikdy zapínány automaticky: každý zabírá paměť po celou dobu, kdy jsou data načtena, a každý zápis nebo aktualizace tohoto atributu je kvůli tomu o něco dražší. Deklarujete pouze ty, které vaše dotazy skutečně potřebují, na atributech, které je skutečně potřebují, a za ostatní nic neplatíte.

Dostupné akcelerátory jsou konstanty v
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/AttributeFilterAccelerator.java</SourceClass>.
Každá konstanta označuje *schopnost, kterou index získává*, nikdy ne datovou strukturu, která ji poskytuje – struktura je interní detail a může se mezi verzemi měnit.

##### Deklarace akcelerátoru

Akcelerátor se deklaruje na atributu, vedle `filterable` / `unique` / `sortable`, ale nezávisle na nich.

<LS to="j">

```java
entitySchemaBuilder
	.withAttribute(
		"code", String.class,
		whichIs -> whichIs
			.unique()
			.acceleratedFor(AttributeFilterAccelerator.SUBSTRING_SEARCH)
	);
```

</LS>

Na builderu schématu atributu jsou dostupné čtyři metody:

<dl>
    <dt>`acceleratedFor(accelerators...)`</dt>
    <dd>deklaruje uvedené akcelerátory ve výchozím rozsahu – tedy pro entity, které jsou aktivní, nikoli archivované</dd>
    <dt>`acceleratedForInScope(scope, accelerators...)`</dt>
    <dd>deklaruje je pro jeden konkrétní [scope](#scopy), takže můžete akcelerovat živá data bez placení za stejný index nad archivovanými daty</dd>
    <dt>`nonAcceleratedFor(accelerators...)`</dt>
    <dd>odebere uvedené akcelerátory ze všech rozsahů</dd>
    <dt>`nonAcceleratedForInScope(scope, accelerators...)`</dt>
    <dd>odebere je pouze z jednoho rozsahu</dd>
</dl>

Akcelerátor zrychluje **existující** index, takže musí existovat index, který akceleruje: rozsah, ve kterém jej deklarujete, musí být také `filterable` nebo `unique`, jinak je deklarace odmítnuta. Stačí jeden z těchto příznaků – `unique` atribut je indexován ve stejné struktuře jako `filterable` – není tedy nutné deklarovat oba jen kvůli akcelerátoru.

##### Vyhledávání podřetězce

`SUBSTRING_SEARCH` je aktuálně jediný akcelerátor. Zrychluje
[`attributeContains`](../query/filtering/string.md#attribut-obsahuje) a
[`attributeEndsWith`](../query/filtering/string.md#attribut-končí-na). Nikdy nemění *které* entity tyto podmínky vrátí – výsledky jsou identické s akcelerátorem i bez něj – pouze rychlost jejich nalezení.

**Jak to funguje.** Každý další kompromis vychází přímo z tohoto principu, proto stojí za to jej popsat. Když je akcelerátor zapnutý, evitaDB rozdělí každou hodnotu atributu na překrývající se tříznakové sekvence: `garmin` se stane `gar`, `arm`, `rmi`, `min`. Pro každou takovou sekvenci si pamatuje, které hodnoty ji obsahují. Vyhledávací vzor se rozdělí stejným způsobem a pouze hodnota obsahující *všechny* sekvence vzoru může potenciálně odpovídat – evitaDB tedy protne tyto seznamy a pak přesně ověří hrst přeživších kandidátů. Místo zkoumání každé odlišné hodnoty zkoumá pouze ty, které už vypadají slibně.

<Note type="question">

<NoteTitle toggles="true">

##### Proč není akcelerováno i `attributeStartsWith`?

</NoteTitle>

Protože už je rychlé a akcelerátor by jej zpomalil. Hodnoty jsou drženy v seřazeném pořadí, takže vše začínající stejným prefixem je pohromadě: evitaDB skočí přímo na první takovou hodnotu a čte dál, dokud prefix odpovídá, aniž by se dotkla zbytku. Směrování přes akcelerátor by znamenalo protínání seznamů sekvencí a pak ověřování kandidátů – více práce pro stejný výsledek.

</Note>

**Kde jej lze deklarovat.** Při změně schématu se kontroluje každé z následujících pravidel a změna je odmítnuta, pokud není splněno:

<dl>
    <dt>typ atributu je `String` nebo `String[]`</dt>
    <dd>pouze text lze rozdělit na podřetězce; žádný jiný datový typ nelze</dd>
    <dt>jde o atribut entity, ne reference</dt>
    <dd>atributy sdílené napříč celým katalogem také vyhovují, ale atributy připojené k
    [reference](#reference) nikoli. Index je veden na úrovni kolekce entit a nikdy nevidí hodnoty uložené na referencích. Plán je tuto restrikci v budoucí verzi odstranit</dd>
    <dt>kolekce entit ještě neobsahuje žádné entity</dt>
    <dd>index se plní při vkládání entit a evitaDB nemá způsob, jak jej zpětně vytvořit pro již uložená data – akcelerátor tedy musí být deklarován před vložením první entity. Přijetí později by nezahrnulo pouze uložené entity: index čísluje odlišné hodnoty atributu od úplně první a hodnoty již uložené nelze očíslovat zpětně, takže další zápis atributu i další načtení katalogu by selhaly</dd>
</dl>

<Note type="warning">

<NoteTitle toggles="false">

##### Tento akcelerátor nelze zapnout pro již existující data
</NoteTitle>

Protože deklarace je odmítnuta v kolekci, která již obsahuje entity, není možné akcelerátor zapnout v existujícím, naplněném katalogu přímo.

Dnešní cesta je vytvořit nový katalog, deklarovat v něm akcelerátor před vložením jakýchkoli dat, nahrát do něj data a pak původní katalog nahradit novým. Počítejte s tím při plánování migrace – jde o plný reimport, nikoli jen úpravu schématu. Změny schématu, které přeindexují již uložená data, jsou sledovány v [issue #409](https://github.com/FgForrest/evitaDB/issues/409).

</Note>

**Rozhodování, které atributy akcelerovat.** Náklady na paměť se platí za každý atribut a jsou značné, proto toto rozhodnutí zasluhuje více pozornosti než prosté příznaky `filterable` / `sortable` / `unique`:

- **Nejvíce profitují krátké hodnoty složené z mnoha různých znaků** – kódy produktů, katalogová čísla, názvy.
  Čím rozmanitější znaky, tím vzácnější je každá tříznaková sekvence a tím méně kandidátů je třeba ověřit.
- **Nejméně profitují dlouhé hodnoty složené z mála různých znaků.** Nejhorší případ je dlouhý čistě číselný identifikátor: s pouhými deseti číslicemi se některé tříciferné sekvence vyskytují ve třetině všech hodnot, takže průnik téměř nic nezúží a ověřovací krok stejně udělá většinu práce.
- **Hodnoty kratší než tři znaky nelze indexovat vůbec** a stejně tak vzory pro hledání kratší než tři znaky – tyto dotazy tiše přepnou na zkoumání každé hodnoty. Atribut, který je dotazován pouze jedno- nebo dvouznakovými vzory, z akcelerátoru nic nezíská, ale stále za něj platí plnou cenu.
- **Dvakrát zvažte hash, URL a dlouhý volný text.** Tyto atributy jsou nejdražší na akceleraci, protože téměř každá hodnota je odlišná a dlouhá. Na katalogu obsahu s přibližně milionem článků stál jeden dlouhý textový atribut sám asi 159 MB heapu, zatímco atribut, jehož hodnoty se často opakovaly, asi 21 MB. Akcelerace hrstky atributů, které byly skutečně hledány podřetězcem, stála asi 184 MB celkem; akcelerace všech textových atributů v tomtéž katalogu by stála 743 MB, většinu z toho by zabraly hash, identifikátory a URL, ve kterých nikdo nikdy nehledal.

**evitaDB akcelerátor nemusí vždy použít, záměrně.** Před použitím odhadne engine, kolik hodnot lze vzorem vyloučit. Pokud je vzor tak častý, že by odpovídal velké části hodnot stejně, je průchod akcelerátorem pomalejší než prostý průchod a použije se místo toho prostý průchod. Tento odhad je záměrně opatrný, takže občas je dotaz prohledán, i když by akcelerátor odpověděl rychleji. Výsledky jsou v obou případech stejné.

**Dotazy zapsané z vnitřku read-write session jsou vždy prohledány.** Akcelerátor odpovídá z poslední publikované verze dat, takže nemůže vidět změny, které otevřená transakce provedla, ale ještě neuložila. Místo toho, aby vrátila odpověď, která je ignoruje, evitaDB přepne na průchod pro celý takový dotaz. To je důležité pro import nebo synchronizační úlohu, která čte s `attributeContains` ze stejné session, do které zapisuje: výsledky jsou správné, ale dorazí rychlostí průchodu. Pro akcelerovanou cestu čtěte ze samostatné read-only session (`evita.queryCatalog(...)`).

### Složené řaditelné atributy

Složený řaditelný atribut je virtuální atribut složený z hodnot několika jiných atributů, který lze použít pouze pro řazení. evitaDB vyžaduje předem připravený index řazení, aby mohla entity řadit. Tato skutečnost činí řazení mnohem rychlejším než ad-hoc řazení podle hodnoty atributu. Mechanismus řazení v evitaDB je také poněkud odlišný od toho, na co můžete být zvyklí. Pokud řadíte entity podle dvou atributů v klauzuli `orderBy` dotazu, evitaDB je nejprve seřadí podle prvního atributu (pokud je přítomen) a pak podle druhého (ale pouze ty, kde první atribut chybí). Když první řazení porovnává hodnoty řaditelného atributu nebo n-tice složeného atributu, primární klíče rozbíjejí remízy ve směru tohoto řazení. Atributy `Predecessor` a `ReferencedEntityPredecessor` následují své řetězcové pořadí. Pokud chceme použít rychlé „předřazené“ indexy, není jiná cesta,
protože sekundární pořadí by nebylo známo až do času dotazu.

Toto výchozí chování řazení podle více atributů není vždy žádoucí, proto evitaDB umožňuje definovat složený řaditelný atribut, což je virtuální atribut složený z hodnot několika jiných atributů. evitaDB také umožňuje určit pořadí „předřazeného“ chování (vzestupně/sestupně) pro každý z těchto atributů a také chování pro hodnoty NULL (první/poslední), pokud atribut v entitě zcela chybí. Složený řaditelný atribut se pak použije v klauzuli `orderBy` dotazu místo zadávání více jednotlivých atributů, aby bylo dosaženo očekávaného chování řazení při zachování rychlosti „předřazených“ indexů.
Atributy typu `Predecessor` nebo `ReferencedEntityPredecessor` nemohou být složenými prvky.

Složený řaditelný atribut je vytvořen pouze tehdy, pokud je v entitě přítomen alespoň jeden z jeho atributů. Tato skutečnost je
zásadní pro standardní mechanismus řazení v evitaDB, kde jsou takové entity předány dalšímu řadiči definovanému v dotazu (nebo jsou řazeny podle primárního klíče vzestupně, pokud není definován žádný jiný řadič).

Schéma složeného řaditelného atributu může být označeno jako *deprecated* (zastaralé), což se projeví i v generované dokumentaci webového API.

<Note type="info">

<NoteTitle toggles="false">

##### Seznam mutací souvisejících se složeným řaditelným atributem
</NoteTitle>

V rámci `ModifyEntitySchemaMutation` můžete použít mutace:

- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/sortableAttributeCompound/CreateSortableAttributeCompoundSchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/SortableAttributeCompounds/CreateSortableAttributeCompoundSchemaMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/sortableAttributeCompound/RemoveSortableAttributeCompoundSchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/SortableAttributeCompounds/RemoveSortableAttributeCompoundSchemaMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/sortableAttributeCompound/ModifySortableAttributeCompoundSchemaNameMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/SortableAttributeCompounds/ModifySortableAttributeCompoundSchemaNameMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/sortableAttributeCompound/ModifySortableAttributeCompoundSchemaDescriptionMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/SortableAttributeCompounds/ModifySortableAttributeCompoundSchemaDescriptionMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/sortableAttributeCompound/ModifySortableAttributeCompoundSchemaDeprecationNoticeMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/SortableAttributeCompounds/ModifySortableAttributeCompoundSchemaDeprecationNoticeMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/sortableAttributeCompound/SetSortableAttributeCompoundSchemaIndexedMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/SortableAttributeCompounds/SetSortableAttributeCompoundIndexedMutation.cs</SourceClass></LS>**

Schéma složeného řaditelného atributu je popsáno zde:
<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/SortableAttributeCompoundSchemaContract.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/ISortableAttributeCompoundSchema.cs</SourceClass></LS>

</Note>

### Asociovaná data

Typ entity může mít nula nebo více asociovaných dat. Systém je navržen pro situace, kdy má entita desítky asociovaných datových položek.

Schéma asociovaných dat může být označeno jako `localized`, což znamená, že má smysl pouze v konkrétním
<LS to="j,e,r,g">[locale](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Locale.html)</LS>
<LS to="c">[locale](https://learn.microsoft.com/en-us/dotnet/api/system.globalization.cultureinfo)</LS>.

Schéma asociovaných dat může být označeno jako *deprecated* (zastaralé), což se projeví i v generované dokumentaci webového API.

<Note type="info">

<NoteTitle toggles="false">

##### Seznam mutací souvisejících s asociovanými daty
</NoteTitle>

V rámci `ModifyEntitySchemaMutation` můžete použít mutace:

- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/associatedData/CreateAssociatedDataSchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/AssociatedData/CreateAssociatedDataSchemaMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/associatedData/RemoveAssociatedDataSchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/AssociatedData/RemoveAssociatedDataSchemaMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/associatedData/ModifyAssociatedDataSchemaNameMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/AssociatedData/ModifyAssociatedDataSchemaNameMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/associatedData/ModifyAssociatedDataSchemaDescriptionMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/AssociatedData/ModifyAssociatedDataSchemaDescriptionMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/associatedData/ModifyAssociatedDataSchemaDeprecationNoticeMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/AssociatedData/ModifyAssociatedDataSchemaDeprecationNoticeMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/associatedData/ModifyAssociatedDataSchemaTypeMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/AssociatedData/ModifyAssociatedDataSchemaTypeMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/associatedData/SetAssociatedDataSchemaLocalizedMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/AssociatedData/SetAssociatedDataSchemaLocalizedMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/associatedData/SetAssociatedDataSchemaNullableMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/AssociatedData/SetAssociatedDataSchemaNullableMutation.cs</SourceClass></LS>**

<LS to="j,c">
Schéma asociovaných dat je popsáno zde: <LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/AssociatedDataSchemaContract.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/IAssociatedDataSchema.cs</SourceClass></LS>
</LS>

</Note>

### Reference

Typ entity může mít žádné nebo více referencí. Reference mohou být spravované nebo nespravované. Spravované reference odkazují na entity ve stejném katalogu a evitaDB může kontrolovat jejich konzistenci. Nespravované reference odkazují na entity, které jsou spravovány externími systémy mimo rozsah evitaDB. Entita může mít samoreferenci, která odkazuje na stejný typ entity. Typ entity může mít několik referencí na stejný typ entity.

Reference mohou mít žádné nebo více atributů, které platí pouze pro konkrétní „spojení“ mezi těmito dvěma instancemi entity. [Globální atribut](#globální-schéma-atributu) nemůže být použit jako atribut reference. Jinak platí pro atributy referencí stejná pravidla jako pro běžné atributy entity.

<Note type="info">

<NoteTitle toggles="false">

##### Seznam mutací souvisejících s referencí
</NoteTitle>

V rámci `ModifyEntitySchemaMutation` můžete použít mutaci:

- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/reference/CreateReferenceSchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/References/CreateReferenceSchemaMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/reference/CreateReflectedReferenceSchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/References/CreateReflectedReferenceSchemaMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/reference/CreateReflectedReferenceSchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>(not yet supported in C# driver - see [issue 8](https://github.com/FgForrest/evitaDB-C-Sharp-client/issues/8))</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/reference/RemoveReferenceSchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/References/RemoveReferenceSchemaMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/reference/ModifyReferenceSchemaNameMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/References/ModifyReferenceSchemaNameMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/reference/ModifyReferenceSchemaDescriptionMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/References/ModifyReferenceSchemaDescriptionMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/reference/ModifyReferenceSchemaDeprecationNoticeMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/References/ModifyReferenceSchemaDeprecationNoticeMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/reference/ModifyReferenceSchemaCardinalityMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/References/ModifyReferenceSchemaCardinalityMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/reference/ModifyReferenceSchemaRelatedEntityMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/References/ModifyReferenceSchemaRelatedEntityMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/reference/ModifyReferenceSchemaRelatedEntityGroupMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/References/ModifyReferenceSchemaRelatedEntityGroupMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/reference/ModifyReflectedReferenceAttributeInheritanceSchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/References/ModifyReflectedReferenceAttributeInheritanceSchemaMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/reference/SetReferenceSchemaIndexedMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/References/SetReferenceSchemaIndexedMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/reference/SetReferenceSchemaFacetedMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/References/SetReferenceSchemaFacetedMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/reference/SetReferenceSchemaBucketedMutation.java</SourceClass></LS><LS to="c"><SourceClass>(not yet supported in C# driver)</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/reference/ModifyReferenceAttributeSchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/References/ModifyReferenceAttributeSchemaMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/reference/ModifyReflectedReferenceAttributeInheritanceSchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>(not yet supported in C# driver - see [issue 8](https://github.com/FgForrest/evitaDB-C-Sharp-client/issues/8))</SourceClass></LS>**

`ModifyReferenceAttributeSchemaMutation` očekává vnořené [mutace atributů](#atributy).

<LS to="j,c">
Schéma reference je popsáno zde:
<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/ReferenceSchemaContract.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/IReferenceSchema.cs</SourceClass></LS> a
<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/ReflectedReferenceSchemaContract.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/IReflectedReferenceSchema.cs</SourceClass></LS>
</LS>

</Note>

#### Směrovost reference

Reference jsou svou povahou jednosměrné, což znamená, že pokud reference směřuje z entity A na entitu B, neznamená to, že entita B automaticky odkazuje na entitu A. Je možné nastavit obousměrnou referenci vytvořením tzv. „odrážené reference“ na druhém typu entity a identifikací původní reference, která má být odrážena. Odrážená reference může, ale nemusí dědit atributy z původní reference, a může si také definovat své vlastní samostatné atributy. Toto lze popsat následujícím ERD diagramem:

```mermaid
erDiagram
    A ||--o{ A_to_B : references
    B ||--o{ A_to_B : references
    A_to_B {
        string A1
        string A2
    }
    B ||--o{ B_to_A : references
    A ||--o{ B_to_A : references
    B_to_A {
        string A1
        string B2
    }
```

Odrážená reference musí zdědit každý atribut použitý v děděných složených a řaditelných atributech; jinak
validace schématu odmítne schéma při uzavření session nebo při aktivaci katalogu.
Dědte i chybějící atributy, nebo složený atribut vylučte podle jména ve stejném filtru dědičnosti, například
`withAttributesInheritedExcept("label", "validityLabel")`. Odrážená reference, která dědí pouze vyjmenované atributy
(`withAttributesInherited(...)`), vynechá složený atribut, pokud není v tomto seznamu.
Složený atribut deklarovaný přímo na odrážené referenci je odmítnut stejným způsobem, pokud používá atribut, který odrážená reference již nedědí, a protože žádný filtr dědičnosti jej neodstraňuje, znovu jeho atributy zdědte, nebo jej odstraňte pomocí `withoutSortableAttributeCompound(...)`.

Odrážené reference jsou automaticky vytvářeny, aktualizovány a odstraňovány při manipulaci s původní referencí. Funguje to i opačně – při manipulaci s odráženou referencí je aktualizována i původní reference.

<Note type="warning">

Existuje jemný rozdíl mezi původní referencí a odráženou referencí. Původní reference může existovat, i když odkazovaná entita (zatím) neexistuje (reference je osiřelá). Na druhou stranu, když vytvoříte odráženou referenci, odkazovaná entita musí existovat. Je to proto, že odrážená reference okamžitě vytvoří původní referenci a ta musí mít platný cíl. Toto chování je potřeba pro udržení
konzistence při přesouvání entit mezi různými [scopami](#scopy), které zacházejí s původními a odráženými referencemi odlišně.

</Note>

Pokud reference obsahuje atribut, který není definován na druhé straně, a reference je vytvořena – chybějící atribut na druhé straně je vytvořen s jeho výchozí hodnotou (pokud taková výchozí hodnota není definována, je vyhozena výjimka).

#### Indexování referencí

Pro každou z referencí definovaných ve schématu entity musíte zvolit úroveň indexování. K dispozici jsou tři úrovně <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/ReferenceIndexType.java</SourceClass>:

<dl>
    <dt>NONE</dt>
    <dd>Reference nemá žádný dostupný index. To znamená, že reference nemůže být použita v žádném dotazu pro filtrování nebo řazení. Tento typ použijte, pokud nepotřebujete filtrovat ani řadit podle existence reference nebo jakéhokoliv atributu reference a chcete minimalizovat využití paměti a disku.</dd>
    <dt>FOR_FILTERING</dt>
    <dd>Reference má pouze základní index, který je nezbytný pro interpretaci podmínek filtru [`referencedEntityHaving`](../query/filtering/references.md) a omezení řazení [`referenceProperty`](../query/ordering/reference.md). Toto je minimální úroveň indexování, která umožňuje filtrování podle existence reference a atributů reference. Tento typ použijte, pokud potřebujete základní možnosti filtrování referencí, ale chcete minimalizovat využití paměti a disku. Je vhodný pro reference, které nejsou často používány ve složitých dotazech nebo když je optimalizace úložiště důležitější než výkon dotazů. Toto je doporučený výchozí typ indexování pro reference a je dostačující pro většinu případů použití.</dd>
    <dt>FOR_FILTERING_AND_PARTITIONING</dt>
    <dd>Reference má základní index, který je nezbytný pro podmínky filtru [`referencedEntityHaving`](../query/filtering/references.md) a interpretaci omezení řazení [`referenceProperty`](../query/ordering/reference.md), a také partitioningové indexy pro hlavní typ entity (tj. typ entity, který obsahuje schéma reference), což může výrazně urychlit vykonání dotazu, pokud je reference součástí filtrování dotazu. Toto pokročilé indexování vytváří další datové struktury, které umožňují efektivnější vykonání dotazu rozdělením dat podle vztahů referencí. To může významně zlepšit výkon u složitých dotazů, které zahrnují filtrování referencí, zejména při práci s velkými datovými sadami. Tento typ použijte, pokud je filtrování referencí často používáno v dotazech a výkon dotazů je kritický. Uvědomte si, že tato možnost vyžaduje více paměti a diskového prostoru ve srovnání s úrovní `FOR_FILTERING`.</dd>
</dl>

Partitioningové indexy jsou reprezentovány <SourceClass>evita_engine/src/main/java/io/evitadb/index/ReducedEntityIndex.java</SourceClass> a takový index je vytvořen pro každou referenci použitou v jakékoliv entitě ve schématu a bude obsahovat podmnožinu atributových, cenových a dalších indexů redukovaných pouze na entity s danou referencí. Popišme si to na příkladu – řekněme, že máme typ entity `Product`, která má referenci `categories` na entitu typu `Category`, která je indexována jako `FOR_FILTERING_AND_PARTITIONING`. Představme si, že potřebujeme najít všechny produkty zařazené do konkrétní kategorie, které zároveň splňují dalších deset podmínek (jsou publikované, aktuálně platné, mají dostupnou cenu v uživatelském ceníku a v EUR atd.). Takový dotaz můžeme vyhodnotit nad jedním velkým indexem, kde jsou tyto informace dostupné pro všechny známé produkty v databázi, nebo (pokud použijeme partitioning) můžeme využít mnohem menší index, ve kterém najdeme všechny potřebné informace pouze pro produkty, které mají platnou vazbu na kategorii, pro kterou tento dotaz vyhodnocujeme. Logicky bude odpověď na dotaz výrazně rychlejší, protože množství prohledávaných dat je výrazně menší. Nevýhodou tohoto přístupu je, že vyžaduje poměrně velké množství paměťového prostoru.

##### Indexované komponenty

Úroveň indexování rozhoduje, kolik toho je pro referenci indexováno, indexované komponenty určují, které rodiny indexů se vůbec vytvářejí. Každý rozsah, ve kterém je reference indexována, nese sadu <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/ReferenceIndexedComponents.java</SourceClass>:

<dl>
    <dt>REFERENCED_ENTITY</dt>
    <dd>Vytváří indexy klíčované referencovanou entitou. Každý dotaz nad referencí je čte:
    [`referenceHaving`](../query/filtering/references.md#reference-having) se všemi vnitřními omezeními,
    [`hierarchyWithin`](../query/filtering/hierarchy.md) nad referencí, [`facetHaving`](../query/filtering/references.md#facet-having),
    řazení podle [`referenceProperty`](../query/ordering/reference.md), filtrování a řazení uvnitř
    [`referenceContent`](../query/requirements/fetching.md#referenční-obsah), hierarchie a histogramy reference v extra výsledcích. Je to výchozí nastavení a **každý rozsah, ve kterém je reference indexována, jej musí obsahovat** –
    schéma, které jej v indexovaném rozsahu vynechá, je odmítnuto při uzavření session, která schéma změnila.</dd>
    <dt>REFERENCED_GROUP_ENTITY</dt>
    <dd>Navíc vytváří indexy klíčované skupinovou entitou reference, které čte [`groupHaving`](../query/filtering/references.md#group-having). Platí pro reference se skupinovým typem a seskupená reference s [histogramy](#histogramy-referencí) jej potřebuje v každém rozsahu, ve kterém je rozdělována do skupin.</dd>
</dl>

Skupinové indexy nemohou nahradit indexy entit: reference bez skupiny není v žádném skupinovém indexu a skupinový index slučuje všechny reference jedné entity sdílející skupinu, takže podmínky na jednu konkrétní referenci v něm nelze rozlišit.

[Reflektovaná reference](#směrovost-reference) dědí indexované komponenty reference, kterou reflektuje, pokud si nedefinuje vlastní. Pokud je definuje, každý rozsah, ve kterém je indexována a který není v deklaraci jmenován, dostane `REFERENCED_ENTITY`.

##### Facety referencí

Pokud je reference označena jako *faceted*, je pro typ entity vytvořen speciální <SourceClass>evita_engine/src/main/java/io/evitadb/index/facet/FacetReferenceIndex.java</SourceClass>. Tento index obsahuje optimalizované datové struktury pro výpočet [souhrnu referencí](../query/requirements/reference.md#souhrn-referencí) — počty a statistiky, které pohánějí filtrování ve stylu zaškrtávacích políček v e-commerce UI (např. "Značka: Nike (42), Adidas (31), Puma (18)").

Když je reference označena jako faceted, všechny její instance jsou vloženy do facetového indexu referencí. Reference mohou (ale nemusí) být organizovány do skupin facet, které odkazují na *řízený* nebo *neřízený* typ entity. Facetový index je budován při **indexování** — při vytváření nebo aktualizaci entit — takže výpočet [souhrnu referencí](../query/requirements/reference.md#souhrn-referencí) při dotazu čte přímo předem připravený index a běží na plnou rychlost.

Ve výchozím nastavení se **každá** instance faceted reference účastní facetového indexu. Možnost [podmíněného indexování](#podmíněné-indexování-pomocí-výrazů) popsaná níže vám umožňuje toto zúžit pomocí výrazu.

<Note type="warning">

<NoteTitle toggles="false">

##### Označení reference jako indexované nebo faceted zpětně neindexuje již existující data
</NoteTitle>

Reference a facetové indexy jsou plněny při vkládání a aktualizaci entit a evitaDB nemá způsob, jak je sestavit pro entity, které jsou již uložené. Když se uložená reference stane indexovanou nebo faceted v určitém rozsahu, nebo získá [indexovanou komponentu](#indexované-komponenty) tamtéž, zatímco kolekce obsahuje entity, změna schématu je přijata a server zapíše varování, ale filtrování podle reference –
[`referenceHaving`](../query/filtering/references.md#reference-having),
[`groupHaving`](../query/filtering/references.md#group-having),
[`facetHaving`](../query/filtering/references.md#facet-having) – najde pouze entity zapsané po změně, a [souhrn referencí](../query/requirements/reference.md#souhrn-referencí) počítá pouze je.

Deklarujte indexování a faceting reference před vložením první entity. Pro katalog, který již data obsahuje, je postup stejný jako u [akcelerátorů filtru](#tento-akcelerátor-nelze-zapnout-pro-již-existující-data): vytvořte nový katalog, který deklaruje nastavení, nahrajte do něj data a nahraďte jím původní katalog.

</Note>

##### Histogramy referencí

evitaDB dokáže spočítat [histogramy](../query/requirements/histogram.md) pro jakýkoli číselný filtrovatelný atribut entity pomocí požadavku `attributeHistogram`. Tento přístup však vyžaduje, aby klient explicitně pojmenoval každý atribut, pro který chce histogramy. Pokud se sada relevantních atributů dynamicky mění — například když různé skupiny parametrů produktu potřebují různé prezentace filtrů (některé jako zaškrtávací políčka, jiné jako posuvníky rozsahu) — musí si klient udržovat vlastní mapovací logiku, která rozhoduje, pro které atributy histogramy požadovat. To vytváří složitou middleware a logiku cachování na straně klienta.

**Indexování histogramů po skupinách (bucketed histogram indexing)** na referencích toto řeší tím, že histogramy jsou plnohodnotnou součástí schématu reference. Když je reference označena jako *bucketed*, evitaDB vytváří a udržuje index histogramu vedle facetového indexu. Tyto histogramy na úrovni reference jsou pak **automaticky zahrnuty do [souhrnu referencí](../query/requirements/reference.md#souhrn-referencí)** — stejně jako facety. Klient jednoduše požádá o souhrn a obdrží jak počty pro facety ve stylu zaškrtávacích políček, tak intervalové histogramy v jedné odpovědi, bez nutnosti pojmenovávat jednotlivé atributy.

<Note type="info">

<NoteTitle toggles="true">

##### Facetové zaškrtávací políčka a bucketed posuvníky na jedné referenci

</NoteTitle>

Představte si entitu Product s referencí `parameterValues` na ParameterValue, seskupenou podle Parameter. Každá skupina parametrů má atribut `inputWidgetType`, který určuje, jak má být prezentována uživateli:

- Parametry s `inputWidgetType == 'CHECKBOX'` → reference je **faceted** (uživatelé vybírají pomocí zaškrtávacích políček)
- Parametry s `inputWidgetType == 'INTERVAL'` → reference je **bucketed** pro histogram (uživatelé posouvají rozsah)

Obě úpravy koexistují v jedné definici reference. [Podmíněné výrazy](#podmíněné-indexování-pomocí-výrazů) (`facetedPartially` a `bucketedPartially`) nasměrují každou skupinu do příslušného typu indexu při indexování.

</Note>

Při definici histogramu zadáváte **výraz pro hodnotu** — [EvitaEL výraz](../query/expression-language.md), který určuje, jakou hodnotu atributu uložit jako hodnotu bucketu histogramu pro každou instanci reference. Například `$reference.referencedEntity.attributes['basicUnitValue']` získá atribut `basicUnitValue` z referencované entity. Každá reference může v každém rozsahu definovat více **pojmenovaných indexů histogramů** — název histogramu identifikuje slot indexu a různé rozsahy mohou pro stejný název použít různé výrazy pro hodnotu.

Výraz pro hodnotu je jeden čtený atribut v jednom ze čtyř tvarů — `$reference.attributes['x']`, `$reference.localizedAttributes['x']`, `$reference.referencedEntity.attributes['x']` nebo `$reference.referencedEntity.localizedAttributes['x']` (`?.` lze použít pro bezpečnou navigaci při hodnotě null) — volitelně následovaný číselnou výchozí hodnotou, např. `$reference.attributes['x'] ?? 0`. Cokoliv jiného — operátor, funkce, závorky kolem výrazu, index za atributem, druhý atribut nebo výchozí hodnota, která není číslo — je při definici schématu odmítnuto.

Výraz pro hodnotu může vyhodnotit buď na **skalární číselný** atribut (`Byte`, `Short`, `Integer`, `Long`, `BigDecimal`), nebo na **číselný rozsah** atribut (`ByteNumberRange`, `ShortNumberRange`, `IntegerNumberRange`, `LongNumberRange`, `BigDecimalNumberRange`). Jakýkoli jiný typ — včetně `DateTimeRange` a nečíselných skalárů — je při definici schématu odmítnut. Stejně jako facety jsou všechna data histogramu budována při **indexování** — výraz pro hodnotu je vyhodnocen při vytváření nebo aktualizaci entit a dotazovací engine čte přímo předem připravený index bez jakéhokoliv vyhodnocování výrazu.

###### Zdroje histogramu typu rozsah

Pokud výraz pro hodnotu vyhodnotí na atribut typu `NumberRange`, instance reference nepřispívá jediným bodem — přispívá celým intervalem `[from, to]`. evitaDB indexuje krajní body rozsahu a při dotazu je každá instance reference započítána do **každého bucketu histogramu, se kterým se její interval překrývá**, s uzavřenou intervalovou sémantikou (rozsah je započítán jak na dolní, tak na horní hranici). Jediná instance reference, jejíž rozsah pokrývá několik bucketů, tedy zvýší počet výskytů *každého* z těchto bucketů. Hodnoty `min` / `max` histogramu jsou převzaty z nejnižšího `from` a nejvyššího `to` napříč přispívajícími rozsahy a otevřené rozsahy (neomezené `from` nebo `to`) se účastní od / do příslušného konce rozsahu. Skalární a rozsahové histogramy mohou koexistovat na stejné referenci pod různými názvy histogramů.

<Note type="info">

Protože jeden prvek může spadat do více bucketů najednou, `overallCount` rozsahového histogramu (a součet výskytů bucketů) počítá **(instance × překrytý bucket)**, nikoli jedinečné instance referencí — obvykle je větší než počet přispívajících instancí. Toto je záměrné: interval dostupnosti nebo platnosti by měl "vyplnit" každou pozici posuvníku, kterou pokrývá.

Na rozdíl od skalárních zdrojů nesmí rozsahový zdroj deklarovat výchozí hodnotu `?? value`. Chybějící rozsah jednoduše nepřispívá ničím místo toho, aby se zhroutil na bodovou hodnotu, takže zadání výchozí hodnoty je při definici schématu odmítnuto.

</Note>

Data histogramu jsou udržována ve stejných redukovaných indexech entit, které obsahují data facety — `ReducedGroupEntityIndex` pro seskupené reference a `ReferencedTypeEntityIndex` pro neseskupené reference. Díky tomu je výpočet histogramu při dotazu stejně rychlý jako výpočet souhrnu facety: data jsou již rozdělená a připravená.

##### Podmíněné indexování pomocí výrazů

Jak [indexování facety](#facety-referencí), tak [histogramy referencí](#histogramy-referencí) podporují podmíněnou účast pomocí `facetedPartially` a `bucketedPartially`. Výraz `facetedPartially` určuje, které instance referencí jsou zahrnuty do facetového indexu; výraz `bucketedPartially` určuje, které se účastní histogramového indexu. Pokud reference obsahuje jak facety, tak histogramy, podmíněné výrazy mohou rozdělit instance referencí do různých typů indexů — například nasměrovat parametry zaškrtávacích políček do facetového indexu a intervalové parametry do histogramového indexu, vše v jedné definici reference.

Oba výrazy používají stejný jazyk [EvitaEL výrazů](../query/expression-language.md) a jsou **vyhodnocovány při indexování** — tedy při vytváření nebo aktualizaci entit. Výsledek výrazu určuje, zda je každá jednotlivá instance reference přidána do nebo odebrána z příslušného indexu. Výrazy nehrají žádnou roli při dotazu; v té době již indexy obsahují pouze instance referencí, které prošly jejich podmínkami, a výpočet souhrnu běží na plnou rychlost.

**Přiřazení podle histogramu (`assignedWhen`).** `bucketedPartially` je *brána na úrovni reference* — rozhoduje, které instance referencí jsou vůbec způsobilé pro bucketed indexování. Pojmenovaný histogram může navíc deklarovat selektor `assignedWhen`, který se aplikuje **nad touto branou**: mezi již způsobilými instancemi rozhoduje, které přispívají *tomuto konkrétnímu* histogramu. Obě podmínky jsou kombinovány pomocí AND (`bucketedPartially && assignedWhen`). Protože každý pojmenovaný histogram nese svůj vlastní `assignedWhen`, několik histogramů na jedné referenci může vybírat překrývající se nebo disjunktní množiny instancí — instance přispívá do *každého* histogramu, jehož `assignedWhen` se vyhodnotí jako `true`, plus do každého histogramu, který `assignedWhen` vůbec nedefinuje. Stejně jako ostatní podmíněné výrazy je `assignedWhen` vyhodnocován při indexování a používá stejné datové cesty `$entity` / `$reference` popsané níže.

**Dostupné datové cesty ve výrazu:**

Výraz dostává dvě kontextové proměnné — `$entity` (vlastnická entita) a `$reference` (konkrétní reference, která je vyhodnocována). Prostřednictvím nich můžete přistupovat k datům na vlastnické entitě, samotné referenci a — maximálně o jeden skok — na referencované entitě, skupinové entitě nebo nadřazené entitě.

Podmínky histogramu a facety se liší v tom, co mohou číst. evitaDB udržuje histogram aktuální tím, že odebere příspěvek reference před změnou čehokoliv, co její výrazy čtou, a přidá jej znovu po změně, takže podmínka histogramu může číst pouze data, jejichž změny evitaDB sleduje. Podmínka facety tímto omezením vázána není.

**Podmínka histogramu** (`bucketedPartially` a `assignedWhen`) může číst:

- `$reference.referencedEntity.attributes['x']` — atributy referencované entity (např. kontrola `status` referencované kategorie)
- `$reference.groupEntity?.attributes['x']` — atributy skupinové entity (použijte `?.` pro bezpečnou navigaci, protože skupina může chybět)
- `$reference.attributes['x']` — atributy na úrovni reference (atributy na samotném odkazu)
- `$reference.referencedPrimaryKey` — primární klíč referencované entity (integer)
- `$entity.attributes['x']` — atributy vlastnické entity
- `$entity.associatedData['x']` — asociovaná data vlastnické entity
- `$entity.primaryKey` — primární klíč vlastnické entity (integer)
- `$entity.parentEntity.attributes['x']` — atributy hierarchického rodiče vlastnické entity (rodič je stejný typ entity — toto je cesta napříč entitami)
- `$entity.parentEntity != null` — kontrola, zda má vlastnická entita vůbec rodiče

Lokalizovaný atribut nebo asociovaná data se čtou pro jeden jazyk: `$entity.localizedAttributes['x']['en']`, `$entity.localizedAssociatedData['x']['en']` nebo `$reference.referencedEntity.localizedAttributes['x']['en']`. Výraz může s těmito hodnotami počítat — porovnání, booleovské a aritmetické operátory, `??`, `?.`, matematické funkce a u hodnoty typu seznam `size()`, `any(...)`, `all(...)`, `none(...)` nebo spread, jehož predikát nebo mapování čte prvek jako `$`. Název atributu nebo asociovaných dat musí být řetězcový literál. Jazyk nebo index pole může být vypočítán, ale nesmí číst `$entity` nebo `$reference`; uvnitř predikátu nebo spread mapování může číst prvek `$`, např. `$entity.associatedData['rows'].any($[$.size() - 1] > 0)`.

Podmínka histogramu **nesmí** číst:

- jiné reference vlastníka (`$entity.references['x']`), ani reference, asociovaná data, jazyky nebo rodiče referencované, skupinové nebo nadřazené entity
- cokoliv, co závisí na tom, jaké jazyky entita má: `$entity.locales`, `$entity.allLocales` nebo lokalizovanou hodnotu jako celek (bez jazyka, např. `$entity.localizedAttributes['x'].size()`)
- `$entity.scope`
- `$reference.localizedAttributes` — hodnota histogramu ji může číst, podmínka nikoliv
- samotnou referencovanou, skupinovou nebo nadřazenou entitu, její primární klíč nebo scope — lze číst pouze její atributy; výjimkou je `$entity.parentEntity != null`
- data `$entity` nebo `$reference` uvnitř predikátu, spread mapování nebo klíče — například `$entity.attributes['tags'].any($ == $entity.attributes['code'])`
- vlastnost nebo prvek na pevném indexu nebo klíči výsledku `??` nebo `*?` mimo predikát, spread mapování nebo klíč — například `($entity.attributes['tags'] ?? $entity.attributes['fallbackTags'])[0]`; aplikujte krok na každý operand `??` zvlášť

**Podmínka facety** (`facetedPartially`) může číst vše výše uvedené a navíc i další, včetně ostatních referencí vlastníka a referencí a jejich atributů referencované, skupinové nebo nadřazené entity. Například `$reference.referencedEntity.references['tag'].any(($.attributes['weight'] ?? 0) > 5)` ověřuje, zda má některá reference `tag` na referencované entitě atribut `weight` větší než 5.

Žádný indexovací výraz nesmí číst:

- `version` nebo `dropped` — evitaDB tyto hodnoty spravuje sama, ne prostřednictvím vašich mutací
- ceny nebo vlastnosti, které neexistují (například `$entity.parent` nebo `$reference.group`)
- data pojmenovaná čímkoliv jiným než řetězcovým literálem přímo v hranatých závorkách, například `$entity.attributes['a' + 'b']` nebo `$entity.attributes[('status')]`
- atribut, asociovaná data nebo referenci pojmenovanou na výsledku `??` nebo `*?`, i když řetězcovým literálem, například `($entity.attributes ?? null)['status']` — pojmenujte ji na samotném kontejneru, např. `$entity.attributes['status']`
- výsledek `random()` nebo proměnnou jinou než `$entity`, `$reference` a `$` v predikátu nebo spread mapování
- referencovanou nebo skupinovou entitu reference dosaženou přes `$entity.references[...]` nebo přes reference jiné entity — při indexování je vždy `null`
- jazyky entity podle jejich pozice: jejich pořadí není stabilní, takže `$entity.locales[0]`, `.entries[0]` lokalizované hodnoty nebo porovnání seznamu jazyků s čímkoliv kromě `null` jsou odmítnuty — použijte `size()`, `any(...)`, `all(...)` nebo `none(...)` místo toho

evitaDB tyto pravidla kontroluje při definici schématu a odmítne změnu, která je porušuje, s chybovou zprávou pojmenovávající výraz, data, která nesmí číst, a důvod. Kontroluje je znovu při načítání katalogu: katalog, jehož uložené schéma obsahuje výraz, který tato pravidla odmítají, nelze načíst.

Některé z těchto kontrol potřebují schéma jiného typu entity nebo zkompilovanou podobu výrazu a probíhají při kompilaci výrazu na konci změny schématu: zda má referencovaný typ entity atribut, který hodnota histogramu čte, zda číselná výchozí hodnota odpovídá typu atributu a zda lze podmínku, která čte referencovanou, skupinovou nebo nadřazenou entitu, přeložit. Protože ke kompilaci dochází na konci každé změny schématu, atribut, který hodnota histogramu čte, musí být definován ve stejné změně schématu jako histogram nebo v dřívější. Ve [fázi hromadného indexování](../deep-dive/bulk-vs-incremental-indexing.md#selhání-která-nelze-vrátit-zpět) takové odmítnutí nelze vrátit zpět: katalog je deaktivován a jeho opětovná aktivace načte poslední publikovaný stav.

<Note type="info">

Výrazy mohou jít maximálně **o jednu entitu do hloubky** od vlastnické entity. Můžete přejít na referencovanou entitu, skupinovou entitu nebo nadřazenou entitu a číst její atributy — a v podmínce facety i její vlastní reference a jejich atributy — ale nemůžete pokračovat dále přes tyto reference k třetí entitě. Toto omezení udržuje graf závislostí mezi entitami předvídatelný a zajišťuje, že změny lze efektivně sledovat a přehodnocovat.

</Note>

<Note type="info">

<NoteTitle toggles="true">

###### Automatické přeindexování při změně dat
</NoteTitle>

evitaDB analyzuje každý výraz při definici schématu, aby zjistila, na kterých datech závisí. Od té chvíle, kdykoliv je příslušný atribut nebo reference změněna — i na *jiné* entitě (např. referencované nebo skupinové entitě) — evitaDB automaticky znovu vyhodnotí výraz pro všechny ovlivněné instance referencí a aktualizuje facetový nebo histogramový index podle potřeby. Toto probíhá transparentně během zápisu, takže indexy jsou vždy konzistentní s aktuálními daty a není potřeba žádné ruční přeindexování.

</Note>

<Note type="info">

<NoteTitle toggles="true">

###### Nepřeložitelné výrazy
</NoteTitle>

Podmínka, která čte referencovanou, skupinovou nebo nadřazenou entitu, musí kromě výše uvedených pravidel být přeložitelná do evitaDB `FilterBy` omezení při definici schématu, protože evitaDB toto omezení používá k nalezení vlastníků, které má při změně této entity znovu vyhodnotit. Taková podmínka porovnává datové cesty s literály a kombinuje porovnání pomocí booleovských operátorů; volání funkcí, aritmetika a čtení této entity jinak než jejích atributů (kromě `$entity.parentEntity != null`) nelze přeložit a jsou odmítnuty. Podmínka, která čte pouze vlastnickou entitu a samotnou referenci, se nepřekládá, takže může používat i aritmetiku a matematické funkce.

</Note>

<Note type="warning">

###### Reflektované reference a podmíněné indexování

[Reflektované reference](#směrovost-reference) **nemohou** dědit podmíněné indexovací výrazy ze zdrojové reference. Jak výrazy `facetedPartially`, tak `bucketedPartially` (stejně jako výrazy pro hodnotu histogramu) obsahují směrově specifické cesty — zejména `$reference.referencedEntity` — které se vyhodnocují na různé typy entit v závislosti na tom, ze které strany reference jsou vyhodnocovány. Dědění takového výrazu doslova na reflektované straně by způsobilo, že by hledal atributy na nesprávném typu entity.

Pokud zdrojová reference definuje `facetedPartially`, musí reflektovaná reference explicitně definovat svá vlastní faceted nastavení (pomocí `facetedInScope` s vlastním výrazem `facetedPartially` napsaným pro reflektovaný směr, nebo jednoduše `faceted` bez částečného výrazu). Pokus o použití `withFacetedInherited()` pokud má zdroj `facetedPartially`, vyústí v `InvalidSchemaMutationException`. Stejná výjimka je vyhozena, pokud je `facetedPartially` přidáno ke zdroji, který již má reflektovanou referenci dědící jeho faceted nastavení.

Definice histogramu (`bucketedInScope`, `bucketedPartiallyInScope`, včetně výrazu pro hodnotu a `assignedWhen` každého histogramu) nejsou nikdy reflektovanými referencemi děděny. Pokud reflektovaná reference potřebuje indexování histogramu, musí si explicitně definovat vlastní konfiguraci.

</Note>

#### Kardinalita referencí

Každé schéma reference má určitou kardinalitu. Kardinalita popisuje očekávaný počet vztahů tohoto typu. V evitaDB definujeme pouze jednosměrné vztahy z pohledu entity. Řídíme se [standardy](https://www.gleek.io/blog/crows-foot-notation.html) ERD modelování. Kardinalita ovlivňuje návrh schémat Web API (vracení pouze jedné reference nebo pole) a také nám pomáhá chránit konzistenci dat tak, aby odpovídala mentálnímu modelu tvůrce. Povinná reference musí být přítomna po každém zápisu, který vytvoří entitu nebo změní její reference. Zápis, který přidává referenci, je odmítnut, pokud výsledek překročí příslušný limit.

Pokud povolíte definici *duplicitních* referencí pomocí jednoho z typů kardinality: `ZERO_OR_MORE_WITH_DUPLICATES` nebo `ONE_OR_MORE_WITH_DUPLICATES`, budete moci definovat dvě reference na stejnou cílovou entitu v rámci jedné instance entity. V takovém případě musíte vybrat alespoň jeden atribut reference, který by obě reference rozlišil, a nastavit jej jako `representative`. Reprezentativní atribut pak bude použit k identifikaci konkrétní reference při dotazování nebo manipulaci s entitou. Pokud není definován žádný reprezentativní atribut, je při pokusu o vytvoření duplicitních referencí vyhozena výjimka. Dvě reference na stejnou cílovou entitu se tedy musí lišit alespoň v hodnotě jednoho ze svých reprezentativních atributů.

Existují situace, kdy se duplicitní reference hodí. Představte si, že máte typ entity `Product`, která má referenci `medias` na entitu typu `Media`. Chcete mít možnost propojit více mediálních položek s jedním produktem a zároveň je rozlišit podle jejich role (např. "náhled", "galerie", "video" atd.). V takovém případě můžete definovat atribut reference `role` jako `representative` a pak budete moci vytvořit více referencí na stejnou entitu `Media` s různými hodnotami `role`.

<Note type="info">

<NoteTitle toggles="false">

##### Reprezentativní atributy by měly mít nízkou kardinalitu
</NoteTitle>

Očekává se, že reprezentativní atributy budou mít malou, uzavřenou množinu hodnot, která obvykle odráží enumeraci ve vaší aplikaci, například roli média nebo typ vztahu mezi dvěma produkty. evitaDB udržuje odlišné kombinace reprezentativních hodnot reference ve sdíleném slovníku, který zůstává malý a levný na údržbu, pokud se hodnoty opakují napříč mnoha referencemi. Nepoužívejte hodnotu, která je jedinečná pro každou referenci (identifikátor, časové razítko nebo volný text) jako reprezentativní atribut: slovník by pak rostl s každou vytvořenou referencí a každá nová hodnota by zpomalovala zápisy.

</Note>

[Reflektovaná reference](#směrovost-reference) umožňuje duplicity přesně tehdy, když je umožňuje původní reference, kterou reflektuje. Ve výchozím nastavení dědí původní kardinalitu. Zápisy vynucují horní limit na reflektované straně pouze tehdy, když je tam deklarován. GraphQL a REST používají reflektovanou kardinalitu k volbě jednoho objektu nebo seznamu, včetně případů, kdy je tato kardinalita děděná. Pokud je děděná kardinalita jedné hodnoty a entitu může reflektovat více než jeden zdrojový subjekt, deklarujte na reflektované straně kardinalitu s více hodnotami. Obě kardinality se musí shodnout na tom, zda jsou duplicity povoleny, a reflektovaná reference umožňující duplicity musí také dědit všechny reprezentativní atributy původní reference. Schéma, jehož dvě reference se neshodují – ať už je nesoulad deklarován přímo, nebo vznikne pozdější změnou kardinality kterékoliv reference – je odmítnuto s `InvalidSchemaMutationException` při uzavření session, která schéma změnila.

## Scopy

Scopy jsou oddělené oblasti paměti, kde jsou uloženy indexy entit. Scopy se používají k oddělení živých dat od archivovaných dat. Scopy slouží k obsluze tzv. "soft delete" – aplikace si může vybrat mezi tvrdým smazáním a archivací entity, což jednoduše přesune entitu do archivačního scope. Důvody této funkce jsou vysvětleny v [dedikovaném blogovém příspěvku](https://evitadb.io/blog/15-soft-delete).

Ve výchozím nastavení mají archivované entity pouze index primárního klíče. Je to proto, že archivované entity nejsou běžně dotazovány a jsou vyhledávány pouze podle primárního klíče. Tím, že neudržujeme indexy archivovaných entit, šetříme paměť a CPU. Mohou nastat případy, kdy chcete dotazovat archivované entity, a proto máte plnou kontrolu nad tím, které indexy jsou v archivačním scope udržovány při definici schématu entity. Uvědomte si, že čím více indexů udržujete, tím více paměti a CPU bude spotřebováno, jak bude seznam archivovaných entit růst.

### Změny v chování referencí

Když přesunete entitu z jednoho scope do druhého, původní reference jsou zachovány, zatímco reflektované reference jsou odstraněny, pokud není splněna některá z následujících podmínek:

- schéma reflektované reference není v cílovém scope označeno jako *indexed*
- schéma primární reference (tj. původní reference, která je reflektována) není v cílovém scope označeno jako *indexed*

Reflektované reference jsou něco, co udržuje engine evitaDB, a vyžaduje, aby v cílovém scope byly přítomny příslušné indexy, aby mohly fungovat. Ve výchozím nastavení archivační scope neudržuje žádné indexy kromě primárního klíče a několika dalších, které výslovně určíte ve schématu entity.

Proto jsou reflektované reference obvykle odstraněny, když je entita přesunuta do archivačního scope. Engine je může znovu vytvořit, pokud je entita přesunuta zpět do živého scope, kde příslušné indexy existují.

## Co dál?

Dalším logickým krokem je naučit se [jak definovat schéma](api/schema-api.md) pomocí API evitaDB. Můžete se ale také zajímat o [zápis](api/write-data.md) nebo [dotazování](api/query-data.md) dat.