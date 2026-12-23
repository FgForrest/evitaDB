---
title: Kontejnery pro pořadí chování
date: '29.11.2024'
perex: Speciální kontejnery pro omezení pořadí chování se používají k definování rozsahu omezení pořadí.
author: Ing. Jan Novotný
proofreading: done
preferredLang: evitaql
translated: 'true'
commit: e8e06af7e9b2183c73ba8a77c6bc034e39ac6129
---
## In Scope

```evitaql-syntax
inScope(
    argument:enum(LIVE|ARCHIVED)
    orderConstraint:any+
)
```

<dl>
    <dt>argument:enum(LIVE|ARCHIVED)</dt>
    <dd>
        povinný enum argument představující rozsah, na který se vztahují pořadové podmínky ve druhém a dalších
        argumentech
    </dd>
    <dt>orderConstraint:any+</dt>
    <dd>
        jedna nebo více povinných pořadových podmínek, kombinovaných logickým spojením, používaných k řazení entit pouze v
        konkrétním rozsahu
    </dd>
</dl>

Kontejner pro řazení `inScope` (<LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/order/OrderInScope.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Queries/Ordering/OrderInScope.cs</SourceClass></LS>) se používá
k omezení pořadových podmínek tak, aby se vztahovaly pouze na konkrétní rozsah.

Dotazovací engine evitaDB je přísný ohledně indexů a neumožňuje řadit nebo třídit podle dat (atributů, referencí
atd.), pro která nebyl předem připraven index (snaží se vyhnout situacím, kdy by úplné prohledání zhoršilo výkon dotazu).
Rozsahy nám naopak umožňují zbavit se zbytečných indexů, pokud víme, že je nebudeme potřebovat
(archivovaná data se neočekávají, že budou dotazována tak často jako živá data), a uvolnit tak prostředky pro důležitější
úkoly.

Pořadová podmínka [inScope](#in-scope) nám umožňuje dotazovat entity v obou rozsazích najednou,
což by nebylo možné, pokud bychom nemohli určit, kterou pořadovou podmínku použít pro který rozsah. Kontejner `inScope`
je navržen právě pro tuto situaci.

Uvnitř [`referenceContent`](../requirements/fetching.md#řazení-referencí) používá `inScope` rozsah entity,
která vlastní reference. Reference vlastníků mimo tento rozsah přecházejí na další řazení ve stejném `orderBy`.
Výchozí řazení, vzestupně podle primárního klíče reference, se použije nakonec. Při kombinaci `entityGroupProperty` a
`entityProperty` dejte `entityGroupProperty` na první místo. Pokud použijete `inScope`, vložte oba do stejného kontejneru.

<Note type="info">

Je zřejmé, že kontejner `inScope` není nutný, pokud dotazujeme entity pouze v jednom rozsahu. Pokud jej však
použijete v tomto případě, musí odpovídat rozsahu dotazu. Pokud použijete kontejner `inScope` s rozsahem `LIVE`,
ale dotaz je proveden v rozsahu `ARCHIVED`, engine vrátí chybu.

Kontejner `inScope` nelze vnořit do jiného kontejneru `inScope`, který řadí stejné entity. S
odlišným rozsahem by vnitřní podmínky platily pouze pro entity, které jsou najednou v obou rozsazích, což žádné nejsou,
a se stejným rozsahem by byl vnitřní kontejner zbytečný – proto je dotaz v obou případech odmítnut s chybou.
Umístěte kontejnery vedle sebe. To platí i pro tělo `referenceProperty`, jehož referenční atributy
patří k dotazovaným entitám. Kontejner, který řadí podle vlastností jiné entity – `entityProperty`,
`entityGroupProperty`, `pickFirstByEntityProperty` nebo `traverseByEntityProperty` – může obsahovat svůj vlastní `inScope`.

</Note>

Například v našem demo datasetu máme v archivu indexováno jen několik atributů – konkrétně `url` a `code` a
několik dalších. Žádný atribut nemá v archivu sort index. Pokud bychom tedy chtěli vybrat několik entit z obou
rozsahů a pokusili se je seřadit podle `name`, dostali bychom chybu. Pokud však použijeme kontejner `inScope`, můžeme
entity v živém rozsahu seřadit podle `name` a archivované entity nechat seřadit podle pořadí v zadání dotazu.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Rozlišení řazení v různých rozsazích](/documentation/user/en/query/ordering/examples/behavioral/archived-entities-ordering.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek seřazených entit při filtrování z více rozsahů
</NoteTitle>

Výsledek obsahuje dvě živé entity seřazené podle atributu `code`. Ostatní entity pocházejí z rozsahu `ARCHIVED`,
který neobsahuje sort index, a jsou seřazeny podle svých primárních klíčů.

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[##### Výsledek seřazených entit při filtrování z více rozsahů
](/documentation/user/en/query/ordering/examples/behavioral/archived-entities-ordering.evitaql.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="data.queryProduct.recordPage">[##### Výsledek seřazených entit při filtrování z více rozsahů
](/documentation/user/en/query/ordering/examples/behavioral/archived-entities-ordering.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[##### Výsledek seřazených entit při filtrování z více rozsahů
](/documentation/user/en/query/ordering/examples/behavioral/archived-entities-ordering.rest.json.md)</MDInclude>

</LS>

</Note>

<Note type="info">

Podobné kontejnery `inScope` jsou k dispozici pro [filtrační podmínky](../filtering/behavioral.md#in-scope)
a [požadavkové podmínky](../requirements/behavioral.md#v-rozsahu) se stejným účelem a významem.

</Note>