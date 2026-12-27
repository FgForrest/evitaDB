---
title: Směrování
perex: Směrování v e-commerce katalozích je složitý problém. Hraje klíčovou roli v SEO a uživatelské zkušenosti a URL adresy jsou obvykle odvozeny z názvů entit bez jakýchkoli dalších informací s významnou strukturou. Ať už se nám jako vývojářům líbí nebo ne, obchodní požadavky určují pravidla a my je musíme dodržovat. V tomto článku se podíváme na některé přístupy k řešení problémů se směrováním v e-commerce katalozích.
date: '4.2.2024'
author: Ing. Jan Novotný
proofreading: done
translated: 'true'
commit: ecc9ddd4a929f8020bca123be8bf4b2ed9b635b7
---
U entit dostupných přes URL předpokládáme atribut typu [String](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/String.html)
s úplnou absolutní nebo relativní URL. Dobře si rozmyslete, kterou variantu zvolíte. Když do databáze uložíte
absolutní URL, hůř se vám stejný záznam použije v různých prostředích (produkčním, testovacím a vývojovém), pokud
mají různá doménová jména. Obecně doporučujeme ukládat do databáze relativní URL bez protokolu a domény a úplné
absolutní URL sestavovat až v aplikaci.

## Jedinečnost URL

Podle [standardu URL](https://en.wikipedia.org/wiki/URL) je URL jedinečný identifikátor zdroje. Atribut URL by proto
měl být v databázi označený jako jedinečný. Protože pracujeme s více typy entit, nejspíš budeme potřebovat atribut URL
definovaný pro celý katalog, aby ho mohla používat každá entita. Atribut označíme buď jako `UNIQUE_WITHIN_CATALOG`,
nebo jako `UNIQUE_WITHIN_CATALOG_LOCALE` podle toho, zda je katalog vícejazyčný a zda URL obsahuje i lokalizaci.
V praxi jsme se setkali se dvěma variantami:

1. lokalizace je zakódována v relativní části URL, např. `/en/product-name` nebo `/cs/product-name`
2. lokalizace je zakódována v doménové části URL, např. `https://example.com/product-name` nebo `https://example.cz/product-name`

V první variantě můžeme použít `UNIQUE_WITHIN_CATALOG`, protože relativní URL jsou jedinečné napříč všemi
lokalizacemi. Ve druhé variantě musíme použít `UNIQUE_WITHIN_CATALOG_LOCALE`, protože se stejná relativní URL může
objevit ve více lokalizacích. Když podle ní hledáme entitu, musíme uvést i lokalizaci odvozenou z názvu domény.

Pokud je atribut jedinečný, entitu snadno najdeme podle jeho hodnoty. Následující dotaz vrátí entitu podle kódu,
který je jedinečný v rámci kolekce:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání produktu podle jedinečného atributu](/documentation/user/en/solve/examples/routing/get-by-unique-attribute.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek dotazu na entitu podle jedinečného atributu
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Výsledek pro jedinečný atribut](/documentation/user/en/solve/examples/routing/get-by-unique-attribute.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Výsledek pro jedinečný atribut](/documentation/user/en/solve/examples/routing/get-by-unique-attribute.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Výsledek pro jedinečný atribut](/documentation/user/en/solve/examples/routing/get-by-unique-attribute.rest.json.md)</MDInclude>

</LS>

</Note>

Při hledání entity podle kódu musíme uvést název kolekce. Pokud je URL jedinečná v celém katalogu, můžeme podle ní
entitu najít i bez názvu kolekce:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly ignoreTest>

[Získání produktu podle globálně jedinečného atributu](/documentation/user/en/solve/examples/routing/get-by-globally-unique-attribute.evitaql)

</SourceCodeTabs>

<Note type="warning">

