---
title: Filtrování podle hierarchie
perex: Filtrování podle hierarchie vám umožňuje dotazovat se na stromové struktury nebo položky, které odkazují na uzel v této struktuře. V e-commerce projektech je hierarchická struktura reprezentována stromem kategorií a položky, které na něj odkazují, jsou obvykle produkty nebo nějaký druh „inventáře“. Tato funkce úzce souvisí s procházením menu a výpisem položek relevantních pro aktuálně zobrazenou kategorii.
date: '5.5.2023'
author: Ing. Jan Novotný
proofreading: done
preferredLang: evitaql
translated: 'true'
commit: ecc9ddd4a929f8020bca123be8bf4b2ed9b635b7
---
Filtrování podle hierarchie lze použít pouze na entity [označené jako hierarchické](../../use/data-model.md#hierarchické-umístění)
nebo na entity, které na ně [odkazují](../../use/data-model.md#reference). Můžete tak vyhledat všechny přímé či nepřímé
potomky daného uzlu nebo entity, které přímo či nepřímo souvisejí s daným uzlem nebo jeho potomky. Z vyhodnocení dotazu
můžete také vynechat celé části stromu. To se hodí, když chcete část obchodu třeba dočasně skrýt před některými
zákazníky.

Dotaz může kromě filtru obsahovat i [rozšíření požadavků](../requirements/hierarchy.md). Ta připraví data pro vykreslení
statického nebo dynamického menu odpovídajícího části hierarchie vybrané v dotazu.

**K čemu se omezení pro práci s hierarchií běžně používají**

- [výpis produktů v kategorii](../../solve/render-products-in-category.md)
- [vykreslení menu kategorií](../../solve/render-category-menu.md)
- [výpis kategorií pro produkty konkrétní značky](../../solve/render-products-in-brand.md)

<Note type="warning">
Omezení `hierarchyWithin` a `hierarchyRoot` se v celém dotazu smějí dohromady objevit nejvýše jednou.
</Note>

## hierarchyWithin

Omezení <LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/HierarchyWithin.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Filter/HierarchyWithin.cs</SourceClass> </LS>
omezí hledání na entity v podstromu, jehož kořen určuje první argument omezení. Typickou hierarchickou entitou
v e-commerce je *kategorie*, kterou používáme ve všech příkladech. V této kapitole budeme pracovat s kategorií
*Příslušenství* z našich [ukázkových dat](../../get-started/query-our-dataset.md). Má tuto strukturu:

![Strom kategorie Příslušenství](../../../en/query/filtering/assets/accessories-category-listing.png "Accessories category listing")

### Filtrování hierarchických entit

```evitaql-syntax
hierarchyWithin(
    filterConstraint:any!,
    filterConstraint:(directRelation|having|excluding|excludingRoot)*
)
```

<dl>
    <dt>filterConstraint:any!</dt>
    <dd>
        jedno povinné omezení, které určuje **jeden nebo více** uzlů sloužících jako kořeny pro vyhodnocení filtru.
        Pokud potřebujete více omezení, seskupte je pomocí [AND](../logical.md#and) nebo [OR](../logical.md#or)
    </dd>
    <dt>filterConstraint:(directRelation|having|excluding|excludingRoot)*</dt>
    <dd>
        volitelná omezení zužují rozsah hierarchie. Můžete použít libovolnou kombinaci nebo je všechna vynechat:
        <ul>
            <li>[directRelation](#directrelation)</li>
            <li>[having](#having)</li>
            <li>[excluding](#excluding)</li>
            <li>[excludingRoot](#excludingroot)</li>
        </ul>
    </dd>
</dl>

Nejjednodušším případem je filtrování samotných hierarchických entit.

Všechny podkategorie kategorie *Příslušenství* vypíšete tímto dotazem:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Výpis kategorií včetně nepřímých potomků](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-self-simple.evitaql)

</SourceCodeTabs>

Dotaz by měl vrátit o něco více než jednu stránku kategorií.

<Note type="info">

<NoteTitle toggles="true">

##### Seznam všech podkategorií kategorie *Příslušenství*
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Příklad hierarchie s jedním kořenem](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-self-simple.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Příklad hierarchie s jedním kořenem](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-self-simple.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Příklad hierarchie s jedním kořenem](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-self-simple.rest.json.md)</MDInclude>

</LS>

</Note>

První argument určuje, že filtr cílí na atributy entity `Category`. V příkladu filtrujeme podle unikátního
atributu `code` pomocí [attributeEquals](comparable.md#shoda-hodnoty-atributu). Kategorii můžete vybrat také podle
lokalizovaného atributu `url`. V tom případě zadejte jazyk omezením [entityLocaleEquals](locale.md#entity-locale-equals).
Další možností je předat primární klíč kategorie omezení
[entityPrimaryKeyInSet](constant.md#primární-klíč-entity-v-množině).

<Note type="info">

<NoteTitle toggles="true">

##### Může filtr vybrat více kořenových uzlů?

</NoteTitle>

Ano, i když jde o okrajový případ. Podívejte se na tento dotaz:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Výpis pro více kategorií](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-self-multi.evitaql)

</SourceCodeTabs>

Dotaz vrátí kategorie *Bezdrátová sluchátka* a *Drátová sluchátka* i všechny jejich podkategorie:

<LS to="e,j,c">

<MDInclude>[Příklad hierarchie s více kořeny](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-self-multi.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Příklad hierarchie s více kořeny](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-self-multi.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Příklad hierarchie s více kořeny](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-self-multi.rest.json.md)</MDInclude>

</LS>

![Strom kategorie Příslušenství s více vybranými uzly](../../../en/query/filtering/assets/accessories-category-listing-multi.png "Accessories category listing")

</Note>

### Referencovaná entita

```evitaql-syntax
hierarchyWithin(
    argument:string!,
    filterConstraint:any!,
    filterConstraint:(directRelation|having|excluding|excludingRoot)*
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        povinný název [schématu reference](../../use/schema.md#reference), kterou dotazovaná entita odkazuje na
        hierarchický typ entity. Různé reference mohou odkazovat na různé hierarchické entity. Na stejnou entitu
        může vést i několik referencí s různým významem. Proto se zadává název reference místo cílového typu entity
    </dd>
    <dt>filterConstraint:any!</dt>
    <dd>
        jedno povinné omezení, které určuje **jeden nebo více** uzlů sloužících jako kořeny pro vyhodnocení filtru.
        Pokud potřebujete více omezení, seskupte je pomocí [AND](../logical.md#and) nebo [OR](../logical.md#or)
    </dd>
    <dt>filterConstraint:(directRelation|having|excluding|excludingRoot)*</dt>
    <dd>
        volitelná omezení zužují rozsah hierarchie. Můžete použít libovolnou kombinaci nebo je všechna vynechat:
        <ul>
            <li>[directRelation](#directrelation)</li>
            <li>[having](#having)</li>
            <li>[excluding](#excluding)</li>
            <li>[excludingRoot](#excludingroot)</li>
        </ul>
    </dd>
</dl>

Omezení `hierarchyWithin` lze použít také pro entity, které přímo odkazují na hierarchický typ entity.
V e-commerce jde nejčastěji o produkt přiřazený do jedné nebo více kategorií. Všechny produkty v kategorii
*Příslušenství* z našich [ukázkových dat](../../get-started/query-our-dataset.md) vypíšete tímto dotazem:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Výpis produktů z kategorie *Příslušenství*](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-reference-simple.evitaql)

</SourceCodeTabs>

Produkty přiřazené do dvou nebo více podkategorií kategorie *Příslušenství* se ve výsledku objeví jen jednou, což vás
může překvapit, pokud jste zvyklí na SQL.

Dotaz vrací první z celkem 26 stránek výsledků.

<Note type="info">

<NoteTitle toggles="true">

##### Seznam všech produktů v kategorii *Příslušenství* nebo jejích podkategoriích

</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Výpis produktů z kategorie *Příslušenství*](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-reference-simple.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Výpis produktů z kategorie *Příslušenství*](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-reference-simple.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Výpis produktů z kategorie *Příslušenství*](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-reference-simple.rest.json.md)</MDInclude>

</LS>

</Note>

Filtr kategorie vyhodnocuje podmínku na referencované entitě, tedy nad atributy a referencemi kategorie.
Zatím nelze zadat podmínku pro samotnou referenci z produktu na kategorii. Doplnění této možnosti řeší
[úloha #105](https://github.com/FgForrest/evitaDB/issues/105).

## hierarchyWithinRoot

Omezení <LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/HierarchyWithinRoot.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Filter/HierarchyWithinRoot.cs</SourceClass></LS>
omezí hledání na entity v celém stromu. Typickou hierarchickou entitou v e-commerce je *kategorie*, kterou používáme
ve všech příkladech.

Jediný rozdíl oproti [omezení hierarchyWithin](#hierarchywithin) spočívá v tom, že kořenový uzel nezadáváte.
V evitaDB může mít hierarchie více kořenových uzlů. Nad všemi těmito uzly (jejichž vlastnost `parent` zůstává `NULL`)
si představte neviditelný „virtuální“ kořen, na který toto omezení cílí.

![Výpis kořenových kategorií](../../../en/query/filtering/assets/category-listing.png "Root categories listing")

### Filtrování hierarchických entit

```evitaql-syntax
hierarchyWithinRoot(
    filterConstraint:(directRelation|having|excluding)*
)
```

<dl>
    <dt>filterConstraint:(directRelation|having|excluding)*</dt>
    <dd>
        volitelná omezení zužují rozsah hierarchie. Můžete použít libovolnou kombinaci nebo je všechna vynechat:
        <ul>
            <li>[directRelation](#directrelation)</li>
            <li>[having](#having)</li>
            <li>[excluding](#excluding)</li>
        </ul>
    </dd>
</dl>

Omezení `hierarchyWithinRoot` nad kolekcí `Category` vrátí všechny kategorie kromě těch, které odkazují na neexistující
rodičovský uzel. Těmto [osiřelým uzlům](../../use/schema.md#osiřelé-uzly-hierarchie) neodpovídá žádný dotaz na hierarchii.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Výpis kategorií](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-root-simple.evitaql)

</SourceCodeTabs>

Dotaz vrací první ze dvou stránek výsledků.

<Note type="info">

<NoteTitle toggles="true">

##### Seznam všech kategorií ve stromu hierarchie

</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Výpis kategorií](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-root-simple.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Výpis kategorií](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-root-simple.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Výpis kategorií](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-root-simple.rest.json.md)</MDInclude>

</LS>

</Note>

### Referencovaná entita

```evitaql-syntax
hierarchyWithinRoot(
    argument:string!,
    filterConstraint:(having|excluding)*
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        povinný název [schématu reference](../../use/schema.md#reference), kterou dotazovaná entita odkazuje na
        hierarchický typ entity. Různé reference mohou odkazovat na různé hierarchické entity. Na stejnou entitu
        může vést i několik referencí s různým významem. Proto se zadává název reference místo cílového typu entity
    </dd>
    <dt>filterConstraint:(having|excluding)*</dt>
    <dd>
        volitelná omezení zužují rozsah hierarchie. Můžete použít libovolnou kombinaci nebo je všechna vynechat:
        <ul>
            <li>[directRelation](#directrelation)</li>
            <li>[having](#having)</li>
            <li>[excluding](#excluding)</li>
        </ul>
    </dd>
</dl>

Omezení `hierarchyWithinRoot` lze použít také pro entity, které přímo odkazují na hierarchický typ entity.
V e-commerce jde nejčastěji o produkt přiřazený do jedné nebo více kategorií. Všechny produkty, které v našich
[ukázkových datech](../../get-started/query-our-dataset.md) patří do některé z kategorií, vypíšete tímto dotazem:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Výpis produktů přiřazených do některé z kategorií](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-root-reference-simple.evitaql)

</SourceCodeTabs>

Produkty přiřazené jen do jedné [osiřelé kategorie](../../use/schema.md#osiřelé-uzly-hierarchie) ve výsledku chybí.
Produkty přiřazené do dvou nebo více kategorií se ve výsledku objeví jen jednou, což vás může překvapit, pokud jste
zvyklí na SQL.

Dotaz vrací první z celkem 212 stránek výsledků:

<Note type="info">

<NoteTitle toggles="true">

##### Seznam všech produktů přiřazených do jakékoli kategorie ve stromu hierarchie

</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Výpis produktů přiřazených do některé z kategorií](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-root-reference-simple.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Výpis produktů přiřazených do některé z kategorií](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-root-reference-simple.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Výpis produktů přiřazených do některé z kategorií](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-root-reference-simple.rest.json.md)</MDInclude>

</LS>

</Note>

## directRelation

Omezení <LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/HierarchyDirectRelation.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Filter/HierarchyDirectRelation.cs</SourceClass></LS>
lze použít jen uvnitř `hierarchyWithin` nebo `hierarchyWithinRoot`, protože mění jejich výchozí chování.
Hierarchický filtr běžně zahrne samotný rodičovský uzel a všechny jeho potomky, případně entity, které s těmito uzly
souvisejí přímo či nepřímo. S omezením `directRelation` filtr vrátí jen přímé potomky nebo entity, které odkazují
přímo na rodičovský uzel.

```evitaql-syntax
directRelation()
```

### Filtrování hierarchických entit

Při filtrování hierarchických entit vrátí `directRelation` jen přímé potomky vybraného rodičovského uzlu.
U omezení `hierarchyWithinRoot` je rodičem neviditelný „virtuální“ kořen, takže výsledek obsahuje jen kategorie
nejvyšší úrovně.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Výpis kategorií nejvyšší úrovně](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-self-top-categories.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Seznam všech kořenových kategorií v hierarchii

</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Výpis kategorií nejvyšší úrovně](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-self-top-categories.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Výpis kategorií nejvyšší úrovně](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-self-top-categories.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Výpis kategorií nejvyšší úrovně](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-self-top-categories.rest.json.md)</MDInclude>

</LS>

</Note>

U `hierarchyWithin` výsledek obsahuje přímé podkategorie vybrané kategorie či kategorií.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Výpis přímých podkategorií kategorie *Příslušenství*](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-self-direct-categories.evitaql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Seznam všech přímých podkategorií kategorie *Příslušenství*
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Výpis přímých podkategorií kategorie *Příslušenství*](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-self-direct-categories.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Výpis přímých podkategorií kategorie *Příslušenství*](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-self-direct-categories.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Výpis přímých podkategorií kategorie *Příslušenství*](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-self-direct-categories.rest.json.md)</MDInclude>

</LS>

</Note>

### Referencovaná entita

Pokud filtrujete nehierarchické entity, které odkazují na hierarchické (typicky produkty přiřazené do kategorií),
lze toto omezení použít jen uvnitř `hierarchyWithin`.

Uvnitř `hierarchyWithinRoot` nemá omezení `directRelation` smysl, protože žádná entita nemůže odkazovat přímo
na „virtuální“ kořen.

Můžeme tedy vypsat jen produkty přiřazené přímo do konkrétní kategorie. Zkusme vypsat produkty přiřazené přímo
do kategorie *Příslušenství*:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Produkty přiřazené přímo do kategorie *Příslušenství*](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-reference-direct-categories.evitaql)

</SourceCodeTabs>

Výsledek je prázdný. Přímo do kategorie *Příslušenství* nepatří žádný produkt, všechny odkazují na některou z jejích
podkategorií. Zkusme podkategorii *Chytré hodinky*:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Produkty přiřazené přímo do kategorie *Chytré hodinky*](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-reference-direct-categories-smart.evitaql)

</SourceCodeTabs>

Dotaz vrátí všechny produkty přiřazené přímo do kategorie *Chytré hodinky*.

<Note type="info">

<NoteTitle toggles="true">

##### Seznam všech produktů přímo přiřazených ke kategorii *Chytré hodinky*
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Produkty přiřazené přímo do kategorie *Chytré hodinky*](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-reference-direct-categories-smart.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Produkty přiřazené přímo do kategorie *Chytré hodinky*](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-reference-direct-categories-smart.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Produkty přiřazené přímo do kategorie *Chytré hodinky*](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-reference-direct-categories-smart.rest.json.md)</MDInclude>

</LS>

</Note>

## excludingRoot

Omezení <LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/HierarchyExcludingRoot.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Filter/HierarchyExcludingRoot.cs</SourceClass></LS>
lze použít jen uvnitř `hierarchyWithin` nebo `hierarchyWithinRoot`, protože mění jejich výchozí chování.
Hierarchický filtr běžně zahrne samotný rodičovský uzel a všechny jeho potomky, případně entity, které s těmito uzly
souvisejí přímo či nepřímo. Omezení `excludingRoot` z výsledku vynechá samotný rodičovský uzel, případně entity,
které na něj přímo odkazují.

```evitaql-syntax
excludingRoot()
```

### Filtrování hierarchických entit

Při filtrování hierarchických entit vynechá `excludingRoot` z výsledku vybraný rodičovský uzel.
U omezení `hierarchyWithinRoot` je rodičem neviditelný „virtuální“ kořen, takže toto omezení nemá smysl.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Výpis kategorií bez rodičovské kategorie](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-self-excluding-root.evitaql)

</SourceCodeTabs>

Rodičovská kategorie *Příslušenství* ve výsledku chybí.

<Note type="info">

<NoteTitle toggles="true">

##### Seznam podkategorií kategorie *Příslušenství* bez samotné rodičovské kategorie

</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Výpis kategorií bez rodičovské kategorie](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-self-excluding-root.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Výpis kategorií bez rodičovské kategorie](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-self-excluding-root.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Výpis kategorií bez rodičovské kategorie](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-self-excluding-root.rest.json.md)</MDInclude>

</LS>

</Note>

### Referencovaná entita

Pokud filtrujete nehierarchické entity, které odkazují na hierarchické (typicky produkty přiřazené do kategorií),
lze omezení `excludingRoot` použít jen uvnitř `hierarchyWithin`.

Uvnitř `hierarchyWithinRoot` nemá omezení `excludingRoot` smysl, protože žádná entita nemůže odkazovat přímo
na „virtuální“ kořen.

Přímo do kategorie *Příslušenství* nepatří žádný produkt, takže omezení `excludingRoot` by výsledek nijak nezměnilo.
Pro příklad proto zvolíme kategorii *Klávesnice*. Když vypíšeme všechny produkty v této kategorii pomocí omezení
`hierarchyWithin`, získáme **20 položek**. Podívejme se, co se stane po přidání omezení `excludingRoot`:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Produkty v podkategoriích kategorie *Klávesnice*](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-reference-excluding-root.evitaql)

</SourceCodeTabs>

Výsledek obsahuje jen **4 položky**. Šestnáct produktů patřilo přímo do kategorie *Klávesnice* a čtyři do podkategorie
*Exotické klávesnice*:

<Note type="info">

<NoteTitle toggles="true">

##### Seznam produktů z podkategorií kategorie *Klávesnice* bez produktů z rodičovské kategorie
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Produkty v podkategoriích kategorie *Klávesnice*](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-reference-excluding-root.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Produkty v podkategoriích kategorie *Klávesnice*](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-reference-excluding-root.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Produkty v podkategoriích kategorie *Klávesnice*](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-reference-excluding-root.rest.json.md)</MDInclude>

</LS>

</Note>

## having

Omezení <LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/HierarchyHaving.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Filter/HierarchyHaving.cs</SourceClass></LS>
lze použít jen uvnitř `hierarchyWithin` nebo `hierarchyWithinRoot`, protože mění jejich výchozí chování.
Hierarchický filtr běžně zahrne samotný rodičovský uzel a všechny jeho potomky, případně entity, které s těmito uzly
souvisejí přímo či nepřímo.

Pomocí `having` nastavíte podmínku, kterou musí splnit každá kategorie v prohledávané části stromu, aby ji
hierarchický filtr zahrnul. To se hodí, když chcete určité části stromu zobrazit jen za určitých podmínek.
Například kategorii *Vánoční výprodej* můžete zpřístupnit jen v určitou část roku nebo kategorii *B2B partneři*
jen uživatelům s určitou rolí. K oběma případům se hodí omezení `having`, existují ale i jiná řešení.

<Note type="warning">

<NoteTitle toggles="false">

##### Průchod větví se zastaví u prvního uzlu, který nesplňuje omezení

</NoteTitle>

Databázový stroj prochází strom od kořenů k listům. U každého uzlu ověří, zda splňuje omezení `having`.
Pokud ho nesplní, z výsledku vyloučí tento uzel i všechny jeho potomky, tedy celý podstrom.

</Note>

```evitaql-syntax
having(
    filterConstraint:+
)
```

<dl>
    <dt>filterConstraint:+</dt>
    <dd>
        jedno nebo více povinných omezení, která musí splnit každý uzel ve výsledku. Omezení vymezují viditelnou část
        stromu a spojuje je logická konjunkce (AND)
    </dd>
</dl>

### Filtrování hierarchických entit

Při filtrování hierarchických entit dotaz vynechá uzly, které nesplní vnitřní omezení. Vynechá i všechny jejich
potomky bez ohledu na to, zda omezení splňují.

V příkladu vypíšeme všechny kategorie v podstromu kategorie *Příslušenství*, které jsou platné 1. října 2023 v 01:00.

![Strom kategorie Příslušenství s omezením platnosti](../../../en/query/filtering/assets/accessories-category-listing-validity.png "Accessories category listing with validity constraint")

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Výpis kategorií podle platnosti](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-self-having.evitaql)

</SourceCodeTabs>

Kategorie *Vánoční elektronika* platí jen od 1. do 24. prosince, takže ve výsledku chybí. Kdyby měla podkategorie,
ve výsledku by chyběly také, i kdyby samy neměly žádné omezení platnosti.

<Note type="info">

<NoteTitle toggles="true">

##### Seznam všech platných podkategorií kategorie *Příslušenství*
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Výpis kategorií v podstromu kategorie *Příslušenství* podle platnosti](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-self-having.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Výpis kategorií v podstromu kategorie *Příslušenství* podle platnosti](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-self-having.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Výpis kategorií v podstromu kategorie *Příslušenství* podle platnosti](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-self-having.rest.json.md)</MDInclude>

