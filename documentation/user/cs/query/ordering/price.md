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
## Price natural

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
umožňuje řadit výstupní entity podle jejich [prodejní ceny](../../deep-dive/price-for-sale-calculation.md)
v jejich přirozeném číselném pořadí. Vyžaduje pouze směr řazení a cenová omezení v sekci `filterBy`
dotazu. Cenová varianta (s nebo bez daně) je určena požadavkem [`priceType`](../requirements/price.md#typ-ceny)
dotazu (výchozí je cena s daní). Řazení využívá
[indexované částky](../../deep-dive/price-for-sale-calculation.md#uložené-a-indexované-ceny) ve schématu
`indexedPricePlaces`.

Tento dotaz řadí produkty podle jejich prodejní ceny v EUR v ceníku `basic`, od nejvyšší.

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

## Price discount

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
        Povinná specifikace jednoho nebo více názvů ceníků v pořadí priority od nejpreferovanějšího po nejméně
        preferovaný, ze kterých by měla být referenční cena zohledněna pro výpočet slevy.
    </dd>
</dl>

Omezení <LS to="e,j,r,g"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/order/PriceDiscount.java</SourceClass></LS>
umožňuje řadit výstupní entity podle rozdílu mezi jejich [prodejní cenou](../../deep-dive/price-for-sale-calculation.md)
a jakoukoli vypočtenou alternativou, v jejich přirozeném číselném pořadí. Vyžaduje definici prioritní sady
názvů ceníků, které určují pravidla pro výpočet alternativní ceny, a volitelně směr řazení
(výchozí je `DESC`). Cenová varianta (s nebo bez daně) je určena požadavkem [`priceType`](../requirements/price.md#typ-ceny)
dotazu (výchozí je cena s daní).

<Note type="info">

<NoteTitle toggles="true">

##### Jak funguje řazení podle slevy

</NoteTitle>

Prodejní a referenční ceny se účastní řazení podle slevy pouze pokud jsou označeny jako `indexed`.
Engine vybírá referenční ceny pomocí stejných
[pravidel způsobilosti a ceníkových pravidel jako pro prodejní ceny](../../deep-dive/price-for-sale-calculation.md), s
prioritou ceníků zadanou v `priceDiscount`. Zohledňuje referenční ceny ve stejné měně, které jsou platné
v čase vyhodnocení dotazu, pokud je zadán. V rámci prvního způsobilého ceníku vítězí nejnižší indexovaná čistá částka,
při shodě rozhoduje nižší ID ceny.

Engine odečte indexovanou prodejní částku od indexované referenční částky v [cenovém typu](../requirements/price.md#typ-ceny) dotazu.
Referenční částka stejná nebo nižší než prodejní částka dává slevu nula.

Pokud není nalezena referenční cena, entita / produkt není tímto omezením řaditelný a bude
seřazen podle dalšího řadicího omezení v dotazu (nebo podle svého primárního klíče vzestupně na konci seznamu).

###### Strategie nejnižší ceny

Strategie `LOWEST_PRICE` se typicky používá pro produkty, které představují více variant. Pro řazení podle slevy
engine vybere variantu s nejnižší indexovanou prodejní částkou a referenci hledá na téže variantě.
[`priceBetween`](../filtering/price.md#cena-v-rozmezí) může najít dražší variantu, zatímco sleva stále
využívá nejlevnější indexovanou variantu a její referenční cenu.

###### Strategie součtu cen

S `SUM` engine hledá referenci zvlášť pro každou komponentu, která přispěla do celkové prodejní ceny.
Komponenta bez způsobilé prodejní ceny nepřispívá do žádného součtu, i když má referenční cenu.
Pokud prodejní komponenta nemá referenční cenu, její prodejní cena se započítává i do referenčního součtu.
Alespoň jedna prodejní komponenta musí mít referenční cenu, aby balíček mohl být řazen podle slevy.
Oba součty sčítají jednotlivě indexované částky komponent.

</Note>

Pro řazení produktů podle výše slevy (tj. pro porovnání, jakou slevu získáte s `b2b-basic-price` oproti
ceníku `basic` a měně `EUR`), můžeme použít následující dotaz:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Seznam produktů s největší slevou nejdříve](/documentation/user/en/query/ordering/examples/price/price-discount.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Seznam produktů s největší slevou nejdříve
</NoteTitle>

<LS to="e,j">

<MDInclude>[Seznam produktů s největší slevou nejdříve](/documentation/user/en/query/ordering/examples/price/price-discount.evitaql.md)</MDInclude>

</LS>

<LS to="g">

<MDInclude>[Seznam produktů s největší slevou nejdříve](/documentation/user/en/query/ordering/examples/price/price-discount.graphql.json.md)</MDInclude>

</LS>

<LS to="r">

<MDInclude>[Seznam produktů s největší slevou nejdříve](/documentation/user/en/query/ordering/examples/price/price-discount.rest.json.md)</MDInclude>

</LS>

</Note>