---
title: Segmentace
perex: Segmentace umožňuje řadit různé části výsledků vyhledávání odlišným způsobem. Některé e-shopy ve výchozím zobrazení upřednostňují nové produkty, zatímco jiné mohou doporučit produkty podle preferencí uživatelů (nejlevnější, nejkvalitnější, zlatý střed apod.). Právě zde přichází ke slovu segmentace.
date: '15.10.2024'
author: Ing. Jan Novotný
proofreading: done
preferredLang: evitaql
translated: 'true'
commit: '079b18bec4b323a107e6dd354f2b33de90eacaa7'
---
Bez segmentace by klient musel spouštět více dotazů a jejich výsledky sám slučovat. Z každého dalšího dotazu by přitom musel vyloučit výsledky předchozího. Takový postup je neefektivní a snadno se při něm udělá chyba. Se segmentací stačí určit pravidla řazení a maximální velikost jednotlivých segmentů. Zbytek obstará server.

### Segmenty

```evitaql-syntax
segments(
    requireConstraint:segment+   
)
```

<dl>
    <dt>requireConstraint:segment+</dt>
    <dd>
        jedno nebo více omezení, která určují pravidla pro každý segment
    </dd>
</dl>

V kontejneru Segments můžete definovat více segmentů s omezenou velikostí a různými pravidly řazení.
Segmenty nelze vnořovat – řazení segmentu nesmí obsahovat další kontejner `segments`.
Entity zařazené do předchozích segmentů se v dalších segmentech už neobjeví. Každý segment až do svého limitu zahrnuje entity, pro které má k dispozici data potřebná k řazení (viz poznámka níže). Ve výsledku se segmenty objeví v pořadí, v jakém je zadáte.

<Note type="info">

<NoteTitle toggles="false">

##### Které entity lze v segmentu seřadit?

</NoteTitle>

Pokud řadíte například podle atributu, který některé entity nemají, segment je automaticky vynechá. Toto filtrování platí pro každý segment a nemusíte je v omezení [`segment`](#segment) zadávat.

Když segment řadí podle více omezení, stačí, aby entitu mohlo seřadit alespoň jedno z nich. Při řazení
`orderBy(attributeNatural("a"), attributeNatural("b"))` segment nejprve vybere entity, které mají `a`, a seřadí je podle
`a`. Pokud se tím segment nenaplní, přidá entity, které nemají `a`, ale mají `b`, a seřadí je podle
`b`. Entity, které nemají ani `a`, ani `b`, přenechá dalšímu segmentu, který postupuje stejně.
Entity, které nezařadí žádný segment, následují za posledním segmentem vzestupně podle primárních klíčů.

Přesné řazení, například `entityPrimaryKeyExact` nebo `attributeSetExact`, ponechá v segmentu jen uvedené entity. Ostatní přenechá dalšímu segmentu, i když je limit segmentu vyšší než počet položek v seznamu.

</Note>

Pro každý segment můžete zadat dodatečné filtrační omezení, které z výsledků dotazu vybere jen entity, jež do něj mohou patřit.

Podívejme se na příklad. Řekněme, že chceme nejprve zobrazit dva nově přidané produkty, poté nejprodávanější produkt s cenou nad 500 €, poté nejprodávanější produkt s cenou pod 500 €, poté zbytek produktů, které jsou aktuálně skladem, a nakonec zbytek produktů, které musíme objednat od našich dodavatelů. Segmenty můžeme definovat následovně:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Segmentované řazení v praxi](/documentation/user/en/query/ordering/examples/segment/segments.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek segmentovaného řazení v praxi

</NoteTitle>

Na prvních dvou pozicích jsou nově přidané produkty. Třetí je nejprodávanější produkt s cenou nad 500 € a čtvrtý nejprodávanější produkt s cenou pod 500 €. Od páté pozice následují produkty, které jsou právě skladem, a po nich produkty, které musíme objednat od dodavatelů.

<LS to="e,j,c">

<MDInclude>[Výsledek segmentovaného řazení v praxi](/documentation/user/en/query/ordering/examples/segment/segments.evitaql.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude>[Výsledek segmentovaného řazení v praxi](/documentation/user/en/query/ordering/examples/segment/segments.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude>[Výsledek segmentovaného řazení v praxi](/documentation/user/en/query/ordering/examples/segment/segments.rest.json.md)</MDInclude>

</LS>

</Note>

### Segment

```evitaql-syntax
segment(
    filterConstraint:entityHaving?,
    orderConstraint:orderBy,
    requireConstraint:limit?
)
```

<dl>
    <dt>filterConstraint:entityHaving?</dt>
    <dd>
        volitelné filtrační omezení, které z výsledků dotazu vybere jen entity, které mohou patřit do tohoto segmentu
    </dd>
    <dt>orderConstraint:orderBy</dt>
    <dd>
        omezení, které určuje pořadí entit v segmentu
    </dd>
    <dt>requireConstraint:limit?</dt>
    <dd>
        volitelné omezení, které určuje maximální počet entit v segmentu
    </dd>
</dl>

Požadavek `segment` určuje jedno pravidlo pro segmentaci výsledku dotazu. Podrobnosti najdete v kapitole o [omezení segments](#segmenty).