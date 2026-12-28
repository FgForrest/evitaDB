---
title: Stránkování
perex: Omezení požadavků na stránkování pomáhají procházet velké seznamy záznamů tím, že je rozdělí na několik částí, které jsou požadovány samostatně. Tato technika se používá ke snížení množství dat přenášených po síti a ke snížení zátěže serveru. evitaDB podporuje několik způsobů stránkování výsledků dotazů, které jsou popsány v této sekci.
date: '23.7.2023'
author: Jan Novotný
proofreading: done
preferredLang: evitaql
translated: 'true'
commit: '9ab772afe8a5f0050faeb0baaa4d21b78e24c26f'
---
<LS to="g">

V GraphQL závisí způsob stránkování výsledků na typu dotazu. Hlavní rozdíl je mezi
[dotazy typu `list`](../../use/api/query-data.md#list-dotazy) a [dotazy typu `query`](../../use/api/query-data.md#query-dotazy).
U dotazů typu `query` můžete stránkovat pomocí `page` nebo `strip`.

## Stránkování dotazů typu `list`

Podle [podrobného popisu dotazů typu `list`](../../use/api/query-data.md#list-dotazy) slouží dotazy typu `list`
k rychlému výpisu entit, a proto nabízejí jen základní možnosti stránkování.

Stránkování určují argumenty `limit` a `offset` v poli `listCollectionName`. Odpověď neobsahuje metadata
o stránkování, jako je celkový počet záznamů nebo číslo stránky:

<SourceCodeTabs langSpecificTabOnly>

[Příklad získání třetí stránky výsledků pomocí dotazu typu list](/documentation/user/en/query/requirements/examples/paging/listEntities.graphql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek stránkování dotazu typu list
</NoteTitle>

Odpověď obsahuje 11. až 15. záznam z výpisu. Dotaz nepožaduje obsah entit, proto odpověď obsahuje pouze jejich
primární klíče. Protože dotaz neurčuje řazení, klíče jsou seřazené vzestupně.

<LS to="g">

<MDInclude sourceVariable="data.listProduct">[Datový blok se stránkou výsledků](/documentation/user/en/query/requirements/examples/paging/listEntities.graphql.json.md)</MDInclude>

</LS>

</Note>

</LS>

<LS to="g">

## Stránkování dotazů typu `query`

[Dotazy typu `query`](../../use/api/query-data.md#query-dotazy) podporují dva způsoby stránkování,
`page` (pole `recordPage`) a `strip` (pole `recordStrip`). Oba vracejí metadata o stránkování.

### Stránka (`recordPage`)

</LS>
<LS to="e,j,r,c">

## Stránka

```evitaql-syntax
page(
    argument:int!,
    argument:int!,
    requireConstraint:spacing?
)
```

<dl>
    <dt>argument:int</dt>
    <dd>
        povinné číslo požadované stránky, kladné celé číslo od 1
    </dd>
    <dt>argument:int</dt>
    <dd>
        povinná velikost požadované stránky, nula nebo kladné celé číslo
    </dd>
    <dt>requireConstraint:spacing?</dt>
    <dd>
        nepovinné omezení, které určuje pravidla pro ponechání mezer na určitých stránkách výsledku dotazu
        (podrobnosti v kapitole o [mezerách na stránkách](#mezery-na-stránkách))
    </dd>
</dl>

</LS>

Stránkování pomocí `page`
<LS to="e,j,r">(<SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/Page.java</SourceClass>)</LS><LS to="c">(<SourceClass>EvitaDB.Client/Queries/Requires/Page.cs</SourceClass>)</LS>
<LS to="g">v GraphQL</LS>
určuje, kterou část výsledku dotaz vrátí a kolik entit obsahuje<LS to="g">. Nastavuje se v poli `recordPage` pomocí argumentů `number` a `size`</LS>.
Pokud nezadáte
<LS to="e,j,r,c">požadavek na stránku</LS>
<LS to="g">argumenty stránky</LS>
<LS to="e,j,r,c">v dotazu</LS>
<LS to="g">v tomto poli</LS>,
dotaz vrátí výchozí stránku `1` o velikosti `20`. Pokud požadované číslo přesahuje počet dostupných stránek, dotaz
vrátí první stránku. Prázdnou odpověď vrátí pouze tehdy, když dotazu nevyhovuje žádný záznam nebo má stránka velikost
nula. Díky automatickému návratu na první stránku nemusíte data načítat druhým požadavkem.

Odpověď obsahuje informace o skutečně vrácené stránce a statistiky dat v objektu zvaném datový blok.
<LS to="e,j,r,c">Pro omezení `page` jde o objekt typu
<LS to="e,j,r"><SourceClass>evita_common/src/main/java/io/evitadb/dataType/PaginatedList.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/DataTypes/PaginatedList.cs</SourceClass></LS>.</LS> Objekt datového bloku obsahuje následující informace:

<dl>
    <dt>pageNumber</dt>
    <dd>
        číslo stránky vrácené v odpovědi na dotaz
    </dd>
    <dt>pageSize</dt>
    <dd>
        velikost stránky vrácené v odpovědi na dotaz
    </dd>
    <dt>lastPageNumber</dt>
    <dd>
        číslo poslední dostupné stránky. Požadavek na `lastPageNumber + 1` vrací první stránku
    </dd>
    <dt>firstPageItemNumber</dt>
    <dd>
        offset prvního záznamu aktuální stránky při zadané velikosti stránky
    </dd>
    <dt>lastPageItemNumber</dt>
    <dd>
        offset posledního záznamu aktuální stránky při zadané velikosti stránky
    </dd>
    <dt>first</dt>
    <dd>
        `TRUE`, pokud je aktuální stránka první dostupnou stránkou
    </dd>
    <dt>last</dt>
    <dd>
        `TRUE`, pokud je aktuální stránka poslední dostupnou stránkou
    </dd>
    <dt>hasNext</dt>
    <dd>
        `TRUE`, pokud jsou k dispozici data pro další stránku (tj. `pageNumber + 1 <= lastPageNumber`)
    </dd>
    <dt>hasPrevious</dt>
    <dd>
        `TRUE`, pokud je k dispozici předchozí stránka (tj. `pageNumber - 1 > 0`)
    </dd>
    <dt>empty</dt>
    <dd>
        `TRUE`, pokud dotaz nevrátil žádná data (tj. `totalRecordCount == 0`)
    </dd>
    <dt>singlePage</dt>
    <dd>
        `TRUE`, pokud dotaz vrátil přesně jednu stránku dat (tj. `pageNumber == 1 && lastPageNumber == 1 && totalRecordCount > 0`)
    </dd>
    <dt>totalRecordCount</dt>
    <dd>
        celkový počet entit dostupných pro dotaz
    </dd>
    <dt>data</dt>
    <dd>
        seznam entit vrácených v odpovědi na dotaz
    </dd>
</dl>

<LS to="e,j,r,c">Požadavek `page`</LS><LS to="g">Pole `recordPage`</LS>
nabízí nejpřirozenější a nejběžnější způsob stránkování výsledků dotazu.
Druhou stránku výsledků získáte následujícím dotazem:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad získání druhé stránky výsledků](/documentation/user/en/query/requirements/examples/paging/page.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Druhá stránka výsledků
</NoteTitle>

Odpověď obsahuje 6. až 10. záznam z výsledků dotazu. Dotaz nepožaduje obsah entit, proto odpověď obsahuje pouze
jejich primární klíče. Protože dotaz neurčuje řazení, klíče jsou seřazené vzestupně.

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Datový blok se stránkou výsledků](/documentation/user/en/query/requirements/examples/paging/page.evitaql.json.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.recordPage">[Datový blok se stránkou výsledků](/documentation/user/en/query/requirements/examples/paging/page.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Datový blok se stránkou výsledků](/documentation/user/en/query/requirements/examples/paging/page.rest.json.md)</MDInclude>

</LS>

</Note>

<LS to="g">

### Výřez (`recordStrip`)

</LS>

<LS to="e,j,r,c">

## Výřez

```evitaql-syntax
strip(
    argument:int!,
    argument:int!
)
```

<dl>
    <dt>argument:int</dt>
    <dd>
        povinný offset prvního záznamu výřezu, celé číslo od 0
    </dd>
    <dt>argument:int</dt>
    <dd>
        povinný limit počtu vrácených záznamů, nula nebo kladné celé číslo
    </dd>
</dl>

</LS>

<Note type="info">

<NoteTitle toggles="true">

##### Mohu použít `page` a `strip` ve stejném dotazu?
</NoteTitle>

Každý požadavek určuje jinou podobu datového bloku. Databáze proto dotaz s oběma požadavky odmítne.

</Note>

Stránkování pomocí `strip`
<LS to="e,j,r">(<SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/Strip.java</SourceClass>)</LS><LS to="c">(<SourceClass>EvitaDB.Client/Queries/Requires/Strip.cs</SourceClass>)</LS>
<LS to="g">v GraphQL</LS>
určuje, kterou část výsledku dotaz vrátí a kolik entit obsahuje<LS to="g">. Nastavuje se v poli `recordStrip` pomocí argumentů `limit` a `offset`</LS>.
Pokud požadovaný výřez začíná za posledním dostupným záznamem, dotaz vrátí výřez od začátku seznamu a zachová
zadaný limit. Prázdnou odpověď vrátí pouze tehdy, když dotazu nevyhovuje žádný záznam nebo je limit nulový.
Díky automatickému návratu na začátek seznamu nemusíte data načítat druhým požadavkem.

Odpověď obsahuje informace o skutečně vráceném výřezu a statistiky dat v objektu zvaném datový blok.
<LS to="e,j,r,c">Pro omezení `strip` jde o objekt typu
<LS to="e,j,r"><SourceClass>evita_common/src/main/java/io/evitadb/dataType/StripList.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/DataTypes/StripList.cs</SourceClass></LS>.</LS> Objekt datového bloku obsahuje následující informace:

<dl>
    <dt>offset</dt>
    <dd>
        offset prvního záznamu vráceného v odpovědi na dotaz
    </dd>
    <dt>limit</dt>
    <dd>
        limit záznamů vrácených v odpovědi na dotaz
    </dd>
    <dt>first</dt>
    <dd>
        `TRUE`, pokud výřez začíná prvním záznamem výsledku dotazu
    </dd>
    <dt>last</dt>
    <dd>
        `TRUE`, pokud výřez končí posledním záznamem výsledku dotazu
    </dd>
    <dt>hasNext</dt>
    <dd>
        `TRUE`, pokud jsou k dispozici data pro další výřez (tj. `last == false`)
    </dd>
    <dt>hasPrevious</dt>
    <dd>
        `TRUE`, pokud jsou k dispozici data pro předchozí výřez (tj. `first == false`)
    </dd>
    <dt>empty</dt>
    <dd>
        `TRUE`, pokud dotaz nevrátil žádná data (tj. `totalRecordCount == 0`)
    </dd>
    <dt>totalRecordCount</dt>
    <dd>
        celkový počet entit dostupných pro dotaz
    </dd>
    <dt>data</dt>
    <dd>
        seznam entit vrácených v odpovědi na dotaz
    </dd>
</dl>

Požadavek `strip` se hodí, když na některých pozicích ve výpisu potřebujete zobrazit jiný obsah než entity,
například reklamu. Pokud na každých 20 pozic připadá jeden reklamní blok, zbývá na každé stránce místo
pro 19 entit. Pro pátou stránku tedy požádejte o výřez s offsetem `76`
(4 stránky × 20 pozic na stránku − 4 pozice pro reklamu na předchozích stránkách) a limitem 19.
Takový výřez získáte následujícím dotazem:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad výřezu s místem pro reklamu](/documentation/user/en/query/requirements/examples/paging/strip.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek dotazu na výřez
</NoteTitle>

Odpověď obsahuje 77. až 95. záznam z výsledků dotazu. Dotaz nepožaduje obsah entit, proto odpověď obsahuje pouze
jejich primární klíče. Protože dotaz neurčuje řazení, klíče jsou seřazené vzestupně.

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Datový blok s výřezem výsledků](/documentation/user/en/query/requirements/examples/paging/strip.evitaql.json.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.recordStrip">[Datový blok s výřezem výsledků](/documentation/user/en/query/requirements/examples/paging/strip.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Datový blok s výřezem výsledků](/documentation/user/en/query/requirements/examples/paging/strip.rest.json.md)</MDInclude>

</LS>

</Note>

## Mezery na stránkách

```evitaql-syntax
spacing(
    requireConstraint:gap+   
)
```

<dl>
    <dt>requireConstraint:gap+</dt>
    <dd>
        jedno nebo více omezení, která určují pravidla pro ponechání mezer na určitých stránkách výsledku dotazu
    </dd>
</dl>

Požadavek `spacing` je kontejner pro jedno nebo více omezení `gap`, která určují pravidla pro ponechání mezer na
konkrétních stránkách výsledku dotazu. Mění výchozí chování omezení [`page`](#stránka) tím, že snižuje
počet záznamů vrácených na určitých stránkách. Ovlivňuje také počet stránek (vlastnost `lastPageNumber`
<LS to="e,j,r"><SourceClass>evita_common/src/main/java/io/evitadb/dataType/PaginatedList.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/DataTypes/PaginatedList.cs</SourceClass></LS>). Velikosti mezer ze všech pravidel
[`gap`](#mezera), která pro stránku platí, se sčítají.

<Note type="info">

<NoteTitle toggles="true">

##### Výkonnostní hlediska

</NoteTitle>

Přidáním konstantního výrazu do pravidla můžete zúžit rozsah stránek, pro které ho interpret vyhodnocuje.
Pravidlo `$pageNumber % 2 == 0 && $pageNumber <= 10` například vyhodnotí jen pro prvních deset stránek výsledku.
U zbývajících stránek už ví, že pravidlo nemohou splnit.
</Note>

Pomocí tohoto omezení můžete na vybraných stránkách uvolnit místo pro reklamy, bannery, články z blogu nebo jiný
externí obsah, který chcete zobrazit mezi záznamy. Následující dotaz například uvolní místo pro reklamu na každé
sudé stránce až po desátou a pro článek z blogu na první a čtvrté stránce:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad stránky s mezerami](/documentation/user/en/query/requirements/examples/paging/spacing_page1.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledné stránky s mezerami
</NoteTitle>

Na první stránce jsou čtyři záznamy a jedno místo na článek z blogu. Na druhé jsou čtyři záznamy a jedno místo
na reklamu, protože má sudé číslo. Čtvrtá stránka má jen tři záznamy, protože je na ní místo na článek i na reklamu.
Číslo poslední stránky se přepočítá, protože na prvních stránkách se celkem sedm míst vyhradilo pro jiný obsah.

**První stránka:**

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Datový blok se stránkou výsledků](/documentation/user/en/query/requirements/examples/paging/spacing_page1.evitaql.json.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.recordPage">[Datový blok se stránkou výsledků](/documentation/user/en/query/requirements/examples/paging/spacing_page1.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Datový blok se stránkou výsledků](/documentation/user/en/query/requirements/examples/paging/spacing_page1.rest.json.md)</MDInclude>

</LS>

**Druhá stránka:**

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad stránky s mezerami](/documentation/user/en/query/requirements/examples/paging/spacing_page2.evitaql)

</SourceCodeTabs>

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Datový blok se stránkou výsledků](/documentation/user/en/query/requirements/examples/paging/spacing_page2.evitaql.json.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.recordPage">[Datový blok se stránkou výsledků](/documentation/user/en/query/requirements/examples/paging/spacing_page2.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Datový blok se stránkou výsledků](/documentation/user/en/query/requirements/examples/paging/spacing_page2.rest.json.md)</MDInclude>

</LS>

**Čtvrtá stránka:**

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad stránky s mezerami](/documentation/user/en/query/requirements/examples/paging/spacing_page4.evitaql)

</SourceCodeTabs>

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Datový blok se stránkou výsledků](/documentation/user/en/query/requirements/examples/paging/spacing_page4.evitaql.json.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.recordPage">[Datový blok se stránkou výsledků](/documentation/user/en/query/requirements/examples/paging/spacing_page4.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Datový blok se stránkou výsledků](/documentation/user/en/query/requirements/examples/paging/spacing_page4.rest.json.md)</MDInclude>

</LS>

</Note>

## Mezera

```evitaql-syntax
gap(
    argument:int!,
    argument:expression!
)
```

<dl>
    <dt>argument:int</dt>
    <dd>
        povinné číslo určující velikost mezery na stránce, tedy o kolik méně záznamů se na stránku vejde
    </dd>
    <dt>argument:expression</dt>
    <dd>
        povinný [výraz](../../use/expression-language.md), jehož logická hodnota určuje, zda se na dané stránce ponechá mezera
    </dd>
</dl>

Požadavek `gap` určuje jedno pravidlo pro mezeru zadané velikosti. U každé stránky výraz rozhodne, zda se na ni
pravidlo použije. Podrobnosti najdete v kapitole o [mezerách na stránkách](#mezery-na-stránkách).

**Výraz může používat následující proměnné:**

<dl>
    <dt>proměnná `pageNumber` typu `int`</dt>
    <dd>
        číslo stránky, pro kterou se výraz vyhodnocuje
    </dd>
</dl>