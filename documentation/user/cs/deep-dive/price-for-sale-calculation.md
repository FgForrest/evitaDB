---
title: Algoritmus výpočtu prodejní ceny
date: '7.11.2023'
perex: Zjistěte, jak evitaDB vybírá prodejní ceny podle měny, času vyhodnocení a priorit ceníků. Příklady ukazují, jak databázový stroj používá ceny při vyhledávání běžných produktů, produktů s variantami a balíčků.
author: Ing. Jan Novotný
proofreading: needed
translated: 'true'
commit: '0ab841a7baabfd773b73979fa8915b23035fc2bc'
---
<UsedTerms>
    <h4>Pojmy použité v tomto dokumentu</h4>
    <dl>
        <dt>ERP</dt>
        <dd>
            Systémy pro plánování podnikových zdrojů (ERP) pomáhají organizacím automatizovat a řídit klíčové podnikové
            procesy, aby fungovaly co nejefektivněji. Koordinují tok dat mezi těmito procesy, slouží jako jednotný zdroj
            dat a zefektivňují provoz celého podniku. Na jedné platformě mohou propojit finance, dodavatelské řetězce,
            provoz, obchod, reporting, výrobu a personalistiku.

            [Více zde](https://en.wikipedia.org/wiki/Enterprise_resource_planning)
        </dd>
        <dt>produkt</dt>
		<dd>Produkt je entita, která představuje položku prodávanou v e-shopu. Produkty jsou základem každé aplikace
			pro elektronický obchod.</dd>
		<dt>produkt s variantami</dt>
		<dd>Produkt s variantami je „virtuální produkt“, který nelze koupit přímo. Zákazník si musí vybrat jednu z jeho variant.
			Produkty s variantami se často používají v e-shopech s módou, kde se oblečení prodává v různých velikostech
			a barvách. Jeden produkt může mít desítky kombinací velikostí a barev. Kdyby každá kombinace tvořila samostatný
			produkt, výpisy produktů v kategorii i jinde by byly nepoužitelné.
			Proto se tu hodí produkty s variantami. Ve výpisu stačí zobrazit „virtuální produkt“ a konkrétní variantu si
			zákazník vybere při vkládání zboží do košíku. Uveďme příklad:
			Máme tričko s obrázkem jednorožce. Tričko se vyrábí v různých velikostech a barvách – konkrétně:<br/><br/>
			&ndash; velikost: S, M, L, XL, XXL<br/>
			&ndash; barva: modrá, růžová, fialová<br/><br/>
			Celkem je to 15 kombinací (variant). Protože chceme mít ve výpisech pouze jedno tričko s jednorožcem,
			vytvoříme jeden virtuální produkt se všemi variantami.</dd>
		<dt>produktová sada</dt>
		<dd>Produktová sada se skládá z několika dílů, které zákazník kupuje jako celek. Příkladem je zásuvka, která se skládá
			z korpusu, dvířek a úchytek. Zákazník si může vybrat typ dvířek nebo úchytek, vždy ale existuje výchozí
			varianta.<br/>
			Abychom mohli sadu ve výpisu e-shopu zobrazit a filtrovat podle ceny, potřebujeme znát její cenu. Pokud sada
			nemá pevně danou cenu, může ji provozovatel e-shopu chtít spočítat z cen jednotlivých dílů. Chcete-li cenu
			spočítat ze zvolených dílů, nastavte
			[zpracování vnitřních záznamů cen sady na `SUM`](#rozšíření-pro-produktové-sady).</dd>
    </dl>

</UsedTerms>

Hlavním zdrojem informací o cenách je obvykle firemní systém <Term>ERP</Term>. Systémů <Term>ERP</Term> je mnoho a často
se liší podle země, ve které e-shop působí. Každý z nich modeluje a počítá ceny po svém a cenové strategie v B2B bývají
někdy velmi „kreativní“.

Výpočet cen v evitaDB je jednoduchý. Podporuje běžné způsoby tvorby cen a lze ho přizpůsobit i neobvyklým případům.

Strukturu jednotlivé ceny definuje rozhraní
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/PriceContract.java</SourceClass>.

V [dotazu](../query/basics.md) můžete vyhledávat ceny:

- v konkrétní měně ([`priceInCurrency`](../query/filtering/price.md#cena-v-měně))
- platné v určitém čase ([`priceValidIn`](../query/filtering/price.md#cena-platná-v-čase))
- z určených sad nebo ceníků, ke kterým má koncový uživatel
  přístup ([`priceInPriceLists`](../query/filtering/price.md#cena-v-ceníku))

Dotaz na produkty může kromě samotných produktů načíst i jejich uložené ceny. Prodejní cenu vybírá z indexovaných
cen v zadané měně a cenících. Zadáte-li v dotazu čas vyhodnocení, vyhovují ceny platné v tomto čase i ceny bez
omezené platnosti. Databázový stroj prochází ceníky z [`priceInPriceLists`](../query/filtering/price.md#cena-v-ceníku)
v zadaném pořadí. V režimu `NONE` vybere jednu prodejní cenu z prvního ceníku s vyhovující cenou bez ohledu na ID
vnitřního záznamu. V režimech `LOWEST_PRICE` a `SUM` vybírá prodejní cenu pro každý díl či variantu zvlášť.

<Note type="warning">

Entita může mít v témže ceníku a měně několik cen s různými obdobími platnosti, například současnou cenu a cenu platnou
od plánované změny. Bez [`priceValidIn`](../query/filtering/price.md#cena-platná-v-čase) se porovnají všechny jinak
vyhovující ceny z prvního ceníku, který je obsahuje. Porovnání probíhá pro každou variantu nebo každý díl zvlášť,
v režimu `NONE` pro celou entitu. U obou [typů ceny](../query/requirements/price.md#typ-ceny) rozhoduje nejnižší
částka bez daně a při shodě nižší ID ceny. Entita porovnává uložené částky, databázový stroj indexované částky.
Pokud výběr ceny závisí na její platnosti, zadejte datum a čas vyhodnocení.

</Note>

Pokud v omezení [`priceInPriceLists`](../query/filtering/price.md#cena-v-ceníku) uvedete ceník vícekrát,
jeho prioritu určuje první výskyt.

<Note type="info">

<NoteTitle toggles="true">

##### Co když potřebujete definovat platnost pro celý ceník?

</NoteTitle>

Pro ceníky vytvořte samostatné entity s atributem platnosti typu `DateTimeRange`, podle kterého lze filtrovat,
a s atributem priority, podle kterého lze řadit. Z ceníků zákazníka pomocí
[`attributeInRange`](../query/filtering/range.md#atribut-v-rozsahu) vyberte ty, jejichž atribut platnosti zahrnuje čas
vyhodnocení, a pomocí `attributeNatural` je seřaďte podle priority. V tomto pořadí předejte názvy ceníků do
[`priceInPriceLists`](../query/filtering/price.md#cena-v-ceníku). Pokud dotaz na produkty kontroluje
i platnost cen, použijte v [`priceValidIn`](../query/filtering/price.md#cena-platná-v-čase) stejný čas vyhodnocení.

Chcete-li ceníky uložit na hodinu do mezipaměti, vyhledejte ty, jejichž platnost se s touto hodinou překrývá,
a uložte je v pořadí podle priority. Před každým dotazem na produkty pomocí `isValidFor(OffsetDateTime)` vyberte
z uložených intervalů ty, které zahrnují čas vyhodnocení, a použijte jejich ceníky.

</Note>

Existující ceníky můžete importovat přímo z <Term>ERP</Term>. Pokud váš systém <Term>ERP</Term> počítá individuální nabídky
podle cenových pravidel, vyhodnoťte pravidla při importu cen a výsledky uložte do ceníků. Databázový stroj pak může
uložené nabídky vybírat přes cenové indexy. Pokud je to možné, seskupte zákazníky, pro které platí stejná cenová pravidla.

<Note type="warning">

[Kartézský součin](https://en.wikipedia.org/wiki/Cartesian_product) jednoho milionu zákazníků a jednoho milionu
produktů dává bilion dvojic. Uložení jedné nabídky na každou dvojici by vyžadovalo bilion cen. Pokud zákazníkům stačí
čtyři společné úrovně slev, například 1 %, 2,5 %, 5 % a 10 %, katalog potřebuje čtyři miliony cen pro tyto úrovně
a případně samostatné základní ceny.

</Note>

## Uložené a indexované ceny

Při určování prodejní ceny, doprovodných cen a cenového rozpětí porovnává entita uložené částky v plné přesnosti.
[Typ ceny v dotazu](../query/requirements/price.md#typ-ceny), standardně cena s daní, určuje, které částky se porovnávají
mezi variantami, ze kterých se určí hranice vráceného rozpětí a podle kterých dotaz filtruje a řadí. Filtrování,
řazení a cenové histogramy používají částky zaokrouhlené na počet desetinných míst daný hodnotou
`indexedPricePlaces` ve schématu. [`priceBetween`](../query/filtering/price.md#cena-v-rozmezí) na tuto přesnost
zaokrouhlí obě meze na nejbližší hodnotu (při přesné polovině směrem od nuly) a počítá je do intervalu. Při
indexování na dvě desetinná místa tedy může uložená cena 10,004 € projít filtrem s horní mezí 10,00 €.
Pokud se částky liší až na dalších desetinných místech, může
filtrování a řazení použít jinou cenu, než jakou entita vrátí. Hodnotu `indexedPricePlaces` nastavte podle toho,
jakou přesnost vaše aplikace potřebuje při porovnávání cen a při určování hranic rozpětí.

## Příklady pro běžné produkty

Ve všech příkladech uvádíme indexované ceny v eurech s daní. Ceny indexujeme na dvě desetinná místa a časy
vyhodnocení jsou v UTC. Ceny bez uvedeného období platnosti lze použít v libovolném čase vyhodnocení.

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

Databázový stroj vybírá nejprve z ceníku `A`, protože má nejvyšší prioritu. Honor 10 v ceníku `A` cenu nemá,
proto ji databázový stroj vybere z ceníku `Baseline`.

#### Druhý dotaz

- **ceníky:** `B`, `A`, `Baseline`, `C` (pořadí argumentů určuje prioritu ceníků)
- **platné v:** `1.11.2020 13:00:00`

**Očekávaný výsledek:**

| Produkt        | Prodejní cena |
|---------------|---------------|
| Honor 10      | €10000        |
| HUAWEI 20 Pro | €14000        |
| iPhone Xs Max | €23000        |

Ceník `B` má nejvyšší prioritu, ale žádná jeho cena není v listopadu platná. Databázový stroj proto vezme cenu
Honor 10 z ceníku `Baseline` a ceny ostatních dvou produktů z ceníku `A`. Cenu všech produktů najde, ještě než
dojde k ceníku `C`, takže výsledek je stejný jako v prvním dotazu.

#### Třetí dotaz

- **ceníky:** `B`, `A`, `Baseline`, `C` (pořadí argumentů určuje prioritu ceníků)
- **platné v:** `2.1.2020 13:00:00`

**Očekávaný výsledek:**

| Produkt        | Prodejní cena |
|---------------|---------------|
| Honor 10      | €9000         |
| HUAWEI 20 Pro | €14000        |
| iPhone Xs Max | €19000        |

Ceník `B` má nejvyšší prioritu a jeho ceny jsou v lednu platné. Ceny produktů Honor 10 a iPhone Xs Max jsou tedy z `B`.
HUAWEI 20 Pro v ceníku `B` cenu nemá, proto ji databázový stroj vezme z ceníku `A`. Ceníky `Baseline` a `C` nepotřebuje.

#### Čtvrtý dotaz

- **ceníky:** `B`, `A`, `Baseline`, `C` (pořadí argumentů určuje prioritu ceníků)
- **platné v:** `2.1.2020 13:00:00`
- **cena mezi:** `€8000` a `€10000` (včetně obou hranic)

**Očekávaný výsledek:**

| Produkt   | Prodejní cena |
|-----------|---------------|
| Honor 10  | €9000         |

Čtvrtý dotaz přidává ke třetímu omezení cenového rozpětí. Vyhoví jen Honor 10 s prodejní cenou 9 000 € z ceníku `B`.
HUAWEI 20 Pro stojí v ceníku `C` 8 500 €, jeho prodejní cena je však 14 000 € z ceníku `A`. iPhone Xs Max nemá
v tomto intervalu žádnou cenu.

## Rozšíření pro produktové varianty

U <Term name="product with variants">produktu s variantami</Term> ukládejte ceny jednotlivých variant k hlavnímu
produktu a každé variantě přiřaďte jedinečné `innerRecordId` (viz
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/PriceContract.java</SourceClass>).
Nastavte hlavnímu produktu způsob zpracování vnitřních záznamů cen
(<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/PriceInnerRecordHandling.java</SourceClass>)
na `LOWEST_PRICE`.

Entita vrací nejlevnější vyhovující variantu podle typu ceny v dotazu a porovnává ceny v plné uložené přesnosti.
Při shodě rozhoduje nižší ID ceny a potom nižší ID vnitřního záznamu. Produkt splňuje
[`priceBetween`](../query/filtering/price.md#cena-v-rozmezí), když do rozpětí spadá indexovaná prodejní cena některé
varianty. I když do něj spadá jen dražší varianta, entita dál vrací nejlevnější vyhovující variantu a k řazení
podle prodejní ceny se použije nejnižší indexovaná prodejní cena.

Entita vybírá pro každou vyhovující variantu jednu prodejní cenu podle výše uvedených pravidel pro ceníky.
`getAllPricesForSale()` vrací jednotlivé ceny, ze kterých můžete spočítat průměr.
`getPriceRangeForSale()` vrací nejnižší a nejvyšší cenu vyhovujících variant v typu ceny určeném dotazem, i když
omezení `priceBetween` splňuje jen jedna varianta. Tyto hranice můžete zobrazit ve výpisu produktů například jako
„5 € až 6,50 €“.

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

V ceníku `Baseline` stojí všechny tři varianty svetru Jumper X-Mas Deer 26 €. Tričko T-Shirt I Rock se prodává od 10 €
a jeho nejdražší varianta stojí 21 €.

#### Druhý dotaz

- **ceníky:** `B`, `Baseline`, `C` (pořadí argumentů určuje prioritu ceníků)
- **platné v:** `1.11.2020 13:00:00`

**Očekávaný výsledek:**

| Produkt           | Prodejní cena | Rozpětí cen variant |
|-------------------|---------------|---------------------|
| T-Shirt I Rock    | €10           | €10 až €21          |
| Jumper X-Mas Deer | €26           | €26 až €26          |

Žádná cena v ceníku `B` není v listopadu platná. Pro každou variantu databázový stroj najde cenu v ceníku `Baseline`,
ještě než dojde k ceníku `C`. Prodejní ceny i rozpětí proto odpovídají prvnímu dotazu.

#### Třetí dotaz

- **ceníky:** `B`, `A`, `Baseline`, `C` (pořadí argumentů určuje prioritu ceníků)
- **platné v:** `2.1.2020 13:00:00`

**Očekávaný výsledek:**

| Produkt           | Prodejní cena | Rozpětí cen variant |
|-------------------|---------------|---------------------|
| T-Shirt I Rock    | €9            | €9 až €19           |
| Jumper X-Mas Deer | €18           | €18 až €22          |

Databázový stroj vybere pro modré a zelené varianty lednové ceny z ceníku `B` a pro červené varianty použije ceník
`A`. Prodejní cenu všech variant najde ještě před ceníky `Baseline` a `C`.

#### Čtvrtý dotaz

- **ceníky:** `B`, `A`, `Baseline`, `C` (pořadí argumentů určuje prioritu ceníků)
- **platné v:** `2.1.2020 13:00:00`
- **cena od** `€8` **do** `€11` (včetně obou hranic)

**Očekávaný výsledek:**

| Produkt        | Prodejní cena | Rozpětí cen variant |
|----------------|---------------|---------------------|
| T-Shirt I Rock | €9            | €9 až €19           |

Čtvrtý dotaz přidává ke třetímu omezení cenového rozpětí. Modrá varianta trička vyhoví cenou 9 €. Pro modrou a
červenou variantu svetru databázový stroj vybere ceny z ceníků s vyšší prioritou, takže jejich ceny 9 € z ceníku
`C` při porovnání s rozpětím nepoužije.

Pokud ponecháte stejné ceníky i čas vyhodnocení a zadáte rozpětí od 13 € do 15 € včetně, vyhoví červená varianta
trička s cenou 14 €. Tričko dál vrací prodejní cenu 9 € a rozpětí 9 € až 19 €. Všechny tři varianty svetru stojí
víc než 15 €.

## Rozšíření pro produktové sady

U <Term name="product set">produktové sady</Term> ukládejte ceny dílů k sadě a každému z nich přiřaďte jedinečné
`innerRecordId` (viz
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/PriceContract.java</SourceClass>).
Nastavte způsob zpracování vnitřních záznamů cen sady
(<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/PriceInnerRecordHandling.java</SourceClass>)
na `SUM`. Entita vybírá pro každý vyhovující díl jednu prodejní cenu podle výše uvedených pravidel pro ceníky.

Entita vypočítá prodejní cenu sady jako součet vybraných uložených cen dílů. Filtrování, řazení a cenové histogramy
používají součet indexovaných cen jednotlivých dílů. Hranice rozpětí v `getPriceRangeForSale()` tvoří ceny
nejlevnějšího a nejdražšího z vybraných dílů podle typu ceny v dotazu. Prodejní cenou je celková cena sady.

<Note type="warning">

Do celkové ceny se nezapočítá díl bez vyhovující prodejní ceny. Aby nabídka zahrnovala celou sadu, zkontrolujte,
že každý povinný díl má vyhovující indexovanou cenu v měnách, cenících a obdobích, pro které sadu nabízíte.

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

Prodejní cena sady je součtem prodejních cen jejích dílů.

#### Druhý dotaz

- **ceníky:** `B`, `A`, `Baseline`, `C` (pořadí argumentů určuje prioritu ceníků)
- **platné v:** `1.11.2020 13:00:00`

**Očekávaný výsledek:**

| Produkt | Prodejní cena              |
|---------|----------------------------|
| Drawer  | €470 (€100 + €140 + €230)  |
| Bed     | €690 (€260 + €220 + €210)  |

Žádná cena v ceníku `B` není v listopadu platná. Databázový stroj vezme cenu rámu a lamely čela postele z ceníku
`Baseline` a ceny ostatních dílů z ceníku `A`. Všechny ceny najde dřív, než dojde k ceníku `C`.

#### Třetí dotaz

- **ceníky:** `B`, `A`, `Baseline`, `C` (pořadí argumentů určuje prioritu ceníků)
- **platné v:** `2.1.2020 13:00:00`

**Očekávaný výsledek:**

| Produkt | Prodejní cena              |
|---------|----------------------------|
| Drawer  | €420 (€90 + €140 + €190)   |
| Bed     | €590 (€190 + €220 + €180)  |

Při lednovém vyhodnocení se použijí platné ceny z ceníku `B`. Pro úchytky a korpus se použijí ceny z ceníku `A`.

#### Čtvrtý dotaz

- **ceníky:** `B`, `A`, `Baseline`, `C` (pořadí argumentů určuje prioritu ceníků)
- **platné v:** `2.1.2020 13:00:00`
- **cena mezi:** `€0` a `€500`

**Očekávaný výsledek:**

| Produkt | Prodejní cena             |
|---------|---------------------------|
| Drawer  | €420 (€90 + €140 + €190)  |

Čtvrtý dotaz přidává ke třetímu omezení cenového rozpětí. Součet indexovaných cen dílů je u sady Drawer 420 €
a u sady Bed 590 €, takže rozpětí od 0 € do 500 € včetně vyhoví jen Drawer. Entita u ní také vrátí prodejní cenu
420 €, protože ceny jednotlivých dílů jsou v celých eurech.