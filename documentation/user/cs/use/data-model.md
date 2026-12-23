---
title: Datový model
perex: Tento článek popisuje strukturu databázové entity (alternativa k záznamu v relační databázi nebo dokumentu v některých NoSQL databázích). Porozumění struktuře entity je klíčové pro práci s evitaDB.
date: '11.5.2026'
author: Ing. Jan Novotný
proofreading: done
preferredLang: java
translated: 'true'
commit: '08a75dc602fea3048f59766975168673446d65c0'
---
<UsedTerms>
    <h4>Použité pojmy v tomto dokumentu</h4>
	<dl>
		<dt>facet</dt>
		<dd>Facet je vlastnost entity, která slouží uživateli k rychlému filtrování entit. Zobrazuje se jako
        zaškrtávací políčko ve filtračním panelu nebo jako posuvník v případě velkého množství různých číselných hodnot. Facety pomáhají
        zákazníkovi zúžit aktuální seznam kategorií, seznam výrobců nebo výsledky fulltextového vyhledávání. Bylo by
        obtížné pro zákazníka procházet desítky stránek výsledků a pravděpodobně by byl nucen hledat nějakou
        podkategorii nebo najít lepší vyhledávací frázi. Je to pro uživatele frustrující a facety mohou tento proces
        usnadnit. Několika kliknutími může uživatel zúžit výsledky na relevantní facety. Klíčovým aspektem je zde
        poskytnout dostatek informací a navést uživatele k nejrelevantnějším kombinacím facet. Je velmi užitečné
        ignorovat facety, jakmile by jejich výběr vedl k nulovému výsledku, nebo dokonce uživatele informovat, že
        výběrem určité facety dojde ke zúžení výsledků na velmi málo záznamů a jeho svoboda volby bude
        výrazně omezena.</dd>
		<dt>facet group</dt>
		<dd>Skupina facet slouží ke sdružení facet stejného typu. Skupina facet řídí mechanismus filtrování facet.
        To znamená, že skupiny facet umožňují definovat, zda budou facety ve skupině při filtrování kombinovány pomocí
        booleovských vztahů OR, AND. Umožňuje také definovat, jak bude tato skupina facet kombinována s
        ostatními skupinami facet ve stejném dotazu (tj. AND, OR, NOT). Tento typ booleovské logiky ovlivňuje výpočet
        statistik facet a je klíčovou součástí vyhodnocení facet.</dd>
	</dl>
</UsedTerms>

Datový model evitaDB se skládá ze tří vrstev:

