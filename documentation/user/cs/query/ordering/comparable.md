---
title: Řazení porovnatelných hodnot
perex: Přirozené řazení hodnot porovnatelných datových typů je nejběžnějším typem řazení. Umožňuje řadit entity podle jejich atributů v jejich přirozeném pořadí (číselném, abecedním, časovém atd.).
date: '25.6.2023'
author: Ing. Jan Novotný
proofreading: needed
preferredLang: evitaql
translated: 'true'
commit: '4a78cccf72bdb43fe67aa9c6fb88e62e332b39ee'
---
## Přirozené řazení podle atributu

```evitaql-syntax
attributeNatural(
    argument:string!
    argument:enum(ASC|DESC)
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        povinný název řaditelného atributu
    </dd>
    <dt>argument:enum(ASC|DESC)</dt>
    <dd>
        směr řazení (vzestupně nebo sestupně), **výchozí hodnota** je `ASC`
    </dd>
</dl>

Toto omezení řadí entity ve výsledku podle přirozeného pořadí hodnot atributu (číselného, abecedního nebo
časového). Zadejte jeden [atribut](../../use/data-model.md#atributy-unikátní-filtrovatelné-řaditelné-lokalizované)
a směr řazení.

Následující dotaz řadí produkty podle počtu prodejů, od nejprodávanějších:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Seznam produktů seřazených podle číselného atributu](/documentation/user/en/query/ordering/examples/comparable/attribute-natural-non-localized.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Seznam produktů seřazených podle číselného atributu
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Seznam produktů seřazených podle číselného atributu](/documentation/user/en/query/ordering/examples/comparable/attribute-natural-non-localized.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Seznam produktů seřazených podle číselného atributu](/documentation/user/en/query/ordering/examples/comparable/attribute-natural-non-localized.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Seznam produktů seřazených podle číselného atributu](/documentation/user/en/query/ordering/examples/comparable/attribute-natural-non-localized.rest.json.md)</MDInclude>

</LS>

</Note>

Pokud chcete řadit produkty podle názvu, tedy podle lokalizovaného atributu, použijte v části `filterBy` dotazu
omezení `entityLocaleEquals`:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Seznam produktů seřazených podle lokalizovaného atributu](/documentation/user/en/query/ordering/examples/comparable/attribute-natural-localized.evitaql)
</SourceCodeTabs>

Databáze řadí lokalizované textové hodnoty pomocí <LS to="e,j,r,g">[kolátoru](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/text/Collator.html)</LS><LS to="c">kolátoru na straně databáze</LS>
podle pravidel řazení pro příslušný jazyk.

<Note type="info">

<NoteTitle toggles="true">

##### Seznam produktů seřazených podle lokalizovaného atributu
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Seznam produktů seřazených podle lokalizovaného atributu](/documentation/user/en/query/ordering/examples/comparable/attribute-natural-localized.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Seznam produktů seřazených podle lokalizovaného atributu](/documentation/user/en/query/ordering/examples/comparable/attribute-natural-localized.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Seznam produktů seřazených podle lokalizovaného atributu](/documentation/user/en/query/ordering/examples/comparable/attribute-natural-localized.rest.json.md)</MDInclude>

</LS>

</Note>

Řazení v evitaDB může fungovat jinak, než jste zvyklí. Pokud v klauzuli `orderBy` uvedete dva atributy,
evitaDB nejprve seřadí entity, které mají hodnotu prvního atributu, podle této hodnoty. Podle druhého atributu
pak seřadí jen entity, u kterých první atribut chybí. Pokud mají dvě entity stejnou hodnotu prvního atributu,
jejich pořadí určí primární klíč. Řadí se ve stejném směru jako první atribut,
tedy vzestupně nebo sestupně.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Seznam produktů seřazených podle více atributů](/documentation/user/en/query/ordering/examples/comparable/attribute-natural-multiple.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Seznam produktů seřazených podle více atributů
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Seznam produktů seřazených podle více atributů](/documentation/user/en/query/ordering/examples/comparable/attribute-natural-multiple.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Seznam produktů seřazených podle více atributů](/documentation/user/en/query/ordering/examples/comparable/attribute-natural-multiple.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Seznam produktů seřazených podle více atributů](/documentation/user/en/query/ordering/examples/comparable/attribute-natural-multiple.rest.json.md)</MDInclude>

</LS>

</Note>

Tento postup umožňuje použít rychlé indexy s předem seřazenými hodnotami. Pořadí podle druhého atributu by jinak
bylo známé až při vyhodnocení dotazu. Pokud chcete při shodě řadit podle dalšího atributu, definujte předem
[složený atribut pro řazení](../../use/schema.md#složené-atributy-pro-řazení). Zahrnuje několik atributů, pro jejichž
kombinaci evitaDB vytvoří samostatný index. Ten respektuje předem dané pořadí a pravidla pro hodnoty NULL.
V dotazu pak uveďte název složeného atributu místo názvu běžného atributu.

## Přirozené řazení podle primárního klíče

```evitaql-syntax
primaryKeyNatural(
    argument:enum(ASC|DESC)
)
```

<dl>
    <dt>argument:enum(ASC|DESC)</dt>
    <dd>
        směr řazení (vzestupně nebo sestupně), **výchozí hodnota** je `ASC`
    </dd>
</dl>

Pokud v dotazu neuvedete žádné omezení řazení, evitaDB seřadí entity vzestupně podle primárního klíče.
Pokud je chcete řadit sestupně, použijte omezení `primaryKeyNatural` s argumentem `DESC`.
Omezení přijímá i argument `ASC`. Ten můžete vynechat, protože vzestupné řazení
je výchozí.

Následující dotaz seřadí produkty sestupně podle primárního klíče:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Seznam produktů seřazených podle primárního klíče sestupně](/documentation/user/en/query/ordering/examples/comparable/primary-key-natural.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Seznam produktů seřazených podle primárního klíče sestupně
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Seznam produktů seřazených podle primárního klíče sestupně](/documentation/user/en/query/ordering/examples/comparable/primary-key-natural.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Seznam produktů seřazených podle primárního klíče sestupně](/documentation/user/en/query/ordering/examples/comparable/primary-key-natural.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Seznam produktů seřazených podle primárního klíče sestupně](/documentation/user/en/query/ordering/examples/comparable/primary-key-natural.rest.json.md)</MDInclude>

</LS>

</Note>