---
title: Logické filtrování
perex: Logické výrazy jsou základem každého dotazovacího jazyka a evitaDB není výjimkou. Umožňují vám kombinovat více filtračních výrazů do jednoho jednoznačného výrazu.
date: '26.5.2023'
author: Ing. Jan Novotný
proofreading: done
preferredLang: evitaql
translated: 'true'
commit: ecc9ddd4a929f8020bca123be8bf4b2ed9b635b7
---
<Note type="warning">

<NoteTitle toggles="false">

##### Co když logická vazba není nastavena explicitně?
</NoteTitle>

Aby byl dotazovací jazyk stručnější, můžete v kontejnerových omezeních logickou vazbu vynechat. Pokud ji nezadáte,
platí logická konjunkce „a zároveň“ ([`and`](#and)).
Například můžete zadat následující dotaz:

<SourceCodeTabs requires="/evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad implicitní vazby](/documentation/user/en/query/filtering/examples/logical/implicit-binding.evitaql)
</SourceCodeTabs>

Mezi omezeními `entityPrimaryKeyInSet` a `attributeEquals` není výslovně uvedená logická vazba. Použije se tedy
konjunkce a dotaz vrátí jediný produkt s *kódem* *lenovo-thinkpad-t495-2*.

</Note>

## And

```evitaql-syntax
and(
    filterConstraint:any+
)
```

<dl>
    <dt>filterConstraint:any+</dt>
    <dd>
        jedno nebo více povinných filtračních omezení, která se spojí logickou konjunkcí
    </dd>
</dl>

Kontejner <LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/And.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Filter/And.cs</SourceClass></LS> představuje
[logickou konjunkci](https://cs.wikipedia.org/wiki/Logick%C3%A1_konjunkce). Její pravdivostní hodnoty uvádí tabulka:

|   A   |   B   | A ∧ B |
|:-----:|:-----:|:-----:|
|  Pravda |  Pravda |  Pravda |
|  Pravda | Nepravda | Nepravda |
| Nepravda |  Pravda | Nepravda |
| Nepravda | Nepravda | Nepravda |

Následující dotaz:

<SourceCodeTabs requires="/evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad logické konjunkce](/documentation/user/en/query/filtering/examples/logical/and.evitaql)
</SourceCodeTabs>

... vrátí jediný produkt. Jeho primární klíč *106742* je jediný společný klíč všech tří omezení
`entityPrimaryKeyInSet`.

<Note type="info">

<NoteTitle toggles="true">

##### Seznam všech produktů vyhovujících konjunkci
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Výsledek příkladu logické konjunkce](/documentation/user/en/query/filtering/examples/logical/and.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Výsledek příkladu logické konjunkce](/documentation/user/en/query/filtering/examples/logical/and.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Výsledek příkladu logické konjunkce](/documentation/user/en/query/filtering/examples/logical/and.rest.json.md)</MDInclude>

</LS>

</Note>

## Or

```evitaql-syntax
or(
    filterConstraint:any+
)
```

<dl>
    <dt>filterConstraint:any+</dt>
    <dd>
        jedno nebo více povinných filtračních omezení, která se spojí logickou disjunkcí
    </dd>
</dl>

Kontejner <LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/Or.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Filter/Or.cs</SourceClass></LS> představuje
[logickou disjunkci](https://en.wikipedia.org/wiki/Logical_disjunction). Její pravdivostní hodnoty uvádí tabulka:

|   A   |   B   | A ∨ B |
|:-----:|:-----:|:-----:|
|  True |  True | True  |
|  True | False | True  |
| False |  True | True  |
| False | False | False |

Následující dotaz:

<SourceCodeTabs requires="/evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Ukázka logické disjunkce](/documentation/user/en/query/filtering/examples/logical/or.evitaql)
</SourceCodeTabs>

... vrátí čtyři výsledky, které dohromady pokrývají všechny primární klíče uvedené v omezeních `entityPrimaryKeyInSet`.

<Note type="info">

<NoteTitle toggles="true">

##### Seznam všech produktů vyhovujících disjunkci
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Výsledek příkladu logické disjunkce](/documentation/user/en/query/filtering/examples/logical/or.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Výsledek příkladu logické disjunkce](/documentation/user/en/query/filtering/examples/logical/or.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Výsledek příkladu logické disjunkce](/documentation/user/en/query/filtering/examples/logical/or.rest.json.md)</MDInclude>

</LS>

</Note>

## Not

```evitaql-syntax
not(
    filterConstraint:any!
)
```

<dl>
    <dt>filterConstraint:any!</dt>
    <dd>
        povinné filtrační omezení. Entity, které mu vyhovují, se z množiny všech entit vyřadí
    </dd>
</dl>

Kontejner <LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/Not.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Filter/Not.cs</SourceClass></LS> představuje
[logickou negaci](https://cs.wikipedia.org/wiki/Negace). Její pravdivostní hodnoty uvádí tabulka:

|   A   |  ¬ A  |
|:-----:|:-----:|
|  True | False |
| False | True  |

Následující dotaz:

<SourceCodeTabs requires="/evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad logické negace](/documentation/user/en/query/filtering/examples/logical/not.evitaql)
</SourceCodeTabs>

... vrátí tisíce výsledků s výjimkou entit s primárními klíči uvedenými v omezení `entityPrimaryKeyInSet`.

<Note type="info">

<NoteTitle toggles="true">

##### Seznam všech produktů vyhovujících negaci
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Výsledek příkladu logické negace](/documentation/user/en/query/filtering/examples/logical/not.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Výsledek příkladu logické negace](/documentation/user/en/query/filtering/examples/logical/not.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Výsledek příkladu logické negace](/documentation/user/en/query/filtering/examples/logical/not.rest.json.md)</MDInclude>

</LS>

</Note>

Na několika entitách je výsledek lépe vidět, proto zúžíme výchozí množinu:

<SourceCodeTabs requires="/evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad logické negace na menší množině](/documentation/user/en/query/filtering/examples/logical/not-narrowed.evitaql)
</SourceCodeTabs>

... takže dotaz vrátí jen tři produkty, které omezení `not` nevyřadí.

<Note type="info">

<NoteTitle toggles="true">

##### Seznam všech produktů vyhovujících negaci na menší množině
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Výsledek příkladu logické negace (zúžený)](/documentation/user/en/query/filtering/examples/logical/not-narrowed.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Výsledek příkladu logické negace (zúžený)](/documentation/user/en/query/filtering/examples/logical/not-narrowed.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Výsledek příkladu logické negace (zúžený)](/documentation/user/en/query/filtering/examples/logical/not-narrowed.rest.json.md)</MDInclude>

</LS>

</Note>