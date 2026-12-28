---
title: Konstantní filtrování
perex: Pokud potřebujete získat entity podle jejich primárních klíčů nebo ověřit, že entity s konkrétními primárními klíči existují v databázi, je konstantní filtrační omezení tím pravým místem. Filtrování entit podle jejich primárních klíčů je nejrychlejší způsob, jak získat přístup k entitám v evitaDB.
date: '26.5.2023'
author: Ing. Jan Novotný
proofreading: done
preferredLang: evitaql
translated: 'true'
commit: '3081ea7579f746b7c43c2945d09c3e547bb3ca82'
---
## Primární klíč entity v množině

```evitaql-syntax
entityPrimaryKeyInSet(
    argument:int+
)
```

<dl>
    <dt>argument:int+</dt>
    <dd>
        povinná množina primárních klíčů entit, které má dotaz vrátit
    </dd>
</dl>

Ve výsledku budou jen entity s uvedenými primárními klíči.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Seznam produktů filtrovaných podle primárního klíče entity](/documentation/user/en/query/filtering/examples/constant/entity-primary-key-in-set.evitaql)

</SourceCodeTabs>

Ukázkový dotaz vrací produkty, jejichž primární klíče jsou uvedeny v omezení `entityPrimaryKeyInSet`. Na pořadí
primárních klíčů v omezení nezáleží. Pokud dotaz neobsahuje klauzuli `orderBy`, vrátí entity seřazené vzestupně
podle primárních klíčů.

<Note type="info">

Pokud chcete entity seřadit přesně v tom pořadí, v jakém jsou primární klíče uvedené v omezení
`entityPrimaryKeyInSet`, použijte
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

## Rozsah

```evitaql-syntax
scope(
    argument:enum(LIVE|ARCHIVED)+
)
```

<dl>
    <dt>argument:enum(LIVE|ARCHIVED)+</dt>
    <dd>
        alespoň jedna hodnota výčtu určující, ve kterém rozsahu dotaz hledá
    </dd>
</dl>

Omezení `scope` (<LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/EntityScope.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Queries/Filter/EntityScope.cs</SourceClass></LS>) určuje, ve kterém rozsahu dotaz
hledá. K dispozici jsou dva rozsahy:

- `LIVE` – výchozí rozsah, dotaz hledá v živých datech
- `ARCHIVED` – dotaz hledá v archivovaných datech