</LS>

</Note>

### Referencovaná entita

Pokud filtrujete nehierarchické entity, které odkazují na hierarchické (typicky produkty přiřazené do kategorií),
omezení `having` se vyhodnocuje nad kategoriemi a podle výsledku se filtrují produkty. Produkt zůstane ve výsledku,
pokud odkazuje alespoň na jednu kategorii, která po vyhodnocení vnitřních omezení `having` zůstala viditelná.

Vraťme se ke kategorii *Vánoční elektronika*, která platí jen od 1. do 24. prosince. Všechny produkty dostupné
1. října 2023 v 01:00 vypíšete tímto dotazem:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Výpis produktů podle platnosti kategorií v říjnu](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-reference-having.evitaql)

</SourceCodeTabs>

Ve výpisu chybí vánoční produkty jako *Retlux Blue christmas lightning*, *Retlux Warm white christmas lightning*
nebo *Emos Candlestick*.

<Note type="info">

<NoteTitle toggles="true">

##### Seznam produktů z kategorie *Příslušenství* dostupných v říjnu 2023

</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Výpis produktů z kategorie *Příslušenství* podle platnosti kategorií](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-reference-having.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Výpis produktů z kategorie *Příslušenství* podle platnosti kategorií](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-reference-having.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Výpis produktů z kategorie *Příslušenství* podle platnosti kategorií](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-reference-having.rest.json.md)</MDInclude>

