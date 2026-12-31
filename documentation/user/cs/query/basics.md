---
title: Dotazovací jazyk
perex: Dotazovací jazyk je jádrem každého databázového stroje. evitaDB zvolila funkcionální formu jazyka namísto jazyka podobného SQL, což je více v souladu s jejím vnitřním fungováním a především to umožňuje mnohem větší otevřenost pro transformace.
date: '11.5.2026'
author: Jan Novotný
proofreading: done
preferredLang: evitaql
translated: 'true'
commit: 'c4e9bd965a8c78c361c0ada1ddbde67368641403'
---
<LS to="e,j,c">

Dotaz v jazyce evitaDB tvoří vnořené funkce, kterým říkáme „omezení“.
Každé omezení má název a argumenty v závorkách podle vzoru `constraintName(arguments)`.
Argumentem může být hodnota podporovaného [datového typu](../use/data-types.md) nebo další omezení.
Argumenty a omezení oddělujte čárkou jako v zápisu
`argument1, argument2`. Řetězce zapisujte v uvozovkách <LS to="e">`'toto je řetězec'` nebo </LS>`"toto je řetězec"`.

</LS>
<LS to="g,r">

Dotaz v jazyce evitaDB tvoří vnořené objekty JSON a primitivní hodnoty, které představují jednotlivá „omezení“.
Klíč vlastnosti určuje název omezení a hodnota vlastnosti obsahuje jeho argumenty.
Argumentem může být hodnota podporovaného [datového typu](../use/data-types.md) nebo další omezení.
Způsob zápisu závisí na konkrétním omezení a na tom, jaké argumenty přijímá:

- jako primitivní hodnota, pokud omezení přijímá jediný primitivní argument
	- `constraintName: "string argument"`
	- `constraintName: [ value1, value2 ]`
- jako vnořený objekt obsahující více argumentů (např. více primitivních argumentů)
	- `constraintName: { argument1: 100, argument2: [ 45 ] }`
- jako vnořený objekt obsahující podřízená omezení
	- `constraintName: { childConstraintName: "string argument" }`

Tyto způsoby zápisu lze i kombinovat.

</LS>

Tento zápis je určený lidem. V kódu má dotaz podobu stromu objektů, který můžete sestavit přímo,
bez převodu přes textový zápis. Dotazy v SQL se naproti tomu zapisují jako řetězce.

Dotaz má tyto čtyři <LS to="g">_logické_</LS> části:

