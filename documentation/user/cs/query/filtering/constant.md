---
title: Konstantní filtrování
perex: Pokud potřebujete získat entity podle jejich primárních klíčů nebo ověřit, že entity s konkrétními primárními klíči existují v databázi, je konstantní filtrační omezení tím pravým místem. Filtrování entit podle jejich primárních klíčů je nejrychlejší způsob, jak získat přístup k entitám v evitaDB.
date: '26.5.2023'
author: Ing. Jan Novotný
proofreading: done
preferredLang: evitaql
translated: 'true'
commit: e8e06af7e9b2183c73ba8a77c6bc034e39ac6129
---
## Entity primary key in set

```evitaql-syntax
entityPrimaryKeyInSet(
    argument:int+
)
```

<dl>
    <dt>argument:int+</dt>
    <dd>
        povinná množina primárních klíčů entit reprezentující entity, které mají být vráceny
    </dd>
</dl>

Omezení omezuje seznam vrácených entit přesným určením jejich primárních klíčů.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Seznam produktů filtrovaných podle primárního klíče entity](/documentation/user/en/query/filtering/examples/constant/entity-primary-key-in-set.evitaql)

</SourceCodeTabs>

Ukázkový dotaz vrací produkty, jejichž primární klíče jsou uvedeny v omezení `entityPrimaryKeyInSet`. Na pořadí
primárních klíčů v omezení nezáleží. Vrácené entity jsou vždy vráceny ve vzestupném pořadí
jejich primárních klíčů, pokud v dotazu není použita klauzule `orderBy`.

<Note type="info">

Pokud chcete, aby byly entity vráceny v přesném pořadí primárních klíčů použitých v argumentu
omezení `entityPrimaryKeyInSet`, použijte
[omezení řazení `entityPrimaryKeyInFilter`](../ordering/constant.md#přesné-pořadí-primárních-klíčů-entit-použité-ve-filtru).

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Seznam produktů filtrovaných podle primárního klíče entity
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Entity filtrované podle primárních klíčů](/documentation/user/en/query/filtering/examples/constant/entity-primary-key-in-set.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Entity filtrované podle primárních klíčů](/documentation/user/en/query/filtering/examples/constant/entity-primary-key-in-set.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Entity filtrované podle primárních klíčů](/documentation/user/en/query/filtering/examples/constant/entity-primary-key-in-set.rest.json.md)</MDInclude>

</LS>

</Note>

## Scope

```evitaql-syntax
scope(
    argument:enum(LIVE|ARCHIVED)+
)
```

<dl>
    <dt>argument:enum(LIVE|ARCHIVED)+</dt>
    <dd>
        povinný jeden nebo více enum argumentů reprezentujících rozsah, ve kterém má být výsledek hledán
    </dd>
</dl>

Filtrace `scope` (<LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/EntityScope.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Queries/Filtering/Scope.cs</SourceClass></LS>) vám umožňuje určit,
v jakém rozsahu se má výsledek hledat. K dispozici jsou dva rozsahy:

- `LIVE` - výchozí rozsah, který hledá výsledek v živých datech
- `ARCHIVED` - rozsah, který hledá výsledek v archivovaných datech.