Na ukázkových datech evitaDB dotaz selže. Atribut URL má nastavenou jedinečnost `UNIQUE_WITHIN_CATALOG_LOCALE`, a proto
musíte při hledání podle URL uvést i lokalizaci, jak ukazuje následující příklad. Pokud atribut používá
`UNIQUE_WITHIN_CATALOG`, dotaz funguje i bez lokalizace.

</Note>

Pokud je URL jedinečná pouze v rámci lokalizace, je potřeba také zadat <LS to="e,j,c">omezení `entityLocaleEquals`</LS><LS to="g,r">parametr `locale`</LS>:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání produktu podle globálně jedinečného lokalizovaného atributu](/documentation/user/en/solve/examples/routing/get-by-globally-unique-locale-specific-attribute.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek dotazu na entitu podle globálně jedinečného lokalizovaného atributu
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Výsledek pro lokalizovaný globálně jedinečný atribut](/documentation/user/en/solve/examples/routing/get-by-globally-unique-locale-specific-attribute.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Výsledek pro lokalizovaný globálně jedinečný atribut](/documentation/user/en/solve/examples/routing/get-by-globally-unique-locale-specific-attribute.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Výsledek pro lokalizovaný globálně jedinečný atribut](/documentation/user/en/solve/examples/routing/get-by-globally-unique-locale-specific-attribute.rest.json.md)</MDInclude>

</LS>

</Note>

## Načítání entit neznámého typu podle URL

Před načtením entity z databáze neznáme její typ, a tedy ani to, která data (atributy, asociovaná data atd.)
máme načíst. Možnosti se liší podle toho, který protokol evitaDB používáte.

<LS to="e,j,c">

V čistém evitaQL můžete použít „zástupný znak“ a načíst všechna dostupná data nebo přesně určit, která data (atributy,
asociovaná data atd.) chcete načíst. Při hledání entity podle globálně jedinečného atributu parser dotazu neověřuje,
zda požadované atributy existují ve schématu. Dotaz vrátí jen data, která pro nalezenou entitu existují.

<Note type="warning">

Pozor, u tohoto typu dotazu vás validátor neupozorní ani na atribut, který nikde neexistuje.

</Note>

Následující dotaz kombinuje data specifická pro kolekce `Product` a `Category`. Pro žádnou z kolekcí nemusí sám o sobě
dávat smysl, při vyhledávání podle globálně jedinečného atributu ale funguje:

</LS>
<LS to="g">

V GraphQL nelze načíst všechna dostupná data pomocí „zástupného znaku“. Pro každý typ entity ale můžete přesně určit,
která data (atributy, asociovaná data atd.) chcete načíst, pomocí
[inline fragmentů](https://graphql.org/learn/queries/#inline-fragments).

Ukázkový dotaz kombinuje data specifická pro kolekce `Product` a `Category`, aby pro každý typ entity vrátil jiná data:

</LS>
<LS to="r">

V REST můžete použít „zástupný znak“ pro všechna dostupná data nebo zvlášť pro každou část entity, kterou chcete načíst
(atributy, asociovaná data atd.). U tohoto typu dotazu zatím v REST nemůžete vybírat jednotlivé položky. Pokud
potřebujete podrobnosti, obvykle budete muset po zjištění typu entity poslat další dotaz.

Ukázkový dotaz si vyžádá všechna data z kolekcí `Product` a `Category` a pro každý typ entity vrátí jiná data:

</LS>

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Načtení produktu včetně dat podle globálně jedinečného lokalizovaného atributu](/documentation/user/en/solve/examples/routing/get-product-with-data.evitaql)
</SourceCodeTabs>

<LS to="e,j,c">

Všimněte si, že dotaz požaduje atribut `level`, který ve schématu entity `Product` chybí. Kdybychom uvedli název
kolekce, dotaz by selhal. Bez něj dotaz projde a atribut se ve výsledku neobjeví. Totéž platí pro požadavek
`hierarchyContent`, protože entita `Product` není hierarchická. Podívejte se na výsledek dotazu:

</LS>
<LS to="g">

