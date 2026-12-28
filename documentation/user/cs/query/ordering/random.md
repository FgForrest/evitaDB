---
title: Náhodné pořadí
date: '25.6.2023'
perex: Náhodné pořadí je užitečné v situacích, kdy chcete uživateli pokaždé zobrazit jedinečný seznam entit, když k němu přistupuje.
author: Ing. Jan Novotný
proofreading: needed
preferredLang: evitaql
translated: 'true'
commit: ecc9ddd4a929f8020bca123be8bf4b2ed9b635b7
---
## Náhodné řazení

```evitaql-syntax
random()
```

Toto omezení seřadí entity ve výsledku náhodně a nepřijímá žádné argumenty.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Náhodně seřazené entity](/documentation/user/en/query/ordering/examples/random/random.evitaql)

</SourceCodeTabs>

Ukázkový dotaz vždy vrací jinou stránku produktů.

<Note type="info">

<NoteTitle toggles="true">

##### Seznam náhodně seřazených produktů
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Seznam náhodně seřazených produktů](/documentation/user/en/query/ordering/examples/random/randomized.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Seznam náhodně seřazených produktů](/documentation/user/en/query/ordering/examples/random/randomized.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Seznam náhodně seřazených produktů](/documentation/user/en/query/ordering/examples/random/randomized.rest.json.md)</MDInclude>

</LS>

</Note>

## Náhodné řazení se seedem

```evitaql-syntax
randomWithSeed(
    argument:long!
)
```

<dl>
    <dt>argument:long!</dt>
    <dd>
        seed pro generátor náhodných čísel. Se stejným seedem dostanete entity ve výsledku vždy ve stejném
        pořadí.
    </dd>
</dl>

Toto omezení seřadí entity ve výsledku pseudonáhodně podle zadaného seedu. Seed je číslo, které určuje pořadí entit.
Se stejným seedem dostanete entity vždy ve stejném pořadí.

Tato varianta se hodí, když potřebujete náhodné pořadí, které můžete zopakovat, například při testování nebo když
chcete konkrétnímu uživateli zobrazovat výsledky ve stejném pořadí.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Pseudonáhodně seřazené entity](/documentation/user/en/query/ordering/examples/random/pseudo-random.evitaql)

</SourceCodeTabs>

Ukázkový dotaz pokaždé vrátí stejnou stránku produktů v pořadí, které působí náhodně.

<Note type="info">

<NoteTitle toggles="true">

##### Seznam pseudonáhodně seřazených produktů podle seedu
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Seznam pseudonáhodně seřazených produktů podle seedu](/documentation/user/en/query/ordering/examples/random/pseudo-random.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Seznam pseudonáhodně seřazených produktů podle seedu](/documentation/user/en/query/ordering/examples/random/pseudo-random.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Seznam pseudonáhodně seřazených produktů podle seedu](/documentation/user/en/query/ordering/examples/random/pseudo-random.rest.json.md)</MDInclude>

</LS>

</Note>