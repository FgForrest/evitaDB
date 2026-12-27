---
title: Kontejnery pro behaviorální požadavky
date: '11.5.2026'
perex: Speciální kontejnery pro behaviorální požadavky určují, v jakém rozsahu požadavek platí.
author: Ing. Jan Novotný
proofreading: done
preferredLang: evitaql
translated: 'true'
commit: '3d21b4294f6d14152a267beab6f0488c1187e991'
---
## Požadavky v určitém rozsahu

```evitaql-syntax
inScope(
    argument:enum(LIVE|ARCHIVED)
    requireConstraint:any+
)
```

<dl>
    <dt>argument:enum(LIVE|ARCHIVED)</dt>
    <dd>
        povinný argument výčtového typu určující jeden z rozsahů požadovaných v dotazu
    </dd>
    <dt>requireConstraint:any+</dt>
    <dd>
        jedno nebo více požadavkových omezení, která se vyhodnotí v určeném rozsahu
    </dd>
</dl>

Kontejner `inScope` (<LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/RequireInScope.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/RequireInScope.cs</SourceClass></LS>) počítá doplňkové výsledky,
které do něj vložíte, například souhrny faset, histogramy a statistiky hierarchie. Vychází z indexů určeného rozsahu
a entit, které v něm dotaz najde. Pro každý výsledek platí jeho vlastní pravidla výpočtu.
Histogramy se řídí
[pravidly pro výchozí množinu histogramu](histogram.md#vynechávání-filtrů-při-výpočtu-histogramu).
Histogram mimo kontejner pokrývá všechny rozsahy, které dotaz prohledává. Histogram cen, histogram atributu a
pojmenovaný histogram reference lze v dotazu požadovat vždy jen pro jednu sadu rozsahů. Požadavky na stejný histogram
s různými sadami rozsahů databázový stroj odmítne.

Doplňkový výsledek potřebuje příslušné indexy v každém rozsahu, pro který ho plán dotazu počítá. Pokud dotaz prohledává
oba rozsahy, můžete požadavek na výsledek vložit do `inScope` a uvést rozsah, ve kterém jsou indexy k dispozici.

Hlavní `entityFetch` načítá požadovaný obsah pro každou vrácenou entitu bez ohledu na rozsah, i když
je uvnitř `inScope` v sekci požadavků. Omezení pro načítaný obsah se kontrolují v rozsazích, ze kterých se obsah načítá.
Jde o všechny rozsahy prohledávané dotazem, pokud filtr reference neurčí rozsahy referencovaných entit.

<Note type="info">

Rozsah uvedený v `inScope` musí být jedním z rozsahů požadovaných dotazem. Pokud dotaz prohledává jen `ARCHIVED`,
databázový stroj odmítne `inScope(LIVE, ...)`.

Ve stejném kontextu požadavků nelze kontejner `inScope` vnořit do jiného kontejneru `inScope`. Při různých rozsazích
by vnitřní požadavky platily jen pro entity, které současně patří do obou rozsahů, a takové entity neexistují.
Při stejném rozsahu by byl vnitřní kontejner zbytečný. V obou případech dotaz skončí chybou.
Umístěte kontejnery vedle sebe. Pravidlo se nevztahuje na požadavky na obsah jiných entit, například `entityFetch`, `referenceContent`, `facetSummary` nebo `hierarchyOfReference`.

</Note>

<LS to="g">

<Note type="info">

GraphQL API vyjadřuje většinu požadavkových omezení prostřednictvím výstupních polí, takže kontejner `inScope`
je dostupný jen pro doplňkové výsledky. Reference a rodiče entit ho nepotřebují. Načítají se pro entity ze všech
dotazovaných rozsahů, protože k načtení nepotřebují index rozsahu, do kterého entita patří (viz
[obsah reference](fetching.md#obsah-referencí) a [obsah hierarchie](fetching.md#obsah-hierarchie)). V polích referencí
a rodičů se odmítnou jen vnořená omezení, která skutečně čtou index. Jde o `entityHaving` či filtr uzlu `stopAt`
podle atributu, podle něhož lze filtrovat jen v jednom rozsahu, a o řazení referencí bez indexu ve všech dotazovaných
rozsazích. Takový filtr vložte do kontejneru `inScope` ve vnořeném argumentu `filterBy` (nebo uveďte rozsah přímo v
`entityHaving`) a takové řazení do kontejneru `inScope` ve vnořeném argumentu `orderBy`.

</Note>

</LS>

V ukázkových datech jsme například pro archivované entity nevytvořili indexy faset ani hierarchie. Neindexují se ani
ceny. Pokud byste pro entity v archivním rozsahu chtěli vypočítat souhrn faset nebo histogram, dotaz by skončil chybou.
Pokud se dotazujete na entity ve více rozsazích, použijte kontejner `inScope` a omezte výpočty na rozsahy,
pro které máte potřebné indexy:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Rozlišení požadavkových omezení podle rozsahu](/documentation/user/en/query/requirements/examples/behavioral/archived-entities-requirements.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Histogram cen požadovaný pro entity v rozsahu LIVE
</NoteTitle>

Výsledek zahrnuje jen data, pro která má databázový stroj potřebné indexy.

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.PriceHistogram">[##### Výsledek histogramu cen jen pro entity v rozsahu LIVE
](/documentation/user/en/query/requirements/examples/behavioral/archived-entities-requirements.evitaql.string.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.inScope.priceHistogram">[##### Výsledek histogramu cen jen pro entity v rozsahu LIVE
](/documentation/user/en/query/requirements/examples/behavioral/archived-entities-requirements.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="extraResults.priceHistogram">[##### Výsledek histogramu cen jen pro entity v rozsahu LIVE
](/documentation/user/en/query/requirements/examples/behavioral/archived-entities-requirements.rest.json.md)</MDInclude>

</LS>

</Note>

Umístěte hlavní `entityFetch` vedle kontejneru `inScope`. Při dotazu na produkty v obou rozsazích tato sekce
požadavků načte kód každého vráceného produktu a podle [pravidel pro výchozí množinu histogramu cen](histogram.md#cenový-histogram)
vypočítá histogram cen pro odpovídající produkty v rozsahu LIVE.

```evitaql
require(
  entityFetch(attributeContent("code")),
  inScope(LIVE, priceHistogram(5))
)
```

<Note type="info">

Kontejnery `inScope` se stejným účelem a významem jsou dostupné i pro [filtrovací omezení](../filtering/behavioral.md#v-rozsahu)
a [omezení řazení](../ordering/behavioral.md#in-scope).

</Note>

<Note type="info">

Některá požadavková omezení umožňují kombinovat výsledky z více referencí. Například [souhrn referencí](reference.md#souhrn-referencí),
[histogram atributu](histogram.md#histogram-atributu) a [histogram cen](histogram.md#cenový-histogram) lze
vypočítat jak pro živé, tak pro archivované entity, pokud jsou k dispozici příslušné indexy.

</Note>