Pokud URL patří entitě typu `Product`, dotaz vrátí atributy `code`, `available` a `brandCode`.
Pro entitu typu `Category` vrátí atribut `level`. Příprava dotazu dá víc práce, ale získáte správná data, i když
typ entity předem neznáte a jednotlivé typy mají zcela odlišnou strukturu.

<Note type="info">

<NoteTitle toggles="true">

##### Jak v praxi zjednodušit výčet fragmentů
</NoteTitle>

Alternativní fragmenty obvykle nemusíte definovat pro všechny typy entit. Například atribut `url` obvykle najdete
jen u několika typů, třeba `Product`, `Category` a `Brand`. Pokud se `url` používá jen u těchto tří typů,
stačí pro ně definovat fragmenty.

I když ve vaší aplikaci tento příklad zrovna neplatí, zkuste ve svých datech najít obdobnou pravidelnost, která vám
dotazy zjednoduší.

</Note>

Server GraphQL pak sám vybere správný fragment podle typu entity. Podívejte se na výsledek dotazu:

</LS>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek dotazu na produkt podle globálně jedinečného atributu s načtením dat
</NoteTitle>

<LS to="e,j,c">
<MDInclude>[Výsledek dotazu na produkt podle globálně jedinečného atributu s načtením dat](/documentation/user/en/solve/examples/routing/get-product-with-data.evitaql.md)</MDInclude>
</LS>
<LS to="g">
<MDInclude>[Výsledek dotazu na produkt podle globálně jedinečného atributu s načtením dat](/documentation/user/en/solve/examples/routing/get-product-with-data.graphql.json.md)</MDInclude>
</LS>
<LS to="r">
<MDInclude>[Výsledek dotazu na produkt podle globálně jedinečného atributu s načtením dat](/documentation/user/en/solve/examples/routing/get-product-with-data.rest.json.md)</MDInclude>
</LS>

</Note>

V odpovědi najdete všechna data, která odpovídají schématu entity `Product`. Ostatní požadavky dotaz pomine.
Nyní se podívejme na stejný dotaz, ale pro URL entity `Category`:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání kategorie s daty podle globálně jedinečného lokalizovaného atributu](/documentation/user/en/solve/examples/routing/get-category-with-data.evitaql)
</SourceCodeTabs>

Ve výsledku najdete atribut `level` a údaje o `parent`. Pro entitu `product` tyto údaje nemají význam, pro entitu
`category` ano:

<Note type="info">

<NoteTitle toggles="true">

##### Výsledek dotazu na kategorii podle globálně jedinečného atributu s načtením dat
</NoteTitle>

<LS to="e,j,c">
<MDInclude>[Výsledek dotazu na kategorii podle globálně jedinečného atributu s načtením dat](/documentation/user/en/solve/examples/routing/get-category-with-data.evitaql.md)</MDInclude>
</LS>
<LS to="g">
<MDInclude>[Výsledek dotazu na kategorii podle globálně jedinečného atributu s načtením dat](/documentation/user/en/solve/examples/routing/get-category-with-data.graphql.json.md)</MDInclude>
</LS>
<LS to="r">
<MDInclude>[Výsledek dotazu na kategorii podle globálně jedinečného atributu s načtením dat](/documentation/user/en/solve/examples/routing/get-category-with-data.rest.json.md)</MDInclude>
</LS>

</Note>

<LS to="g">

Někdy potřebujete načíst jen data společná všem typům entit, například primární klíč, typ nebo společné atributy.
V takovém případě nemusíte definovat fragmenty pro každý typ entity a
[můžete použít pole přímo na generickém objektu entity](../use/api/query-data.md#getentity-dotaz).

</LS>

<LS to="e,j,c,r">

evitaDB se snaží omezit počet výměn mezi klientem a serverem. V tomto případě ale nejspíš budete muset po zjištění
typu entity poslat další dotaz, pokud potřebujete podrobná data.

</LS>