- **[hlavička](#hlavička)** určuje dotazovanou kolekci entit a umožňuje označit dotaz vlastními štítky. Je povinná,
  pokud filtr neobsahuje omezení na globálně unikátní atribut.
- **[filtrování](#filtrování)** určuje, které entity dotaz vrátí. Bez filtru dotaz vrátí všechny entity v kolekci.
- **[řazení](#řazení)** určuje pořadí entit ve výsledku. Bez něj se entity řadí vzestupně podle celočíselného
  primárního klíče.
- **[požadavky](#požadavky)** upřesňují například stránkování, rozsah dat vrácených entit a výpočet doprovodných
  datových struktur. Bez požadavků dotaz vrátí jen primární klíče entit.

## Gramatika

<LS to="e,j,c">
Gramatika dotazu je následující:
</LS>
<LS to="g,r">
Gramatika celého dotazu je následující:
</LS>

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad gramatiky dotazu](/documentation/user/en/query/examples/grammar.evitaql)

</SourceCodeTabs>

Nebo složitější příklad:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad gramatiky složitého dotazu](/documentation/user/en/query/examples/complexGrammar.evitaql)

</SourceCodeTabs>

<LS to="g">

Část _header_ (dotazovaná kolekce) je součástí názvu dotazu GraphQL. Části _filter_, _order_ a _require_ určujete
jeho argumenty. Část _require_ má v GraphQL zvláštní podobu. Argumentem GraphQL můžete zadat jen obecná omezení
části _require_, která určují pravidla výpočtů. Hlavní část požadavků určují výstupní pole dotazu GraphQL.
Ta říkají, jaká data mají vrácené entity obsahovat a jaké další výsledky má dotaz vrátit. V ostatních API
tato možnost není. V GraphQL přesnou podobu výsledku určujete výběrem polí, která nabízí doménové schéma evitaDB.

Jednodušší varianty zápisu najdete v části [Definice dotazů v GraphQL API](../use/api/query-data.md#definice-dotazů-v-graphql-api).
Základní pravidla jsou u všech variant stejná.

</LS>
<LS to="r">
Část _header_ (dotazovaná kolekce) je součástí cesty URL. Části _filter_, _order_ a _require_ se zapisují
jako vlastnosti vstupního objektu JSON.

Jednodušší varianty zápisu najdete v části [Definice dotazů v REST API](../use/api/query-data.md#definice-dotazů-v-rest-api).
Základní pravidla jsou u všech variant stejná.

</LS>

<LS to="e,j,c">

Obvykle je povinná jen část `collection`.
Pokud však část `filterBy` obsahuje omezení na globálně unikátní atribut, můžete vynechat i část `collection`.
evitaDB pak z atributu sama určí kolekci.
Každá z částí `collection`, `filterBy`, `orderBy` a `require` smí být v dotazu nejvýše jednou.
Na pořadí částí nezáleží. Následující příklad ukazuje nejjednodušší platný dotaz.

</LS>
<LS to="g,r">

Obvykle je povinná jen část `collection`. Zpravidla ji určíte tím, že použijete konkrétní
<LS to="g">dotaz GraphQL</LS><LS to="r">endpoint REST</LS> s předem daným názvem kolekce. Můžete však použít i
obecný <LS to="g">dotaz GraphQL</LS><LS to="r">endpoint REST</LS>, jehož možnosti výrazně omezuje generované schéma,
a filtrovat podle globálně unikátního atributu. Část `collection` pak můžete vynechat,
protože evitaDB určí kolekci podle atributu.
<LS to="g">Ostatní části zadávané jako argumenty jsou volitelné. GraphQL však vyžaduje alespoň jedno výstupní pole.</LS>
<LS to="r">Ostatní části zadávané jako vlastnosti vstupního objektu JSON jsou volitelné.</LS>
Každá z částí _header_, _filter_, _order_ a _require_ smí být v dotazu nejvýše jednou.

V dotazech <LS to="g">GraphQL</LS><LS to="r">REST</LS>
názvy omezení obvykle označují i cílová data (například názvem atributu). Tím se tato API liší od ostatních.
Schéma <LS to="g">GraphQL</LS><LS to="r">REST</LS>
tak může přizpůsobit povolenou hodnotu vlastnosti konkrétnímu omezení a jeho cílovým datům.
IDE pak může argumenty omezení správně doplňovat a ověřovat.

Následující příklad ukazuje nejjednodušší platný dotaz.

</LS>

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad nejjednoduššího dotazu](/documentation/user/en/query/examples/simplestQuery.evitaql)

</SourceCodeTabs>

Platí i následující dotaz s jiným pořadím částí. Kvůli čitelnosti doporučujeme pořadí
`head`, `filterBy`, `orderBy`, `require`.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad náhodného pořadí částí dotazu](/documentation/user/en/query/examples/randomOrderQuery.evitaql)

</SourceCodeTabs>

<LS to="g,r">
<Note type="info">

<NoteTitle toggles="true">

##### Chcete si přečíst více o tom, jak byla gramatika navržena?
</NoteTitle>

Podrobnosti o gramatice dotazů <LS to="g">GraphQL</LS><LS to="r">REST</LS>
najdete v [článku o návrhu dotazovacího jazyka](/documentation/blog/en/02-designing-evita-query-language-for-graphql-api.md).

</Note>
</LS>

### Formát syntaxe

V dokumentaci popisujeme omezení v sekci **Syntaxe** v tomto formátu:

```evitaql-syntax
constraintName(
    argument:type,specification
    constraint:type,specification
)
```

<dl>
  <dt>argument:type,specification</dt>
  <dd>
    Položka argument určuje typ argumentu na dané pozici. Zápis `argument:string` například označuje
    řetězcový argument.
  </dd>
  <dt>constraint:type,specification</dt>
  <dd>
    Položka constraint označuje argument, kterým je omezení. Před dvojtečkou vždy stojí nadřazený typ omezení
    (`filter`/`order`/`require`) jako v zápisu `filterConstraint:any`.

    Za dvojtečkou stojí přesný typ povoleného omezení nebo klíčové slovo `any`, pokud lze použít libovolné
    samostatné omezení.
  </dd>
</dl>

<LS to="g,r">

<Note type="warning">

Tento zápis popisuje základní jazyk evitaQL. V API
<LS to="g">GraphQL</LS><LS to="r">REST</LS>
platí stejné názvy a argumenty omezení, jen se zapisují trochu jinak.
<LS to="g">Omezení a dotazy specifické pro GraphQL mají vlastní dokumentaci.</LS>

</Note>

</LS>

#### Variadické argumenty

Pokud argument přijímá více hodnot stejného typu (pole), na konec specifikace se přidává jeden z těchto znaků:

<dl>
  <dt>`*` (hvězdička)</dt>
  <dd>označuje volitelný vícehodnotový argument, který může mít libovolný počet hodnot včetně nuly.</dd>
  <dt>`+` (plus)</dt>
  <dd>označuje povinný vícehodnotový argument, který musí mít alespoň jednu hodnotu.</dd>
</dl>

<Note type="info">

<NoteTitle toggles="false">

##### Příklad variadických argumentů
</NoteTitle>

<dl>
  <dt>`argument:string+`</dt>
  <dd>
    argument na této pozici přijímá pole <LS to="e,j,r,g">[řetězců](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/String.html)</LS><LS to="c">[řetězců](https://learn.microsoft.com/en-us/dotnet/api/system.string)</LS>,
    které musí obsahovat alespoň jednu položku
  </dd>
  <dt>`argument:int*`</dt>
  <dd>
    argument na této pozici přijímá pole hodnot typu <LS to="e,j,r,g">[int](https://docs.oracle.com/javase/tutorial/java/nutsandbolts/datatypes.html)</LS><LS to="c">[int](https://learn.microsoft.com/en-us/dotnet/api/system.int32)</LS>,
    které může obsahovat libovolný počet položek včetně nuly
  </dd>
  <dt>`filterConstraint:any*`</dt>
  <dd>
    argument na této pozici přijímá pole libovolných samostatných filtračních omezení, které může být i prázdné
  </dd>
</dl>

</Note>

#### Povinné argumenty

Povinný argument je označen znakem `!` (vykřičník) nebo v případě variadických argumentů znakem `+` (plus).

<Note type="info">

<NoteTitle toggles="false">

##### Příklad povinných argumentů
</NoteTitle>

<dl>
  <dt>`argument:string`</dt>
  <dd>
    argument na této pozici přijímá hodnotu typu <LS to="e,j,r,g">[String](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/String.html)</LS><LS to="c">[string](https://learn.microsoft.com/en-us/dotnet/api/system.string)</LS>,
    která může být null
  </dd>
  <dt>`argument:int!`</dt>
  <dd>
    na této pozici musíte zadat hodnotu typu <LS to="e,j,r,g">[int](https://docs.oracle.com/javase/tutorial/java/nutsandbolts/datatypes.html)</LS><LS to="c">[int](https://learn.microsoft.com/en-us/dotnet/api/system.int32)</LS>
  </dd>
</dl>

</Note>

#### Kombinované argumenty

Více specifikací můžete ve výrazu spojit operátorem `|` (logické NEBO) a seskupit je pomocí závorek `()`.

<Note type="info">

<NoteTitle toggles="false">

##### Příklad kombinovaných argumentů
</NoteTitle>

<dl>
  <dt>`filterConstraint:(having|excluding)`</dt>
  <dd>
    lze zadat nejvýše jedno z omezení `having` a `excluding`. Jiné typy filtračních omezení nejsou povolené.
  </dd>
  <dt>`filterConstraint:(having|excluding)!`</dt>
  <dd>
    musíte zadat právě jedno z omezení `with` a `exclude`. Jiné typy filtračních omezení nejsou povolené.
  </dd>
  <dt>`filterConstraint:(having|excluding)*`</dt>
  <dd>
    můžete zadat omezení `having`, `excluding`, obě nebo žádné. Jiné typy filtračních omezení nejsou povolené.
  </dd>
  <dt>`filterConstraint:(having|excluding)+`</dt>
  <dd>
    musíte zadat alespoň jedno omezení `having` nebo `excluding`. Jiné typy filtračních omezení nejsou povolené.
  </dd>
</dl>

</Note>

### Pravidla pojmenování omezení

Aby byla omezení srozumitelnější, držíme se při jejich pojmenovávání několika pravidel:

1. Název entity by měl mít tvar (čas), který odpovídá anglické formulaci dotazu: *query collection ..., and filter entities by ..., and order result by ..., and require ...*
    - Dotaz by měl být srozumitelný i někomu, kdo nezná syntaxi ani vnitřní fungování evitaDB.
2. Název omezení začíná označením části entity, na kterou míří (`entity`, `attribute`, `reference`). Za ním následuje <LS to="g,r">obvykle označení cílových dat a pak</LS> slovo, které vystihuje podstatu omezení.
3. Pokud omezení dává smysl jen uvnitř určitého nadřazeného omezení, jinde ho použít nelze. Druhé pravidlo pak
   nemusí platit, protože kontext je zřejmý z nadřazeného omezení.

## Obecná pravidla dotazů

### Převod datových typů

Pokud hodnota zadaná jako argument omezení neodpovídá datovému typu atributu, evitaDB se ji před porovnáním
pokusí automaticky převést na správný typ. Proto můžete pro porovnání s číselnými typy zadat i *řetězcové* hodnoty.
Automatickému převodu se vyhnete, když rovnou zadáte hodnotu správného typu.

### Omezení nad atributy typu pole

U atributu typu pole stačí, aby omezení splňovala **alespoň jedna** položka pole. Pak mu vyhovuje celá entita.

Představte si atribut `oneDayDeliveryCountries`, který obsahuje pole hodnot typu <LS to="e,j,r,g">[String](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/String.html)</LS><LS to="c">[string](https://learn.microsoft.com/en-us/dotnet/api/system.string)</LS>,
konkrétně `GB`, `FR` a `CZ`. Hodnota *GB* je v poli, takže entita vyhoví následujícímu omezení
[`attributeEquals`](filtering/comparable.md#shoda-hodnoty-atributu) <LS to="e,j,c">`attributeEquals("oneDayDeliveryCountries", "GB")`</LS>
<LS to="g">`attributeOneDayDeliveryCountriesEquals: "GB"`</LS>
<LS to="r">`"attributeOneDayDeliveryCountriesEquals": "GB"`</LS>.

Ve složitějším příkladu má entita atribut `validity`, který obsahuje pole hodnot typu
[`DateTimeRange`](../use/data-types.md#datetimerange). Každá hodnota určuje období, kdy lze entitu použít:

```plain
[2023-01-01T00:00:00+01:00,2023-02-01T00:00:00+01:00]
[2023-06-01T00:00:00+01:00,2023-07-01T00:00:00+01:00]
[2023-12-01T00:00:00+01:00,2024-01-01T00:00:00+01:00]
```

Entita je platná jen v lednu, červnu a prosinci 2023. Zda ji lze použít v květnu (například koupit produkt),
můžete ověřit omezením <LS to="e,j,c">`attributeInRange("validity", "2023-05-05T00:00:00+01:00")`</LS>
<LS to="g">`attributeValidityInRange: "2023-05-05T00:00:00+01:00"`</LS>
<LS to="r">`"attributeValidityInRange": "2023-05-05T00:00:00+01:00"`</LS>. Dotaz nic nevrátí, protože žádný
z intervalů v poli `validity` nezahrnuje zadané datum a čas. Dotaz s červnovým datem a omezením
<LS to="e,j,c">`attributeInRange("validity", "2023-06-05T00:00:00+01:00")`</LS>
<LS to="g">`attributeValidityInRange: "2023-06-05T00:00:00+01:00"`</LS>
<LS to="r">`"attributeValidityInRange": "2023-06-05T00:00:00+01:00"`</LS> entitu vrátí,
protože jeden z intervalů v poli zadané datum a čas zahrnuje.

## Hlavička

<LS to="e,j,c">V hlavičce určíte dotazovanou kolekci entit omezením `collection`.</LS>
<LS to="g,r">Dotazovanou kolekci entit určíte v rámci <LS to="g">názvu dotazu GraphQL</LS><LS to="r">URL endpointu</LS>.</LS>
Kolekci můžete vynechat <LS to="g,r">při použití obecného <LS to="g">dotazu GraphQL</LS><LS to="r">endpointu</LS></LS>,
pokud [filterBy](#filtrování) obsahuje omezení na globálně unikátní atribut.
Jedním z nejdůležitějších případů použití v e-commerce je přiřazení požadovaného URI k existující entitě.
Podrobný návod najdete v kapitole o [směrování](../solve/routing.md).

K dotazu můžete přidat jeden nebo více [štítků](header/label.md). evitaDB je připojí ke
[stopám](../operate/observe.md#trasování) dotazu a uloží je spolu s dotazem do záznamu provozu.
Záznam můžete později analyzovat nebo přehrát.

- [collection](header/collection.md)
- [label](header/label.md)

## Filtrování

Filtrační omezení vybírají z dotazované kolekce jen entity, které splňují zadané podmínky, podobně jako klauzule
„where“ v SQL. K dispozici jsou následující filtrační omezení.

### Logická omezení

Logická omezení provádějí logické operace nad výsledky podřízených omezení:

- [and](filtering/logical.md#and)
- [or](filtering/logical.md#or)
- [not](filtering/logical.md#not)

### Behaviorální omezení

Behaviorální omezení obalují jiná filtrační omezení a mění způsob, jakým se vyhodnocují.
Sama podle dat entity nefiltrují:

- [in scope](filtering/behavioral.md#v-rozsahu)
- [user filter](filtering/behavioral.md#uživatelský-filtr)
- [`filterGroupBy`](requirements/reference.md#filtrování-souhrnu-referencí)

### Konstantní omezení

Konstantní omezení přímo určují primární klíče entit ve výsledku nebo rozsah, ve kterém se má filtrovat:

- [entity primary key in set](filtering/constant.md#primární-klíč-entity-v-množině)
- [scope](filtering/constant.md#rozsah)

### Lokalizační omezení

Lokalizační omezení vybírají pro [lokalizované atributy](../use/data-model.md#lokalizované-atributy) jednu
<LS to="e,j,r,g">[lokalizaci](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Locale.html)</LS><LS to="c">[lokalizaci](https://learn.microsoft.com/en-us/dotnet/api/system.globalization.cultureinfo)</LS>. Ostatní filtrační omezení pak při porovnávání těchto atributů
použijí hodnoty pro vybranou lokalizaci:

- [entity locale equals](filtering/locale.md#entity-locale-equals)

### Porovnávací omezení

Porovnávací omezení porovnávají zadanou hodnotu s atributem nebo primárním klíčem entity.
Do výsledku se dostanou jen entity, které podmínku splňují.

- [attribute equals](filtering/comparable.md#shoda-hodnoty-atributu)
- [attribute greater than](filtering/comparable.md#atribut-větší-než)
- [attribute greater than, equals](filtering/comparable.md#atribut-větší-nebo-roven)
- [attribute less than](filtering/comparable.md#atribut-menší-než)
- [attribute less than, equals](filtering/comparable.md#atribut-menší-nebo-roven)
- [attribute between](filtering/comparable.md#hodnota-atributu-v-rozsahu)
- [attribute in set](filtering/comparable.md#hodnota-atributu-v-množině)
- [attribute is](filtering/comparable.md#atribut-existuje)
- [`entityPrimaryKeyGreaterThan`](filtering/comparable.md#primární-klíč-entity-větší-než)
- [`entityPrimaryKeyGreaterThanEquals`](filtering/comparable.md#primární-klíč-entity-větší-nebo-roven)
- [`entityPrimaryKeyLessThan`](filtering/comparable.md#primární-klíč-entity-menší-než)
- [`entityPrimaryKeyLessThanEquals`](filtering/comparable.md#primární-klíč-entity-menší-nebo-roven)
- [`entityPrimaryKeyBetween`](filtering/comparable.md#primární-klíč-entity-v-rozmezí)

### Řetězcová omezení

Řetězcová omezení jsou podobná [porovnávacím omezením](#porovnávací-omezení). Pracují výhradně s atributy typu
<LS to="e,j,r,g">[String](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/String.html)</LS><LS to="c">[string](https://learn.microsoft.com/en-us/dotnet/api/system.string)</LS> a umožňují operace specifické pro řetězce:

- [attribute contains](filtering/string.md#atribut-obsahuje)
- [attribute starts with](filtering/string.md#atribut-začíná-řetězcem)
- [attribute ends with](filtering/string.md#atribut-končí-řetězcem)

### Rozsahová omezení

Rozsahová omezení jsou podobná [porovnávacím omezením](#porovnávací-omezení). Pracují výhradně s atributy typu
<LS to="e,j,r,g"><SourceClass>evita_common/src/main/java/io/evitadb/dataType/Range.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/DataTypes/Range.cs</SourceClass></LS> a umožňují operace specifické pro rozsahy:

- [attribute in range](filtering/range.md#atribut-v-rozsahu)
- [attribute in range now](filtering/range.md#aktuální-čas-v-rozsahu-atributu)

### Cenová omezení

Cenová omezení vybírají entity, které mají cenu splňující zadanou podmínku:

- [price in currency](filtering/price.md#cena-v-měně)
- [price in price lists](filtering/price.md#cena-v-ceníku)
- [price valid in](filtering/price.md#cena-platná-v-čase)
- [`priceValidInNow`](filtering/price.md#cena-platná-nyní)
- [price between](filtering/price.md#cena-v-rozmezí)

### Referenční omezení

Referenční omezení umožňují filtrovat entity podle toho, zda jejich reference na jiné entity mají určité atributy,
nebo podle toho, zda referencovaná entita sama splňuje filtrační omezení:

- [reference having](filtering/references.md#reference-having)
- [entity having](filtering/references.md#entity-having)
- [`groupHaving`](filtering/references.md#group-having)
- [facet having](filtering/references.md#facet-having)
  - [`includingChildren`](filtering/references.md#including-children)
  - [`includingChildrenHaving`](filtering/references.md#including-children-having)
  - [`includingChildrenExcept`](filtering/references.md#including-children-except)
- [`histogramHaving`](filtering/references.md#histogram-having)

### Hierarchická omezení

Hierarchická omezení využívají reference na entity uspořádané do stromu. Můžete tak vybrat entity, které odkazují
na určitou část stromu:

- [hierarchy within](filtering/hierarchy.md#hierarchywithin)
- [`hierarchyWithinSelf`](filtering/hierarchy.md#hierarchywithin)
- [hierarchy within root](filtering/hierarchy.md#hierarchywithinroot)
- [`hierarchyWithinRootSelf`](filtering/hierarchy.md#hierarchywithinroot)
- [excluding root](filtering/hierarchy.md#excludingroot)
- [excluding](filtering/hierarchy.md#excluding)
- [having](filtering/hierarchy.md#having)
- [any having](filtering/hierarchy.md#anyhaving)
- [direct relation](filtering/hierarchy.md#directrelation)

## Řazení

Omezení řazení určují pořadí entit ve výsledku, podobně jako klauzule „order by“ v SQL.
K dispozici jsou následující omezení řazení:

- [entity primary key in filter](ordering/constant.md#přesné-pořadí-primárních-klíčů-entit-použité-ve-filtru)
- [entity primary key exact](ordering/constant.md#přesné-pořadí-primárních-klíčů-entit)
- [entity primary key natural](ordering/comparable.md#přirozené-řazení-podle-primárního-klíče)
- [attribute set in filter](ordering/constant.md#přesné-pořadí-hodnot-atributů-entit-použité-ve-filtru)
- [attribute set exact](ordering/constant.md#přesné-pořadí-hodnot-atributů-entit)
- [attribute natural](ordering/comparable.md#přirozené-řazení-podle-atributu)
- [price natural](ordering/price.md#řazení-podle-prodejní-ceny)
- [price discount](ordering/price.md#řazení-podle-slevy)
- [reference property](ordering/reference.md#reference-property)
  - [`pickFirstByEntityProperty`](ordering/reference.md#pick-first-by-entity-property)
  - [`traverseByEntityProperty`](ordering/reference.md#traverse-by-entity-property)
- [entity property](ordering/reference.md#entity-property)
- [entity group property](ordering/reference.md#entity-group-property)
- [random](ordering/random.md#náhodné-řazení)
- [`randomWithSeed`](ordering/random.md#náhodné-řazení-se-seedem)
- [`segments`](ordering/segment.md#segmenty)
  - [`segment`](ordering/segment.md#segment)
    - [`limit`](ordering/segment.md#segment)
- [in scope](ordering/behavioral.md#in-scope)
- [`orderGroupBy`](requirements/reference.md#řazení-souhrnu-referencí)

## Požadavky

Požadavky nemají přímou obdobu v jiných databázových jazycích. Určují například doprovodné výpočty, stránkování
a rozsah dat načítaných pro každou entitu. Počet ani pořadí vrácených entit neovlivňují.
K dispozici jsou následující požadavky:

### Behaviorální omezení

Behaviorální omezení obalují jiné požadavky a mění způsob, jakým se vyhodnocují:

- [in scope](requirements/behavioral.md#požadavky-v-určitém-rozsahu)

### Stránkování

Požadavky na stránkování určují, kterou část výsledku filtrování dotaz vrátí a jak bude tato část velká.

<LS to="e,j,r,c">
- [page](requirements/paging.md#stránka)
- [strip](requirements/paging.md#výřez)
- [gap](requirements/paging.md#mezera)
- [spacing](requirements/paging.md#mezery-na-stránkách)
</LS>
<LS to="g">
- [dotazy typu `list`](requirements/paging.md#stránkování-dotazů-typu-list)
- [dotazy typu `query` s `recordPage`](requirements/paging.md#stránka-recordpage)
- [dotazy typu `query` s `recordStrip`](requirements/paging.md#výřez-recordstrip)
- [gap](requirements/paging.md#mezera)
- [spacing](requirements/paging.md#mezery-na-stránkách)
</LS>

### Načítání (úplnost)

Požadavky na načítání určují, jaká data dotaz u každé entity vrátí. <LS to="e,j,r,c">Ve výchozím nastavení
obsahuje výsledek jen odkazy na entity typu
<LS to="e,j,r"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/structure/EntityReference.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Data/Structure/EntityReference.cs</SourceClass></LS>.</LS>
Pokud chcete načíst tělo entity, přidejte do dotazu některý z následujících požadavků:

- [entity fetch](requirements/fetching.md#entity-fetch)
- [entity group fetch](requirements/fetching.md#entity-group-fetch)
- [attribute content](requirements/fetching.md#obsah-atributů)
- [associated data content](requirements/fetching.md#obsah-asociovaných-dat)
- [price content](requirements/fetching.md#obsah-cen)
- [accompanying price content](requirements/fetching.md#načítání-doprovodných-cen)
- [reference content](requirements/fetching.md#obsah-referencí)
- [hierarchy content](requirements/fetching.md#obsah-hierarchie)
<LS to="e,j,r,c">
- [`attributeContentAll`](requirements/fetching.md#všechny-atributy)
- [`associatedDataContentAll`](requirements/fetching.md#všechna-asociovaná-data)
- [`priceContentRespectingFilter`](requirements/fetching.md#ceny-podle-filtru)
- [`priceContentAll`](requirements/fetching.md#všechny-ceny)
- [`accompanyingPriceContentDefault`](requirements/fetching.md#načítání-doprovodných-cen)
- [`referenceContentWithAttributes`](requirements/fetching.md#reference-s-atributy)
- [`dataInLocales`](requirements/fetching.md#data-v-lokalizacích)
- [`dataInLocalesAll`](requirements/fetching.md#všechna-data-v-lokalizacích)
</LS>
<LS to="e,j,c">
- [`referenceContentAll`](requirements/fetching.md#všechny-reference)
- [`referenceContentAllWithAttributes`](requirements/fetching.md#všechny-reference-s-atributy)
</LS>

### Hierarchie

Požadavky na hierarchii nechají databázi sestavit datovou strukturu, ze které můžete vykreslit nabídku
s entitami přehledně uspořádanými do stromu:

- [hierarchy of self](requirements/hierarchy.md#hierarchie-dotazované-entity)
- [hierarchy of reference](requirements/hierarchy.md#hierarchie-reference)
- [from root](requirements/hierarchy.md#od-kořene)
- [from node](requirements/hierarchy.md#od-uzlu)
- [children](requirements/hierarchy.md#potomci)
- [siblings](requirements/hierarchy.md#sourozenci)
- [parents](requirements/hierarchy.md#předci)
- [stop at](requirements/hierarchy.md#zastavení-průchodu)
- [distance](requirements/hierarchy.md#vzdálenost)
- [level](requirements/hierarchy.md#úroveň)
- [node](requirements/hierarchy.md#uzel)
- [statistics](requirements/hierarchy.md#statistiky)

### Reference

Na základě těchto požadavků sestaví evitaDB souhrn všech fasetovaných referencí entity. Reference rozdělí do skupin
a u každé volby spočítá, kolik entit jí odpovídá. Souhrn může také ukázat odhad, kolik entit zbude po přidání
dané volby do filtru, a volitelně i číselné histogramy pro jednotlivé skupiny, například pro filtry s posuvníkem:

- [reference summary](requirements/reference.md#souhrn-referencí)
<LS to="e,j,r,c">
- [reference summary of reference](requirements/reference.md#souhrn-pro-konkrétní-referenci)
</LS>
- [histogram statistics](requirements/reference.md#histogramové-statistiky)
<LS to="e,j,c">
- [`referenceSummaryWithHistograms`](requirements/reference.md#histogramové-statistiky)
- [`referenceSummaryOfReferenceWithHistograms`](requirements/reference.md#histogramové-statistiky)
</LS>
- [facet groups conjunction](requirements/reference.md#konjunkce-skupin-faset)
- [facet groups disjunction](requirements/reference.md#disjunkce-skupin-faset)
- [facet groups negation](requirements/reference.md#negace-skupin-faset)
- [`facetGroupsExclusivity`](requirements/reference.md#exkluzivita-skupin-faset)
- [`facetCalculationRules`](requirements/reference.md#pravidla-výpočtu-faset)

### Histogram

Požadavky na histogram umožňují získat rozložení entit podle číselné hodnoty konkrétního atributu
nebo podle prodejní ceny:

- [attribute histogram](requirements/histogram.md#histogram-atributu)
- [price histogram](requirements/histogram.md#cenový-histogram)

### Cena

Požadavek na cenu určuje, kterou podobu prodejní ceny má evitaDB použít při filtrování, řazení
nebo výpočtu histogramů entit:

- [price type](requirements/price.md#typ-ceny)
- [default accompanying price lists](requirements/price.md#výchozí-doprovodné-ceníky)

### Telemetrie

Pomocí požadavků na telemetrii získáte dodatečné údaje o tom, jak databázový stroj dotaz zpracoval:

- [query telemetry](requirements/telemetry.md#telemetrie-dotazu)
<LS to="e,j,g,r">
- [`plan`](requirements/telemetry.md#plán-vzorců)
</LS>
