---
title: Konstantní pořadí
perex: Existují situace, kdy je pořadí entit určeno mimo evitaDB. Omezení konstantního pořadí umožňují ovládat pořadí vybraných entit pomocí logiky volajícího.
date: '17.1.2023'
author: Ing. Jan Novotný
proofreading: needed
preferredLang: evitaql
translated: 'true'
commit: d4f0e7539e69f89c4fb85ed2e524f589ec144ddd
---
Konstantní omezení pořadí jsou obzvláště užitečná, když máte setříděnou množinu unikátních atributů nebo přímo
primární klíče entit poskytnuté externím systémem, které je potřeba zachovat ve výstupu evitaDB (například,
reprezentují relevanci těchto entit z fulltextového enginu).

## Přesné pořadí primárních klíčů entit použité ve filtru

```evitaql-syntax
entityPrimaryKeyInFilter()
```

Toto omezení umožňuje řadit výstupní entity podle hodnot primárních klíčů v přesném pořadí, ve kterém byly filtrovány.
Omezení vyžaduje přítomnost právě jednoho omezení [`entityPrimaryKeyInSet`](../filtering/constant.md#entity-primary-key-in-set)
ve filtrační části dotazu. Používá zadané pole primárních klíčů entit k seřazení výsledku
vráceného dotazem.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Entity seřazené podle pořadí filtrovaných primárních klíčů](/documentation/user/en/query/ordering/examples/constant/entity-primary-key-in-filter.evitaql)
</SourceCodeTabs>

Ukázkový dotaz vrací přesně 4 produkty, které zachovávají pořadí filtrovaných primárních klíčů v dotazu,
který byl proveden.

<Note type="info">

<NoteTitle toggles="true">

##### Seznam produktů seřazených podle pořadí primárních klíčů entit ve filtru
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Entity seřazené podle pořadí filtrovaných primárních klíčů](/documentation/user/en/query/ordering/examples/constant/entity-primary-key-in-filter.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Entity seřazené podle pořadí filtrovaných primárních klíčů](/documentation/user/en/query/ordering/examples/constant/entity-primary-key-in-filter.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Entity seřazené podle pořadí filtrovaných primárních klíčů](/documentation/user/en/query/ordering/examples/constant/entity-primary-key-in-filter.rest.json.md)</MDInclude>

</LS>

</Note>

## Přesné pořadí primárních klíčů entit

```evitaql-syntax
entityPrimaryKeyExact(
    argument:int+
)
```

<dl>
    <dt>argument:int+</dt>
    <dd>
        povinná množina primárních klíčů entit, které určují pořadí výsledku dotazu
    </dd>
</dl>

Toto omezení umožňuje řadit výstupní entity podle primárních klíčů entit v přesném pořadí zadaném v 2. až N-tém
argumentu tohoto omezení.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Entity seřazené podle zadaného pořadí primárních klíčů](/documentation/user/en/query/ordering/examples/constant/entity-primary-key-exact.evitaql)
</SourceCodeTabs>

Ukázkový dotaz vrací všechny produkty, jejichž kód začíná řetězcem *lenovo*, ale používá pořadí prvních tří
entit ve výstupu podle pořadí určeného omezením `entityPrimaryKeyExact`. Protože dotaz vrací více
výsledků, než pro které má omezení informace, zbytek výsledné množiny je seřazen *tradičně* podle
primárního klíče entity vzestupně. Pokud je v řetězci další omezení pořadí, použije se pro seřazení
zbytku výsledku dotazu.

<Note type="info">

<NoteTitle toggles="true">

##### Seznam produktů seřazených podle přesného pořadí primárních klíčů entit
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Entity seřazené podle zadaného pořadí primárních klíčů](/documentation/user/en/query/ordering/examples/constant/entity-primary-key-exact.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Entity seřazené podle zadaného pořadí primárních klíčů](/documentation/user/en/query/ordering/examples/constant/entity-primary-key-exact.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Entity seřazené podle zadaného pořadí primárních klíčů](/documentation/user/en/query/ordering/examples/constant/entity-primary-key-exact.rest.json.md)</MDInclude>

</LS>

</Note>

## Přesné pořadí hodnot atributů entit použité ve filtru

