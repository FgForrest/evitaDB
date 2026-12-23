---
title: Řazení referencí / podle atributu reference
perex: Můžete řadit entity podle atributů na referencích a také můžete řadit načtené referencované entity podle jejich atributů nebo podle atributů referencí, které na ně ukazují. Přestože se jedná o zásadně odlišné scénáře, oba jsou popsány v této sekci.
date: '25.6.2023'
author: Ing. Jan Novotný
proofreading: needed
preferredLang: evitaql
translated: 'true'
commit: '5368281622ddd1f9546720dce66ce46eb2b8710a'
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
        povinný název reference, jejíž atribut má být použit pro řazení
    </dd>
    <dt>constraint:(traverseByEntityProperty|pickFirstByEntityProperty)?</dt>
    <dd>
        volitelný omezení, které určuje způsob řazení entit, viz dokumentace omezení [`pickFirstByEntityProperty`](#pick-first-by-entity-property)
        a [`traverseByEntityProperty`](#traverse-by-entity-property) pro více detailů
    </dd>
    <dt>constraint:orderingConstraint+</dt>
    <dd>
        jedno nebo více [řadicích omezení](natural.md), která určují řazení podle atributu reference
    </dd>
</dl>

<Note type="info">

<NoteTitle toggles="false">

##### `referenceProperty` je implicitní v požadavku `referenceContent`

</NoteTitle>

V klauzuli `orderBy` uvnitř požadavku [`referenceContent`](../requirements/fetching.md#referenční-obsah)
je omezení `referenceProperty` implicitní a nesmí být opakováno. Všechna omezení řazení atributů
v `referenceContent` automaticky odkazují na atributy reference, pokud zde není použit kontejner [`entityProperty`](#entity-property).

Lokálně deklarovaný `ReferencedEntityPredecessor` řadí reference vlastníka podle řetězce tvořeného řádky referencí tohoto vlastníka.
Celý řetězec určuje pořadí před aplikací filtru reference a stránkování. Použijte
`referenceContent(..., orderBy(attributeNatural(...)))` pro získání referencí v tomto pořadí. Seznam vlastníka
nemůže řadit samotné vlastníky pomocí `referenceProperty`.

`ReferencedEntityPredecessor` zděděný od odražené reference následuje řetězec `Predecessor` dopředné reference v rámci jednoho scope.
S `scope(LIVE, ARCHIVED)` neobalené zděděné řetězcové řazení selže s chybou
`Chain sort cannot be executed in multiple scopes (LIVE, ARCHIVED) simultaneously.` Obalte řazení do `inScope`,
například `orderBy(inScope(LIVE, attributeNatural('position')))`.

</Note>

Řazení podle atributu reference není tak běžné jako řazení podle atributů entity, ale umožňuje řadit entity,
které jsou v určité kategorii nebo mají určitou skupinu, konkrétně podle priority/pořadí pro daný vztah.

Chcete-li seřadit produkty související se skupinou "sale" podle atributu `orderInGroup` nastaveného na referenci, musíte použít
následující dotaz:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Dotaz na produkty ve "sale" seřazené podle řetězce předchůdců](/documentation/user/en/query/ordering/examples/reference/reference-attribute-natural.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Seznam produktů ve "sale" seřazených podle řetězce předchůdců
</NoteTitle>

Příklad je založen na jednoduché referenci typu jedna-na-nula-nebo-jedna (produkt může mít maximálně jednu referenci na entitu skupiny).
Odpověď vrátí pouze produkty, které mají referenci na skupinu "sale", všechny obsahují atribut
`orderInGroup` (protože je označen jako nepovinný atribut). Protože je příklad velmi jednoduchý, lze výsledek předvídat:

<LS to="e,j,c">

<MDInclude>[Seznam produktů ve "sale" seřazených podle řetězce předchůdců](/documentation/user/en/query/ordering/examples/reference/reference-attribute-natural.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Seznam produktů ve "sale" seřazených podle řetězce předchůdců](/documentation/user/en/query/ordering/examples/reference/reference-attribute-natural.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Seznam produktů ve "sale" seřazených podle řetězce předchůdců](/documentation/user/en/query/ordering/examples/reference/reference-attribute-natural.rest.json.md)</MDInclude>

</LS>

</Note>

<Note type="warning">

<NoteTitle toggles="false">

##### Řazení referencí 1:N

</NoteTitle>

Situace se může zkomplikovat, pokud je reference typu jedna-na-mnoho. Co byste měli očekávat, když spustíte dotaz,
který zahrnuje řazení podle vlastnosti na atributu reference? Relační databáze to umožňují, ale musíte řešit
problém násobení řádků. V evitaDB pracujete s entitním modelem, takže se tímto problémem nemusíte zabývat.
Je to možné, ale existují určitá specifika, protože evitaDB podporuje hierarchické entity.

Rozdělme si to na dva případy:

**Nehirarchická entita**

Pokud je referencovaná entita nehierarchická a vrácená entita odkazuje na více entit, pro řazení bude použita pouze reference
s nejnižším primárním klíčem referencované entity, která má zároveň nastavenou vlastnost řazení.
To je stejné, jako kdybyste použili omezení [`pickFirstByEntityProperty`](#pick-first-by-entity-property)
ve vašem kontejneru `referenceProperty`:

```evitaql
pickFirstByEntityProperty(   
    primaryKeyNatural(ASC),   
)
```

**Hierarchická entita**

Pokud je referencovaná entita **hierarchická** a vrácená entita odkazuje na více entit, reference použitá
pro řazení je ta, která obsahuje vlastnost řazení a je nejbližším uzlem hierarchie ke kořeni filtrovaného
hierarchického uzlu.

Zní to složitě, ale je to opravdu docela jednoduché. Představte si, že vypisujete produkty z kategorie a zároveň je řadíte
podle vlastnosti `orderInCategory` na referenci kategorie. Nejprve získáte produkty přímo související s kategorií v pořadí podle `orderInCategory`. Pak získáte produkty z první podkategorie a tak dále, přičemž zachováváte pořadí stromu kategorií. To je stejné, jako když použijete omezení [`traverseByEntityProperty`](#traverse-by-entity-property)
ve vašem kontejneru `referenceProperty`:

```evitaql
traverseByEntityProperty(  
    DEPTH_FIRST,  
    primaryKeyNatural(ASC),    
)
```

**Poznámka:**

Chování můžete ovlivnit použitím omezení `pickFirstByEntityProperty` nebo `traverseByEntityProperty` ve vašem
kontejneru `referenceProperty`. `traverseByEntityProperty` můžete použít i pro nehierarchické entity a pro 1:1
reference. Změní pořadí tak, že entity jsou nejprve řazeny podle vlastnosti entity, na kterou odkazují,
a pak podle vlastnosti reference samotné. Pro více informací si prohlédněte příklady a podrobnou dokumentaci
omezení [`traverseByEntityProperty`](#traverse-by-entity-property).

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
        jedno nebo více [řadicích omezení](natural.md), která určují pořadí referencí, ze kterých se vybere první
        z referencí na stejnou entitu, která bude použita pro řazení pomocí `referenceProperty`
    </dd>
</dl>

Omezení řazení `pickFirstByEntityProperty` lze použít pouze v rámci omezení řazení [`referenceProperty`](#reference-property).
Má smysl pouze v případě, že kardinalita reference je 1:N (i když to není aktivně kontrolováno dotazovacím
enginem). Toto omezení umožňuje určit pořadí referencí, ze kterých se vybere první z referencí na stejnou entitu,
která bude použita pro řazení pomocí `referenceProperty`.

Reference použitá pro řazení entity je vybrána podle následujících pravidel:

1. Reference entity jsou zvažovány v pořadí daném omezeními `pickFirstByEntityProperty`
   (podle primárního klíče referencované entity vzestupně, pokud je omezení vynecháno). Reference na
   stejnou entitu, které může reference s kardinalitou umožňující duplikáty obsahovat, následují v pořadí svých
   hodnot reprezentativních atributů.
2. První reference, která má hodnotu řazené vlastnosti, je vybrána. Reference bez hodnoty jsou přeskočeny
   a entita bez takové reference je zařazena za všechny seřazené, kde o jejím umístění rozhoduje další řadicí omezení
   dotazu.
3. Omezení [`referenceHaving`](../filtering/references.md#reference-having) zaměřené na stejnou referenci rozhoduje,
   které entity jsou vráceny, ale nikdy ne, která z jejich referencí je použita pro řazení. Filtrovaná hierarchie
   omezuje způsobilé reference: [`hierarchyWithin`](../filtering/hierarchy.md#hierarchy-within) nebo
   [`hierarchyWithinRoot`](../filtering/hierarchy.md#hierarchy-within-root) na řazené referenci následuje stejná
   pravidla scope, modifikátoru a filtračního kontejneru jako [traverse ordering](#jak-jsou-entity-umisťovány) níže.
   Reference mimo tento rozsah jsou přeskočeny před výběrem první reference s hodnotou.
4. Entity, jejichž vybrané reference mají stejnou hodnotu, jsou řazeny podle svého primárního klíče ve směru
   řazení (vzestupně pro vzestupné řazení, sestupně pro sestupné), stejně jako u jiných atributů.

Tato pravidla platí pro atributy, jejichž hodnoty lze vzájemně porovnávat. Atributy typu
[`Predecessor`](../../use/data-types.md#predecessor) tvoří řetězce vlastníků v rámci každé referencované entity a lze je
řadit entitu po entitě, stejně jako to dělá omezení
[`traverseByEntityProperty`](#traverse-by-entity-property).

<Note type="info">

<NoteTitle toggles="true">

##### Detaily: řetězce a přesné řazení při pick-first

</NoteTitle>

Pokud není zadáno `pickFirstByEntityProperty` a řazený atribut je řetězec, řetězce následují pořadí
referencovaných entit a pak pořadí hodnot reprezentativních atributů referencí na stejnou entitu. Pro stejné
reprezentativní hodnoty předchází řetězec živých entit řetězci archivovaných.

[`attributeSetExact`](constant.md#přesné-pořadí-hodnot-atributů-entit) při pick-first a
[`attributeSetInFilter`](constant.md#přesné-pořadí-hodnot-atributů-entit-použité-ve-filtru) uvnitř jakéhokoli řazení
referencí fungují pouze tehdy, když dotaz zúží řazenou referenci na jedinou referencovanou entitu, například filtrováním
pomocí `referenceHaving`. Jinak dotaz selže s chybou požadující právě jeden index. Blokové přesné řazení
[`traverseByEntityProperty`](#jak-jsou-entity-umisťovány) takové omezení nemá.

</Note>

Rozšiřme náš předchozí příklad o produkty, které odkazují jak na skupinu "sale", tak na "new":

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Dotaz na produkty ve skupinách "sale" nebo "new" seřazené podle řetězce předchůdců](/documentation/user/en/query/ordering/examples/reference/reference-attribute-natural-multiple.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Seznam produktů ve skupinách "sale" nebo "new" seřazených podle řetězce předchůdců
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Seznam produktů ve skupinách "sale" nebo "new" seřazených podle řetězce předchůdců](/documentation/user/en/query/ordering/examples/reference/reference-attribute-natural-multiple.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Seznam produktů ve skupinách "sale" nebo "new" seřazených podle řetězce předchůdců](/documentation/user/en/query/ordering/examples/reference/reference-attribute-natural-multiple.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Seznam produktů ve skupinách "sale" nebo "new" seřazených podle řetězce předchůdců](/documentation/user/en/query/ordering/examples/reference/reference-attribute-natural-multiple.rest.json.md)</MDInclude>

</LS>

</Note>

Výsledek bude obsahovat nejprve produkty ze skupiny "new", která má nejnižší primární klíč. Poté budou následovat
produkty ze skupiny "sale". Pořadí produktů v každé skupině určí atribut `orderInGroup`. Takto se běžně postupuje
u referencí, které cílí na nehierarchické entity.

Pokud chceme změnit pořadí skupin, můžeme použít řadicí omezení `pickFirstByEntityProperty` a explicitně
určit pořadí skupin. Například pokud chceme nejprve vypsat produkty ve skupině "sale", použijeme
následující dotaz:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Dotaz na produkty ve skupinách "sale" nebo "new" seřazené podle řetězce předchůdců s explicitním řazením](/documentation/user/en/query/ordering/examples/reference/reference-attribute-natural-multiple-explicit.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Seznam produktů ve skupinách "sale" nebo "new" seřazených podle řetězce předchůdců s explicitním řazením skupin
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Seznam produktů ve skupinách "sale" nebo "new" seřazených podle řetězce předchůdců s explicitním řazením skupin](/documentation/user/en/query/ordering/examples/reference/reference-attribute-natural-multiple-explicit.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Seznam produktů ve skupinách "sale" nebo "new" seřazených podle řetězce předchůdců s explicitním řazením skupin](/documentation/user/en/query/ordering/examples/reference/reference-attribute-natural-multiple-explicit.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Seznam produktů ve skupinách "sale" nebo "new" seřazených podle řetězce předchůdců s explicitním řazením skupin](/documentation/user/en/query/ordering/examples/reference/reference-attribute-natural-multiple-explicit.rest.json.md)</MDInclude>

</LS>

Pokud je produkt v obou skupinách, prioritu má skupina "sale" a ta bude použita pro řazení. Můžete použít různé
řadicí omezení a upravit řazení podle svých potřeb.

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
        volitelný argument, který určuje režim procházení referencí, výchozí hodnota je `DEPTH_FIRST`
    </dd>
    <dt>constraint:orderingConstraint+</dt>
    <dd>
        jedno nebo více [řadicích omezení](natural.md), která mění pořadí procházení referencí
        řazené entity před aplikací řazení `referenceProperty`
    </dd>
</dl>

Řadicí omezení `traverseByEntityProperty` lze použít pouze s omezením řazení [`referenceProperty`](#reference-property).
Vrácené entity řadí nejprve podle entit, na které odkazují, a teprve poté podle hodnoty vlastnosti reference.
Pokud je referencovaná entita hierarchická, můžete určit, zda má být hierarchie procházená v [hloubce-první](https://en.wikipedia.org/wiki/Depth-first_search)
nebo [šířce-první](https://en.wikipedia.org/wiki/Breadth-first_search) pořadí.

### Jak jsou entity umisťovány

Výsledek si představte jako sekvenci *bloků*, jeden pro každou referencovanou entitu. Pořadí výsledku určují dvě věci,
které můžete ovlivnit:

- **Pořadí bloků** je pořadí referencovaných entit. Řadicí omezení uvnitř
  `traverseByEntityProperty` je řadí – podle primárního klíče, atributu referencované entity atd. U
  hierarchické entity režim procházení také určuje, zda děti uzlu následují ihned po něm
  (`DEPTH_FIRST`), nebo až po všech uzlech jeho úrovně (`BREADTH_FIRST`).
- **Pořadí uvnitř bloku** určuje řadicí omezení, které následuje za `traverseByEntityProperty` v
  `referenceProperty`, typicky atribut reference jako `orderInCategory`. Entity se stejnou hodnotou
  jsou řazeny podle svého primárního klíče ve směru řazení.

Entita může odkazovat na více entit, ale je vrácena pouze jednou. Je umístěna do **prvního bloku, v pořadí bloků,
ve kterém má referenci s hodnotou pro řazení**. Reference bez této hodnoty entitu neumístí, ta pak čeká na pozdější blok.
Entity, které žádný blok neumístí, následují za všemi bloky v pořadí určeném dalším řadicím omezením dotazu.

Pouze hierarchický filtr omezuje, které referencované entity dostanou blok:

- Pokud dotaz filtruje podle [`hierarchyWithin`](../filtering/hierarchy.md#hierarchy-within) nebo
  [`hierarchyWithinRoot`](../filtering/hierarchy.md#hierarchy-within-root) na stejné referenci, blok dostanou pouze entity
  z filtrované části hierarchie. Produkt uvedený v kategorii je pak řazen v rámci podstromu této kategorie, i když
  patří také do kategorie, která je ve stromu dříve.
- Bez takového filtru dostane blok každá referencovaná entita. Zejména
  [`referenceHaving`](../filtering/references.md#reference-having) pouze vybírá, které entity budou vráceny:
  entita může být umístěna podle reference na entitu, kterou filtr nevyžadoval.

Entita může také odkazovat na *stejnou* entitu vícekrát, pokud kardinalita reference umožňuje duplikáty.
Všechny tyto reference spadají do bloku této jedné referencované entity a entita je řazena pouze podle jedné z nich:
té reference, která má nejnižší hodnoty [reprezentativních atributů](../../use/schema.md#kardinalita-referencí) mezi těmi,
které mají hodnotu pro řazení. Žádné omezení dotazu tuto volbu nemění – rozhodují vaše data: pokud má rozhodovat
konkrétní reference, nastavte atribut pro řazení pouze na ni.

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

##### Příklad: entita ve více kategoriích a pořadí bloků

</NoteTitle>

| Produkt | `orderInCategory` jeho referencí |
|---------|----------------------------------|
| A       | Cables: 2                        |
| B       | Accessories: 1, Phones: 1        |
| C       | Cables: 1, Phones: 2             |
| D       | Phones: 3                        |

S `DEPTH_FIRST` následují bloky pořadí Accessories, Cables, Cases, Phones:

- *Accessories* umístí B.
- *Cables* umístí C (1) a pak A (2).
- *Cases* nikoho neumístí.
- *Phones* umístí D. B a C také odkazují na Phones, ale už byly umístěny.

Výsledek je **B, C, A, D**.

S `BREADTH_FIRST` jdou nejprve kořenové kategorie, takže bloky následují pořadí Accessories, Phones, Cables,
Cases. *Phones* nyní předchází *Cables* a umístí C (2) a D (3), takže výsledek je **B, C, D, A**. Stejná data
dají jiný výsledek, protože se změnilo pořadí bloků.

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Příklad: reference bez hodnoty pro řazení

</NoteTitle>

| Produkt | `orderInCategory` jeho referencí |
|---------|----------------------------------|
| A       | Cables: 1                        |
| E       | Cables: *(žádná)*, Phones: 2     |
| F       | Cases: *(žádná)*                 |

Dotaz také řadí podle primárního klíče po referenci:
`orderBy(referenceProperty("categories", ...), entityPrimaryKeyNatural(ASC))`.

- *Cables* umístí A. E také odkazuje na Cables, ale tato reference nemá `orderInCategory`, takže E čeká.
- *Phones* umístí E podle jeho druhé reference.
- F nemá žádnou referenci s hodnotou, takže ho neumístí žádný blok. Následuje za všemi bloky, řazen podle primárního klíče.

Výsledek je **A, E, F**.

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Příklad: hierarchický filtr omezuje bloky, `referenceHaving` ne

</NoteTitle>

| Produkt | `orderInCategory` jeho referencí |
|---------|----------------------------------|
| G       | Cables: 1, Cases: 3              |
| H       | Cases: 2                         |

Vypisujete produkty kategorie *Cases* a chcete je v pořadí v této kategorii.

S `filterBy(hierarchyWithin("categories", entityPrimaryKeyInSet(3)))` dostane blok pouze *Cases*. Umístí H (2)
a pak G (3), takže výsledek je **H, G**.

S `filterBy(referenceHaving("categories", entityPrimaryKeyInSet(3)))` jsou vráceny stejné dva produkty, ale každý
kategorie dostane blok. *Cables* je první a umístí G podle jeho reference na Cables, *Cases* umístí H, takže výsledek
je **G, H**. G je řazen podle pozice v kategorii, o kterou jste nežádali. Chcete-li řadit produkty jedné kategorie
podle pořadí v této kategorii, filtrujte podle `hierarchyWithin`.

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Příklad: více referencí na stejnou entitu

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

Reference jednoho produktu na *Sale* se zkouší v pořadí hodnot `channel`, `app` před `web`, a první s `orderInGroup`
je použita:

- K je řazen podle 5, z jeho reference `app`. Reference `web` s 1 se nepoužije.
- L je řazen podle 2.
- M má v referenci `app` žádnou hodnotu, takže je řazen podle 3 z reference `web`.

Výsledek je **L, M, K**. Pokud má rozhodovat reference `web`, nastavte `orderInGroup` pouze na ně.

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Detailní pravidla

</NoteTitle>

Následující pravidla přesně popisují výše uvedené chování. *Vlastník* je entita, která je vrácena; *řádek* je jedna z jejích
referencí na referencovanou entitu, nazývanou *cíl*. Oba způsoby, jak může engine dotaz vyhodnotit – procházením indexů
nebo řazením přednačtených entit – dodržují stejná pravidla, včetně stránek, které překračují hranice bloků.

1. Filtrovaná hierarchie omezuje procházení. [`hierarchyWithin`](../filtering/hierarchy.md#hierarchy-within) nebo
   [`hierarchyWithinRoot`](../filtering/hierarchy.md#hierarchy-within-root) na řazené referenci poskytuje
   vyřešenou množinu uzlů, včetně [`excluding`](../filtering/hierarchy.md#excluding),
   [`excludingRoot`](../filtering/hierarchy.md#excluding-root), [`having`](../filtering/hierarchy.md#having),
   [`anyHaving`](../filtering/hierarchy.md#any-having) a
   [`directRelation`](../filtering/hierarchy.md#direct-relation). Pro referenci `hierarchyWithin(..., directRelation())` zahrnuje i samotné nadřazené uzly. Omezení musí být dosaženo z [`filterBy`](../basics.md#filtrování) přes [`and`](../filtering/logical.md#and),
   [`inScope`](../filtering/behavioral.md#in-scope) nebo [`userFilter`](../filtering/behavioral.md#uživatelský-filtr);
   omezení pod [`or`](../filtering/logical.md#or) nebo [`not`](../filtering/logical.md#not) neomezují
   procházení. Omezení uvnitř `inScope` platí pouze pro tento scope; ostatní scope zůstávají neomezené, pokud nemají
   vlastní omezení. Více souběžných hierarchických omezení přispívá sjednocením svých množin uzlů, protože každé může být
   splněno jiným řádkem. Bez kvalifikujícího hierarchického omezení je způsobilý každý cíl referencovaný ve scopech,
   které řazení zpracovává. [`referenceHaving`](../filtering/references.md#reference-having) vybírá vlastníky a
   nikdy nezužuje procházení; [`facetHaving`](../filtering/references.md#facet-having) jej také nezužuje.
2. Pro každý cíl je jeden blok. Obsahuje všechny řádky na tento cíl, bez ohledu na jejich reprezentativní atributy,
   ze scope, které řazení zpracovává. [`inScope`](behavioral.md#in-scope) řazení ponechá vlastníky jiných scope
   pro další řadič. Cíl je navštíven ve stromu hierarchie svého vlastního scope, nejprve živý strom, pak archivní strom,
   i když jeho vlastníci mají jiný scope. Vnořené řazení cílů používá cíle, které procházení navštíví,
   včetně předků potřebných pro průchod hierarchií; nezmenšuje se na cíle vybraných vlastníků.
3. V každém bloku je vlastník reprezentován svým prvním řádkem na tento cíl, který nese hodnotu, podle které se řadí.
   Řádky jednoho vlastníka na jeden cíl se zkouší ve vzestupném pořadí hodnot reprezentativních atributů. Řádek
   bez hodnoty předá vlastníka dalšímu řádku. Vlastníci jsou řazeni podle svých reprezentativních hodnot, při shodě
   podle primárního klíče vlastníka ve směru řazení. Vlastníci různých scope jsou sloučeni podle stejných pravidel.
   Pro [`entityPrimaryKeyNatural`](comparable.md#přirozené-řazení-podle-primárního-klíče) mají všichni vlastníci v bloku stejný primární
   klíč cíle, takže jejich vlastní primární klíče určují pořadí v požadovaném směru.
4. Vlastník bez hodnotného řádku pro vnořený řadič přechází na další vnořený řadič v bloku. Totéž platí pro vlastníka
   mimo scope kontejneru `inScope` obalujícího tento řadič a vlastníka scope, který neindexuje řazený
   [sortable attribute compound](../../use/schema.md#složené-řaditelné-atributy). Pokud jej neumístí žádný vnořený
   řadič, zůstává pro pozdější bloky. Vlastník umístěný v jednom bloku je vrácen pouze jednou; ten, kterého neumístí
   žádný blok, jde na další řadicí omezení po traverse. Tato pravidla platí i pro blok s jediným vlastníkem.
5. [`attributeSetExact`](constant.md#přesné-pořadí-hodnot-atributů-entit) funguje blok po bloku. Používá první
   hodnotný řádek z pravidla 3, i když tato hodnota není v seznamu a pozdější řádek má hodnotu v seznamu. Seznamové
   hodnoty jdou první v pořadí seznamu, při shodě podle vzestupného primárního klíče vlastníka. Neseznamová nebo
   chybějící hodnota předá vlastníka dalšímu vnořenému řadiči a pokud stále není umístěn, pozdějším blokům. Blok
   bez žádné hodnoty atributu nevybírá nic.
6. Řetězce [`Predecessor`](../../use/data-types.md#predecessor) zachovávají své pořadí v rámci každého bloku.
   Pokud řádky s různými hodnotami reprezentativních atributů přispívají řetězci, první řádek, který může řetězec
   umístit, reprezentuje vlastníka: nižší reprezentativní hodnoty předcházejí vyšším, a pro stejné hodnoty
   předchází živý řetězec archivnímu.

</Note>

Toto chování je nejlépe ilustrováno následujícím příkladem. Vypišme produkty v kategorii 'Accessories' v pořadí
podle atributu `orderInCategory` na referenci kategorie:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Dotaz na produkty v kategorii "Accessories" seřazené podle řetězce předchůdců](/documentation/user/en/query/ordering/examples/reference/reference-attribute-natural-hierarchy.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Seznam produktů v kategorii "Accessories" seřazených podle řetězce předchůdců

</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Seznam produktů v kategorii "Accessories" seřazených podle řetězce předchůdců](/documentation/user/en/query/ordering/examples/reference/reference-attribute-natural-hierarchy.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Seznam produktů v kategorii "Accessories" seřazených podle řetězce předchůdců](/documentation/user/en/query/ordering/examples/reference/reference-attribute-natural-hierarchy.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Seznam produktů v kategorii "Accessories" seřazených podle řetězce předchůdců](/documentation/user/en/query/ordering/examples/reference/reference-attribute-natural-hierarchy.rest.json.md)</MDInclude>

</LS>

Výsledek bude nejprve obsahovat produkty v kategorii *Accessories*, seřazené podle `orderInCategory` od nejvyššího po nejnižší,
pak produkty v kategorii *Christmas electronics* (která je prvním potomkem kategorie *Accessories* s
nejnižším primárním klíčem), pak produkty v kategorii *Smart wearable* (která nemá přímo související produkty),
pak produkty v kategorii *Bands* (která je prvním potomkem kategorie *Smart wearable*) a tak dále.
Pořadí odpovídá pořadí kategorií na následujícím obrázku:

![dynamic-tree.png](../../../en/query/requirements/assets/dynamic-tree.png)

Pokud produkt spadá jak do kategorie **Christmas** electronics, tak **Smart wearable**, bude uveden pouze jednou.
Je to proto, že v tomto dotazu se k procházení hierarchie používá primární klíč kategorie.

</Note>

Zde je další příklad: chceme vypsat produkty v kategorii *Accessories* v určitém pořadí. Toto pořadí je založeno
na atributu `orderInCategory` na referenci ke kategorii. Ale chceme procházet hierarchii
[šířkově-prvním způsobem](https://en.wikipedia.org/wiki/Breadth-first_search), kde by každá úroveň hierarchie měla být řazena
nejprve podle atributu `order` kategorie:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Seznam produktů šířkově-prvně podle pořadí v kategorii v pořadí kategorií](/documentation/user/en/query/ordering/examples/reference/reference-traverse-by.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek výpisu produktů podle pořadí v kategorii v šířkově-prvním pořadí kategorií
</NoteTitle>

<LS to="e,j">

<MDInclude sourceVariable="recordData">[Výsledek výpisu produktů podle pořadí v kategorii v šířkově-prvním pořadí kategorií](/documentation/user/en/query/ordering/examples/reference/reference-traverse-by.evitaql.json.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Výsledek výpisu produktů podle pořadí v kategorii v šířkově-prvním pořadí kategorií](/documentation/user/en/query/ordering/examples/reference/reference-traverse-by.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Výsledek výpisu produktů podle pořadí v kategorii v šířkově-prvním pořadí kategorií](/documentation/user/en/query/ordering/examples/reference/reference-traverse-by.rest.json.md)</MDInclude>

</LS>

Jak vidíte, můžete si uspořádat pořadí entit a referencí v hierarchii dle libosti.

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
        jedno nebo více [řadicích omezení](natural.md), která určují řazení podle atributů referencované entity
    </dd>
</dl>

Řadicí omezení `entityProperty` lze použít pouze v rámci požadavku [`referenceContent`](../requirements/fetching.md#referenční-obsah).
Umožňuje změnit kontext řazení reference z atributů samotné reference na atributy entity, na kterou reference ukazuje.

Jinými slovy, pokud má entita `Product` více referencí na entity `ParameterValue`, můžete tyto
reference seřadit například podle atributu `order` nebo `name` entity `ParameterValue`. Podívejme se na příklad:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získat produkt s parametry seřazenými podle priority](/documentation/user/en/query/ordering/examples/reference/entity-property.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Získat produkt s hodnotami parametrů seřazenými podle názvu
</NoteTitle>

<LS to="e,j">

<MDInclude sourceVariable="recordData.0">[Získat produkt s parametry seřazenými podle názvu](/documentation/user/en/query/ordering/examples/reference/entity-property.evitaql.json.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Získat produkt s parametry seřazenými podle názvu](/documentation/user/en/query/ordering/examples/reference/entity-property.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Získat produkt s parametry seřazenými podle názvu](/documentation/user/en/query/ordering/examples/reference/entity-property.rest.json.md)</MDInclude>

</LS>

</Note>

## Vlastnost skupiny entit

```evitaql-syntax
entityGroupProperty(
    constraint:orderingConstraint+
)
```

<dl>
    <dt>constraint:orderingConstraint+</dt>
    <dd>
        jeden nebo více [řadicích omezení](natural.md), která určují řazení podle atributů odkazované skupiny entit
    </dd>
</dl>

Řadicí omezení `entityGroupProperty` lze použít pouze v rámci požadavku [`referenceContent`](../requirements/fetching.md#referenční-obsah). Umožňuje změnit kontext řazení referencí z atributů samotné reference na atributy skupinové entity, ve které je reference agregována.

Jinými slovy, pokud má entita `Product` více referencí na entity `ParameterValue`, které jsou seskupeny podle jejich přiřazení k entitě `Parameter`, můžete tyto reference řadit primárně podle atributu `name` seskupující entity a sekundárně podle atributu `name` referencované entity. Podívejme se na příklad:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získat produkt s parametry seřazenými podle názvu jejich skupiny a názvu](/documentation/user/en/query/ordering/examples/reference/entity-group-property.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Získat produkt s parametry seřazenými podle jejich priority
</NoteTitle>

<LS to="e,j,c">

<MDInclude sourceVariable="recordData.0">[Získat produkt s parametry seřazenými podle názvu jejich skupiny a názvu](/documentation/user/en/query/ordering/examples/reference/entity-group-property.evitaql.json.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Získat produkt s parametry seřazenými podle názvu jejich skupiny a názvu](/documentation/user/en/query/ordering/examples/reference/entity-group-property.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Získat produkt s parametry seřazenými podle názvu jejich skupiny a názvu](/documentation/user/en/query/ordering/examples/reference/entity-group-property.rest.json.md)</MDInclude>

</LS>

</Note>