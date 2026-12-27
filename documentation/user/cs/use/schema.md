---
title: Schéma
perex: Schéma je logické znázornění katalogu, které určuje typy entit, jež mohou být uloženy, a vztahy mezi nimi. Umožňuje udržovat konzistenci vašich dat a je velmi užitečné pro automatické generování webových API nad tímto schématem.
date: '11.5.2026'
author: Ing. Jan Novotný
proofreading: done
preferredLang: java
translated: 'true'
commit: '1caae07d834ffb048038dae546f90e8a1bb42f2b'
---
evitaDB si interně udržuje schéma každé [kolekce entit](data-model.md#kolekce) i každého [katalogu](data-model.md#katalog).
Podporuje také [volnější režim](#evoluce), ve kterém schéma vytváří automaticky podle dat vkládaných do databáze.

Schéma udržuje data konzistentní a slouží jako zdroj pro generování schémat webových API
([OpenAPI](connectors/rest.md) a [GraphQL](connectors/graphql.md)). Pečlivě definované schéma se promítne do
srozumitelného API s vlastní dokumentací. Podobu webových API ovlivňuje každý údaj ve schématu. Podle kardinality
vztahu (nula nebo jeden, právě jeden, nula nebo více, jeden nebo více) například API určí, zda je vztah volitelný
a zda má vracet jednu hodnotu či objekt, nebo celé pole. V dokumentovaných blocích dotazovacího jazyka se objeví
jen atributy, podle kterých lze filtrovat. Datový typ atributu pak určuje, která omezení dotazu lze pro atribut
použít. Dokumentace, kterou napíšete do schématu evitaDB, se promítne do všech vašich API. Podrobnosti najdete
v kapitolách o jednotlivých webových API.

## Mutace a verzování

Schéma lze měnit jen pomocí *mutací*. Psaní mutací je sice pracné, pro systém má ale několik výhod:

- **Mutace představuje samostatnou změnu schématu.** Klient posílá na server jen změny. Tím šetří síťový provoz
  a server nemusí rozdíly zjišťovat sám.
- **Mutace se přímo zapisuje do [WAL](../deep-dive/transactions.md#2-zápis-do-write-ahead-logu).** Představuje atomickou
  operaci v transakčním logu, který se distribuuje po clusteru. Na úrovni mutací se také řeší konflikty. Pokud server
  dostane podobné mutace ze dvou souběžných relací, porovná je. Shodné mutace nejsou v konfliktu. Pokud se liší,
  první server přijme a druhou odmítne s výjimkou pro souběžnou změnu.

Každá provedená mutace schématu zvýší číslo jeho verze o jedna. Pokud máte u klienta dvě instance schématu, podle
čísel verzí snadno poznáte, zda jsou stejné, případně která z nich je novější.

<Note type="question">

<NoteTitle toggles="true">

##### Opravdu musím všechny mutace psát ručně?
</NoteTitle>

Naše klientské ovladače zpřístupňují neměnná schémata přes buildery, které za vás sestaví seznam mutací. Stačí volat
jejich metody pro úpravu schématu. Postup ukazuje [příklad](api/schema-api.md#deklarativní-definice-schématu).

Pokud pro vaši platformu zatím nemáme klientský ovladač, můžete psát mutace přímo pro naše webová API nebo si napsat
vlastní ovladač. Pokud ho zveřejníte jako open source, může posloužit i ostatním. Dejte nám o něm vědět!

</Note>

Všechny mutace schématu implementují rozhraní <LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/SchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/ISchemaMutation.cs</SourceClass></LS>

## Struktura

evitaDB používá tyto typy schémat:

- [schéma katalogu](#katalog)
- [schéma entity](#entita)
- [schéma atributu](#atributy)
- [schéma složeného atributu pro řazení](#složené-atributy-pro-řazení)
- [schéma asociovaných dat](#asociovaná-data)
- [schéma reference](#reference)

### Katalog

Schéma katalogu obsahuje seznam [schémat entit](#entita), název (`name`) a popis (`description`) katalogu.
Uchovává také slovník [schémat globálních atributů](#schéma-globálního-atributu), která lze sdílet mezi více
[schématy entit](#entita).

<Note type="info">

<NoteTitle toggles="true">

##### Požadavky na názvy a varianty názvů
</NoteTitle>

Každý pojmenovaný datový objekt ([katalog](#katalog), [entita](#entita), [atribut](#atributy),
[asociovaná data](#asociovaná-data) nebo [reference](#reference)) musí mít v nadřazeném rozsahu jedinečný název.

Kontrolu názvů a vyhrazená slova najdete ve třídě <LS to="j,e,r,g"><SourceClass>evita_common/src/main/java/io/evitadb/utils/ClassifierUtils.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Utils/ClassifierUtils.cs</SourceClass></LS>.

Schéma každého pojmenovaného objektu má také vlastnost `nameVariants`. Obsahuje varianty názvu v různých
konvencích zápisu, například *camelCase*, *PascalCase* a *snake_case*. Úplný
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

V rámci `ModifyCatalogSchemaMutation` můžete použít tuto mutaci:

- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/catalog/ModifyCatalogSchemaDescriptionMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Catalogs/ModifyCatalogSchemaDescriptionMutation.cs</SourceClass></LS>**

Použít můžete i [mutace entit na nejvyšší úrovni](#entita).

<LS to="j,c">
Schéma katalogu popisuje rozhraní
<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/CatalogSchemaContract.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/ICatalogSchema.cs</SourceClass></LS>
</LS>

</Note>

#### Schéma globálního atributu

Schéma globálního atributu má stejnou strukturu jako [schéma běžného atributu](#atributy). U globálního atributu
navíc můžete nastavit `uniqueGlobally`. Jeho hodnoty pak musejí být jedinečné napříč všemi entitami všech typů
v celém katalogu.

<Note type="question">

<NoteTitle toggles="true">

##### K čemu je dobrá globální jedinečnost?
</NoteTitle>

Hodí se například pro URL entit, které mají být jedinečné v celém katalogu. Podle globálně jedinečného atributu
můžete vyhledat entitu s konkrétní hodnotou, aniž byste předem znali její typ. Když do aplikace dorazí požadavek,
zjistíte tak, zda mu odpovídá nějaká entita, ať už jde o produkt, kategorii, značku, skupinu nebo jiný typ.
</Note>

Globální atribut může sloužit i jako společná definice atributu pro více kolekcí entit. Ve všech kolekcích pak
má stejný název a popis. Kolekce nemůže definovat vlastní atribut se stejným názvem jako globální atribut.
Může však použít globální atribut a převzít jeho úplnou definici.

<Note type="info">

<NoteTitle toggles="false">

##### Seznam mutací souvisejících s globálním atributem
</NoteTitle>

- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/attribute/CreateGlobalAttributeSchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Attributes/CreateGlobalAttributeSchemaMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/attribute/UseGlobalAttributeSchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Attributes/UseGlobalAttributeSchemaMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/attribute/SetAttributeSchemaGloballyUniqueMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Attributes/SetAttributeSchemaGloballyUniqueMutation.cs</SourceClass></LS>**

Použít můžete i všechny [standardní mutace atributů](#atributy).

<LS to="j,c">
Schéma globálního atributu popisuje rozhraní
<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/GlobalAttributeSchemaContract.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/IGlobalAttributeSchema.cs</SourceClass></LS>
</LS>

</Note>

### Entita

Schéma entity obsahuje název (`name`), popis (`description`) a následující údaje:

- [povolení generování primárního klíče](#generování-primárního-klíče)
- [povolené automatické změny schématu](#evoluce)
- [povolené jazyky a měny](#jazyky-a-měny)
- [povolení hierarchické struktury](#umístění-v-hierarchii)
- [povolení cen](#ceny)
- [atributy](#atributy)
- [složené atributy pro řazení](#složené-atributy-pro-řazení)
- [asociovaná data](#asociovaná-data)
- [reference](#reference)

Schéma entity můžete označit jako *zastaralé*. Označení se promítne do generované dokumentace webového API.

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
Schéma entity popisuje rozhraní
<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/EntitySchemaContract.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/IEntitySchema.cs</SourceClass></LS>
</LS>

</Note>

#### Generování primárního klíče

Pokud povolíte generování primárního klíče, evitaDB přiřadí každé nově vložené entitě jedinečné číslo typu
<LS to="j,e,r,g">[int](https://docs.oracle.com/javase/tutorial/java/nutsandbolts/datatypes.html)</LS>
<LS to="c">[int](https://learn.microsoft.com/en-us/dotnet/api/system.int32)</LS>.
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

Doporučujeme nejprve definovat schéma. Někdy, například při rychlém prototypování, ale chcete jen vkládat data
a dotazovat se na ně. Nový [katalog](data-model.md#katalog) používá režim automatické evoluce, ve kterém se schéma
při prvním vložení přizpůsobí datům. Pokud chcete mít schéma plně pod kontrolou, omezte evoluci ve výchozím
schématu. V přísném režimu evitaDB vyvolá výjimku, pokud vstupní data neodpovídají schématu.

[Kolekce entit](data-model.md#kolekce) i v tomto režimu vytvořte ručně. Poté můžete hned vkládat data a evitaDB
podle nich vytvoří schéma. Při každém dalším vložení či aktualizaci entity ověří data vůči existujícímu schématu.
Stejný atribut tedy nemůžete jednou uložit jako číslo a podruhé jako řetězec. První použití určí schéma,
které musejí další zápisy dodržet.

<Note type="info">
Pokud při vložení první entity zadáte primární klíč, evitaDB ho bude vyžadovat i při vkládání všech dalších entit.
Pokud u první entity nastavíte primární klíč na `NULL`, evitaDB bude klíče generovat a ručně zadané odmítne.
Nová schémata atributů dostanou automaticky příznaky `nullable` a `filterable`. Atributy, jejichž typ není pole,
dostanou i příznak `sortable`. Klient tak může hned filtrovat a řadit podle téměř libovolného atributu, databáze
ale spotřebuje hodně prostředků. Reference se vytvářejí jako `indexed` bez příznaku `faceted`.
</Note>

Mezi přísným a plně automatickým režimem evoluce existuje několik mezistupňů. Podrobnosti najdete v
<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/EvolutionMode.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/EvolutionMode.cs</SourceClass></LS>.
Můžete například nastavit přísnou kontrolu celého schématu a povolit automatické přidávání nových jazykových
nastavení nebo měn při prvním použití.

<Note type="info">

<NoteTitle toggles="false">

##### Seznam mutací souvisejících s režimem evoluce
</NoteTitle>

V rámci `ModifyEntitySchemaMutation` můžete použít mutace:

- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/entity/AllowEvolutionModeInEntitySchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Entities/AllowEvolutionModeInEntitySchemaMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/entity/DisallowEvolutionModeInEntitySchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Entities/DisallowEvolutionModeInEntitySchemaMutation.cs</SourceClass></LS>**

</Note>

#### Jazyky a měny

Schéma určuje seznam povolených měn a jazykových nastavení. Předpokládáme, že obě skupiny mají jen několik, nejvýše
nižší desítky položek. Pokud je systém zná předem, může pro každou skupinu vygenerovat ve webových API výčtový typ.
Při psaní dotazů pak vývojářům pomáhá automatické doplňování. E-shopy obvykle seznam měn ani jazykových nastavení
nerozšiřují často, protože každá změna vyžaduje hodně ruční práce. Kontrola povolených hodnot brání tomu, abyste
omylem uložili cenu v nepovolené měně nebo nepovolenou lokalizaci.

<Note type="question">

<NoteTitle toggles="true">

##### Proč nejsou v schématu uvedeny ceníky, když měny ano?
</NoteTitle>

Ceníky mají oproti jazykovým nastavením a měnám spíš povahu dat. Jejich seznam se může měnit velmi často a může
obsahovat tisíce až desetitisíce položek. Generovat pro ceníky výčtové hodnoty a měnit schémata webových API
pokaždé, když ceník přibude nebo zmizí, by nebylo praktické.
</Note>

<Note type="info">

<NoteTitle toggles="false">

##### Seznam mutací souvisejících s jazyky a měnami
</NoteTitle>

V rámci `ModifyEntitySchemaMutation` můžete použít mutace:

- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/entity/AllowCurrencyInEntitySchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Entities/AllowCurrencyInEntitySchemaMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/entity/DisallowCurrencyInEntitySchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Entities/DisallowCurrencyInEntitySchemaMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/entity/AllowLocaleInEntitySchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Entities/AllowLocaleInEntitySchemaMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/entity/DisallowLocaleInEntitySchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Entities/DisallowLocaleInEntitySchemaMutation.cs</SourceClass></LS>**

</Note>

#### Umístění v hierarchii

Pokud povolíte umístění v hierarchii, mohou entity daného typu tvořit strom. Každá entita může mít nejvýše jednoho
rodiče a libovolný počet potomků. Hloubka stromu ani počet sourozenců na jedné úrovni nejsou omezené.

Po povolení hierarchie vytvoří evitaDB pro daný typ entity nový
<SourceClass>evita_engine/src/main/java/io/evitadb/index/hierarchy/HierarchyIndex.java</SourceClass>.
Pokud je reference na entitu v hierarchii označená jako *indexed*, evitaDB pro každý uzel indexuje odkazující
entity zvlášť. Díky tomu rychle vyhodnotí [filtrovací omezení `hierarchyWithin`](../query/filtering/hierarchy.md).
Při [úrovni indexování](#indexování-referencí) `FOR_FILTERING_AND_PARTITIONING` má každá referencovaná entita
v hierarchii vlastní <SourceClass>evita_engine/src/main/java/io/evitadb/index/ReducedEntityIndex.java</SourceClass>
s redukovanými indexy atributů a cen odkazujících entit. Na úrovni `FOR_FILTERING` má entita v hierarchii,
na kterou odkazuje více entit, také vlastní
<SourceClass>evita_engine/src/main/java/io/evitadb/index/ReducedEntityIndex.java</SourceClass>. Pokud na ni odkazuje
jen jedna entita, její oddíl se uloží jako řádek v
<SourceClass>evita_engine/src/main/java/io/evitadb/index/VirtualReferencePartitionIndex.java</SourceClass> reference.

##### Osiřelé uzly hierarchie

Při vytváření stromu záleží na pořadí, ve kterém do něj připojujete uzly. Aby byl strom konzistentní, měli byste
začít od kořenových uzlů a postupovat k jejich potomkům. To může být obtížné při kopírování existujícího stromu
do externího systému. Ve skriptu je mnohem jednodušší a rychlejší indexovat záznamy po dávkách v jejich přirozeném
pořadí. Podobný problém nastává při odstranění vnitřního uzlu, jehož potomci mají ve stromu zůstat. Vývojáři by
je mohli nejdřív připojit k jiným rodičům, často však nemohou přímo ovlivnit pořadí operací.

Proto evitaDB rozpoznává **osiřelé uzly hierarchie**. Osiřelý uzel odkazuje na rodiče s primárním klíčem, který
evitaDB ještě nezná, nebo jeho rodič sám nemá místo v hlavním stromu. Osiřelé uzly jsou v indexu, ale
[dotazy na hierarchii](../query/filtering/hierarchy.md) s nimi nepočítají. Jakmile se uzel s referencovaným
primárním klíčem připojí k hlavnímu stromu, připojí se i jeho osiřelé uzly nebo celé podstromy. Strom se tak
postupně dostane do konzistentního stavu.

<Note type="info">

<NoteTitle toggles="false">

##### Seznam mutací souvisejících s umístěním v hierarchii
</NoteTitle>

V rámci `ModifyEntitySchemaMutation` můžete použít mutaci:

- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/entity/SetEntitySchemaWithHierarchyMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Entities/SetEntitySchemaWithHierarchyMutation.cs</SourceClass></LS>**

</Note>

### Ceny

Pokud u daného typu entity povolíte ceny, můžete k entitám ukládat ceny a podle cenových omezení je
[filtrovat](../query/filtering/price.md) i [řadit](../query/ordering/price.md). Entita může být bez ceny nebo mít
libovolný počet cen. Systém počítá i s desítkami až stovkami cen u jedné entity.
Pro každou kombinaci `priceList` a `currency` existuje speciální
<SourceClass>evita_engine/src/main/java/io/evitadb/index/price/PriceListAndCurrencyPriceSuperIndex.java</SourceClass>.

<Note type="info">

<NoteTitle toggles="false">

##### Mutace pro nastavení cen
</NoteTitle>

V rámci `ModifyEntitySchemaMutation` můžete použít mutaci:

- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/entity/SetEntitySchemaWithPriceMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/Entities/SetEntitySchemaWithPriceMutation.cs</SourceClass></LS>**

</Note>

### Atributy

Typ entity může mít libovolný počet atributů, včetně žádného. Systém počítá s desítkami atributů na entitu.
Hlídejte si počet atributů s příznaky `filterable`, `sortable` a `unique`. Každý filtrovatelný atribut má
vlastní index <SourceClass>evita_engine/src/main/java/io/evitadb/index/attribute/FilterIndex.java</SourceClass>,
každý řaditelný atribut <SourceClass>evita_engine/src/main/java/io/evitadb/index/attribute/SortIndex.java</SourceClass>
a každý jedinečný atribut <SourceClass>evita_engine/src/main/java/io/evitadb/index/attribute/UniqueIndex.java</SourceClass>
nebo <SourceClass>evita_engine/src/main/java/io/evitadb/index/attribute/GlobalUniqueIndex.java</SourceClass>.
Atributy bez příznaků `filterable`, `sortable` a `unique` nezabírají operační paměť.

Pro atribut s indexem pro filtrování můžete zapnout [akcelerátor filtrování](#akcelerátory-filtrování). Zrychlí
vyhodnocení některých omezení, ale zabere víc paměti a přidá práci při zápisu.

<LS to="j,e,r,g">

Příznak `localized` ve schématu říká, že se atribut vztahuje ke konkrétnímu jazykovému a regionálnímu nastavení
<LS to="j,e,r,g">[locale](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Locale.html)</LS>
<LS to="c">[locale](https://learn.microsoft.com/en-us/dotnet/api/system.globalization.cultureinfo)</LS>.
</LS>

Schéma atributu můžete označit jako *zastaralé*. Označení se promítne do generované dokumentace webového API.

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
Schéma atributu popisuje rozhraní
<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/AttributeSchemaContract.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/IAttributeSchema.cs</SourceClass></LS>
</LS>

</Note>

<Note type="warning">

<NoteTitle toggles="false">

##### Přejmenování atributu nepřenáší již uložená data
</NoteTitle>

`ModifyAttributeSchemaNameMutation` přejmenuje atribut ve schématu katalogu, entity nebo reference. Globální
atribut přejmenuje ve všech entitách, které ho používají. Už uložené hodnoty atributu a jejich indexy zůstanou
pod starým názvem. Jejich přesun spolu se změnou schématu řeší [úloha č. 409](https://github.com/FgForrest/evitaDB/issues/409).
Pokud kolekce obsahuje entity, server přejmenování povolí a zapíše varování. Při filtrování a řazení podle nového
názvu pak najde jen entity zapsané po přejmenování. Pokud má atribut
[akcelerátor filtrování](#akcelerátory-filtrování), v neprázdné kolekci ho nelze přejmenovat vůbec. Index akcelerátoru
lze založit jen pro název, pod kterým zatím žádné hodnoty nejsou indexované. Přejmenování data nepřesouvá, takže
pod novým názvem mohou zůstat hodnoty jiného, dříve přejmenovaného či odstraněného atributu. Založení indexu pro
takový název by způsobilo chybu při každém zápisu atributu i při příštím načtení katalogu. Server proto takové
přejmenování odmítá, dokud úloha č. 409 nevyřeší přesun uložených dat.

Přejmenujte atribut před vložením první entity. U katalogu, který už obsahuje data, postupujte stejně jako u
[akcelerátorů filtrování](#tento-akcelerátor-nelze-zapnout-pro-již-existující-data). Vytvořte nový katalog s
přejmenovaným atributem, nahrajte do něj data a nahraďte jím původní katalog. Verze před 2026.3 ponechávaly vedle
přejmenovaného atributu také atribut pod původním názvem. Ten můžete odstranit pomocí `RemoveAttributeSchemaMutation`.

</Note>

#### Výchozí hodnota

Atributu můžete nastavit výchozí hodnotu. Použije se jen tehdy, když vytváříte novou entitu a hodnotu atributu neuvedete.

#### Povolený počet desetinných míst

Nastavení počtu desetinných míst (`indexedDecimalPlaces` ve schématu atributu) umožňuje při indexování převést
přesné číselné typy jako
<LS to="j,e,r,g">[BigDecimal](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/math/BigDecimal.html)</LS><LS to="c">[decimal](https://learn.microsoft.com/en-us/dotnet/api/system.decimal)</LS>
na primitivní typ
<LS to="j,e,r,g">[int](https://docs.oracle.com/javase/tutorial/java/nutsandbolts/datatypes.html)</LS><LS to="c">[int](https://learn.microsoft.com/en-us/dotnet/api/system.int32)</LS>,
který zabere výrazně méně místa a umožňuje rychlé binární vyhledávání v poli nebo bitsetu. V kontejneru atributu
zůstává původní přesná hodnota. Pro filtrování a řazení databáze interně používá primitivní reprezentaci.

Databáze číslo vynásobí deseti umocněnou na nastavený počet desetinných míst a výsledek zaokrouhlí na nejbližší
celé číslo. Pokud leží přesně uprostřed, zaokrouhlí ho směrem od nuly. Při dvou desetinných místech tedy
indexuje `1.234` jako `123` a `1.235` jako `124`. Entita přijímá i další desetinná místa a vrací číslo tak,
jak bylo zapsané. Index tato místa nerozlišuje. Dvě čísla, která po převodu dávají stejné celé číslo, například
`1.2251` a `1.2349`, která při dvou místech dávají `123`, mají pro filtrování, řazení a kontrolu jedinečnosti
stejnou hodnotu. Splňují stejná filtrovací omezení, atribut s požadavkem na jedinečnost přijme jen jedno z nich
a při řazení rozhodne primární klíč. Číslo ve filtrovacím omezení databáze před porovnáním zaokrouhlí stejně.
[Složený atribut pro řazení](#složené-atributy-pro-řazení) je výjimka a řadí podle přesné hodnoty.

Výchozí počet desetinných míst je nula. Bez vlastního nastavení tedy databáze filtruje a řadí podle celých čísel.
Pro průměrné hodnocení potřebujete aspoň jedno desetinné místo. Bez něj se `4.5` i `4.8` indexují jako `5`
a řazení podle hodnocení je nerozliší.

Zaokrouhlování šetří místo v indexu. Tentýž atribut může v některých entitách obsahovat velká celá čísla a v
jiných čísla s mnoha desetinnými místy. Všechny hodnoty se po převodu musejí vejít do primitivního typu. Zvolte
proto počet desetinných míst tak, aby se každá hodnota po vynásobení deseti umocněnou na tento počet vešla do
rozsahu typu int. Číslo mimo tento rozsah nelze indexovat. Zápis do filtrovatelného, řaditelného nebo jedinečného
atributu vyvolá výjimku a dotaz s takovým číslem ve filtrovacím omezení databáze odmítne.

Počet desetinných míst nastavte před vložením první entity. Po změně nastavení evitaDB už indexované hodnoty
nepřevede. Pokud katalog už obsahuje data, vytvořte nový katalog se změněným nastavením, nahrajte do něj data
a nahraďte jím původní katalog. Přeindexování uložených dat při změně schématu řeší
[úloha č. 409](https://github.com/FgForrest/evitaDB/issues/409).

#### Akcelerátory filtrování

Když atribut označíte jako `filterable` nebo `unique`, vznikne index, který najde entity podle přesné hodnoty
nebo rozsahu hodnot a ostatní hodnoty nemusí procházet. Pro vyhledávání podřetězců, například pro dotaz
„najděte produkty, jejichž kód obsahuje `epix`“, se index seřazený podle celých hodnot použít nedá. Z pořadí
hodnot totiž nepoznáte, co obsahují uvnitř. evitaDB proto prochází jednotlivé různé hodnoty atributu. U kolekce
s několika tisíci různých hodnot je to stále rychlé, u stovek tisíc hodnot jde o nejpomalejší část dotazu.

**Akcelerátor filtrování** je doplňkový index, který evitaDB udržuje vedle běžného indexu, aby mohla takový dotaz
vyhodnotit přímo. Akcelerátory musíte zapnout výslovně. Každý zabírá paměť po celou dobu, kdy jsou data načtená,
a přidává práci při každém zápisu či změně atributu. Zapínáte je tedy jen pro atributy, u kterých je vaše dotazy
potřebují. Ostatní atributy tuto režii nemají.

Dostupné akcelerátory jsou konstanty v
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/AttributeFilterAccelerator.java</SourceClass>.
Každá konstanta pojmenovává *funkci, kterou index získá*. Použitá datová struktura je interní detail a může se
mezi verzemi měnit.

##### Deklarace akcelerátoru

Akcelerátor nastavíte u atributu vedle příznaků `filterable`, `unique` a `sortable` jako samostatnou volbu.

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

Builder schématu atributu nabízí čtyři metody:

<dl>
    <dt>`acceleratedFor(accelerators...)`</dt>
    <dd>nastaví uvedené akcelerátory ve výchozím rozsahu, tedy pro nearchivované entity</dd>
    <dt>`acceleratedForInScope(scope, accelerators...)`</dt>
    <dd>nastaví je pro jeden konkrétní [rozsah](#rozsahy), takže můžete zrychlit dotazy nad živými daty bez režie
    stejného indexu nad archivovanými daty</dd>
    <dt>`nonAcceleratedFor(accelerators...)`</dt>
    <dd>odebere uvedené akcelerátory ze všech rozsahů</dd>
    <dt>`nonAcceleratedForInScope(scope, accelerators...)`</dt>
    <dd>odebere je pouze z jednoho rozsahu</dd>
</dl>

Akcelerátor zrychluje **existující** index. Atribut proto musí mít v daném rozsahu příznak `filterable` nebo
`unique`, jinak evitaDB nastavení odmítne. Jeden příznak stačí, protože atribut `unique` se indexuje ve stejné
struktuře jako atribut `filterable`.

##### Vyhledávání podřetězců

`SUBSTRING_SEARCH` je aktuálně jediný akcelerátor. Zrychluje
[`attributeContains`](../query/filtering/string.md#atribut-obsahuje) a
[`attributeEndsWith`](../query/filtering/string.md#atribut-končí-řetězcem). Obě omezení vracejí stejné entity s akcelerátorem
i bez něj. Liší se jen rychlost vyhledání.

Při zapnutém akcelerátoru rozdělí evitaDB každou hodnotu atributu na překrývající se tříznakové sekvence. Z hodnoty
`garmin` tak vzniknou `gar`, `arm`, `rmi` a `min`. U každé sekvence si databáze pamatuje, které hodnoty ji
obsahují. Stejně rozdělí i hledaný vzor. Vyhovět mohou pouze hodnoty, které obsahují *všechny* jeho sekvence.
evitaDB proto spočítá průnik příslušných seznamů a přesnou shodu ověří jen u zbývajících kandidátů. Nemusí tak
kontrolovat každou hodnotu atributu.

<Note type="question">

<NoteTitle toggles="true">

##### Proč akcelerátor nezrychluje i `attributeStartsWith`?

</NoteTitle>

Omezení je už teď rychlé a akcelerátor by ho zpomalil. Hodnoty jsou seřazené, takže ty se stejnou předponou leží
vedle sebe. evitaDB najde první z nich a čte dál, dokud předpona odpovídá. Zbytek hodnot nemusí procházet.
Použití akcelerátoru by vyžadovalo spočítat průnik seznamů sekvencí a ověřit kandidáty, což by pro stejný
výsledek přidalo práci.

</Note>

Při změně schématu evitaDB ověří všechny následující podmínky. Pokud některá neplatí, změnu odmítne.

<dl>
    <dt>typ atributu je `String` nebo `String[]`</dt>
    <dd>na podřetězce lze dělit pouze text</dd>
    <dt>jde o atribut entity, ne reference</dt>
    <dd>vyhovují i atributy sdílené v celém katalogu. Index vzniká pro každou kolekci entit zvlášť a nezahrnuje
    hodnoty atributů [referencí](#reference). Toto omezení plánujeme v některé z budoucích verzí odstranit</dd>
    <dt>kolekce entit ještě neobsahuje žádné entity</dt>
    <dd>index se plní při vkládání entit a evitaDB ho pro už uložená data neumí zpětně sestavit. Akcelerátor proto
    nastavte před vložením první entity. Index čísluje různé hodnoty atributu od první vložené hodnoty a dříve uložené
    hodnoty už zpětně očíslovat nelze. Pozdější zapnutí by způsobilo chybu při dalším zápisu atributu i při příštím
    načtení katalogu</dd>
</dl>

<Note type="warning">

<NoteTitle toggles="false">

##### Tento akcelerátor nelze zapnout pro již existující data
</NoteTitle>

V kolekci, která už obsahuje entity, evitaDB nastavení akcelerátoru odmítne. V naplněném katalogu ho tedy nelze
zapnout přímo.

Vytvořte nový katalog, nastavte v něm akcelerátor před vložením prvních dat, nahrajte do něj data a původní katalog
jím nahraďte. Při plánování migrace počítejte s úplným opětovným importem. Změny schématu, při kterých se přeindexují
uložená data, řeší [úloha č. 409](https://github.com/FgForrest/evitaDB/issues/409).

</Note>

Akcelerátor může u každého atributu zabrat hodně paměti. Jeho zapnutí proto zvažujte pečlivěji než běžné nastavení
příznaků `filterable`, `sortable` a `unique`:

- **Nejvíc získáte u krátkých hodnot s rozmanitými znaky**, například u kódů produktů, katalogových čísel a názvů.
  Čím rozmanitější znaky, tím vzácnější je každá tříznaková sekvence a tím méně kandidátů je třeba ověřit.
- **Nejméně získáte u dlouhých hodnot s malým počtem různých znaků.** Nejhůř v měření dopadl dlouhý identifikátor
  složený jen z číslic. Při deseti různých znacích se některé trojice objevují ve třetině hodnot. Průnik tedy
  výběr příliš nezúží a většina práce zůstane na ověření kandidátů.
- **Akcelerátor nedokáže indexovat hodnoty kratší než tři znaky.** Ani při hledání vzoru kratšího než tři znaky
  ho nelze použít a databáze automaticky projde všechny hodnoty. Pokud v atributu hledáte jen jednoznakové nebo
  dvouznakové vzory, akcelerátor spotřebovává paměť a vyžaduje práci při zápisu, dotazy ale nezrychlí.
- **Pečlivě zvažte použití u hashů, URL a dlouhého volného textu.** Tyto atributy zabírají v akcelerátoru nejvíc
  místa, protože téměř každá hodnota je jiná a dlouhá. V obsahovém katalogu s přibližně milionem článků zabral
  akcelerátor jediného atributu s dlouhými texty asi 159 MB heapu, zatímco u atributu s často se opakujícími
  hodnotami asi 21 MB. Akcelerátory několika atributů, ve kterých se skutečně hledaly podřetězce, zabraly
  dohromady asi 184 MB. Pro všechny textové atributy v témže katalogu by zabraly 743 MB, z větší části kvůli
  hashům, identifikátorům a URL, ve kterých se podřetězce nikdy nehledaly.

**evitaDB využívá akcelerátor podle odhadované náročnosti.** Nejprve odhadne, kolik hodnot může podle vzoru
vyloučit. Pokud je vzor běžný a vyhověla by mu velká část hodnot, bývá rychlejší projít hodnoty přímo. Odhad
je záměrně opatrný, takže evitaDB někdy projde hodnoty i tehdy, kdy by akcelerátor odpověděl rychleji. Výsledky
jsou v obou případech stejné.

**U dotazů v relaci pro čtení a zápis evitaDB vždy prochází hodnoty přímo.** Akcelerátor pracuje s poslední
zveřejněnou verzí dat, takže nevidí změny, které běžící transakce ještě nepotvrdila. Aby se tyto změny promítly
do výsledku, evitaDB pro celý dotaz použije přímý průchod. To je důležité například u importu nebo synchronizace,
kdy čtete pomocí `attributeContains` ve stejné relaci, ve které zapisujete. Výsledky jsou správné, ale dotaz
trvá stejně jako přímý průchod. Pokud chcete využít akcelerátor, čtěte v samostatné relaci pouze pro čtení
(`evita.queryCatalog(...)`).

### Složené atributy pro řazení

Složený atribut pro řazení je virtuální atribut tvořený hodnotami několika jiných atributů. Slouží výhradně k
řazení. evitaDB používá předem sestavený řadicí index, díky kterému řadí entity mnohem rychleji, než kdyby
porovnávala hodnoty atributu až při dotazu. Pokud v `orderBy` uvedete dva samostatné atributy, evitaDB nejprve
seřadí entity s prvním atributem. Podle druhého atributu pak řadí jen entity, kterým první chybí. Při shodě hodnot
prvního jednoduchého či složeného atributu rozhoduje primární klíč ve stejném směru řazení. Atributy
`Predecessor` a `ReferencedEntityPredecessor` se řadí podle pořadí v řetězci. Předem sestavené řadicí indexy
jiný postup neumožňují, protože druhé kritérium je známé až při dotazu.

Pokud potřebujete řadit podle kombinace hodnot více atributů, můžete z nich vytvořit složený atribut pro řazení.
U každé jeho složky zvolíte vzestupné či sestupné řazení a také to, zda se entity, kterým daná složka chybí,
zařadí na začátek, nebo na konec. V `orderBy` pak uvedete jediný složený atribut. Získáte požadované pořadí
a zachováte rychlost řazení podle předem sestaveného indexu.
Atributy typu `Predecessor` ani `ReferencedEntityPredecessor` nemohou být složkami takového atributu.

Složený atribut pro řazení vznikne, jen pokud entita obsahuje alespoň jednu z jeho složek. Entity, kterým chybějí
všechny tyto složky, se řadí podle dalšího kritéria v dotazu. Pokud žádné další kritérium není, řadí se vzestupně
podle primárního klíče.

Schéma složeného atributu pro řazení můžete označit jako *zastaralé*. Označení se promítne do generované
dokumentace webového API.

<Note type="info">

<NoteTitle toggles="false">

##### Mutace schématu složeného atributu pro řazení
</NoteTitle>

V rámci `ModifyEntitySchemaMutation` můžete použít mutace:

- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/sortableAttributeCompound/CreateSortableAttributeCompoundSchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/SortableAttributeCompounds/CreateSortableAttributeCompoundSchemaMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/sortableAttributeCompound/RemoveSortableAttributeCompoundSchemaMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/SortableAttributeCompounds/RemoveSortableAttributeCompoundSchemaMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/sortableAttributeCompound/ModifySortableAttributeCompoundSchemaNameMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/SortableAttributeCompounds/ModifySortableAttributeCompoundSchemaNameMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/sortableAttributeCompound/ModifySortableAttributeCompoundSchemaDescriptionMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/SortableAttributeCompounds/ModifySortableAttributeCompoundSchemaDescriptionMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/sortableAttributeCompound/ModifySortableAttributeCompoundSchemaDeprecationNoticeMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/SortableAttributeCompounds/ModifySortableAttributeCompoundSchemaDeprecationNoticeMutation.cs</SourceClass></LS>**
- **<LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/sortableAttributeCompound/SetSortableAttributeCompoundSchemaIndexedMutation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/Mutations/SortableAttributeCompounds/SetSortableAttributeCompoundIndexedMutation.cs</SourceClass></LS>**

Schéma složeného atributu pro řazení popisuje rozhraní
<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/SortableAttributeCompoundSchemaContract.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/ISortableAttributeCompoundSchema.cs</SourceClass></LS>

</Note>

### Asociovaná data

Typ entity může mít libovolný počet položek asociovaných dat. Systém počítá s desítkami položek na entitu.

Příznak `localized` ve schématu říká, že se asociovaná data vztahují ke konkrétnímu jazykovému a regionálnímu nastavení
<LS to="j,e,r,g">[locale](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Locale.html)</LS>
<LS to="c">[locale](https://learn.microsoft.com/en-us/dotnet/api/system.globalization.cultureinfo)</LS>.

Schéma asociovaných dat můžete označit jako *zastaralé*. Označení se promítne do generované dokumentace webového API.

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
Schéma asociovaných dat popisuje rozhraní <LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/AssociatedDataSchemaContract.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/IAssociatedDataSchema.cs</SourceClass></LS>.
</LS>

</Note>

### Reference

Typ entity může mít libovolný počet referencí. Spravované reference odkazují na entity ve stejném katalogu
a evitaDB může kontrolovat jejich konzistenci. Nespravované reference odkazují na entity, které spravují externí
systémy. Reference může odkazovat i na stejný typ entity, ze kterého vychází. Jeden typ entity může mít několik
referencí na tentýž cílový typ.

Reference může mít libovolný počet atributů, které se vztahují pouze ke konkrétní vazbě mezi dvěma entitami.
[Globální atribut](#schéma-globálního-atributu) nelze použít jako atribut reference. Jinak pro atributy referencí
platí stejná pravidla jako pro běžné atributy entity.

<Note type="info">

<NoteTitle toggles="false">

##### Seznam mutací souvisejících s referencí
</NoteTitle>

V rámci `ModifyEntitySchemaMutation` můžete použít tyto mutace:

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
Schéma reference popisují rozhraní
<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/ReferenceSchemaContract.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/IReferenceSchema.cs</SourceClass></LS> a
<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/ReflectedReferenceSchemaContract.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/IReflectedReferenceSchema.cs</SourceClass></LS>
</LS>

</Note>

#### Směr reference

Reference jsou jednosměrné. Pokud entita A odkazuje na entitu B, entita B automaticky neodkazuje zpět na entitu A.
Obousměrnou vazbu vytvoříte tak, že u druhého typu entity definujete reflektovanou referenci a určíte, ke které
původní referenci patří. Reflektovaná reference může dědit atributy původní reference a může mít i vlastní atributy.
Vztah ukazuje následující diagram entit a vztahů:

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

Reflektovaná reference musí zdědit každý atribut, který používá některý ze zděděných složených atributů pro řazení.
Jinak evitaDB schéma odmítne při uzavření relace nebo při aktivaci katalogu. Zahrňte proto do dědění i chybějící
atributy, nebo ve stejném filtru dědičnosti vylučte složený atribut podle názvu, například pomocí
`withAttributesInheritedExcept("label", "validityLabel")`. Pokud pomocí `withAttributesInherited(...)` dědíte jen
vyjmenované atributy, složený atribut do seznamu nezařazujte. Stejné pravidlo platí pro složený atribut definovaný
přímo u reflektované reference, pokud používá atribut, který už reference nedědí. Filtr dědičnosti takový složený
atribut neodstraní. Buď znovu povolte dědění jeho složek, nebo ho odstraňte pomocí `withoutSortableAttributeCompound(...)`.

Při vytvoření, změně nebo odstranění původní reference evitaDB automaticky vytvoří, změní nebo odstraní i
reflektovanou referenci. Změny fungují i opačným směrem. Změníte-li reflektovanou referenci, aktualizuje se původní.

<Note type="warning">

Původní reference může existovat i v době, kdy referencovaná entita ještě neexistuje. V takovém případě je
reference osiřelá. Při vytvoření reflektované reference už referencovaná entita existovat musí. Současně totiž
vzniká i původní reference a ta musí mít platný cíl. Toto pravidlo udržuje data konzistentní při přesunu entit
mezi [rozsahy](#rozsahy), které s původními a reflektovanými referencemi zacházejí různě.

</Note>

Pokud při vytvoření reference některý atribut na druhé straně chybí, evitaDB ho tam doplní s výchozí hodnotou.
Pokud atribut výchozí hodnotu nemá, evitaDB vyvolá výjimku.

#### Indexování referencí

Pro každou referenci ve schématu entity zvolte jednu ze tří úrovní indexování
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/ReferenceIndexType.java</SourceClass>:

<dl>
    <dt>NONE</dt>
    <dd>Reference nemá vlastní index. Tuto úroveň použijte, pokud podle existence reference ani podle jejích
    atributů nepotřebujete filtrovat nebo řadit a chcete šetřit paměť i místo na disku.</dd>
    <dt>FOR_FILTERING</dt>
    <dd>Reference má základní index pro filtrovací omezení [`referencedEntityHaving`](../query/filtering/references.md)
    a omezení řazení [`referenceProperty`](../query/ordering/reference.md). Jde o nejnižší úroveň indexování,
    která umožňuje filtrovat podle existence reference a jejích atributů. Hodí se pro základní filtrování
    referencí při nízké spotřebě paměti a místa na disku, zejména pokud reference zřídka používáte ve složitých
    dotazech nebo pokud má úspora místa přednost před výkonem dotazů. Tuto úroveň doporučujeme jako výchozí.
    Ve většině případů stačí.</dd>
    <dt>FOR_FILTERING_AND_PARTITIONING</dt>
    <dd>Reference má základní index pro filtrovací omezení [`referencedEntityHaving`](../query/filtering/references.md)
    a omezení řazení [`referenceProperty`](../query/ordering/reference.md) a navíc indexové oddíly pro zdrojový
    typ entity, který obsahuje schéma reference. Tato úroveň vytváří další datové struktury rozdělené podle
    referencí. Mohou výrazně zrychlit složité dotazy, které filtrují podle reference, zejména nad velkými datovými
    sadami. Tuto úroveň použijte, pokud podle referencí filtrujete často a záleží vám na výkonu dotazů. Spotřebuje
    více paměti a místa na disku než úroveň `FOR_FILTERING`.</dd>
</dl>

Indexové oddíly mají podobu <SourceClass>evita_engine/src/main/java/io/evitadb/index/ReducedEntityIndex.java</SourceClass>.
Pro každou referencovanou entitu vznikne oddíl, který obsahuje atributové, cenové a další indexy omezené na entity,
které na ni odkazují. Představte si typ entity `Product` s referencí `categories` na typ entity `Category`.
Reference má úroveň indexování `FOR_FILTERING_AND_PARTITIONING`. Chcete najít všechny produkty v určité kategorii,
které zároveň splňují deset dalších omezení. Mají být například zveřejněné, aktuálně platné a mít dostupnou cenu
v eurech v ceníku uživatele. Dotaz lze vyhodnotit nad jediným velkým indexem s údaji o všech produktech v databázi.
S indexovými oddíly postačí mnohem menší index s údaji o produktech, které mají vazbu na požadovanou kategorii.
Databáze tak prohledá mnohem méně dat a odpoví rychleji. Oddíly ovšem zabírají poměrně hodně paměti.

##### Indexované komponenty

Úroveň indexování určuje, kolik se toho pro referenci indexuje. Indexované komponenty určují, které druhy indexů
se vůbec vytvoří. Pro každý rozsah, kde je reference indexovaná, platí sada komponent
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/ReferenceIndexedComponents.java</SourceClass>:

<dl>
    <dt>REFERENCED_ENTITY</dt>
    <dd>Vytváří indexy, ve kterých je klíčem referencovaná entita. Tyto indexy čte každý dotaz nad referencí:
    [`referenceHaving`](../query/filtering/references.md#reference-having) se všemi vnitřními omezeními,
    [`hierarchyWithin`](../query/filtering/hierarchy.md) nad referencí, [`facetHaving`](../query/filtering/references.md#facet-having),
    řazení podle [`referenceProperty`](../query/ordering/reference.md), filtrování a řazení uvnitř
    [`referenceContent`](../query/requirements/fetching.md#obsah-referencí) i hierarchie a histogramy reference
    v doplňkových výsledcích. Jde o výchozí nastavení a **každý rozsah, kde je reference indexovaná, musí tuto
    komponentu obsahovat**. Pokud v takovém rozsahu chybí, evitaDB při uzavření relace, která schéma změnila,
    schéma odmítne.</dd>
    <dt>REFERENCED_GROUP_ENTITY</dt>
    <dd>Navíc vytváří indexy, ve kterých je klíčem skupinová entita reference. Tyto indexy čte
    [`groupHaving`](../query/filtering/references.md#group-having). Komponenta platí pro reference s typem skupiny.
    Seskupená reference s [histogramy](#histogramy-referencí) ji potřebuje v každém rozsahu, ve kterém má zapnuté
    indexování histogramů.</dd>
</dl>

Skupinové indexy nemohou nahradit indexy podle referencovaných entit. Referenci bez skupiny neobsahuje žádný
skupinový index a všechny reference jedné entity ve stejné skupině v něm splývají. Nelze v něm tedy vyhodnotit
omezení pro jednu konkrétní referenci.

[Reflektovaná reference](#směr-reference) dědí indexované komponenty původní reference, pokud nemá vlastní
nastavení. Má-li vlastní nastavení, použije se `REFERENCED_ENTITY` v každém rozsahu, ve kterém je reference
indexovaná a který v nastavení není výslovně uvedený.

##### Fasety referencí

Když u reference zapnete *faceted*, evitaDB pro daný typ entity vytvoří index
<SourceClass>evita_engine/src/main/java/io/evitadb/index/facet/FacetReferenceIndex.java</SourceClass>. Obsahuje struktury
optimalizované pro výpočet [souhrnu referencí](../query/requirements/reference.md#souhrn-referencí). Počty a statistiky
ze souhrnu se používají například ve filtrech e-shopů se zaškrtávacími políčky („Značka: Nike (42), Adidas (31),
Puma (18)“).

Po zapnutí faset pro referenci se všechny její instance zařazují do indexu faset. Reference můžete volitelně
seskupit do skupin faset, které odkazují na *spravovaný* nebo *nespravovaný* typ entity. Index faset vzniká už
při **indexování**, tedy při vytvoření nebo změně entity. Při výpočtu
[souhrnu referencí](../query/requirements/reference.md#souhrn-referencí) tak dotaz čte přímo připravený index.

Ve výchozím nastavení se do indexu faset zahrne **každá** instance reference s fasetami. Pomocí
[podmíněného indexování](#podmíněné-indexování-pomocí-výrazů) můžete výrazem určit, které instance se mají zahrnout.

<Note type="warning">

<NoteTitle toggles="false">

##### Indexování referencí a faset se nevztahuje na dříve uložená data
</NoteTitle>

Indexy referencí a faset evitaDB plní při vkládání nebo aktualizaci entit. Pro už uložené entity je zpětně
sestavit neumí. Pokud v neprázdné kolekci pro referenci v některém rozsahu zapnete indexování či fasety nebo
přidáte [indexovanou komponentu](#indexované-komponenty), server změnu přijme a zapíše varování. Při filtrování
podle reference přes
[`referenceHaving`](../query/filtering/references.md#reference-having),
[`groupHaving`](../query/filtering/references.md#group-having),
nebo [`facetHaving`](../query/filtering/references.md#facet-having) pak najde jen entity zapsané po změně. Jen ty
započítá i do [souhrnu referencí](../query/requirements/reference.md#souhrn-referencí).

Indexování a fasety reference nastavte před vložením první entity. Pokud katalog už obsahuje data, postupujte
stejně jako u [akcelerátorů filtrování](#tento-akcelerátor-nelze-zapnout-pro-již-existující-data). Vytvořte nový katalog
s požadovaným nastavením, nahrajte do něj data a nahraďte jím původní katalog.

</Note>

##### Histogramy referencí

Pomocí požadavku `attributeHistogram` umí evitaDB spočítat [histogram](../query/requirements/histogram.md) pro
jakýkoli číselný filtrovatelný atribut entity. Klient ale musí výslovně uvést všechny atributy, pro které
histogram potřebuje. Pokud se jejich sada mění, například když se některé skupiny parametrů produktu zobrazují
jako zaškrtávací políčka a jiné jako posuvníky, musí klient sám určit, pro které atributy si o histogram říct.
To komplikuje mezivrstvu i ukládání výsledků do cache na straně klienta.

**Indexování histogramů referencí** umožňuje definovat histogram přímo ve schématu reference. Pokud u reference
zapnete *bucketed*, evitaDB vedle indexu faset vytváří a udržuje index histogramu. Histogramy referencí se stejně
jako fasety **automaticky zahrnují do [souhrnu referencí](../query/requirements/reference.md#souhrn-referencí)**.
Klient si vyžádá souhrn a v jediné odpovědi dostane počty pro zaškrtávací fasety i histogramy pro posuvníky.
Jednotlivé atributy vyjmenovávat nemusí.

<Note type="info">

<NoteTitle toggles="true">

##### Fasety a posuvníky rozsahu v jedné referenci

</NoteTitle>

Představte si entitu Product s referencí `parameterValues` na entitu ParameterValue a skupinami typu Parameter.
Každá skupina parametrů má atribut `inputWidgetType`, který určuje způsob zobrazení uživateli:

- Parametry s `inputWidgetType == 'CHECKBOX'` mají **fasety** (uživatelé vybírají pomocí zaškrtávacích políček).
- Parametry s `inputWidgetType == 'INTERVAL'` mají **histogramy** (uživatelé vybírají rozsah posuvníkem).

Oba způsoby zobrazení můžete použít v jedné definici reference. Při indexování
[podmíněné výrazy](#podmíněné-indexování-pomocí-výrazů) (`facetedPartially` a `bucketedPartially`) zařadí každou
skupinu do příslušného typu indexu.

</Note>

Při definici histogramu zadáte **výraz pro hodnotu**. Jde o [výraz v EvitaEL](../query/expression-language.md),
který určuje hodnotu atributu pro zařazení každé instance reference do bucketu histogramu. Například
`$reference.referencedEntity.attributes['basicUnitValue']` načte atribut `basicUnitValue` z referencované entity.
Pro jednu referenci můžete v každém rozsahu definovat více **pojmenovaných indexů histogramů**. Název histogramu
určuje index a v různých rozsazích může mít histogram stejného názvu různé výrazy pro hodnotu.

Výraz pro hodnotu čte jediný atribut v jednom ze čtyř tvarů: `$reference.attributes['x']`,
`$reference.localizedAttributes['x']`, `$reference.referencedEntity.attributes['x']` nebo
`$reference.referencedEntity.localizedAttributes['x']`. Pomocí `?.` můžete bezpečně přistupovat k hodnotě, i když
část cesty chybí. Volitelně můžete přidat číselnou výchozí hodnotu, například `$reference.attributes['x'] ?? 0`.
Při definici schématu evitaDB odmítne jiné operátory, funkce, závorky kolem výrazu, index za atributem, druhý
atribut nebo nečíselnou výchozí hodnotu.

Výraz pro hodnotu může vrátit buď **skalární číselnou hodnotu** (`Byte`, `Short`, `Integer`, `Long`, `BigDecimal`),
nebo **číselný interval** (`ByteNumberRange`, `ShortNumberRange`, `IntegerNumberRange`, `LongNumberRange`,
`BigDecimalNumberRange`). Všechny ostatní typy včetně `DateTimeRange` a nečíselných skalárních typů evitaDB
při definici schématu odmítne. Stejně jako u faset vznikají všechna data histogramu už při **indexování**.
evitaDB vyhodnotí výraz při vytvoření nebo aktualizaci entity a při dotazu čte připravený index.

###### Histogramy z číselných intervalů

Pokud výraz pro hodnotu čte atribut typu `NumberRange`, instance reference přispívá celým intervalem
`[from, to]`. evitaDB indexuje jeho krajní body a při dotazu instanci započítá do **každého bucketu histogramu,
se kterým se interval překrývá**. Interval je uzavřený, takže se počítá i dolní a horní mez. Jedna instance
reference s intervalem přes několik bucketů tak zvýší počet výskytů v každém z nich. Hodnoty `min` a `max`
histogramu odpovídají nejnižšímu `from` a nejvyššímu `to` ze započtených intervalů. Interval bez dolní nebo
horní meze (neomezené `from` nebo `to`) přispívá od odpovídajícího okraje rozpětí nebo až k němu. Na jedné
referenci můžete pod různými názvy používat histogramy skalárních hodnot i intervalů.

<Note type="info">

Protože jedna instance reference může přispět do několika bucketů, `overallCount` histogramu intervalů sečte
**všechny dvojice instance a překrytý bucket**. Totéž platí pro součet počtů výskytů ve všech bucketech. Výsledek
bývá vyšší než počet jednotlivých instancí. Interval dostupnosti nebo platnosti tak pokryje každou polohu
posuvníku, která do něj spadá.

Výchozí hodnotu `?? value` lze zadat jen pro skalární zdroj. Chybějící interval do histogramu ničím nepřispívá.
Výchozí hodnotu pro intervalový zdroj proto evitaDB při definici schématu odmítne.

</Note>

evitaDB udržuje data histogramů ve stejných redukovaných indexech entit jako data faset. Pro seskupené reference
používá `ReducedGroupEntityIndex`, pro neseskupené `ReferencedTypeEntityIndex`. Data jsou předem rozdělená
a připravená, takže výpočet histogramu při dotazu je stejně rychlý jako výpočet souhrnu faset.

##### Podmíněné indexování pomocí výrazů

[Indexování faset](#fasety-referencí) i [histogramy referencí](#histogramy-referencí) umožňují zařazovat instance
reference podle podmínek `facetedPartially` a `bucketedPartially`. Výraz `facetedPartially` vybírá instance
do indexu faset a výraz `bucketedPartially`
do indexu histogramů. Pokud reference používá fasety i histogramy, můžete podmíněnými výrazy rozdělit instance
mezi oba typy indexů. Například parametry pro zaškrtávací políčka přidáte do indexu faset a parametry pro
posuvníky do indexu histogramů. Obě podmínky patří do jedné definice reference.

Oba výrazy používají jazyk [EvitaEL](../query/expression-language.md) a evitaDB je **vyhodnocuje při indexování**,
tedy při vytvoření nebo změně entity. Podle výsledku přidá instanci reference do příslušného indexu nebo ji z něj
odebere. Při dotazu už indexy obsahují pouze instance, které splnily podmínky. Při výpočtu souhrnu tedy není
třeba výrazy znovu vyhodnocovat.

**Přiřazení ke konkrétnímu histogramu (`assignedWhen`).** Výraz `bucketedPartially` určuje, které instance
reference se mohou vůbec zařadit do histogramů. Pojmenovaný histogram může přidat vlastní podmínku `assignedWhen`
a z vyhovujících instancí vybrat ty, které mají přispět právě do něj. Platit musí obě podmínky
(`bucketedPartially && assignedWhen`). Více histogramů jedné reference tak může vybírat překrývající se i disjunktní
množiny instancí. Každý histogram má vlastní `assignedWhen`. Každá instance, která projde podmínkou reference,
přispívá do všech histogramů, jejichž `assignedWhen` se vyhodnotí jako `true`, i do všech histogramů, které
`assignedWhen` nemají. Stejně jako jiné podmíněné výrazy se `assignedWhen` vyhodnocuje při indexování.
Používá stejné datové cesty přes `$entity`
a `$reference`, které jsou popsané níže.

**Dostupné datové cesty ve výrazu:**

Výraz má k dispozici dvě kontextové proměnné, `$entity` (entita, které reference patří) a `$reference` (právě
vyhodnocovaná reference). Můžete přes ně číst data vlastníka a samotné reference. Dál smíte přejít nejvýše
o jednu vazbu, tedy k referencované entitě, skupinové entitě nebo rodiči vlastníka.

Podmínky histogramu a fasety mohou číst různé údaje. Před změnou dat, která výraz histogramu čte, evitaDB příspěvek
reference z histogramu odebere a po změně ho znovu přidá. Podmínka histogramu proto může číst jen data, jejichž
změny evitaDB sleduje. Podmínka fasety toto omezení nemá.

**Podmínka histogramu** (`bucketedPartially` a `assignedWhen`) může číst:

- `$reference.referencedEntity.attributes['x']` – atributy referencované entity (například `status` referencované kategorie)
- `$reference.groupEntity?.attributes['x']` – atributy skupinové entity (skupina může chybět, proto použijte `?.`)
- `$reference.attributes['x']` – atributy samotné reference
- `$reference.referencedPrimaryKey` – primární klíč referencované entity (celé číslo)
- `$entity.attributes['x']` – atributy vlastníka reference
- `$entity.associatedData['x']` – asociovaná data vlastníka reference
- `$entity.primaryKey` – primární klíč vlastníka reference (celé číslo)
- `$entity.parentEntity.attributes['x']` – atributy rodiče vlastníka v hierarchii (přechod k jiné entitě stejného typu)
- `$entity.parentEntity != null` – kontrola, zda má vlastník reference rodiče

Lokalizovaný atribut nebo asociovaná data se čtou pro jedno jazykové nastavení, například
`$entity.localizedAttributes['x']['en']`, `$entity.localizedAssociatedData['x']['en']` nebo
`$reference.referencedEntity.localizedAttributes['x']['en']`. Výraz může hodnoty porovnávat a používat logické
i aritmetické operátory, `??`, `?.` a matematické funkce. U seznamů může použít `size()`, `any(...)`,
`all(...)`, `none(...)` nebo spread. Predikát či mapování přistupuje k prvku přes `$`. Název atributu nebo
asociovaných dat musí být řetězcový literál. Jazykové nastavení nebo index pole lze vypočítat, výraz pro tento
výpočet však nesmí číst `$entity` ani `$reference`. Uvnitř predikátu nebo mapování ve spreadu může číst prvek
`$`, například `$entity.associatedData['rows'].any($[$.size() - 1] > 0)`.

Podmínka histogramu **nesmí** číst:

- jiné reference vlastníka (`$entity.references['x']`) ani reference, asociovaná data, jazyková nastavení
  nebo hierarchického rodiče kterékoli z entit, ke kterým lze přejít
- nic, co závisí na tom, jaká jazyková nastavení entita má. Patří sem `$entity.locales`, `$entity.allLocales`
  nebo celá lokalizovaná hodnota bez výběru jazyka, například `$entity.localizedAttributes['x'].size()`
- `$entity.scope`
- `$reference.localizedAttributes` (číst je smí výraz pro hodnotu histogramu)
- samotnou referencovanou nebo skupinovou entitu ani rodiče vlastníka, jejich primární klíče nebo rozsahy. Číst
  lze jejich atributy a výjimkou je kontrola `$entity.parentEntity != null`
- data `$entity` nebo `$reference` uvnitř predikátu, mapování ve spreadu nebo výrazu pro klíč, například
  `$entity.attributes['tags'].any($ == $entity.attributes['code'])`
- vlastnost nebo prvek na pevném indexu či klíči z výsledku `??` nebo `*?`, pokud čtení probíhá mimo predikát,
  mapování ve spreadu nebo výraz pro klíč. Například u `($entity.attributes['tags'] ?? $entity.attributes['fallbackTags'])[0]`
  přesuňte čtení prvku ke každému operandu `??` zvlášť

**Podmínka fasety** (`facetedPartially`) může číst i údaje, které podmínka histogramu číst nesmí. Patří sem další
reference vlastníka i reference a jejich atributy u referencované či skupinové entity nebo u rodiče vlastníka.
Například `$reference.referencedEntity.references['tag'].any(($.attributes['weight'] ?? 0) > 5)` ověří,
zda některá reference `tag` referencované entity má hodnotu atributu `weight` větší než 5.

Žádný indexovací výraz nesmí číst:

- `version` ani `dropped`, protože tyto hodnoty spravuje sama evitaDB
- ceny nebo vlastnosti, které neexistují (například `$entity.parent` nebo `$reference.group`)
- údaje, jejichž název není v hranatých závorkách zapsaný přímo jako řetězcový literál. Nepřípustné jsou například
  `$entity.attributes['a' + 'b']` nebo `$entity.attributes[('status')]`
- atribut, asociovaná data nebo referenci pojmenovanou na výsledku `??` nebo `*?`, a to ani řetězcovým literálem.
  Například v zápisu `($entity.attributes ?? null)['status']` přesuňte název přímo ke kontejneru jako
  `$entity.attributes['status']`
- výsledek `random()` ani jiné proměnné než `$entity`, `$reference` a `$` uvnitř predikátu nebo mapování ve spreadu
- referencovanou nebo skupinovou entitu reference, ke které jste se dostali přes `$entity.references[...]` nebo
  reference jiné entity. Při indexování je její hodnota vždy `null`
- jazyková nastavení entity podle jejich pozice. Jejich pořadí není stabilní, proto evitaDB odmítne
  `$entity.locales[0]`, přístup přes `.entries[0]` u lokalizované hodnoty i porovnání seznamu jazykových nastavení
  s jinou hodnotou než `null`. Použijte `size()`, `any(...)`, `all(...)` nebo `none(...)`

evitaDB tato pravidla kontroluje při definici schématu. Pokud je změna poruší, databáze ji odmítne a v chybové
zprávě uvede výraz, údaje, které výraz nesmí číst, a důvod. Kontrolu zopakuje při načítání katalogu. Pokud
uložené schéma obsahuje nepovolený výraz, katalog nelze načíst.

Některé kontroly potřebují schéma jiného typu entity nebo zkompilovaný výraz, proto probíhají při kompilaci výrazu
na konci změny schématu. Ověřují, zda má typ referencované entity atribut, který výraz pro hodnotu histogramu čte,
zda číselná výchozí hodnota odpovídá typu atributu a zda lze přeložit podmínku, která čte referencovanou či
skupinovou entitu nebo rodiče. Protože kompilace běží na konci každé změny schématu, atribut čtený výrazem pro
hodnotu histogramu musíte definovat nejpozději ve stejné změně jako histogram. Pokud kontrola změnu odmítne ve
[fázi hromadného indexování](../deep-dive/bulk-vs-incremental-indexing.md#selhání-která-vyžadují-obnovu-katalogu), nelze
ji vrátit zpět. evitaDB katalog deaktivuje. Při opětovné aktivaci načte jeho poslední zveřejněný stav.

<Note type="info">

Výraz může od vlastníka reference přejít **nejvýše o jednu entitu dál**. U referencované entity, skupinové entity
nebo rodiče můžete číst atributy a v podmínce fasety i reference této entity a jejich atributy. Přes tyto
reference už nelze přejít ke třetí entitě. Díky tomu zůstává graf závislostí předvídatelný a evitaDB může změny
účinně sledovat a podle potřeby výrazy znovu vyhodnocovat.

</Note>

<Note type="info">

<NoteTitle toggles="true">

###### Automatické přeindexování při změně dat
</NoteTitle>

Při definici schématu evitaDB zjistí, na kterých datech každý výraz závisí. Kdykoli se příslušný atribut či
reference změní, evitaDB automaticky přepočítá výraz pro všechny dotčené instance reference a podle výsledku
aktualizuje index faset nebo histogramů. Platí to i pro změny na jiné entitě, například referencované nebo
skupinové. Aktualizace probíhá při zápisu, takže indexy odpovídají aktuálním datům bez ručního přeindexování.

</Note>

<Note type="info">

<NoteTitle toggles="true">

###### Nepřeložitelné výrazy
</NoteTitle>

Podmínka, která čte referencovanou či skupinovou entitu nebo rodiče, musí navíc jít při definici schématu přeložit
na omezení `FilterBy` v evitaDB. Přes toto omezení evitaDB při změně dané entity dohledá vlastníky, u kterých
má podmínku znovu vyhodnotit. Taková podmínka porovnává hodnoty na datových cestách s literály a porovnání spojuje
logickými operátory. Volání funkcí, aritmetiku a čtení jiných údajů této entity než jejích atributů evitaDB
nepřeloží a odmítne. Výjimkou je `$entity.parentEntity != null`. Podmínka, která čte jen vlastníka a samotnou
referenci, se nepřekládá, takže může používat i aritmetiku a matematické funkce.

</Note>

<Note type="warning">

###### Reflektované reference a podmíněné indexování

[Reflektované reference](#směr-reference) **nemohou** dědit podmíněné výrazy pro indexování z původní reference.
Výrazy `facetedPartially` a `bucketedPartially` i výrazy pro hodnotu histogramu mohou obsahovat cesty závislé
na směru reference, zejména `$reference.referencedEntity`. Ty z každé strany vedou k jinému typu entity.
Převzatý výraz by proto mohl na reflektované straně hledat atributy u nesprávného typu entity.

Pokud původní reference definuje `facetedPartially`, musíte u reflektované reference nastavit fasety výslovně.
Použijte `facetedInScope` s vlastním výrazem `facetedPartially` napsaným pro opačný směr nebo použijte samotné
`faceted` bez podmínky. Pokud při nastaveném `facetedPartially` na původní referenci zavoláte
`withFacetedInherited()`, evitaDB vyvolá `InvalidSchemaMutationException`. Stejnou výjimku vyvolá, když
`facetedPartially` přidáte k původní referenci, od které už reflektovaná reference nastavení faset dědí.

Reflektované reference nedědí definice histogramů (`bucketedInScope`, `bucketedPartiallyInScope` ani výrazy
pro hodnotu a `assignedWhen` jednotlivých histogramů). Pokud potřebujete indexovat histogramy pro reflektovanou
referenci, definujte jí vlastní nastavení.

</Note>

#### Kardinalita referencí

Schéma každé reference určuje její kardinalitu, tedy očekávaný počet vztahů tohoto typu. Z pohledu entity
definujeme v evitaDB pouze jednosměrné vztahy podle [konvencí modelování entit a vztahů](https://www.gleek.io/blog/crows-foot-notation.html).
Kardinalita určuje, zda webové API vrací jednu referenci nebo pole, a pomáhá udržet data v souladu se schématem.
Po každém zápisu, který vytvoří entitu nebo změní její reference, musí povinné reference existovat. Pokud by
přidáním reference počet překročil příslušný limit, evitaDB zápis odmítne.

Kardinality `ZERO_OR_MORE_WITH_DUPLICATES` a `ONE_OR_MORE_WITH_DUPLICATES` povolují *duplicitní* reference,
tedy více referencí z jedné entity na stejnou cílovou entitu. Vyberte nejméně jeden atribut, podle kterého se
dají jednotlivé reference rozlišit, a nastavte mu příznak `representative`. Při dotazování a úpravách entit
evitaDB podle reprezentativních atributů určí konkrétní referenci. Pokud žádný atribut takto nenastavíte a pokusíte
se vytvořit duplicitní reference, evitaDB vyvolá výjimku. Dvě reference na stejnou cílovou entitu se musejí lišit
hodnotou alespoň jednoho reprezentativního atributu.

Představte si typ entity `Product` s referencí `medias` na typ entity `Media`. K jednomu produktu chcete připojit
více položek a rozlišit je podle role, například „náhled“, „galerie“ nebo „video“. Pokud u atributu reference
`role` nastavíte `representative`, můžete vytvořit více referencí na stejnou entitu `Media` s různými hodnotami `role`.

<Note type="info">

<NoteTitle toggles="false">

##### Reprezentativní atributy by měly mít nízkou kardinalitu
</NoteTitle>

Reprezentativní atributy mají mít malou, uzavřenou množinu hodnot. Obvykle odpovídá výčtovému typu ve vaší
aplikaci, například roli média nebo typu vztahu mezi dvěma produkty. Různé kombinace hodnot reprezentativních
atributů si evitaDB uchovává ve sdíleném slovníku. Pokud se hodnoty v mnoha referencích opakují, slovník zůstává
malý a jeho údržba je levná. Volte proto opakující se hodnoty. U hodnot jedinečných pro každou referenci, například
identifikátorů, časových razítek nebo volného textu, by slovník rostl s každou referencí a nové hodnoty by
prodražovaly zápisy.

</Note>

[Reflektovaná reference](#směr-reference) povoluje duplicity právě tehdy, když je povoluje původní reference.
Ve výchozím nastavení dědí její kardinalitu. Při zápisu evitaDB kontroluje horní limit na reflektované straně,
jen pokud je tam výslovně nastavený. GraphQL i REST podle kardinality reflektované reference, včetně zděděné,
rozhodují, zda vrátí jeden objekt, nebo seznam. Pokud zděděná kardinalita připouští nejvýše jednu referenci,
ale na entitu může odkazovat více zdrojových entit, nastavte u reflektované reference kardinalitu umožňující
více hodnot. Obě kardinality se musejí shodovat v tom, zda povolují duplicity. Pokud je povolují, musí reflektovaná
reference zdědit všechny reprezentativní atributy původní reference. Pokud se nastavení rozcházejí už při definici
nebo po pozdější změně kterékoli kardinality, evitaDB při uzavření relace, která schéma změnila, odmítne schéma
s výjimkou `InvalidSchemaMutationException`.

## Rozsahy

Rozsahy jsou oddělené oblasti paměti pro ukládání indexů entit. Oddělují živá a archivovaná data a umožňují
tzv. měkké mazání. Aplikace může entitu buď trvale smazat, nebo ji archivovat, čímž ji přesune do archivního
rozsahu. Důvody pro zavedení této funkce popisuje [článek o měkkém mazání](https://evitadb.io/blog/15-soft-delete).

Ve výchozím nastavení mají archivované entity pouze index primárního klíče. Obvykle se totiž vyhledávají jen
podle něj. Vynecháním ostatních indexů evitaDB šetří paměť a procesorový čas. Pokud se chcete dotazovat i na
archivované entity, můžete ve schématu entity sami určit, které indexy má archivní rozsah udržovat. S rostoucím
počtem archivovaných entit budou další indexy zabírat víc paměti a vyžadovat víc procesorového času.

### Změny v chování referencí

Při přesunu entity do jiného rozsahu evitaDB zachová původní reference. Reflektované reference odstraní,
pokud platí alespoň jedna z těchto podmínek:

- schéma reflektované reference není v cílovém rozsahu označené jako *indexed*
- schéma původní reference není v cílovém rozsahu označené jako *indexed*

Reflektované reference udržuje databázový stroj a potřebuje k tomu příslušné indexy v cílovém rozsahu. V archivním
rozsahu je standardně jen index primárního klíče. Další indexy můžete výslovně nastavit ve schématu entity.

Při archivaci entity proto evitaDB reflektované reference obvykle odstraní. Může je znovu vytvořit, pokud se
entita vrátí do živého rozsahu, ve kterém jsou příslušné indexy k dispozici.

## Co dál?

Přečtěte si, [jak definovat schéma](api/schema-api.md) pomocí API evitaDB nebo jak data
[zapisovat](api/write-data.md) a [dotazovat se na ně](api/query-data.md).