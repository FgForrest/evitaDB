---
title: Kontejnery pro behaviorální řazení
date: '29.11.2024'
perex: Speciální kontejnery pro behaviorální řazení určují rozsah platnosti podmínek řazení.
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
        povinný argument výčtového typu, který určuje rozsah, v němž platí omezení řazení zadaná ve druhém a dalších
        argumentech
    </dd>
    <dt>orderConstraint:any+</dt>
    <dd>
        jedno nebo více povinných omezení řazení spojených logickou spojkou, podle nichž se entity řadí pouze
        v daném rozsahu
    </dd>
</dl>

Kontejner pro řazení `inScope` (<LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/order/OrderInScope.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Queries/Ordering/OrderInScope.cs</SourceClass></LS>) omezuje platnost
zadaných omezení řazení na konkrétní rozsah.

evitaDB při řazení podle atributů, referencí a dalších dat vyžaduje předem vytvořený index, aby dotaz nezpomalovalo
procházení všech dat. Díky rozsahům můžeme vynechat indexy, které nebudeme potřebovat. U archivovaných dat například
počítáme s tím, že se na ně budeme dotazovat méně často než na živá data. Uvolníme tak prostředky pro důležitější úkoly.

Omezení řazení [inScope](#in-scope) umožňuje dotazovat se na entity v obou rozsazích najednou.
Do kontejneru `inScope` vložíte omezení řazení určená pro daný rozsah.

Uvnitř [`referenceContent`](../requirements/fetching.md#řazení-referencí) se `inScope` řídí rozsahem entity,
která reference vlastní. Pro reference vlastníků mimo tento rozsah se použije další omezení řazení ve stejném `orderBy`.
Nakonec se použije výchozí řazení vzestupně podle primárního klíče referencované entity. Při kombinaci
`entityGroupProperty` a `entityProperty` dejte `entityGroupProperty` na první místo. Pokud použijete `inScope`,
vložte oba do stejného kontejneru.

<Note type="info">

Pokud se dotazujete na entity jen v jednom rozsahu, kontejner `inScope` nepotřebujete. Jestliže ho přesto použijete,
musí odpovídat rozsahu dotazu. Pokud v kontejneru `inScope` zadáte rozsah `LIVE`
a dotaz spustíte v rozsahu `ARCHIVED`, evitaDB vrátí chybu.

Kontejner `inScope` nelze vnořit do jiného kontejneru `inScope`, který řadí stejné entity. Při různých rozsazích
by vnitřní omezení neplatila pro žádnou entitu, protože žádná nemůže být v obou rozsazích současně.
Při stejném rozsahu by byl vnitřní kontejner zbytečný. V obou případech evitaDB dotaz odmítne a vrátí chybu.
Umístěte kontejnery vedle sebe. To platí i pro tělo `referenceProperty`, jehož atributy referencí
patří k dotazovaným entitám. Kontejner, který řadí podle vlastností jiné entity – `entityProperty`,
`entityGroupProperty`, `pickFirstByEntityProperty` nebo `traverseByEntityProperty` – může obsahovat vlastní `inScope`.

</Note>

V ukázkových datech máme v archivu index jen pro několik atributů, například `url` a `code`.
Žádný atribut v archivu nemá index pro řazení. Kdybychom vybrali několik entit z obou rozsahů a pokusili
se je seřadit podle `name`, dotaz by skončil chybou. S kontejnerem `inScope` můžeme entity v živém rozsahu
seřadit podle `name` a pro archivované entity použít další řazení v pořadí uvedeném v dotazu.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Rozlišení řazení v různých rozsazích](/documentation/user/en/query/ordering/examples/behavioral/archived-entities-ordering.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Pořadí entit při filtrování ve více rozsazích
</NoteTitle>

Výsledek obsahuje dvě živé entity seřazené podle atributu `code`. Ostatní entity pocházejí z rozsahu `ARCHIVED`,
kde není index pro řazení, a řadí se podle primárních klíčů.

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[##### Pořadí entit při filtrování ve více rozsazích
](/documentation/user/en/query/ordering/examples/behavioral/archived-entities-ordering.evitaql.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="data.queryProduct.recordPage">[##### Pořadí entit při filtrování ve více rozsazích
](/documentation/user/en/query/ordering/examples/behavioral/archived-entities-ordering.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[##### Pořadí entit při filtrování ve více rozsazích
](/documentation/user/en/query/ordering/examples/behavioral/archived-entities-ordering.rest.json.md)</MDInclude>

</LS>

</Note>

<Note type="info">

Kontejnery `inScope` mají stejný účel a význam i u [omezení filtrování](../filtering/behavioral.md#v-rozsahu)
a [omezení požadavků](../requirements/behavioral.md#požadavky-v-určitém-rozsahu).

</Note>