Pomocí rozsahů řeší evitaDB takzvané „měkké mazání“ (soft deletes). Aplikace může entitu buď smazat natrvalo, nebo
ji archivovat, čímž ji přesune do archivního rozsahu. Podrobnosti o archivaci najdete v kapitole
o [rozsazích](../../use/schema.md#rozsahy). Proč tato funkce vznikla, vysvětluje
[článek na blogu](https://evitadb.io/blog/15-soft-delete).

Pokud v dotazu rozsah výslovně neurčíte, chová se, jako by filtr obsahoval `scope(LIVE)`. Dotaz tedy nevrátí žádnou
entitu z archivního rozsahu. Reference na entitu v archivním rozsahu omezení
[`referenceHaving`](references.md#reference-having) nesplní, pokud dotaz hledá jen v rozsahu `LIVE`.
S omezením `scope(ARCHIVED)` získáte pouze entity z archivního rozsahu. Zadáním
`scope(LIVE, ARCHIVED)` můžete hledat v obou rozsazích. V takovém případě může omezení
[`referenceHaving`](references.md#reference-having) najít i referencovanou entitu v jiném rozsahu, než je entita
vybíraná dotazem.

Omezení vybírá rozsahy pro celou úroveň entity, tedy pro kořen filtru nebo tělo `entityHaving` či
`groupHaving`. Na každé úrovni smí být jednou, přímo v kořeni nebo pod řetězcem kontejnerů `and`. Kontejner `or`
s jediným potomkem na této cestě nevadí. Druhý `scope` na stejné úrovni databáze odmítne, i když je totožný. Všechny
rozsahy uveďte v jediném omezení v požadovaném pořadí. V jeho argumentech můžete hodnoty opakovat.
Uvnitř `not`, `or` s více potomky, `inScope`, `userFilter` ani jiného kontejneru mimo povolenou cestu z kořene
nesmí být `scope`. Rozsah vybírejte u kořene téže úrovně a pro podmínky platné jen v jednom rozsahu použijte `inScope`.
Filtr hierarchie `node` a `entityHaving` v omezení `segment` rozsah ve svém kořeni ověří, ale nepoužijí ho.
Hranice úrovní, doporučení a výjimky popisuje kapitola o [behaviorálním filtrování](behavioral.md#v-rozsahu).

Hierarchické filtry [`hierarchyWithin`](hierarchy.md#hierarchywithin) a
[`hierarchyWithinRoot`](hierarchy.md#hierarchywithinroot) čtou hierarchický strom každého rozsahu uvedeného
v dotazu. Každý strom prohledají stejně jako při dotazu omezeném na jeho rozsah. Filtru vyhoví entita z libovolného
dotazovaného rozsahu, pokud odkazuje na uzel vybraný v některém z těchto stromů. Dotaz se `scope(LIVE, ARCHIVED)` proto
vrátí jak archivovaný produkt v živé kategorii, tak archivovaný produkt v archivní kategorii.

<Note type="warning">

<NoteTitle toggles="true">

##### Unikátní klíče v různých rozsazích

</NoteTitle>

Omezení unikátnosti platí jen uvnitř jednoho rozsahu. Dvě entity v různých rozsazích tedy mohou mít stejnou hodnotu
unikátního atributu. Při přesunu entity do jiného rozsahu zkontroluje evitaDB omezení unikátnosti v cílovém rozsahu.
Pokud je entita poruší, databáze přesun odmítne.

Pokud hledáte ve více rozsazích a filtrační omezení hledá přesnou shodu hodnoty unikátního atributu
([rovnost atributu](comparable.md#shoda-hodnoty-atributu),
[hodnota atributu v množině](comparable.md#hodnota-atributu-v-množině)), evitaDB dá přednost entitě z prvního rozsahu
uvedeného v omezení `scope`. Pokud tedy hledáte v obou rozsazích entitu podle hodnoty unikátního atributu
(např. `URL`) a oba rozsahy obsahují shodu, rozhodne jejich pořadí v dotazu. Omezení
`scope(LIVE, ARCHIVED)` vrátí živou entitu, `scope(ARCHIVED, LIVE)` archivovanou. Totéž platí pro globálně
unikátní atributy a pro unikátní atributy referencí uvnitř [`referenceHaving`](references.md#reference-having).
Databáze v takovém případě upřednostní vlastníka odpovídající reference v prvním uvedeném rozsahu.

Negace takového omezení (např. `not(attributeEquals('code', 'ABC-123'))`) vrací doplněk upřednostněného výsledku.
Vrátí tedy i entitu z později uvedeného rozsahu, přestože má právě tuto hodnotu.

Filtr rodičovského uzlu v [`hierarchyWithin`](hierarchy.md#hierarchywithin) se vyhodnocuje v každém dotazovaném
rozsahu zvlášť, v jeho vlastním stromu. Totéž platí pro filtry `having`, `anyHaving` a `excluding` v omezeních
[`hierarchyWithin`](hierarchy.md#hierarchywithin) a [`hierarchyWithinRoot`](hierarchy.md#hierarchywithinroot).
Pokud má stejnou unikátní hodnotu jedna kategorie v živém rozsahu a druhá v archivním, filtr vybere obě kategorie,
každou ve stromu jejího rozsahu.

Toto chování se neuplatní při částečné shodě (např. když [hodnota atributu začíná zadaným textem](string.md#atribut-začíná-řetězcem))
ani při [testu existence atributu](comparable.md#atribut-existuje), který zohledňuje všechny požadované rozsahy.

</Note>

V ukázkových datech je několik archivovaných entit. V archivním rozsahu se podle schématu indexují jen atributy
`URL` a `code`. Archivované entity proto můžeme hledat podle těchto atributů a podle primárního klíče.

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

Při hledání podle obvykle unikátního atributu `URL` záleží na rozsahu. Hodnota `URL` je unikátní jen v rámci jednoho
rozsahu, takže stejnou URL mohou mít různé entity v různých rozsazích. Takové entity máme i v ukázkových datech.
Při shodě unikátního klíče v tomto příkladu upřednostní evitaDB živou entitu před archivovanou.