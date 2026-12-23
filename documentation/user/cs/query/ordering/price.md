---
title: Řazení podle ceny
date: '2.7.2023'
perex: Řazení podle prodejní ceny je jedním ze základních požadavků pro e-commerce aplikace. Omezení řazení podle ceny umožňuje třídit výstupní entity podle jejich prodejní ceny vzestupně nebo sestupně.
author: Ing. Jan Novotný
proofreading: done
preferredLang: evitaql
translated: 'true'
commit: '0ab841a7baabfd773b73979fa8915b23035fc2bc'
---
## Řazení podle prodejní ceny

```evitaql-syntax
priceNatural(
    argument:enum(ASC|DESC)
)
```

<dl>
    <dt>argument:enum(ASC|DESC)</dt>
    <dd>
        směr řazení (vzestupně nebo sestupně), **výchozí hodnota** je `ASC`
    </dd>
</dl>

Omezení <LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/order/PriceNatural.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Order/PriceNatural.cs</SourceClass></LS>
umožňuje řadit výsledné entity podle číselné hodnoty [prodejní ceny](../../deep-dive/price-for-sale-calculation.md).
Vyžaduje pouze směr řazení a cenová omezení v části `filterBy` dotazu.
Požadavek [`priceType`](../requirements/price.md#typ-ceny) určuje, zda se řadí podle ceny s daní, nebo bez ní. Výchozí
je cena s daní. Řazení používá [částky indexované](../../deep-dive/price-for-sale-calculation.md#uložené-a-indexované-ceny)
s přesností, kterou ve schématu určuje `indexedPricePlaces`.

Tento dotaz řadí produkty od nejvyšší prodejní ceny v EUR z ceníku `basic`.

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Seznam produktů seřazených podle prodejní ceny](/documentation/user/en/query/ordering/examples/price/price-natural.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Seznam produktů seřazených podle prodejní ceny
</NoteTitle>

<LS to="e,j,c">

<MDInclude>[Seznam produktů seřazených podle prodejní ceny](/documentation/user/en/query/ordering/examples/price/price-natural.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Seznam produktů seřazených podle prodejní ceny](/documentation/user/en/query/ordering/examples/price/price-natural.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Seznam produktů seřazených podle prodejní ceny](/documentation/user/en/query/ordering/examples/price/price-natural.rest.json.md)</MDInclude>

</LS>

</Note>

## Řazení podle slevy

```evitaql-syntax
priceDiscount(
    argument:enum(ASC|DESC)?
    argument:string+
)
```

<dl>
    <dt>argument:enum(ASC|DESC)?</dt>
    <dd>
        směr řazení (vzestupně nebo sestupně), **výchozí hodnota** je `DESC`
    </dd>
    <dt>argument:string+</dt>
    <dd>
        Zadejte název alespoň jednoho ceníku, ze kterého lze vzít referenční cenu pro výpočet slevy.
        Názvy ceníků uvádějte od nejvyšší priority po nejnižší.
    </dd>
</dl>

Omezení <LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/order/PriceDiscount.java</SourceClass></LS>
řadí výsledné entity podle číselného rozdílu mezi [prodejní cenou](../../deep-dive/price-for-sale-calculation.md)
a vypočtenou alternativní cenou. Zadejte názvy ceníků v pořadí, ve kterém se mají použít při výpočtu alternativní ceny.
Volitelně můžete zadat směr řazení (výchozí je `DESC`).
Požadavek [`priceType`](../requirements/price.md#typ-ceny) určuje, zda se použijí ceny s daní, nebo bez ní. Výchozí je cena s daní.

<Note type="info">

<NoteTitle toggles="true">

##### Jak funguje řazení podle slevy

</NoteTitle>

Do řazení podle slevy vstupují jen prodejní a referenční ceny označené jako `indexed`.
Databázový stroj vybírá referenční ceny podle stejných
[pravidel pro výběr cen a ceníků jako u prodejních cen](../../deep-dive/price-for-sale-calculation.md).
Pořadí ceníků určuje `priceDiscount`. V úvahu připadají referenční ceny ve stejné měně jako prodejní cena.
Pokud dotaz určuje čas vyhodnocení, musí v něm být platné. V prvním vyhovujícím ceníku rozhoduje nejnižší indexovaná
částka bez daně. Při shodě rozhoduje nižší ID ceny.

Databázový stroj odečte indexovanou prodejní částku od indexované referenční částky. Obě mají
[typ ceny](../requirements/price.md#typ-ceny) určený dotazem. Pokud je referenční částka stejná nebo nižší, sleva je nulová.

Pokud databázový stroj nenajde referenční cenu, použije pro danou entitu další omezení řazení z dotazu.
Pokud žádné další omezení není, zařadí entitu na konec seznamu vzestupně podle primárního klíče.

###### Strategie nejnižší ceny

Strategie `LOWEST_PRICE` se obvykle používá u produktů s více variantami. Pro řazení podle slevy vybere databázový stroj
variantu s nejnižší indexovanou prodejní částkou a u téže varianty hledá referenční cenu.
Omezení [`priceBetween`](../filtering/price.md#cena-v-rozmezí) může vyhovět i dražší varianta. Pro výpočet slevy se stále
použije nejlevnější indexovaná varianta a její referenční cena.

###### Strategie součtu cen

Se strategií `SUM` hledá databázový stroj referenční cenu zvlášť pro každou položku započtenou do celkové prodejní ceny.
Položka bez vyhovující prodejní ceny nevstupuje do žádného součtu, i když má referenční cenu.
Pokud započtená položka nemá referenční cenu, použije se její prodejní cena i v referenčním součtu.
Balíček lze řadit podle slevy, jen pokud má alespoň jedna započtená položka referenční cenu.
V obou případech se sčítají částky indexované pro jednotlivé položky.

</Note>

Následující dotaz seřadí produkty podle výše slevy, kterou v měně `EUR` nabízí ceník `b2b-basic-price`
oproti ceníku `basic`:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Produkty seřazené od nejvyšší slevy](/documentation/user/en/query/ordering/examples/price/price-discount.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Produkty seřazené od nejvyšší slevy
</NoteTitle>

<LS to="e,j">

<MDInclude>[Produkty seřazené od nejvyšší slevy](/documentation/user/en/query/ordering/examples/price/price-discount.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Produkty seřazené od nejvyšší slevy](/documentation/user/en/query/ordering/examples/price/price-discount.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Produkty seřazené od nejvyšší slevy](/documentation/user/en/query/ordering/examples/price/price-discount.rest.json.md)</MDInclude>

</LS>

</Note>