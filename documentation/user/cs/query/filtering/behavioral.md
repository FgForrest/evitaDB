---
title: Kontejnery pro behaviorální filtrování
date: '11.5.2026'
perex: Speciální kontejnery pro behaviorální filtry se používají k definování rozsahu filtrační podmínky, která má odlišné zacházení při výpočtech, nebo k určení rozsahu, ve kterém jsou vyhledávány entity.
author: Ing. Jan Novotný
proofreading: done
preferredLang: evitaql
translated: 'true'
commit: '3d21b4294f6d14152a267beab6f0488c1187e991'
---
## In Scope

```evitaql-syntax
inScope(
    argument:enum(LIVE|ARCHIVED)
    filterConstraint:any+
)
```

<dl>
    <dt>argument:enum(LIVE|ARCHIVED)</dt>
    <dd>
        povinný enum argument představující rozsah, na který se aplikují filtrační podmínky ve druhém a dalších
        argumentech
    </dd>
    <dt>filterConstraint:any+</dt>
    <dd>
        jedna nebo více povinných filtračních podmínek, které jsou spojeny logickým operátorem a slouží k filtrování entit pouze v
        konkrétním rozsahu
    </dd>
</dl>

Kontejner filtru `inScope` (<LS to="e,j,r,g">
<SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/FilterInScope.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Queries/Filter/FilterInScope.cs</SourceClass></LS>) se používá
k omezení filtračních podmínek tak, aby se vztahovaly pouze na konkrétní rozsah.

Dotazovací engine evitaDB je přísný ohledně indexů a nedovoluje filtrovat nebo třídit podle dat (atributů, referencí
atd.), pro která nebyl index připraven předem (snaží se vyhnout situacím, kdy by úplné prohledání zhoršilo výkon dotazu).
Rozsahy nám naopak umožňují zbavit se zbytečných indexů, když víme, že je nebudeme potřebovat
(archivovaná data se neočekává, že budou dotazována tak často jako živá data), a uvolnit tak zdroje pro důležitější
úkoly.

