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
Omezení pro konstantní řazení se hodí, když externí systém dodá seřazené hodnoty unikátních atributů
nebo přímo primární klíče entit a evitaDB má toto pořadí zachovat. Může například jít o pořadí podle relevance
výsledků fulltextového vyhledávání.

## Přesné pořadí primárních klíčů entit použité ve filtru

```evitaql-syntax
entityPrimaryKeyInFilter()
```

Toto omezení seřadí entity podle pořadí primárních klíčů uvedených ve filtru.
Ve filtrační části dotazu musí být právě jedno omezení
[`entityPrimaryKeyInSet`](../filtering/constant.md#primární-klíč-entity-v-množině).
Pořadí výsledku určuje pole primárních klíčů zadané v tomto omezení.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Entity seřazené podle pořadí filtrovaných primárních klíčů](/documentation/user/en/query/ordering/examples/constant/entity-primary-key-in-filter.evitaql)
</SourceCodeTabs>

Ukázkový dotaz vrací přesně čtyři produkty v pořadí, v jakém jsou jejich primární klíče
uvedené ve filtru.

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

Toto omezení seřadí entity podle primárních klíčů přesně v tom pořadí,
v jakém je uvedete ve druhém až posledním argumentu.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Entity seřazené podle zadaného pořadí primárních klíčů](/documentation/user/en/query/ordering/examples/constant/entity-primary-key-exact.evitaql)
</SourceCodeTabs>

Ukázkový dotaz vrací všechny produkty, jejichž kód začíná řetězcem *lenovo*. První tři produkty
seřadí v pořadí uvedeném v omezení `entityPrimaryKeyExact`. Dotaz vrací i produkty,
jejichž klíče v omezení uvedené nejsou. Ty se ve výchozím nastavení řadí vzestupně
podle primárního klíče. Pokud v řetězci následuje další omezení řazení, určí pořadí
zbývajících produktů ono.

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

Toto omezení seřadí entity přesně podle pořadí hodnot zadaného atributu ve filtru.
Ve filtrační části dotazu musí být právě jedno omezení [`attribute-in-set`](../filtering/comparable.md#hodnota-atributu-v-množině)
pro atribut se stejným názvem, jaký uvedete v prvním argumentu omezení řazení.
Pořadí výsledku určuje pole hodnot atributu zadané ve filtru.

<Note type="info">

<NoteTitle toggles="true">

##### Omezení nepodporuje atributy pro řetězové řazení

</NoteTitle>

Atributy pro řetězové řazení ([`Predecessor`](../../use/data-types.md#predecessor) a `ReferencedEntityPredecessor`)
nelze označit jako filtrovatelné, takže evitaDB požadované omezení
[`attributeInSet`](../filtering/comparable.md#hodnota-atributu-v-množině) odmítne. Pro řazení podle řetězce použijte
[`attributeNatural`](comparable.md#přirozené-řazení-podle-atributu).

</Note>

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Entity seřazené podle pořadí atributu `code` filtrovaných entit](/documentation/user/en/query/ordering/examples/constant/attribute-set-in-filter.evitaql)
</SourceCodeTabs>

Ukázkový dotaz vrací přesně tři produkty v pořadí, v jakém jsou hodnoty atributu `code`
uvedené ve filtračním omezení.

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
        povinná množina hodnot, které určují pořadí výsledku dotazu a jejichž datový typ odpovídá
        [datovému typu atributu](../../use/schema.md#atributy)
    </dd>
</dl>

Toto omezení seřadí entity podle hodnot atributu přesně v tom pořadí,
v jakém je uvedete ve druhém až posledním argumentu.

<Note type="info">

<NoteTitle toggles="true">

##### Omezení nepodporuje atributy pro řetězové řazení

</NoteTitle>

Atributy typu [`Predecessor`](../../use/data-types.md#predecessor) nebo `ReferencedEntityPredecessor` evitaDB
při překladu dotazu odmítne jak na úrovni entity, tak při řazení uvnitř
[`referenceProperty`](reference.md#reference-property). Pořadí v řetězci určují odkazy na předchůdce, takže ho
nelze zadat výčtem hodnot v požadovaném pořadí.

Pro řazení podle řetězce `Predecessor` použijte [`attributeNatural`](comparable.md#přirozené-řazení-podle-atributu). Chcete-li seřadit vlastníky podle atributu reference typu `Predecessor`, vložte `attributeNatural` do `referenceProperty` s
[`traverseByEntityProperty`](reference.md#traverse-by-entity-property) nebo bez omezení průchodu.
Pro atribut `ReferencedEntityPredecessor` použijte `orderBy(attributeNatural(...))` v
[`referenceContent`](../requirements/fetching.md#obsah-referencí) pro řazení referencí každého vlastníka.

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Přesné řazení uvnitř `traverseByEntityProperty`

</NoteTitle>

Při řazení pomocí [`referenceProperty`](reference.md#reference-property) s
[`traverseByEntityProperty`](reference.md#traverse-by-entity-property) řadí `attributeSetExact` každý blok
průchodu zvlášť (viz [jak jsou entity umístěny](reference.md#zařazování-entit-do-bloků)). V každém
bloku mají přednost entity s uvedenými hodnotami, a to v zadaném pořadí. Při shodě rozhodne nižší primární klíč.
Entita s neuvedenou nebo chybějící hodnotou přechází k dalšímu omezení řazení uvnitř `referenceProperty`. Pokud ji
žádné nezařadí, čeká na další blok. Entity nezařazené v žádném bloku přejdou k dalšímu omezení řazení dotazu.

Hodnota se bere z první reference na entitu bloku, která má hodnotu. Pokud je takových referencí více, jejich
pořadí určují hodnoty [reprezentativních atributů](../../use/schema.md#kardinalita-referencí). Pozdější reference
s hodnotou uvedenou v omezení nenahradí dřívější referenci s hodnotou, která v omezení uvedená není.

S [`pickFirstByEntityProperty`](reference.md#pick-first-by-entity-property) funguje `attributeSetExact` pouze,
pokud dotaz zúží řazenou referenci na jedinou referencovanou entitu, například filtrováním pomocí
[`referenceHaving`](../filtering/references.md#reference-having). To samé platí pro
[`attributeSetInFilter`](#přesné-pořadí-hodnot-atributů-entit-použité-ve-filtru) uvnitř jakéhokoliv řazení referencí.

</Note>

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Entity seřazené podle zadaného pořadí hodnot atributu `code`](/documentation/user/en/query/ordering/examples/constant/attribute-set-exact.evitaql)
</SourceCodeTabs>

Ukázkový dotaz vrací všechny produkty, jejichž kód začíná řetězcem *lenovo*. První tři produkty
seřadí v pořadí uvedeném v omezení `attributeSetExact`. Dotaz vrací i produkty,
jejichž hodnoty v omezení uvedené nejsou. Ty se ve výchozím nastavení řadí vzestupně
podle primárního klíče. Pokud v řetězci následuje další omezení řazení, určí pořadí
zbývajících produktů ono.

<Note type="info">

<NoteTitle toggles="true">

##### Seznam produktů seřazených podle zadaného pořadí hodnot atributu `code`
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