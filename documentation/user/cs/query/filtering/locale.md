---
title: Filtrování podle místního nastavení
perex: Řada e-commerce aplikací funguje v různých regionech a spoléhá na lokalizovaná data. Zatímco produktové štítky a popisy jsou jasnými příklady, existuje také několik číselných hodnot, které musí být specifické pro každé místní nastavení kvůli rozdílům mezi metrickým systémem a imperiálními jednotkami. Proto evitaDB nabízí prvotřídní podporu lokalizace ve svých datových strukturách a dotazovacím jazyce.
date: '27.5.2023'
author: Ing. Jan Novotný
proofreading: done
preferredLang: evitaql
translated: 'true'
commit: '1caae07d834ffb048038dae546f90e8a1bb42f2b'
---
## Entity locale equals

```evitaql-syntax
entityLocaleEquals(
    argument:string!
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        povinné [jazykové nastavení](https://en.wikipedia.org/wiki/IETF_language_tag), kterému musí odpovídat všechny
        lokalizované atributy, na které se dotaz odkazuje. Platné jazykové tagy jsou například `en-US` nebo
        `en-GB`, `cs` nebo `cs-CZ`, `de` nebo `de-AT`, `de-CH`, `fr` nebo `fr-CA` atd.
    </dd>
</dl>

Místo jazykového tagu můžete použít <LS to="j">[`Locale`](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Locale.html)</LS><LS to="c">[`CultureInfo`](https://learn.microsoft.com/en-us/dotnet/api/system.globalization.cultureinfo)</LS>,
jak je na dané platformě při práci s lokalizovanými daty obvyklé.

<Note type="question">

<NoteTitle toggles="true">

##### Co je jazykový tag?
</NoteTitle>

Jazykový tag, označovaný také jako locale nebo jazykový identifikátor, je standardizovaný zápis konkrétního jazyka či
jazykového nastavení v počítačových systémech. Umožňuje rozlišovat jazyky, dialekty a regionální varianty.

Nejčastěji používaným formátem pro jazykové tagy je standard [BCP 47](https://www.rfc-editor.org/info/bcp47) (IETF Best
Current Practice 47). BCP 47 definuje syntaxi a sadu pravidel pro sestavování jazykových tagů.

Jazykový tag se obvykle skládá z několika částí (subtagů), které označují různé vlastnosti. Ukážeme si je na
příkladu `en-US`.

1. **Subtag primárního jazyka.** Část *en* označuje angličtinu jako primární jazyk.

2. **Regionální subtag.** Tato volitelná část určuje region nebo zemi spojenou s jazykem. V příkladu označuje *US*
   Spojené státy.

Jazykové tagy mohou obsahovat i další subtagy pro písmo, variantu nebo rozšíření, které umožňují určit jazyk přesněji.

<LS to="g">

V GraphQL API převádíme všechna jazyková nastavení z uložených dat na hodnoty výčtu, aby fungovalo doplňování kódu.
GraphQL v položkách výčtu nepodporuje spojovníky, proto místo nich používáme podtržítka. Jinak je syntaxe stejná.

</LS>

</Note>

Pokud některé filtrační omezení pracuje s lokalizovaným atributem, musíte zadat také `entityLocaleEquals`,
jinak interpret dotazu vrátí chybu. K použití lokalizovaného atributu **musíte** uvést jeho název i jazykový tag.

<Note type="warning">

Na úrovni entity může být více omezení `entityLocaleEquals`, pokud všechna uvádějí stejné jazykové nastavení.
Různá jazyková nastavení na stejné úrovni evitaDB odmítne i v alternativách spojených pomocí `or`.

Potomci `entityHaving`, `groupHaving`, `hierarchyWithin` a `hierarchyWithinRoot` tvoří samostatnou úroveň entity.
Každá úroveň používá vlastní jazykové nastavení, pokud ho zadáte. Jinak převezme nastavení platné na nadřazené úrovni.
Nastavení uvedené jen na vnořené úrovni entity se na hlavní dotaz nevztahuje. Přímí potomci omezení
`referenceHaving` a `facetHaving` používají jazykové nastavení vlastníka i pro lokalizované atributy reference.

Přímí potomci filtru v `referenceContent` používají jazykové nastavení filtru reference, případně přebírají nastavení
vlastníka. Pro těla referencovaných entit a jejich řazení platí nastavení z `entityHaving`, pokud toto omezení není
ve filtru reference vnořené do žádného `or`, `not` ani `inScope`. Jinak platí nastavení filtru reference, a pokud
chybí, nastavení vlastníka. Pro těla skupin se stejně vyhodnocuje úroveň `groupHaving`. Filtr skupiny používá vlastní
nastavení z `groupHaving`. Na úrovni reference tedy může platit `cs` a na vnořené úrovni entity `en`. Také filtry
entit a skupin v souhrnu určují jazykové nastavení pro načtená těla a jejich řazení.

U lokalizovaného atributu musíte jazyk určit. Nemůžete se tedy ptát například *najdi produkt, který se v některém
jazyce jmenuje „šroubovák“*.

</Note>

Filtrování podle jazykového nastavení si vyzkoušíme na kategorii *Vouchers for shareholders* v naší
[ukázkové datové sadě](../../get-started/query-our-dataset.md). V ní jsou produkty, které mají jen anglickou
lokalizaci (*en_US*). Produkty s anglickou lokalizací vyberete tímto dotazem:

<SourceCodeTabs requires="/evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Výpis produktů s anglickou lokalizací](/documentation/user/en/query/filtering/examples/locale/locale.evitaql)

</SourceCodeTabs>

Dotaz vrátí seznam produktů i jejich počet.

<Note type="info">

<NoteTitle toggles="false">

##### Seznam všech produktů s anglickou lokalizací v kategorii
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Seznam všech produktů s anglickou lokalizací](/documentation/user/en/query/filtering/examples/locale/locale.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Seznam všech produktů s anglickou lokalizací](/documentation/user/en/query/filtering/examples/locale/locale.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Seznam všech produktů s anglickou lokalizací](/documentation/user/en/query/filtering/examples/locale/locale.rest.json.md)</MDInclude>

</LS>

Výstup obsahuje dva sloupce, *code* a *name*. Atribut *code* není lokalizovaný, atribut *name* ano. Názvy v odpovědi
jsou proto v angličtině, kterou jsme zadali ve filtru.

Pokud ve filtru použijete `entityLocaleEquals`, všechna vrácená lokalizovaná data (jak
[atributy](../../use/data-model.md#lokalizované-atributy), tak [asociovaná data](../../use/data-model.md#lokalizovaná-asociovaná-data))
budou odpovídat jazykovému nastavení z filtru. Pokud potřebujete data pro jiné jazykové nastavení,
můžete použít požadavek [`dataInLocales`](../requirements/fetching.md#data-v-lokalizacích).

</Note>

Zkusme ale vyhledat produkty s českou lokalizací:

<SourceCodeTabs requires="/evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Výpis produktů s českou lokalizací](/documentation/user/en/query/filtering/examples/locale/locale_missing.evitaql)

</SourceCodeTabs>

Dotaz nevrátí žádný produkt, i když v této kategorii produkty jsou.

<Note type="info">

<NoteTitle toggles="true">

##### Seznam všech produktů s českou lokalizací v kategorii
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Seznam všech produktů s českou lokalizací](/documentation/user/en/query/filtering/examples/locale/locale_missing.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Seznam všech produktů s českou lokalizací](/documentation/user/en/query/filtering/examples/locale/locale_missing.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Seznam všech produktů s českou lokalizací](/documentation/user/en/query/filtering/examples/locale/locale_missing.rest.json.md)</MDInclude>

</LS>

</Note>