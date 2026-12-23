---
title: Datový model
perex: Tento článek popisuje strukturu databázové entity (alternativy k záznamu v relační databázi nebo dokumentu v některých NoSQL databázích). Porozumění struktuře entity je klíčové pro práci s evitaDB.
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
		<dd>Faseta je vlastnost entity, podle které může uživatel rychle filtrovat. Ve filtračním panelu se zobrazuje
        jako zaškrtávací políčko nebo jako posuvník, pokud má mnoho různých číselných hodnot. Fasety zákazníkovi
        pomáhají zúžit výpis aktuální kategorie, výpis pro určitého výrobce nebo výsledky fulltextového vyhledávání.
        Procházet desítky stránek výsledků je obtížné a zákazník by nejspíš musel najít vhodnou podkategorii
        nebo změnit hledaný výraz. Fasety mu tuto práci usnadní. Několika kliknutími může zúžit výsledky podle toho,
        co ho zajímá. Potřebuje k tomu dostatek informací, aby si mohl vybrat vhodnou kombinaci faset.
        Fasety, jejichž výběr by nevrátil žádné výsledky, je vhodné vynechat. Uživatele také můžete upozornit,
        že výběr určité fasety zúží výsledky jen na několik záznamů a výrazně omezí další možnosti výběru.</dd>
		<dt>facet group</dt>
		<dd>Skupina faset sdružuje fasety stejného typu a určuje, jak se podle nich filtruje. Ve skupině lze nastavit,
        zda se fasety při filtrování spojí operátorem OR, nebo AND. Lze také nastavit, jak se celá skupina spojí
        s ostatními skupinami faset v dotazu (AND, OR, NOT). Tato pravidla jsou klíčová pro vyhodnocení faset
        a ovlivňují výpočet jejich statistik.</dd>
	</dl>
</UsedTerms>

Datový model evitaDB se skládá ze tří vrstev:

