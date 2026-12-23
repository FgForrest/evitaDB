---
title: Kontejnery s požadavkem na chování
date: '11.5.2026'
perex: Speciální kontejnery s požadavkem na chování se používají k definování rozsahu požadavkového omezení.
author: Ing. Jan Novotný
proofreading: done
preferredLang: evitaql
translated: 'true'
commit: '3d21b4294f6d14152a267beab6f0488c1187e991'
---
## V rozsahu

```evitaql-syntax
inScope(
    argument:enum(LIVE|ARCHIVED)
    requireConstraint:any+
)
```

<dl>
    <dt>argument:enum(LIVE|ARCHIVED)</dt>
    <dd>
        povinný enum argument určující jeden z rozsahů požadovaných v dotazu
    </dd>
    <dt>requireConstraint:any+</dt>
    <dd>
        jedna nebo více require podmínek, které se mají vyhodnotit v pojmenovaném rozsahu
    </dd>
</dl>

Kontejner `inScope` (<LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/RequireInScope.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/RequireInScope.cs</SourceClass></LS>) pro require podmínky
vyhodnocuje doplňkové výsledky, které obaluje, jako jsou souhrny facety, histogramy a statistiky hierarchie, v pojmenovaném
rozsahu: z indexů tohoto rozsahu a entit, které dotaz v tomto rozsahu najde, každý doplňkový výsledek podle vlastních pravidel počítání.
Histogramy se řídí
[pravidly základní linie histogramu](histogram.md#uvolnění-základny--posuvníky-se-nesmršťují-pod-vlastními-úchyty).
Neobalený histogram pokrývá všechny rozsahy, které dotaz prohledává. Histogram ceny, histogram atributu a
pojmenovaný histogram reference lze v dotazu požadovat vždy jen pro jednu sadu rozsahů. Požadavky na stejný histogram
s různými sadami rozsahů jsou odmítnuty.

Doplňkový výsledek vyžaduje své indexy ve všech rozsazích, ve kterých je plánován. Dotaz, který prohledává oba rozsahy, může doplňkový výsledek obalit do `inScope` s názvem rozsahu, který je má.

Hlavní `entityFetch` načítá požadovaný obsah pro každou vrácenou entitu bez ohledu na rozsah, i když
se nachází uvnitř require-úrovňového `inScope`. Jeho obsahové podmínky jsou kontrolovány v rozsazích, ve kterých je obsah načítán –
ve všech rozsazích, které dotaz prohledává, pokud filtr reference neurčuje rozsahy referencovaných entit.

<Note type="info">

Rozsah pojmenovaný v `inScope` musí být jedním z těch, které dotaz požaduje. Dotaz, který prohledává pouze `ARCHIVED`, odmítne
`inScope(LIVE, ...)`.

Kontejner `inScope` nemůže být vnořen do jiného kontejneru `inScope` ve stejném requirement kontextu. S
odlišným rozsahem by vnitřní požadavky platily pouze pro entity, které jsou současně v obou rozsazích, což žádné nejsou,
a se stejným rozsahem by byl vnitřní kontejner zbytečný – proto je dotaz v obou případech odmítnut s chybou.
Umístěte kontejnery vedle sebe. Toto pravidlo se nevztahuje na requirementy, které popisují obsah jiných entit – například `entityFetch`, `referenceContent`, `facetSummary` nebo `hierarchyOfReference`.

</Note>

<LS to="g">

<Note type="info">

GraphQL API většinu require podmínek nevyjadřuje přímo, ale prostřednictvím výstupních polí, takže kontejner `inScope`
je dostupný pouze pro doplňkové výsledky. Reference a rodiče entit takový kontejner nepotřebují: načítají se pro entity ze všech dotazovaných rozsahů, protože jejich načtení nevyžaduje žádný index
rozsahu, ve kterém entita žije (viz [obsah reference](fetching.md#referenční-obsah) a
[obsah hierarchie](fetching.md#obsah-hierarchie)). Odmítnuty jsou pouze podmínky zanořené v polích reference nebo rodičů,
které skutečně čtou index: `entityHaving` nebo filtr uzlu `stopAt` podle atributu filtrovatelného pouze v jednom
rozsahu, a řazení referencí, které nejsou indexovány ve všech dotazovaných rozsazích. Takový filtr obalte do
kontejneru `inScope` v zanořeném argumentu `filterBy` (nebo pojmenujte rozsah přímo v `entityHaving`), a takové
řazení do kontejneru `inScope` v zanořeném argumentu `orderBy`.

</Note>

</LS>

Například v našem demo datasetu jsme nevytvořili indexy facety ani hierarchie pro archivované entity. Informace o ceně
také nejsou indexovány. Pokud byste se tedy pokusili vypočítat souhrn facety nebo informace o histogramu pro entity v
archivním rozsahu, dostali byste od dotazovacího enginu chybu. Pokud dotazujete entity ve více rozsazích, měli byste
použít kontejner `inScope` a omezit tyto výpočty pouze na ty rozsahy, kde jsou indexy připraveny:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Odlišení require podmínek v různých rozsazích](/documentation/user/en/query/requirements/examples/behavioral/archived-entities-requirements.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Histogram cen požadovaný pro entity v rozsahu LIVE
</NoteTitle>

Jak vidíte, výsledek obsahuje výpočty pro data, která engine může spočítat.

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.PriceHistogram">[##### Výsledek požadovaného histogramu cen pouze pro entity v live rozsahu
](/documentation/user/en/query/requirements/examples/behavioral/archived-entities-requirements.evitaql.string.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.inScope.priceHistogram">[##### Výsledek požadovaného histogramu cen pouze pro entity v live rozsahu
](/documentation/user/en/query/requirements/examples/behavioral/archived-entities-requirements.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="extraResults.priceHistogram">[##### Výsledek požadovaného histogramu cen pouze pro entity v live rozsahu
](/documentation/user/en/query/requirements/examples/behavioral/archived-entities-requirements.rest.json.md)</MDInclude>

</LS>

</Note>

Umístěte hlavní `entityFetch` vedle kontejneru `inScope`. Při dotazování produktů v obou rozsazích tato require
sekce načte kód každého vráceného produktu a vypočítá histogram cen pro odpovídající live produkty,
pomocí [základní linie histogramu cen](histogram.md#cenový-histogram).

```evitaql
require(
  entityFetch(attributeContent("code")),
  inScope(LIVE, priceHistogram(5))
)
```

<Note type="info">

Podobné kontejnery `inScope` jsou dostupné pro [filtrační podmínky](../filtering/behavioral.md#in-scope)
a [podmínky řazení](../ordering/behavioral.md#in-scope) se stejným účelem a významem.

</Note>

<Note type="info">

Některé require podmínky umožňují kombinovat výsledky z více referencí. Například [souhrn referencí](reference.md#souhrn-referencí),
[histogram atributu](histogram.md#histogram-atributu) a [histogram cen](histogram.md#cenový-histogram) lze
vypočítat jak pro live, tak pro archivované entity, pokud jsou k dispozici příslušné indexy.

</Note>