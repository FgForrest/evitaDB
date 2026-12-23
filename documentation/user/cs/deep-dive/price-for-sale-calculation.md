---
title: Algoritmus výpočtu prodejní ceny
date: '7.11.2023'
perex: Zjistěte, jak evitaDB vybírá prodejní ceny podle měny, času vyhodnocení a priority ceníku. Příklady ukazují, jak engine používá ceny pro běžné produkty, produkty s variantami a balíčky.
author: Ing. Jan Novotný
proofreading: needed
translated: 'true'
commit: '0ab841a7baabfd773b73979fa8915b23035fc2bc'
---
<UsedTerms>
    <h4>Použité pojmy v tomto dokumentu</h4>
    <dl>
        <dt>ERP</dt>
        <dd>
            Enterprise Resource Planning (ERP) je typ softwarového systému, který pomáhá organizacím automatizovat a spravovat
            klíčové obchodní procesy pro optimální výkon. ERP software koordinuje tok dat mezi
            obchodními procesy organizace, poskytuje jediný zdroj pravdy a zefektivňuje provoz napříč
            celým podnikem. Je schopen propojit finanční, dodavatelský řetězec, provoz, obchodování, reporting,
            výrobu a personální činnosti firmy na jedné platformě.

            [Více zde](https://en.wikipedia.org/wiki/Enterprise_resource_planning)
        </dd>
        <dt>produkt</dt>
		<dd>Produkt je entita, která reprezentuje položku prodávanou v e-commerce obchodě. Produkty představují samotné jádro každé e-commerce
			aplikace.</dd>
		<dt>produkt s variantami</dt>
		<dd>Produkt s variantou je „virtuální produkt“, který nelze zakoupit přímo. Zákazník si musí vybrat jednu z jeho variant.
			Produkty s variantami jsou velmi často k vidění v e-commerce obchodech s módou, kde se oblečení prodává v různých velikostech
			a barvách. Jeden produkt může mít desítky kombinací velikostí a barev. Pokud by každá kombinace představovala standardní
			produkt, výpis produktů v kategorii a na dalších místech by se stal nepoužitelným.
			V této situaci se produkty s variantami velmi hodí. Tento „virtuální produkt“ může být uveden místo variant
			a výběr varianty probíhá při vkládání zboží do košíku. Uveďme příklad:
			Máme tričko s obrázkem jednorožce. Tričko se vyrábí v různých velikostech a barvách – konkrétně:<br/><br/>
			&ndash; velikost: S, M, L, XL, XXL<br/>
			&ndash; barva: modrá, růžová, fialová<br/><br/>
			To představuje 15 možných kombinací (variant). Protože chceme mít ve výpisech pouze jedno tričko s jednorožcem,
			vytvoříme produkt s variantami a všechny kombinace variant zahrneme do tohoto virtuálního produktu.</dd>
		<dt>produktová sada</dt>
		<dd>Produktová sada je produkt, který se skládá z několika podproduktů, ale nakupuje se jako celek. Skutečným příkladem takové
			produktové sady je zásuvka – skládá se z těla, dvířek a úchytek. Zákazník si může dokonce vybrat, jaký typ dvířek
			nebo úchytek chce v sadě – ale vždy budou nějaké výchozí.<br/>
			Při zobrazování a filtrování podle produktové sady ve výpisech na e-commerce stránce potřebujeme mít přiřazenou nějakou cenu,
			ale může se stát, že není přiřazena přesná cena a vlastník e-shopu očekává, že cena bude vypočtena
			jako agregace cen podproduktů. Nastavte
			[vnitřní zpracování záznamů sady na `SUM`](#rozšíření-pro-produktové-sady) pro výpočet ceny ze zvolených komponent.</dd>
    </dl>

</UsedTerms>

Hlavním zdrojem informací o cenách je obvykle firemní systém <Term>ERP</Term>. Existuje široká škála
takových systémů <Term>ERP</Term>, často specifických pro zemi, ve které e-commerce podnikání působí. Tyto systémy
mají své vlastní způsoby modelování a výpočtu cen a B2B cenové strategie jsou někdy velmi „kreativní“.

Logika výpočtu cen v evitaDB je navržena velmi jednoduše tak, aby podporovala běžné cenové mechanismy a
umožňovala přizpůsobení i pro neobvyklé případy.

Struktura jednotlivé ceny je definována rozhraním
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/PriceContract.java</SourceClass>.

[Dotaz](../query/basics.md) vám umožní vyhledávat ceny:

- v konkrétní měně ([`priceInCurrency`](../query/filtering/price.md#cena-v-měně))
- které jsou platné v určitém čase ([`priceValidIn`](../query/filtering/price.md#cena-platná-v-čase))
- které patří do některých definovaných sad nebo ceníků, ke kterým má koncový uživatel
  přístup ([`priceInPriceLists`](../query/filtering/price.md#cena-v-cenových-seznamech))

Dotaz na produkt vybírá produkty a může také načítat jejich uložené ceny. Výběr prodejní ceny zohledňuje
indexované ceny v požadované měně a cenících. Pokud dotaz zadá čas vyhodnocení, cena je způsobilá, pokud její okno platnosti tento čas pokrývá, nebo nemá žádné okno platnosti. Engine zohledňuje
[`priceInPriceLists`](../query/filtering/price.md#cena-v-cenových-seznamech) v zadaném pořadí. První způsobilý
ceník poskytuje jednu prodejní cenu pro produkt s `NONE` zpracováním, bez ohledu na vnitřní ID záznamu. Pro
`LOWEST_PRICE` a `SUM` má každá varianta nebo komponenta svůj vlastní výběr prodejní ceny.

<Note type="warning">

Entita může mít několik cen v jednom ceníku a měně s oddělenými okny platnosti, například aktuální cenu a naplánovanou změnu ceny. Bez [`priceValidIn`](../query/filtering/price.md#cena-platná-v-čase)
všechny jinak způsobilé ceny v prvním způsobilém ceníku soutěží v rámci každé varianty nebo komponenty, nebo napříč entitou pro `NONE`. V každém [typu ceny](../query/requirements/price.md#typ-ceny) vítězí nejnižší čistá částka,
při shodě vítězí nižší ID ceny. Entita porovnává uložené částky a engine porovnává indexované částky.
Zadejte datum a čas vyhodnocení, pokud záleží na platnosti požadované ceny.

</Note>

Ceník pojmenovaný vícekrát v omezení [`priceInPriceLists`](../query/filtering/price.md#cena-v-cenových-seznamech)
si zachovává prioritu své první pozice.

<Note type="info">

<NoteTitle toggles="true">

##### Co když potřebujete definovat platnost pro celý ceník?

</NoteTitle>

Modelujte platnost ceníku na samostatných entitách ceníků s filtrovatelným atributem platnosti `DateTimeRange` a
řaditelným atributem priority. Vyhledejte ceníky zákazníka pomocí
[`attributeInRange`](../query/filtering/range.md#atribut-v-rozsahu) na jejich atributu platnosti v čase vyhodnocení
a seřaďte je podle priority pomocí `attributeNatural`. Předávejte názvy ceníků v tomto pořadí do
[`priceInPriceLists`](../query/filtering/price.md#cena-v-cenových-seznamech) a použijte stejný čas vyhodnocení pro
[`priceValidIn`](../query/filtering/price.md#cena-platná-v-čase), pokud dotaz na produkt také kontroluje platnost ceny.

Chcete-li ceníky cachovat na hodinu, vyhledejte ceníky, jejichž platnost tuto hodinu překrývá, a uložte je v prioritním pořadí.
Před každým dotazem na produkt použijte `isValidFor(OffsetDateTime)` na cachovaných intervalech pro výběr ceníků, které pokrývají čas vyhodnocení.

</Note>

Můžete přímo importovat existující ceníky z <Term>ERP</Term>. Pokud vaše <Term>ERP</Term> počítá individuální nabídky
pomocí cenových pravidel, vyhodnoťte pravidla při importu cen a výsledky uložte do ceníků. Engine pak může
vybírat tyto uložené nabídky pomocí svých cenových indexů. Skupiny zákazníků tvořte podle sdílených cenových pravidel, pokud je to možné.

<Note type="warning">

[Kartézský součin](https://en.wikipedia.org/wiki/Cartesian_product) jednoho milionu zákazníků a jednoho milionu
produktů dává bilion dvojic. Uložení jedné nabídky na každou dvojici by vyžadovalo bilion cen. Pokud mohou zákazníci sdílet
čtyři slevové úrovně, například 1 %, 2,5 %, 5 % a 10 %, katalog potřebuje čtyři miliony úrovňových cen, plus případné samostatné
základní ceny.

</Note>

## Uložené a indexované ceny

Entita porovnává částky v plné uložené přesnosti při reportování prodejní ceny, doprovodných cen a
cenového rozpětí. [Typ ceny v dotazu](../query/requirements/price.md#typ-ceny), ve výchozím nastavení s daní, určuje,
které částky se porovnávají napříč variantami, které částky určují reportované hranice rozpětí a podle kterých částek
dotaz filtruje a řadí. Filtrování, řazení a cenové histogramy používají částky zaokrouhlené na počet
`indexedPricePlaces` ve schématu. [`priceBetween`](../query/filtering/price.md#cena-v-rozmezí) zaokrouhluje oba limity matematicky na tuto přesnost a porovnává je včetně hranic. Například uložených 10,004 € může projít stropem 10,00 € při dvou indexovaných desetinných místech. Pokud se částky liší pouze pod touto přesností, filtrování a řazení může použít jinou cenu, než kterou entita reportuje. Nastavte `indexedPricePlaces` dostatečně vysoko pro cenová porovnání a rozpětí, která vaše aplikace potřebuje.

## Modelové příklady pro standardní případy

Všechny příklady používají indexované ceny v EUR zobrazené s daní, dvě indexovaná desetinná místa a UTC časy vyhodnocení. Ceny
bez uvedeného okna platnosti lze použít v libovolném čase vyhodnocení.

| Produkt        | Základní cena | Ceník A      | Ceník B                                                | Ceník C      |
|---------------|---------------|--------------|--------------------------------------------------------|--------------|
| Honor 10      | €10000        |              | €9000<br/>(platné 1.1.2020 00:00:00 - 31.1.2020 23:59:59) | €7500        |
| HUAWEI 20 Pro | €12000        | €14000       |                                                        | €8500        |
| iPhone Xs Max | €21000        | €23000       | €19000<br/>(platné 1.1.2020 01:00:00 - 31.1.2020 22:59:59) |              |

Očekávané výsledky pro následující dotazy:

#### První dotaz

- **ceníky:** `A`, `Baseline` (pořadí argumentů určuje prioritu ceníků)
- **platné v:** `1.11.2020 13:00:00`

**Očekávaný výsledek:**

| Produkt        | Prodejní cena |
|---------------|---------------|
| Honor 10      | €10000        |
| HUAWEI 20 Pro | €14000        |
| iPhone Xs Max | €23000        |

Engine vybírá nejprve z `A`, protože má nejvyšší prioritu. Honor 10 nemá cenu v `A`, takže engine
vybere jeho cenu ze `Baseline`.

#### Druhý dotaz

- **ceníky:** `B`, `A`, `Baseline`, `C` (pořadí argumentů určuje prioritu ceníků)
- **platné v:** `1.11.2020 13:00:00`

**Očekávaný výsledek:**

| Produkt        | Prodejní cena |
|---------------|---------------|
| Honor 10      | €10000        |
| HUAWEI 20 Pro | €14000        |
| iPhone Xs Max | €23000        |

Ceník `B` má nejvyšší prioritu, ale žádná jeho cena není v listopadu platná. Honor 10 bere cenu z
`Baseline` a ostatní dva produkty z `A`. Každý produkt najde cenu dříve, než engine dojde k `C`, takže výsledek je stejný jako v prvním dotazu.

#### Třetí dotaz

- **ceníky:** `B`, `A`, `Baseline`, `C` (pořadí argumentů určuje prioritu ceníků)
- **platné v:** `2.1.2020 13:00:00`

**Očekávaný výsledek:**

| Produkt        | Prodejní cena |
|---------------|---------------|
| Honor 10      | €9000         |
| HUAWEI 20 Pro | €14000        |
| iPhone Xs Max | €19000        |

Ceník `B` má nejvyšší prioritu a jeho ceny jsou v lednu platné. Honor 10 a iPhone Xs Max berou své
ceny z `B`. HUAWEI 20 Pro nemá cenu v `B` a bere cenu z `A`. Žádný produkt nepotřebuje `Baseline` ani `C`.

#### Čtvrtý dotaz

- **ceníky:** `B`, `A`, `Baseline`, `C` (pořadí argumentů určuje prioritu ceníků)
- **platné v:** `2.1.2020 13:00:00`
- **cena mezi:** `€8000` a `€10000` (včetně obou hranic)

**Očekávaný výsledek:**

| Produkt   | Prodejní cena |
|-----------|---------------|
| Honor 10  | €9000         |

Čtvrtý dotaz přidává k třetímu dotazu rozsah. Projde pouze Honor 10 se svou prodejní cenou €9000 z `B`.
HUAWEI 20 Pro má nabídku €8500 v `C`, ale `A` dodává jeho prodejní cenu €14000. iPhone Xs Max nemá v intervalu žádnou nabídku.

## Rozšíření pro produktové varianty

U <Term name="product with variants">produktu s variantami</Term> ukládejte ceny jednotlivých variant k hlavnímu
produktu a každé variantě přiřaďte jedinečné `innerRecordId` (viz
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/PriceContract.java</SourceClass>).
Nastavte hlavnímu produktu způsob zpracování vnitřních záznamů cen
(<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/PriceInnerRecordHandling.java</SourceClass>)
na `LOWEST_PRICE`.

Entita reportuje nejlevnější způsobilou variantu v plné uložené přesnosti v typu ceny dotazu. Při shodě vítězí nižší ID ceny, poté nižší ID vnitřního záznamu. Produkt splňuje
[`priceBetween`](../query/filtering/price.md#cena-v-rozmezí), pokud se indexovaná prodejní částka některé varianty nachází v rozsahu. Entita stále reportuje nejlevnější způsobilou variantu
a řazení podle prodejní ceny stále používá nejnižší indexovanou prodejní částku, i když do rozsahu spadá jen dražší varianta.

Entita vybírá jednu prodejní cenu na každou způsobilou variantu podle výše uvedených pravidel pro ceníky.
`getAllPricesForSale()` vrací tyto jednotlivé ceny, které můžete použít pro výpočet průměru.
`getPriceRangeForSale()` vám dá nejnižší a nejvyšší způsobilou cenu varianty v typu ceny dotazu, i když do `priceBetween` spadá jen jedna varianta. Tyto hranice můžete zobrazit ve výpisech produktů, například jako
„€5 až €6,50“.

### Modelový příklad

Mějme následující produkty:

| Produkt         | Hlavní produkt     | Základní cena | Ceník A      | Ceník B                                               | Ceník C      |
|-----------------|-------------------|---------------|--------------|-------------------------------------------------------|--------------|
| Varianta: modrá | T-Shirt I Rock    | €10           |              | €9<br/>(platné 1.1.2020 00:00:00 - 31.1.2020 23:59:59) | €7.5         |
| Varianta: červená | T-Shirt I Rock  | €12           | €14          |                                                       | €8.5         |
| Varianta: zelená | T-Shirt I Rock   | €21           | €23          | €19<br/>(platné 1.1.2020 01:00:00 - 31.1.2020 22:59:59) |              |
| Varianta: modrá | Jumper X-Mas Deer | €26           |              | €19<br/>(platné 1.1.2020 02:00:00 - 31.1.2020 21:59:59) | €9           |
| Varianta: červená | Jumper X-Mas Deer | €26         | €22          |                                                       | €9           |
| Varianta: zelená | Jumper X-Mas Deer | €26          | €21          | €18<br/>(platné 1.1.2020 03:00:00 - 31.1.2020 20:59:59) |              |

Očekávané výsledky pro následující dotazy:

#### První dotaz

- **ceníky:** `Baseline`
- **platné v:** `1.11.2020 13:00:00`

**Očekávaný výsledek:**

| Produkt           | Prodejní cena | Rozpětí cen variant |
|-------------------|---------------|---------------------|
| T-Shirt I Rock    | €10           | €10 až €21          |
| Jumper X-Mas Deer | €26           | €26 až €26          |

V `Baseline` mají všechny tři varianty Jumper X-Mas Deer cenu €26. T-Shirt I Rock se prodává od €10 a jeho nejdražší varianta je za €21.

#### Druhý dotaz

- **ceníky:** `B`, `Baseline`, `C` (pořadí argumentů určuje prioritu ceníků)
- **platné v:** `1.11.2020 13:00:00`

**Očekávaný výsledek:**

| Produkt           | Prodejní cena | Rozpětí cen variant |
|-------------------|---------------|---------------------|
| T-Shirt I Rock    | €10           | €10 až €21          |
| Jumper X-Mas Deer | €26           | €26 až €26          |

Žádná cena v `B` není v listopadu platná. Engine najde cenu v `Baseline` dříve, než zvažuje `C` pro každou
variantu, takže prodejní ceny a rozpětí odpovídají prvnímu dotazu.

#### Třetí dotaz

- **ceníky:** `B`, `A`, `Baseline`, `C` (pořadí argumentů určuje prioritu ceníků)
- **platné v:** `2.1.2020 13:00:00`

**Očekávaný výsledek:**

| Produkt           | Prodejní cena | Rozpětí cen variant |
|-------------------|---------------|---------------------|
| T-Shirt I Rock    | €9            | €9 až €19           |
| Jumper X-Mas Deer | €18           | €18 až €22          |

Engine vybírá lednové ceny v `B` pro modrou a zelenou variantu a padá zpět na `A` pro každou červenou variantu. Každá varianta najde svou prodejní cenu dříve, než engine dojde k `Baseline` nebo `C`.

#### Čtvrtý dotaz

- **ceníky:** `B`, `A`, `Baseline`, `C` (pořadí argumentů určuje prioritu ceníků)
- **platné v:** `2.1.2020 13:00:00`
- **rozpětí ceny mezi:** `€8` a `€11` (včetně obou hranic)

**Očekávaný výsledek:**

| Produkt        | Prodejní cena | Rozpětí cen variant |
|----------------|---------------|---------------------|
| T-Shirt I Rock | €9            | €9 až €19           |

Čtvrtý dotaz přidává k třetímu dotazu rozsah. Modrá varianta trička projde za €9. Engine vybírá
ceny s vyšší prioritou pro modrou a červenou variantu Jumperu, takže jejich nabídky €9 v `C` nejsou pro srovnání v rozsahu způsobilé.

Se stejnými ceníky a časem vyhodnocení a rozsahem €13 až €15 včetně projde červená varianta trička za €14.
Tričko stále reportuje €9 s rozsahem €9 až €19. Všechny tři ceny variant Jumperu jsou nad €15.

## Rozšíření pro produktové sady

U <Term name="product set">produktové sady</Term> ukládejte ceny komponent do balíčku a každé komponentě přiřaďte jedinečné
`innerRecordId` (viz
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/PriceContract.java</SourceClass>).
Nastavte způsob zpracování vnitřních záznamů cen balíčku
(<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/PriceInnerRecordHandling.java</SourceClass>)
na `SUM`. Entita vybírá jednu prodejní cenu na každou způsobilou komponentu podle výše uvedených pravidel pro ceníky.

Entita vypočítá prodejní cenu balíčku sečtením uložených částek vybraných cen jeho komponent.
Filtrování, řazení a cenové histogramy používají součet jednotlivých indexovaných částek komponent.
V `getPriceRangeForSale()` jsou hranice nejlevnější a nejdražší vybraná komponenta v typu ceny dotazu a prodejní cena je celková cena balíčku.

<Note type="warning">

Celková cena vynechá jakoukoli komponentu, která nemá způsobilou prodejní cenu. Pro nabídku kompletního balíčku se ujistěte, že každá
povinná komponenta má způsobilou indexovanou cenu pro měny, ceníky a časy, které nabízíte.

</Note>

### Modelový příklad

Mějme následující produkty:

| Produkt              | Produktová sada | Základní cena | Ceník A      | Ceník B                                               | Ceník C      |
|----------------------|-----------------|---------------|--------------|-------------------------------------------------------|--------------|
| Rám                  | Drawer          | €100          |              | €90<br/>(platné 1.1.2020 00:00:00 - 31.1.2020 23:59:59) | €75          |
| Sada úchytek         | Drawer          | €120          | €140         |                                                       | €85          |
| Panty                | Drawer          | €210          | €230         | €190<br/>(platné 1.1.2020 01:00:00 - 31.1.2020 22:59:59) |              |
| Lamelový rošt čelo/noha | Bed         | €260          |              | €190<br/>(platné 1.1.2020 02:00:00 - 31.1.2020 21:59:59) | €90          |
| Korpus               | Bed             | €260          | €220         |                                                       | €90          |
| Zásuvky              | Bed             | €260          | €210         | €180<br/>(platné 1.1.2020 03:00:00 - 31.1.2020 20:59:59) |              |

Očekávané výsledky pro následující dotazy:

#### První dotaz

- **ceníky:** `Baseline`
- **platné v:** `1.11.2020 13:00:00`

**Očekávaný výsledek:**

| Produkt | Prodejní cena              |
|---------|----------------------------|
| Drawer  | €430 (€100 + €120 + €210)  |
| Bed     | €780 (€260 + €260 + €260)  |

Produktové sady mají prodejní cenu, která je součtem prodejních cen jejich částí.

#### Druhý dotaz

- **ceníky:** `B`, `A`, `Baseline`, `C` (pořadí argumentů určuje prioritu ceníků)
- **platné v:** `1.11.2020 13:00:00`

**Očekávaný výsledek:**

| Produkt | Prodejní cena              |
|---------|----------------------------|
| Drawer  | €470 (€100 + €140 + €230)  |
| Bed     | €690 (€260 + €220 + €210)  |

Žádná cena v `B` není v listopadu platná. Rám a lamelový rošt čelo/noha berou cenu z `Baseline` a
ostatní části berou cenu z `A`. Každá část najde cenu dříve, než engine dojde k `C`.

#### Třetí dotaz

- **ceníky:** `B`, `A`, `Baseline`, `C` (pořadí argumentů určuje prioritu ceníků)
- **platné v:** `2.1.2020 13:00:00`

**Očekávaný výsledek:**

| Produkt | Prodejní cena              |
|---------|----------------------------|
| Drawer  | €420 (€90 + €140 + €190)   |
| Bed     | €590 (€190 + €220 + €180)  |

Lednové vyhodnocení použije platné ceny v `B` a padá zpět na `A` pro úchytky a korpus.

#### Čtvrtý dotaz

- **ceníky:** `B`, `A`, `Baseline`, `C` (pořadí argumentů určuje prioritu ceníků)
- **platné v:** `2.1.2020 13:00:00`
- **cena mezi:** `€0` a `€500`

**Očekávaný výsledek:**

| Produkt | Prodejní cena             |
|---------|---------------------------|
| Drawer  | €420 (€90 + €140 + €190)  |

Čtvrtý dotaz přidává k třetímu dotazu rozsah. Indexované částky komponent dávají pro Drawer €420 a pro Bed €590, takže pouze Drawer projde rozsahem €0 až €500 včetně. Drawer také reportuje €420, protože jeho ceny komponent jsou celé eurové částky.