Filtrační podmínka [scope](#in-scope) nám umožňuje dotazovat entity v obou rozsazích najednou, což by nebylo možné,
pokud bychom nemohli určit, kterou filtrační podmínku aplikovat na který rozsah. Kontejner `inScope` je navržen právě
pro tuto situaci.

<Note type="info">

Je zřejmé, že kontejner `inScope` není nutný, pokud dotazujeme entity pouze v jednom rozsahu. Pokud jej však
v tomto případě použijete, musí odpovídat rozsahu dotazu. Pokud použijete kontejner `inScope` s rozsahem `LIVE`,
ale dotaz je prováděn v rozsahu `ARCHIVED`, engine vrátí chybu.

Kontejner `inScope` nelze vnořit do jiného kontejneru `inScope`, který filtruje stejné entity. S
odlišným rozsahem by vnitřní podmínky platily pouze pro entity, které jsou současně v obou rozsazích, což žádné nejsou,
a se stejným rozsahem by byl vnitřní kontejner zbytečný – proto je dotaz v obou případech odmítnut s chybou.
Umístěte kontejnery vedle sebe. To platí i pro tělo
[`referenceHaving`](references.md#reference-having), jehož referenční atributy patří dotazovaným entitám.
Zde kontejner omezuje reference entit svého rozsahu: v dotazu přes oba rozsahy
`referenceHaving` s tělem `inScope(LIVE, ...)` odpovídá živým entitám, které mají referenci tohoto jména splňující
podmínky kontejneru, a každé archivované entitě, která má alespoň jednu referenci tohoto jména.
Kontejner, který filtruje jinou entitu – [`entityHaving`](references.md#entity-having),
[`groupHaving`](references.md#group-having), [`hierarchyWithin`](hierarchy.md#hierarchy-within) nebo
[`hierarchyWithinRoot`](hierarchy.md#hierarchy-within-root) – může obsahovat svůj vlastní `inScope` kdekoliv mezi svými potomky,
který pak omezuje rozsah této jiné entity. Takový `inScope` musí pojmenovat rozsah požadovaný dotazem nebo,
když [`entityHaving`](references.md#entity-having) nebo [`groupHaving`](references.md#group-having) pojmenuje svůj vlastní
[`scope`](constant.md#scope), tento rozsah. V dotazu přes oba rozsahy se chová stejně jako na nejvyšší úrovni: omezuje
pouze entity svého rozsahu a propouští entity druhého rozsahu.

[`scope`](constant.md#scope) vybírá rozsahy prohledávané na celé úrovni entity. Může se objevit **jednou na úroveň**,
na kořeni filtru této úrovně nebo pod libovolným řetězcem kontejnerů [`and`](logical.md#and) od tohoto
kořene. [`or`](logical.md#or) s jediným potomkem je průhledný a může se na této cestě také objevit. Dva `scope`
v jedné úrovni jsou odmítnuty, i když jsou identické; pojmenujte všechny rozsahy v jednom `scope(...)` v pořadí dle
vaší preference. Opakování hodnoty uvnitř jednoho omezení je povoleno.

Samostatná úroveň entity začíná v [`entityHaving`](references.md#entity-having) nebo
[`groupHaving`](references.md#group-having), jejichž vlastní rozsah vybírá entity, ke kterým se dostanou. Každý filtr
v sekci require, včetně filtru [`referenceContent`](../requirements/fetching.md#referenční-obsah), má svůj vlastní
kořen. Na kořeni filtru [`facetGroups*`](../requirements/reference.md#konjunkce-skupin-facetů) nebo skupinového
filtru [reference summary](../requirements/reference.md#souhrn-referenčního-souhrnu) vybírá rozsah skupiny,
které se prohledávají, nezávisle na rozsazích dotazu.

V jedné úrovni je `scope` odmítnut uvnitř [`not`](logical.md#not), v `or` s více potomky, v `inScope`,
[`userFilter`](#uživatelský-filtr) nebo v jakémkoliv jiném kontejneru mimo povolenou kořenovou cestu. Vybere rozsahy, ale
nefiltruje entity. Výběr rozsahu umístěte na kořen **téže úrovně** a uvnitř `inScope` ponechte pouze podmínky.
Například `scope(LIVE, ARCHIVED), inScope(LIVE, attributeEquals("code", "a"))` vrátí každou archivovanou
entitu a živé entity s tímto kódem.

Obalující `not`, `or`, `inScope` nebo `userFilter` neanuluje rozsah patřící samostatné vnořené úrovni
`entityHaving` nebo `groupHaving`: obalující kontejner operuje s touto vnořenou podmínkou jako celkem. Rozsah na
úrovni [`referenceHaving`](references.md#reference-having), [`facetHaving`](references.md#facet-having), hierarchického
filtru nebo [`includingChildrenHaving`](references.md#including-children-having) /
[`includingChildrenExcept`](references.md#including-children-except) je odmítnut, včetně pod `and`, protože tato
úroveň nečte výběr rozsahu. Vnořený `entityHaving` nebo `groupHaving` si tam stále může vybrat svůj vlastní rozsah.

Dva akceptované kořeny nemají žádný efekt na výběr rozsahu: filtr `node` v požadavku na hierarchii a filtr
`entityHaving` v `segmentu`. Jejich umístění a jedinečnost rozsahu jsou validovány, ale používají obalující
hierarchický index nebo zpracovávají rozsahy místo výběru rozsahů z jejich kořenového `scope`.

</Note>

Například v naší demo databázi máme v archivu indexováno jen několik atributů – konkrétně `url` a `code` a
několik dalších. V archivu neindexujeme reference, hierarchii ani ceny. Pokud chceme hledat entity v obou
rozsazích a použít odpovídající filtrační podmínky, musíme použít kontejner `inScope` následujícím způsobem:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Odlišení filtrů v různých rozsazích](/documentation/user/en/query/filtering/examples/behavioral/archived-entities-filtering.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek výběru entit ve více rozsazích
</NoteTitle>

Výsledek obsahuje dvě entity vybrané podle atributu URL. Entita v živém rozsahu také splňuje
hierarchické a cenové podmínky zadané v kontejneru `inScope`. Tyto podmínky však nemusí být platné
pro entitu v archivním rozsahu, jak je vidět při pohledu na vstupní dotaz.

<LS to="e,j,c">

<MDInclude sourceVariable="recordPage">[Výsledek výběru entit ve více rozsazích](/documentation/user/en/query/filtering/examples/behavioral/archived-entities-filtering.evitaql.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.recordPage">[Výsledek výběru entit ve více rozsazích](/documentation/user/en/query/filtering/examples/behavioral/archived-entities-listing.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="recordPage">[Výsledek výběru entit ve více rozsazích](/documentation/user/en/query/filtering/examples/behavioral/archived-entities-filtering.rest.json.md)</MDInclude>

</LS>

</Note>

<Note type="info">

Podobné kontejnery `scope` jsou k dispozici pro [řadicí podmínky](../ordering/behavioral.md#in-scope)
a [požadavkové podmínky](../requirements/behavioral.md#v-rozsahu) se stejným účelem a významem.

</Note>

## Uživatelský filtr

```evitaql-syntax
userFilter(
    filterConstraint:any+
)
```

<dl>
    <dt>filterConstraint:any+</dt>
    <dd>
        jedna nebo více povinných filtračních podmínek, které vytvoří logickou konjunkci
    </dd>
</dl>

<LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/UserFilter.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Filter/UserFilter.cs</SourceClass></LS>
funguje stejně jako podmínka [`and`](logical.md#and), ale rozlišuje rozsah filtru, který je ovládán uživatelem
prostřednictvím nějakého uživatelského rozhraní, od zbytku dotazu, který obsahuje povinné podmínky na výslednou
množinu. Uživatelsky definovaný rozsah může být během některých výpočtů (například [reference summary](../requirements/reference.md#souhrn-referencí)
nebo výpočtu [histogramu](../requirements/histogram.md)) upraven, zatímco povinná část mimo `userFilter` upravena být nemůže.

Podívejme se na příklad, kdy je podmínka [`facetHaving`](references.md#facet-having) použita uvnitř
kontejneru `userFilter`:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad kontejneru user filter](/documentation/user/en/query/filtering/examples/behavioral/user-filter.evitaql)

</SourceCodeTabs>

A porovnejme to se situací, kdy kontejner `userFilter` odstraníme:

| Souhrn facety s `facetHaving` v `userFilter`  | Souhrn facety bez rozsahu `userFilter`       |
|-----------------------------------------------|----------------------------------------------|
| ![Před](../../../en/query/filtering/assets/user-filter-before.png "Before") | ![Po](../../../en/query/filtering/assets/user-filter-after.png "After") |

Jak můžete vidět na druhém obrázku, souhrn facety je výrazně zredukován na jedinou možnost facety, kterou uživatel vybral.
Protože je faceta v tomto případě považována za "povinnou" podmínku, chová se stejně jako
podmínka [`referenceHaving`](references.md#reference-having), která je kombinována s ostatními podmínkami logickou
disjunkcí. Protože neexistuje žádná jiná entita, která by odkazovala jak na značku *amazon*, tak na jinou značku (produkt
může mít samozřejmě jen jednu značku), ostatní možné volby jsou ze souhrnu facety automaticky odstraněny,
protože by vedly k prázdné výsledné množině.

### Jak userFilter ovlivňuje predikce

Když dotaz požaduje v `require()` referenční souhrn, histogram nebo cenový histogram, server musí odpovědět
na jinou otázku zaměřenou na zákazníka pro každou predikci – a každá otázka vyžaduje jiný základ. Podmínky,
které uživatel vloží do `userFilter`, tvoří tři disjunktní **rodiny nosičů**:

| Rodina nosičů              | Podmínky                                   | Ovlivňuje predikci                                       |
|----------------------------|--------------------------------------------|----------------------------------------------------------|
| **Facetové nosiče**        | `facetHaving`                              | Počet a dopad facety v `referenceSummary`                |
| **Nosiče hodnotových rozsahů** | `attributeBetween`, `histogramHaving`   | Histogramy atributů a parametrů (referencí)              |
| **Nosiče cenových rozsahů**    | `priceBetween`                          | Cenový histogram                                         |

Celá matice toho, co každá predikce vidí z `userFilter`:

| Výpočet predikce pro…                             | Facetové nosiče                                | Nosiče hodnotových rozsahů | Nosiče cenových rozsahů |
|---------------------------------------------------|:-----------------------------------------------:|:--------------------------:|:------------------------:|
| **Počet facety** (pro možnost, na úrovni univerza) | vynecháno — celý `userFilter` je ignorován      | vynecháno                  | vynecháno                |
| **Dopad facety** (pro možnost, delta)              | zachováno; výběr simulován dle skupinových pravidel | zachováno             | zachováno                |
| **Histogram atributů / referencí (na parametr)**   | zachováno                                       | **vynecháno**              | zachováno                |
| **Cenový histogram**                              | zachováno                                       | zachováno                  | **vynecháno**            |

Tato asymetrie je záměrná. **Počet facety** je stabilní horní mez – „jak velká je tato možnost v této kategorii“,
proto je celý `userFilter` vynechán. **Dopad facety** je odpověď na „co bych viděl, kdybych tuto možnost právě teď vybral“,
takže celý `userFilter` je zachován a výběr je simulován podle skupinových pravidel
(výchozí OR-přidání, `facetGroupsExclusivity` nahrazuje, `facetGroupsConjunction` AND-slučuje atd.). Stejná skupinová
pravidla nechávají počet beze změny, s jednou výjimkou: `facetGroupsNegation` přepíná počet na univerzum po vyloučení,
protože pro přepínač „skrýt tuto“ je to smysluplné číslo. **Základy histogramů** odpovídají na otázku „kde by měly být
posuvníky tohoto slideru“ – respektují zbytek uživatelského záměru, ale nikdy svou vlastní rodinu, takže se
slidery neshroutí a sourozenci ve stejné rodině si zachovají svůj rozsah přes všechny rozsahy, které histogram pokrývá.

Podmínky mimo `userFilter` (kategorie, lokalizace, měna, rozsah, ceník) nejsou nikdy odděleny. Definují
univerzum; povolovací plochou je pouze `userFilter` a nic jiného.

Pro příběh zaměřený na zákazníka za těmito pravidly – proč panel, který je ignoruje, působí rozbitě, a co
cenový slider konkrétně stojí za správné fungování – viz blogový příspěvek
[*Skrytá matematika panelu s faceted filtrem*](/documentation/blog/en/26-faceted-filter-choreography.md).