1. [katalog](#katalog)
2. [kolekce entit](#kolekce)
3. [entita](#entita) (data)

Každý katalog zabírá jednu složku uvnitř složky `data` v evitaDB. Každá kolekce v tomto katalogu je obvykle
reprezentována jedním souborem (key/value store) v této složce. Entity jsou uloženy v binárním formátu v souboru kolekce. Více [detailů o formátu úložiště](../deep-dive/storage-model.md) najdete v samostatné kapitole.

## Katalog

Katalog je nejvyšší izolační vrstva. V jiných databázových termínech je ekvivalentem *databáze*. Katalog
obsahuje sadu kolekcí entit, které uchovávají data pro jednoho nájemce. evitaDB nepodporuje dotazy, které by
zasahovaly do více katalogů. Katalogy jsou na disku i v paměti zcela izolované.

Katalog je popsán svým [schématem](schema.md#katalog). Změny ve struktuře katalogu lze provádět pouze pomocí
mutací schématu katalogu.

## Kolekce

Kolekce je úložná jednotka pro data týkající se stejného [typu entity](#typ-entity). V termínech jiných NoSQL databází, jako je MongoDB, je ekvivalentem *kolekce*. Ve světě relačních databází je nejbližším pojmem *tabulka*,
ale kolekce v evitaDB spravuje mnohem více dat, než by mohla jedna relační tabulka. Správná projekce
ve světě relačních databází by byla „sada logicky propojených tabulek“.

Kolekce v evitaDB nejsou izolované a entity v nich mohou být propojeny s entitami v různých kolekcích.
V současné době jsou vztahy pouze jednosměrné.

<Note type="info">

<NoteTitle toggles="true">

##### Musím definovat schéma před vložením dat?
</NoteTitle>

Ačkoliv evitaDB vyžaduje schéma pro každý typ entity, podporuje automatickou evoluci, pokud ji povolíte. Pokud
nespecifikujete jinak, evitaDB se učí o atributech entity, jejich datových typech a všech potřebných vztazích při
přidávání nových dat. Jakmile jsou atributy, asociovaná data nebo jiné obrysy entity známy, jsou v evitaDB vynuceny. Tento
mechanismus je do určité míry podobný přístupu bez schématu, ale vede k mnohem konzistentnějšímu datovému úložišti.

</Note>

Kolekce je popsána svým [schématem](schema.md#entita). Změny v definici typu entity lze provádět pouze
pomocí mutací schématu entity.

## Entita

Minimální definice entity se skládá z:

- [Typ entity](#typ-entity)
- [Primární klíč](#primární-klíč)

Ostatní data entity jsou čistě volitelná a nemusí být vůbec použita. Primární klíč může být nastaven na `NULL` a
databáze jej vygeneruje automaticky.
<LS to="j,c">
Tuto minimální strukturu entity pokrývá rozhraní
<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/EntityReferenceContract.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Models/Data/IEntityReference.cs</SourceClass></LS>.

Plná entita s daty, referencemi, atributy a asociovanými daty je reprezentována rozhraním
<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/EntityContract.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Models/Data/IEntity.cs</SourceClass></LS>.
</LS>

### Typ entity

Typ entity musí být <LS to="e,j,r,g">[String type](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/String.html)</LS>
<LS to="c">[string type](https://learn.microsoft.com/en-us/dotnet/api/system.string)</LS>.

Typ entity je hlavní obchodní klíč (ekvivalent *názvu tabulky* v relační databázi) – všechna data entit stejného typu
jsou uložena v samostatném indexu. V rámci typu entity je entita jednoznačně reprezentována
[primárním klíčem](#primární-klíč).

### Primární klíč

Primární klíč musí být <LS to="e,j,r,g">[int](https://docs.oracle.com/javase/tutorial/java/nutsandbolts/datatypes.html)</LS>
<LS to="c">[int](https://learn.microsoft.com/en-us/dotnet/api/system.int32)</LS> kladné
číslo (max. 2<sup>63</sup>-1). Může být použit pro rychlé vyhledávání entity (entit). Primární klíč musí být jedinečný
v rámci stejného [typu entity](#typ-entity).

Může být ponechán jako `NULL`, pokud má být generován databází automaticky. Primární klíč umožňuje evitaDB rozhodnout,
zda má být entita vložena jako nová, nebo má být aktualizována existující entita.

<Note type="question">

<NoteTitle toggles="true">

##### Proč byl pro primární klíč zvolen omezený typ `int`?

</NoteTitle>

Všechny primární klíče jsou ukládány ve struktuře zvané "[RoaringBitmap](https://github.com/RoaringBitmap/RoaringBitmap)".
Ta byla původně napsána v [C](https://github.com/RoaringBitmap/CRoaring) [Danielem Lemirem](https://lemire.me/blog/),
a tým vedený [Richardem Statinem](https://richardstartin.github.io/) ji portoval do Javy. Tato knihovna je
používána v mnoha existujících databázích pro podobné účely (Lucene, Druid, Spark, Pinot a mnoho dalších).

Tuto knihovnu jsme zvolili ze dvou hlavních důvodů:

1. umožňuje ukládat pole int v kompaktnějším formátu než jednoduché pole primitivních integerů,
2. a obsahuje algoritmy pro rychlé booleovské operace nad těmito množinami integerů

Tato datová struktura funguje nejlépe pro celá čísla, která jsou blízko u sebe. To dobře odpovídá databázovým sekvencím,
které generují čísla inkrementovaná po jedné. Existuje varianta stejné datové struktury, která pracuje s typem `long`,
ale má dvě nevýhody:

1. používá dvakrát více paměti
2. je mnohem pomalejší pro booleovské operace

Protože evitaDB je in-memory databáze, očekáváme, že počet entit nepřesáhne dvě miliardy.

</Note>

<Note type="info">

<NoteTitle toggles="false">

##### Seznam všech mutací nejvyšší úrovně entity
</NoteTitle>

- **<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/mutation/EntityUpsertMutation.java</SourceClass>**
- **<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/mutation/EntityRemoveMutation.java</SourceClass>**

</Note>

### Hierarchické umístění

Entity mohou být organizovány hierarchicky. To znamená, že entita může odkazovat na jednoho rodiče a může být
odkazována více podřízenými entitami. Hierarchie vždy sestává z entit stejného typu.

Každá entita může být součástí nejvýše jedné hierarchie (stromu).

<LS to="j">

<Note type="info">

Hierarchické umístění je reprezentováno polem `parent` v:
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/EntityContract.java</SourceClass>.

Definice hierarchie je součástí hlavního schématu entity:
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/EntitySchemaContract.java</SourceClass>

</Note>

</LS>
<LS to="c">

<Note type="info">

Hierarchické umístění je reprezentováno vlastností `Parent` v:
<SourceClass>EvitaDB.Client/Models/Data/IEntity.cs</SourceClass>.

Definice hierarchie je součástí hlavního schématu entity:
<SourceClass>EvitaDB.Client/Models/Schemas/IEntitySchema.cs</SourceClass>

</Note>

</LS>
<LS to="g">

<Note type="info">

Hierarchické umístění je reprezentováno poli `parentPrimaryKey` a `parents` v objektu entity.
Definice hierarchie je součástí hlavního schématu entity.

</Note>

</LS>
<LS to="r">

<Note type="info">
Hierarchické umístění je reprezentováno poli `parent` a `parentEntity` v objektu entity.
Definice hierarchie je součástí hlavního schématu entity.
</Note>

</LS>

<Note type="info">

<NoteTitle toggles="false">

##### Seznam všech mutací souvisejících s hierarchickým umístěním
</NoteTitle>

- **<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/mutation/parent/SetParentMutation.java</SourceClass>**
- **<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/mutation/parent/RemoveParentMutation.java</SourceClass>**

</Note>

<Note type="question">

<NoteTitle toggles="true">

##### Proč podporujeme hierarchické entity jako prvotřídní občany?
</NoteTitle>

Většina e-commerce systémů organizuje své produkty v hierarchickém systému kategorií. Kategorie jsou zdrojem
pro katalogová menu a když uživatel prohlíží obsah kategorie, obvykle vidí produkty v celém podstromu kategorie. Proto jsou hierarchie přímo podporovány v evitaDB.
</Note>

Více detailů o hierarchickém umístění je popsáno v [kapitole o definici schématu](schema.md#umístění-v-hierarchii).

### Atributy (unikátní, filtrovatelné, řaditelné, lokalizované)

Atributy entity umožňují definovat sadu dat, která se získávají hromadně spolu s tělem entity.
Každé schéma atributu může být označeno jako filtrovatelné, aby bylo možné podle něj filtrovat, nebo řaditelné, aby bylo možné podle něj řadit.

<Note type="warning">
Atributy jsou automaticky filtrovatelné / řaditelné, když jsou automaticky přidány mechanismem automatické evoluce schématu, aby byl přístup „je mi to jedno“ ke schématu snadný a „prostě fungoval“. Nicméně filtrovatelné nebo řaditelné atributy vyžadují indexy, které jsou v evitaDB drženy celé v paměti, a tento přístup vede k plýtvání zdroji. Proto doporučujeme použít přístup „schema-first“ a označit jako filtrovatelné / řaditelné pouze ty atributy, které jsou opravdu používány pro filtrování / řazení.
</Note>

Atributy se také doporučuje používat pro často používaná data, která doprovázejí entitu (například „název“,
„perex“, „hlavní motiv“), i když je nutně nepotřebujete pro filtrování/řazení. evitaDB ukládá a
načítá všechny atributy v jednom bloku, takže uchovávání těchto často používaných dat v atributech snižuje celkové I/O.

<LS to="j,c">

<Note type="info">

Poskytovatel atributů ([entita](#typ-entity) nebo [reference](#reference)) je reprezentován rozhraním:
<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/AttributesContract.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Models/Data/IAttributes.cs</SourceClass></LS>

Schéma atributu je popsáno v:
<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/AttributeSchemaContract.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/IAttributeSchema.cs</SourceClass></LS>

</Note>

</LS>

Více detailů o atributech je popsáno v [kapitole o definici schématu](schema.md#atributy).

#### Lokalizované atributy

Atribut může obsahovat lokalizované hodnoty. To znamená, že pro filtrování/řazení a vracení spolu s entitou by měly být použity různé hodnoty, pokud je v [dotazu](../query/filtering/locale.md) použita konkrétní lokalizace. Lokalizované atributy jsou standardní součástí většiny e-commerce systémů a právě proto pro ně evitaDB poskytuje speciální zacházení.

#### Datové typy v atributech

Atributy umožňují použití [různých datových typů](data-types.md) a jejich polí. Databáze podporuje všechny základní typy,
typy pro datum a čas a <LS to="e,j,r,g"><SourceClass>evita_common/src/main/java/io/evitadb/dataType/Range.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/DataTypes/Range.cs</SourceClass></LS> typy. Hodnoty rozsahu jsou povoleny pomocí speciálního typu [dotazu](../query/basics.md) filtračního omezení –
[`inRange`](../query/filtering/range.md). Toto filtrační omezení umožňuje filtrovat entity, které jsou uvnitř hranic rozsahu.

<Note type="info">

<NoteTitle toggles="false">

##### Seznam všech mutací souvisejících s atributy
</NoteTitle>

- **<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/mutation/attribute/UpsertAttributeMutation.java</SourceClass>**
- **<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/mutation/attribute/RemoveAttributeMutation.java</SourceClass>**
- **<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/mutation/attribute/ApplyDeltaAttributeMutation.java</SourceClass>**

</Note>

<Note type="question">

<NoteTitle toggles="true">

##### Mohu uložit více hodnot do jednoho atributu?
</NoteTitle>

Jakýkoli z podporovaných datových typů může být zabalen do pole – tedy atribut může reprezentovat více hodnot najednou. Takový atribut nelze použít pro řazení, ale lze jej použít pro filtrování, kde splní filtrační podmínku, pokud **některá** z hodnot v poli odpovídá predikátu podmínky. To je obzvlášť užitečné pro rozsahy, kde můžete jednoduše definovat více období platnosti, například, a omezení [`inRange`](../query/filtering/range.md)
bude odpovídat všem entitám, které mají alespoň jedno období zahrnující vstupní datum a čas (to je další běžný případ použití v e-commerce systémech).

</Note>

### Složené atributy pro řazení

Složené atributy pro řazení se do entity nevkládají, ale jsou automaticky vytvářeny databází při
vložení entity a udržují index pro definované hodnoty atributů entity / reference. Složené atributy
lze použít pouze pro řazení entit stejným způsobem jako atribut.

### Asociovaná data

Asociovaná data nesou další datové položky, které nikdy nejsou použity pro filtrování / řazení, ale mohou být potřeba načíst spolu s entitou za účelem zobrazení dat cílovému spotřebiteli (tj. uživateli / API / botovi). Asociovaná data umožňují
ukládat všechny základní [datové typy](data-types.md#jednoduché-datové-typy) a také [komplexní](data-types.md#komplexní-datové-typy),
dokumentové typy.

[Dotaz](../query/basics.md) musí obsahovat konkrétní
[požadavek](../query/requirements/fetching.md#obsah-asociovaných-dat) na načtení asociovaných dat spolu s entitou.
Asociovaná data jsou ukládána a načítána samostatně podle svého názvu a *lokalizace* (pokud jsou asociovaná data
[lokalizovaná](#lokalizovaná-asociovaná-data)).

<LS to="j,c">
<Note type="info">
Poskytovatel AssociatedData ([entita](#typ-entity)) je reprezentován rozhraním:
<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/AssociatedDataContract.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Models/Data/IAssociatedData.cs</SourceClass></LS>

Schéma asociovaných dat je popsáno v:
<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/AssociatedDataSchemaContract.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/IAssociatedDataSchema.cs</SourceClass></LS>.

</Note>

</LS>

Více detailů o asociovaných datech je popsáno v [kapitole o definici schématu](schema.md#asociovaná-data).

#### Lokalizovaná asociovaná data

Hodnota asociovaných dat může obsahovat lokalizované hodnoty. To znamená, že různé hodnoty by měly být vráceny spolu s entitou, pokud je v [dotazu](../query/basics.md) použita určitá lokalizace. Lokalizovaná data jsou standardní součástí většiny e-commerce systémů a právě proto pro ně evitaDB poskytuje speciální zacházení.

<Note type="info">

<NoteTitle toggles="false">

##### Seznam všech mutací souvisejících s asociovanými daty
</NoteTitle>

- **<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/mutation/associatedData/UpsertAssociatedDataMutation.java</SourceClass>**
- **<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/mutation/associatedData/RemoveAssociatedDataMutation.java</SourceClass>**

</Note>

### Reference

Reference, jak název napovídá, odkazují na jiné entity (stejného nebo jiného typu entity). Reference umožňují filtrování entit podle atributů definovaných na vztahu reference nebo podle atributů referencovaných entit. Reference umožňují výpočet [statistik](../query/requirements/reference.md), pokud je pro tento typ referencované entity povolen index facet. Reference je primárně reprezentována podepsaným 32bitovým <LS to="e,j,r,g">[int](https://docs.oracle.com/javase/tutorial/java/nutsandbolts/datatypes.html)</LS><LS to="c">[int](https://learn.microsoft.com/en-us/dotnet/api/system.int32)</LS> cílovým primárním klíčem a <LS to="e,j,r,g">[String](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/String.html)</LS><LS to="c">[string](https://learn.microsoft.com/en-us/dotnet/api/system.string)</LS> typem entity a může reprezentovat <Term>facet</Term>, který je součástí jedné nebo více <Term name="facet group">skupin facet</Term>, také identifikovaných pomocí <LS to="e,j,r,g">[int](https://docs.oracle.com/javase/tutorial/java/nutsandbolts/datatypes.html)</LS><LS to="c">[int](https://learn.microsoft.com/en-us/dotnet/api/system.int32)</LS>. Identifikátor reference v entitě je jedinečný a patří do jedné skupiny id. U více entit může reference na stejnou referencovanou entitu být součástí různých skupin.

Referencovaný typ entity může odkazovat na jinou entitu spravovanou evitaDB, nebo může odkazovat na jakoukoli externí entitu, která má jedinečný <LS to="e,j,r,g">[int](https://docs.oracle.com/javase/tutorial/java/nutsandbolts/datatypes.html)</LS>
<LS to="c">[int](https://learn.microsoft.com/en-us/dotnet/api/system.int32)</LS> klíč jako svůj identifikátor. Očekáváme, že evitaDB bude spravovat data pouze částečně a že bude koexistovat s dalšími systémy za běhu – například systémy pro správu obsahu, skladovými systémy, ERP a podobně.

Referencovaný primární klíč musí být nenulový, protože `0` je rezervováno pro označení „žádná entita“.

Reference jsou jednosměrné, což znamená, že pokud reference směřuje z entity A na entitu B, neznamená to, že entita B automaticky odkazuje zpět na entitu A. Je možné nastavit obousměrnou referenci vytvořením tzv. „reflektované reference“ na druhém typu entity a identifikovat původní referenci, která má být reflektována.

Reference mohou nést další data typu klíč-hodnota vztahující se k tomuto vztahu entity (např. počet položek na vztahu ke skladu). Data na referencích podléhají stejným pravidlům jako [atributy entity](#atributy-unikátní-filtrovatelné-řaditelné-lokalizované).

<LS to="j,c">

<Note type="info">

Reference je reprezentována rozhraním:
<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/ReferenceContract.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Models/Data/IReference.cs</SourceClass></LS>.

Schéma reference je popsáno v:
<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/ReferenceSchemaContract.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/IReferenceSchema.cs</SourceClass></LS>.

Reflektovaná reference je reprezentována stejným rozhraním jako jakákoli jiná reference; její schéma je popsáno v:
<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/ReflectedReferenceSchemaContract.java</SourceClass></LS>
<LS to="c">(zatím není podporováno v C# driveru – viz [issue 8](https://github.com/FgForrest/evitaDB-C-Sharp-client/issues/8))</LS>.

</Note>

</LS>

Více detailů o referencích je popsáno v [kapitole o definici schématu](schema.md#reference).

<Note type="info">

<NoteTitle toggles="false">

##### Seznam všech mutací souvisejících s referencemi
</NoteTitle>

- **<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/mutation/reference/InsertReferenceMutation.java</SourceClass>**
- **<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/mutation/reference/RemoveReferenceMutation.java</SourceClass>**
- **<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/mutation/reference/SetReferenceGroupMutation.java</SourceClass>**
- **<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/mutation/reference/RemoveReferenceGroupMutation.java</SourceClass>**
- **<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/mutation/reference/ReferenceAttributeMutation.java</SourceClass> která musí mít přesně jednu z [mutací atributu](#seznam-všech-mutací-souvisejících-s-atributy) vnořenou**

</Note>

### Ceny

Ceny jsou specifické pro velmi málo typů entit (obvykle produkty, způsoby dopravy atd.), ale protože správný výpočet ceny
je velmi komplexní a důležitou součástí e-commerce systémů a výrazně ovlivňuje výkon filtrování a řazení entit, zaslouží si v modelu entity prvotřídní podporu. V B2B systémech je běžné, že jeden produkt má desítky cen přiřazených různým zákazníkům.

Cena má následující strukturu:

<dl>
    <dt>
        <LS to="e,j,r,g">[int](https://docs.oracle.com/javase/tutorial/java/nutsandbolts/datatypes.html) `priceId`</LS>
        <LS to="c">[int](https://learn.microsoft.com/en-us/dotnet/api/system.int32) `PriceId`</LS>
    </dt>
    <dd>
	    Obsahuje identifikaci ceny v externích systémech. Toto ID se očekává pro
        synchronizaci ceny ve vztahu k primárnímu zdroji cen. Cena se stejným ID musí
        být v rámci jedné entity jedinečná. Ceny se stejným ID ve více entitách by měly představovat stejnou
        cenu z hlediska ostatních hodnot – jako je platnost, měna, ceník, samotná cena a všechny ostatní
        vlastnosti. Tyto hodnoty se mohou po omezenou dobu lišit (například ceny Entity A a Entity B
        mohou být stejné, ale Entity A je aktualizována v jiném sezení/transakci a v jiném čase než
        Entity B).
    </dd>
    <dt>
        <LS to="e,j,r,g">priceList</LS>
        <LS to="c">[string](https://learn.microsoft.com/en-us/dotnet/api/system.string) `Ceník`</LS>
    </dt>
    <dd>
        Obsahuje identifikaci ceníku v externím systému. Každá cena musí odkazovat na ceník.
        Identifikace ceníku může odkazovat na jinou entitu Evita nebo obsahovat jakoukoli externí identifikaci ceníku
        (např. ID nebo jedinečný název ceníku v externím systému).
		Očekává se, že jedna entita bude mít jednu cenu pro ceník, pokud není zadána `validity`. Jinými
        slovy, nemá smysl mít více současně platných cen pro stejnou entitu, které vycházejí ze
        stejného ceníku.
    </dd>
    <dt>
        <LS to="e,j,r,g">měna</LS>
        <LS to="c">Měna</LS>
    </dt>
    <dd>
        Identifikace měny. Třípísmenná forma dle [ISO 4217](https://en.wikipedia.org/wiki/ISO_4217).
    </dd>
    <dt>
        <LS to="e,j,r,g">[int](https://docs.oracle.com/javase/tutorial/java/nutsandbolts/datatypes.html) `innerRecordId`</LS>
        <LS to="c">[int](https://learn.microsoft.com/en-us/dotnet/api/system.int32) `InnerRecordId`</LS>
    </dt>
    <dd>
        Některé speciální produkty (například hlavní produkty nebo produktové sady) mohou obsahovat ceny všech „podřízených“ produktů, aby agregující produkt mohl zobrazit jejich ceny v určitých pohledech produktu. V tomto případě je nutné rozlišit projektované ceny podřízených produktů v produktu, který je reprezentuje.
    </dd>
    <dt>
        <LS to="e,j,r,g">BigDecimal `priceWithoutTax`</LS>
        <LS to="c">Cena bez daně</LS>
    </dt>
    <dd>
        Cena bez daně.
    </dd>
    <dt>
        <LS to="e,j,r,g">BigDecimal `priceWithTax`</LS>
        <LS to="c">decimal `PriceWithTax`</LS>
    </dt>
    <dd>
        Cena s daní.
    </dd>
    <dt>
        <LS to="e,j,r,g">BigDecimal `taxRate`</LS>
        <LS to="c">[decimal](https://learn.microsoft.com/en-us/dotnet/api/system.decimal) `TaxRate`</LS>
    </dt>
    <dd>
        Procento daně (tj. pro 19 % to bude 19.00)
    </dd>
    <dt>
        [DateTimeRange](data-types.md#datetimerange) <LS to="e,j,r,g">`validity`</LS>
        <LS to="c">`Validity`</LS>
    </dt>
    <dd>
        Datum a časový interval, pro který je cena platná (včetně).
    </dd>
    <dt>
        <LS to="e,j,r,g">indexováno</LS>
        <LS to="c">Indexováno</LS>
    </dt>
    <dd>
        Určuje, zda je cena předmětem logiky filtrování/řazení, neindexované ceny budou načteny spolu s
        entitou, ale nebudou zohledněny při vyhodnocování dotazu. Tyto ceny lze použít pro „informativní“
        ceny, například referenční cenu (přeškrtnutá cena často uváděná na e-shopech jako
        „běžná cena“), ale nejsou použity jako „prodejní cena“.
    </dd>
</dl>

<LS to="j,c">

<Note type="info">

Poskytovatel cen je reprezentován rozhraním:
<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/PricesContract.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Models/Data/IPrices.cs</SourceClass></LS>

Jednotlivá cena je reprezentována rozhraním:
<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/PriceContract.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Models/Data/IPrice.cs</SourceClass></LS>

Schéma ceny je součástí hlavního schématu entity:
<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/EntitySchemaContract.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/IEntitySchema.cs</SourceClass></LS>

</Note>

</LS>

<Note type="info">

<NoteTitle toggles="false">

##### Seznam všech mutací souvisejících s cenami
</NoteTitle>

- **<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/mutation/price/UpsertPriceMutation.java</SourceClass>**
- **<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/mutation/price/RemovePriceMutation.java</SourceClass>**
- **<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/mutation/price/SetPriceInnerRecordHandlingMutation.java</SourceClass>**

</Note>

<Note type="question">

<NoteTitle toggles="true">

##### Chcete vědět více o tom, jak se počítá prodejní cena?
</NoteTitle>

Algoritmus je poměrně složitý a pro jeho pochopení je potřeba mnoho příkladů. Proto existuje
[samostatná kapitola na toto téma](../deep-dive/price-for-sale-calculation.md).

</Note>

Více detailů o cenách je popsáno v [kapitole o definici schématu](schema.md#ceny).

### Scope

Scope jsou oddělené oblasti paměti, kde jsou uloženy indexy entit. Scope se používají k oddělení živých dat od archivovaných
dat. Scope se používají k řešení tzv. „soft delete“ – aplikace si může vybrat mezi tvrdým smazáním a
archivací entity, což jednoduše přesune entitu do scope archivu. Detaily procesu archivace jsou
popsány v [kapitole Archivace](schema.md#scopy) a důvody této funkce jsou vysvětleny v
[samostatném blogovém příspěvku](https://evitadb.io/blog/15-soft-delete).

<Note type="info">

<NoteTitle toggles="false">

##### Seznam všech mutací souvisejících se scope
</NoteTitle>

- **<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/mutation/scope/SetEntityScopeMutation.java</SourceClass>**

</Note>