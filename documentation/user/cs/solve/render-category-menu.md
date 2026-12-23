---
title: Zobrazit nabídku kategorií
perex: Drtivá většina katalogů zobrazuje položky prostřednictvím hierarchicky uspořádané nabídky kategorií různých typů, obvykle tak, že zobrazuje položky z kategorie, kterou uživatel vybral, a také ze všech podkategorií této kategorie. Protože se jedná o velmi běžný scénář, nabízí evitaDB kompletní sadu výrazných nástrojů pro tuto oblast a zároveň optimalizuje své indexy tak, aby dotazy do hierarchické struktury byly rychlejší než dotazy bez tohoto zaměření.
date: '4.2.2023'
author: Ing. Jan Novotný
proofreading: done
translated: 'true'
commit: ecc9ddd4a929f8020bca123be8bf4b2ed9b635b7
---
Menu je běžný způsob navigace v katalogu. Často zobrazuje kategorie a podkategorie. V této kapitole najdete příklady,
jak menu kategorií vykreslit v běžných situacích. Data pro menu i seznam položek můžete získat jedním požadavkem.
Samostatný požadavek se hodí, pokud menu vykreslujete předem a ukládáte do cache, například u rozsáhlého
[mega menu](#mega-menu). Všechny ukázky v této kapitole se dotazují kolekce `Product` a vracejí údaje pro menu
kategorií. V praxi byste zároveň vypsali i samotné produkty, které ukázky vynechávají.

Ukázkové dotazy produkty nefiltrují. V praxi do dotazu obvykle přidáte omezení podle dostupnosti, ceny či jiných
atributů podle toho, co potřebujete. Tato omezení ovlivní i obsah menu. Kategorie bez vyhovujících produktů z něj
automaticky vypadnou, pokud je v menu neponecháte pomocí [`LEAVE_EMPTY`](../query/requirements/hierarchy.md#hierarchie-reference).

## Mega menu

Mega menu obvykle zobrazuje dvě až tři úrovně kategorií a podkategorií. Často se používá ve velkých e-shopech.
Vypadá například takto:

![Příklad mega menu](../../en/query/requirements/assets/mega-menu.png "Mega-menu example")

Následující příklad ukazuje, jak jedním dotazem získat všechna data pro vykreslení mega menu:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání dat pro dvouúrovňové mega menu](/documentation/user/en/solve/examples/render-category-menu/mega-menu.evitaql)

</SourceCodeTabs>

Dotaz vrátí následující výsledek:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.Hierarchy.referenceHierarchies.categories.megaMenu">[Výsledek pro mega menu](/documentation/user/en/solve/examples/render-category-menu/mega-menu.evitaql.json.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.hierarchy.categories.megaMenu">[Výsledek pro mega menu](/documentation/user/en/solve/examples/render-category-menu/mega-menu.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude sourceVariable="extraResults.hierarchy.categories.megaMenu">[Výsledek pro mega menu](/documentation/user/en/solve/examples/render-category-menu/mega-menu.rest.json.md)</MDInclude>

</LS>

Pokud chcete zobrazit počet produktů v každé kategorii, přidejte do dotazu požadavek na
<LS to="e,j,c,r">[statistiku `QUERIED_ENTITY_COUNT`](../query/requirements/hierarchy.md#statistiky)</LS><LS to="g">[statistiku `queriedEntityCount`](../query/requirements/hierarchy.md#statistiky)</LS>:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání dat pro dvouúrovňové mega menu s počty produktů](/documentation/user/en/solve/examples/render-category-menu/mega-menu-with-product-statistics.evitaql)

</SourceCodeTabs>

<Note type="warning">

<strong>Pozor!</strong> Výpočet statistik v tomto případě pravděpodobně projde všechny produkty v databázi, které
patří do některé z kategorií v hierarchii. To může být náročné, proto výpočet nedoporučujeme spouštět při každém
požadavku. Zvažte, zda mega menu nevykreslit předem a výsledek neuložit do cache. Můžete také využít cache v evitaDB
a ověřit, že je zapnutá a správně nastavená. Pokud se požadavek na mega menu často opakuje, vyplatí se kvůli
náročnému výpočtu ukládat výsledek do cache.

</Note>

Výsledky nyní také obsahují počet produktů odpovídajících filtru v každé z kategorií:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.Hierarchy.referenceHierarchies.categories.megaMenu">[Výsledek pro mega menu](/documentation/user/en/solve/examples/render-category-menu/mega-menu-with-product-statistics.evitaql.json.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.hierarchy.categories.megaMenu">[Výsledek pro mega menu](/documentation/user/en/solve/examples/render-category-menu/mega-menu-with-product-statistics.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude sourceVariable="extraResults.hierarchy.categories.megaMenu">[Výsledek pro mega menu](/documentation/user/en/solve/examples/render-category-menu/mega-menu-with-product-statistics.rest.json.md)</MDInclude>

</LS>

## Dynamické rozbalovací menu

Další běžnou variantou je dynamické rozbalovací menu. Podobá se mega menu a obvykle se používá v administračních
rozhraních. Na obrázku vidíte, jak může vypadat:

![Příklad dynamického rozbalovacího menu](../../en/query/requirements/assets/dynamic-tree.png "Dynamic collapsible menu example")

Menu zobrazuje jedinou úroveň kategorií a každou z nich může uživatel podle potřeby rozbalit. Pro vykreslení stačí
jednoduchý dotaz s požadavkem na
<LS to="e,j,c,r">[statistiku `CHILDREN_COUNT`](../query/requirements/hierarchy.md#statistiky)</LS><LS to="g">[statistiku `childrenCount`](../query/requirements/hierarchy.md#statistiky)</LS>:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání dat pro dynamické rozbalovací menu](/documentation/user/en/solve/examples/render-category-menu/dynamic-collapsible-menu.evitaql)

</SourceCodeTabs>

Ve výsledku najdete počet podkategorií každé kategorie. Díky tomu můžete vedle názvu zobrazit znaménko plus,
kterým uživatel kategorii rozbalí:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.Hierarchy.referenceHierarchies.categories.dynamicMenu">[Výsledek pro horní úroveň dynamického menu](/documentation/user/en/solve/examples/render-category-menu/dynamic-collapsible-menu.evitaql.json.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.hierarchy.categories.dynamicMenu">[Výsledek pro horní úroveň dynamického menu](/documentation/user/en/solve/examples/render-category-menu/dynamic-collapsible-menu.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude sourceVariable="extraResults.hierarchy.categories.dynamicMenu">[Výsledek pro horní úroveň dynamického menu](/documentation/user/en/solve/examples/render-category-menu/dynamic-collapsible-menu.rest.json.md)</MDInclude>

</LS>

Když uživatel kategorii rozbalí, můžete její podkategorie načíst podobným dotazem:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání dat pro vnořené kategorie v dynamickém menu](/documentation/user/en/solve/examples/render-category-menu/dynamic-collapsible-menu-sub-category.evitaql)

</SourceCodeTabs>

Všimněte si, že filtr požadavku na výpočet části hierarchie používá primární klíč nadřazené kategorie.
Místo <LS to="e,j,c">`stop(level(1))`</LS><LS to="g,r">`stopAt: { level: 1 }`</LS> dotaz používá
<LS to="e,j,c">`stop(distance(1))`</LS><LS to="g,r">`stopAt: { distance: 1 }`</LS>. Nadřazená kategorie může ležet
na různých úrovních stromu. Vzdálenost se počítá od nadřazeného uzlu, takže hloubku načtení můžete zadat stejně
pro jakoukoli nadřazenou kategorii. Výsledek má stejnou strukturu jako výpis kořenových kategorií:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.Hierarchy.referenceHierarchies.categories.dynamicMenuSubcategories">[Výsledek pro vnořené kategorie v dynamickém menu](/documentation/user/en/solve/examples/render-category-menu/dynamic-collapsible-menu-sub-category.evitaql.json.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.hierarchy.categories.dynamicMenuSubcategories">[Výsledek pro vnořené kategorie v dynamickém menu](/documentation/user/en/solve/examples/render-category-menu/dynamic-collapsible-menu-sub-category.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude sourceVariable="extraResults.hierarchy.categories.dynamicMenuSubcategories">[Výsledek pro vnořené kategorie v dynamickém menu](/documentation/user/en/solve/examples/render-category-menu/dynamic-collapsible-menu-sub-category.rest.json.md)</MDInclude>

</LS>

## Výpis podkategorií

Nad seznamem produktů se často zobrazuje několik zvýrazněných podkategorií aktuální kategorie. Podobné výpisy
najdete na mnoha webech:

![Příklad výpisu podkategorií](../../en/query/requirements/assets/category-listing.png "Sub-categories listing example")

Následujícím dotazem získáte takový seznam pro kteroukoli ze zobrazených kategorií:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání dat pro výpis podkategorií](/documentation/user/en/solve/examples/render-category-menu/sub-categories-listing.evitaql)

</SourceCodeTabs>

Díky požadavku [`children`](../query/requirements/hierarchy.md#potomci) dotaz vrátí správný výsledek i po změně
kategorie ve filtru `hierarchyWithin`. Výsledek vždy obsahuje kategorii zadanou ve filtru a jednu úroveň jejích
podkategorií:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.Hierarchy.referenceHierarchies.categories.subcategories">[Výsledek pro výpis podkategorií](/documentation/user/en/solve/examples/render-category-menu/sub-categories-listing.evitaql.json.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.hierarchy.categories.subcategories">[Výsledek pro výpis podkategorií](/documentation/user/en/solve/examples/render-category-menu/sub-categories-listing.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude sourceVariable="extraResults.hierarchy.categories.subcategories">[Výsledek pro výpis podkategorií](/documentation/user/en/solve/examples/render-category-menu/sub-categories-listing.rest.json.md)</MDInclude>

</LS>

## Hybridní menu

Poslední ukázka představuje hybridní menu. Často má podobu svislého menu, které zobrazuje kořenové kategorie,
rozbalenou větev vedoucí k vybrané kategorii a její sourozenecké kategorie. Vypadá například takto:

![Příklad hybridního menu](../../en/query/requirements/assets/hybrid-menu.png "Hybrid menu example")

Hybridní menu sestavíte ze tří výsledků. V `topLevel` najdete kořenové kategorie, v `siblings` sourozenecké
kategorie vybrané kategorie a v `parents` její nadřazené kategorie. Z těchto tří výsledků můžete menu snadno vykreslit:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání dat pro hybridní menu](/documentation/user/en/solve/examples/render-category-menu/hybrid-menu.evitaql)

</SourceCodeTabs>

Výsledkem budou kategorie na kořenové úrovni a sourozenecké kategorie aktuálně vybrané kategorie:

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.Hierarchy.referenceHierarchies.categories">[Výsledek pro hybridní menu](/documentation/user/en/solve/examples/render-category-menu/hybrid-menu.evitaql.json.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.hierarchy.categories">[Výsledek pro hybridní menu](/documentation/user/en/solve/examples/render-category-menu/hybrid-menu.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude sourceVariable="extraResults.hierarchy.categories">[Výsledek pro hybridní menu](/documentation/user/en/solve/examples/render-category-menu/hybrid-menu.rest.json.md)</MDInclude>

</LS>

## Skrývání částí stromu kategorií

Možná jste si v obchodě někdy všimli regálů schovaných za závěsem, za kterým se chystá nová prodejní plocha se
speciální nabídkou. Podobně mají v katalogu k rozpracovaným sekcím často přístup jen lidé, kteří je chystají.
V ukázkové datové sadě může atribut `status` nabývat hodnot `ACTIVE` nebo `PRIVATE`. Hodnota `ACTIVE` znamená,
že kategorie ještě není připravená pro veřejnost. Návštěvníci ji proto nemají v menu vidět ani do ní mít přístup.
Produkty i data pro menu můžete pro návštěvníky získat následujícím dotazem:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání dat pro menu bez neveřejných kategorií](/documentation/user/en/solve/examples/render-category-menu/excluding-private-categories.evitaql)

</SourceCodeTabs>

Podobně můžete pracovat i s dočasnými nabídkami. Představte si, že v kategorii *Příslušenství* chcete předem nachystat
sekci *„Vánoční elektronika“*, třeba s LED osvětlením na stromeček a pyrotechnikou. Pokud entitě kategorie přidáte
atribut `validity` typu `DateTimeRange` a omezíte jeho hodnotu na období Vánoc, jako jsme to udělali v ukázkové
datové sadě, můžete použít následující dotaz:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání dat pro menu bez kategorií s prošlou platností](/documentation/user/en/solve/examples/render-category-menu/excluding-expired-categories.evitaql)

</SourceCodeTabs>

Dotaz vypíše všechny produkty v kategorii `accessories`, které patří do kategorie bez nastavené platnosti nebo
do kategorie, jejíž rozsah platnosti zahrnuje aktuální okamžik. Všimněte si, že kategorie *„Vánoční elektronika“*
ve výsledku chybí, protože právě není platná. Pokud dotaz upravíte a zadáte čas z období Vánoc, kategorie se
ve výsledku objeví:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Získání dat pro menu v období Vánoc](/documentation/user/en/solve/examples/render-category-menu/excluding-expired-categories-at-correct-time.evitaql)

</SourceCodeTabs>

<Note type="info">

Některé položky patří do více kategorií. Žvýkačky v obchodě najdete v oddělení s *cukrovinkami* i u pokladen mezi
výrobky, které si můžete prohlédnout před zaplacením. Když obchod kvůli rekonstrukci oddělení cukrovinek uzavře,
žvýkačky si pořád můžete koupit u pokladny. Stejně funguje evitaDB. Pokud na produkt odkazuje alespoň jedna
kategorie ve viditelné části stromu, produkt se objeví ve výsledcích vyhledávání.

</Note>