```evitaql-syntax
attributeSetInFilter(
    argument:string!
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        povinný název [atributu](../../use/schema.md#atributy), který určuje pořadí
        výsledku dotazu
    </dd>
</dl>

Toto omezení umožňuje řadit výstupní entity podle hodnot zadaného atributu v přesném pořadí, v jakém
byly filtrovány. Omezení vyžaduje přítomnost právě jednoho [`attribute-in-set`](../filtering/comparable.md#atribut-v-množině)
ve filtrační části dotazu, který odkazuje na atribut se stejným názvem, jaký je použit v prvním argumentu tohoto
omezení. Používá zadané pole hodnot atributu k seřazení výsledku vráceného dotazem.

<Note type="info">

<NoteTitle toggles="true">

##### Řetězcové atributy nelze tímto způsobem řadit

</NoteTitle>

Řetězcové atributy ([`Predecessor`](../../use/data-types.md#predecessor) a `ReferencedEntityPredecessor`) nemohou
poskytnout tyto hodnoty pro filtr: nemohou být označeny jako filtrovatelné, takže požadovaný
[`attributeInSet`](../filtering/comparable.md#atribut-v-množině) filtr je odmítnut. Pro řazení podle řetězce použijte
[`attributeNatural`](comparable.md#atribut-natural).

</Note>

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Entity seřazené podle pořadí atributu `code` filtrovaných entit](/documentation/user/en/query/ordering/examples/constant/attribute-set-in-filter.evitaql)
</SourceCodeTabs>

Ukázkový dotaz vrací přesně 3 produkty, přičemž zachovává pořadí atributu `code` entity použitého ve filtračním
omezení dotazu, který byl proveden.

<Note type="info">

<NoteTitle toggles="true">

##### Seznam produktů seřazených podle pořadí atributu `code` ve filtru
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Entity seřazené podle pořadí atributu `code` filtrovaných entit](/documentation/user/en/query/ordering/examples/constant/attribute-set-in-filter.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Entity seřazené podle pořadí atributu `code` filtrovaných entit](/documentation/user/en/query/ordering/examples/constant/attribute-set-in-filter.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Entity seřazené podle pořadí atributu `code` filtrovaných entit](/documentation/user/en/query/ordering/examples/constant/attribute-set-in-filter.rest.json.md)</MDInclude>

</LS>

</Note>

## Přesné pořadí hodnot atributů entit

```evitaql-syntax
attributeSetExact(
    argument:string!,
    argument:comparable+
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        povinný název [atributu](../../use/schema.md#atributy), který určuje pořadí
        výsledku dotazu
    </dd>
    <dt>argument:comparable+</dt>
    <dd>
        povinná množina hodnot atributu, jejichž datový typ odpovídá [datovému typu atributu](../../use/schema.md#atributy),
        které určují pořadí výsledku dotazu
    </dd>
</dl>

Toto omezení umožňuje řadit výstupní entity podle hodnot atributu v přesném pořadí zadaném v 2. až N-tém
argumentu tohoto omezení.

<Note type="info">

<NoteTitle toggles="true">

##### Řetězcové atributy nelze tímto způsobem řadit

</NoteTitle>

Řetězcové atributy typu [`Predecessor`](../../use/data-types.md#predecessor) nebo `ReferencedEntityPredecessor` jsou
odmítnuty při překladu dotazu, jak na úrovni entity, tak uvnitř
[`referenceProperty`](reference.md#reference-property) řazení. Řetězec řadí podle odkazů na předchůdce, takže jeho
hodnoty nelze vypsat v přesném pořadí hodnot.

Pro sledování řetězce `Predecessor` použijte [`attributeNatural`](comparable.md#atribut-natural). Pro řazení vlastníků podle referenčního atributu `Predecessor` vložte `attributeNatural` do `referenceProperty` s
[`traverseByEntityProperty`](reference.md#traverse-by-entity-property) nebo bez omezení průchodu.
Pro atribut `ReferencedEntityPredecessor` použijte `orderBy(attributeNatural(...))` v
[`referenceContent`](../requirements/fetching.md#referenční-obsah) pro řazení referencí každého vlastníka.

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Přesné řazení uvnitř `traverseByEntityProperty`

</NoteTitle>

Uvnitř [`referenceProperty`](reference.md#reference-property) řazení s
[`traverseByEntityProperty`](reference.md#traverse-by-entity-property) řadí `attributeSetExact` každý blok
průchodu zvlášť (viz [jak jsou entity umístěny](reference.md#jak-jsou-entity-umisťovány)). V každém
bloku jsou uvedené hodnoty první, v uvedeném pořadí, s rovnostmi podle vzestupného primárního klíče. Entita, jejíž hodnota
není uvedena, nebo která nemá hodnotu, přechází k dalšímu omezení řazení uvnitř `referenceProperty`; pokud ji žádné
neumístí, čeká na další blok. Entity, které žádný blok neumístí, pokračují k dalšímu omezení řazení dotazu.

Hodnota entity je převzata z její první reference na entitu bloku, která má hodnotu – v pořadí
[reprezentativních atributů](../../use/schema.md#kardinalita-referencí), pokud jich je více. Pozdější
reference s uvedenou hodnotou nenahrazuje dřívější s neuvedenou hodnotou.

Pod [`pickFirstByEntityProperty`](reference.md#pick-first-by-entity-property) funguje `attributeSetExact` pouze
pokud dotaz zúží řazenou referenci na jedinou referencovanou entitu, například filtrováním pomocí
[`referenceHaving`](../filtering/references.md#reference-having). To samé platí pro
[`attributeSetInFilter`](#přesné-pořadí-hodnot-atributů-entit-použité-ve-filtru) uvnitř jakéhokoliv řazení referencí.

</Note>

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Entity seřazené podle zadaného pořadí hodnot atributu `code`](/documentation/user/en/query/ordering/examples/constant/attribute-set-exact.evitaql)
</SourceCodeTabs>

Ukázkový dotaz vrací všechny produkty, jejichž kód začíná řetězcem *lenovo*, ale používá pořadí prvních tří
entit ve výstupu podle pořadí určeného omezením `attributeSetExact`. Protože dotaz vrací více
výsledků, než pro které má omezení informace, zbytek výsledné množiny je seřazen *tradičně* podle
primárního klíče entity vzestupně. Pokud je v řetězci další omezení pořadí, použije se pro seřazení
zbytku výsledku dotazu.

<Note type="info">

<NoteTitle toggles="true">

##### Seznam produktů seřazených podle přesného pořadí atributu entity `code`
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Entity seřazené podle zadaného pořadí hodnot atributu `code`](/documentation/user/en/query/ordering/examples/constant/attribute-set-exact.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Entity seřazené podle zadaného pořadí hodnot atributu `code`](/documentation/user/en/query/ordering/examples/constant/attribute-set-exact.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Entity seřazené podle zadaného pořadí hodnot atributu `code`](/documentation/user/en/query/ordering/examples/constant/attribute-set-exact.rest.json.md)</MDInclude>

</LS>

</Note>