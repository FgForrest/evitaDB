---
title: Načítání
perex: Požadavky na načítání pomáhají řídit množství dat vrácených v odpovědi na dotaz. Tato technika se používá ke snížení objemu dat přenášených po síti a ke snížení zátěže serveru. Načítání je podobné spojování (joins) a výběru sloupců v SQL, ale je inspirováno načítáním dat v protokolu GraphQL postupným sledováním vztahů v datech.
date: '5.5.2026'
author: Ing. Jan Novotný
proofreading: done
preferredLang: evitaql
translated: 'true'
commit: 'baef173808b0434d4dcb884177e552540a3e674f'
---
<LS to="e,j,c,r">

Pokud v dotazu neurčíte, která data chcete načíst, výsledek bude obsahovat jen primární klíč entity. U některých dotazů to stačí, obvykle ale potřebujete i další data entity nebo data souvisejících entit. K tomu slouží požadavek [`entityFetch`](#entity-fetch) a vnořené požadavky na obsah popsané v této kapitole:

## Entity fetch

```evitaql-syntax
entityFetch(
    requireConstraint:(
        attributeContent|
        attributeContentAll|
        associatedDataContent|
        associatedDataContentAll|
        dataInLocales|
        dataInLocalesAll|
        hierarchyContent|
        priceContent|
        priceContentAll|
        priceContentRespectingFilter|
        referenceContent|
        referenceContentWithAttributes|
        referenceContentAll|
        referenceContentAllWithAttributes|
        accompanyingPriceContent
    )*
)
```

<dl>
    <dt>requireConstraint:(...)*</dt>
    <dd>
        volitelná omezení určující, která data entity má evitaDB načíst.
        Můžete uvést jedno, několik nebo všechna:
        <ul>
            <li>[attributeContent](#obsah-atributů)</li>
            <li>[attributeContentAll](#všechny-atributy)</li>
            <li>[associatedDataContent](#obsah-asociovaných-dat)</li>
            <li>[associatedDataContentAll](#všechna-asociovaná-data)</li>
            <li>[dataInLocales](#data-v-lokalizacích)</li>
            <li>[dataInLocalesAll](#všechna-data-v-lokalizacích)</li>
            <li>[hierarchyContent](#obsah-hierarchie)</li>
            <li>[priceContent](#obsah-cen)</li>
            <li>[priceContentAll](#všechny-ceny)</li>
            <li>[priceContentRespectingFilter](#ceny-podle-filtru)</li>
            <li>[referenceContent](#obsah-referencí)</li>
            <li>[referenceContentAll](#všechny-reference)</li>
            <li>[referenceContentWithAttributes](#reference-s-atributy)</li>
            <li>[referenceContentAllWithAttributes](#všechny-reference-s-atributy)</li>
            <li>[accompanyingPriceContent](#načítání-doprovodných-cen)</li>
        </ul>
    </dd>
</dl>

</LS>

Požadavek `entityFetch` (<LS to="e,j,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/EntityFetch.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/EntityFetch.cs</SourceClass></LS>)
načte podle primárního klíče jeden nebo více kontejnerů s daty entity. Pokud entita není v cache databáze,
musí ji evitaDB načíst z disku. Často načítané entity mají větší šanci zůstat v cache.

<LS to="j,c">
<LS to="j">V API pro Javu</LS><LS to="c">V klientu pro C#</LS>
požadavek `entityFetch` mění typ položek v kontejneru odpovědi.
Každou entitu pak místo <LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/structure/EntityReference.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Data/Structure/EntityReference.cs</SourceClass></LS>
zastupuje objekt typu <LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/SealedEntity.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Data/ISealedEntity.cs</SourceClass></LS>.
</LS>

<LS to="e,j,c,r">

## Entity group fetch

```evitaql-syntax
entityGroupFetch(
    requireConstraint:(
        attributeContent|
        attributeContentAll|
        associatedDataContent|
        associatedDataContentAll|
        dataInLocales|
        dataInLocalesAll|
        hierarchyContent|
        priceContent|
        priceContentAll|
        priceContentRespectingFilter|
        referenceContent|
        referenceContentWithAttributes|
        referenceContentAll|
        referenceContentAllWithAttributes
    )*
)
```

<dl>
    <dt>requireConstraint:(...)*</dt>
    <dd>
        volitelná omezení určující, která data entity reprezentující skupinu má evitaDB načíst.
        Můžete uvést jedno, několik nebo všechna:
        <ul>
            <li>[attributeContent](#obsah-atributů)</li>
            <li>[attributeContentAll](#všechny-atributy)</li>
            <li>[associatedDataContent](#obsah-asociovaných-dat)</li>
            <li>[associatedDataContentAll](#všechna-asociovaná-data)</li>
            <li>[dataInLocales](#data-v-lokalizacích)</li>
            <li>[dataInLocalesAll](#všechna-data-v-lokalizacích)</li>
            <li>[hierarchyContent](#obsah-hierarchie)</li>
            <li>[priceContent](#obsah-cen)</li>
            <li>[priceContentAll](#všechny-ceny)</li>
            <li>[priceContentRespectingFilter](#ceny-podle-filtru)</li>
            <li>[referenceContent](#obsah-referencí)</li>
            <li>[referenceContentAll](#všechny-reference)</li>
            <li>[referenceContentWithAttributes](#reference-s-atributy)</li>
            <li>[referenceContentAllWithAttributes](#všechny-reference-s-atributy)</li>
        </ul>
    </dd>
</dl>

Funguje stejně jako [`entityFetch`](#entity-fetch) a slouží k načítání entit, které představují skupinu referencí.

</LS>

## Dva požadavky na obsah stejného typu v jednom entityFetch

<LS to="e,j,c">

Dva požadavky na obsah stejného typu se mohou v jednom `entityFetch` objevit třeba tehdy, když dotaz skládáte na několika místech v kódu nebo když přidáte požadavek ke zkratce pro načtení všech dat, která stejný typ požadavku už obsahuje. Pokud existuje požadavek pokrývající oba, evitaDB je před vyhodnocením dotazu sloučí a nic se neztratí. Platí, že **nadmnožina má přednost**. Pokud taková nadmnožina neexistuje, například u dvou různých výběrů téže reference, evitaDB dotaz odmítne. Tyto případy jsou uvedeny na konci kapitoly.

```evitaql
entityFetch(
    attributeContent("code"),
    attributeContent("name")
)
```

Dotaz načte `code` **a** `name`, stejně jako `attributeContent("code", "name")`. Co tvoří nadmnožinu, závisí na typu požadavku:

- U [`attributeContent`](#obsah-atributů) a [`associatedDataContent`](#obsah-asociovaných-dat) se sjednotí seznamy názvů. Požadavky [`attributeContentAll`](#všechny-atributy) a [`associatedDataContentAll`](#všechna-asociovaná-data) už pokrývají každý požadavek stejného typu, který uvádí konkrétní položky.
- U [`dataInLocales`](#data-v-lokalizacích) se sjednotí seznamy lokalizací. Požadavek [`dataInLocalesAll`](#všechna-data-v-lokalizacích) už pokrývá každý požadavek na konkrétní lokalizace.
- [`priceContent`](#obsah-cen) ponechá širší z obou režimů načítání a sjednotí doplňkové ceníky.
- [`hierarchyContent`](#obsah-hierarchie) sjednotí požadavky na těla nadřazených entit. Pokud hranici `stopAt` uvádí jen jeden požadavek, vynechá se. Druhý požadavek totiž načítá celý řetězec předků, a pokrývá tedy i omezený výběr.
- [`referenceContent`](#obsah-referencí) a [`accompanyingPriceContent`](#načítání-doprovodných-cen) se mohou v jednom `entityFetch` objevit vícekrát, a proto se slučují **podle klíče**. Podrobnosti najdete v následujících dvou oddílech.

<LS to="j">

<Note type="info">

<NoteTitle toggles="true">

##### Jak se slučují požadavky v `entityFetchAllContentAnd(...)`?
</NoteTitle>

Protože při sloučení má přednost nadmnožina, přidané požadavky nemohou omezit rozsah zkratky pro načtení všech dat. `entityFetchAllContentAnd(attributeContent("code"))` načte **všechny** atributy a `entityFetchAllContentAnd(hierarchyContent(stopAt(distance(1))))` načte **celý** řetězec předků. Zkratka `entityFetchAllContent()` už totiž obsahuje `attributeContentAll()` a `hierarchyContent()` bez omezení. Oba požadavky tedy tvoří nadmnožinu. Pokud chcete načíst jen část těla entity, použijte samotný `entityFetch`.

</Note>

</LS>

### Slučování referenceContent podle reference

Klíč požadavku `referenceContent` tvoří název reference nebo množina názvů referencí. Pokud se reference načítá pod vlastním logickým názvem instance, patří do klíče i tento název. Požadavky se stejným klíčem se slučují podle těchto pravidel:

- Atributy reference a požadavky vnořené v `entityFetch` / `entityGroupFetch` se sjednotí rekurzivně, takže se žádné požadované údaje neztratí.
- Omezení `filterBy` nebo stránkování (`page` / `strip`) musí být **v obou požadavcích stejné, nebo v obou chybět**. Oba požadavky mají ve výsledku jedno společné místo. Pokud omezení uvedete jen v jednom, jeho vypuštění by vrátilo i reference, které první požadavek vylučuje. Jeho zachování by zase skrylo některé reference z druhého požadavku. Proto evitaDB dvojici odmítne. Uveďte omezení v obou požadavcích, nebo v žádném.
- Pokud je `orderBy` **jen v jednom požadavku**, zůstane zachované. Tato výjimka je možná, protože řazení mění pořadí referencí a žádnou z nich nevynechává.
- Pokud se požadavky liší v [chování spravovaných referencí](#chování-spravovaných-referencí), použije se `EXISTING`. Po sloučení se tak dál vynechávají reference na chybějící entity.

<Note type="info">

<NoteTitle toggles="true">

##### Co když se názvy referencí překrývají jen částečně?
</NoteTitle>

Požadavky se slučují pro každý název zvlášť. Pokud uvedete `referenceContent("a", "b")` vedle `referenceContent("b", "c")`, každý požadavek se použije pro všechny názvy, které uvádí. Pro `b` se oba požadavky sloučí podle výše uvedených pravidel. Pro `a` a `c` platí původní požadavky.

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Proč může dotaz filtrovat tutéž referenci jako `referenceContent`?
</NoteTitle>

Pravidla slučování platí pro požadavky, které uvedete **vy**. Databázový stroj si interně může načíst *více* referencí, než kolik jich dotaz vrátí. Pro vyhodnocení filtru [`referenceHaving`](../filtering/references.md#reference-having) nebo řazení podle [vlastnosti reference](../ordering/reference.md) v paměti totiž potřebuje samotné záznamy referencí. Plánovač proto přidá vlastní požadavek na tuto referenci bez vašeho filtru, řazení nebo stránkování.

Databázový stroj sestaví odpověď podle vašich požadavků bez ohledu na to, co si načetl interně. Vrátí přesně požadované reference, pořadí i stránku. V `referenceContent` tak můžete filtrovat nebo stránkovat tutéž referenci, kterou dotaz používá v omezení `referenceHaving` nebo při řazení. Požadavek přidaný plánovačem s ním nekoliduje.

</Note>

Požadavky [`referenceContentAll`](#všechny-reference) a `referenceContent("brand")` mají různé klíče, a proto se **nikdy** neslučují. Požadavek s názvem určuje, jak se načte `brand`. Požadavek na všechny reference se použije pro zbývající reference:

```evitaql
entityFetch(
    referenceContentAllWithAttributes(),
    referenceContent("brand")
)
```

Dotaz načte `brand` bez atributů reference a všechny ostatní reference včetně jejich atributů.

### Slučování accompanyingPriceContent podle názvu ceny

Klíčem požadavku [`accompanyingPriceContent`](#načítání-doprovodných-cen) je název, pod kterým se cena objeví ve výsledku. V jednom `entityFetch` tedy běžně bývá více takových požadavků. Pro různé názvy se ceny spočítají nezávisle. Dva požadavky se stejným názvem ceny se sloučí, pokud uvádějí přesně stejné ceníky ve stejném pořadí.

Pokud v požadavku **neuvedete žádný** ceník, použijí se výchozí ceníky dotazu z [`defaultAccompanyingPriceLists`](price.md#výchozí-doprovodné-ceníky). EvitaDB odmítne požadavek, pokud pro stejný název ceny jednou použijete výchozí ceníky a podruhé zadáte ceníky výslovně. Platí to i tehdy, když se výchozí ceníky právě shodují se zadanými:

```evitaql
require(
    defaultAccompanyingPriceLists("reference"),
    entityFetch(
        priceContentRespectingFilter(),
        accompanyingPriceContentDefault(),                 // cena `default` z výchozí hodnoty na úrovni dotazu
        accompanyingPriceContent("default", "reference")   // cena `default` z `reference`
    )
)
```

<Note type="info">

<NoteTitle toggles="true">

##### Proč evitaDB odmítne dvojici, i když se ceníky právě shodují?
</NoteTitle>

Shoda je náhodná. Stačí změnit výchozí ceníky nebo výslovně zadané pořadí a požadavky se začnou lišit. Seznam ceníků se obvykle skládá z proměnných, takže taková změna může vzniknout při běžné úpravě jinde v kódu a na samotném dotazu ji nepoznáte. EvitaDB proto dvojici odmítne už ve chvíli, kdy neshoda teprve může nastat. Ceníky uveďte v obou požadavcích, nebo v obou použijte výchozí nastavení.

</Note>

První argument `accompanyingPriceContent` určuje **název** ceny ve výsledku. Například `accompanyingPriceContent("default", "reference")` vypočítá cenu s názvem `default` z jediného ceníku `reference`.

### Požadavky, které nelze sloučit

Pokud pro dvojici požadavků neexistuje společná nadmnožina, evitaDB vyhodí výjimku. Jde o tyto případy:

- Dva požadavky `referenceContent` pro jednu referenci s **různým** omezením `filterBy` či stránkováním nebo s omezením uvedeným jen v jednom z nich. Filtr i stránkování vybírají podmnožinu referencí. Žádné sjednocení různých výběrů, ani výběr všech referencí, nesplní oba požadavky.
- Dva požadavky `referenceContent` pro jednu referenci s **různými** omezeními `orderBy`. Řazení mění pořadí a zachovává všechny reference, takže pokud ho uvedete jen v jednom požadavku, použije se. Vylučují se jen dvě různá řazení.
- Dva požadavky `hierarchyContent`, které omezují řetězec předků **různými** omezeními `stopAt`.
- Požadavek `priceContent(NONE)` vedle požadavku, který ceny načítá. Zbývající dva režimy se liší počtem vrácených cen a širší z nich pokryje oba. Režim `NONE` ale výslovně požaduje výsledek bez cen. Proto je `entityFetchAllContentAnd(priceContent(NONE))` chyba. Zkratka pro načtení všeho už obsahuje `priceContentAll()` a při slučování už požadavky nenesou informaci o tom, že pocházejí ze zkratky. Pokud chcete „všechno kromě cen“, vypište požadavky, které potřebujete.
- Dva požadavky `accompanyingPriceContent`, které počítají stejnou cenu z **různých** ceníků. Stačí, aby se ceníky lišily pořadím. Pořadí určuje jejich prioritu a sloučením by vznikla jiná priorita, než uvádí kterýkoli z požadavků. Totéž platí, pokud jeden ceníky uvádí výslovně a druhý je přebírá z `defaultAccompanyingPriceLists`.

</LS>

<LS to="g,r">

V API GraphQL ani REST při jednom načtení entity zpravidla nemůžete požádat o stejný typ obsahu dvakrát. V RESTu jsou názvy požadavků klíči objektu, takže každý požadavek můžete zapsat jen jednou. V GraphQL vytvoří alias pole se stejnou referencí samostatnou pojmenovanou instanci. Nejednoznačnost, kterou musí řešit ostatní API, tak u těchto požadavků nevzniká.

Doprovodné ceny jsou v GraphQL jedinou výjimkou, protože je vybíráte jako pole prodejní ceny. Pole `priceForSale`, `priceForSaleMin`, `priceForSaleMax` a `allPricesForSale` jsou na stejné úrovni. Pokud uvedete `accompanyingPrice` bez aliasu pod dvěma z nich, má v obou případech stejný název:

```graphql
priceForSale    { accompanyingPrice(priceLists: "reference") { priceWithTax } }
priceForSaleMin { accompanyingPrice(priceLists: "vip") { priceWithTax } }
```

Každá pojmenovaná doprovodná cena se počítá jednou pro celý dotaz a pak se použije u všech prodejních cen. Příklad požaduje pod jedním názvem dvě ceny z různých ceníků, proto ho evitaDB odmítne. Pokud druhému poli v GraphQL přidáte alias `vipPrice: accompanyingPrice(priceLists: "vip")`, vypočítá se jako samostatná doprovodná cena vedle té první.

</LS>

<LS to="g">

## Obsah entity

Základní údaje o entitě jsou její primární klíč a typ. EvitaDB je vrací s každým dotazem bez ohledu na to,
která další data entity jste si vyžádali.

<SourceCodeTabs langSpecificTabOnly>

[Získání kódu a názvu značky](/documentation/user/en/query/requirements/examples/fetching/basicEntityContent.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity pouze se základními daty
</NoteTitle>

Dotaz vrací následující základní data entity `Brand`:

<MDInclude sourceVariable="data.queryBrand.recordPage">[Výsledek načtení entity pouze se základními daty](/documentation/user/en/query/requirements/examples/fetching/basicEntityContent.graphql.json.md)</MDInclude>

</Note>

Můžete si vyžádat i další pole. V takovém případě evitaDB interně načte celé tělo entity:

<SourceCodeTabs langSpecificTabOnly>

[Získání kódu a názvu značky](/documentation/user/en/query/requirements/examples/fetching/entityContent.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení těla entity
</NoteTitle>

Dotaz vrací následující tělo entity `Brand`:

<MDInclude sourceVariable="data.queryBrand.recordPage">[Výsledek načtení entity s tělem entity](/documentation/user/en/query/requirements/examples/fetching/entityContent.graphql.json.md)</MDInclude>

</Note>

</LS>

## Obsah atributů

<LS to="e,j,c,r">

```evitaql-syntax
attributeContent(
    argument:string*
)
```

<dl>
    <dt>argument:string*</dt>
    <dd>
        nula nebo více názvů atributů entity nebo reference, které se mají načíst spolu s entitou
    </dd>
</dl>

Prázdný seznam předaný tovární metodě v Javě nebo navázaný na parametr v evitaQL vybere **všechny atributy**. V Javě má stejný význam pole s hodnotou null. V evitaQL navažte na parametr výslovně prázdný seznam. Pokud na jediný parametr seznamu navážete null, vznikne syntaktická chyba. Pokud nepotřebujete vybírat konkrétní atributy, použijte `attributeContentAll()`.
Tovární metoda v Javě i evitaQL odmítnou položky, jejichž název má hodnotu null.

Požadavek `attributeContent` (<LS to="e,j,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/AttributeContent.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/AttributeContent.cs</SourceClass></LS>)
načte jeden nebo více [atributů](../../use/data-model.md#atributy-unikátní-filtrovatelné-řaditelné-lokalizované) entity nebo reference. [Lokalizované atributy](../../use/data-model.md#lokalizované-atributy)
načte, jen když má dotaz *kontext lokalizace*. Ten určuje filtrační omezení
[`entityLocaleEquals`](../filtering/locale.md#entity-locale-equals) nebo požadavek [`dataInLocales`](#data-v-lokalizacích).

Pro konkrétní lokalizovaný atribut ve vnořeném `entityFetch` nebo `entityGroupFetch` se kontext lokalizace určuje na úrovni příslušného těla entity nebo skupiny. Přednost má lokalizace z vlastního `entityHaving` nebo `groupHaving`, pokud toto omezení v rámci filtru reference není vnořené v `or`, `not` nebo `inScope`. Další v pořadí je lokalizace z filtru reference a pak lokalizace z nadřazeného těla. Kontext určuje i požadavek `dataInLocales` na stejné úrovni načítání. Pokud na ní chybí, použije se požadavek z nadřazené úrovně. Tělo entity a tělo skupiny mají samostatný kontext, takže `entityHaving` neurčuje lokalizaci skupiny. Pokud požadujete konkrétní lokalizovaný atribut nebo položku asociovaných dat, musí být pro danou úroveň určena lokalizace nebo na ni musí platit `dataInLocales`. Jinak načtení vyvolá výjimku `EntityLocaleMissingException`. Pro atributy unikátní v některém z požadovaných rozsahů dál platí výjimka pro implicitní lokalizaci. Stejné pravidlo platí při přímém volání `getEntity`, při načítání souvisejícím s mutacemi, pro atributy reference na úrovni vlastníka i pro těla předků v hierarchii. EvitaDB odmítne neznámé názvy atributů, asociovaných dat nebo referencí i v případě, že odpovídající záznam entity nebo reference neexistuje. Požadavky `attributeContentAll()` a `associatedDataContentAll()` lze použít i bez lokalizace. V takovém případě vrátí jen nelokalizovaná data. Pokud vedle požadavku na všechna data výslovně uvedete lokalizovanou položku, její lokalizaci musíte stále určit. Validace totiž kontroluje požadavky v podobě, v jaké jste je napsali.

<Note type="info">

EvitaDB čte všechny atributy entity z disku najednou. Výběrem několika atributů v požadavku `attributeContent`
snížíte jen objem dat přenášených po síti. Klidně tedy můžete načíst všechny atributy pomocí [`attributeContentAll`](#všechny-atributy).

</Note>

Chcete-li vybrat atributy `code` a lokalizovaný `name` pro entitu `Brand`, použijte následující dotaz:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání kódu a názvu značky](/documentation/user/en/query/requirements/examples/fetching/attributeContent.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity s pojmenovanými atributy
</NoteTitle>

Dotaz vrací následující atributy entity `Brand`:

<LS to="e,j,c">

<MDInclude>[Výsledek načtení entity s pojmenovanými atributy](/documentation/user/en/query/requirements/examples/fetching/attributeContent.evitaql.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek načtení entity s pojmenovanými atributy](/documentation/user/en/query/requirements/examples/fetching/attributeContent.rest.json.md)</MDInclude>

</LS>

Dotaz vrací název v angličtině, protože ji určuje filtrační omezení `entityLocaleEquals`.

</Note>

</LS>

<LS to="g">

Chcete-li načíst [atributy](../../use/data-model.md#atributy-unikátní-filtrovatelné-řaditelné-lokalizované) entity nebo reference,
použijte pole `attributes` v rámci objektu entity nebo reference a určete požadované názvy atributů jako podpole.
[Lokalizované atributy](../../use/data-model.md#lokalizované-atributy) vyžadují v dotazu *kontext lokalizace*.
Určete ho filtračním omezením [`entityLocaleEquals`](../filtering/locale.md#entity-locale-equals) nebo argumentem
`locale` pole `attributes`. Pomocí aliasů v GraphQL můžete v jednom dotazu načíst stejné atributy ve více jazycích.

<Note type="info">

EvitaDB čte všechny atributy entity z disku najednou. Výběrem několika atributů v poli `attributes`
snížíte jen objem dat přenášených po síti. Klidně tedy můžete načíst všechny atributy entity.

</Note>

Chcete-li vybrat atributy `code` a lokalizovaný `name` pro entitu `Brand`, použijte následující dotaz:

<SourceCodeTabs langSpecificTabOnly>

[Získání kódu a názvu značky](/documentation/user/en/query/requirements/examples/fetching/attributeContent.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity s pojmenovanými atributy
</NoteTitle>

<MDInclude sourceVariable="data.queryBrand.recordPage">[Výsledek načtení entity s pojmenovanými atributy](/documentation/user/en/query/requirements/examples/fetching/attributeContent.graphql.json.md)</MDInclude>

Dotaz vrací název v angličtině, protože ji určuje filtrační omezení `entityLocaleEquals`.

</Note>

Pokud dotaz nefiltruje podle lokalizace, můžete si lokalizovaná data vyžádat argumentem `locale`
u pole `attributes`:

<SourceCodeTabs langSpecificTabOnly>

[Získání lokalizovaného názvu značky](/documentation/user/en/query/requirements/examples/fetching/localizedAttributes.graphql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity se zadanou lokalizací
</NoteTitle>

Dotaz vrací následující lokalizované atributy entity `Brand`:

<MDInclude sourceVariable="data.queryBrand.recordPage">[Výsledek načtení entity s lokalizovanými atributy](/documentation/user/en/query/requirements/examples/fetching/localizedAttributes.graphql.json.md)</MDInclude>

Bez argumentu `locale` by přístup k atributu *name* skončil chybou.
V příkladu dostanete atribut *name* v češtině i bez filtračního omezení `entityLocaleEquals`.

</Note>

Následující dotaz vybere značku s českou lokalizací a požádá o atribut *name* v češtině, němčině a angličtině:

<SourceCodeTabs langSpecificTabOnly>

[Získání kódu a názvu značky ve více jazycích](/documentation/user/en/query/requirements/examples/fetching/localizedAttributesWithFilter.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity ve více lokalizacích
</NoteTitle>

Dotaz vrací následující lokalizované atributy entity `Brand`:

<MDInclude sourceVariable="data.queryBrand.recordPage">[Výsledek načtení entity s lokalizovanými atributy ve více jazycích](/documentation/user/en/query/requirements/examples/fetching/localizedAttributesWithFilter.graphql.json.md)</MDInclude>

Lokalizované atributy jsou dostupné v češtině a angličtině, v němčině chybějí.
Entita ve výsledku zůstane, protože filtr vyžaduje českou lokalizaci a entita ji má.

</Note>

</LS>

<LS to="e,j,c,r">

### Všechny atributy

```evitaql-syntax
attributeContentAll()
```

Toto omezení je zkratkou pro `attributeContent` se všemi atributy definovanými ve schématu entity nebo reference. Odpovídá zástupnému znaku `*` v klauzuli SQL `SELECT`.

Chcete-li vybrat všechny nelokalizované atributy entity `Brand`, použijte následující dotaz:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání kódu a názvu značky](/documentation/user/en/query/requirements/examples/fetching/attributeContentAll.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity se všemi atributy
</NoteTitle>

Dotaz vrací následující atributy entity `Brand`:

<LS to="e,j,c">

<MDInclude>[Výsledek načtení entity se všemi atributy](/documentation/user/en/query/requirements/examples/fetching/attributeContentAll.evitaql.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek načtení entity se všemi atributy](/documentation/user/en/query/requirements/examples/fetching/attributeContentAll.rest.json.md)</MDInclude>

</LS>

Lokalizované atributy ve výsledku chybějí, protože dotaz neurčuje kontext lokalizace.

</Note>

</LS>

## Obsah asociovaných dat

<LS to="e,j,c,r">

```evitaql-syntax
associatedDataContent(
    argument:string*
)
```

<dl>
    <dt>argument:string*</dt>
    <dd>
        nula nebo více názvů položek asociovaných dat, které se mají načíst spolu s entitou
    </dd>
</dl>

Prázdný seznam předaný tovární metodě v Javě nebo navázaný na parametr v evitaQL vybere **všechna asociovaná data**. V Javě má stejný význam pole s hodnotou null. V evitaQL navažte na parametr výslovně prázdný seznam. Pokud na jediný parametr seznamu navážete null, vznikne syntaktická chyba. Pokud nepotřebujete vybírat konkrétní položky, použijte `associatedDataContentAll()`.
Tovární metoda v Javě i evitaQL odmítnou položky, jejichž název má hodnotu null.

Požadavek `associatedDataContent` (<LS to="e,j,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/AssociatedDataContent.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/AssociatedDataContent.cs</SourceClass></LS>)
načte jednu nebo více položek [asociovaných dat](../../use/data-model.md#asociovaná-data) entity.
[Lokalizovaná asociovaná data](../../use/data-model.md#lokalizovaná-asociovaná-data) načte, jen když má dotaz
*kontext lokalizace*. Ten určuje filtrační omezení [`entityLocaleEquals`](../filtering/locale.md#entity-locale-equals)
nebo požadavek [`dataInLocales`](#data-v-lokalizacích).

Chcete-li pro entitu `Brand` vybrat položku *allActiveUrls* a lokalizovanou položku *localization*, použijte následující dotaz:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání kódu a názvu značky](/documentation/user/en/query/requirements/examples/fetching/associatedDataContent.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity s pojmenovanými asociovanými daty
</NoteTitle>

Dotaz vrací následující asociovaná data entity `Brand`:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek načtení entity s pojmenovanými asociovanými daty](/documentation/user/en/query/requirements/examples/fetching/associatedDataContent.evitaql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek načtení entity s pojmenovanými asociovanými daty](/documentation/user/en/query/requirements/examples/fetching/associatedDataContent.rest.json.md)</MDInclude>

</LS>

Položka *localization* obsahuje anglické texty, protože dotaz určuje angličtinu filtračním omezením `entityLocaleEquals`. Nelokalizovaná položka *allActiveUrls* obsahuje aktivní adresy URL značky pro jednotlivé jazyky. Z těchto adres můžete sestavit nabídku pro výběr jazyka na stránce značky.

</Note>

</LS>

<LS to="g">

Chcete-li načíst [asociovaná data](../../use/data-model.md#asociovaná-data) entity, použijte pole
`associatedData` v objektu entity a vyberte požadované položky jako podpole.
[Lokalizovaná asociovaná data](../../use/data-model.md#lokalizovaná-asociovaná-data) vyžadují v dotazu
*kontext lokalizace*. Určete ho filtračním omezením [`entityLocaleEquals`](../filtering/locale.md#entity-locale-equals)
nebo argumentem `locale` pole `associatedData`. Pomocí aliasů v GraphQL můžete v jednom dotazu načíst
stejná asociovaná data ve více lokalizacích.

Chcete-li pro entitu `Brand` vybrat položku *allActiveUrls* a lokalizovanou položku *localization*, použijte následující dotaz:

<SourceCodeTabs langSpecificTabOnly>

[Získání kódu a názvu značky](/documentation/user/en/query/requirements/examples/fetching/associatedDataContent.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity s pojmenovanými asociovanými daty
</NoteTitle>

Dotaz vrací následující asociovaná data entity `Brand`:

<MDInclude sourceVariable="data.queryBrand.recordPage">[Výsledek načtení entity s pojmenovanými asociovanými daty](/documentation/user/en/query/requirements/examples/fetching/associatedDataContent.graphql.json.md)</MDInclude>

</Note>

Pokud dotaz nefiltruje podle lokalizace, můžete si lokalizovaná data vyžádat argumentem `locale`
u pole `associatedData`:

<SourceCodeTabs langSpecificTabOnly>

[Získání lokalizovaného názvu značky](/documentation/user/en/query/requirements/examples/fetching/localizedAssociatedData.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity se zadanou lokalizací
</NoteTitle>

Dotaz vrací následující lokalizovaná asociovaná data entity `Brand`:

<MDInclude sourceVariable="data.queryBrand.recordPage">[Výsledek načtení entity s lokalizovanými asociovanými daty](/documentation/user/en/query/requirements/examples/fetching/localizedAssociatedData.graphql.json.md)</MDInclude>

Bez argumentu `locale` by přístup k položce *localization* skončil chybou.
V příkladu dostanete položku *localization* v češtině i bez filtračního omezení `entityLocaleEquals`.

</Note>

Následující dotaz vybere značku s českou lokalizací a požádá o položku asociovaných dat *localization* v češtině, němčině a angličtině:

<SourceCodeTabs langSpecificTabOnly>

[Získání kódu a názvu značky ve více lokalizacích](/documentation/user/en/query/requirements/examples/fetching/localizedAssociatedDataWithFilter.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity ve více lokalizacích
</NoteTitle>

Dotaz vrací následující lokalizovaná asociovaná data entity `Brand`:

<MDInclude sourceVariable="data.queryBrand.recordPage">[Výsledek načtení entity s asociovanými daty ve více lokalizacích](/documentation/user/en/query/requirements/examples/fetching/localizedAssociatedDataWithFilter.graphql.json.md)</MDInclude>

Lokalizovaná asociovaná data jsou dostupná v češtině a angličtině, v němčině chybějí.
Entita ve výsledku zůstane, protože filtr vyžaduje českou lokalizaci a entita ji má.

</Note>

</LS>

<LS to="e,j,c,r">

### Všechna asociovaná data

```evitaql-syntax
associatedDataContentAll()
```

Toto omezení je zkratkou pro `associatedDataContent` se všemi asociovanými daty definovanými ve schématu entity. Odpovídá zástupnému znaku `*` v klauzuli SQL `SELECT`.

<Note type="warning">

Asociovaná data mohou obsahovat velké množství nestrukturovaných dat, proto evitaDB ukládá každou položku jako samostatný záznam. Načítejte jen položky, které potřebujete, protože načtení všech položek zpomaluje zpracování požadavku. Požadavek [`associatedDataContentAll`](#všechna-asociovaná-data) používejte jen při ladění nebo procházení dat, mimo produkční kód.

</Note>

Chcete-li načíst všechna nelokalizovaná asociovaná data entity `Brand`, použijte následující dotaz:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání kódu a názvu značky](/documentation/user/en/query/requirements/examples/fetching/associatedDataContentAll.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity se všemi asociovanými daty
</NoteTitle>

Dotaz vrací následující asociovaná data entity `Brand`:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek načtení entity se všemi asociovanými daty](/documentation/user/en/query/requirements/examples/fetching/associatedDataContentAll.evitaql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek načtení entity se všemi asociovanými daty](/documentation/user/en/query/requirements/examples/fetching/associatedDataContentAll.rest.json.md)</MDInclude>

</LS>

Lokalizovaná asociovaná data ve výsledku chybějí, protože dotaz neurčuje kontext lokalizace.

</Note>

</LS>

<LS to="g">

V GraphQL uveďte v poli `associatedData`, která data chcete načíst. Tento dotaz načte dvě nelokalizovaná pole
entity `Brand`.

<SourceCodeTabs langSpecificTabOnly>

[Načtení nelokalizovaných asociovaných dat](/documentation/user/en/query/requirements/examples/fetching/associatedDataContentAll.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Načtení nelokalizovaných asociovaných dat
</NoteTitle>

<MDInclude sourceVariable="data.queryBrand.recordPage">[Výsledek načtení entity se všemi asociovanými daty](/documentation/user/en/query/requirements/examples/fetching/associatedDataContentAll.graphql.json.md)</MDInclude>

</Note>

</LS>

<LS to="e,j,c,r">

## Data v lokalizacích

```evitaql-syntax
dataInLocales(
    argument:string*
)
```

<dl>
    <dt>argument:string*</dt>
    <dd>
        nula nebo více [lokalizací](https://en.wikipedia.org/wiki/IETF_language_tag), ve kterých se načtou
        lokalizované atributy entity či reference a asociovaná data entity. Platné jazykové značky jsou například
        `en-US` nebo `en-GB`, `cs` nebo `cs-CZ`, `de` nebo `de-AT`, `de-CH`, `fr` nebo `fr-CA`.
    </dd>
</dl>

Prázdný seznam předaný tovární metodě v Javě nebo navázaný na parametr v evitaQL vybere **všechny lokalizace**. V Javě má stejný význam pole s hodnotou null. V evitaQL navažte na parametr výslovně prázdný seznam. Pokud na jediný parametr seznamu navážete null, vznikne syntaktická chyba. Pokud nepotřebujete vybírat konkrétní lokalizace, použijte `dataInLocalesAll()`.
EvitaDB položky s hodnotou null přeskočí. Pokud seznam neobsahuje nic jiného, načte všechny lokalizace.

Požadavek `dataInLocales` (<LS to="e,j,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/DataInLocales.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/DataInLocales.cs</SourceClass></LS>)
se hodí v těchto dvou případech:

1. Filtr dotazu neurčuje *kontext lokalizace*. Chcete zachovat i entity, které požadovanou lokalizaci nemají, a načíst dostupná lokalizovaná data entity nebo reference v jednom či více jazycích.
2. Filtr dotazu určuje *kontext lokalizace* a chcete načíst data v jiných nebo dalších jazycích, než určuje filtr.

Následující dotaz načte lokalizovaná data bez filtru lokalizace:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání lokalizovaného názvu značky](/documentation/user/en/query/requirements/examples/fetching/dataInLocales.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity se zadanou lokalizací
</NoteTitle>

Dotaz vrací následující lokalizované atributy entity `Brand`:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek načtení entity s lokalizovanými atributy](/documentation/user/en/query/requirements/examples/fetching/dataInLocales.evitaql.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek načtení entity s lokalizovanými atributy](/documentation/user/en/query/requirements/examples/fetching/dataInLocales.rest.json.md)</MDInclude>

</LS>

Bez požadavku `dataInLocales` by přístup k atributu *name* vyvolal výjimku.
V příkladu dostanete atribut *name* v češtině i bez filtračního omezení `entityLocaleEquals`.

</Note>

Následující dotaz vybere značku s českou lokalizací a požádá o atribut *name* v češtině a angličtině:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání kódu a názvu značky ve více lokalizacích](/documentation/user/en/query/requirements/examples/fetching/dataInLocalesWithFilter.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity ve více lokalizacích
</NoteTitle>

Dotaz vrací následující lokalizované atributy entity `Brand`:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek načtení entity s lokalizovanými atributy ve více lokalizacích](/documentation/user/en/query/requirements/examples/fetching/dataInLocalesWithFilter.evitaql.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek načtení entity s lokalizovanými atributy ve více lokalizacích](/documentation/user/en/query/requirements/examples/fetching/dataInLocalesWithFilter.rest.json.md)</MDInclude>

</LS>

Lokalizované atributy jsou dostupné v češtině i angličtině.
Entita ve výsledku zůstane, protože filtr vyžaduje českou lokalizaci a entita ji má.

</Note>

</LS>

<LS to="e,j,c,r">

### Všechna data v lokalizacích

```evitaql-syntax
dataInLocalesAll()
```

Požadavek `dataInLocalesAll` načte atributy a asociovaná data ve všech dostupných lokalizacích. Hodí se při publikování dat z primárního zdroje, když potřebujete vytvořit nebo aktualizovat všechna data najednou. V klientské aplikaci budete většinou načítat data v jedné konkrétní lokalizaci. Pak použijte požadavek `dataInLocales` s jednou lokalizací nebo filtrační omezení `entityLocaleEquals`.

Pro načtení entity ve všech dostupných lokalizacích použijte následující dotaz:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání lokalizovaného názvu značky](/documentation/user/en/query/requirements/examples/fetching/dataInLocalesAll.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity ve všech dostupných lokalizacích
</NoteTitle>

Dotaz vrací následující lokalizované atributy entity `Brand`:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek načtení entity ve všech dostupných lokalizacích](/documentation/user/en/query/requirements/examples/fetching/dataInLocalesAll.evitaql.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek načtení entity ve všech dostupných lokalizacích](/documentation/user/en/query/requirements/examples/fetching/dataInLocalesAll.rest.json.md)</MDInclude>

</LS>

Dotaz vrátí entitu s českou a anglickou lokalizací. Pro tyto lokalizace má entita atributy nebo asociovaná data.

</Note>

</LS>

<LS to="g">

V GraphQL můžete pomocí aliasů načíst stejný atribut v několika jazycích. Tento dotaz požaduje název značky
v češtině, němčině a angličtině. Německý název není k dispozici, proto má pole `attributesDe` hodnotu `null`.

<SourceCodeTabs langSpecificTabOnly>

[Načtení názvu značky v několika jazycích](/documentation/user/en/query/requirements/examples/fetching/dataInLocalesAll.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Načtení názvu značky v několika jazycích
</NoteTitle>

<MDInclude sourceVariable="data.queryBrand.recordPage">[Výsledek načtení entity ve všech dostupných lokalizacích](/documentation/user/en/query/requirements/examples/fetching/dataInLocalesAll.graphql.json.md)</MDInclude>

</Note>

</LS>

## Obsah hierarchie

<LS to="e,j,c,r">

```evitaql-syntax
hierarchyContent(
    argument:enum(COMPLETE|MATCHING)?,
    requireConstraint:(entityFetch|stopAt)*
)
```

<dl>
    <dt>argument:enum(COMPLETE|MATCHING)?</dt>
    <dd>
        <p>**Výchozí:** `MATCHING`</p>

        <p>
        volitelný argument určuje, co se stane s nadřazenou entitou, jejíž požadované tělo nelze načíst.
        Výchozí režim `MATCHING` ukončí řetězec těsně pod touto entitou, takže každý vrácený předek
        obsahuje požadované tělo. Režim `COMPLETE` ponechá tuto entitu v řetězci jako ukazatel bez těla
        a pokračuje k jejím předkům (viz [chování rodičů v hierarchii](#chování-rodičů-v-hierarchii)).
        Bez omezení `entityFetch` nemá argument žádný účinek. Dotaz totiž v takovém případě těla
        nadřazených entit vůbec nepožaduje.
        </p>
    </dd>
    <dt>requireConstraint:(entityFetch|stopAt)*</dt>
    <dd>
        volitelná omezení určují, která data nadřazených entit se načtou a jaká část hierarchie
        se projde.
        Můžete uvést jedno nebo obě:
        <ul>
            <li>[entityFetch](fetching.md#entity-fetch)</li>
            <li>[stopAt](hierarchy.md#zastavení-průchodu)</li>
        </ul>
    </dd>
</dl>

Požadavek `hierarchyContent` (<LS to="e,j,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/HierarchyContent.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/HierarchyContent.cs</SourceClass></LS>)
načte informace o umístění entity v hierarchii.

Bez dalších omezení bude entita obsahovat celý řetězec primárních klíčů předků až ke kořeni hierarchie.
Délku řetězce můžete omezit pomocí `stopAt`. Například `stopAt(distance(1))` načte jen přímého rodiče
každé vrácené entity. Výsledek se podobá výsledku omezení [`parents`](hierarchy.md#předci). Neposkytuje
však statistiky ani možnost vypsat sourozence předků entity. Použití je jednodušší, protože umístění
v hierarchii najdete přímo v načteném objektu entity.

Pokud uvedete vnořené omezení [`entityFetch`](#entity-fetch), informace o hierarchii budou obsahovat těla
nadřazených entit s požadovanými daty. Omezením [`attributeContent`](#obsah-atributů) uvnitř `entityFetch` můžete
načíst například atributy předků. Tělo některého předka se ale nemusí podařit načíst.
Argument popsaný v oddílu [chování rodičů v hierarchii](#chování-rodičů-v-hierarchii) určuje, jak v takovém
případě bude řetězec vypadat.

<Note type="info">

<NoteTitle toggles="true">

##### Kterou hierarchii databáze prochází u entit v různých rozsazích?
</NoteTitle>

Přímého rodiče čte evitaDB ze samotné entity, jeho předky pak z hierarchického indexu
[rozsahu](../filtering/constant.md#rozsah), do kterého entita patří. U entity v rozsahu bez hierarchického
indexu tedy vrátí jen přímého rodiče. Dotaz přes několik rozsahů zjišťuje umístění jednotlivých entit
v jejich vlastním rozsahu i bez kontejneru `inScope`. Pokud ale do `stopAt` vložíte omezení `node`,
jeho filtr se vyhodnotí v každém procházeném rozsahu. Pokud je podle atributu možné filtrovat jen v jednom rozsahu,
obalte příslušný filtr právě zde kontejnerem [`inScope`](../filtering/behavioral.md#v-rozsahu).

</Note>

Chcete-li načíst entitu se základními informacemi o hierarchii, použijte následující dotaz:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Načtení umístění kategorie v hierarchii](/documentation/user/en/query/requirements/examples/fetching/hierarchyContent.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity s umístěním v hierarchii
</NoteTitle>

Dotaz vrací následující hierarchii entity `Category`:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek načtení entity s hierarchickým umístěním](/documentation/user/en/query/requirements/examples/fetching/hierarchyContent.evitaql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek načtení entity s hierarchickým umístěním](/documentation/user/en/query/requirements/examples/fetching/hierarchyContent.rest.json.md)</MDInclude>

</LS>

Dotaz vrátí entitu `Category` s informacemi o jejím umístění v hierarchii až ke kořeni.

</Note>

Následující příklad načte produkt s referencí na kategorii. U této kategorie načte celý řetězec předků
až ke kořeni včetně atributů `code` a `name` jednotlivých kategorií:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Načtení hierarchie kategorie přes referenci produktu](/documentation/user/en/query/requirements/examples/fetching/hierarchyContentViaReference.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity s umístěním v hierarchii
</NoteTitle>

Dotaz vrací produkt s referencí na entitu `Category` včetně celého řetězce jejích předků:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek načtení entity s hierarchickým umístěním](/documentation/user/en/query/requirements/examples/fetching/hierarchyContentViaReference.evitaql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek načtení entity s hierarchickým umístěním](/documentation/user/en/query/requirements/examples/fetching/hierarchyContentViaReference.rest.json.md)</MDInclude>

</LS>

Příklad využívá požadavek [`referenceContent`](#obsah-referencí), který popisujeme v kapitole o referencích.

</Note>

</LS>

<LS to="g">

Pro přístup k informacím o hierarchickém umístění entity použijte pole `parentPrimaryKey` nebo `parents` (nebo obě).

Pole `parentPrimaryKey` vrací pouze primární klíč přímého rodiče entity. Pokud entita nemá žádného rodiče
(tj. je to kořenová entita), pole vrací `null`.

Pole `parents` zpřístupňuje řetězec nadřazených entit. Pro jednotlivé načtené předky můžete vybrat běžná pole
entity kromě samotného pole `parents`. Pokud neuvedete další argumenty, seznam obsahuje všechny předky
až ke kořeni hierarchie. Délku řetězce můžete omezit argumentem `stopAt`.
Například `stopAt: { distance: 1 }` načte jen přímého rodiče každé vrácené entity.
Argument přijímá omezení, která určují, u kterého uzlu má procházení hierarchie skončit.
Výsledek se podobá výsledku požadavku [`parents`](hierarchy.md#předci). Neposkytuje ale statistiky ani možnost
vypsat sourozence předků entity. Použití je jednodušší, protože umístění v hierarchii najdete přímo v načteném
objektu entity.

Tělo některého předka se nemusí podařit načíst. Pole `parents` ukončí řetězec pod prvním takovým předkem,
takže každá vrácená položka obsahuje požadované tělo. Pole `parentsComplete` vrátí celý řetězec
a takového předka v něm ponechá jako ukazatel bez těla. Nad ním pokračuje k dalším předkům.
Podrobnosti najdete v kapitole [chování rodičů v hierarchii](#chování-rodičů-v-hierarchii).

Chcete-li načíst entitu se základními informacemi o hierarchii, použijte následující dotaz:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Načtení umístění kategorie v hierarchii](/documentation/user/en/query/requirements/examples/fetching/hierarchyContent.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity s umístěním v hierarchii
</NoteTitle>

Dotaz vrací následující hierarchii entity `Category`:

<MDInclude sourceVariable="data.queryCategory.recordPage">[Výsledek načtení entity s hierarchickým umístěním](/documentation/user/en/query/requirements/examples/fetching/hierarchyContent.graphql.json.md)</MDInclude>

Dotaz vrátí entitu `Category` s informacemi o jejím umístění v hierarchii až ke kořeni.

</Note>

Následující příklad načte produkt s referencí na kategorii. U této kategorie načte celý řetězec předků
až ke kořeni včetně atributů `code` a `name` jednotlivých kategorií:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Načtení hierarchie kategorie přes referenci produktu](/documentation/user/en/query/requirements/examples/fetching/hierarchyContentViaReference.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity s umístěním v hierarchii
</NoteTitle>

Dotaz vrací produkt s referencí na entitu `Category` včetně celého řetězce jejích předků:

<MDInclude sourceVariable="data.queryProduct.recordPage">[Výsledek načtení entity s hierarchickým umístěním](/documentation/user/en/query/requirements/examples/fetching/hierarchyContentViaReference.graphql.json.md)</MDInclude>

Příklad využívá [pole s referencí na kategorii](#obsah-referencí), které popisujeme v kapitole o referencích.

</Note>

</LS>

<Note type="info">

<NoteTitle toggles="true">

##### Chování rodičů v hierarchii
</NoteTitle>

I když má entita v hierarchii uvedeného předka, jeho požadované tělo se někdy nepodaří načíst. Může k tomu
dojít ve třech případech:

- Nadřazená entita **nemá data v lokalizaci, podle které dotaz filtruje**. Například pokud si omezením
  [`entityLocaleEquals`](../filtering/locale.md#entity-locale-equals) vyžádáte strom v angličtině a jedna z nadřazených
  kategorií existuje jen v češtině.
- Nadřazenou entitu **někdo smazal**, ale entita pod ní stále odkazuje na její primární klíč.
- Primární klíč rodiče **nikdy nepatřil žádné entitě**. EvitaDB u primárního klíče rodiče nevynucuje referenční
  integritu, takže můžete vytvořit entitu s rodičem, kterého naindexujete až později.

Databáze prochází řetězec od přímého rodiče směrem ke kořeni. Pokud tělo některého předka nelze načíst,
<LS to="e,j,c">první volitelný argument požadavku `hierarchyContent`</LS><LS to="r">argument `parentsBehaviour`
požadavku `hierarchyContent`</LS><LS to="g">pole, které vyberete</LS> určuje,
jak bude databáze pokračovat:

- **MATCHING** ukončí řetězec těsně pod tímto předkem. Vynechá ho i se všemi jeho předky. Každá položka,
  kterou dostanete, tak obsahuje požadované tělo.
- **COMPLETE** vrátí každého předka. Pokud jeho tělo nelze načíst, vrátí ho jako ukazatel, který obsahuje jen
  primární klíč, a pokračuje výš. Nad předkem bez těla se tak může objevit předek **s** tělem.
  Váš kód s tím musí počítat.

Pokud někdo rodiče smazal nebo jeho primární klíč nikdy nepatřil žádné entitě, strom je v tomto místě
přerušený a evitaDB nad ním nemá co načíst. Režim `COMPLETE` ukončí řetězec ukazatelem bez těla.
Režim `MATCHING` ho ukončí těsně pod ním. Ukazatel ukazuje, že řetězec předků měl pokračovat za poslední
načtenou entitou. Tuto informaci režim `MATCHING` neposkytne.

Výchozí je režim `MATCHING`, takže stávající dotazy vracejí stejné výsledky jako před zavedením argumentu.
Režim `COMPLETE` použijte, když potřebujete i předky *nad* entitou, kterou nelze načíst. Například když
drobečková navigace musí sahat až ke kořeni, i když některý uzel nemá překlad. Počítejte se zobrazením ukazatelů bez těla.

Volba režimu má vliv jen tehdy, když **požadujete** těla nadřazených entit.
<LS to="e,j,c,r">`hierarchyContent()` bez vnořeného omezení `entityFetch`</LS><LS to="g">Výběr `parents` nebo
`parentsComplete` pouze s primárním klíčem</LS> nepožaduje žádné tělo nadřazené entity. Načtení těla
tedy nemůže selhat a oba režimy vrátí celý řetězec primárních klíčů předků, až ke kořeni nebo k místu,
kde je strom přerušený.

<LS to="e,j,c">

**Kombinace dvou požadavků `hierarchyContent`.** Dva požadavky `hierarchyContent` v jednom
`entityFetch` se sloučí do jednoho, který pokrývá oba původní požadavky. Zkratka `entityFetchAllContent()` už
obsahuje `hierarchyContent()` bez omezení, takže zápis
`entityFetchAllContentAnd(hierarchyContent(stopAt(distance(1))))` vytvoří právě takovou dvojici. Protože
neomezený požadavek je širší, **omezení `stopAt(distance(1))` se vynechá** a načte se celý řetězec předků.
Stejně tak požadavek [`attributeContentAll`](#všechny-atributy) pokryje vedle uvedený požadavek
`attributeContent("code")`. Pokud potřebujete rozsah omezit, vynechte zkratku pro načtení celého obsahu entity.

Při sloučení se režim načítání nadřazených entit zachová. Požadavek, který nepotřebuje tělo žádné nadřazené entity,
volbu režimu neovlivní. Výraz `entityFetchAllContentAnd(hierarchyContent(COMPLETE, entityFetch(attributeContentAll())))`
tedy načte celý řetězec. Pokud **oba** požadavky chtějí načíst těla předků a uvádějí různý režim,
dotaz selže. Totéž platí, pokud oba obsahují `stopAt` s různými omezeními. V těchto případech
žádný požadavek nepokrývá oba, takže evitaDB dvojici odmítne.

</LS>

<LS to="g">

V GraphQL má každý režim vlastní pole na objektu hierarchické entity:

- **`parents`** vrací řetězec podle režimu `MATCHING`. Název, typ i argumenty pole zůstávají stejné.
  Výsledkem jsou objekty entit a seznam nově končí u prvního předka, jehož tělo nelze načíst.
  Na tomto místě dříve mohl pokračovat položkami s pouhým primárním klíčem.
- **`parentsComplete`** vrací stejný řetězec v režimu `COMPLETE`. Každá položka je entita nebo ukazatel bez těla,
  takže pole vrací **sjednocení typů** nehierarchického objektu entity a ukazatele na rodiče s názvem odvozeným
  od kolekce. Pro entitu `Category` jsou to `NonHierarchicalCategory` a `CategoryCompleteParentPointer`.
  Pole z nich vybírejte pomocí inline fragmentů a typy rozlišujte podle `__typename`.

Obě pole přijímají argument `stopAt` ve stejné podobě jako dříve. Můžete vybrat obě pole najednou a server
data načte jen jednou. Argument `stopAt` však musí být v obou polích stejný. Server sjednotí výběry polí do
jednoho požadavku `hierarchyContent` a dvě různá omezení odmítne.

</LS>

<LS to="r">

V těle dotazu REST má požadavek `hierarchyContent` pro volbu režimu argument `parentsBehaviour`.
Přijímá výše popsané hodnoty `COMPLETE` a `MATCHING`. Podle zvolené hodnoty pak čtěte příslušnou
vlastnost vrácené entity:

- **`parentEntity`** vždy vrací řetězec v režimu `MATCHING`. Řetězec těl končí pod prvním předkem, jehož
  tělo nelze načíst. Název a význam vlastnosti zůstávají stejné. Pokud dotaz žádá těla nadřazených entit,
  řetězec nově obsahuje výhradně objekty s tělem. Pokud v `hierarchyContent` **žádné** tělo nepožadujete,
  načtení nemůže selhat a vlastnost obsahuje celý řetězec primárních klíčů. Schéma této vlastnosti je proto
  `oneOf` objektu entity a ukazatele bez těla pojmenovaného podle kolekce, tedy z objektů `Category`
  a `CategoryParentPointer` u entity `Category`. V jedné odpovědi se tyto dva tvary nemísí. Celý řetězec se skládá
  z položek stejného tvaru podle toho, co požadujete.
- **`parentEntityComplete`** vrací stejný řetězec v režimu `COMPLETE`. Schéma jeho prvků je `oneOf` objektu
  entity a ukazatele bez těla, tedy `Category` a `CategoryCompleteParentPointer`. Vlastnost je v odpovědi
  pouze tehdy, když řetězec obsahuje alespoň jeden takový ukazatel. Pokud lze načíst těla všech předků,
  oba řetězce jsou stejné a odpověď obsahuje pouze `parentEntity`.

  Každý řetězec se vnořuje přes vlastnost, ze které ho čtete, proto mají ukazatele různé typy.
  `CategoryParentPointer` obsahuje `parentEntity` a `CategoryCompleteParentPointer` obsahuje `parentEntityComplete`.
  Schémata obou ukazatelů jsou uzavřená (`additionalProperties: false`), takže každé `oneOf` je jednoznačné.
  Načtená entita obsahuje `version`, kterou schéma ukazatele nepřipouští. Ukazatel bez těla nemá `version`,
  `scope` ani údaje o lokalizaci, které schéma entity vyžaduje.

Pokud v režimu `MATCHING` nelze načíst tělo **přímého rodiče**, řetězec neobsahuje žádné položky
a vlastnost `parentEntity` **v odpovědi úplně chybí**. Stejně vypadá odpověď u kořenové entity bez rodiče.
Pokud potřebujete tyto dva případy rozlišit nebo chcete načíst i předky přímého rodiče, čtěte řetězec přes `parentEntityComplete`.

</LS>

</Note>

## Obsah cen

<LS to="e,j,c,r">

```evitaql-syntax
priceContent(
    argument:enum(NONE|RESPECTING_FILTER|ALL),
    argument:string*
)
```

<dl>
    <dt>argument:enum(NONE|RESPECTING_FILTER|ALL)</dt>
    <dd>
        Volitelný argument typu <LS to="e,j,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/PriceContentMode.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/PriceContentMode.cs</SourceClass></LS>
        určuje, zda se načtou všechny ceny entity, jen vybrané ceny, nebo žádné:

        - **NONE**: nenačte žádné ceny entity, ani když filtr obsahuje cenové omezení
        - **RESPECTING_FILTER**: načte jen ceny z ceníků vybraných filtrem
        - **ALL**: načte všechny ceny entity bez ohledu na cenové omezení ve filtru

    </dd>
    <dt>argument:string*</dt>
    <dd>
        jeden nebo více volitelných názvů ceníků. Společně s ceníky uvedenými v cenovém omezení filtru
        určují, ze kterých ceníků se načtou ceny entity.
    </dd>
</dl>

Požadavek `priceContent` (<LS to="e,j,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/PriceContent.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/PriceContent.cs</SourceClass></LS>)
načte informace o cenách entity.

V režimu `RESPECTING_FILTER` načte `priceContent` jen ceny vybrané omezením
[`priceInPriceLists`](../filtering/price.md#cena-v-ceníku). V režimu `NONE` nevrátí žádné ceny.
V režimu `ALL` vrátí všechny ceny entity bez ohledu na `priceInPriceLists` ve filtru. Toto omezení
však nadále rozhoduje o tom, zda se entita vůbec dostane do výsledku.

K ceníkům uvedeným v omezení `priceInPriceLists` můžete přidat další. Jejich názvy předejte jako řetězcové
argumenty požadavku `priceContent`. Tak můžete například zobrazit v uživatelském rozhraní neindexované ceny,
podle kterých se entity nedají filtrovat.

<LS to="r">

U entit se strategií zpracování vnitřních záznamů `LOWEST_PRICE` nebo `SUM` vrací evitaDB vlastnost
`multiplePricesForSaleAvailable`. Ta říká, zda mají prodejní ceny seskupené podle `innerRecordId` více
_různých_ hodnot. Při porovnání hodnot se řídí omezením [`priceType`](price.md#typ-ceny).
Pokud tedy existují například tři prodejní ceny se stejnou hodnotou, vlastnost vrátí `false`.
Uživatelské rozhraní tak může rozhodnout, zda zobrazit cenové rozpětí, nebo jedinou cenu, aniž by muselo
načítat všechny prodejní ceny.

</LS>

Chcete-li získat entitu s cenami, podle kterých filtrujete, použijte následující dotaz:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Načtení entity s cenami vybranými filtrem](/documentation/user/en/query/requirements/examples/fetching/priceContent.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity s vybranými cenami
</NoteTitle>

Dotaz vrací následující seznam cen entity `Product`:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené s jejími vybranými cenami](/documentation/user/en/query/requirements/examples/fetching/priceContent.evitaql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené s jejími vybranými cenami](/documentation/user/en/query/requirements/examples/fetching/priceContent.rest.json.md)</MDInclude>

</LS>

Dotaz vrátí ceny z ceníků *employee-basic-price* a *basic* vybraných filtrem. Stejný výsledek dostanete
pomocí zkratky [`priceContentRespectingFilter`](#ceny-podle-filtru).

</Note>

### Ceny podle filtru

```evitaql-syntax
priceContentRespectingFilter(
    argument:string*
)
```

<dl>
    <dt>argument:string*</dt>
    <dd>
        jeden nebo více volitelných názvů ceníků. Společně s ceníky uvedenými v cenovém omezení filtru
        určují, ze kterých ceníků se načtou ceny entity.
    </dd>
</dl>

Požadavek `priceContentRespectingFilter` (<LS to="e,j,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/PriceContent.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/PriceContent.cs</SourceClass></LS>)
načte informace o cenách entity. Ve výchozím nastavení načítá jen ceny vybrané
omezením [`priceInPriceLists`](../filtering/price.md#cena-v-ceníku).

K ceníkům uvedeným v omezení `priceInPriceLists` můžete přidat další. Jejich názvy předejte jako řetězcové
argumenty požadavku `priceContent`. Tak můžete například zobrazit v uživatelském rozhraní neindexované ceny,
podle kterých se entity nedají filtrovat.

Tento požadavek je pouze variantou obecného požadavku [`priceContent`](#obsah-cen).

Chcete-li získat entitu s cenami, podle kterých filtrujete, a *referenční* cenou navíc, použijte následující dotaz:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání entity s filtrovanými cenami a referenční cenou](/documentation/user/en/query/requirements/examples/fetching/priceContentRespectingFilter.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity s vybranými cenami a referenční cenou
</NoteTitle>

Dotaz vrací následující seznam cen entity `Product`:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené s jejími vybranými cenami a referenční cenou](/documentation/user/en/query/requirements/examples/fetching/priceContentRespectingFilter.evitaql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené s jejími vybranými cenami a referenční cenou](/documentation/user/en/query/requirements/examples/fetching/priceContentRespectingFilter.rest.json.md)</MDInclude>

</LS>

Dotaz vrátí ceny z ceníků *employee-basic-price* a *basic* vybraných filtrem a také cenu z ceníku *reference*,
který je uvedený v požadavku `priceContent`.

</Note>

### Všechny ceny

```evitaql-syntax
priceContentAll()
```

Požadavek `priceContentAll` (<LS to="e,j,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/PriceContent.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/PriceContent.cs</SourceClass></LS>)
načte všechny informace o cenách entity bez ohledu na filtrovací omezení dotazu.

Tento požadavek je pouze variantou obecného požadavku [`priceContent`](#obsah-cen).

Chcete-li získat entitu se všemi jejími cenami, použijte následující dotaz:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Načtení entity se všemi cenami](/documentation/user/en/query/requirements/examples/fetching/priceContentAll.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity se všemi cenami
</NoteTitle>

Dotaz vrací následující seznam cen entity `Product`:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené se všemi jejími cenami](/documentation/user/en/query/requirements/examples/fetching/priceContentAll.evitaql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené se všemi jejími cenami](/documentation/user/en/query/requirements/examples/fetching/priceContentAll.rest.json.md)</MDInclude>

</LS>

Požadavek `priceContentAll` vrátí přehled všech cen entity ve všech dostupných měnách, včetně cen z ceníků
*employee-basic-price* a *basic* vybraných filtrem.

</Note>

</LS>
<LS to="g">

Informace o cenách entity najdete v polích `priceForSale`,
`allPricesForSale`, `multiplePricesForSaleAvailable` a `prices`.
Každé má jiný účel a vrací různé informace.

Server může údaje v objektu ceny naformátovat pro zobrazení uživateli. Argumenty `formatted` a `withCurrency`
u příslušných polí určují, zda server naformátuje číselnou hodnotu podle lokalizace a zda přidá symbol měny.
Lokalizaci odvodí z kontextu dotazu, tedy z lokalizovaného unikátního atributu nebo z omezení
`entityLocaleEquals` ve filtru. Můžete ji také určit argumentem `locale` přímo u nadřazeného pole ceny.

### Prodejní ceny

Pole `priceForSale` vrací jeden objekt s prodejní cenou entity.
EvitaDB tuto cenu standardně [počítá podle omezení ve filtru](../filtering/price.md), konkrétně podle
`priceInPriceLists`, `priceInCurrency` a `priceValidIn`. To je obvyklý postup, protože stejná omezení
zároveň určují, které entity dotaz vrátí.

<SourceCodeTabs langSpecificTabOnly>

[Načtení entity s prodejní cenou](/documentation/user/en/query/requirements/examples/fetching/priceForSaleField.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity s prodejní cenou podle filtru
</NoteTitle>

Dotaz vrací následující prodejní cenu entity `Product`:

<MDInclude sourceVariable="data.queryProduct.recordPage">[Výsledek načtení entity s prodejní cenou](/documentation/user/en/query/requirements/examples/fetching/priceForSaleField.graphql.json.md)</MDInclude>

Prodejní cena odpovídá omezením ve filtru.

</Note>

Chcete-li vypočítat prodejní cenu bez filtrování entit podle cen, zadejte argumenty `priceLists`, `currency` a
`validIn`/`validNow` přímo u pole `priceForSale`. Oba způsoby můžete kombinovat.
Argumenty pole `priceForSale` pak při výpočtu ceny mají přednost před odpovídajícími omezeními filtru.
Entity tedy můžete filtrovat podle jiných cenových kritérií, než podle kterých se počítá vrácená prodejní cena.

<SourceCodeTabs langSpecificTabOnly>

[Načtení entity s prodejní cenou podle zadaných argumentů](/documentation/user/en/query/requirements/examples/fetching/priceForSaleFieldWithArguments.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity s prodejní cenou podle zadaných argumentů
</NoteTitle>

Dotaz vrací následující prodejní cenu entity `Product`:

<MDInclude sourceVariable="data.queryProduct.recordPage">[Výsledek načtení entity s prodejní cenou](/documentation/user/en/query/requirements/examples/fetching/priceForSaleFieldWithArguments.graphql.json.md)</MDInclude>

Prodejní cena odpovídá argumentům zadaným u pole.

</Note>

Pole `allPricesForSale` funguje podobně jako `priceForSale` a vrací všechny prodejní ceny entity seskupené
podle `innerRecordId`. Obvykle se hodí u hlavních produktů s variantami, kde se používá strategie zpracování
vnitřních záznamů `LOWEST_PRICE`. Hlavní produkt má ceny všech variant, takže můžete zobrazit prodejní cenu
každé varianty nebo cenové rozpětí. V režimu `NONE` pole vrátí nejvýše jednu skutečnou prodejní cenu.
Při zpracování `SUM` vrátí prodejní ceny pro každý `innerRecordId` stejně jako při `FIRST_OCCURRENCE`,
ale takové použití má omezený význam.

Seznam cen je seřazený od nejnižší po nejvyšší hodnotu podle zvoleného omezení [`priceType`](price.md#typ-ceny).

Jednodušší pole `multiplePricesForSaleAvailable` vrací logickou hodnotu podle toho, zda existuje více
_různých_ prodejních cen. Počet položek z `allPricesForSale` sám o sobě nerozhoduje.
Pole porovnává hodnoty podle omezení [`priceType`](price.md#typ-ceny). Pokud mají tři prodejní ceny stejnou hodnotu,
vrátí `false`, ačkoli `allPricesForSale` vrátí všechny tři. Rozhraní tak může zobrazit cenové rozpětí nebo jedinou cenu,
aniž by muselo načítat všechny prodejní ceny.

<SourceCodeTabs langSpecificTabOnly>

[Načtení entity se všemi prodejními cenami](/documentation/user/en/query/requirements/examples/fetching/allPricesForSaleField.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity se všemi prodejními cenami podle filtru
</NoteTitle>

Dotaz vrací následující prodejní ceny entity `Product`:

<MDInclude sourceVariable="data.queryProduct.recordPage">[Výsledek načtení entity se všemi prodejními cenami](/documentation/user/en/query/requirements/examples/fetching/allPricesForSaleField.graphql.json.md)</MDInclude>

Dotaz vrátí prodejní cenu odpovídající filtru, všechny ostatní prodejní ceny a příznak, že je k dispozici
více prodejních cen.

</Note>

</LS>
<LS to="g,r">

### Rozpětí prodejních cen

Při výpisu kategorií nebo zobrazení karet hlavních produktů se vedle prodejní ceny často hodí ukázat rozpětí
cen variant, například _„iPad 10 – od 479 do 528 €“_. Klient kvůli tomu nemusí procházet stránky výsledků
`allPricesForSale` a určovat si hranice sám. Pole `priceForSaleMin` a `priceForSaleMax` vracejí obě hranice přímo.
Pro výpočet obou mezí platí stejná omezení měny, platnosti a ceníku jako pro `priceForSale`, takže všechny
tři hodnoty lze přímo porovnat.

Význam hodnot závisí na strategii [zpracování vnitřních záznamů](../filtering/price.md#výběr-prodejní-ceny-v-kostce)
entity:

- **`NONE`** – `priceForSaleMin == priceForSaleMax == priceForSale` (jedna možná prodejní cena).
- **`LOWEST_PRICE`** – `priceForSaleMin == priceForSale` (nejnižší z prodejních cen jednotlivých vnitřních
  záznamů). Pole `priceForSaleMax` obsahuje nejvyšší z nich.
- **`SUM`** – `priceForSaleMin` a `priceForSaleMax` jsou nejnižší a nejvyšší dílčí ceny jednotlivých
  vnitřních záznamů. Hodnota `priceForSale` je součtem všech dílčích cen.

Meze využívají stejný výpočet jako `priceForSale`. Načíst u jedné entity všechna tři pole tedy stojí
stejně jako načíst jen `priceForSale`.

</LS>
<LS to="g">

Obě pole přijímají stejné argumenty (`priceLists`, `currency`, `validIn`, `validNow`, `locale`) jako `priceForSale`.
Pokud argumenty neuvedete, použijí se cenová omezení dotazu.

<SourceCodeTabs langSpecificTabOnly>

[Načtení entity s prodejní cenou a cenovým rozpětím variant](/documentation/user/en/query/requirements/examples/fetching/priceForSaleRangeField.graphql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity s rozpětím prodejních cen

</NoteTitle>

Dotaz vrací prodejní cenu spolu s nejnižší a nejvyšší cenou variant:

<MDInclude sourceVariable="data.queryProduct.recordPage">[Výsledek načtení entity s rozpětím prodejních cen](/documentation/user/en/query/requirements/examples/fetching/priceForSaleRangeField.graphql.json.md)</MDInclude>

Meze odpovídají nejnižší a nejvyšší ceně mezi variantami. Pole `priceForSale` obsahuje vypočtenou
prodejní cenu hlavní entity.

</Note>

</LS>
<LS to="r">

EvitaDB vrátí obě pole spolu s `priceForSale`, pokud načtení entity zahrnuje požadavek `priceContent`
(například `priceContentRespectingFilter`). Meze se počítají podle cenových omezení v klauzuli `filterBy`.

<SourceCodeTabs langSpecificTabOnly>

[Načtení entity s prodejní cenou a cenovým rozpětím variant](/documentation/user/en/query/requirements/examples/fetching/priceForSaleRangeField.rest)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity s rozpětím prodejních cen

</NoteTitle>

Odpověď obsahuje nejnižší a nejvyšší cenu variant na stejné úrovni jako vlastní prodejní cenu
v poli `priceForSale`:

<MDInclude sourceVariable="recordPage">[Výsledek načtení entity s rozpětím prodejních cen](/documentation/user/en/query/requirements/examples/fetching/priceForSaleRangeField.rest.json.md)</MDInclude>

Meze odpovídají nejnižší a nejvyšší ceně mezi variantami. Pole `priceForSale` obsahuje vypočtenou
prodejní cenu hlavní entity.

</Note>

</LS>
<LS to="g">

### Doprovodné ceny

Vedle konkrétní [prodejní ceny](#prodejní-ceny) můžete potřebovat i doprovodné ceny. Například referenční cena
slouží jen k porovnání a obvykle je vyšší než prodejní cena.
Výpočet je složitější při různých strategiích zpracování vnitřních záznamů
([LOWEST_PRICE, SUM](https://evitadb.io/documentation/query/filtering/price#price-for-sale-selection-in-a-nutshell)).
V takových případech musí doprovodné ceny odpovídat prodejním cenám jednotlivých vnitřních záznamů. Mohou
vycházet z indexovaných i neindexovaných ceníků a řídí se stejnými [pravidly výpočtu](/documentation/user/en/deep-dive/price-for-sale-calculation.md)
jako prodejní cena. Do výpočtu vstupují jen entity, které se podílejí na výpočtu prodejní ceny.

Pro výpočet doprovodných cen použijte pole `accompanyingPrice` uvnitř `priceForSale` nebo `allPricesForSale`.
Doprovodná cena se tak vždy vztahuje k nadřazené prodejní ceně, i když pro ni zadáte vlastní argumenty.
Jediný argument `priceLists` určuje, ze kterých ceníků se doprovodná cena vypočítá. Jejich prioritu
určuje pořadí stejně jako u polí `priceForSale` a `allPricesForSale`.
Ostatní parametry se přebírají z požadavku na nadřazenou prodejní cenu.

Pokud počítáte více doprovodných cen najednou, rozlište je názvem.

Následující dotaz počítá prodejní cenu i odpovídající referenční cenu.

V příkladu vypočítáme dvě různé doprovodné ceny:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad dotazu pro výpočet různých doprovodných cen](/documentation/user/en/query/requirements/examples/fetching/accompanying-price-content.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledky výpočtu různých doprovodných cen

</NoteTitle>

V příkladu má produkt pro výpočet prodejní ceny nastavenou strategii zpracování vnitřních záznamů `LOWEST_PRICE`.
Zároveň jsme požadovali dvě doprovodné ceny.

1. U první jsme neuvedli název ani ceníky, takže se vypočítá pod názvem `default` podle ceníků v pořadí z požadavku `defaultAccompanyingPriceLists`.
2. Druhá má název `special` a vychází z ceníků `employee-basic-price` a `b2b-basic-price`.

Dotaz vrátí tyto ceny:

<MDInclude sourceVariable="data.queryProduct.recordPage">[Výsledky výpočtu různých doprovodných cen](/documentation/user/en/query/requirements/examples/fetching/accompanying-price-content.graphql.json.md)</MDInclude>

Při strategii `LOWEST_PRICE` evitaDB spočítá prodejní cenu zvlášť pro každý vnitřní záznam produktu
a vybere nejnižší. Doprovodné ceny potom vypočítá jen z cen stejného vnitřního záznamu, ze kterého
pochází vybraná prodejní cena.

Při strategii `SUM` by evitaDB počítala doprovodné ceny jen z cen vnitřních záznamů, které vstoupily do
výpočtu prodejní ceny. Pokud by tedy některý záznam měl cenu v ceníku použitém pro `default` nebo `special`,
ale neměl odpovídající prodejní cenu, jeho cena by se do součtu `default` ani `special` nezapočítala.

</Note>

Další dotaz navíc počítá všechny prodejní ceny vnitřních záznamů a jejich referenční ceny:

<SourceCodeTabs langSpecificTabOnly>

[Načtení entity se všemi prodejními a referenčními cenami](/documentation/user/en/query/requirements/examples/fetching/allPricesForSaleFieldWithReferencePrices.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity s prodejními a referenčními cenami
</NoteTitle>

Dotaz vrací všechny prodejní a referenční ceny entity `Product`:

<MDInclude sourceVariable="data.queryProduct.recordPage">[Výsledek načtení entity s prodejními a referenčními cenami](/documentation/user/en/query/requirements/examples/fetching/allPricesForSaleFieldWithReferencePrices.graphql.json.md)</MDInclude>

Výsledek zahrnuje prodejní ceny i referenční ceny vypočtené podle zadaných argumentů.

</Note>

### Ceny

Pole `prices` vrací všechny ceny entity, indexované i neindexované.

<SourceCodeTabs langSpecificTabOnly>

[Získání entity se všemi cenami](/documentation/user/en/query/requirements/examples/fetching/pricesField.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity se všemi cenami
</NoteTitle>

Dotaz vrací následující seznam všech cen entity `Product`:

<MDInclude sourceVariable="data.queryProduct.recordPage">[Výsledek entity načtené se všemi jejími cenami](/documentation/user/en/query/requirements/examples/fetching/pricesField.graphql.json.md)</MDInclude>

Výsledkem je seznam cen.

</Note>

Pokud potřebujete jen některé ceny, můžete výsledek omezit argumenty `priceLists` a `currency`.
Pole nepřebírá hodnoty z omezení filtru dotazu, abyste mohli i u filtrovaného dotazu načíst úplný seznam cen.

<SourceCodeTabs langSpecificTabOnly>

[Načtení entity s filtrovaným seznamem cen](/documentation/user/en/query/requirements/examples/fetching/pricesFieldFiltered.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity s filtrovaným seznamem cen
</NoteTitle>

Dotaz vrací následující ceny entity `Product` vybrané podle argumentů:

<MDInclude sourceVariable="data.queryProduct.recordPage">[Výsledek načtení entity s filtrovaným seznamem cen](/documentation/user/en/query/requirements/examples/fetching/pricesFieldFiltered.graphql.json.md)</MDInclude>

Ve výsledku jsou pouze ceny odpovídající zadanému ceníku a měně.

</Note>

</LS>

## Obsah referencí

<LS to="e,j,c,r">

```evitaql-syntax
referenceContent(
    argument:enum(ANY|EXISTING)?,
    argument:string+,
    filterConstraint:filterBy?,
    orderConstraint:orderBy?,
    requireConstraint:entityFetch?,
    requireConstraint:entityGroupFetch?,
    requireConstraint:(page|strip)?
)
```

<dl>
    <dt>argument:enum(ANY|EXISTING)?</dt>
    <dd>
        <p>**Výchozí:** `ANY`</p>

        <p>
        volitelný argument. V režimu `EXISTING` se ze spravovaných referencí vrátí jen ty, které odkazují na
        existující entity. Výchozí režim `ANY` vrací všechny reference entity bez ohledu na to, zda odkazují
        na existující entity (viz [chování spravovaných referencí](#chování-spravovaných-referencí)).
        </p>
    </dd>
    <dt>argument:string+</dt>
    <dd>
        jeden nebo více názvů referencí, které se mají pro entitu načíst. Pokud uvedete více názvů,
        příslušná omezení v témže kontejneru `referenceContent` platí pro všechny uvedené reference.
        Pokud názvy nevyberete, načtou se všechny reference a příslušná omezení ve stejném kontejneru
        `referenceContent` pro ně budou platit také.
    </dd>
    <dt>filterConstraint:filterBy?</dt>
    <dd>
        <p>
        volitelné omezení filtruje načítané reference podle jejich atributů. Pokud chcete filtrovat
        podle vlastností referencované entity, použijte omezení
        [`entityHaving`](../filtering/references.md#entity-having).
        </p>
        <p>
        Databáze vyhodnocuje filtr pro každou referenci každé vrácené entity zvlášť a nepotřebuje k tomu index.
        Podrobnosti najdete v oddílu [filtrování referencí](#filtrování-referencí).
        </p>
        <p>
        Samostatné [`entityLocaleEquals`](../filtering/locale.md#entity-locale-equals) v tomto filtru testuje lokalizaci
        entity, která reference vlastní. Pokud vlastník v dané lokalizaci nemá data, nevrátí se žádné jeho reference.
        Pokud data má, zůstanou i reference na entity, které data v této lokalizaci nemají. Chcete-li filtrovat
        podle lokalizace referencované entity, vnořte omezení do `entityHaving`.
        </p>
        <p>
        Pro těla referencovaných entit i jejich řazení platí lokalizace určená v `entityHaving` tohoto filtru,
        pokud toto omezení není vnořené v `or`, `not` nebo `inScope`. Pro těla skupin a jejich řazení obdobně
        platí lokalizace z `groupHaving`. Pokud úroveň vlastní lokalizaci neurčuje, přebírá lokalizaci z filtru
        reference, a pokud chybí i tam, z entity vlastníka. Při načítání každého těla můžete také
        požadavkem [`dataInLocales`](#data-v-lokalizacích) určit, která lokalizovaná data se načtou.
        </p>
    </dd>
    <dt>orderConstraint:orderBy?</dt>
    <dd>
        volitelné omezení řadí načtené reference podle jejich atributů. Pokud chcete řadit podle vlastností
        referencované entity, použijte omezení [`entityProperty`](../ordering/reference.md#entity-property).
    </dd>
    <dt>requireConstraint:entityFetch?</dt>
    <dd>
        volitelné omezení načte tělo referencované entity. Omezení `entityFetch` může obsahovat vnořený
        `referenceContent` s dalším omezením `entityFetch` / `entityGroupFetch` a načítat tak graf entit
        do libovolné hloubky.
    </dd>
    <dt>requireConstraint:entityGroupFetch?</dt>
    <dd>
        volitelné omezení načte tělo entity představující skupinu referencí. Omezení `entityGroupFetch` může obsahovat
        vnořený `referenceContent` s dalším omezením `entityFetch` / `entityGroupFetch` a načítat tak graf entit
        do libovolné hloubky.
    </dd>
    <dt>requireConstraint:(page|strip)?</dt>
    <dd>
        volitelné omezení počtu vrácených referencí. Pomocí `page` můžete reference stránkovat, pomocí `strip`
        můžete zadat posun od začátku seznamu a maximální počet vrácených referencí.
    </dd>
</dl>

Prázdný seznam předaný tovární metodě v Javě nebo navázaný na parametr v evitaQL vybere **všechny reference**.
V Javě má stejný význam pole s hodnotou null. V evitaQL navažte na parametr výslovně prázdný seznam.
Pokud na jediný parametr seznamu navážete null, vznikne syntaktická chyba. Pokud nepotřebujete vybírat konkrétní
reference, použijte `referenceContentAll()`. Tovární metoda v Javě i evitaQL odmítnou položky s názvem null.
Odmítnou i hodnotu null zadanou jako samostatný název reference. Zápis `referenceContent()` je syntakticky neplatný.

Požadavek `referenceContent` (<LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/ReferenceContent.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/ReferenceContent.cs</SourceClass></LS>)
načte informace o referencích entity na jiné entity, ať už je spravuje evitaDB, nebo externí systém.
Varianta `referenceContent` vynechává atributy nastavené přímo na referenci. Pokud je potřebujete,
použijte [`referenceContentWithAttributes`](#reference-s-atributy).

</LS>
<LS to="g">

V polích pro reference najdete informace o odkazech na jiné entity, ať už je spravuje evitaDB, nebo externí
systém. EvitaDB tato pole vytváří dynamicky podle schémat referencí. Z objektu entity k nim přistupujete
pod názvy uvedenými ve schématu. Struktura každého objektu reference se může podle schématu mírně lišit.

</LS>

Chcete-li načíst entitu s referencemi na kategorie a značku, použijte následující dotaz:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání referencí na kategorii a značku entity](/documentation/user/en/query/requirements/examples/fetching/referenceContent.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity s referencemi na kategorie a značku
</NoteTitle>

Vrácená entita `Product` bude obsahovat primární klíče všech kategorií a značky, na které odkazuje:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené s referencemi na kategorii a značku](/documentation/user/en/query/requirements/examples/fetching/referenceContent.evitaql.json.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.recordPage">[Výsledek entity načtené s referencemi na kategorii a značku](/documentation/user/en/query/requirements/examples/fetching/referenceContent.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené s referencemi na kategorii a značku](/documentation/user/en/query/requirements/examples/fetching/referenceContent.rest.json.md)</MDInclude>

</LS>

</Note>

#### Načítání referencovaných entit a jejich skupin

Vedle primárních klíčů můžete načíst i těla referencovaných entit a skupin, na které reference odkazují.
To se hodí například u parametrů produktu:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání hodnot parametrů entity](/documentation/user/en/query/requirements/examples/fetching/referenceContentBodies.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity s těly referencovaných parametrů a skupin
</NoteTitle>

Vrácená entita `Product` bude obsahovat seznam všech kódů parametrů, na které odkazuje, a kód skupiny,
do které každý parametr patří:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené s těly referencovaných parametrů a skupin](/documentation/user/en/query/requirements/examples/fetching/referenceContentBodies.evitaql.json.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.recordPage">[Výsledek entity načtené s těly referencovaných parametrů a skupin](/documentation/user/en/query/requirements/examples/fetching/referenceContentBodies.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené s těly referencovaných parametrů a skupin](/documentation/user/en/query/requirements/examples/fetching/referenceContentBodies.rest.json.md)</MDInclude>

</LS>

V příkladu načítáme jen atribut *code* každé referencované entity a skupiny. Můžete si vyžádat i další data,
například asociovaná data, ceny, hierarchii nebo vnořené reference.

</Note>

Následující příklad načte produkt s jeho skupinami, u každé skupiny její štítky a u každého štítku jeho kategorii.
Dotaz tak prochází čtyři úrovně souvisejících entit, od produktu přes skupinu a štítek až po kategorii štítku:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Načtení skupin entity a jejich štítků](/documentation/user/en/query/requirements/examples/fetching/referenceContentNested.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity se skupinami, štítky a kategoriemi štítků
</NoteTitle>

Entita `Product` bude obsahovat seznam všech skupin, na které odkazuje, u každé skupiny seznam jejích štítků
a u každého štítku jeho přiřazení ke kategorii:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek načtení entity se skupinami, štítky a kategoriemi štítků](/documentation/user/en/query/requirements/examples/fetching/referenceContentNested.evitaql.json.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.recordPage">[Výsledek načtení entity se skupinami, štítky a kategoriemi štítků](/documentation/user/en/query/requirements/examples/fetching/referenceContentNested.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek načtení entity se skupinami, štítky a kategoriemi štítků](/documentation/user/en/query/requirements/examples/fetching/referenceContentNested.rest.json.md)</MDInclude>

</LS>

Kategorii štítku evitaDB nespravuje, proto vrátí jen její primární klíč.

</Note>

<LS to="g">

#### Načítání atributů referencí

Kromě těl referencovaných entit můžete načíst atributy nastavené přímo na referenci. Všechny atributy
dané reference najdete v poli `attributes`, podobně jako u entity.

Následující dotaz načte produkt s referencemi na hodnoty parametrů a ukáže, které vazby určují konkrétní variantu
produktu a které hodnoty jsou jen informativní:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání entity s referencemi a jejich atributy](/documentation/user/en/query/requirements/examples/fetching/referenceContentWithAttributes.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity s referencemi na parametry a atributy referencí
</NoteTitle>

Dotaz vrátí entitu `Product` s referencemi na hodnoty parametrů. Každá reference obsahuje typ vztahu mezi
produktem a danou hodnotou:

<LS to="g">

<MDInclude sourceVariable="data.queryProduct.recordPage">[Výsledek entity načtené se všemi referencemi](/documentation/user/en/query/requirements/examples/fetching/referenceContentWithAttributes.graphql.json.md)</MDInclude>

</LS>

Hodnoty parametrů *cellular-true*, *display-size-10-2*, *ram-memory-4*, *rom-memory-256* a *color-yellow*
určují variantu produktu. Ostatní parametry popisují další vlastnosti produktu.

</Note>

</LS>

<LS to="e,j,c,r">

#### Chování spravovaných referencí

EvitaDB slouží jako sekundární databáze pro rychlé čtení, a proto u referencí nevynucuje omezení cizích klíčů.
Reference mohou odkazovat na entity, které v evitaDB zatím nejsou, například proto, že je naindexujete až
později. Pokud klient s takovými odkazy obtížně pracuje, můžete je při načítání vynechat. Nastavíte-li první
volitelný argument omezení `referenceContent` na `EXISTING`, evitaDB vrátí jen reference na existující entity.

Dodatečné filtrování stojí čas, proto ho evitaDB ve výchozím nastavení neprovádí. Pokud entitu načítáte
kvůli úpravě, může se hodit vidět všechny reference, včetně těch na neexistující entity. Vyhnete se tak
zbytečným mutacím typu upsert.

</LS>

#### Filtrování referencí

Pokud má entita mnoho referencí a potřebujete jen některé, vyberte je filtračním omezením.

<Note type="info">

Filtr <LS to="e,j,r,c">v `referenceContent`</LS>
<LS to="g">na referenčních polích</LS>
se přímo vztahuje na atributy dané reference, takže omezení
[`referenceHaving`](../filtering/references.md#reference-having) nepotřebujete. Omezení pro atributy referencované
entity vložte do kontejneru [`entityHaving`](../filtering/references.md#entity-having).

</Note>

Pokud má produkt mnoho parametrů, na stránce s detailem možná potřebujete jen ty ze skupin, které mají
atribut *isVisibleInDetail* nastavený na *TRUE*. Načtete je následujícím dotazem:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání hodnot parametrů entity viditelných na detailu](/documentation/user/en/query/requirements/examples/fetching/referenceContentFilter.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity s parametry ze skupin viditelných v detailu
</NoteTitle>

Vrácená entita `Product` bude obsahovat seznam všech kódů parametrů, na které odkazuje, a kód skupiny,
do které každý parametr patří:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené s těly referencovaných parametrů patřících do skupiny viditelné na detailu](/documentation/user/en/query/requirements/examples/fetching/referenceContentFilter.evitaql.json.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.recordPage">[Výsledek entity načtené s těly referencovaných parametrů patřících do skupiny viditelné na detailu](/documentation/user/en/query/requirements/examples/fetching/referenceContentFilter.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené s těly referencovaných parametrů patřících do skupiny viditelné na detailu](/documentation/user/en/query/requirements/examples/fetching/referenceContentFilter.rest.json.md)</MDInclude>

</LS>

Dotaz vrátí jen parametry ze skupin, které mají *isVisibleInDetail* nastavené na *TRUE*.

</Note>

<LS to="e,j,c">

U každé vrácené entity vyhodnocuje evitaDB filtr pro každou referenci zvlášť, podle dat reference a podle rozsahu
a lokalizací entity, která ji vlastní. Databáze přitom nepoužívá index, takže filtr pracuje stejně bez ohledu
na možnosti hlavního dotazu dané schématem:

- Atribut reference použitý ve filtru nemusí být [filtrovatelný ani unikátní](../../use/data-model.md#atributy-unikátní-filtrovatelné-řaditelné-lokalizované).
- Reference nepotřebuje index v rozsahu vlastníka ani v žádném jiném rozsahu.
- Komponenty `REFERENCED_ENTITY` a `REFERENCED_GROUP_ENTITY` nemusí být indexované, aby omezení
  `entityHaving` a `groupHaving` fungovala.

<Note type="info">

<NoteTitle toggles="true">

##### Jaká omezení může filtr obsahovat?
</NoteTitle>

Filtr může kombinovat kontejnery [`and`](../filtering/logical.md#and), [`or`](../filtering/logical.md#or) a
[`not`](../filtering/logical.md#not), kontejner `inScope`, omezení podle atributů,
[`entityPrimaryKeyInSet`](../filtering/constant.md#primární-klíč-entity-v-množině),
[`entityLocaleEquals`](../filtering/locale.md#entity-locale-equals), [`entityHaving`](../filtering/references.md#entity-having),
`groupHaving` a jedno omezení [`scope`](../filtering/constant.md#rozsah) přímo v kontejneru `filterBy` nebo
v jeho kořenovém `and`. Jiná omezení nemají pro jednotlivou referenci význam. EvitaDB takový dotaz odmítne
s výjimkou `EvitaInvalidUsageException`, která uvede omezení a referenci. Odmítne i `scope` vnořené v jiném
kontejneru, druhé omezení `scope`, atribut, který reference nedefinuje, nebo interval `attributeBetween`, jehož
dolní mez je větší než horní. Všechny tyto případy odmítne i tehdy, když vrácené entity žádné reference
k filtrování nemají.

Omezení `entityHaving` a `groupHaving` načítají referencovanou entitu a entitu skupiny. EvitaDB proto musí
spravovat jejich typy, jinak dotaz odmítne. Filtr mimo kontejner `inScope` platí pro reference entit ve všech
rozsazích dotazu. Část filtru můžete vložit do [`inScope`](../filtering/behavioral.md#v-rozsahu), aby platila
jen pro reference entit v daném rozsahu. Filtr se vyhodnocuje přímo nad načtenými referencemi a nepotřebuje
index referencí ani jejich atributů v rozsahu vlastníka. Omezení `entityHaving` ale hledá referencované entity
ve všech rozsazích, ve kterých dotaz hledá vlastníky referencí. Pokud je podle atributu možné filtrovat jen
v jednom rozsahu, evitaDB omezení `entityHaving` odmítne, ledaže tento rozsah uvedete uvnitř v omezení
`scope` nebo celé omezení vložíte do `inScope`. V prvním případě se referencované entity hledají v zadaném
rozsahu pro vlastníky ze všech rozsahů. Ve druhém se filtr použije jen na reference vlastníků ze zadaného
rozsahu. Reference, které nejsou indexované ve všech dotazovaných rozsazích, můžete řadit jen uvnitř
řadicího kontejneru [`inScope`](../ordering/behavioral.md#in-scope).

Omezení `entityFetch` načítá referencované entity v rozsahu určeném omezením [`scope`](../filtering/constant.md#rozsah)
v `entityHaving`, které není vnořené v `or`, `not` ani `inScope`. Omezení `entityGroupFetch` obdobně načítá
skupiny v rozsahu `scope` určeném takovým `groupHaving`. Jinak se entity načítají ve všech rozsazích,
v nichž může reference projít filtrem. Patří sem rozsahy uvedené ve vnořených omezeních `entityHaving`
nebo `groupHaving`. Pro větve bez uvedeného rozsahu platí rozsahy, ve kterých se načítají vlastníci referencí.
Výraz `or(entityHaving(and(scope(ARCHIVED), …)), attributeEquals("rank", 1))` proto načte referencované entity
jak z rozsahu archivovaných entit, tak z rozsahů jejich vlastníků. Pokud filtr na dané úrovni neuvádí žádný
rozsah, použijí se rozsahy vlastníků. Vnořený `referenceContent` v `entityFetch` nebo `entityGroupFetch` filtruje
reference načtených entit. Jeho `inScope` proto může uvést rozsahy, ze kterých se tyto entity načítají, i když
je hlavní dotaz nevyžaduje, a rozsah, který vlastní filtr uvádí přímo na nejvyšší úrovni nebo uvnitř svého
`entityHaving`. EvitaDB odmítne jakýkoli jiný rozsah, i když se k filtru nakonec nedostane žádná reference.

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Jak se porovnávají atributy referencí a jak se určuje lokalizace?
</NoteTitle>

EvitaDB porovnává atributy referencí stejně jako index. U desetinných čísel vychází z počtu desetinných míst
ve schématu atributu, řetězce a datumy porovnává v normalizované podobě a lokalizované řetězce podle kolace
dané lokalizace. U pole stačí, aby odpovídal některý prvek. U rozsahového atributu rozhoduje překryv s hledaným rozsahem.

Lokalizovaný atribut reference se čte v lokalizaci určené filtrem reference. Lokalizace uvnitř `entityHaving`
a `groupHaving` patří referencované entitě, respektive skupině. Na jedné úrovni můžete stejné omezení
`entityLocaleEquals` zopakovat, ale různá omezení tohoto typu evitaDB odmítne.

Pokud filtr reference lokalizaci neurčuje, přebírá ji z bezprostředně nadřazeného těla vlastníka.
Lokalizace vnořené entity nebo skupiny neurčuje lokalizaci atributů samotné reference. Pokud lokalizaci nelze
určit, evitaDB dotaz odmítne, ledaže je atribut unikátní napříč všemi lokalizacemi.

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Co se stane s referencemi na chybějící entity nebo skupiny?
</NoteTitle>

Pokud má `referenceContent` filtr, vrátí jen reference na entity, které existují v rozsazích dotazu nebo
v rozsahu uvedeném ve filtru. Pokud má typ entity lokalizovaná data, musí entita existovat i v požadované
lokalizaci. Reference na chybějící entitu se nevrátí.
Pokud skupina neexistuje nebo ji někdo odstranil, reference nemá skupinu a omezení `groupHaving` nesplní.

</Note>

</LS>

#### Řazení referencí

Ve výchozím nastavení řadí evitaDB reference podle primárního klíče referencované entity. Pokud je chcete
seřadit podle atributu samotné reference nebo podle vlastnosti referencované entity, použijte omezení řazení
uvnitř požadavku `referenceContent`.

Každé omezení v `orderBy` seřadí reference, pro které má hodnotu. Pokud atribut reference chybí,
referencovaná entita či skupina nemá příslušnou vlastnost nebo atribut `Predecessor` /
`ReferencedEntityPredecessor` neurčuje pozici v řetězci, použije se další omezení řazení.
Zbývající reference budou na konci ve vzestupném pořadí podle primárních klíčů referencovaných entit.

Řazení [`inScope`](../ordering/behavioral.md#in-scope) platí pro reference vlastníků v uvedeném rozsahu.
U ostatních se použije další omezení ve stejném `orderBy`, případně výchozí vzestupné řazení podle
primárního klíče referencované entity. Pokud kombinujete `entityGroupProperty` a `entityProperty`, uveďte
`entityGroupProperty` první a obě omezení vložte do stejného kontejneru `inScope`, nebo je obě ponechte mimo něj.

<Note type="info">

Řazení <LS to="e,j,r,c">v `referenceContent`</LS>
<LS to="g">v poli reference</LS> přímo používá atributy dané reference, takže nemusíte uvádět omezení
[`referenceProperty`](../ordering/reference.md#reference-property). Pokud chcete řadit podle atributů
referencované entity, vložte omezení do kontejneru
[`entityProperty`](../ordering/reference.md#entity-property).

</Note>

Následující dotaz seřadí parametry podle názvu v angličtině:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání hodnot parametrů entity seřazených podle názvu](/documentation/user/en/query/requirements/examples/fetching/referenceContentOrder.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity s referencovanými parametry seřazenými podle názvu
</NoteTitle>

Vrácená entita `Product` bude obsahovat seznam všech parametrů v očekávaném pořadí:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené s referencovaným parametrem seřazeným podle názvu](/documentation/user/en/query/requirements/examples/fetching/referenceContentOrder.evitaql.json.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.recordPage">[Výsledek entity načtené s referencovaným parametrem seřazeným podle názvu](/documentation/user/en/query/requirements/examples/fetching/referenceContentOrder.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené s referencovaným parametrem seřazeným podle názvu](/documentation/user/en/query/requirements/examples/fetching/referenceContentOrder.rest.json.md)</MDInclude>

</LS>

</Note>

#### Stránkování a omezení počtu referencí

Ve výchozím nastavení vrací evitaDB s entitou všechny reference požadovaného názvu. Pokud jich může být hodně,
můžete omezit jejich počet přidáním [`page`](paging.md#stránka) nebo [`strip`](paging.md#výřez) jako posledního
omezení v kontejneru `referenceContent`. Získáte tak jen požadovanou stránku nebo výřez.
Stránkování můžete podle potřeby kombinovat s omezeními `filterBy` a `orderBy`.

<Note type="info">

Dotazy budou rychlejší, když načtete jen potřebná data. Při komunikaci klienta se serverem přes síť se počítá
každý bajt. Pokud tedy potřebujete zjistit jen to, zda existují reference určitého typu, použijte
`strip` s `limit: 0` nebo `page` s `size: 0`. Načtete jen počet referencí bez jejich dat.

</Note>

Následující dotaz zjistí, zda má produkt nějaký parametr:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání počtu hodnot parametrů entity bez jejich načtení](/documentation/user/en/query/requirements/examples/fetching/referenceContentPageEmpty.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity pouze s počtem parametrů
</NoteTitle>

U entity `Product` dotaz vrátí jen celkový počet hodnot parametrů bez jejich dat:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené pouze s počtem parametrů](/documentation/user/en/query/requirements/examples/fetching/referenceContentPageEmpty.evitaql.json.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.recordPage">[Výsledek entity načtené pouze s počtem parametrů](/documentation/user/en/query/requirements/examples/fetching/referenceContentPageEmpty.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené pouze s počtem parametrů](/documentation/user/en/query/requirements/examples/fetching/referenceContentPageEmpty.rest.json.md)</MDInclude>

</LS>

</Note>

Pokud může mít produkt hodně hodnot parametrů, omezte jejich počet na tolik, kolik klient zvládne zpracovat
nebo zobrazit. Pomocí omezení `orderBy` můžete nejdůležitější hodnoty zobrazit jako první:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Načtení prvních tří parametrů entity a jejich celkového počtu](/documentation/user/en/query/requirements/examples/fetching/referenceContentPage.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity s prvními třemi parametry
</NoteTitle>

U entity `Product` dotaz vrátí nejvýše tři parametry a celkový počet hodnot parametrů:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek načtení entity s prvními třemi parametry](/documentation/user/en/query/requirements/examples/fetching/referenceContentPage.evitaql.json.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.recordPage">[Výsledek načtení entity s prvními třemi parametry](/documentation/user/en/query/requirements/examples/fetching/referenceContentPage.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek načtení entity s prvními třemi parametry](/documentation/user/en/query/requirements/examples/fetching/referenceContentPage.rest.json.md)</MDInclude>

</LS>

</Note>

<LS to="e,j,c">

### Všechny reference

```evitaql-syntax
referenceContentAll(
    filterConstraint:filterBy?,
    orderConstraint:orderBy?,
    requireConstraint:entityFetch?,
    requireConstraint:entityGroupFetch?,
    requireConstraint:(page|strip)?
)
```

<dl>
    <dt>filterConstraint:filterBy?</dt>
    <dd>
        volitelné omezení filtruje načítané reference podle jejich atributů. Pokud chcete filtrovat podle
        vlastností referencované entity, použijte omezení [`entityHaving`](../filtering/references.md#entity-having).
    </dd>
    <dt>orderConstraint:orderBy?</dt>
    <dd>
        volitelné omezení řadí načtené reference podle jejich atributů. Pokud chcete řadit podle vlastností
        referencované entity, použijte omezení [`entityProperty`](../ordering/reference.md#entity-property).
    </dd>
    <dt>requireConstraint:entityFetch?</dt>
    <dd>
        volitelné omezení načte tělo referencované entity. Omezení `entityFetch` může obsahovat vnořený
        `referenceContent` s dalším omezením `entityFetch` / `entityGroupFetch` a načítat tak graf entit
        do libovolné hloubky.
    </dd>
    <dt>requireConstraint:entityGroupFetch?</dt>
    <dd>
        volitelné omezení načte tělo entity představující skupinu referencí. Omezení `entityGroupFetch` může obsahovat
        vnořený `referenceContent` s dalším omezením `entityFetch` / `entityGroupFetch` a načítat tak graf entit
        do libovolné hloubky.
    </dd>
    <dt>requireConstraint:(page|strip)?</dt>
    <dd>
        volitelné omezení počtu vrácených referencí. Pomocí `page` můžete reference stránkovat, pomocí `strip`
        můžete zadat posun od začátku seznamu a maximální počet vrácených referencí.
    </dd>
</dl>

`referenceContentAll` (<LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/ReferenceContent.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/ReferenceContent.cs</SourceClass></LS>)
je varianta požadavku [`referenceContent`](#obsah-referencí). Načítá informace o odkazech na jiné entity,
ať už je spravuje evitaDB, nebo externí systém. Zkratka `referenceContentAll` vybírá všechny reference
definované pro entitu. Hodí se, když chcete rychle zjistit, jaké reference entita má.

Podrobnosti najdete v oddílu o požadavku [`referenceContent`](#obsah-referencí).

Chcete-li získat entitu se všemi dostupnými referencemi, použijte následující dotaz:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání entity se všemi referencemi](/documentation/user/en/query/requirements/examples/fetching/referenceContentAll.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity se všemi referencemi
</NoteTitle>

Vrácená entita `Product` bude obsahovat primární klíče a kódy všech svých referencí:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené se všemi referencemi](/documentation/user/en/query/requirements/examples/fetching/referenceContentAll.evitaql.json.md)</MDInclude>

</LS>

</Note>

</LS>

<LS to="e,j,c,r">

### Reference s atributy

```evitaql-syntax
referenceContentWithAttributes(
    argument:string*,
    filterConstraint:filterBy?,
    orderConstraint:orderBy?,
    requireConstraint:attributeContent?,
    requireConstraint:entityFetch?,
    requireConstraint:entityGroupFetch?,
    requireConstraint:(page|strip)?
)
```

<dl>
    <dt>argument:string*</dt>
    <dd>
        nula nebo více názvů referencí, které se mají pro entitu načíst. Pokud uvedete více názvů,
        příslušná omezení v témže kontejneru `referenceContent` platí pro všechny uvedené reference.
        Pokud názvy nevyberete, načtou se všechny reference a příslušná omezení ve stejném kontejneru
        `referenceContent` pro ně budou platit také.
    </dd>
    <dt>filterConstraint:filterBy?</dt>
    <dd>
        volitelné omezení filtruje načítané reference podle jejich atributů. Pokud chcete filtrovat podle
        vlastností referencované entity, použijte omezení [`entityHaving`](../filtering/references.md#entity-having).
    </dd>
    <dt>orderConstraint:orderBy?</dt>
    <dd>
        volitelné omezení řadí načtené reference podle jejich atributů. Pokud chcete řadit podle vlastností
        referencované entity, použijte omezení [`entityProperty`](../ordering/reference.md#entity-property).
    </dd>
    <dt>requireConstraint:attributeContent?</dt>
    <dd>
        volitelné omezení vybírá, které atributy reference se mají načíst. Pokud omezení `attributeContent`
        neuvedete, načtou se všechny atributy reference.
    </dd>
    <dt>requireConstraint:entityFetch?</dt>
    <dd>
        volitelné omezení načte tělo referencované entity. Omezení `entityFetch` může obsahovat vnořený
        `referenceContent` s dalším omezením `entityFetch` / `entityGroupFetch` a načítat tak graf entit
        do libovolné hloubky.
    </dd>
    <dt>requireConstraint:entityGroupFetch?</dt>
    <dd>
        volitelné omezení načte tělo entity představující skupinu referencí. Omezení `entityGroupFetch` může obsahovat
        vnořený `referenceContent` s dalším omezením `entityFetch` / `entityGroupFetch` a načítat tak graf entit
        do libovolné hloubky.
    </dd>
    <dt>requireConstraint:(page|strip)?</dt>
    <dd>
        volitelné omezení počtu vrácených referencí. Pomocí `page` můžete reference stránkovat, pomocí `strip`
        můžete zadat posun od začátku seznamu a maximální počet vrácených referencí.
    </dd>
</dl>

`referenceContentWithAttributes` (<LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/ReferenceContent.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/ReferenceContent.cs</SourceClass></LS>)
je varianta požadavku [`referenceContent`](#obsah-referencí). Načítá informace o referencích entity na jiné entity
(spravované v evitaDB nebo v externím systému) a o atributech samotných referencí. U `referenceContentWithAttributes`
můžete určit, které atributy chcete načíst. Pokud je neuvedete, načtou se všechny atributy reference.

Podrobnosti najdete v oddílu o požadavku [`referenceContent`](#obsah-referencí).

Následující dotaz načte produkt s referencemi na hodnoty parametrů a ukáže, které vazby určují konkrétní variantu
produktu a které hodnoty jsou jen informativní:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání entity s referencemi a jejich atributy](/documentation/user/en/query/requirements/examples/fetching/referenceContentWithAttributes.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity s referencemi na parametry a atributy referencí
</NoteTitle>

Dotaz vrátí entitu `Product` s referencemi na hodnoty parametrů. Každá reference obsahuje typ vztahu mezi
produktem a danou hodnotou:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené se všemi referencemi](/documentation/user/en/query/requirements/examples/fetching/referenceContentWithAttributes.evitaql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené se všemi referencemi](/documentation/user/en/query/requirements/examples/fetching/referenceContentWithAttributes.rest.json.md)</MDInclude>

</LS>

Hodnoty parametrů *cellular-true*, *display-size-10-2*, *ram-memory-4*, *rom-memory-256* a *color-yellow*
určují variantu produktu. Ostatní parametry popisují další vlastnosti produktu.

</Note>

</LS>

<LS to="e,j,c">

### Všechny reference s atributy

```evitaql-syntax
referenceContentAllWithAttributes(
    filterConstraint:filterBy?,
    orderConstraint:orderBy?,
    requireConstraint:attributeContent?,
    requireConstraint:entityFetch?,
    requireConstraint:entityGroupFetch?,
    requireConstraint:(page|strip)?
)
```

<dl>
    <dt>filterConstraint:filterBy?</dt>
    <dd>
        volitelné omezení filtruje načítané reference podle jejich atributů. Pokud chcete filtrovat podle
        vlastností referencované entity, použijte omezení [`entityHaving`](../filtering/references.md#entity-having).
    </dd>
    <dt>orderConstraint:orderBy?</dt>
    <dd>
        volitelné omezení řadí načtené reference podle jejich atributů. Pokud chcete řadit podle vlastností
        referencované entity, použijte omezení [`entityProperty`](../ordering/reference.md#entity-property).
    </dd>
    <dt>requireConstraint:attributeContent?</dt>
    <dd>
        volitelné omezení vybírá, které atributy reference se mají načíst. Pokud omezení `attributeContent`
        neuvedete, načtou se všechny atributy reference.
    </dd>
    <dt>requireConstraint:entityFetch?</dt>
    <dd>
        volitelné omezení načte tělo referencované entity. Omezení `entityFetch` může obsahovat vnořený
        `referenceContent` s dalším omezením `entityFetch` / `entityGroupFetch` a načítat tak graf entit
        do libovolné hloubky.
    </dd>
    <dt>requireConstraint:entityGroupFetch?</dt>
    <dd>
        volitelné omezení načte tělo entity představující skupinu referencí. Omezení `entityGroupFetch` může obsahovat
        vnořený `referenceContent` s dalším omezením `entityFetch` / `entityGroupFetch` a načítat tak graf entit
        do libovolné hloubky.
    </dd>
    <dt>requireConstraint:(page|strip)?</dt>
    <dd>
        volitelné omezení počtu vrácených referencí. Pomocí `page` můžete reference stránkovat, pomocí `strip`
        můžete zadat posun od začátku seznamu a maximální počet vrácených referencí.
    </dd>
</dl>

`referenceContentAllWithAttributes` (<LS to="e,j,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/ReferenceContent.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/ReferenceContent.cs</SourceClass></LS>)
je varianta požadavku [`referenceContent`](#obsah-referencí). Načítá informace o odkazech na jiné entity (spravované
v evitaDB nebo v externím systému) a o atributech samotných referencí. U `referenceContentAllWithAttributes`
můžete určit, které atributy chcete načíst. Pokud je neuvedete, načtou se všechny atributy každé reference.
Požadavek se vztahuje na všechny reference entity, a proto nepřijímá jejich názvy. Zadávat můžete jen omezení
a atributy společné všem referencím. Toto omezení se hodí jen při průzkumu dat.

</LS>

Podrobnosti najdete v oddílu o požadavku [`referenceContent`](#obsah-referencí).

<LS to="g">

<Note type="question">

<NoteTitle toggles="true">

##### Potřebujete různé konfigurace stejné reference?
</NoteTitle>

Pomocí [aliasů GraphQL](https://graphql.org/learn/queries/#aliases) můžete stejnou referenci vybrat ve více
polích s různými parametry.

Pokud chcete mediální soubory z jednotlivých galerií získat jako samostatné kolekce, použijte pro každou
galerii vlastní alias pole reference a vlastní filtr:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad dotazu pro požadavek různých konfigurací stejného typu reference](/documentation/user/en/query/requirements/examples/fetching/namedReferenceContent.graphql)

</SourceCodeTabs>

Dotaz vrátí následující výsledek:

<MDInclude sourceVariable="data.listProduct">[Výsledek entity načtené s různými konfiguracemi stejné reference](/documentation/user/en/query/requirements/examples/fetching/namedReferenceContent.graphql.json.md)</MDInclude>

</Note>

</LS>

<LS to="e,j,c,r">

Chcete-li získat entitu se všemi referencemi a jejich atributy, použijte následující dotaz:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání entity se všemi referencemi a jejich atributy](/documentation/user/en/query/requirements/examples/fetching/referenceContentAllWithAttributes.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity se všemi referencemi a jejich atributy
</NoteTitle>

Dotaz vrátí entitu `Product` se všemi referencemi a s atributy nastavenými na jednotlivých referencích:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené se všemi referencemi](/documentation/user/en/query/requirements/examples/fetching/referenceContentAllWithAttributes.evitaql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené se všemi referencemi](/documentation/user/en/query/requirements/examples/fetching/referenceContentAllWithAttributes.rest.json.md)</MDInclude>

</LS>

</Note>

</LS>

<LS to="e,j,c,r">

## Načítání doprovodných cen

```evitaql-syntax
accompanyingPriceContent(
    argument:string?,
    argument:string*
)
```

<dl>
    <dt>argument:string?</dt>
    <dd>
        Volitelný název, který odlišuje tuto doprovodnou cenu od ostatních. Pokud ho neuvedete, použije se
        název `default`.
    </dd>
    <dt>argument:string*</dt>
    <dd>
        Volitelný seznam názvů ceníků pro výpočet doprovodné ceny, seřazený podle priority.
        Pokud ho neuvedete, použijí se ceníky z požadavku [`defaultAccompanyingPriceLists`](price.md#výchozí-doprovodné-ceníky)
        v tam uvedeném pořadí. Pokud neurčíte ani výchozí ceníky, dotaz skončí chybou.
    </dd>
</dl>

Požadavek <LS to="j,e,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/AccompanyingPriceContent.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/AccompanyingPriceContent.cs</SourceClass></LS>
určuje, které další ceny má evitaDB vypočítat vedle prodejní ceny. Tyto ceny vycházejí z prodejní ceny a nelze
je vypočítat samostatně. Mohou vycházet z indexovaných i neindexovaných ceníků. Řídí se stejnými
[pravidly výpočtu](/documentation/user/en/deep-dive/price-for-sale-calculation.md) jako prodejní cena. Do výpočtu však vstupují
jen entity, které se podílejí na výpočtu prodejní ceny.

Pokud počítáte více doprovodných cen najednou, rozlište je názvem.

<LS to="r">

<Note type="warning">

Kvůli omezením dotazů v JSON můžete přes API REST momentálně vyžádat zároveň nejvýše jednu výchozí a jednu
vlastní pojmenovanou doprovodnou cenu.
Podrobnosti najdete v [diskusi k požadavku](https://github.com/FgForrest/evitaDB/issues/895#issuecomment-2958723100).

</Note>

</LS>

Tento princip si ukážeme na složitějším příkladu:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad dotazu pro výpočet různých doprovodných cen](/documentation/user/en/query/requirements/examples/fetching/accompanying-price-content.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledky výpočtu různých doprovodných cen

</NoteTitle>

V příkladu má produkt pro výpočet prodejní ceny nastavenou strategii zpracování vnitřních záznamů `LOWEST_PRICE`.
Zároveň jsme požadovali dvě doprovodné ceny.

1. U první jsme neuvedli název ani ceníky, takže se vypočítá pod názvem `default` podle ceníků v pořadí z požadavku `defaultAccompanyingPriceLists`.
2. Druhá má název `special` a vychází z ceníků `employee-basic-price` a `b2b-basic-price`.

Dotaz vrátí tyto ceny:

<LS to="e,j,c">

<MDInclude>[Výsledky výpočtu různých doprovodných cen](/documentation/user/en/query/requirements/examples/fetching/accompanying-price-content.evitaql.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledky výpočtu různých doprovodných cen](/documentation/user/en/query/requirements/examples/fetching/accompanying-price-content.rest.json.md)</MDInclude>

</LS>

Při strategii `LOWEST_PRICE` evitaDB spočítá prodejní cenu zvlášť pro každý vnitřní záznam produktu
a vybere nejnižší. Doprovodné ceny potom vypočítá jen z cen stejného vnitřního záznamu, ze kterého
pochází vybraná prodejní cena.

Při strategii `SUM` by evitaDB počítala doprovodné ceny jen z cen vnitřních záznamů, které vstoupily do
výpočtu prodejní ceny. Pokud by tedy některý záznam měl cenu v ceníku použitém pro `default` nebo `special`,
ale neměl odpovídající prodejní cenu, jeho cena by se do součtu `default` ani `special` nezapočítala.

</Note>

</LS>