Rozsahy představují způsob, jakým evitaDB řeší tzv. "měkké mazání" (soft deletes). Aplikace si může vybrat mezi tvrdým
mazáním a archivací entity, což jednoduše přesune entitu do archivního rozsahu. Podrobnosti o procesu archivace
jsou popsány v kapitole [scopes](../../use/schema.md#scopy) a důvody, proč tato funkce existuje, jsou vysvětleny
ve [speciálním blogovém příspěvku](https://evitadb.io/blog/15-soft-delete).

Ve výchozím nastavení se všechny dotazy chovají, jako by byl ve filtru přítomen `scope(LIVE)`, pokud sami explicitně
neurčíte omezení rozsahu. To znamená, že žádná entita z archivního rozsahu nebude vrácena. Pokud má entita
odkaz na entitu v archivním rozsahu, [`referenceHaving`](references.md#reference-having)
nebude splněno, pokud jsou dotazovány pouze entity v rozsahu `LIVE`. Pokud změníte rozsah na `scope(ARCHIVE)`, získáte
pouze entity z archivního rozsahu. Můžete také kombinovat entity z obou rozsahů zadáním
`scope(LIVE, ARCHIVE)`, a v takovém případě může [`referenceHaving`](references.md#reference-having)
také odpovídat entitám z jiných rozsahů, než je ten, který je dotazován.

Omezení vybírá rozsahy na celé úrovni entity: kořen filtru nebo tělo `entityHaving` /
`groupHaving`. Může se objevit jednou na úroveň, přímo v kořeni nebo pod řetězcem kontejnerů `and`. `or`
s jedním potomkem je transparentní. Druhý `scope` na stejné úrovni je odmítnut, i když je identický; všechny rozsahy
uveďte v jednom omezení, v pořadí, které preferujete. Opakované hodnoty v rámci jednoho omezení jsou povoleny.
Uvnitř `not`, `or` s několika potomky, `inScope`, `userFilter` nebo jakéhokoli jiného kontejneru mimo tuto kořenovou cestu,
je `scope` odmítnut. Výběr rozsahu ponechte v kořeni stejné úrovně a pro podmínky specifické pro jeden rozsah použijte `inScope`.
Filtr hierarchie `node` a `entityHaving` segmentu ověřují svůj kořenový rozsah, ale neaplikují jej. Viz [behaviorální filtrování](behavioral.md#in-scope)
pro hranice úrovní, doporučení a výjimky.

Hierarchické filtry [`hierarchyWithin`](hierarchy.md#hierarchy-within) a
[`hierarchyWithinRoot`](hierarchy.md#hierarchy-within-root) čtou hierarchický strom každého dotazovaného
rozsahu. Každý strom je prohledáván přesně jako v dotazu nad jeho vlastním rozsahem a entita z jakéhokoli dotazovaného
rozsahu odpovídá, pokud odkazuje na uzel vybraný v kterémkoli z těchto stromů – takže `scope(LIVE, ARCHIVED)` vrací jak archivovaný produkt
umístěný v živé kategorii, tak archivovaný produkt umístěný v archivní kategorii.

<Note type="warning">

<NoteTitle toggles="true">

##### Specifické chování týkající se unikátních klíčů

</NoteTitle>

Unikátní omezení jsou vynucována pouze v rámci stejného rozsahu. To znamená, že dvě entity v různých rozsazích mohou mít
stejnou hodnotu unikátního atributu. Když přesunete entitu z jednoho rozsahu do druhého, unikátní omezení v rámci
cílového rozsahu jsou zkontrolována a pokud entita poruší unikátní omezení, přesun je odmítnut.

Pokud dotazujete entity ve více rozsazích a použijete filtrační omezení, které přesně odpovídá unikátnímu atributu
([attribute equals](comparable.md#atribut-rovný),
[attribute in set](comparable.md#atribut-v-množině)), evitaDB upřednostní entitu z prvního rozsahu
uvedeného v omezení `scope` před entitami v rozsazích uvedených později. To znamená, že pokud dotazujete
jednu entitu podle hodnoty jejího unikátního atributu (např. `URL`) a hledáte entitu v obou rozsazích, vždy získáte
entitu z prvního rozsahu, který uvedete ve svém dotazu: `scope(LIVE, ARCHIVED)` vrátí živou entitu,
`scope(ARCHIVED, LIVE)` archivovanou. Totéž platí pro globálně unikátní atributy a pro unikátní referenční
atributy uvnitř [`referenceHaving`](references.md#reference-having), kde vítězí vlastník odpovídající
reference v prvním uvedeném rozsahu.

Negace takového omezení (např. `not(attributeEquals('code', 'ABC-123'))`) je doplňkem preferované odpovědi.
Vrací tedy entitu z pozdějšího rozsahu, i když tato entita nese právě tuto hodnotu.

Nadřazený filtr [`hierarchyWithin`](hierarchy.md#hierarchy-within) je řešen v každém dotazovaném rozsahu
zvlášť, v hierarchickém stromu tohoto rozsahu, a stejně tak jsou řešeny filtry `having`, `anyHaving` a `excluding` u
[`hierarchyWithin`](hierarchy.md#hierarchy-within) a
[`hierarchyWithinRoot`](hierarchy.md#hierarchy-within-root). Unikátní hodnotu drženou jednou kategorií
v živém rozsahu a jinou v archivním rozsahu tedy vyberou obě kategorie, každou ve stromu jejího vlastního rozsahu.

Toto chování se neuplatní, pokud je použito pouze částečné shody (např.
[attribute starts with](string.md#attribut-začíná-na), atd.), ani na
[attribute is](comparable.md#atribut-existuje), který zohledňuje všechny požadované rozsahy.

</Note>

V naší demo datové sadě je několik archivovaných entit. Naše schéma je nakonfigurováno tak, aby indexovalo pouze atributy
`URL` a `code` v archivním rozsahu, takže můžeme vyhledávat archivované entity pouze pomocí těchto atributů a samozřejmě
primárního klíče.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad přístupu k archivovaným entitám](/documentation/user/en/query/filtering/examples/behavioral/archived-entities-listing.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek dotazu na archivované entity
</NoteTitle>

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek dotazu na archivované entity](/documentation/user/en/query/filtering/examples/behavioral/archived-entities-listing.evitaql.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.recordPage">[Výsledek dotazu na archivované entity](/documentation/user/en/query/filtering/examples/behavioral/archived-entities-listing.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek dotazu na archivované entity](/documentation/user/en/query/filtering/examples/behavioral/archived-entities-listing.rest.json.md)</MDInclude>

</LS>

</Note>

Pokud potřebujeme vyhledávat podle atributu `URL`, který je obvykle unikátní, existuje důležitý rozdíl, a tím je,
že `URL` je unikátní pouze v rámci svého rozsahu. To znamená, že stejná URL může být použita pro různé entity v
různých rozsazích. To je případ některých našich entit v demo datové sadě. Konflikt unikátního klíče
mezi různými entitami je v evitaDB řešen upřednostněním živé entity před archivovanou.