</LS>

</Note>

V rozsahovém omezení pro atribut *validity* změňte datum a čas tak, aby dotaz hledal k 2. prosinci:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Výpis produktů podle platnosti kategorií v prosinci](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-reference-having-december.evitaql)

</SourceCodeTabs>

Ve výsledku pak uvidíte všechny zmíněné produkty z kategorie *Vánoční elektronika*.

<Note type="info">

<NoteTitle toggles="true">

##### Seznam produktů z kategorie *Příslušenství* dostupných v prosinci 2023
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Výpis produktů z kategorie *Příslušenství* podle platnosti kategorií](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-reference-having-december.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Výpis produktů z kategorie *Příslušenství* podle platnosti kategorií](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-reference-having-december.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Výpis produktů z kategorie *Příslušenství* podle platnosti kategorií](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-reference-having-december.rest.json.md)</MDInclude>

</LS>

</Note>

<Note type="warning">

<NoteTitle toggles="true">

##### Co když je produkt přiřazen do dvou kategorií – jedna splňuje omezení a druhá ne?

</NoteTitle>

Na schématu je produkt *Garmin Vivosmart 5* přiřazený do dvou kategorií. *Vánoční elektronika* je vyloučená,
*Chytré hodinky* zůstávají viditelné:

![Strom kategorie Příslušenství s omezením platnosti](../../../en/query/filtering/assets/accessories-category-listing-validity.png "Accessories category listing with validity constraint")

