---
title: Kontejnery pro behaviorální filtrování
date: '11.5.2026'
perex: Speciální kontejnery pro behaviorální filtrování vymezují platnost podmínek, které se při výpočtech zpracovávají odlišně, nebo určují rozsah, ve kterém se vyhledávají entity.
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
    filterConstraint:any+
)
```

<dl>
    <dt>argument:enum(LIVE|ARCHIVED)</dt>
    <dd>
        povinná hodnota výčtu určující rozsah, ve kterém platí filtrační omezení ve druhém a dalších
        argumentech
    </dd>
    <dt>filterConstraint:any+</dt>
    <dd>
        alespoň jedno filtrační omezení, více omezení spojuje logický operátor a platí jen pro entity
        v určeném rozsahu
    </dd>
</dl>

Kontejner filtru `inScope` (<LS to="e,j,r,g">
<SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/FilterInScope.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/Queries/Filter/FilterInScope.cs</SourceClass></LS>) omezuje platnost
filtračních omezení na zadaný rozsah.

Databázový stroj evitaDB dovoluje filtrovat a řadit podle atributů, referencí a dalších dat, jen pokud pro ně existuje
index. Vyhne se tak procházení všech dat, které by dotaz mohlo zpomalit. Díky rozsahům můžeme vynechat indexy,
které nebudeme potřebovat, a uvolnit zdroje pro důležitější úlohy. Například u archivovaných dat počítáme
s menším využitím dotazů než u živých dat.

Omezení [scope](#v-rozsahu) umožňuje hledat entity v obou rozsazích najednou. Aby to bylo možné, dotaz musí určit,
ve kterém rozsahu které filtrační omezení platí. K tomu slouží kontejner `inScope`.

<Note type="info">

Při hledání v jediném rozsahu kontejner `inScope` nepotřebujete. Pokud ho přesto použijete, musí odpovídat rozsahu
dotazu. Pokud kontejner `inScope` určuje rozsah `LIVE` a dotaz hledá v rozsahu `ARCHIVED`, databázový stroj
vrátí chybu.

Kontejner `inScope` nelze vnořit do jiného kontejneru `inScope`, který filtruje stejné entity. Při různých
rozsazích by vnitřní podmínky platily jen pro entity v obou rozsazích současně, takové entity však neexistují.
Při stejném rozsahu by byl vnitřní kontejner nadbytečný. Databáze v obou případech dotaz odmítne s chybou.
Umístěte kontejnery vedle sebe. To platí i uvnitř [`referenceHaving`](references.md#reference-having), protože
atributy referencí patří dotazovaným entitám. Kontejner zde omezuje reference entit ve svém rozsahu. Při dotazu
v obou rozsazích odpovídají omezení `referenceHaving` s tělem `inScope(LIVE, ...)` živé entity, které mají
referenci daného názvu splňující podmínky kontejneru, a všechny archivované entity s alespoň jednou referencí
daného názvu. Kontejner, který filtruje jinou entitu ([`entityHaving`](references.md#entity-having),
[`groupHaving`](references.md#group-having), [`hierarchyWithin`](hierarchy.md#hierarchywithin) nebo
[`hierarchyWithinRoot`](hierarchy.md#hierarchywithinroot)), může mít kdekoli mezi potomky vlastní `inScope`,
který omezí rozsah této jiné entity. Takové omezení `inScope` musí uvádět rozsah požadovaný dotazem nebo rozsah
uvedený ve vlastním [`scope`](constant.md#rozsah), pokud ho [`entityHaving`](references.md#entity-having) či
[`groupHaving`](references.md#group-having) určuje. Při dotazu v obou rozsazích pracuje stejně jako na nejvyšší
úrovni. Omezuje jen entity v určeném rozsahu a entity z druhého rozsahu propouští.

Omezení [`scope`](constant.md#rozsah) vybírá rozsahy, ve kterých se hledá na celé úrovni entity. Smí se objevit
**jednou na každé úrovni**, v kořeni filtru nebo pod libovolným řetězcem kontejnerů [`and`](logical.md#and)
vedoucím od kořene. Na této cestě může být i [`or`](logical.md#or) s jediným potomkem. Dvě omezení `scope`
na téže úrovni databáze odmítne, i když jsou totožná. Všechny rozsahy uveďte v jednom `scope(...)` v požadovaném
pořadí. V jeho argumentech můžete stejnou hodnotu opakovat.

Samostatná úroveň entity začíná v [`entityHaving`](references.md#entity-having) nebo
[`groupHaving`](references.md#group-having). Vlastní rozsah těchto omezení určuje, které entity mohou vybrat.
Každý filtr v části s požadavky, včetně filtru [`referenceContent`](../requirements/fetching.md#obsah-referencí),
má vlastní kořen. V kořeni filtru [`facetGroups*`](../requirements/reference.md#konjunkce-skupin-faset) nebo
filtru skupin v [souhrnu referencí](../requirements/reference.md#souhrn-pro-konkrétní-referenci) určuje rozsah,
ve kterých skupinách se hledá, nezávisle na rozsazích dotazu.

Na jedné úrovni nesmí být `scope` uvnitř [`not`](logical.md#not), `or` s více potomky, `inScope`,
[`userFilter`](#uživatelský-filtr) ani jiného kontejneru mimo povolenou cestu z kořene. Určuje rozsahy vyhledávání,
ale entity nefiltruje. Rozsah vyberte v kořeni **téže úrovně** a uvnitř `inScope` ponechte pouze podmínky.
Například `scope(LIVE, ARCHIVED), inScope(LIVE, attributeEquals("code", "a"))` vrátí každou archivovanou
entitu a živé entity s tímto kódem.

Nadřazený kontejner `not`, `or`, `inScope` nebo `userFilter` nemění platnost rozsahu na samostatné vnořené úrovni
`entityHaving` nebo `groupHaving`. S vnořenou podmínkou pracuje jako s celkem. Na úrovni
[`referenceHaving`](references.md#reference-having), [`facetHaving`](references.md#facet-having), hierarchického
filtru, [`includingChildrenHaving`](references.md#including-children-having) ani
[`includingChildrenExcept`](references.md#including-children-except) nelze zvolit rozsah ani pod `and`, protože se
na této úrovni výběr rozsahu nepoužívá. Vnořené omezení `entityHaving` nebo `groupHaving` si vlastní rozsah zvolit může.

Ve dvou filtrech je výběr rozsahu v kořeni povolený, ale rozsah vyhledávání neovlivní. Jde o filtr `node`
v požadavku na hierarchii a filtr `entityHaving` v omezení `segment`. Databáze zkontroluje umístění a jediný výskyt
omezení. Při vyhodnocení použije nadřazený index hierarchie, případně rozsahy aktuálního zpracování.
Kořenové omezení `scope` přitom nepoužije.

</Note>

V archivu ukázkových dat indexujeme jen několik atributů, například `url` a `code`. Reference, hierarchii ani ceny
v archivu neindexujeme. Abychom mohli hledat entity v obou rozsazích a použít odpovídající filtrační omezení,
potřebujeme kontejner `inScope`:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Odlišení filtrů v různých rozsazích](/documentation/user/en/query/filtering/examples/behavioral/archived-entities-filtering.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek výběru entit ve více rozsazích
</NoteTitle>

Výsledek obsahuje dvě entity vybrané podle atributu URL. Entita v živém rozsahu také splňuje
omezení hierarchie a ceny zadaná v kontejneru `inScope`. Jak ukazuje dotaz, pro entitu v archivním rozsahu tato
omezení platit nemusejí.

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

Stejnou úlohu plní obdobné kontejnery `scope` v [omezeních řazení](../ordering/behavioral.md#in-scope)
a [omezeních v části s požadavky](../requirements/behavioral.md#požadavky-v-určitém-rozsahu).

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
        alespoň jedno filtrační omezení, více omezení tvoří logickou konjunkci
    </dd>
</dl>

<LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/UserFilter.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Filter/UserFilter.cs</SourceClass></LS>
funguje stejně jako omezení [`and`](logical.md#and). Zároveň odděluje část filtru, kterou uživatel ovládá přes
uživatelské rozhraní, od zbývající části dotazu s povinnými omezeními výsledné množiny. Při některých výpočtech,
například při výpočtu [souhrnu referencí](../requirements/reference.md#souhrn-referencí)
nebo [histogramu](../requirements/histogram.md), se uživatelská část může měnit. Povinná omezení mimo `userFilter` platí dál.

V následujícím příkladu je omezení [`facetHaving`](references.md#facet-having) uvnitř kontejneru `userFilter`:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad kontejneru uživatelského filtru](/documentation/user/en/query/filtering/examples/behavioral/user-filter.evitaql)

</SourceCodeTabs>

A porovnejme to se situací, kdy kontejner `userFilter` odstraníme:

| Souhrn faset s `facetHaving` v `userFilter`  | Souhrn faset bez `userFilter`               |
|-----------------------------------------------|----------------------------------------------|
| ![Před](../../../en/query/filtering/assets/user-filter-before.png "Before") | ![Po](../../../en/query/filtering/assets/user-filter-after.png "After") |

Na druhém obrázku zůstala v souhrnu faset jediná volba, kterou uživatel vybral. Faseta je v tomto případě
„povinným“ omezením a chová se jako omezení [`referenceHaving`](references.md#reference-having), které se s ostatními
omezeními kombinuje logickou disjunkcí. Produkt může mít jedinou značku a žádná entita tedy neodkazuje současně
na značku *amazon* a na jinou značku. Ostatní volby proto ze souhrnu faset zmizí, protože by vedly k prázdnému výsledku.

### Jak userFilter ovlivňuje predikce

Když dotaz v `require()` požaduje souhrn referencí, histogram nebo cenový histogram, každá predikce odpovídá
na jinou otázku zákazníka a vychází z jiné množiny dat. Omezení, která uživatel vloží do `userFilter`, tvoří tři
nepřekrývající se **skupiny**:

| Skupina omezení            | Omezení                                    | K čemu slouží                                            |
|----------------------------|--------------------------------------------|----------------------------------------------------------|
| **Omezení podle faset**    | `facetHaving`                              | Počet a dopad volby fasety v `referenceSummary`          |
| **Omezení podle intervalů hodnot** | `attributeBetween`, `histogramHaving` | Histogramy atributů a jednotlivých parametrů (referencí) |
| **Omezení podle cenových intervalů** | `priceBetween`                   | Cenový histogram                                         |

Přehled ukazuje, která omezení z `userFilter` se při jednotlivých výpočtech uplatní:

| Výpočet                                           | Omezení podle faset                            | Omezení podle intervalů hodnot | Omezení podle cenových intervalů |
|---------------------------------------------------|:-----------------------------------------------:|:--------------------------:|:------------------------:|
| **Počet pro volbu fasety** (v celé výchozí množině) | vynecháno (stejně jako celý `userFilter`)      | vynecháno                  | vynecháno                |
| **Dopad volby fasety** (změna počtu výsledků)      | zachováno, výběr se simuluje podle pravidel skupiny | zachováno              | zachováno                |
| **Histogram atributu či reference (pro jednotlivé parametry)** | zachováno                         | **vynecháno**              | zachováno                |
| **Cenový histogram**                              | zachováno                                       | zachováno                  | **vynecháno**            |

Rozdíl je záměrný. **Počet pro volbu fasety** odpovídá na otázku „Kolik výsledků má tato volba v této kategorii?“
Jde o stabilní horní mez, proto se celý `userFilter` při výpočtu vynechá. **Dopad volby fasety** odpovídá na otázku
„Co uvidím, když teď vyberu tuto možnost?“ Celý `userFilter` zůstává v platnosti a výběr se simuluje podle pravidel
skupiny. Ve výchozím nastavení přidá volbu přes OR, `facetGroupsExclusivity` stávající výběr nahradí,
`facetGroupsConjunction` přidá volbu přes AND a podobně. Tato pravidla počet nemění, s jedinou výjimkou.
S `facetGroupsNegation` se počítá množina po vyloučení volby, protože právě tento počet má smysl pro přepínač
„Skrýt tuto volbu“. **Výchozí množiny pro histogramy** určují, kde mají být úchyty posuvníku. Berou v úvahu ostatní
omezení zvolená uživatelem a vynechávají omezení z vlastní skupiny. Posuvníky si tak zachovají rozpětí hodnot
i u ostatních omezení stejné skupiny ve všech rozsazích, které histogram pokrývá.

Omezení mimo `userFilter` (kategorie, jazyk a region, měna, rozsah, ceník) vždy platí a určují výchozí množinu.
Při výpočtech lze vynechávat pouze omezení uvnitř `userFilter`.

Proč panel bez těchto pravidel z pohledu zákazníka působí, jako by nefungoval, a co obnáší správné chování cenového
posuvníku, vysvětluje článek
[*Skrytá matematika panelu s fasetovými filtry*](/documentation/blog/en/26-faceted-filter-choreography.md).