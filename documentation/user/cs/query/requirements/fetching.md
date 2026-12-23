---
title: Načítání
perex: Omezení načítání požadavků pomáhají řídit množství dat vrácených v odpovědi na dotaz. Tato technika se používá ke snížení objemu dat přenášených po síti a ke snížení zátěže serveru. Načítání je podobné spojování (joins) a výběru sloupců v SQL, ale je inspirováno načítáním dat v protokolu GraphQL postupným sledováním vztahů v datech.
date: '5.5.2026'
author: Ing. Jan Novotný
proofreading: done
preferredLang: evitaql
translated: 'true'
commit: db22fc3114a674fa1d094ea1840cd6e6f3959f88
---
<LS to="e,j,c,r">

Pokud v dotazu není použita žádná obsahová podmínka, výsledek bude obsahovat pouze primární klíč entity. I když to může být pro některé dotazy dostačující, obvykle je potřeba získat nějaká data z entity nebo dokonce z dalších entit, které s entitou souvisejí. K tomuto účelu slouží požadavek [`entityFetch`](#entity-fetch) a vnořené *content* požadavky popsané v této sekci:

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
        volitelné jedna nebo více podmínek, které umožňují instruovat evitaDB, aby načetla obsah entity;
        může být přítomna jedna nebo všechny podmínky:
        <ul>
            <li>[attributeContent](#obsah-atributů)</li>
            <li>[attributeContentAll](#všechny-atributy)</li>
            <li>[associatedDataContent](#obsah-asociovaných-dat)</li>
            <li>[associatedDataContentAll](#všechna-asociovaná-data)</li>
            <li>[dataInLocales](#data-v-lokalizacích)</li>
            <li>[dataInLocalesAll](#všechna-data-v-lokalizacích)</li>
            <li>[hierarchyContent](#obsah-hierarchie)</li>
            <li>[priceContent](#obsah-cen)</li>
            <li>[priceContentAll](#obsah-všech-cen)</li>
            <li>[priceContentRespectingFilter](#obsah-cen-respektující-filtr)</li>
            <li>[referenceContent](#referenční-obsah)</li>
            <li>[referenceContentAll](#všechen-referenční-obsah)</li>
            <li>[referenceContentWithAttributes](#referenční-obsah-s-atributy)</li>
            <li>[referenceContentAllWithAttributes](#všechen-referenční-obsah-s-atributy)</li>
            <li>[accompanyingPriceContent](#doprovodný-obsah-ceny)</li>
        </ul>
    </dd>
</dl>

</LS>

Požadavek `entityFetch` (<LS to="e,j,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/EntityFetch.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/EntityFetch.cs</SourceClass></LS>)
se používá k vyvolání načtení jednoho nebo více kontejnerů dat entity z disku podle jejího primárního klíče.
Tato operace vyžaduje přístup na disk, pokud již entita není načtena v cache databáze (často načítané entity mají větší šanci zůstat v cache).

<LS to="j,c">
<LS to="j">V Java API</LS><LS to="c">V C# klientovi</LS>,
zařazení požadavku `entityFetch` do dotazu mění typ výstupu v kontejneru odpovědi.
Namísto vrácení <LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/structure/EntityReference.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Data/Structure/EntityReference.cs</SourceClass></LS>
pro každou entitu je vrácen typ <LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/SealedEntity.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Data/ISealedEntity.cs</SourceClass></LS>.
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
        volitelné jedna nebo více podmínek, které umožňují instruovat evitaDB, aby načetla obsah skupinové entity;
        může být přítomna jedna nebo všechny podmínky:
        <ul>
            <li>[attributeContent](#obsah-atributů)</li>
            <li>[attributeContentAll](#všechny-atributy)</li>
            <li>[associatedDataContent](#obsah-asociovaných-dat)</li>
            <li>[associatedDataContentAll](#všechna-asociovaná-data)</li>
            <li>[dataInLocales](#data-v-lokalizacích)</li>
            <li>[dataInLocalesAll](#všechna-data-v-lokalizacích)</li>
            <li>[hierarchyContent](#obsah-hierarchie)</li>
            <li>[priceContent](#obsah-cen)</li>
            <li>[priceContentAll](#obsah-všech-cen)</li>
            <li>[priceContentRespectingFilter](#obsah-cen-respektující-filtr)</li>
            <li>[referenceContent](#referenční-obsah)</li>
            <li>[referenceContentAll](#všechen-referenční-obsah)</li>
            <li>[referenceContentWithAttributes](#referenční-obsah-s-atributy)</li>
            <li>[referenceContentAllWithAttributes](#všechen-referenční-obsah-s-atributy)</li>
        </ul>
    </dd>
</dl>

Stejné jako [`entityFetch`](#entity-fetch), ale používá se pro načítání entit, které představují referenční skupinu.

</LS>

## Dva obsahové požadavky stejného typu v jednom entityFetch

<LS to="e,j,c">

Dva obsahové požadavky stejného typu se mohou snadno objevit vedle sebe v jednom `entityFetch` – dotaz může být sestaven z několika míst ve vašem kódu, nebo jste mohli přidat požadavek vedle zkratky pro načtení všeho, která už jeden stejného typu obsahuje. Taková dvojice není chybou a žádná její část se neztratí. Požadavky se sloučí do jednoho požadavku, se kterým je dotaz vykonán, a všude, kde mají nadmnožinu, platí pravidlo: **nadmnožina vítězí**. Kde žádnou nemají – například dvě různá výběrová kritéria na stejné reference – evitaDB dotaz odmítne místo tichého výběru jednoho; případy jsou uvedeny na konci této sekce.

```evitaql
entityFetch(
    attributeContent("code"),
    attributeContent("name")
)
```

Výše uvedený dotaz načte `code` **a** `name`, přesně jako by to udělal `attributeContent("code", "name")`. Každý typ obsahového požadavku má svůj vlastní pojem nadmnožiny:

- [`attributeContent`](#obsah-atributů) a [`associatedDataContent`](#obsah-asociovaných-dat) sjednocují své seznamy názvů a [`attributeContentAll`](#všechny-atributy) a [`associatedDataContentAll`](#všechna-asociovaná-data) pohltí jakéhokoli sourozence, který jmenuje konkrétní položky
- [`dataInLocales`](#data-v-lokalizacích) sjednocuje své jazyky, a [`dataInLocalesAll`](#všechna-data-v-lokalizacích) pohltí sourozence, který jmenuje konkrétní jazyky
- [`priceContent`](#obsah-cen) ponechá bohatší z obou režimů načítání a sjednotí dodatečné seznamy cen
- [`hierarchyContent`](#obsah-hierarchie) sjednocuje těla požadovaná pro nadřazené entity a hranice `stopAt` přítomná pouze na jedné straně je vypuštěna – strana bez hranice požaduje celý řetězec rodičů, což je nadmnožina jakékoli omezené
- [`referenceContent`](#referenční-obsah) a [`accompanyingPriceContent`](#doprovodný-obsah-ceny) se mohou legitimně objevit několikrát v jednom `entityFetch`, takže se slučují **podle klíče** – viz dvě sekce níže

<LS to="j">

<Note type="info">

<NoteTitle toggles="true">

##### Co dělá sloučení s `entityFetchAllContentAnd(...)`?
</NoteTitle>

Protože sloučení vždy upřednostňuje nadmnožinu, zkratka pro načtení všeho se spojí s čímkoli, co k ní přidáte, a nikdy se nezužuje. `entityFetchAllContentAnd(attributeContent("code"))` načte **všechny** atributy a `entityFetchAllContentAnd(hierarchyContent(stopAt(distance(1))))` načte **celý** řetězec rodičů místo jedné úrovně: `entityFetchAllContent()` už obsahuje `attributeContentAll()` a samotný `hierarchyContent()`, a oba jsou nadmnožinou. Pokud chcete užší tělo, použijte místo zkratky pro načtení všeho obyčejný `entityFetch`.

</Note>

</LS>

### Slučování referenceContent podle reference

Klíčem `referenceContent` je množina referencí, na které se vztahuje – jeden název reference, množina názvů, které uvádí, nebo, pokud je reference načítána pod svým vlastním logickým názvem instance, také tento název. Slučují se pouze požadavky se stejným klíčem a v rámci jednoho klíče:

- atributy reference a vnořená těla `entityFetch` / `entityGroupFetch` jsou sjednocena rekurzivně, takže se nic z požadavků neztratí
- podmínka `filterBy` nebo stránkování (`page` / `strip`) musí být **stejná na obou stranách, nebo chybět na obou**. Oba požadavky sdílí jeden výstupní slot a omezení, které má pouze jedna strana, nemá nadmnožinu: jeho vypuštění by vrátilo reference, které omezující strana chtěla vyloučit, jeho zachování by skrylo ty, které chtěla nezúžená strana. Obě interpretace mění výsledek, proto evitaDB dvojici odmítne místo výběru jedné – napište omezení na obě strany, nebo na žádnou
- `orderBy` přítomné **jen na jedné straně** je zachováno. To je jediná výjimka z výše uvedeného pravidla a je bezpečná z jednoho důvodu: pořadí určuje sekvenci referencí bez vynechání jakékoli z nich, takže zachování jediného pořadí nic neskrývá
- neshoda v [chování spravovaných referencí](#chování-spravovaných-referencí) se zužuje na `EXISTING`, takže požadavek na potlačení referencí ukazujících na chybějící entity není sloučením nikdy ztracen

<Note type="info">

<NoteTitle toggles="true">

##### Co když dvě podmínky uvádějí překrývající se – ale ne totožné – názvy referencí?
</NoteTitle>

Slučují se podle názvu. `referenceContent("a", "b")` napsané vedle `referenceContent("b", "c")` promítne každý požadavek na každý název, který uvádí, a projekce sdílející název se sloučí podle výše uvedených pravidel – takže `b` je načteno se sjednoceným tělem obou, zatímco `a` a `c` si ponechávají svá těla.

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Proč není můj filtrovaný `referenceContent` odmítnut, když dotaz také filtruje tuto referenci?
</NoteTitle>

Protože tato pravidla se vztahují na požadavky, které píšete **vy**, a ne na požadavky enginu. Interně může načíst *více* referencí, než váš dotaz projektuje – vyhodnocení filtru [`referenceHaving`](../filtering/references.md#reference-having) nebo řazení podle [vlastnosti reference](../ordering/reference.md) v paměti vyžaduje samotné záznamy referencí, takže plánovač dotazu přidá svůj vlastní požadavek na tuto referenci, bez vašeho filtru, řazení nebo stránkování.

Toto rozšíření je neviditelné: bez ohledu na to, co engine načetl, odpověď je sestavena z požadavků, které jste napsali vy, takže reference, které dostanete zpět – a jejich pořadí a stránka – jsou přesně ty, které váš dotaz požadoval. `referenceContent`, který filtruje nebo stránkuje právě tu referenci, kterou také filtruje `referenceHaving` nebo řazení, je tedy zcela běžný a nikdy není odmítnut jako neshoda s požadavkem, který přidal plánovač.

</Note>

Požadavek [`referenceContentAll`](#všechen-referenční-obsah) a jmenný `referenceContent("brand")` mají různé klíče a proto se **nikdy** neslučují. Oba zůstávají v platnosti – jmenný požadavek určuje, jak se načítá `brand`, a zástupný požadavek zůstává záložní pro všechny ostatní reference:

```evitaql
entityFetch(
    referenceContentAllWithAttributes(),
    referenceContent("brand")
)
```

Výše uvedený dotaz načte `brand` bez jeho referenčních atributů a všechny ostatní reference s nimi.

### Slučování accompanyingPriceContent podle názvu ceny

Klíčem [`accompanyingPriceContent`](#doprovodný-obsah-ceny) je název ceny, pod kterým je cena ve výsledku označena, což je důvod, proč je běžné mít několik těchto požadavků v jednom `entityFetch` – dva požadavky s různými názvy cen vypočítají dvě nezávislé ceny a oba zůstanou zachovány. Dva požadavky se stejným názvem ceny se sloučí do jednoho, pokud uvádějí přesně stejné seznamy cen.

Požadavek bez **žádných** seznamů cen nepožaduje prázdnou sekvenci – odkazuje na výchozí seznamy cen na úrovni dotazu [`defaultAccompanyingPriceLists`](price.md#výchozí-doprovodné-ceníky). Požadovat jeden název ceny jednou tímto způsobem a jednou s vlastními seznamy cen je odmítnuto, a to i tehdy, když se výchozí aktuálně shoduje přesně se zadanými seznamy:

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

##### Proč odmítnout dvojici, která se dnes shoduje?
</NoteTitle>

Dvojice se shoduje pouze náhodou, protože výchozí hodnota je aktuálně stejná. Přestanou se shodovat ve chvíli, kdy se změní buď výchozí hodnota, nebo explicitní sekvence – a seznamy cen jsou typicky sestavovány z proměnných, takže tato změna je běžnou úpravou někde jinde v kódu. Nic v dotazu by čtenáři neukázalo, že se požadavky rozešly, proto je dvojice odmítnuta, dokud je neshoda pouze hypotetická. Uveďte seznamy cen v obou požadavcích, nebo v žádném.

</Note>

Všimněte si, že první argument `accompanyingPriceContent` je **název**, pod kterým je cena ve výsledku označena, nikoli seznam cen: `accompanyingPriceContent("default", "reference")` vypočítá cenu s názvem `default` ze seznamu cen `reference`.

### Požadavky, které nelze sladit

Některé dvojice nemají žádnou nadmnožinu a evitaDB je odmítne s výjimkou místo toho, aby nechala jeden z nich tiše zvítězit:

- dva požadavky `referenceContent` pro jednu referenci, které se liší v podmínce `filterBy` nebo stránkování – ať už oba nesou **různou** podmínku, nebo ji má pouze jeden z nich. Filtr a stránkování každý vybírají podmnožinu referencí a žádné sjednocení dvou různých výběrů – včetně "všeho" – nezachová oba záměry
- dva požadavky `referenceContent` pro jednu referenci s **různými** podmínkami `orderBy`. Pořadí určuje sekvenci referencí, nikoli jejich výběr, takže pořadí přítomné pouze na jedné straně je zachováno; pouze dvě skutečně různé podmínky se vylučují
- dva požadavky `hierarchyContent` omezující řetězec rodičů s **různými** podmínkami `stopAt`
- požadavek `priceContent(NONE)` vedle požadavku, který ceny načítá. Zbylé dva režimy se liší v tom, kolik cen se vrací, a širší z nich pokrývá oba, ale `NONE` je opačný pokyn, nikoli třetí šířka – jeho rozšíření by odpovědělo na požadavek na žádné ceny tím, že ceny vrátí. Proto je `entityFetchAllContentAnd(priceContent(NONE))` chybou místo způsobu, jak napsat "všechno kromě cen": zkratka pro všechen obsah už obsahuje `priceContentAll()`, a v době sloučení už žádný z požadavků nenese informaci o tom, že pochází ze zkratky. Uveďte požadavky, které chcete
- dva požadavky `accompanyingPriceContent` počítající jednu cenu z **různých** seznamů cen, včetně dvou seznamů, které se liší pouze pořadím – pořadí je prioritní a jakékoli sloučení by vytvořilo prioritu, kterou žádná strana nepožadovala – a stejně tak, když jeden z nich uvádí své seznamy cen a druhý je odvozuje z `defaultAccompanyingPriceLists`

</LS>

<LS to="g,r">

Ani GraphQL, ani REST API nemohou požadovat stejný typ obsahu dvakrát v jednom načtení entity. REST bere načtení entity jako objekt klíčovaný názvem požadavku, takže požadavek lze zapsat pouze jednou, a GraphQL alias na referenčním poli se stává samostatnou pojmenovanou instancí této reference místo druhého požadavku na stejnou. Dvojznačnost, kterou musí ostatní API řešit, zde tedy nemůže nastat.

Doprovodné ceny jsou jedinou výjimkou v GraphQL, protože jsou vybírány pod cenou pro prodej, nikoli zapsány jako požadavek. `priceForSale`, `priceForSaleMin`, `priceForSaleMax` a `allPricesForSale` jsou sourozenci a `accompanyingPrice` vybraný pod dvěma z nich bez aliasu nese stejné jméno v obou případech:

```graphql
priceForSale    { accompanyingPrice(priceLists: "reference") { priceWithTax } }
priceForSaleMin { accompanyingPrice(priceLists: "vip") { priceWithTax } }
```

Název doprovodné ceny je vypočítán jednou pro celý dotaz a poté použit pro každou cenu pro prodej, takže dvě výše uvedené volby požadují, aby byl jeden název vypočítán ze dvou různých sekvencí seznamů cen. To je odmítnuto s chybou. Dejte jednomu z nich GraphQL alias – `vipPrice: accompanyingPrice(priceLists: "vip")` – a stane se samostatnou doprovodnou cenou, vypočítanou vedle první místo místo ní.

</LS>

<LS to="g">

## Obsah entity

Nejjednodušší data, která můžete s entitou načíst, jsou její primární klíč a typ. Tyto údaje vrací evitaDB s každým dotazem,
bez ohledu na to, jak bohatě jste entitu požadovali.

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

Kromě toho můžete s entitou načíst i další pole (což povede k načtení celého těla entity na pozadí):

<SourceCodeTabs langSpecificTabOnly>

[Získání kódu a názvu značky](/documentation/user/en/query/requirements/examples/fetching/entityContent.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity s daty těla entity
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
        nula nebo více názvů atributů entity nebo reference, které mají být načteny spolu s entitou
    </dd>
</dl>

Prázdný seznam ve výrobní metodě v Javě nebo navázaný EvitaQL seznam požaduje **všechny atributy**. Null Java pole má stejný význam. V EvitaQL navázejte prázdný seznam explicitně; osamocený parametr seznamu navázaný na null je syntaktická chyba. Použijte `attributeContentAll()`, pokud není potřeba výběr.
Položky se jménem null jsou odmítnuty jak ve výrobní metodě v Javě, tak v EvitaQL.

Požadavek `attributeContent` (<LS to="e,j,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/AttributeContent.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/AttributeContent.cs</SourceClass></LS>)
se používá k načtení jednoho nebo více [atributů](../../use/data-model.md#atributy-unikátní-filtrovatelné-řaditelné-lokalizované) entity nebo reference. [Lokalizované atributy](../../use/data-model.md#lokalizované-atributy)
jsou načteny pouze tehdy, pokud je v dotazu *kontext jazyka*, buď použitím filtrační podmínky [`entityLocaleEquals`](../filtering/locale.md#entity-locale-equals)
nebo požadavku [`dataInLocales`](#data-v-lokalizacích).

Pro pojmenovaný lokalizovaný atribut ve vnořeném `entityFetch` nebo `entityGroupFetch` patří kontext jazyka úrovni tohoto těla. Jazyk jeho vlastního `entityHaving` nebo `groupHaving` má přednost, pokud jej neobaluje žádné `or`, `not` nebo `inScope` referenčního filtru, následovaný jazykem referenčního filtru a poté jazykem obalujícího těla. Požadavek `dataInLocales` také poskytuje kontext jazyka: ten ve vlastním fetchi těla, nebo, pokud fetch žádný nejmenuje, ten z obalujícího fetchu. Těla entity a skupiny jsou samostatné úrovně: `entityHaving` neposkytuje jazyk skupiny. Pojmenované lokalizované atributy a přidružená data vyžadují vyřešený jazyk nebo `dataInLocales`, které dosáhne jejich úrovně fetchu. Jinak vyvolá načtení pojmenovaného lokalizovaného atributu nebo přidružených dat výjimku `EntityLocaleMissingException` (atributy unikátní v jakémkoli požadovaném rozsahu si zachovávají výjimku pro implicitní jazyk). Toto pravidlo platí také pro přímé volání `getEntity`, načítání mutací, referenční atributy na úrovni vlastníka a těla rodičů v hierarchii. Neznámé názvy atributů, přidružených dat a referencí jsou odmítnuty i tehdy, když neexistuje žádný řádek entity nebo reference. Hromadné `attributeContentAll()` a `associatedDataContentAll()` bez jazyka jsou přijaty a vrací pouze nelokalizovaná data. Pojmenovaný lokalizovaný list vedle hromadného obsahu stále vyžaduje jazyk; validace kontroluje požadavky tak, jak jsou napsány.

<Note type="info">

Všechny atributy entity jsou z disku načítány hromadně, takže zadání pouze několika z nich v požadavku `attributeContent`
pouze snižuje objem dat přenášených po síti. Není špatné načítat všechny atributy entity pomocí [`attributeContentAll`](#všechny-atributy).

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

Jak vidíte, název je v anglické lokalizaci díky filtrační podmínce `entityLocaleEquals` v dotazu.

</Note>

</LS>

<LS to="g">

Chcete-li načíst [atributy](../../use/data-model.md#atributy-unikátní-filtrovatelné-řaditelné-lokalizované) entity nebo reference,
použijte pole `attributes` v rámci objektu entity nebo reference a určete požadované názvy atributů jako podpole.
[ Lokalizované atributy](../../use/data-model.md#lokalizované-atributy) vyžadují *kontext jazyka* v dotazu,
buď použitím filtrační podmínky [`entityLocaleEquals`](../filtering/locale.md#entity-locale-equals) nebo
explicitním zadáním argumentu `locale` pole `attributes`. Pomocí GraphQL aliasů můžete načíst stejné atributy ve více jazycích v jednom dotazu.

<Note type="info">

Všechny atributy entity jsou z disku načítány hromadně, takže zadání pouze několika z nich v poli `attributes`
pouze snižuje objem dat přenášených po síti. Není špatné načítat všechny atributy entity.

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

Jak vidíte, název je v anglické lokalizaci díky filtrační podmínce `entityLocaleEquals` v dotazu.

</Note>

Pokud v dotazu chybí filtr jazyka, ale přesto chcete přistupovat k lokalizovaným datům, můžete, jak bylo zmíněno výše, zadat argument `locale`
u pole `attributes`:

<SourceCodeTabs langSpecificTabOnly>

[Získání lokalizovaného názvu značky](/documentation/user/en/query/requirements/examples/fetching/localizedAttributes.graphql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity s explicitním jazykem
</NoteTitle>

Dotaz vrací následující lokalizované atributy entity `Brand`:

<MDInclude sourceVariable="data.queryBrand.recordPage">[Výsledek načtení entity s lokalizovanými atributy](/documentation/user/en/query/requirements/examples/fetching/localizedAttributes.graphql.json.md)</MDInclude>

Pokud by argument `locale` nebyl v dotazu použit, přístup k atributu *name* by vrátil chybu.
V příkladu výše je atribut *name* dostupný v české lokalizaci, i když filtrační podmínka `entityLocaleEquals` nebyla vůbec použita.

</Note>

Pro ukázku druhého scénáře, řekněme, že chcete filtrovat značku, která má českou lokalizaci, ale chcete získat hodnoty atributu *name* v češtině, němčině a angličtině. Následující dotaz to umožní:

<SourceCodeTabs langSpecificTabOnly>

[Získání kódu a názvu značky ve více jazycích](/documentation/user/en/query/requirements/examples/fetching/localizedAttributesWithFilter.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity s více jazyky
</NoteTitle>

Dotaz vrací následující lokalizované atributy entity `Brand`:

<MDInclude sourceVariable="data.queryBrand.recordPage">[Výsledek načtení entity s lokalizovanými atributy ve více jazycích](/documentation/user/en/query/requirements/examples/fetching/localizedAttributesWithFilter.graphql.json.md)</MDInclude>

Jak vidíte, lokalizované atributy jsou dostupné pro češtinu a angličtinu, ale ne pro němčinu.
Entita je však ve výsledku přítomna, protože filtrační podmínka vyžaduje český jazykový kontext, který entita splňuje.

</Note>

</LS>

<LS to="e,j,c,r">

### Všechny atributy

```evitaql-syntax
attributeContentAll()
```

Tato podmínka je zkratkou pro podmínku `attributeContent` se všemi atributy entity nebo reference definovanými ve schématu entity nebo reference. Tato varianta podmínky je alternativou k použití SQL zástupného znaku `*` v klauzuli `SELECT`.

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

Všechny lokalizované atributy chybí, protože v dotazu není přítomen žádný jazykový kontext.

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
        nula nebo více názvů asociovaných dat entity, která mají být načtena spolu s entitou
    </dd>
</dl>

Prázdný seznam ve výrobní metodě v Javě nebo svázaný seznam EvitaQL požaduje **všechna asociovaná data**. Null pole v Javě má stejný význam. V EvitaQL je třeba prázdný seznam explicitně svázat; samostatný parametr seznamu svázaný na null je syntaktická chyba. Použijte `associatedDataContentAll()`, pokud není třeba žádný výběr.
Položky se jménem null jsou odmítnuty jak ve výrobní metodě v Javě, tak v EvitaQL.

Požadavek `associatedDataContent` (<LS to="e,j,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/AssociatedDataContent.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/AssociatedDataContent.cs</SourceClass></LS>)
se používá k získání jednoho nebo více [asociovaných dat](../../use/data-model.md#asociovaná-data) entity.
[ Lokalizovaná asociovaná data](../../use/data-model.md#lokalizovaná-asociovaná-data) jsou načtena pouze tehdy,
pokud je v dotazu *kontext lokalizace*, buď pomocí filtrační podmínky [`entityLocaleEquals`](../filtering/locale.md#entity-locale-equals)
nebo požadavkové podmínky [`dataInLocales`](#data-v-lokalizacích).

Pro výběr asociovaných dat *allActiveUrls* a lokalizovaných *localization* pro entitu `Brand` použijte následující dotaz:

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

Jak můžete vidět, položka *localization* obsahuje texty v anglické lokalizaci díky filtrační podmínce `entityLocaleEquals` v dotazu. Položka *allActiveUrls* je nelokalizovaná a obsahuje aktivní URL adresy pro konkrétní značku v různých jazycích, které lze použít k vytvoření jazykového výběrového menu pro tento záznam značky.

</Note>

</LS>

<LS to="g">

Pro získání [asociovaných dat](../../use/data-model.md#asociovaná-data) entity
použijte pole `associatedData` v rámci objektu entity a určete požadovaná asociovaná data jako podpole.
[ Lokalizovaná asociovaná data](../../use/data-model.md#lokalizovaná-asociovaná-data) vyžadují *kontext lokalizace* v dotazu,
buď pomocí filtrační podmínky [`entityLocaleEquals`](../filtering/locale.md#entity-locale-equals) nebo
explicitním zadáním argumentu `locale` pole `associatedData`. Pomocí GraphQL aliasů můžete získat stejná
asociovaná data ve více lokalizacích v jednom dotazu.

Pro získání asociovaných dat *allActiveUrls* a lokalizovaných *localization* pro entitu `Brand` použijte následující dotaz:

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

Pokud v dotazu chybí filtr lokalizace, ale přesto chcete přistupovat k lokalizovaným datům, můžete, jak je uvedeno výše, zadat argument `locale`
u pole `associatedData`:

<SourceCodeTabs langSpecificTabOnly>

[Získání lokalizovaného názvu značky](/documentation/user/en/query/requirements/examples/fetching/localizedAssociatedData.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity s explicitní lokalizací
</NoteTitle>

Dotaz vrací následující lokalizovaná asociovaná data entity `Brand`:

<MDInclude sourceVariable="data.queryBrand.recordPage">[Výsledek načtení entity s lokalizovanými atributy](/documentation/user/en/query/requirements/examples/fetching/localizedAssociatedData.graphql.json.md)</MDInclude>

Pokud by argument `locale` nebyl v dotazu použit, přístup k *localization* asociovaným datům by vrátil chybu.
V uvedeném příkladu jsou *localization* asociovaná data dostupná v české lokalizaci, i když filtrační podmínka `entityLocaleEquals` nebyla použita vůbec.

</Note>

Pro demonstraci druhého scénáře, řekněme, že chcete filtrovat značku, která má českou lokalizaci, ale chcete získat hodnoty *localization* asociovaných dat v češtině, němčině a angličtině. Následující dotaz to umožní:

<SourceCodeTabs langSpecificTabOnly>

[Získání kódu a názvu značky ve více lokalizacích](/documentation/user/en/query/requirements/examples/fetching/localizedAssociatedDataWithFilter.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity s více lokalizacemi
</NoteTitle>

Dotaz vrací následující lokalizovaná asociovaná data entity `Brand`:

<MDInclude sourceVariable="data.queryBrand.recordPage">[Výsledek načtení entity s lokalizovanými atributy ve více lokalizacích](/documentation/user/en/query/requirements/examples/fetching/localizedAssociatedDataWithFilter.graphql.json.md)</MDInclude>

Jak vidíte, lokalizovaná asociovaná data jsou dostupná pro českou a anglickou lokalizaci, ale ne pro německou.
Entita je stále přítomna ve výsledku, protože filtrační podmínka vynucuje český kontext lokalizace, který je entitou splněn.

</Note>

</LS>

<LS to="e,j,c,r">

### Všechna asociovaná data

```evitaql-syntax
associatedDataContentAll()
```

Tato podmínka je zkratkou pro podmínku `associatedDataContent` se všemi asociovanými daty definovanými ve schématu entity. Tato varianta podmínky je alternativou k použití SQL zástupného znaku `*` v klauzuli `SELECT`.

<Note type="warning">

Protože se očekává, že asociovaná data budou ukládat velké množství nestrukturovaných dat, každé z těchto dat je uloženo jako samostatný záznam. Vždy byste měli načítat pouze ta asociovaná data, která potřebujete, protože načítání všech zpomalí zpracování požadavku. Požadavek [`associatedDataContentAll`](#všechna-asociovaná-data) by měl být používán pouze pro ladění nebo průzkumné účely a neměl by být zahrnut do produkčního kódu.

</Note>

Pro výběr všech nelokalizovaných asociovaných dat entity `Brand` použijte následující dotaz:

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
<LS to="g">

<MDInclude sourceVariable="data.queryBrand.recordPage">[Výsledek načtení entity se všemi asociovanými daty](/documentation/user/en/query/requirements/examples/fetching/associatedDataContentAll.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek načtení entity se všemi asociovanými daty](/documentation/user/en/query/requirements/examples/fetching/associatedDataContentAll.rest.json.md)</MDInclude>

</LS>

Všechna lokalizovaná asociovaná data chybí, protože v dotazu není přítomen žádný kontext lokalizace.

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
        nula nebo více [lokalizací](https://en.wikipedia.org/wiki/IETF_language_tag), ve kterých budou načteny
        lokalizované atributy entity nebo referencované lokalizované atributy a asociovaná data; příklady
        platných jazykových tagů jsou: `en-US` nebo `en-GB`, `cs` nebo `cs-CZ`, `de` nebo `de-AT`, `de-CH`, `fr` nebo `fr-CA` atd.
    </dd>
</dl>

Prázdný seznam ve výrobní metodě v Javě nebo svázaný seznam EvitaQL požaduje **všechny lokalizace**. Null pole v Javě má stejný význam. V EvitaQL je třeba prázdný seznam explicitně svázat; samostatný parametr seznamu svázaný na null je syntaktická chyba. Použijte `dataInLocalesAll()`, pokud není třeba žádný výběr.
Položky s hodnotou null jsou ignorovány; seznam obsahující pouze hodnoty null požaduje všechny lokalizace.

Požadavek `dataInLocales` (<LS to="e,j,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/DataInLocales.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/DataInLocales.cs</SourceClass></LS>)
se používá ve dvou scénářích:

1. v části filtru dotazu není *kontext lokalizace*, protože nechcete vyloučit entity bez požadované lokalizace z výsledku, ale chcete načíst lokalizovaná data v jednom nebo více jazycích, pokud jsou pro entitu nebo referenci dostupná
2. v části filtru dotazu je *kontext lokalizace*, ale chcete načíst lokalizovaná data v jiných nebo dodatečných jazycích, než je ten, který je uveden v *kontextu lokalizace*

Pokud v dotazu chybí filtr lokalizace, ale přesto chcete přistupovat k lokalizovaným datům, můžete použít následující dotaz:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání lokalizovaného názvu značky](/documentation/user/en/query/requirements/examples/fetching/dataInLocales.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity s explicitní lokalizací
</NoteTitle>

Dotaz vrací následující lokalizované atributy entity `Brand`:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek načtení entity s lokalizovanými atributy](/documentation/user/en/query/requirements/examples/fetching/dataInLocales.evitaql.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek načtení entity s lokalizovanými atributy](/documentation/user/en/query/requirements/examples/fetching/dataInLocales.rest.json.md)</MDInclude>

</LS>

Pokud by požadavek `dataInLocales` nebyl v dotazu použit, přístup k atributu *name* by vyvolal výjimku.
V uvedeném příkladu je atribut *name* dostupný v české lokalizaci, i když filtrační podmínka `entityLocaleEquals` nebyla použita vůbec.

</Note>

Pro demonstraci druhého scénáře, řekněme, že chcete filtrovat značku, která má českou lokalizaci, ale chcete získat hodnoty atributu *name* v češtině a angličtině. Následující dotaz to umožní:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání kódu a názvu značky ve více lokalizacích](/documentation/user/en/query/requirements/examples/fetching/dataInLocalesWithFilter.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek načtení entity s více lokalizacemi
</NoteTitle>

Dotaz vrací následující lokalizované atributy entity `Brand`:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek načtení entity s lokalizovanými atributy ve více lokalizacích](/documentation/user/en/query/requirements/examples/fetching/dataInLocalesWithFilter.evitaql.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek načtení entity s lokalizovanými atributy ve více lokalizacích](/documentation/user/en/query/requirements/examples/fetching/dataInLocalesWithFilter.rest.json.md)</MDInclude>

</LS>

Jak můžete vidět, lokalizované atributy jsou dostupné jak pro českou, tak pro anglickou lokalizaci.
Entita je stále přítomna ve výsledku, protože filtrační podmínka vynucuje český kontext lokalizace, který je entitou splněn.

</Note>

</LS>

<LS to="e,j,c,r">

### Všechna data v lokalizacích

```evitaql-syntax
dataInLocalesAll()
```

`dataInLocalesAll` vám umožňuje získat atributy a asociovaná data ve všech dostupných lokalizacích. To je obvykle užitečné ve scénářích, kdy publikujete data z primárního datového zdroje a potřebujete vytvořit/aktualizovat všechna data najednou. Pokud k datům přistupujete jako klientská aplikace, pravděpodobně budete vždy chtít načítat data v konkrétní lokalizaci, což znamená, že použijete požadavek `dataInLocales` s jednou lokalizací nebo filtrační podmínku `entityLocaleEquals`.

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
<LS to="g">

<MDInclude sourceVariable="data.queryBrand.recordPage">[Výsledek načtení entity ve všech dostupných lokalizacích](/documentation/user/en/query/requirements/examples/fetching/dataInLocalesAll.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek načtení entity ve všech dostupných lokalizacích](/documentation/user/en/query/requirements/examples/fetching/dataInLocalesAll.rest.json.md)</MDInclude>

</LS>

Jak můžete vidět, entita je vrácena s českou a anglickou lokalizací, pro které jsou lokalizované atributy nebo asociovaná data dostupná.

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
        volitelný argument, který určuje, co se stane s nadřazenou entitou, jejíž požadované tělo nelze načíst;
        výchozí hodnota `MATCHING` přeruší řetězec těsně pod takovým rodičem, takže každý vrácený rodič nese
        tělo, o které jste požádali, zatímco `COMPLETE` takového rodiče v řetězci ponechá jako ukazatel bez těla a pokračuje
        v procházení nad ním (podrobnosti viz kapitola [chování rodičů v hierarchii](#chování-rodičů-v-hierarchii));
        argument nemá žádný efekt, pokud není přítomna podmínka `entityFetch`, protože bez ní není požadováno žádné tělo rodiče
        a nic nemůže selhat při načítání
        </p>
    </dd>
    <dt>requireConstraint:(entityFetch|stopAt)*</dt>
    <dd>
        volitelně jedna nebo více podmínek, které vám umožní definovat úplnost hierarchických entit a
        rozsah procházeného stromu hierarchie;
        může být přítomna kterákoliv nebo obě podmínky:
        <ul>
            <li>[entityFetch](fetching.md#entity-fetch)</li>
            <li>[stopAt](hierarchy.md#stop-at)</li>
        </ul>
    </dd>
</dl>

Požadavek `hierarchyContent` (<LS to="e,j,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/HierarchyContent.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/HierarchyContent.cs</SourceClass></LS>)
vám umožňuje přistupovat k informacím o hierarchickém umístění entity.

Pokud nejsou zadány žádné další podmínky, entita bude obsahovat celý řetězec primárních klíčů rodičů až ke kořeni
stromu hierarchie. Velikost řetězce můžete omezit pomocí podmínky `stopAt` – například pokud vás zajímá pouze přímý rodič každé vrácené entity, můžete použít podmínku `stopAt(distance(1))`. Výsledek je
podobný použití podmínky [`parents`](hierarchy.md#parents), ale je omezený tím, že neposkytuje informace
o statistikách a možnost vypsat sourozence rodičů entity. Na druhou stranu je jednodušší na použití – protože
hierarchické umístění je přímo dostupné v načteném objektu entity.

Pokud zadáte vnořenou podmínku [`entityFetch`](#entity-fetch), informace o hierarchii budou obsahovat těla
rodičovských entit v požadované šířce. Podmínka [`attributeContent`](#obsah-atributů) uvnitř `entityFetch` vám umožní
přistupovat k atributům rodičovských entit atd. Není však zaručeno, že každý rodič bude schopen poskytnout tělo,
o které žádáte – argument [chování rodičů v hierarchii](#chování-rodičů-v-hierarchii) rozhoduje, jak bude řetězec
vypadat, když některý z nich nemůže.

<Note type="info">

<NoteTitle toggles="true">

##### Která hierarchie je procházená pro entity v různých scopech?
</NoteTitle>

Přímý rodič je načten přímo z entity, rodiče nad ním z hierarchického indexu
[scope](../filtering/constant.md#scope), ve kterém entita žije. Entita žijící ve scope, který neindexuje
hierarchii, tedy hlásí pouze svého přímého rodiče. Dotaz, který zasahuje do více scope, načítá hierarchické
umístění každé entity v jejím vlastním scope a nepotřebuje pro to kontejner `inScope` – pouze filtr podmínky `stopAt`
`node` je vyhodnocen v každém procházeném scope, takže filtr na atribut, který je filtrovatelný jen v jednom scope, musí být
zabalen do kontejneru [`inScope`](../filtering/behavioral.md#in-scope) právě tam.

</Note>

Chcete-li načíst entitu se základními informacemi o hierarchii, použijte následující dotaz:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání lokalizovaného názvu značky](/documentation/user/en/query/requirements/examples/fetching/hierarchyContent.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek entity načtené s jejím hierarchickým umístěním
</NoteTitle>

Dotaz vrací následující hierarchii entity `Category`:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek načtení entity s hierarchickým umístěním](/documentation/user/en/query/requirements/examples/fetching/hierarchyContent.evitaql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek načtení entity s hierarchickým umístěním](/documentation/user/en/query/requirements/examples/fetching/hierarchyContent.rest.json.md)</MDInclude>

</LS>

Entita `Category` je vrácena s informacemi o hierarchii až ke kořeni stromu hierarchie.

</Note>

Pro ukázku složitějšího a užitečnějšího příkladu načtěme produkt s referencí na kategorii a pro tuto kategorii
načtěme celou její hierarchii až ke kořeni stromu hierarchie s atributy `code` a `name` těchto kategorií. Dotaz vypadá takto:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání lokalizovaného názvu značky](/documentation/user/en/query/requirements/examples/fetching/hierarchyContentViaReference.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek entity načtené s jejím hierarchickým umístěním
</NoteTitle>

Dotaz vrací následující produkt s referencí na celou hierarchii entit `Category`:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek načtení entity s hierarchickým umístěním](/documentation/user/en/query/requirements/examples/fetching/hierarchyContentViaReference.evitaql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek načtení entity s hierarchickým umístěním](/documentation/user/en/query/requirements/examples/fetching/hierarchyContentViaReference.rest.json.md)</MDInclude>

</LS>

Tento poměrně složitý příklad využívá požadavek [`referenceContent`](#referenční-obsah), který je popsán v následující
kapitole.

</Note>

</LS>

<LS to="g">

Pro přístup k informacím o hierarchickém umístění entity použijte pole `parentPrimaryKey` nebo `parents` (nebo obě).

Pole `parentPrimaryKey` vrací pouze primární klíč přímého rodiče entity. Pokud entita nemá žádného rodiče
(tj. je to kořenová entita), pole vrací `null`.

Pole `parents` vám umožní přistupovat k celému řetězci rodičovských entit až ke kořeni stromu hierarchie. Uvnitř
můžete použít standardní pole entity kromě pole `parents` pro načtené rodičovské entity. Pokud nejsou zadány žádné další argumenty,
seznam bude obsahovat celý řetězec rodičovských entit až ke kořeni stromu hierarchie. Velikost řetězce můžete omezit
pomocí argumentu `stopAt` – například pokud vás zajímá pouze přímý rodič každé vrácené entity,
můžete použít argument `stopAt: { distance: 1 }`. Argumenty přijímají speciální požadavky pro určení,
na kterém uzlu má být procházení hierarchie zastaveno.
Výsledek je podobný použití požadavku [`parents`](hierarchy.md#parents), ale je omezený tím, že neposkytuje
informace o statistikách a možnost vypsat sourozence rodičů entity. Na druhou stranu je jednodušší na použití –
protože hierarchické umístění je přímo dostupné v načteném objektu entity.

Není však zaručeno, že každý rodič bude schopen poskytnout tělo, které vyberete. Pole `parents` ukončí řetězec
pod prvním rodičem, který to nedokáže, takže vše, co vrací, nese požadované tělo; sourozenecké pole `parentsComplete`
vrací stejnou osu bez tohoto ořezu, přičemž takového rodiče hlásí jako ukazatel bez těla a pokračuje nad ním.
Podrobnosti najdete v kapitole [chování rodičů v hierarchii](#chování-rodičů-v-hierarchii).

Chcete-li načíst entitu se základními informacemi o hierarchii, použijte následující dotaz:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání lokalizovaného názvu značky](/documentation/user/en/query/requirements/examples/fetching/hierarchyContent.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek entity načtené s jejím hierarchickým umístěním
</NoteTitle>

Dotaz vrací následující hierarchii entity `Category`:

<MDInclude sourceVariable="data.queryCategory.recordPage">[Výsledek načtení entity s hierarchickým umístěním](/documentation/user/en/query/requirements/examples/fetching/hierarchyContent.graphql.json.md)</MDInclude>

Entita `Category` je vrácena s informacemi o hierarchii až ke kořeni stromu hierarchie.

</Note>

Pro ukázku složitějšího a užitečnějšího příkladu načtěme produkt s referencí na kategorii a pro tuto kategorii
načtěme celou její hierarchii až ke kořeni stromu hierarchie s atributy `code` a `name` těchto kategorií. Dotaz vypadá takto:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání lokalizovaného názvu značky](/documentation/user/en/query/requirements/examples/fetching/hierarchyContentViaReference.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek entity načtené s jejím hierarchickým umístěním
</NoteTitle>

Dotaz vrací následující produkt s referencí na celou hierarchii entit `Category`:

<MDInclude sourceVariable="data.queryProduct.recordPage">[Výsledek načtení entity s hierarchickým umístěním](/documentation/user/en/query/requirements/examples/fetching/hierarchyContentViaReference.graphql.json.md)</MDInclude>

Tento poměrně složitý příklad využívá [referenční pole kategorie](#referenční-obsah), které je popsáno v následující
kapitole.

</Note>

</LS>

<Note type="info">

<NoteTitle toggles="true">

##### Chování rodičů v hierarchii
</NoteTitle>

Nadřazená entita může v hierarchickém stromu sedět, ale přesto nemusí být schopna poskytnout tělo, o které jste požádali. Existují tři
způsoby, jak k tomu může dojít:

- rodič **nemá žádná data v lokalizaci, podle které dotaz filtruje** – požádali jste o anglickou variantu stromu s
  podmínkou [`entityLocaleEquals`](../filtering/locale.md#entity-locale-equals) a jedna z rodičovských kategorií
  existuje pouze v češtině;
- rodič **byl smazán**, zatímco entita pod ním stále odkazuje na jeho primární klíč;
- primární klíč rodiče **nikdy nepatřil žádné entitě** – evitaDB nevynucuje referenční integritu na primárním klíči rodiče,
  takže entita může být legitimně vytvořena s rodičem, který bude indexován později.

Osa rodičů je procházená od přímého rodiče směrem vzhůru a
<LS to="e,j,c">první volitelný argument požadavku `hierarchyContent`</LS><LS to="r">argument `parentsBehaviour`
požadavku `hierarchyContent`</LS><LS to="g">pole, které vyberete</LS> určuje, co se stane, když
takového rodiče dosáhne:

- **MATCHING**: řetězec je přerušen těsně pod tímto rodičem – ani on, ani nic nad ním není vráceno. Každý rodič, kterého
  obdržíte, tedy nese tělo, o které jste požádali, za cenu těch, které nikdy neuvidíte.
- **COMPLETE**: každý rodič je vrácen. Ten, který nemůže poskytnout tělo, je hlášen jako ukazatel bez těla nesoucí
  pouze svůj primární klíč a procházení pokračuje nad ním. Rodič **s** tělem se tedy může objevit nad rodičem bez těla,
  a váš kód na to musí být připraven.

Poslední dva případy – smazaný rodič a primární klíč rodiče, který nikdy nepatřil žádné entitě – přeruší strom v tomto bodě,
takže nad tímto přerušením už evitaDB nemá co načíst. `COMPLETE` pak řetězec ukončí na tomto ukazateli bez těla místo pokračování za něj,
a `MATCHING` jej ukončí těsně pod ním. Ukazatel má stále svou hodnotu: říká vám, že původ entity sahá dál, než vám evitaDB může ukázat,
což je přesně to, co `MATCHING` skrývá.

`MATCHING` je výchozí, takže existující dotaz vrací přesně to, co vracel před existencí tohoto argumentu.
Použijte `COMPLETE`, když potřebujete rodiče *nad* tím, který nelze načíst – typickým případem je breadcrumb, který musí sahat až ke kořeni,
i když jeden z jeho uzlů není přeložen – a buďte připraveni zobrazit ukazatele bez těla, které s sebou přináší.

Chování je definováno podle **požadovaného** těla, takže rozhoduje pouze tehdy, když je co požadovat.
<LS to="e,j,c,r">`hierarchyContent()` bez vnořené podmínky `entityFetch`</LS><LS to="g">Výběr `parents` nebo
`parentsComplete`, který nepožaduje nic kromě primárního klíče</LS> nepožaduje žádné tělo rodiče,
nic nemůže selhat při načítání a celý řetězec primárních klíčů rodičů entity – až ke kořeni nebo k přerušení stromu –
je vrácen v obou chováních.

<LS to="e,j,c">

**Pozor na kombinování dvou požadavků `hierarchyContent`.** Dva požadavky `hierarchyContent` v jednom
`entityFetch` jsou zredukovány na jeden a redukce rozšiřuje, nikoli zužuje. Zkratka `entityFetchAllContent()` už obsahuje
holý `hierarchyContent()`, takže zápis
`entityFetchAllContentAnd(hierarchyContent(stopAt(distance(1))))` vytvoří právě takový pár – a protože chybějící
omezení je širší z obou, **omezení `stopAt(distance(1))` je ignorováno** a je načten celý řetězec rodičů.
Jde o stejné rozšíření, které způsobuje, že [`attributeContentAll`](#všechny-atributy) pohltí
`attributeContent("code")` napsané vedle něj. Pokud potřebujete omezení, nežádejte o celý obsah entity vedle něj.

Chování rodičů však redukci přežije: požadavek, který nežádá žádné tělo rodiče, neudává žádnou preferenci,
takže `entityFetchAllContentAnd(hierarchyContent(COMPLETE, entityFetch(attributeContentAll())))` opravdu načte
celý řetězec. Pouze když **oba** požadavky žádají těla rodičů a uvádějí různá chování, dotaz selže – stejně jako když oba obsahují
`stopAt` a dvě omezení se liší. Ani jedno chování není nadmnožinou druhého, takže evitaDB odmítne hádat, které jste mysleli,
místo aby potichu vybrala jedno.

</LS>

<LS to="g">

Chování není v GraphQL uvedeno jako argument – každá z obou hodnot má na objektu hierarchické entity vlastní pole:

- **`parents`** hlásí osu podle `MATCHING`. Jeho název, typ a argumenty jsou stejné jako dříve a
  vrácené prvky jsou objekty entity – ale nyní je v tom upřímný: kde rodič nemohl být materializován,
  seznam tam končí, místo aby pokračoval prvky nesoucími pouze primární klíč.
- **`parentsComplete`** hlásí stejnou osu podle `COMPLETE`. Protože jeho prvky jsou buď entita, nebo ukazatel bez těla,
  pole vrací **unii** nehierarchického objektu entity a objektu ukazatele na rodiče pojmenovaného podle kolekce –
  pro entitu `Category` jsou to `NonHierarchicalCategory` a `CategoryCompleteParentPointer` – takže
  vybíráte z něj pomocí inline fragmentů a můžete je rozlišit podle `__typename`.

Obě pole přijímají stejný argument `stopAt` jako dříve. Výběr obou najednou je povolen a stojí jeden fetch,
ale oba argumenty `stopAt` musí být stejné – server sestaví jeden požadavek `hierarchyContent` z unie obou výběrových sad
a odmítne hádat, které z dvou různých omezení jste mysleli.

</LS>

<LS to="r">

Chování je argumentem požadavku `hierarchyContent`, pojmenovaným `parentsBehaviour` v těle REST dotazu a
přijímá hodnoty `COMPLETE` a `MATCHING` popsané výše. To, kterou z nich jste zadali, pak určuje, kterou
vlastnost vrácené entity číst:

- **`parentEntity`** vždy hlásí osu podle `MATCHING` – řetězec rodičovských těl přerušený pod prvním rodičem,
  který nemohl být materializován. Jeho název a význam jsou stejné jako dříve a nyní je upřímný ke svému typu:
  kdykoli byla požadována těla rodičů, řetězec, který nese, už neobsahuje ukazatel bez těla, kde dříve mohl.
  `hierarchyContent`, který nežádá **žádné** tělo rodiče, nemá co selhat a hlásí celý řetězec primárních klíčů zde,
  takže vlastnost je typu `oneOf` objektu entity a ukazatele na rodiče bez těla pojmenovaného podle kolekce –
  `Category` a `CategoryParentPointer` pro entitu `Category`. Tyto dva tvary se nikdy nemísí v jedné odpovědi:
  ať už váš požadavek vytvoří jakýkoli, celý řetězec je z něj složen.
- **`parentEntityComplete`** hlásí stejnou osu podle `COMPLETE` a její prvky jsou typu `oneOf`
  objektu entity a ukazatele na rodiče bez těla – `Category` a `CategoryCompleteParentPointer`. Vlastnost je
  zapsána pouze tehdy, když načtený řetězec opravdu obsahuje takový ukazatel; když každý rodič mohl být materializován,
  oba pohledy jsou identické a je vrácen pouze `parentEntity`.

  Obě osy se vnořují přes vlastnost, ze které jsou čteny, takže nemohou sdílet jeden objekt ukazatele: 
  `CategoryParentPointer` nese `parentEntity` a `CategoryCompleteParentPointer` nese `parentEntityComplete`.
  Oba objekty ukazatelů jsou uzavřené (`additionalProperties: false`), což dělá každý `oneOf` jednoznačným –
  materializovaný rodič nese `version`, kterou větev ukazatele odmítá, a rodič bez těla postrádá vlastnosti `version`, `scope`
  a lokalizaci, které větev entity vyžaduje.

Dejte pozor na tvar, který má ořez `MATCHING`, když **přímý rodič** nemůže poskytnout tělo: v takovém případě není vráceno vůbec nic
a `parentEntity` **zcela chybí v odpovědi** – stejně jako u kořenové entity, která opravdu žádného rodiče nemá.
Pokud potřebujete tyto dva případy rozlišit nebo potřebujete rodiče nad přímým, čtěte řetězec přes `parentEntityComplete`.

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
        volitelný argument typu <LS to="e,j,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/PriceContentMode.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/PriceContentMode.cs</SourceClass></LS>
        enum, který vám umožňuje určit, zda se mají pro entitu načíst všechny, vybrané nebo žádné cenové záznamy:

        - **NONE**: pro entitu nebudou načteny žádné ceny (ani pokud filtr obsahuje cenové omezení)
        - **RESPECTING_FILTER**: budou načteny pouze ceny v cenových seznamech vybraných filtrem
        - **ALL**: budou načteny všechny ceny entity (bez ohledu na cenové omezení ve filtru)

    </dd>
    <dt>argument:string*</dt>
    <dd>
        volitelný jeden nebo více řetězcových argumentů představujících názvy cenových seznamů, které se přidají do seznamu cenových seznamů předaných v
        cenovém omezení filtru, které dohromady tvoří množinu cenových seznamů, pro které se mají ceny entity načíst
    </dd>
</dl>

Požadavek `priceContent` (<LS to="e,j,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/PriceContent.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/PriceContent.cs</SourceClass></LS>)
vám umožňuje přistupovat k informacím o cenách entity.

Pokud je použit režim `RESPECTING_FILTER`, požadavek `priceContent` načte pouze ceny vybrané
omezením [`priceInPriceLists`](../filtering/price.md#cena-v-cenových-seznamech). Pokud je zadán enum `NONE`, nejsou vráceny žádné
ceny, pokud je zadán enum `ALL`, jsou vráceny všechny ceny entity bez ohledu na
omezení `priceInPriceLists` ve filtru (omezení stále určuje, zda je entita vůbec vrácena).

Do seznamu cenových seznamů předaných v omezení `priceInPriceLists` můžete také přidat další cenové seznamy tím, že
uvedete názvy cenových seznamů jako řetězcové argumenty požadavku `priceContent`. To je užitečné, pokud chcete
načíst neindexované ceny entity, které nelze (a ani nemají být) použity pro filtrování entit, ale přesto je chcete
načíst pro zobrazení uživateli v UI.

<LS to="r">

U entit, které mají vnitřní zpracování záznamů `LOWEST_PRICE` nebo `SUM`, je vrácena vlastnost `multiplePricesForSaleAvailable`,
která indikuje, zda je k dispozici více _unikátních_ cen k prodeji (seskupených podle `innerRecordId`).
Je důležité si uvědomit, že nevrací pouze počet všech cen k prodeji.
Místo toho používá omezení [`priceType`](price.md#typ-ceny) k určení jedinečnosti každé
cenové hodnoty. To znamená, že i když jsou například 3 ceny k prodeji, ale všechny mají stejnou hodnotu, tato vlastnost
vrátí `false`. To je obzvláště užitečné pro
UI k určení, zda zobrazit cenové rozpětí, nebo pouze jednu cenu, aniž by bylo nutné načítat všechny ceny k prodeji.

</LS>

Chcete-li získat entitu s cenami, podle kterých filtrujete, použijte následující dotaz:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání entity s cenami a referenční cenou](/documentation/user/en/query/requirements/examples/fetching/priceContent.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek entity načtené s jejími vybranými cenami
</NoteTitle>

Dotaz vrací následující seznam cen entity `Product`:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené s jejími vybranými cenami](/documentation/user/en/query/requirements/examples/fetching/priceContent.evitaql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené s jejími vybranými cenami](/documentation/user/en/query/requirements/examples/fetching/priceContent.rest.json.md)</MDInclude>

</LS>

Jak můžete vidět, jsou vráceny ceny pro filtrované cenové seznamy *employee-basic-price* a *basic*. Tento dotaz je
ekvivalentní použití aliasu [`priceContentRespectingFilter`](#obsah-cen-respektující-filtr).

</Note>

### Obsah cen respektující filtr

```evitaql-syntax
priceContent(
    argument:string*
)
```

<dl>
    <dt>argument:string*</dt>
    <dd>
        volitelný jeden nebo více řetězcových argumentů představujících názvy cenových seznamů, které se přidají do seznamu cenových seznamů předaných v
        cenovém omezení filtru, které dohromady tvoří množinu cenových seznamů, pro které se mají ceny entity načíst
    </dd>
</dl>

Požadavek `priceContentRespectingFilter` (<LS to="e,j,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/PriceContent.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/PriceContent.cs</SourceClass></LS>)
vám umožňuje přistupovat k informacím o cenách entity. Načítá pouze ceny vybrané
omezením [`priceInPriceLists`](../filtering/price.md#cena-v-cenových-seznamech).

Do seznamu cenových seznamů předaných v omezení `priceInPriceLists` můžete také přidat další cenové seznamy tím, že
uvedete názvy cenových seznamů jako řetězcové argumenty požadavku `priceContent`. To je užitečné, pokud chcete
načíst neindexované ceny entity, které nelze (a ani nemají být) použity pro filtrování entit, ale přesto je chcete
načíst pro zobrazení uživateli v UI.

Tento požadavek je pouze variantou obecného požadavku [`priceContent`](#obsah-cen).

Chcete-li získat entitu s cenami, podle kterých filtrujete, a *referenční* cenou navíc, použijte následující dotaz:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání entity s filtrovanými cenami a referenční cenou](/documentation/user/en/query/requirements/examples/fetching/priceContentRespectingFilter.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek entity načtené s jejími vybranými cenami a referenční cenou
</NoteTitle>

Dotaz vrací následující seznam cen entity `Product`:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené s jejími vybranými cenami a referenční cenou](/documentation/user/en/query/requirements/examples/fetching/priceContentRespectingFilter.evitaql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené s jejími vybranými cenami a referenční cenou](/documentation/user/en/query/requirements/examples/fetching/priceContentRespectingFilter.rest.json.md)</MDInclude>

</LS>

Jak můžete vidět, jsou vráceny ceny pro filtrované cenové seznamy *employee-basic-price* a *basic*, stejně jako
cena v *reference* cenových seznamech požadovaných požadavkem `priceContent`.

</Note>

### Obsah všech cen

```evitaql-syntax
priceContentAll()
```

Požadavek `priceContentAll` (<LS to="e,j,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/PriceContent.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/PriceContent.cs</SourceClass></LS>)
vám umožňuje přistupovat ke všem informacím o cenách entity bez ohledu na omezení filtrování uvedená
v dotazu.

Tento požadavek je pouze variantou obecného požadavku [`priceContent`](#obsah-cen).

Chcete-li získat entitu se všemi jejími cenami, použijte následující dotaz:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání entity s cenami a referenční cenou](/documentation/user/en/query/requirements/examples/fetching/priceContentAll.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek entity načtené se všemi jejími cenami
</NoteTitle>

Dotaz vrací následující seznam cen entity `Product`:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené se všemi jejími cenami](/documentation/user/en/query/requirements/examples/fetching/priceContentAll.evitaql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené se všemi jejími cenami](/documentation/user/en/query/requirements/examples/fetching/priceContentAll.rest.json.md)</MDInclude>

</LS>

Jak můžete vidět, jsou vráceny všechny ceny entity ve všech dostupných měnách – nejen filtrované cenové seznamy
*employee-basic-price* a *basic*. Díky `priceContentAll` máte přehled o všech cenách entity.

</Note>

</LS>
<LS to="g">

Pro načtení informací o cenách entity je v rámci entity k dispozici několik různých polí: `priceForSale`,
`allPricesForSale`, `multiplePricesForSaleAvailable` a `prices`.
Každé má jiný účel a vrací různé informace.

Objekt ceny vrací různá data, která může server formátovat pro zobrazení uživateli. Konkrétně
skutečné číselné hodnoty cen v objektu ceny lze získat naformátované podle zadané lokalizace a mohou dokonce
obsahovat symbol měny. Toto je řízeno argumenty `formatted` a `withCurrency` u příslušných polí objektu ceny.
Lokalizace je buď odvozena z kontextu dotazu
(buď z lokalizovaného unikátního atributu ve filtru, nebo z omezení `entityLocaleEquals` ve filtru), nebo může být zadána
přímo u nadřazeného pole ceny argumentem `locale`.

### Ceny k prodeji

Pole `priceForSale` vrací jeden objekt ceny představující cenu k prodeji entity.
Ve výchozím nastavení je tato cena [vypočítána na základě vstupních omezení filtru](../filtering/price.md), konkrétně:
`priceInPriceLists`, `priceInCurrency` a `priceValidIn`. Toto je očekávaný nejběžnější případ použití, protože
také filtruje vrácené entity podle těchto podmínek.

<SourceCodeTabs langSpecificTabOnly>

[Získání entity s cenou k prodeji](/documentation/user/en/query/requirements/examples/fetching/priceForSaleField.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek entity načtené s její cenou k prodeji na základě omezení filtru
</NoteTitle>

Dotaz vrací následující cenu k prodeji entity `Product`:

<MDInclude sourceVariable="data.queryProduct.recordPage">[Výsledek entity načtené s její cenou k prodeji](/documentation/user/en/query/requirements/examples/fetching/priceForSaleField.graphql.json.md)</MDInclude>

Jak můžete vidět, je vrácena cena k prodeji odpovídající omezením filtru.

</Note>

Alternativně, pokud nechcete filtrovat entity podle cenových omezení filtru, ale přesto chcete vypočítat a načíst
konkrétní cenu k prodeji, můžete určit, kterou cenu k prodeji chcete vypočítat, pomocí argumentů `priceLists`, `currency` a
`validIn`/`validNow` přímo u pole `priceForSale`. Tyto dva přístupy můžete dokonce kombinovat,
v takovém případě argumenty u polí `priceForSale` jednoduše přepíší odpovídající cenová omezení použitá ve filtru.
Teoreticky tak můžete filtrovat entity podle jiných cenových podmínek, než které použijete pro výpočet vrácené ceny k prodeji.

<SourceCodeTabs langSpecificTabOnly>

[Získání entity s cenou k prodeji na základě vlastních argumentů](/documentation/user/en/query/requirements/examples/fetching/priceForSaleFieldWithArguments.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek entity načtené s její cenou k prodeji na základě vlastních argumentů
</NoteTitle>

Dotaz vrací následující cenu k prodeji entity `Product`:

<MDInclude sourceVariable="data.queryProduct.recordPage">[Výsledek entity načtené s její cenou k prodeji](/documentation/user/en/query/requirements/examples/fetching/priceForSaleFieldWithArguments.graphql.json.md)</MDInclude>

Jak můžete vidět, je vrácena cena k prodeji odpovídající vlastním argumentům.

</Note>

Podobně můžete použít `allPricesForSale`, což je téměř stejné jako `priceForSale`, ale vrací všechny ceny k prodeji
entity seskupené podle `innerRecordId`. To má obvykle smysl pouze pro hlavní produkty s variantami
(tj. zpracování vnitřních záznamů `LOWEST_PRICE`), kde má hlavní produkt ceny pro všechny své varianty a můžete tak
získat (a zobrazit) ceny k prodeji pro každou variantu (nebo nějaký rozsah). Pro zpracování `NONE` toto pole vždy vrátí
maximálně jednu skutečnou cenu k prodeji. Pro zpracování `SUM` vrátí ceny k prodeji pro každý `innerRecordId` stejným způsobem
jako pro `FIRST_OCCURNCE`, ale použití je omezené.

Vrácený seznam cen je seřazen podle hodnoty ceny od nejnižší po nejvyšší v závislosti na použití omezení [`priceType`](price.md#typ-ceny).

Existuje také jednodušší pole `multiplePricesForSaleAvailable`, které vrací boolean určující, zda je k dispozici více
_unikátních_ cen k prodeji. Je důležité si uvědomit, že nevrací pouze počet `allPricesForSale`.
Místo toho používá omezení [`priceType`](price.md#typ-ceny) k určení jedinečnosti každé
cenové hodnoty. To znamená, že i když jsou například 3 ceny k prodeji, ale všechny mají stejnou hodnotu, toto pole
vrátí `false` (na rozdíl od `allPricesForSale`, které by vrátilo všechny ceny). To je obzvláště užitečné pro
UI k určení, zda zobrazit cenové rozpětí, nebo pouze jednu cenu, aniž by bylo nutné načítat všechny ceny k prodeji.

<SourceCodeTabs langSpecificTabOnly>

[Získání entity se všemi cenami k prodeji](/documentation/user/en/query/requirements/examples/fetching/allPricesForSaleField.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek entity načtené se všemi jejími cenami k prodeji na základě omezení filtru
</NoteTitle>

Dotaz vrací následující ceny k prodeji entity `Product`:

<MDInclude sourceVariable="data.queryProduct.recordPage">[Výsledek entity načtené se všemi jejími cenami k prodeji](/documentation/user/en/query/requirements/examples/fetching/allPricesForSaleField.graphql.json.md)</MDInclude>

Jak můžete vidět, je vrácena cena k prodeji odpovídající omezením filtru, stejně jako všechny ostatní ceny k prodeji a
příznak, že je k dispozici více cen k prodeji.

</Note>

</LS>
<LS to="g,r">

### Rozsah cen k prodeji

Při vykreslování výpisů kategorií nebo karet hlavních produktů chce typický e-shop zobrazit kanonickou prodejní
cenu spolu s rozsahem "od / do" napříč variantami (např. _"iPad 10 — od €479 do €528"_) bez stránkování
přes `allPricesForSale` a skládání na straně klienta. Dvě sourozenecká pole, `priceForSaleMin` a `priceForSaleMax`,
vrací přesně tuto dvojici mezí – obě jsou vypočítána ze stejných filtrů měny / platnosti / cenového seznamu jako
`priceForSale`, takže všechny tři hodnoty jsou přímo porovnatelné.

Sémantika závisí na strategii [zpracování vnitřních záznamů](../filtering/price.md#výběr-prodejní-ceny-v-kostce)
entity:

- **`NONE`** — `priceForSaleMin == priceForSaleMax == priceForSale` (jeden kandidát na prodejní cenu).
- **`LOWEST_PRICE`** — `priceForSaleMin == priceForSale` (nejlevnější prodejní cena na vnitřní záznam),
  `priceForSaleMax` je nejdražší prodejní cena na vnitřní záznam.
- **`SUM`** — `priceForSaleMin` a `priceForSaleMax` jsou nejlevnější a nejdražší složky na vnitřní záznam;
  `priceForSale` je součtová (sečtená) cena napříč všemi složkami.

Meze využívají stejný interní výpočet jako `priceForSale`, takže požadavek na všechny tři sourozence na stejné entitě
stojí stejně jako požadavek pouze na `priceForSale`.

</LS>
<LS to="g">

Obě pole přijímají stejné argumenty (`priceLists`, `currency`, `validIn`, `validNow`, `locale`) jako `priceForSale`;
pokud nejsou zadány, použijí cenová omezení okolního dotazu.

<SourceCodeTabs langSpecificTabOnly>

[Získání entity s cenou k prodeji a jejím rozsahem variant](/documentation/user/en/query/requirements/examples/fetching/priceForSaleRangeField.graphql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek entity načtené s rozsahem cen k prodeji

</NoteTitle>

Dotaz vrací kanonickou prodejní cenu spolu s nejnižší a nejvyšší cenou variant:

<MDInclude sourceVariable="data.queryProduct.recordPage">[Výsledek entity načtené s rozsahem cen k prodeji](/documentation/user/en/query/requirements/examples/fetching/priceForSaleRangeField.graphql.json.md)</MDInclude>

Meze odrážejí nejlevnější a nejdražší cenu za variantu, zatímco `priceForSale` je vypočtená prodejní
cena samotné hlavní entity.

</Note>

</LS>
<LS to="r">

Obě pole jsou emitována spolu s `priceForSale` vždy, když je v požadavku na načtení entity přítomen požadavek `priceContent`
(např. `priceContentRespectingFilter`); meze odrážejí cenová omezení v okolní klauzuli `filterBy`.

<SourceCodeTabs langSpecificTabOnly>

[Získání entity s cenou k prodeji a jejím rozsahem variant](/documentation/user/en/query/requirements/examples/fetching/priceForSaleRangeField.rest)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek entity načtené s rozsahem cen k prodeji

</NoteTitle>

Odpověď obsahuje kanonickou prodejní cenu spolu s nejnižší a nejvyšší cenou variant jako sourozence
`priceForSale`:

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené s rozsahem cen k prodeji](/documentation/user/en/query/requirements/examples/fetching/priceForSaleRangeField.rest.json.md)</MDInclude>

Meze odrážejí nejlevnější a nejdražší cenu za variantu, zatímco `priceForSale` je vypočtená prodejní
cena samotné hlavní entity.

</Note>

</LS>
<LS to="g">

### Doprovodné ceny

Někdy můžete potřebovat nejen konkrétní [cenu k prodeji](#ceny-k-prodeji), ale také její doprovodné ceny, např.
referenční cenu (používanou pouze pro porovnání, protože je obvykle vyšší než cena k prodeji).
Tento výpočet se stává poměrně složitým, když musíme pracovat s cenami s různým zpracováním vnitřních záznamů
([LOWEST_PRICE, SUM](https://evitadb.io/documentation/query/filtering/price#price-for-sale-selection-in-a-nutshell)).
V takových případech musí doprovodné ceny správně odrážet ceny k prodeji pro každý vnitřní záznam. Ceny lze
vypočítat jak z indexovaných, tak neindexovaných cenových seznamů. Řídí se stejnými [pravidly výpočtu](/documentation/user/en/deep-dive/price-for-sale-calculation.md) jako cena k prodeji,
ale počítají se pouze z entit, které jsou zahrnuty do výpočtu ceny k prodeji.

Tyto ceny můžete snadno vypočítat pomocí pole `accompanyingPrice` v rámci polí `priceForSale` nebo `allPricesForSale`.
Tímto způsobem bude požadovaná doprovodná cena vždy odkazovat na nadřazenou cenu k prodeji (i na vlastní). Jediným
možným argumentem je `priceLists`, který určuje, pro které cenové seznamy má být doprovodná cena vypočítána
(pořadí cenových seznamů určuje prioritu stejně jako u polí `priceForSale` a `allPricesForSale`).
Ostatní parametry budou zděděny z požadavku na nadřazenou cenu k prodeji.

Můžete vypočítat více doprovodných cen najednou, ale musíte zadat název každé doprovodné ceny, abyste je mohli
od sebe odlišit.

Následující dotaz požaduje výpočet ceny k prodeji i referenční ceny pro vypočítanou cenu k prodeji:

Předveďme si tento princip na složitějším příkladu:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad dotazu pro výpočet různých doprovodných cen](/documentation/user/en/query/requirements/examples/fetching/accompanying-price-content.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledky výpočtu různých doprovodných cen

</NoteTitle>

V našem příkladu jsme vybrali produkt se strategií zpracování vnitřních záznamů `LOWEST_PRICE` pro výpočet ceny k prodeji.
Zároveň jsme požadovali dvě doprovodné ceny.

1. první nemá název ani zadané cenové seznamy, bude vypočítána jako `default` doprovodná cena podle pořadí cenových seznamů definovaného v požadavku `defaultAccompanyingPriceLists`;
2. druhá má název `special` a pro výpočet ceny používá cenové seznamy `employee-basic-price` a `b2b-basic-price`;

Výsledky dotazu, který tyto ceny vypočítává, jsou uvedeny níže:

<MDInclude sourceVariable="data.queryProduct.recordPage">[Výsledky výpočtu různých doprovodných cen](/documentation/user/en/query/requirements/examples/fetching/accompanying-price-content.graphql.json.md)</MDInclude>

Protože byla použita strategie `LOWEST_PRICE`, cena k prodeji se počítá zvlášť pro každý vnitřní záznam produktu
a poté je vybrána nejnižší cena. Následně jsou vypočítány doprovodné ceny, ale pouze z cen, které sdílí
stejný vnitřní záznam jako cena k prodeji.

Pokud by byla použita strategie `SUM`, doprovodné ceny by byly vypočítány pouze pro ceny vztahující se k vnitřním záznamům,
které jsou součástí výpočtu ceny k prodeji. Proto i když existují ceny pro cenové seznamy použité v
`default` nebo `special` doprovodných cenách, nebyly by součástí součtové ceny `default` nebo `special`, protože jejich
prodejní protějšek neexistuje.

</Note>

Další dotaz je téměř totožný s předchozím, pouze navíc počítá všechny ceny k prodeji a jejich referenční ceny pro
vnitřní záznamy:

<SourceCodeTabs langSpecificTabOnly>

[Získání entity se všemi cenami k prodeji a referenčními cenami](/documentation/user/en/query/requirements/examples/fetching/allPricesForSaleFieldWithReferencePrices.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek entity načtené s jejími cenami k prodeji a referenčními cenami
</NoteTitle>

Dotaz vrací následující všechny ceny k prodeji a referenční ceny entity `Product`:

<MDInclude sourceVariable="data.queryProduct.recordPage">[Výsledek entity načtené s jejími cenami k prodeji a referenčními cenami](/documentation/user/en/query/requirements/examples/fetching/allPricesForSaleFieldWithReferencePrices.graphql.json.md)</MDInclude>

Jak můžete vidět, jsou vráceny ceny k prodeji i vlastní referenční ceny.

</Note>

### Ceny

Pole `prices` vrací všechny ceny entity. Jak indexované, tak neindexované.

<SourceCodeTabs langSpecificTabOnly>

[Získání entity se všemi cenami](/documentation/user/en/query/requirements/examples/fetching/pricesField.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek entity načtené se všemi jejími cenami
</NoteTitle>

Dotaz vrací následující seznam všech cen entity `Product`:

<MDInclude sourceVariable="data.queryProduct.recordPage">[Výsledek entity načtené se všemi jejími cenami](/documentation/user/en/query/requirements/examples/fetching/pricesField.graphql.json.md)</MDInclude>

Jak můžete vidět, je vrácen seznam cen.

</Note>

Pokud však potřebujete pouze konkrétní seznam cen, můžete vrácené ceny filtrovat pomocí argumentů `priceLists` a `currency`.
Na rozdíl od ostatních cenových polí toto pole nepřebírá data z omezení filtru, protože by to ztížilo
vrácení všech cen.

<SourceCodeTabs langSpecificTabOnly>

[Získání entity s filtrovanými všemi cenami](/documentation/user/en/query/requirements/examples/fetching/pricesFieldFiltered.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek entity načtené s filtrovanými všemi jejími cenami
</NoteTitle>

Dotaz vrací následující seznam všech cen entity `Product`:

<MDInclude sourceVariable="data.queryProduct.recordPage">[Výsledek entity načtené se všemi jejími cenami](/documentation/user/en/query/requirements/examples/fetching/pricesFieldFiltered.graphql.json.md)</MDInclude>

Jak můžete vidět, je vrácen filtrovaný seznam cen.

</Note>

</LS>

## Referenční obsah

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
        nepovinný argument, pokud je nastaven na `EXISTING`, vrací se pouze existující reference na spravované entity;
        výchozí chování je nastaveno na `ANY`, což vrací všechny reference nastavené na entitě, bez ohledu na to,
        zda ukazují na existující nebo neexistující entity (pro více detailů viz kapitolu [chování spravovaných referencí](#chování-spravovaných-referencí))
        </p>
    </dd>
    <dt>argument:string+</dt>
    <dd>
        jeden nebo více řetězcových argumentů představujících názvy referencí, které se mají pro entitu načíst;
        pokud je v argumentu zadáno více názvů, jakékoli odpovídající omezení ve stejném kontejneru `referenceContent`
        se vztahuje na všechny z nich;
        pokud nejsou zadány žádné, načtou se všechny reference a jakákoli odpovídající omezení ve stejném kontejneru
        `referenceContent` se vztahují na všechny z nich
    </dd>
    <dt>filterConstraint:filterBy?</dt>
    <dd>
        <p>
        nepovinné filtrační omezení, které umožňuje filtrovat reference, které se mají pro entitu načíst;
        filtrační omezení je cíleno na atributy reference, takže pokud chcete filtrovat podle vlastností referencované
        entity, musíte použít omezení [`entityHaving`](../filtering/references.md#entity-having)
        </p>
        <p>
        filtr je vyhodnocován na každé referenci každé vrácené entity samostatně a nepotřebuje index, viz
        [filtrování referencí](#filtrování-referencí)
        </p>
        <p>
        samotné [`entityLocaleEquals`](../filtering/locale.md#entity-locale-equals) v tomto filtru je vyhodnocováno
        vůči jazykovým verzím entity, která reference vlastní. Entita bez dat v dané jazykové verzi nezíská žádné reference,
        zatímco entita s daty v ní si ponechá i reference na entity, které žádná data nemají. Pro filtrování referencí
        podle jazykové verze referencované entity zabalte omezení do `entityHaving`.
        </p>
        <p>
        těla referencovaných entit a jejich řazení používají jazykovou verzi pojmenovanou `entityHaving` tohoto filtru,
        kterou neuzavírá žádné `or`, `not` ani `inScope`; těla skupin a jejich řazení používají jazykovou verzi pojmenovanou
        takovým `groupHaving`. Úroveň bez vlastního určení přebírá jazykovou verzi filtru reference, poté jazykovou verzi
        vlastníka. Každé načtení těla může také použít [`dataInLocales`](#data-v-lokalizacích) pro určení, která lokalizovaná
        data se mají načíst
        </p>
    </dd>
    <dt>orderConstraint:orderBy?</dt>
    <dd>
        nepovinné řadicí omezení, které umožňuje seřadit načtené reference; řadicí omezení je cíleno
        na atributy reference, takže pokud chcete řadit podle vlastností referencované entity, musíte použít
        omezení [`entityProperty`](../ordering/references.md#entity-property)
    </dd>
    <dt>requireConstraint:entityFetch?</dt>
    <dd>
        nepovinné požadavkové omezení, které umožňuje načíst tělo referencované entity; omezení `entityFetch`
        může obsahovat vnořený `referenceContent` s dalším omezením `entityFetch` / `entityGroupFetch`,
        což umožňuje načítat entity grafově do "nekonečné" hloubky
    </dd>
    <dt>requireConstraint:entityGroupFetch?</dt>
    <dd>
        nepovinné požadavkové omezení, které umožňuje načíst tělo skupiny referencované entity; omezení `entityGroupFetch`
        může obsahovat vnořený `referenceContent` s dalším omezením `entityFetch` / `entityGroupFetch`,
        což umožňuje načítat entity grafově do "nekonečné" hloubky
    </dd>
    <dt>requireConstraint:(page|strip)?</dt>
    <dd>
        nepovinné požadavkové omezení, které umožňuje omezit počet vrácených referencí, pokud jich je
        velké množství; omezení `page` umožňuje stránkovat reference, zatímco omezení `strip`
        umožňuje určit offset a limit pro vrácené reference
    </dd>
</dl>

Prázdný seznam ve výrobní metodě Javy nebo navázaný seznam EvitaQL požaduje **všechny reference**. Null pole v Javě má
stejný význam. V EvitaQL navazujte prázdný seznam explicitně; osamocený seznamový parametr navázaný na null je
syntaktická chyba. Použijte `referenceContentAll()`, pokud není potřeba žádný výběr.
Položky se jménem null jsou odmítnuty jak výrobní metodou Javy, tak EvitaQL.
Také skalární název reference null je odmítnut. Literál `referenceContent()` se neparsuje.

Požadavek `referenceContent` (<LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/ReferenceContent.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/ReferenceContent.cs</SourceClass></LS>)
umožňuje přistupovat k informacím o referencích, které entita má vůči jiným entitám (ať už
spravovaným samotnou evitaDB nebo jakýmkoli jiným externím systémem). Tato varianta `referenceContent` nevrací
atributy nastavené přímo na referenci – pokud tyto atributy potřebujete, použijte variantu [`referenceContentWithAttributes`](#referenční-obsah-s-atributy).

</LS>
<LS to="g">

Referenční pole umožňují přistupovat k informacím o referencích, které entita má vůči jiným entitám (ať už
spravovaným samotnou evitaDB nebo jakýmkoli jiným externím systémem). Referenční pole jsou však trochu odlišná od ostatních
poli entity. Jsou dynamicky generována na základě referenčních schémat, takže k nim můžete přistupovat přímo z
objektu entity podle názvu definovaného ve schématu, a také každé referenční pole má mírně odlišnou strukturu podle
konkrétního referenčního schématu.

</LS>

Pro získání entity s referencí na kategorie a značku použijte následující dotaz:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání referencí na kategorii a značku entity](/documentation/user/en/query/requirements/examples/fetching/referenceContent.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek entity načtené s referencemi na kategorii a značku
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

#### Načítání referencovaných entit (skupin)

V mnoha scénářích budete potřebovat načíst nejen primární klíče referencovaných entit, ale také jejich těla a
těla skupin, na které reference odkazují. Jedním z běžných scénářů je načítání parametrů produktu:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání hodnot parametrů entity](/documentation/user/en/query/requirements/examples/fetching/referenceContentBodies.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek entity načtené s těly referencovaných parametrů a skupin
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

Příklad pro stručnost uvádí pouze atribut *code* pro každou referencovanou entitu a skupinu, ale můžete získat libovolný
jejich obsah – asociovaná data, ceny, hierarchie nebo také vnořené reference.

</Note>

Pro demonstraci grafového načítání více úrovní referencí načtěme produkt s jeho přiřazením ke skupině a
pro každou skupinu načtěme její tagy a pro každý tag název kategorie tagu. Dotaz obsahuje 4 úrovně
souvisejících entit: produkt → skupina → tag → kategorie tagu. Dotaz vypadá takto:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání skupin entity a jejich tagů](/documentation/user/en/query/requirements/examples/fetching/referenceContentNested.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek entity načtené s referencovanými skupinami, jejich tagy a kategoriemi tagů
</NoteTitle>

Vrácená entita `Product` bude obsahovat seznam všech skupin, na které odkazuje, pro každou skupinu seznam všech jejích tagů a
pro každý tag jeho přiřazení ke kategorii:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené s těly referencovaných parametrů a skupin](/documentation/user/en/query/requirements/examples/fetching/referenceContentNested.evitaql.json.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.recordPage">[Výsledek entity načtené s těly referencovaných parametrů a skupin](/documentation/user/en/query/requirements/examples/fetching/referenceContentNested.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené s těly referencovaných parametrů a skupin](/documentation/user/en/query/requirements/examples/fetching/referenceContentNested.rest.json.md)</MDInclude>

</LS>

Kategorie tagu není entitou spravovanou evitaDB, a proto získáváme pouze její primární klíč.

</Note>

<LS to="g">

#### Načítání atributů referencí

Kromě načítání těl referencovaných entit můžete také načítat atributy nastavené přímo na referenci. Atributy
každé reference lze načíst pomocí pole `attributes`, kde jsou dostupné všechny možné atributy konkrétní reference,
podobně jako atributy entity.

Pro získání entity s referencí na hodnotu parametru, která odhaluje, která asociace definuje unikátní kombinaci
produkt-varianta a které hodnoty parametrů jsou pouze informativní, použijte následující dotaz:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání entity s referencemi a jejich atributy](/documentation/user/en/query/requirements/examples/fetching/referenceContentWithAttributes.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek entity načtené s referencemi na parametry a jejich atributy
</NoteTitle>

Vrácená entita `Product` bude obsahovat reference na hodnoty parametrů a u každé z nich bude uveden typ
vztahu mezi produktem a hodnotou parametru:

<LS to="g">

<MDInclude sourceVariable="data.queryProduct.recordPage">[Výsledek entity načtené se všemi referencemi](/documentation/user/en/query/requirements/examples/fetching/referenceContentWithAttributes.graphql.json.md)</MDInclude>

</LS>

Jak vidíte, hodnoty parametrů *cellular-true*, *display-size-10-2*, *ram-memory-4*, *rom-memory-256* a *color-yellow*
definují variantu produktu, zatímco ostatní parametry pouze popisují další vlastnosti produktu.

</Note>

</LS>

<LS to="e,j,c,r">

#### Chování spravovaných referencí

evitaDB je určena jako sekundární databáze pro rychlý přístup ke čtení, proto nevynucuje cizí klíče na
referencích. To znamená, že můžete mít reference na entity, které v evitaDB neexistují – možná proto, že budou
indexovány později. V určitých situacích a klientech může být obtížné pracovat s referencemi ukazujícími na neexistující
entity, a proto můžete instruovat evitaDB, aby to řešila za vás. Pokud nastavíte první nepovinný argument
omezení `referenceContent` na hodnotu `EXISTING`, evitaDB zajistí, že budou vráceny pouze reference na existující entity.

Dodatečné filtrování těchto referencí není zdarma, proto to není výchozí chování. I když entitu načítáte
za účelem provedení změn, můžete chtít vidět všechny reference, včetně těch, které ukazují na neexistující entity.
Jinak byste mohli posílat zbytečné upsert mutace na server.

</LS>

#### Filtrování referencí

Někdy mají vaše entity mnoho referencí a v určitých scénářích je nepotřebujete všechny. V tomto případě můžete
použít filtrační omezení k odfiltrování nepotřebných referencí.

<Note type="info">

Filtr <LS to="e,j,r,c">`referenceContent`</LS>
<LS to="g">na referenčních polích</LS>
implicitně cílí na atributy na stejné referenci, na kterou ukazuje, takže nemusíte
specifikovat omezení [`referenceHaving`](../filtering/references.md#reference-having). Pokud však potřebujete deklarovat
omezení na atributech referencované entity, musíte je zabalit do kontejneru [`entityHaving`](../filtering/references.md#entity-having).

</Note>

Například váš produkt má mnoho parametrů, ale na detailu produktu potřebujete načíst pouze ty, které jsou
součástí skupiny, která obsahuje atribut *isVisibleInDetail* nastavený na *TRUE*. Pro načtení pouze těchto parametrů
použijte následující dotaz:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání hodnot parametrů entity viditelných na detailu](/documentation/user/en/query/requirements/examples/fetching/referenceContentFilter.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek entity načtené s těly referencovaných parametrů patřících do skupiny viditelné na detailu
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

Jak vidíte, jsou vráceny pouze parametry skupin, které mají *isVisibleInDetail* nastaveno na *TRUE*.

</Note>

<LS to="e,j,c">

Filtr je vyhodnocován referenci po referenci na entitách, které dotaz vrací: každá reference každé vrácené entity
je posuzována samostatně, podle dat této reference a podle rozsahu a jazykových verzí entity, která ji vlastní. Nic
se nehledá v indexu, takže filtr funguje stejně bez ohledu na to, co schéma umožňuje hlavnímu dotazu:

- atribut reference použitý ve filtru nemusí být [filtrovatelný nebo unikátní](../../use/data-model.md#atributy-unikátní-filtrovatelné-řaditelné-lokalizované),
- reference nemusí být indexována v rozsahu, ve kterém entita žije (nebo v žádném rozsahu),
- reference nemusí indexovat komponenty `REFERENCED_ENTITY` a `REFERENCED_GROUP_ENTITY` pro to, aby
  omezení `entityHaving` a `groupHaving` fungovala.

<Note type="info">

<NoteTitle toggles="true">

##### Jaká omezení může filtr obsahovat?
</NoteTitle>

Filtr může kombinovat kontejnery [`and`](../filtering/logical.md#and), [`or`](../filtering/logical.md#or) a
[`not`](../filtering/logical.md#not), kontejner `inScope`, atributová omezení,
[`entityPrimaryKeyInSet`](../filtering/constant.md#entity-primary-key-in-set),
[`entityLocaleEquals`](../filtering/locale.md#entity-locale-equals), [`entityHaving`](../filtering/references.md#entity-having),
`groupHaving` a jedno omezení [`scope`](../filtering/constant.md#scope) na kořeni kontejneru `filterBy` nebo
v `and` tamtéž. Jakékoli jiné omezení nemá na jednu referenci význam a dotaz je odmítnut s
`EvitaInvalidUsageException` pojmenovávající omezení a referenci – stejně tak je odmítnuto omezení `scope` vnořené
v jiném kontejneru, druhé omezení `scope`, atribut, který reference nedefinuje, a rozsah, kde dolní mez
`attributeBetween` je větší než horní mez. Vše je odmítnuto bez ohledu na to, zda vrácené entity nějakou referenci
k filtrování mají.

Omezení `entityHaving` a `groupHaving` načítají referencovanou entitu a skupinovou entitu, takže typy entit
musí být spravovány evitaDB, jinak je dotaz odmítnut. Filtr mimo jakýkoli kontejner `inScope` se aplikuje na
reference entit ve všech dotazovaných rozsazích; jeho část zabalte do [`inScope`](../filtering/behavioral.md#in-scope)
pro aplikaci pouze na reference entit žijících v jednom rozsahu. Takový filtr je vyhodnocován přímo na
načtených referencích a nevyžaduje, aby reference nebo jejich atributy byly indexovány v rozsahu
jejich vlastníka – ale referencované entity, podle kterých `entityHaving` filtruje, jsou hledány ve všech rozsazích,
ve kterých jsou vlastníci dotazováni. Omezení `entityHaving` podle atributu filtrovatelného pouze v jednom rozsahu
je proto odmítnuto, pokud ve svém vlastním omezení `scope` nepojmenuje tento rozsah, což hledá referencované entity
v tomto rozsahu pro vlastníky všech rozsahů, nebo pokud není zabaleno v `inScope`, což jej aplikuje pouze na reference
vlastníků v tomto rozsahu. Řazení referencí, které nejsou indexovány ve všech dotazovaných rozsazích, je přijato pouze
uvnitř kontejneru [`inScope`](../ordering/behavioral.md#in-scope) řazení.

Referencované entity načtené pomocí `entityFetch` jsou načítány v [`scope`](../filtering/constant.md#scope)
pojmenovaném `entityHaving` filtru, který neuzavírá žádné `or`, `not` ani `inScope`, a skupiny načtené pomocí
`entityGroupFetch` ve `scope` pojmenovaném takovým `groupHaving`. Jinak jsou načítány ve všech rozsazích, ve kterých
může reference projít filtrem: rozsah každého vnořeného `entityHaving` (nebo `groupHaving`) a rozsahy, ve kterých jsou
entity vlastnící reference načítány pro každou cestu, která žádný nepojmenuje. Takže
`or(entityHaving(and(scope(ARCHIVED), …)), attributeEquals("rank", 1))` načítá referencované entity v
archivovaném rozsahu i v rozsazích jejich vlastníků a filtr, který pro úroveň nepojmenuje žádný rozsah, je načítá
v rozsazích jejich vlastníků. Vnořený `referenceContent` v tomto `entityFetch` nebo `entityGroupFetch` filtruje
reference načtených entit, takže `inScope` v jeho filtru může pojmenovat rozsahy, ve kterých jsou načítány – dokonce i
rozsah, který dotaz sám nevyžaduje – a rozsah, který pojmenuje jeho vlastní filtr, na kořeni nebo v jeho vlastním
`entityHaving`. Jakýkoli jiný rozsah je odmítnut, bez ohledu na to, zda nějaká reference filtr dosáhne.

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Jak se porovnávají atributy referencí a v jaké jazykové verzi?
</NoteTitle>

Atributy referencí se porovnávají přesně tak, jak by je porovnával index: desetinná čísla na počet desetinných míst
podle schématu atributu, řetězce a data v jejich normalizované podobě, lokalizované řetězce podle kolace jazykové verze,
pole atributu odpovídá, pokud odpovídá některý z jeho prvků, a rozsahový atribut podle překryvu s požadovaným rozsahem.

Lokalizovaný atribut reference se čte v jazykové verzi filtru reference. Tato úroveň vylučuje určení uvnitř
`entityHaving` a `groupHaving`, která patří referencované entitě a skupině. Stejné určení `entityLocaleEquals`
se může v rámci jedné úrovně opakovat; různá určení na této úrovni jsou odmítnuta.

Bez vlastního určení filtr reference přebírá vyřešenou jazykovou verzi svého bezprostředně obklopujícího těla vlastníka.
Vnořené určení entity nebo skupiny neurčuje jazykovou verzi atributů reference. Pokud není jazyková verze určena,
dotaz je odmítnut, pokud atribut není unikátní napříč všemi jazykovými verzemi.

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Co se stane s referencemi na chybějící entity nebo skupiny?
</NoteTitle>

Pokud má `referenceContent` filtr, mohou být vráceny pouze reference na entity, které existují v dotazovaných
rozsazích nebo v rozsahu, který filtr pojmenuje (a v požadované jazykové verzi, pokud má typ entity lokalizovaná data);
reference na chybějící entitu není vrácena.
Reference na skupinu, která neexistuje nebo byla odstraněna, nemá skupinu a `groupHaving` na ni neodpovídá.

</Note>

</LS>

#### Řazení referencí

Ve výchozím nastavení jsou reference řazeny podle primárního klíče referencované entity. Pokud chcete reference
seřadit podle jiného údaje – buď podle atributu nastaveného na referenci samotné, nebo podle vlastnosti referencované
entity – můžete použít řadicí omezení uvnitř požadavku `referenceContent`.

Každé řazení v `orderBy` řadí reference, které mají pro něj hodnotu. Reference bez hodnoty – atribut na ní není nastaven,
referencovaná entita nebo její skupina postrádá řazenou vlastnost, nebo atribut `Predecessor` /
`ReferencedEntityPredecessor` jí neurčuje místo v řetězci – přechází k dalšímu řazení, a reference, které žádné
řazení neřadí, jsou nakonec, v rostoucím pořadí primárních klíčů referencovaných entit.

Řazení [`inScope`](../ordering/behavioral.md#in-scope) se vztahuje na reference vlastníků v pojmenovaném rozsahu.
Reference ostatních vlastníků přecházejí k dalšímu řazení ve stejném `orderBy`, s rostoucím primárním klíčem
referencované entity jako poslední možností. Při kombinaci `entityGroupProperty` a `entityProperty` dejte
`entityGroupProperty` jako první a oba vložte do stejného kontejneru `inScope` nebo oba ponechte nezabalené.

<Note type="info">

Řazení <LS to="e,j,r,c">`referenceContent`</LS>
<LS to="g">na referenčních polích</LS> implicitně cílí na atributy na stejné referenci,
na kterou ukazuje, takže nemusíte specifikovat omezení [`referenceProperty`](../ordering/reference.md#reference-property).
Pokud však potřebujete deklarovat
omezení na atributech referencované entity, musíte je zabalit do kontejneru [`entityProperty`](../ordering/reference.md#entity-property).

</Note>

Řekněme, že chcete, aby vaše parametry byly seřazeny podle anglického názvu parametru. K tomu použijte následující dotaz:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání hodnot parametrů entity seřazených podle názvu](/documentation/user/en/query/requirements/examples/fetching/referenceContentOrder.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek entity načtené s referencovaným parametrem seřazeným podle názvu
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

#### Stránkování / omezení počtu načtených referencí

Ve výchozím nastavení jsou s entitou vráceny všechny reference s požadovaným názvem reference. Pokud je možné
mít velké množství referencí, můžete počet vrácených referencí omezit použitím [`page`](paging.md#page) nebo
[`strip`](paging.md#strip) jako posledního omezení v kontejneru `referenceContent` a přistupovat k nim stránkovaně.
Stránkování můžete kombinovat s omezeními `filterBy` a `orderBy` dle potřeby.

<Note type="info">

Vyhněte se načítání příliš velkého množství dat, pokud je nepotřebujete; vaše dotazy budou rychlejší, pokud načtete
jen data, která opravdu potřebujete. Při komunikaci server/klient přes síť záleží na každém bajtu. Pokud tedy
potřebujete pouze zjistit, zda existují reference určitého typu, použijte `strip` s `limit: 0` nebo `page` s `size: 0`
a načtěte pouze počet referencí bez načítání skutečných dat.

</Note>

Řekněme, že potřebujete pouze zjistit, zda existuje nějaký parametr pro produkt. K tomu použijte následující dotaz:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání počtu hodnot parametrů entity bez jejich načtení](/documentation/user/en/query/requirements/examples/fetching/referenceContentPageEmpty.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek entity načtené pouze s počtem parametrů
</NoteTitle>

Vrácená entita `Product` bude obsahovat pouze celkový počet hodnot parametrů a žádná skutečná data:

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

Pokud je možný počet hodnot parametrů velký, je lepší omezit vrácený počet na velikost, kterou klient skutečně
může zpracovat/zobrazit. V této situaci pravděpodobně budete chtít zobrazit nejdůležitější jako první, takže
se vám bude hodit omezení `orderBy`:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání počtu hodnot parametrů entity bez jejich načtení](/documentation/user/en/query/requirements/examples/fetching/referenceContentPage.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek entity načtené pouze s top 3 parametry
</NoteTitle>

Vrácená entita `Product` bude obsahovat maximálně 3 parametry a poskytne přístup k celkovému počtu hodnot parametrů:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené pouze s top 3 parametry](/documentation/user/en/query/requirements/examples/fetching/referenceContentPage.evitaql.json.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.recordPage">[Výsledek entity načtené pouze s top 3 parametry](/documentation/user/en/query/requirements/examples/fetching/referenceContentPage.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené pouze s top 3 parametry](/documentation/user/en/query/requirements/examples/fetching/referenceContentPage.rest.json.md)</MDInclude>

</LS>

</Note>

<LS to="e,j,c">

### Všechen referenční obsah

```evitaql-syntax
referenceContentAll(
    filterConstraint:filterBy?,
    orderConstraint:filterBy?,
    requireConstraint:entityFetch?,
    requireConstraint:entityGroupFetch?,
    requireConstraint:(page|strip)?
)
```

<dl>
    <dt>filterConstraint:filterBy?</dt>
    <dd>
        nepovinné filtrační omezení, které umožňuje filtrovat reference, které se mají pro entitu načíst;
        filtrační omezení je zaměřeno na atributy reference, takže pokud chcete filtrovat podle vlastností referencované
        entity, musíte použít omezení [`entityHaving`](../filtering/references.md#entity-having)
    </dd>
    <dt>orderConstraint:orderBy?</dt>
    <dd>
        nepovinné omezení řazení, které umožňuje seřadit načtené reference; omezení řazení je zaměřeno
        na atributy reference, takže pokud chcete řadit podle vlastností referencované entity, musíte použít
        omezení [`entityProperty`](../ordering/references.md#entity-property)
    </dd>
    <dt>requireConstraint:entityFetch?</dt>
    <dd>
        nepovinné požadavkové omezení, které umožňuje načíst tělo referencované entity; omezení `entityFetch`
        může obsahovat vnořené `referenceContent` s dalšími omezeními `entityFetch` / `entityGroupFetch`,
        což umožňuje načítat entity grafovým způsobem do "nekonečné" hloubky
    </dd>
    <dt>requireConstraint:entityGroupFetch?</dt>
    <dd>
        nepovinné požadavkové omezení, které umožňuje načíst tělo skupiny referencované entity; omezení `entityGroupFetch`
        může obsahovat vnořené `referenceContent` s dalšími omezeními `entityFetch` / `entityGroupFetch`,
        což umožňuje načítat entity grafovým způsobem do "nekonečné" hloubky
    </dd>
    <dt>requireConstraint:(page|strip)?</dt>
    <dd>
        nepovinné požadavkové omezení, které umožňuje omezit počet vrácených referencí, pokud je jich
        velké množství; omezení `page` umožňuje stránkování referencí, zatímco omezení `strip`
        umožňuje specifikovat offset a limit pro vrácené reference
    </dd>
</dl>

`referenceContentAll` (<LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/ReferenceContent.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/ReferenceContent.cs</SourceClass></LS>)
je varianta požadavku [`referenceContent`](#referenční-obsah), která umožňuje přístup k informacím
o referencích, které entita má vůči jiným entitám (ať už spravovaným samotnou evitaDB nebo jakýmkoli jiným externím
systémem). `referenceContentAll` je zkratka, která jednoduše cílí na všechny reference definované pro entitu. Lze ji
použít pro rychlé zjištění všech možných referencí entity.

Podrobné informace naleznete v kapitole požadavku [`referenceContent`](#referenční-obsah).

Chcete-li získat entitu se všemi dostupnými referencemi, použijte následující dotaz:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání entity se všemi referencemi](/documentation/user/en/query/requirements/examples/fetching/referenceContentAll.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek entity načtené se všemi referencemi
</NoteTitle>

Vrácená entita `Product` bude obsahovat primární klíče a kódy všech svých referencí:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené se všemi referencemi](/documentation/user/en/query/requirements/examples/fetching/referenceContentAll.evitaql.json.md)</MDInclude>

</LS>

</Note>

</LS>

<LS to="e,j,c,r">

### Referenční obsah s atributy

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
        nepovinné nula nebo více řetězcových argumentů představujících názvy referencí, které se mají pro entitu načíst;
        pokud je v argumentu zadáno více názvů, jakékoli odpovídající omezení ve stejném kontejneru `referenceContent`
        se vztahuje na všechny z nich;
        pokud nejsou zadány žádné, načtou se všechny reference a jakékoli odpovídající omezení ve stejném kontejneru
        `referenceContent` se vztahuje na všechny z nich
    </dd>
    <dt>filterConstraint:filterBy?</dt>
    <dd>
        nepovinné filtrační omezení, které umožňuje filtrovat reference, které se mají pro entitu načíst;
        filtrační omezení je zaměřeno na atributy reference, takže pokud chcete filtrovat podle vlastností referencované
        entity, musíte použít omezení [`entityHaving`](../filtering/references.md#entity-having)
    </dd>
    <dt>orderConstraint:filterBy?</dt>
    <dd>
        nepovinné omezení řazení, které umožňuje seřadit načtené reference; omezení řazení je zaměřeno
        na atributy reference, takže pokud chcete řadit podle vlastností referencované entity, musíte použít
        omezení [`entityProperty`](../ordering/references.md#entity-property)
    </dd>
    <dt>requireConstraint:attributeContent?</dt>
    <dd>
        nepovinné požadavkové omezení, které umožňuje omezit sadu atributů reference, které se mají načíst;
        pokud není specifikováno omezení `attributeContent`, načtou se všechny atributy reference
    </dd>
    <dt>requireConstraint:entityFetch?</dt>
    <dd>
        nepovinné požadavkové omezení, které umožňuje načíst tělo referencované entity; omezení `entityFetch`
        může obsahovat vnořené `referenceContent` s dalšími omezeními `entityFetch` / `entityGroupFetch`,
        což umožňuje načítat entity grafovým způsobem do "nekonečné" hloubky
    </dd>
    <dt>requireConstraint:entityGroupFetch?</dt>
    <dd>
        nepovinné požadavkové omezení, které umožňuje načíst tělo skupiny referencované entity; omezení `entityGroupFetch`
        může obsahovat vnořené `referenceContent` s dalšími omezeními `entityFetch` / `entityGroupFetch`,
        což umožňuje načítat entity grafovým způsobem do "nekonečné" hloubky
    </dd>
    <dt>requireConstraint:(page|strip)?</dt>
    <dd>
        nepovinné požadavkové omezení, které umožňuje omezit počet vrácených referencí, pokud je jich
        velké množství; omezení `page` umožňuje stránkování referencí, zatímco omezení `strip`
        umožňuje specifikovat offset a limit pro vrácené reference
    </dd>
</dl>

`referenceContentWithAttributes` (<LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/ReferenceContent.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/ReferenceContent.cs</SourceClass></LS>)
je varianta požadavku [`referenceContent`](#referenční-obsah), která umožňuje přístup k informacím
o referencích, které entita má vůči jiným entitám (ať už spravovaným samotnou evitaDB nebo jakýmkoli jiným externím
systémem) a atributům nastaveným na těchto referencích. `referenceContentWithAttributes` umožňuje specifikovat seznam
atributů, které se mají načíst, ale ve výchozím nastavení načítá všechny atributy na referenci.

Podrobné informace naleznete v kapitole požadavku [`referenceContent`](#referenční-obsah).

Chcete-li získat entitu s referencí na hodnotu parametru, která ukazuje, která asociace definuje unikátní kombinaci
produkt-varianta a které hodnoty parametrů jsou pouze informativní, použijte následující dotaz:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání entity s referencemi a jejich atributy](/documentation/user/en/query/requirements/examples/fetching/referenceContentWithAttributes.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek entity načtené s referencemi na parametry a jejich atributy
</NoteTitle>

Vrácená entita `Product` bude obsahovat reference na hodnoty parametrů a pro každou z nich určuje typ
vztahu mezi produktem a hodnotou parametru:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené se všemi referencemi](/documentation/user/en/query/requirements/examples/fetching/referenceContentWithAttributes.evitaql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené se všemi referencemi](/documentation/user/en/query/requirements/examples/fetching/referenceContentWithAttributes.rest.json.md)</MDInclude>

</LS>

Jak vidíte, hodnoty parametrů *cellular-true*, *display-size-10-2*, *ram-memory-4*, *rom-memory-256* a *color-yellow*
definují variantu produktu, zatímco ostatní parametry pouze popisují dodatečné vlastnosti produktu.

</Note>

</LS>

<LS to="e,j,c">

### Všechen referenční obsah s atributy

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
        nepovinné filtrační omezení, které umožňuje filtrovat reference, které se mají pro entitu načíst;
        filtrační omezení je zaměřeno na atributy reference, takže pokud chcete filtrovat podle vlastností referencované
        entity, musíte použít omezení [`entityHaving`](../filtering/references.md#entity-having)
    </dd>
    <dt>orderConstraint:orderBy?</dt>
    <dd>
        nepovinné omezení řazení, které umožňuje seřadit načtené reference; omezení řazení je zaměřeno
        na atributy reference, takže pokud chcete řadit podle vlastností referencované entity, musíte použít
        omezení [`entityProperty`](../ordering/references.md#entity-property)
    </dd>
    <dt>requireConstraint:attributeContent?</dt>
    <dd>
        nepovinné požadavkové omezení, které umožňuje omezit sadu atributů reference, které se mají načíst;
        pokud není specifikováno omezení `attributeContent`, načtou se všechny atributy reference
    </dd>
    <dt>requireConstraint:entityFetch?</dt>
    <dd>
        nepovinné požadavkové omezení, které umožňuje načíst tělo referencované entity; omezení `entityFetch`
        může obsahovat vnořené `referenceContent` s dalšími omezeními `entityFetch` / `entityGroupFetch`,
        což umožňuje načítat entity grafovým způsobem do "nekonečné" hloubky
    </dd>
    <dt>requireConstraint:entityGroupFetch?</dt>
    <dd>
        nepovinné požadavkové omezení, které umožňuje načíst tělo skupiny referencované entity; omezení `entityGroupFetch`
        může obsahovat vnořené `referenceContent` s dalšími omezeními `entityFetch` / `entityGroupFetch`,
        což umožňuje načítat entity grafovým způsobem do "nekonečné" hloubky
    </dd>
    <dt>requireConstraint:(page|strip)?</dt>
    <dd>
        nepovinné požadavkové omezení, které umožňuje omezit počet vrácených referencí, pokud je jich
        velké množství; omezení `page` umožňuje stránkování referencí, zatímco omezení `strip`
        umožňuje specifikovat offset a limit pro vrácené reference
    </dd>
</dl>

`referenceContentAllWithAttributes` (<LS to="e,j,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/ReferenceContent.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/ReferenceContent.cs</SourceClass></LS>)
je varianta požadavku [`referenceContent`](#referenční-obsah), která umožňuje přístup k informacím
o referencích, které entita má vůči jiným entitám (ať už spravovaným samotnou evitaDB nebo jakýmkoli jiným externím
systémem) a atributům nastaveným na těchto referencích. `referenceContentAllWithAttributes` umožňuje specifikovat seznam
atributů, které se mají načíst, ale ve výchozím nastavení načítá všechny atributy na referenci. Neumožňuje
specifikovat názvy referencí – protože cílí na všechny z nich, a tak můžete specifikovat pouze omezení a atributy,
které jsou společné pro všechny reference. Toto omezení je užitečné pouze v průzkumných scénářích.

</LS>

Podrobné informace naleznete v kapitole požadavku [`referenceContent`](#referenční-obsah).

<LS to="g">

<Note type="question">

<NoteTitle toggles="true">

##### Potřebujete různé konfigurace stejné reference?
</NoteTitle>

Pokud potřebujete různé konfigurace stejné reference, můžete využít [GraphQL aliasy](https://graphql.org/learn/queries/#aliases)
k definici více referenčních polí s různými parametry.

Chcete-li rozlišit mediální soubory podle galerie jako samostatné kolekce, můžete definovat více referenčních polí s
unikátními aliasy a vlastním filtrováním: 

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad dotazu pro požadavek různých konfigurací stejného typu reference](/documentation/user/en/query/requirements/examples/fetching/namedReferenceContent.graphql)

</SourceCodeTabs>

To povede k následujícímu výsledku:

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

##### Výsledek entity načtené se všemi referencemi a jejich atributy
</NoteTitle>

Vrácená entita `Product` bude obsahovat všechny reference a atributy nastavené na tomto vztahu:

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené se všemi referencemi](/documentation/user/en/query/requirements/examples/fetching/referenceContentAllWithAttributes.evitaql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek entity načtené se všemi referencemi](/documentation/user/en/query/requirements/examples/fetching/referenceContentAllWithAttributes.rest.json.md)</MDInclude>

</LS>

</Note>

</LS>

<LS to="e,j,c,r">

## Doprovodný obsah ceny

```evitaql-syntax
accompanyingPriceContent(
    argument:string?,
    argument:string*
)
```

<dl>
    <dt>argument:string?</dt>
    <dd>
        Volitelná specifikace názvu doprovodné ceny, která by měla být použita k odlišení této doprovodné ceny
        od ostatních. Pokud není zadáno, použije se název doprovodné ceny `default`.
    </dd>
    <dt>argument:string*</dt>
    <dd>
        Volitelný prioritizovaný seznam názvů ceníků, které by měly být použity pro výpočet doprovodné ceny.
        Pokud není zadáno, použije se požadavek [`defaultAccompanyingPriceLists`](price.md#výchozí-doprovodné-ceníky) 
        pro určení tohoto prioritizovaného seznamu ceníků. V opačném případě dojde k chybě.
    </dd>
</dl>

Požadavek <LS to="j,e,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/AccompanyingPriceContent.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/AccompanyingPriceContent.cs</SourceClass></LS>
určuje, které další ceny mají být vypočítány vedle prodejní ceny. Tyto ceny jsou úzce svázány s prodejní cenou a nelze je počítat nezávisle. Ceny lze počítat jak z indexovaných, tak neindexovaných ceníků. Řídí se stejnými [pravidly výpočtu](/documentation/user/en/deep-dive/price-for-sale-calculation.md) jako prodejní cena,
ale počítají se pouze z entit, které jsou zahrnuty do výpočtu prodejní ceny.

Můžete vypočítat více doprovodných cen najednou, ale musíte zadat název každé doprovodné ceny, abyste je od sebe odlišili.

<LS to="r">

<Note type="warning">

V současné době v REST API je současně podporována pouze jedna výchozí doprovodná cena a jedna vlastní pojmenovaná doprovodná cena
kvůli omezením JSON dotazů.
Podrobnosti si můžete ověřit v [tomto issue](https://github.com/FgForrest/evitaDB/issues/895#issuecomment-2958723100).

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

Pro náš příklad jsme vybrali produkt s použitím strategie zpracování vnitřních záznamů `LOWEST_PRICE` pro výpočet prodejní ceny.
Zároveň jsme požadovali dvě doprovodné ceny.

1. první nemá název ani zadané ceníky, bude vypočítána jako `default` doprovodná cena s použitím pořadí ceníků definovaného v požadavku `defaultAccompanyingPriceLists`;
2. druhá má název `special` a pro výpočet ceny používá ceníky `employee-basic-price` a `b2b-basic-price`;

Výsledky dotazu, který tyto ceny vypočítává, jsou uvedeny níže:

<LS to="e,j,c">

<MDInclude>[Výsledky výpočtu různých doprovodných cen](/documentation/user/en/query/requirements/examples/fetching/accompanying-price-content.evitaql.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledky výpočtu různých doprovodných cen](/documentation/user/en/query/requirements/examples/fetching/accompanying-price-content.rest.json.md)</MDInclude>

</LS>

Protože byla použita strategie `LOWEST_PRICE`, prodejní cena se počítá zvlášť pro každý vnitřní záznam produktu
a poté se vybere nejnižší cena. Následně se vypočítají doprovodné ceny, ale pouze z cen, které sdílejí
stejný vnitřní záznam jako prodejní cena.

Pokud by byla použita strategie `SUM`, doprovodné ceny by se počítaly pouze pro ceny vztahující se k vnitřním záznamům,
které jsou součástí výpočtu prodejní ceny. Proto i když existují ceny pro ceníky použité ve
`default` nebo `special` doprovodných cenách, nebyly by součástí součtové ceny `default` nebo `special`, protože jejich
prodejní protějšek neexistuje.

</Note>

</LS>