Produkt ve výsledku zůstane, protože alespoň jedna z jeho referencí vede do viditelné části stromu.

</Note>

## anyHaving

Omezení <LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/HierarchyAnyHaving.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Filter/HierarchyAnyHaving.cs</SourceClass></LS>
lze použít jen uvnitř `hierarchyWithin` nebo `hierarchyWithinRoot`, protože mění jejich výchozí chování.
Hierarchický filtr běžně zahrne samotný rodičovský uzel a všechny jeho potomky, případně entity, které s těmito uzly
souvisejí přímo či nepřímo.

Pomocí `anyHaving` nastavíte podmínku, kterou musí splnit posuzovaný uzel nebo alespoň jeden z jeho potomků, aby
filtr posuzovaný uzel zahrnul.

```evitaql-syntax
anyHaving(
    filterConstraint:+
)
```

<dl>
    <dt>filterConstraint:+</dt>
    <dd>
        jedno nebo více povinných omezení, která musí splnit posuzovaný uzel nebo alespoň jeden z jeho potomků.
        Mezi omezeními platí logická konjunkce (AND)
    </dd>
</dl>

### Filtrování hierarchických entit

Představte si, že chcete vypsat strom kategorií a ověřit, zda některé kategorie obsahují alespoň jeden platný produkt
přímo nebo v některé ze svých podkategorií. K tomu slouží omezení `anyHaving`.