1. [katalog](#katalog)
2. [kolekce entit](#kolekce)
3. [entita](#entita) (data)

Každý katalog má vlastní složku v adresáři `data` databáze evitaDB. Každá kolekce katalogu má v této složce obvykle
jeden soubor (úložiště dvojic klíč a hodnota). V souboru kolekce se entity ukládají v binárním formátu.
Podrobnosti popisuje kapitola o [formátu úložiště](../deep-dive/storage-model.md).

## Katalog

Katalog je nejvyšší vrstva izolace a odpovídá tomu, čemu se v jiných systémech říká *databáze*. Obsahuje kolekce
entit s daty jednoho tenanta. Dotaz v evitaDB může pracovat jen s jedním katalogem. Katalogy jsou na disku
i v paměti zcela oddělené.

[Schéma](schema.md#katalog) popisuje strukturu katalogu. Změnit ji můžete jen mutacemi schématu katalogu.

## Kolekce

Kolekce je jednotka úložiště pro data stejného [typu entity](#typ-entity). Odpovídá *kolekci* v jiných NoSQL databázích,
například v MongoDB. Z relačních pojmů je jí nejbližší *tabulka*, kolekce v evitaDB však spravuje víc dat než jedna
relační tabulka. Přesnějším protějškem by byla „sada logicky propojených tabulek“.

Entity v evitaDB mohou odkazovat i na entity v jiných kolekcích.
V současné době jsou vztahy pouze jednosměrné.

<Note type="info">

<NoteTitle toggles="true">

##### Musím definovat schéma před vložením dat?
</NoteTitle>

evitaDB vyžaduje schéma pro každý typ entity a umožňuje jeho automatický vývoj, pokud ho povolíte. Pokud neurčíte
jinak, z nově vkládaných dat odvozuje atributy, jejich datové typy a všechny potřebné vztahy. Jakmile zná atributy,
asociovaná data a další části struktury entity, začne jejich definici vynucovat. Tento mechanismus připomíná
přístup bez schématu, ale výsledná data jsou mnohem konzistentnější.

</Note>

[Schéma](schema.md#entita) kolekce popisuje typ entity. Jeho definici můžete změnit jen mutacemi schématu entity.

## Entita

Základní definice entity má dvě části:

- [Typ entity](#typ-entity)
- [Primární klíč](#primární-klíč)

Ostatní data entity jsou volitelná. Pokud primární klíč ponecháte jako `NULL`, databáze ho vygeneruje automaticky.
<LS to="j,c">
Tuto minimální strukturu entity popisuje rozhraní
<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/EntityReferenceContract.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Models/Data/IEntityReference.cs</SourceClass></LS>.

Úplnou entitu s daty, referencemi, atributy a asociovanými daty popisuje rozhraní
<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/EntityContract.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Models/Data/IEntity.cs</SourceClass></LS>.
</LS>

### Typ entity

Typ entity musí být <LS to="e,j,r,g">[řetězec typu String](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/String.html)</LS>
<LS to="c">[řetězec typu string](https://learn.microsoft.com/en-us/dotnet/api/system.string)</LS>.

Typ entity je hlavní obchodní klíč a odpovídá *názvu tabulky* v relační databázi. Pro data entit stejného typu
existuje samostatný index. Entitu daného typu jednoznačně určíte
[primárním klíčem](#primární-klíč).

### Primární klíč

Primární klíč musí být <LS to="e,j,r,g">[int](https://docs.oracle.com/javase/tutorial/java/nutsandbolts/datatypes.html)</LS>
<LS to="c">[int](https://learn.microsoft.com/en-us/dotnet/api/system.int32)</LS> kladné
číslo (max. 2<sup>63</sup>-1). Slouží k rychlému vyhledávání entit. Primární klíč musí být jedinečný
v rámci stejného [typu entity](#typ-entity).

Pokud má databáze klíč vygenerovat automaticky, ponechte ho jako `NULL`. Podle primárního klíče evitaDB rozhoduje,
zda vloží novou entitu, nebo aktualizuje existující.

<Note type="question">

<NoteTitle toggles="true">

##### Proč jsme pro primární klíč zvolili omezený typ `int`?

</NoteTitle>

Všechny primární klíče ukládáme v datové struktuře [RoaringBitmap](https://github.com/RoaringBitmap/RoaringBitmap).
Její původní verzi napsal [Daniel Lemire](https://lemire.me/blog/) v jazyce [C](https://github.com/RoaringBitmap/CRoaring).
Do Javy ji přenesl tým pod vedením [Richarda Startina](https://richardstartin.github.io/). K podobným účelům ji
používají i další databázové systémy, například Lucene, Druid, Spark nebo Pinot.

Tuto knihovnu jsme zvolili ze dvou hlavních důvodů:

1. umožňuje ukládat hodnoty typu int úsporněji než obyčejné pole celých čísel,
2. obsahuje algoritmy pro rychlé logické operace nad těmito množinami celých čísel.

Tato datová struktura funguje nejlépe pro celá čísla, která jsou blízko u sebe. To dobře odpovídá databázovým sekvencím,
které zvyšují číslo vždy o jedna. Existuje varianta stejné datové struktury pro typ `long`,
ale má dvě nevýhody:

1. používá dvakrát více paměti
2. logické operace v ní trvají mnohem déle

Protože evitaDB je in-memory databáze, očekáváme, že počet entit nepřesáhne dvě miliardy.

</Note>

<Note type="info">

<NoteTitle toggles="false">

##### Seznam všech mutací na nejvyšší úrovni entity
</NoteTitle>

- **<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/mutation/EntityUpsertMutation.java</SourceClass>**
- **<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/mutation/EntityRemoveMutation.java</SourceClass>**

</Note>

### Hierarchické umístění

Entity můžete uspořádat hierarchicky. Entita může odkazovat na jediného rodiče a může na ni odkazovat více
podřízených entit. Hierarchie vždy sestává z entit stejného typu.

Každá entita může být součástí nejvýše jedné hierarchie (stromu).

<LS to="j">

<Note type="info">

Umístění v hierarchii určuje pole `parent` v rozhraní
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/EntityContract.java</SourceClass>.

Definice hierarchie je součástí hlavního schématu entity:
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/EntitySchemaContract.java</SourceClass>

</Note>

</LS>
<LS to="c">

<Note type="info">

Umístění v hierarchii určuje vlastnost `Parent` v rozhraní
<SourceClass>EvitaDB.Client/Models/Data/IEntity.cs</SourceClass>.

Definice hierarchie je součástí hlavního schématu entity:
<SourceClass>EvitaDB.Client/Models/Schemas/IEntitySchema.cs</SourceClass>

</Note>

</LS>
<LS to="g">

<Note type="info">

Umístění v hierarchii určují pole `parentPrimaryKey` a `parents` v objektu entity.
Definice hierarchie je součástí hlavního schématu entity.

</Note>

</LS>
<LS to="r">

<Note type="info">
Umístění v hierarchii určují pole `parent` a `parentEntity` v objektu entity.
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

##### Proč mají hierarchické entity přímou podporu?
</NoteTitle>

Většina e-shopů řadí produkty do hierarchie kategorií. Kategorie tvoří navigaci katalogu a uživatel při prohlížení
kategorie obvykle vidí i produkty ze všech jejích podkategorií. Proto evitaDB podporuje hierarchie přímo.
</Note>

Podrobnosti o umístění v hierarchii najdete v [kapitole o definici schématu](schema.md#umístění-v-hierarchii).

### Atributy (unikátní, filtrovatelné, řaditelné, lokalizované)

Atributy entity umožňují definovat sadu dat, která se získávají hromadně spolu s tělem entity.
Ve schématu atributu můžete povolit filtrování nebo řazení podle jeho hodnoty.

<Note type="warning">
Když evitaDB při automatickém vývoji schématu přidá atribut, rovnou u něj povolí filtrování i řazení. Díky tomu
lze atribut ihned použít v dotazu bez ručního nastavení. Filtrování a řazení však vyžaduje indexy, které evitaDB
drží celé v paměti. Doporučujeme proto předem definovat schéma a zapnout filtrování nebo řazení jen u atributů,
u kterých tuto možnost skutečně využijete.
</Note>

Do atributů se hodí i často používané údaje o entitě, například název, perex nebo hlavní motiv, i když podle nich
nepotřebujete filtrovat ani řadit. evitaDB ukládá a načítá všechny atributy v jednom bloku, takže tím omezíte
celkový počet operací I/O.

<LS to="j,c">

<Note type="info">

Atributy [entity](#typ-entity) nebo [reference](#reference) zpřístupňuje rozhraní
<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/AttributesContract.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Models/Data/IAttributes.cs</SourceClass></LS>

Schéma atributu popisuje rozhraní
<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/AttributeSchemaContract.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/IAttributeSchema.cs</SourceClass></LS>

</Note>

</LS>

Podrobnosti o atributech najdete v [kapitole o definici schématu](schema.md#atributy).

#### Lokalizované atributy

Atribut může obsahovat lokalizované hodnoty. Pokud v [dotazu](../query/filtering/locale.md) zadáte lokalizaci,
evitaDB podle ní vybere hodnoty pro filtrování, řazení i načtení spolu s entitou. Lokalizované atributy jsou běžnou
součástí většiny systémů pro e-shopy, proto pro ně má evitaDB zvláštní podporu.

#### Datové typy v atributech

Atributy mohou mít [různé datové typy](data-types.md), včetně polí. Databáze podporuje všechny základní typy,
typy pro datum a čas i intervalové typy <LS to="e,j,r,g"><SourceClass>evita_common/src/main/java/io/evitadb/dataType/Range.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/DataTypes/Range.cs</SourceClass></LS>. K filtrování podle intervalových hodnot
slouží v [dotazu](../query/basics.md) omezení [`inRange`](../query/filtering/range.md). Vybere entity,
jejichž interval zahrnuje zadanou hodnotu.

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

Atribut může obsahovat pole hodnot libovolného podporovaného typu. Podle takového atributu lze filtrovat,
řadit podle něj však nelze. Filtračnímu omezení vyhoví, pokud jeho podmínku splní **alespoň jedna** hodnota v poli.
Hodí se to například pro intervaly s více obdobími platnosti. Omezení [`inRange`](../query/filtering/range.md)
vybere všechny entity, u kterých alespoň jedno období zahrnuje zadané datum a čas. To je běžná potřeba v e-shopech.

</Note>

### Složené atributy pro řazení

Složené atributy pro řazení vytvoří databáze automaticky při vložení entity. Udržuje pro ně index hodnot určených
atributů entity nebo reference. Složené atributy lze použít pouze k řazení entit, stejně jako běžné řaditelné atributy.

### Asociovaná data

Asociovaná data doplňují entitu o údaje, které lze spolu s ní načíst a zpřístupnit uživateli, API nebo botovi.
K filtrování ani řazení neslouží. Mohou obsahovat všechny základní [datové typy](data-types.md#jednoduché-datové-typy)
i [komplexní typy](data-types.md#komplexní-datové-typy) podobné dokumentům.

[Dotaz](../query/basics.md) musí obsahovat konkrétní
[požadavek](../query/requirements/fetching.md#obsah-asociovaných-dat) na načtení asociovaných dat spolu s entitou.
Asociovaná data se ukládají a načítají samostatně podle názvu a *lokalizace* (pokud jsou
[lokalizovaná](#lokalizovaná-asociovaná-data)).

<LS to="j,c">
<Note type="info">
Asociovaná data [entity](#typ-entity) zpřístupňuje rozhraní
<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/AssociatedDataContract.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Models/Data/IAssociatedData.cs</SourceClass></LS>

Schéma asociovaných dat popisuje rozhraní
<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/AssociatedDataSchemaContract.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/IAssociatedDataSchema.cs</SourceClass></LS>.

</Note>

</LS>

Podrobnosti o asociovaných datech najdete v [kapitole o definici schématu](schema.md#asociovaná-data).

#### Lokalizovaná asociovaná data

Asociovaná data mohou mít lokalizované hodnoty. Pokud v [dotazu](../query/basics.md) zadáte lokalizaci, evitaDB
podle ní vybere hodnoty, které načte s entitou. Lokalizovaná data jsou běžnou součástí většiny systémů pro e-shopy,
proto pro ně má evitaDB zvláštní podporu.

<Note type="info">

<NoteTitle toggles="false">

##### Seznam všech mutací souvisejících s asociovanými daty
</NoteTitle>

- **<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/mutation/associatedData/UpsertAssociatedDataMutation.java</SourceClass>**
- **<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/mutation/associatedData/RemoveAssociatedDataMutation.java</SourceClass>**

</Note>

### Reference

Reference odkazují na jiné entity stejného nebo jiného typu. Entity můžete filtrovat podle atributů reference nebo referencované entity. Pokud je pro daný typ referencované entity povolen index faset, lze počítat i [statistiky](../query/requirements/reference.md). Referenci tvoří především cílový primární klíč (32bitové celé číslo se znaménkem typu <LS to="e,j,r,g">[int](https://docs.oracle.com/javase/tutorial/java/nutsandbolts/datatypes.html)</LS><LS to="c">[int](https://learn.microsoft.com/en-us/dotnet/api/system.int32)</LS>) a typ entity (řetězec typu <LS to="e,j,r,g">[String](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/String.html)</LS><LS to="c">[string](https://learn.microsoft.com/en-us/dotnet/api/system.string)</LS>). Reference může představovat fasetu (anglicky <Term>facet</Term>), která patří do jedné nebo více <Term name="facet group">skupin faset</Term>. Klíčem skupiny je také hodnota typu <LS to="e,j,r,g">[int](https://docs.oracle.com/javase/tutorial/java/nutsandbolts/datatypes.html)</LS><LS to="c">[int](https://learn.microsoft.com/en-us/dotnet/api/system.int32)</LS>. Identifikátor reference je v rámci entity jedinečný a má přiřazený jediný identifikátor skupiny. Reference na tutéž entitu mohou v různých entitách patřit do různých skupin.

Reference může odkazovat na entitu spravovanou v evitaDB nebo na libovolnou externí entitu s jedinečným klíčem typu
<LS to="e,j,r,g">[int](https://docs.oracle.com/javase/tutorial/java/nutsandbolts/datatypes.html)</LS>
<LS to="c">[int](https://learn.microsoft.com/en-us/dotnet/api/system.int32)</LS>. Počítáme s tím, že evitaDB bude spravovat
jen část dat a bude fungovat vedle dalších systémů, například vedle správy obsahu, skladového systému nebo ERP.

Primární klíč referencované entity musí být nenulový, protože hodnota `0` znamená „žádná entita“.

Reference jsou jednosměrné. Když entita A odkazuje na entitu B, entita B tím automaticky nezíská odkaz zpět na entitu A. Obousměrnou referenci vytvoříte tak, že na druhém typu entity nastavíte reflektovanou referenci a určíte původní referenci, kterou má zrcadlit.

Reference může obsahovat další údaje o vztahu mezi entitami v podobě dvojic klíč a hodnota, například počet položek ve skladu u reference na sklad. Pro data na referencích platí stejná pravidla jako pro [atributy entity](#atributy-unikátní-filtrovatelné-řaditelné-lokalizované).

<LS to="j,c">

<Note type="info">

Referenci představuje rozhraní
<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/ReferenceContract.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Models/Data/IReference.cs</SourceClass></LS>.

Schéma reference popisuje rozhraní
<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/ReferenceSchemaContract.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Models/Schemas/IReferenceSchema.cs</SourceClass></LS>.

Reflektovaná reference má stejné rozhraní jako ostatní reference. Její schéma popisuje
<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/ReflectedReferenceSchemaContract.java</SourceClass></LS>
<LS to="c">(klient pro C# ho zatím nepodporuje, viz [hlášení č. 8](https://github.com/FgForrest/evitaDB-C-Sharp-client/issues/8))</LS>.

</Note>

</LS>

Podrobnosti o referencích najdete v [kapitole o definici schématu](schema.md#reference).

<Note type="info">

<NoteTitle toggles="false">

##### Seznam všech mutací souvisejících s referencemi
</NoteTitle>

- **<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/mutation/reference/InsertReferenceMutation.java</SourceClass>**
- **<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/mutation/reference/RemoveReferenceMutation.java</SourceClass>**
- **<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/mutation/reference/SetReferenceGroupMutation.java</SourceClass>**
- **<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/mutation/reference/RemoveReferenceGroupMutation.java</SourceClass>**
- **<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/mutation/reference/ReferenceAttributeMutation.java</SourceClass> musí obsahovat právě jednu vnořenou [mutaci atributu](#seznam-všech-mutací-souvisejících-s-atributy)**

</Note>

### Ceny

Ceny má jen několik typů entit, obvykle produkty nebo způsoby dopravy. Výpočet správné ceny je pro e-shopy složitý
a důležitý a výrazně ovlivňuje rychlost filtrování a řazení entit. Model entity proto ceny podporuje přímo.
V systémech B2B je běžné, že jeden produkt má desítky cen přiřazených různým zákazníkům.

Cena má následující strukturu:

<dl>
    <dt>
        <LS to="e,j,r,g">[int](https://docs.oracle.com/javase/tutorial/java/nutsandbolts/datatypes.html) `priceId`</LS>
        <LS to="c">[int](https://learn.microsoft.com/en-us/dotnet/api/system.int32) `PriceId`</LS>
    </dt>
    <dd>
	    Identifikátor ceny v externích systémech. Slouží k synchronizaci ceny s primárním zdrojem cen.
        Identifikátor ceny musí být v rámci jedné entity jedinečný. Ceny se stejným ID v různých entitách
        by měly mít shodnou platnost, měnu, ceník, částku i ostatní vlastnosti. Hodnoty se mohou krátkodobě lišit,
        například když se stejná cena u entit A a B aktualizuje v různé době v různých relacích nebo transakcích.
    </dd>
    <dt>
        <LS to="e,j,r,g">[String](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/String.html) `priceList`</LS>
        <LS to="c">[string](https://learn.microsoft.com/en-us/dotnet/api/system.string) `PriceList`</LS>
    </dt>
    <dd>
        Identifikátor ceníku v externím systému. Každá cena musí odkazovat na ceník.
        Identifikátor může odkazovat na jinou entitu v evitaDB nebo na externí ceník, například podle ID
        nebo jedinečného názvu v externím systému. Pokud cena nemá určenou `validity`, měla by mít entita
        pro každý ceník jen jednu cenu. Více současně platných cen jedné entity ve stejném ceníku nemá smysl.
    </dd>
    <dt>
        <LS to="e,j,r,g">[Currency](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Currency.html) `currency`</LS>
        <LS to="c">[Currency](https://github.com/FgForrest/evitaDB-C-Sharp-client/blob/master/EvitaDB.Client/DataTypes/Currency.cs) `Currency`</LS>
    </dt>
    <dd>
        Třípísmenný kód měny podle [ISO 4217](https://en.wikipedia.org/wiki/ISO_4217).
    </dd>
    <dt>
        <LS to="e,j,r,g">[int](https://docs.oracle.com/javase/tutorial/java/nutsandbolts/datatypes.html) `innerRecordId`</LS>
        <LS to="c">[int](https://learn.microsoft.com/en-us/dotnet/api/system.int32) `InnerRecordId`</LS>
    </dt>
    <dd>
        Některé produkty, například hlavní produkty nebo sady, mohou obsahovat ceny všech podřízených produktů. Díky tomu lze jejich ceny zobrazit i v některých pohledech na nadřazený produkt. V takovém případě je třeba v nadřazeném produktu rozlišit, kterému podřízenému produktu jednotlivé ceny patří.
    </dd>
    <dt>
        <LS to="e,j,r,g">[BigDecimal](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/math/BigDecimal.html) `priceWithoutTax`</LS>
        <LS to="c">[decimal](https://learn.microsoft.com/en-us/dotnet/api/system.decimal) `PriceWithoutTax`</LS>
    </dt>
    <dd>
        Cena bez daně.
    </dd>
    <dt>
        <LS to="e,j,r,g">[BigDecimal](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/math/BigDecimal.html) `priceWithTax`</LS>
        <LS to="c">[decimal](https://learn.microsoft.com/en-us/dotnet/api/system.decimal) `PriceWithTax`</LS>
    </dt>
    <dd>
        Cena s daní.
    </dd>
    <dt>
        <LS to="e,j,r,g">[BigDecimal](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/math/BigDecimal.html) `taxRate`</LS>
        <LS to="c">[decimal](https://learn.microsoft.com/en-us/dotnet/api/system.decimal) `TaxRate`</LS>
    </dt>
    <dd>
        Sazba daně v procentech (například hodnota 19.00 odpovídá 19 %).
    </dd>
    <dt>
        [DateTimeRange](data-types.md#datetimerange) <LS to="e,j,r,g">`validity`</LS>
        <LS to="c">`Validity`</LS>
    </dt>
    <dd>
        Časový interval platnosti ceny, včetně krajních hodnot.
    </dd>
    <dt>
        <LS to="e,j,r,g">[boolean](https://docs.oracle.com/javase/tutorial/java/nutsandbolts/datatypes.html) `indexed`</LS>
        <LS to="c">[bool](https://learn.microsoft.com/en-us/dotnet/csharp/language-reference/builtin-types/bool) `Indexed`</LS>
    </dt>
    <dd>
        Určuje, zda se cena používá k filtrování a řazení. Neindexované ceny lze načíst spolu s entitou,
        při vyhodnocení dotazu se však neuplatní. Mohou sloužit jako informativní ceny, například jako referenční
        cena (přeškrtnutá „běžná cena“ na e-shopu). Jako prodejní cena se nepoužívají.
    </dd>
</dl>

<LS to="j,c">

<Note type="info">

Ceny entity zpřístupňuje rozhraní
<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/PricesContract.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Models/Data/IPrices.cs</SourceClass></LS>

Jednotlivou cenu představuje rozhraní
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

Algoritmus je poměrně složitý, proto ho na příkladech vysvětluje
[samostatná kapitola](../deep-dive/price-for-sale-calculation.md).

</Note>

Podrobnosti o cenách najdete v [kapitole o definici schématu](schema.md#ceny).

### Rozsah

Rozsahy jsou oddělené oblasti paměti s indexy entit. Oddělují živá data od archivovaných a umožňují takzvané
„měkké mazání“. Aplikace může entitu buď smazat natrvalo, nebo ji archivovat, čímž ji přesune do archivního
rozsahu. Podrobnosti najdete v [kapitole o archivaci](schema.md#rozsahy) a důvody zavedení této funkce
v [článku na blogu](https://evitadb.io/blog/15-soft-delete).

<Note type="info">

<NoteTitle toggles="false">

##### Seznam všech mutací souvisejících s rozsahy
</NoteTitle>

- **<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/mutation/scope/SetEntityScopeMutation.java</SourceClass>**

</Note>