Při filtrování hierarchických entit dotaz vynechá uzel, pokud vnitřní omezení nesplní ani on sám, ani žádný jeho
potomek.

Podívejme se na příklad se dvěma kategoriemi označenými štítkem *HP*:

![Kategorie se štítkem HP a přiřazenými produkty](../../../en/query/filtering/assets/categories-with-products-and-HP-tag.png "Kategorie označené HP s produkty")

Chceme vypsat označené kategorie, do kterých patří alespoň jeden aktivní produkt, a jejich nadřazené kategorie.
Bereme v úvahu jen cesty ve stromu, které vedou výhradně přes aktivní kategorie. Dotaz vypadá takto:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Filtrování kategorií s alespoň jedním produktem v podstromu](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-self-any-having.evitaql)

</SourceCodeTabs>

Obě kategorie se štítkem *HP* mají alespoň jeden aktivní produkt, stejně jako všechny jejich nadřazené kategorie.
Dotaz podle očekávání vrátí pět kategorií.

<Note type="info">

<NoteTitle toggles="true">

##### Seznam všech podkategorií se štítkem HP a jejich nadřazených kategorií
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Seznam všech podkategorií se štítkem HP a jejich nadřazených kategorií](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-self-any-having.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Seznam všech podkategorií se štítkem HP a jejich nadřazených kategorií](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-self-any-having.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Seznam všech podkategorií se štítkem HP a jejich nadřazených kategorií](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-self-any-having.rest.json.md)</MDInclude>

</LS>

</Note>

### Referencovaná entita

Pokud filtrujete nehierarchické entity, které odkazují na hierarchické (typicky produkty přiřazené do kategorií),
omezení `anyHaving` se vyhodnocuje nad kategoriemi a podle výsledku se filtrují produkty. Ve výpisu zůstanou
produkty z kategorií, které projdou vnitřními omezeními `anyHaving`.

Vraťme se ke kategoriím se štítkem *HP*. Zadejte následující dotaz:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Výpis produktů z kategorií se štítkem HP a jejich nadřazených kategorií](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-reference-any-having.evitaql)

</SourceCodeTabs>

Dotaz vrátí všechny aktivní produkty typu *BASIC* nebo *MASTER* z kategorií se štítkem *HP* a také všechny produkty
z jejich nadřazených kategorií. Produktů je poměrně hodně, protože výsledek zahrnuje i produkty z celé kategorie
*Laptop*, která je nadřazená kategorii *Macbooks*.

<Note type="info">

<NoteTitle toggles="true">

##### Seznam všech produktů v kategoriích se štítkem HP a jejich nadřazených kategoriích
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Seznam všech produktů v kategoriích se štítkem HP a jejich nadřazených kategoriích](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-reference-any-having.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Seznam všech produktů v kategoriích se štítkem HP a jejich nadřazených kategoriích](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-reference-any-having.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Seznam všech produktů v kategoriích se štítkem HP a jejich nadřazených kategoriích](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-reference-any-having.rest.json.md)</MDInclude>

</LS>

</Note>

## excluding

Omezení <LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/filter/HierarchyExcluding.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Filter/HierarchyExcluding.cs</SourceClass></LS>
lze použít jen uvnitř `hierarchyWithin` nebo `hierarchyWithinRoot`, protože mění jejich výchozí chování.
Hierarchický filtr běžně zahrne samotný rodičovský uzel a všechny jeho potomky, případně entity, které s těmito uzly
souvisejí přímo či nepřímo.

Pomocí `excluding` můžete z rozsahu filtru vynechat jeden nebo více podstromů. Funguje přesně opačně než
[`having`](#having). Pokud hierarchická entita splní podmínku, dotaz ji i všechny její potomky vynechá.
Omezení `excluding` má stejný účinek jako `having(not(expression))` a díky samostatnému zápisu se dotaz lépe čte.

<Note type="warning">

<NoteTitle toggles="false">

##### Průchod větví se zastaví u prvního uzlu, který splní omezení
</NoteTitle>

Databázový stroj prochází strom od kořenů k listům. U každého uzlu ověří, zda splňuje omezení `excluding`.
Pokud ho splní, z výsledku vyloučí tento uzel i všechny jeho potomky, tedy celý podstrom.

</Note>

```evitaql-syntax
excluding(
    filterConstraint:+
)
```

<dl>
    <dt>filterConstraint:+</dt>
    <dd>
        jedno nebo více povinných omezení, která musí splnit každý uzel ve výsledku. Omezení vymezují viditelnou část
        stromu a spojuje je logická konjunkce (AND)
    </dd>
</dl>

### Filtrování hierarchických entit

Při filtrování hierarchických entit dotaz vynechá uzly, které splní vnitřní omezení. Vynechá i všechny jejich potomky
bez ohledu na to, zda omezení splňují.

V příkladu vypíšeme kategorie v podstromu kategorie *Příslušenství* a vynecháme větev začínající podkategorií
*Bezdrátová sluchátka*.

![Strom kategorie Příslušenství bez podkategorie Bezdrátová sluchátka](../../../en/query/filtering/assets/accessories-category-listing-excluding.png "Výpis kategorie příslušenství bez podkategorie *Bezdrátová sluchátka*")

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Výpis kategorií bez větve *Bezdrátová sluchátka*](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-self-excluding.evitaql)

</SourceCodeTabs>

Kategorie *Bezdrátová sluchátka* a všechny její podkategorie se ve výsledném seznamu neobjeví.

<Note type="info">

<NoteTitle toggles="true">

##### Seznam podkategorií kategorie *Příslušenství* bez větve *Bezdrátová sluchátka*
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Výpis podkategorií kategorie *Příslušenství* bez větve *Bezdrátová sluchátka*](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-self-excluding.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Výpis podkategorií kategorie *Příslušenství* bez větve *Bezdrátová sluchátka*](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-self-excluding.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Výpis podkategorií kategorie *Příslušenství* bez větve *Bezdrátová sluchátka*](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-self-excluding.rest.json.md)</MDInclude>

</LS>

</Note>

### Referencovaná entita

Pokud filtrujete nehierarchické entity, které odkazují na hierarchické (typicky produkty přiřazené do kategorií),
omezení `excluding` se vyhodnocuje nad kategoriemi a podle výsledku se filtrují produkty. Produkt z výsledku
vypadne, pokud po vyhodnocení vnitřních omezení `excluding` neodkazuje na žádnou viditelnou kategorii.

Vraťme se k příkladu, ve kterém vynecháváme celý podstrom kategorie *Bezdrátová sluchátka*. Tímto dotazem vypíšete
produkty dostupné v kategorii *Příslušenství* i po vynechání kategorie *Bezdrátová sluchátka* a jejích podkategorií:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Výpis produktů při vynechání větve *Bezdrátová sluchátka*](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-reference-except.evitaql)

</SourceCodeTabs>

Ve výpisu chybí bezdrátová sluchátka jako *Huawei FreeBuds 4*, *Jabra Elite 3* nebo *Adidas FWD-02 Sport*.

<Note type="info">

<NoteTitle toggles="true">

##### Seznam produktů z kategorie *Příslušenství* po vynechání větve *Bezdrátová sluchátka*
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Výpis produktů z kategorie *Příslušenství* po vynechání větve *Bezdrátová sluchátka*](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-reference-except.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Výpis produktů z kategorie *Příslušenství* po vynechání větve *Bezdrátová sluchátka*](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-reference-except.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Výpis produktů z kategorie *Příslušenství* po vynechání větve *Bezdrátová sluchátka*](/documentation/user/en/query/filtering/examples/hierarchy/hierarchy-within-reference-except.rest.json.md)</MDInclude>

</LS>

</Note>

Pokud produkt patří do dvou kategorií a jedna z nich zůstane viditelná, produkt se ve výsledku objeví i po vyloučení
druhé kategorie. Viz [příklad](#co-když-je-produkt-přiřazen-do-dvou-kategorií--jedna-splňuje-omezení-a-druhá-ne).