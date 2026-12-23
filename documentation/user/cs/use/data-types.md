---
title: Datové typy
perex: Článek poskytuje úvod do datových typů v dotazovacím jazyce EvitaDB, včetně základních a složených typů, a obsahuje ukázky kódu pro demonstraci jejich použití.
date: '23.8.2023'
author: Ing. Jan Novotný
proofreading: done
preferredLang: java
translated: 'true'
commit: '1caae07d834ffb048038dae546f90e8a1bb42f2b'
---
Tento dokument uvádí všechny datové typy, které v evitaDB můžete použít k uložení dat pro klienta do
[atributů](data-model.md#atributy-unikátní-filtrovatelné-řaditelné-lokalizované)
nebo [asociovaných dat](data-model.md#asociovaná-data).

Existují dvě kategorie datových typů:

1. [jednoduché datové typy](#jednoduché-datové-typy), které lze použít jak pro
    [atributy](data-model.md#atributy-unikátní-filtrovatelné-řaditelné-lokalizované), tak pro
    [asociovaná data](data-model.md#asociovaná-data)
2. [komplexní datové typy](#komplexní-datové-typy), které lze použít pouze pro [asociovaná data](data-model.md#asociovaná-data)

## Jednoduché datové typy

<LS to="e,j">

evitaDB podporuje následující datové typy:

- [String](#string),
    formátovaný jako `"string"`
- [Byte](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/Byte.html),
    formátovaný jako `5`
- [Short](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/Short.html),
    formátovaný jako `5`
- [Integer](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/Integer.html),
    formátovaný jako `5`
- [Long](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/Long.html),
    formátovaný jako `5`
- [Boolean](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/Boolean.html),
    formátovaný jako `true`
- [Character](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/Character.html),
    formátovaný jako `'c'`
- [BigDecimal](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/math/BigDecimal.html),
    formátovaný jako `1.124`
- [OffsetDateTime](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/time/OffsetDateTime.html),
    formátovaný jako `2021-01-01T00:00:00+01:00`
- [LocalDateTime](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/time/LocalDateTime.html),
    formátovaný jako `2021-01-01T00:00:00`
- [LocalDate](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/time/LocalDate.html),
    formátovaný jako `2021-01-01`
- [LocalTime](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/time/LocalTime.html),
    formátovaný jako `00:00:00`
- [DateTimeRange](#datetimerange),
    formátovaný jako `[2021-01-01T00:00:00+01:00,2022-01-01T00:00:00+01:00]`
- [BigDecimalNumberRange](#numberrange),
    formátovaný jako `[1.24,78]`
- [LongNumberRange](#numberrange),
    formátovaný jako `[5,9]`
- [IntegerNumberRange](#numberrange),
    formátovaný jako `[5,9]`
- [ShortNumberRange](#numberrange),
    formátovaný jako `[5,9]`
- [ByteNumberRange](#numberrange),
    formátovaný jako `[5,9]`
- [Locale](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Locale.html),
    formátovaný jako jazykový tag `'cs-CZ'`
- [Currency](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Currency.html),
    formátovaný jako `'CZK'`
- [UUID](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/UUID.html),
    formátovaný jako `2fbbfcf2-d4bb-4db9-9658-acf1d287cbe9`
- [Predecessor](#predecessor),
    formátovaný jako `789`

</LS>
<LS to="c">

evitaDB podporuje následující datové typy:

- [string](#string),
  formátovaný jako `"string"`
- [byte](https://learn.microsoft.com/cs-cz/dotnet/api/system.byte),
  formátovaný jako `5`
- [short](https://learn.microsoft.com/en-us/dotnet/api/system.int16),
  formátovaný jako `5`
- [int](https://learn.microsoft.com/en-us/dotnet/api/system.int32),
  formátovaný jako `5`
- [long](https://learn.microsoft.com/en-us/dotnet/api/system.int64),
  formátovaný jako `5`
- [bool](https://learn.microsoft.com/en-us/dotnet/csharp/language-reference/builtin-types/bool),
  formátovaný jako `true`
- [char](https://learn.microsoft.com/en-us/dotnet/csharp/language-reference/builtin-types/char),
  formátovaný jako `'c'`
- [decimal](https://learn.microsoft.com/en-us/dotnet/api/system.decimal),
  formátovaný jako `1.124`
- [DateTimeOffset](https://learn.microsoft.com/en-us/dotnet/api/system.datetimeoffset),
  formátovaný jako `2021-01-01T00:00:00+01:00`
- [DateTime](https://learn.microsoft.com/en-us/dotnet/api/system.datetime),
  formátovaný jako `2021-01-01T00:00:00`
- [DateOnly](https://learn.microsoft.com/en-us/dotnet/api/system.dateonly),
  formátovaný jako `2021-01-01`
- [TimeOnly](https://learn.microsoft.com/en-us/dotnet/api/system.timeonly),
  formátovaný jako `00:00:00`
- [DateTimeRange](#datetimerange),
  formátovaný jako `[2021-01-01T00:00:00+01:00,2022-01-01T00:00:00+01:00]`
- [DecimalNumberRange](#numberrange),
  formátovaný jako `[1.24,78]`
- [LongNumberRange](#numberrange),
  formátovaný jako `[5,9]`
- [IntegerNumberRange](#numberrange),
  formátovaný jako `[5,9]`
- [ShortNumberRange](#numberrange),
  formátovaný jako `[5,9]`
- [ByteNumberRange](#numberrange),
  formátovaný jako `[5,9]`
- [CultureInfo](https://learn.microsoft.com/en-us/dotnet/api/system.globalization.cultureinfo),
  formátovaný jako jazykový tag `'cs-CZ'`
- [Currency](https://github.com/FgForrest/evitaDB-C-Sharp-client/blob/master/EvitaDB.Client/DataTypes/Currency.cs),
  formátovaný jako `'CZK'`
- [GUID](https://learn.microsoft.com/en-us/dotnet/api/system.guid),
  formátovaný jako `2fbbfcf2-d4bb-4db9-9658-acf1d287cbe9`
- [Predecessor](#predecessor),
  formátovaný jako `789`

</LS>
<LS to="g,r">

Datové typy vycházejí z typů Javy, které evitaDB používá interně. Liší se pouze způsobem zápisu.
evitaDB podporuje následující datové typy:

- [String](#string),
    formátovaný jako `'string'`
- [Byte](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/Byte.html),
    formátovaný jako `5`
- [Short](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/Short.html),
    formátovaný jako `5`
- [Integer](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/Integer.html),
    formátovaný jako `5`
- [Long](#long),
    formátovaný jako `"5"`
- [Boolean](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/Boolean.html),
    formátovaný jako `true`
- [Character](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/Character.html),
    formátovaný jako `"c"`
- [BigDecimal](#bigdecimal),
    formátovaný jako `"1.124"`
- [OffsetDateTime](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/time/OffsetDateTime.html),
    formátovaný jako `"2021-01-01T00:00:00+01:00"`
- [LocalDateTime](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/time/LocalDateTime.html),
    formátovaný jako `"2021-01-01T00:00:00"`
- [LocalDate](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/time/LocalDate.html),
    formátovaný jako `"2021-01-01"`
- [LocalTime](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/time/LocalTime.html),
    formátovaný jako `"00:00:00"`
- [DateTimeRange](#datetimerange),
    formátovaný jako `["2021-01-01T00:00:00+01:00", "2022-01-01T00:00:00+01:00"]`
- [BigDecimalNumberRange](#numberrange),
    formátovaný jako `["1.24", "78"]`
- [LongNumberRange](#numberrange),
    formátovaný jako `["5", "9"]`
- [IntegerNumberRange](#numberrange),
    formátovaný jako `[5, 9]`
- [ShortNumberRange](#numberrange),
    formátovaný jako `[5, 9]`
- [ByteNumberRange](#numberrange),
    formátovaný jako `[5, 9]`
- [Locale](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Locale.html),
    formátovaný jako jazykový tag `"cs-CZ"`
- [Currency](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Currency.html),
    formátovaný jako `"CZK"`
- [UUID](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/UUID.html),
    formátovaný jako `"2fbbfcf2-d4bb-4db9-9658-acf1d287cbe9"`
- [Predecessor](#predecessor),
  formátovaný jako `789`

</LS>

<LS to="j,g,r,c">

Pole hodnot jednoduchého typu je také jednoduchý datový typ. Do pole lze uložit hodnoty kteréhokoli jednoduchého
typu. Schéma jednoho *atributu* nebo položky *asociovaných dat* však určuje buď typ pole, nebo typ jednotlivé hodnoty.
Pokud schéma očekává pole celých čísel, nelze uložit samotné celé číslo. A pokud očekává jednotlivé celé číslo,
nelze uložit pole.

<Note type="warning">
evitaDB uchovává veškerá indexovaná data v operační paměti. Důrazně proto doporučujeme vybírat nejmenší datové
typy, které se pro vaše data hodí. Spotřebu paměti se snažíme snížit, ale volba datového typu i toho, zda atribut
potřebujete filtrovat nebo podle něj řadit, je na vás. Filtrování i řazení vyžaduje index v paměti.
</Note>

</LS>

<LS to="j">

<Note type="info">

Aplikační logika spojená s datovými typy evitaDB se nachází ve třídě
<SourceClass>evita_common/src/main/java/io/evitadb/dataType/EvitaDataTypes.java</SourceClass>.

</Note>

</LS>

<LS to="c">

<Note type="info">

Aplikační logika spojená s datovými typy evitaDB se nachází ve třídě
<SourceClass>EvitaDB.Client/DataTypes/EvitaDataTypes.cs</SourceClass>.

</Note>

</LS>

### String

<LS to="j,e,g,r">
evitaDB interně používá pro [řetězce](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/String.html)
kódování [UTF-8](https://en.wikipedia.org/wiki/UTF-8). Totéž kódování implicitně používá dotazovací jazyk i další
vstupní a výstupní rozhraní evitaDB.
</LS>
<LS to="c">
evitaDB interně používá pro [řetězce](https://learn.microsoft.com/en-us/dotnet/api/system.string)
kódování [UTF-8](https://en.wikipedia.org/wiki/UTF-8). Totéž kódování implicitně používá dotazovací jazyk i další
vstupní a výstupní rozhraní evitaDB.
</LS>

<LS to="g,r">

### Long

Datový typ [long](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/Long.html) představuje v Javě
64bitové celé číslo. Při čtení velkých čísel z JSONu může v některých jazycích, například v
[JavaScriptu](https://stackoverflow.com/a/17320771), výchozí číselný typ ztratit přesnost.
Hodnoty typu long proto zapisujeme jako řetězce. Klient tak může načíst celé číslo bez omezení daných výchozím
číselným typem svého jazyka.

### BigDecimal

evitaDB podporuje datový typ [BigDecimal](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/math/BigDecimal.html)
místo typů float a double, běžných ve většině programovacích jazyků. Pro finanční výpočty totiž typy float a double
nemají dostatečnou přesnost. Ze stejného důvodu zapisujeme hodnoty BigDecimal jako řetězce. JSON sice do určité
míry dovoluje přesnost zachovat, ale nemůžeme zaručit, že klient číslo načte do typu s potřebnou přesností.

</LS>

### Datum a čas

<LS to="j,e,g,r">
*Lokální* varianty data a času, například
[LocalDateTime](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/time/LocalDateTime.html),
lze přímo použít jako datové typy atributů. Atribut typu `LocalDateTime` ukládá a vrací zadané lokální datum a čas.
Schéma entity uvádí typ `LocalDateTime`, ať ho nadefinujete předem, nebo ho databáze odvodí z první zapsané hodnoty.

Lokální datum a čas neobsahuje posun vůči UTC, takže samo o sobě neurčuje konkrétní okamžik. Klienti v různých
časových pásmech přečtou stejný údaj na hodinách, který v každém pásmu označuje jiný okamžik. To se hodí například
pro otevírací dobu nebo opakující se rozvrh. Pokud data závisejí na časovém pásmu, použijte na straně klienta přímo
[OffsetDateTime](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/time/OffsetDateTime.html)
a od začátku zadávejte posun vůči UTC výslovně.

Hodnoty `OffsetDateTime` evitaDB porovnává, řadí a indexuje podle okamžiku, který označují. Hodnoty se stejným
okamžikem a různým posunem vůči UTC, například `2024-01-01T11:00+02:00` a `2024-01-01T10:00+01:00`, mají při řazení
stejnou váhu, ať řadíte podle samotného atributu, nebo podle složeného atributu pro řazení, který ho obsahuje.
Při shodě rozhodne další složka složeného atributu nebo primární klíč v daném směru řazení. Načtená hodnota si
zachová zadaný posun.
</LS>
<LS to="c">
Pro *lokální* varianty data a času, jako je [DateTime](https://learn.microsoft.com/en-us/dotnet/api/system.datetime),
používá evitaDB vždy výchozí systémové časové pásmo serveru. Výchozí časové pásmo Javy můžete nastavit
[několika způsoby](https://www.baeldung.com/java-jvm-time-zone). Pokud data závisejí na časovém pásmu, doporučujeme
na straně klienta pracovat přímo s [DateTimeOffset](https://learn.microsoft.com/en-us/dotnet/api/system.datetimeoffset)
a od začátku výslovně zadávat posun vůči UTC.

Hodnoty `DateTimeOffset` evitaDB porovnává, řadí a indexuje podle okamžiku, který označují. Hodnoty se stejným
okamžikem a různým posunem vůči UTC, například `2024-01-01T11:00+02:00` a `2024-01-01T10:00+01:00`, mají při řazení
stejnou váhu, ať řadíte podle samotného atributu, nebo podle složeného atributu pro řazení, který ho obsahuje.
Při shodě rozhodne další složka složeného atributu nebo primární klíč v daném směru řazení. Načtená hodnota si
zachová zadaný posun.
</LS>

<Note type="question">

<LS to="j,e,g,r">
<NoteTitle toggles="true">

##### Proč pro časové údaje interně používáme OffsetDateTime?
</NoteTitle>
</LS>

<LS to="c">
<NoteTitle toggles="true">

##### Proč pro časové údaje interně používáme DateTimeOffset?
</NoteTitle>
</LS>

Databáze se liší v tom, jak pracují s časovými pásmy a posunem vůči UTC. Nastavovat časové pásmo v relaci nebo
v konfiguraci databáze nám připadalo nepraktické a náchylné k chybám. Nejlepší by bylo ukládat a načítat datum
a čas s časovým pásmem, některá prostředí však mají potíže s
[parsováním](https://developer.mozilla.org/en-US/docs/Web/JavaScript/Reference/Global_Objects/Date/parse).
Širokou podporu má podle všeho jen datum s posunem vůči UTC. Pro naše účely posun stačí, protože už při zápisu
umožňuje jednoznačně určit okamžik.

</Note>

#### Přesnost na milisekundy

<LS to="j,e,g,r">
evitaDB ukládá a porovnává časové hodnoty s **milisekundovou** přesností. Hodnoty `OffsetDateTime`, `LocalDateTime`
a `LocalTime` zkrátí na celé milisekundy při zápisu atributu i při použití v argumentu omezení dotazu.
Číslice za hranicí milisekund zahodí a už je nelze načíst.

Zkrácení se v obou případech provádí záměrně. Kdyby se zkracovala jen ukládaná hodnota, dotaz s nanosekundovou
přesností by hledal hodnotu, která už v databázi není, a filtr by bez upozornění vrátil prázdný výsledek. Hodnotu
`2026-05-20T12:19:26.123456789Z` evitaDB uloží jako `2026-05-20T12:19:26.123Z`. Dotaz ji najde i s původní hodnotou,
protože oba údaje mají při porovnání stejnou přesnost. Hodnoty, které se liší jen v číslicích za hranicí milisekund,
se při porovnání a řazení považují za shodné a sdílejí jednu položku indexu.

Stejné pravidlo platí pro [DateTimeRange](#datetimerange). Při porovnávání, řazení a hledání shod pracuje databáze
s hranicemi v milisekundové přesnosti. Dva intervaly, jejichž hranice se liší jen v číslicích za hranicí milisekund,
jsou si při porovnání i řazení rovny a sdílejí jednu položku indexu. Interval uchovává i přesnější číslice zadaných
hranic, ale databáze k nim nepřihlíží. Pokud se hranice liší o milisekundu nebo více, jde o různé intervaly,
i když hranice spadají do stejné sekundy.

Výjimkou je `LocalDate`, který obsahuje pouze datum, takže u něj není co zkracovat.

evitaDB uchovává každou časovou hodnotu jako 64bitový celočíselný počet milisekund od epochy. Rozsah sahá přibližně
292 milionů let na obě strany od roku 1970, takže pokrývá všechna běžná kalendářní data. Hodnotu mimo rozsah
databáze nahradí hodnotou nejbližší hranice. V praxi jde jen o krajní hodnoty JDK, například `OffsetDateTime.MAX`,
které tak fungují jako značky „odjakživa“ nebo „do nekonečna“.

<Note type="info">

<NoteTitle toggles="true">

##### Co se přesně stane s hodnotou mimo tento rozsah?
</NoteTitle>

Rozsah sahá od `-292275055-05-16T16:47:06Z` do `+292278994-08-17T07:12:54.999Z`. Hodnoty typu `OffsetDateTime`
nebo `LocalDateTime` mimo tento rozsah databáze nahradí nejbližší podporovanou hodnotou, ať jde o atribut, nebo
argument omezení dotazu. Týká se to krajních hodnot JDK `LocalDateTime.MIN` a `LocalDateTime.MAX` i jejich
protějšků v typu `OffsetDateTime`. Hodnotu `OffsetDateTime.MAX` databáze uloží a načte jako nejpozdější podporovaný
okamžik a zachová její posun `-18:00` (`+292278994-08-16T13:12:54.999-18:00`). Omezení
`attributeEquals("validUntil", OffsetDateTime.MAX)` ji najde, protože se jeho argument upraví na stejnou hodnotu.
U typu `LocalDateTime` se lokální datum a čas pro tento účel bere jako čas v UTC. Také hranice `DateTimeRange`
mimo podporovaný rozsah se omezí na nejbližší krajní hodnotu a chová se stejně jako nezadaná hranice.

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Jak API gRPC přenáší extrémní hodnoty?
</NoteTitle>

API gRPC má užší rozsah. Časové hodnoty přenáší jako typ protobuf `Timestamp`, který pokrývá hodnoty od
`0001-01-01T00:00:00Z` do `9999-12-31T23:59:59.999999999Z`. Hodnotu mimo rozsah server odešle jako první
nebo poslední sekundu rozsahu. Při příjmu server převede přesnou hodnotu `0001-01-01T00:00:00Z` a každou hodnotu
v poslední sekundě rozsahu na krajní hodnotu `MIN` nebo `MAX` příslušného typu. U typu `LocalDate` takto
zpracuje první nebo poslední den rozsahu. Ostatní okamžiky roku 1 nebo 9999 uloží v podobě, v jaké dorazily.
Klient pro Javu tedy po zápisu `OffsetDateTime.MAX` načte zpět `OffsetDateTime.MAX`, zatímco vestavěné API
vrátí hodnotu omezenou na interní rozsah.

</Note>

</LS>
<LS to="c">
evitaDB ukládá a porovnává časové hodnoty s **milisekundovou** přesností. Hodnoty `DateTimeOffset`, `DateTime`
a `TimeOnly` zkrátí na celé milisekundy při zápisu atributu i při použití v argumentu omezení dotazu.
Číslice za hranicí milisekund zahodí a už je nelze načíst.

Zkrácení se v obou případech provádí záměrně. Kdyby se zkracovala jen ukládaná hodnota, přesnější dotaz by hledal
hodnotu, která už v databázi není, a filtr by bez upozornění vrátil prázdný výsledek. Hodnotu
`2026-05-20T12:19:26.1234567Z` evitaDB uloží jako `2026-05-20T12:19:26.123Z`. Dotaz ji najde i s původní hodnotou,
protože oba údaje mají při porovnání stejnou přesnost. Hodnoty, které se liší jen v číslicích za hranicí milisekund,
se při porovnání a řazení považují za shodné a sdílejí jednu položku indexu.

Stejné pravidlo platí pro [DateTimeRange](#datetimerange). Při porovnávání, řazení a hledání shod pracuje databáze
s hranicemi v milisekundové přesnosti. Dva intervaly, jejichž hranice se liší jen v číslicích za hranicí milisekund,
jsou si při porovnání i řazení rovny a sdílejí jednu položku indexu. Interval uchovává i přesnější číslice zadaných
hranic, ale databáze k nim nepřihlíží. Pokud se hranice liší o milisekundu nebo více, jde o různé intervaly,
i když hranice spadají do stejné sekundy.

Výjimkou je `DateOnly`, který obsahuje pouze datum, takže u něj není co zkracovat.

evitaDB uchovává každou časovou hodnotu jako 64bitový celočíselný počet milisekund od epochy. Rozsah sahá přibližně
292 milionů let na obě strany od roku 1970, takže pokrývá všechny hodnoty typů `DateTime` a `DateTimeOffset`.
Hodnoty `DateTime.MinValue` a `DateTime.MaxValue` fungují jako značky „odjakživa“ a „do nekonečna“.

<Note type="info">

<NoteTitle toggles="true">

##### Jak se ukládají hodnoty `DateTime.MinValue` a `DateTime.MaxValue`?
</NoteTitle>

Časové hodnoty se na server posílají jako typ protobuf `Timestamp` s rozsahem od `0001-01-01T00:00:00Z` do
`9999-12-31T23:59:59.999999999Z`. Přesná hodnota `0001-01-01T00:00:00Z` (`DateTime.MinValue`) nebo kterákoli hodnota
z poslední sekundy rozsahu (včetně `DateTime.MaxValue`) znamená „odjakživa“ nebo „do nekonečna“. Server ji převede
na nejbližší hranici svého interního rozsahu, ať jde o atribut, nebo argument omezení dotazu. Dotaz s hodnotou
`DateTime.MaxValue` proto najde atribut zapsaný s hodnotou `DateTime.MaxValue`. Server takovou hodnotu odešle zpět
jako `0001-01-01T00:00:00Z` nebo `9999-12-31T23:59:59Z`. Pro typ `DateOnly` platí stejné pravidlo na úrovni dnů.
Zvláštní význam mají hodnoty `0001-01-01` a `9999-12-31`. Ostatní okamžiky roku 1 nebo 9999 server uloží
v podobě, v jaké dorazily.

</Note>

</LS>

### DateTimeRange

<LS to="j,e,g,r">
DateTimeRange představuje konkrétní implementaci
<SourceClass>evita_common/src/main/java/io/evitadb/dataType/Range.java</SourceClass>, která používá pro obě hranice
typ [OffsetDateTime](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/time/OffsetDateTime.html).
Datum a čas s posunem vůči UTC se zapisují ve formátu ISO. Databáze obě hranice porovnává s
[milisekundovou přesností](#přesnost-na-milisekundy).
</LS>
<LS to="c">
DateTimeRange představuje konkrétní implementaci
<SourceClass>EvitaDB.Client/DataTypes/Range.cs</SourceClass>, která používá pro obě hranice
typ [DateTimeOffset](https://learn.microsoft.com/en-us/dotnet/api/system.datetimeoffset).
Datum a čas s posunem vůči UTC se zapisují ve formátu ISO. Databáze obě hranice porovnává s
[milisekundovou přesností](#přesnost-na-milisekundy).
</LS>

**Zápis intervalu**

- pokud jsou zadány obě hranice:

<LS to="e,j,c">

```plain
[2021-01-01T00:00:00+01:00,2022-01-01T00:00:00+01:00]
```

</LS>
<LS to="g,r">

```json
["2021-01-01T00:00:00+01:00","2022-01-01T00:00:00+01:00"]
```

</LS>

- pokud je zadána levá hranice (od):

<LS to="e,j,c">

```plain
[2021-01-01T00:00:00+01:00,]
```

</LS>
<LS to="g,r">

```json
["2021-01-01T00:00:00+01:00",null]
```

</LS>

- pokud je zadána pravá hranice (do):

<LS to="e,j,c">

```plain
[,2022-01-01T00:00:00+01:00]
```

</LS>
<LS to="g,r">

```json
[null,"2022-01-01T00:00:00+01:00"]
```

</LS>

### NumberRange

<LS to="j,e,g,r">
NumberRange představuje konkrétní implementaci
<SourceClass>evita_common/src/main/java/io/evitadb/dataType/Range.java</SourceClass>
definující hranice pomocí typů odvozených od [Number](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/Number.html).
Podporuje typy Byte, Short, Integer, Long a BigDecimal.

Obě hranice číselného intervalu musí mít stejný typ. Nelze například použít BigDecimal jako dolní hranici
a Byte jako horní hranici.

</LS>
<LS to="c">
NumberRange představuje konkrétní implementaci
<SourceClass>EvitaDB.Client/DataTypes/Range.cs</SourceClass>
definující hranice pomocí podporovaných číselných typů. Patří mezi ně byte, short, int, long a decimal.

Obě hranice číselného intervalu musí mít stejný typ. Nelze například použít decimal jako dolní hranici
a byte jako horní hranici.

</LS>

**Zápis intervalu**

- pokud jsou zadány obě hranice:

<LS to="e,j,c">

```plain
[1,3.256]
```

</LS>
<LS to="g,r">

```json
["1","3.256"]
```
</LS>

- pokud je zadána levá hranice (od):

<LS to="e,j,c">

```plain
[1,]
```

</LS>
<LS to="g,r">

```json
["1",null]
```

</LS>

- pokud je zadána pravá hranice (do):

<LS to="e,j,c">

```plain
[,3.256]
```

</LS>
<LS to="g,r">

```json
[null,"3.256"]
```

</LS>

### Predecessor

<LS to="e,j,r,g"><SourceClass>evita_common/src/main/java/io/evitadb/dataType/Predecessor.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/DataTypes/Predecessor.cs</SourceClass></LS> je speciální datový typ,
který v jednosměrně vázaném seznamu entit stejného typu ukazuje na předchozí entitu. Pro první prvek seznamu
se používá konstanta `Predecessor#HEAD`. Tento typ lze použít pouze v
[atributech](data-model.md#atributy-unikátní-filtrovatelné-řaditelné-lokalizované) entity nebo její reference
na jinou entitu. Hodí se k řazení entit, filtrování podle něj však není možné.

<LS to="g,r">

Pro atributy `Predecessor` a `ReferencedEntityPredecessor` GraphQL a REST přijímají a vracejí primární klíč předchůdce
jako celé číslo. Pro první prvek řetězce použijte hodnotu `-1`.

</LS>

#### Proč při řazení používáme spojové seznamy

Spojový seznam se hodí k řazení entit v databázi s velkým množstvím dat. Vložení nového prvku do spojového seznamu
trvá konstantní čas a vyžaduje jen dvě změny:

1) Vložíte nový prvek, který ukazuje na existující prvek jako na svého předchůdce.
2) Původního následníka upravíte tak, aby ukazoval na nový prvek.

Přesun nebo odebrání prvku spojového seznamu také trvá konstantní čas a vyžaduje podobné dvě změny. Náhodný
přístup (například získání prvku na n-té pozici) i průchod seznamem jsou pomalé, protože vyžadují mnoho přístupů
do různých částí paměti. Tyto nevýhody lze zmírnit uložením primárních klíčů ve správném pořadí do pole
nebo binárního stromu.

<Note type="info">

<NoteTitle toggles="true">

##### Existuje lepší způsob, jak udržovat seřazený seznam entit?
</NoteTitle>

Existují i jiné způsoby, ale každý má své nevýhody. Některé shrnuje
[článek „Keeping an ordered collection in PostgreSQL“ od Nicolase Goye](https://medium.com/the-missing-bit/keeping-an-ordered-collection-in-postgresql-9da0348c4bbe).
Došli jsme k podobnému závěru a vybrali spojový seznam:

- Nevyžaduje hromadné aktualizace okolních entit ani občasné přeskupování.
- Nekomplikuje logiku klienta a dobře funguje s přetahováním položek v uživatelském rozhraní.
- Na každý prvek seznamu potřebuje jen jednu hodnotu typu <LS to="e,j,r,g">[int](https://docs.oracle.com/javase/tutorial/java/nutsandbolts/datatypes.html)</LS><LS to="c">[int](https://learn.microsoft.com/en-us/dotnet/api/system.int32)</LS>
  (4 B).

</Note>

#### Udržování konzistence spojového seznamu

Při sestavování spojového seznamu může být obtížné zachovat konzistenci, zejména ve
[fázi prvotního plnění](api/write-data.md#hromadné-indexování), kdy obnovujete data z externího primárního úložiště.
Aby byl seznam konzistentní po každém zápisu, museli byste vložit nejprve první entitu, potom jejího následníka
a tak dále. To bývá obtížné, a pokud dvěma atributy předchůdce určujete různé pořadí týchž entit, nelze to provést.

Spojový seznam proto snese dočasné nekonzistence a po doplnění chybějících dat se vrátí do konzistentního stavu.
Připouští následující případy:

- více počátečních prvků
- více následníků pro jednoho předchůdce
- cyklické závislosti, kdy počáteční prvek ukazuje na některého ze svých následníků

Pokud atribut předchůdce není konzistentní, databáze seřadí entity podle následujícího pořadí řetězců:

1) Řetězce začínající počátečním prvkem (od nejdelšího po nejkratší).
2) Řetězce s prvky se stejným předchůdcem (od nejdelšího po nejkratší).
3) Řetězce s cyklickými závislostmi (od nejdelšího po nejkratší).

Po opravě závislostí se obnoví správné pořadí.
<SourceClass>evita_engine/src/main/java/io/evitadb/index/attribute/ChainIndex.java</SourceClass> bude obsahovat pouze
jeden řetězec správně seřazených prvků a jeho metoda `isConsistent()` vrátí hodnotu true.

Databáze připouští nekonzistentní stav i v transakční fázi. Doporučujeme však všechny dotčené prvky aktualizovat
v jedné transakci. Na pořadí aktualizací nezáleží. Spojový seznam tak zůstane konzistentní pro všechny ostatní
transakce.

## Komplexní datové typy

<LS to="e,j,c">

Mezi komplexní typy patří typy, které neodpovídají žádnému z [jednoduchých typů evitaDB](#jednoduché-datové-typy)
ani jejich polím. Databáze komplexní typy ukládá do struktury
<LS to="e,j"><SourceClass>evita_common/src/main/java/io/evitadb/dataType/ComplexDataObject.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/DataTypes/ComplexDataObject.cs</SourceClass></LS>. Struktura se záměrně podobá
formátu JSON, aby šla snadno převést do JSONu a také přijmout a uložit libovolný platný dokument JSON.

</LS>

<LS to="g,r">

Mezi komplexní typy patří typy, které neodpovídají žádnému z [jednoduchých typů evitaDB](#jednoduché-datové-typy)
ani jejich polím. Zapisují se jako objekty JSON, takže mohou mít libovolnou strukturu a lze je snadno serializovat
i deserializovat. Vlastnosti komplexního typu mohou mít jen typy, které podporuje samotný JSON. Datum a čas
můžete například zapsat jako řetězec stejně jako u [jednoduchých datových typů](#jednoduché-datové-typy). Databáze
ho však uloží jako obyčejný řetězec, protože nezná konkrétní datový typ, a na straně klienta ho musíte převést ručně.

</LS>

<LS to="j">

Komplexní typ v Javě je serializovatelná třída mimo balíček `java`, pro kterou neexistuje přímá podpora jako pro
[jednoduché datové typy](#jednoduché-datové-typy). Do evitaDB například nelze uložit `java.net.URL`. Je sice
serializovatelná, ale patří do balíčku `java` a mezi [jednoduché datové typy](#jednoduché-datové-typy) nepatří.
Komplexní typy slouží pro klientské třídy POJO, které nesou větší objem dat nebo k datům přidávají jednoduchou logiku.

</LS>
<LS to="c">

Komplexní typ v C# je record mimo `built-in` typy C#, pro který neexistuje přímá podpora jako pro
[jednoduché datové typy](#jednoduché-datové-typy). Do evitaDB například nelze uložit `System.Uri`, přestože
implementuje rozhraní ISerializable. Patří totiž mezi `built-in` typy `C#` a mezi
[jednoduché datové typy](#jednoduché-datové-typy) nepatří. Komplexní typy slouží pro klientské třídy POCO,
které nesou větší objem dat nebo k datům přidávají jednoduchou logiku.

</LS>

<LS to="e,j">

<Note type="info">
Asociovaná data mohou obsahovat i pole komplexních objektů. Databáze takové pole uloží jako jeden `ComplexDataObject`,
který má v kořeni pole s jednou položkou pro každý objekt. Komplexní objekty nemají vlastní typ pole a schéma
asociovaných dat uvádí typ `ComplexDataObject`. Buildery entit převedou pole objektů do této podoby automaticky.
Proxy objekty entit takto převádějí pole i kolekce. Pole instancí `ComplexDataObject` (`ComplexDataObject[]`)
databáze jako hodnotu asociovaných dat odmítne.
</Note>

### Podporované typy vlastností

- jakýkoliv [jednoduchý typ evitaDB](#jednoduché-datové-typy)
- jakýkoliv jiný komplexní typ (další vnitřní POJO)
- generické [seznamy](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/List.html)
- generické [množiny](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Set.html)
- generické [mapy](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Map.html)
- jakékoliv pole [jednoduchých typů evitaDB](#jednoduché-datové-typy) nebo [komplexních typů](#komplexní-datové-typy)

</LS>
<LS to="c">

<Note type="info">
Asociovaná data mohou obsahovat i pole komplexních objektů. Databáze takové pole uloží jako jeden `ComplexDataObject`,
který má v kořeni pole s jednou položkou pro každý objekt. Komplexní objekty nemají vlastní typ pole a schéma
asociovaných dat uvádí typ `ComplexDataObject`.
</Note>

### Podporované typy vlastností

- jakýkoliv [jednoduchý typ evitaDB](#jednoduché-datové-typy)
- jakýkoliv jiný komplexní typ (další vnitřní POCO)
- generické [seznamy](https://learn.microsoft.com/en-us/dotnet/api/system.collections.generic.ilist-1)
- generické [množiny](https://learn.microsoft.com/en-us/dotnet/api/system.collections.generic.iset-1)
- generické [slovníky](https://learn.microsoft.com/cs-cz/dotnet/api/system.collections.idictionary)
- jakékoliv pole [jednoduchých typů evitaDB](#jednoduché-datové-typy) nebo [komplexních typů](#komplexní-datové-typy)

</LS>
<LS to="g,r">

<Note type="info">
Asociovaná data mohou obsahovat i pole komplexních objektů. Databáze takové pole uloží jako jedinou hodnotu
`ComplexDataObject` s polem uvnitř. Komplexní objekty nemají vlastní typ pole.
</Note>

</LS>

<LS to="c">

### Serializace

Do komplexního typu se serializují všechny veřejné vlastnosti s veřejným getterem i setterem, pokud nemají
atribut <SourceClass>EvitaDB.Client/DataTypes/Data/NonSerializableDataAttribute.cs</SourceClass>.
Viz následující příklad:

<SourceCodeTabs local>
[Asociovaná data jako POCO](/documentation/user/en/use/examples/dto.cs)
</SourceCodeTabs>

Komplexní typ uložíte do entity takto:

<SourceCodeTabs requires="/documentation/user/en/use/examples/dto.java,/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java,/documentation/user/en/get-started/example/define-catalog-with-schema.java,/documentation/user/en/use/api/example/open-session-manually.java" local>

[Uložení asociovaných dat do entity](/documentation/user/en/use/examples/storing.cs)

</SourceCodeTabs>

Pokud některou vlastnost nelze serializovat, klient vyvolá výjimku
<SourceClass>EvitaDB.Client/Exceptions/EvitaInvalidUsageException.cs</SourceClass>.

### Deserializace

Komplexní typ z entity načtete takto:

<SourceCodeTabs requires="/documentation/user/en/use/examples/storing.java" local>

[Načtení asociovaných dat z entity](/documentation/user/en/use/examples/loading.cs)

</SourceCodeTabs>

Komplexní typy se interně převádějí na typ
<SourceClass>EvitaDB.Client/DataTypes/ComplexDataObject.cs</SourceClass>,
který lze bezpečně uložit do úložiště evitaDB. Serializace a deserializace chrání před ztrátou dat a umožňují
měnit datový model.

Při deserializaci mohou nastat dvě výjimky:

- [FormatException](https://learn.microsoft.com/en-us/dotnet/api/System.FormatException)
  nastane, pokud některá vlastnost neodpovídá zadanému [kontraktu](#podporované-typy-vlastností)
  a nelze ji deserializovat.
- [InvalidCastException](https://learn.microsoft.com/en-us/dotnet/api/System.InvalidCastException)
  nastane, pokud některá data nelze deserializovat, protože cílové třídě chybí metoda pro nastavení hodnoty.

</LS>

<LS to="j">

### Serializace

Do komplexního typu se serializují všechny
[vlastnosti splňující pravidla pojmenování JavaBean](https://www.baeldung.com/java-pojo-class#what-is-a-javabean),
které mají getter i setter (metody `get` a `set`) a nemají anotaci
<SourceClass>evita_common/src/main/java/io/evitadb/dataType/data/NonSerializedData.java</SourceClass>. Ukazuje to příklad:

<SourceCodeTabs local>
[Asociovaná data jako POJO](/documentation/user/en/use/examples/dto.java)
</SourceCodeTabs>

Komplexní typ uložíte do entity takto:

<SourceCodeTabs requires="/documentation/user/en/use/examples/dto.java,/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java,/documentation/user/en/get-started/example/define-catalog-with-schema.java,/documentation/user/en/use/api/example/open-session-manually.java" local>

[Uložení asociovaných dat do entity](/documentation/user/en/use/examples/storing.java)

</SourceCodeTabs>

Anotace můžete umístit na metody i na pole. Pokud používáte [Lombok](https://projectlombok.org/),
můžete třídu jednoduše definovat takto:

<SourceCodeTabs local>
[Asociovaná data jako POJO s Lombokem](/documentation/user/en/use/examples/dto-lombok.java)
</SourceCodeTabs>

Pokud některou vlastnost nelze serializovat, evitaDB vyvolá výjimku
<SourceClass>evita_common/src/main/java/io/evitadb/dataType/exception/SerializationFailedException.java</SourceClass>.

#### Generické kolekce

V komplexních typech můžete používat kolekce, pokud lze při deserializaci z jejich generických parametrů určit
konkrétní typy. Ukazuje to následující příklad:

<SourceCodeTabs local>
[Asociovaná data jako POJO s kolekcemi](/documentation/user/en/use/examples/dto-collection.java)
</SourceCodeTabs>

Instanci této třídy lze serializovat i deserializovat.

<Note type="warning">
Každý generický parametr kolekce musí určovat konkrétní třídu. Zástupné typové parametry nejsou podporovány.
Komplexním typem může být i neměnná třída, která přijímá hodnoty vlastností v konstruktoru. Takovou třídu zkompilujte
pomocí javac s argumentem `-parameters` a parametry konstruktoru pojmenujte stejně jako vlastnosti zpřístupněné
gettery. Tento postup dobře funguje s [anotací @Data z Lomboku](https://projectlombok.org/features/Data).
</Note>

#### Doporučení pro testování

Serializace metody, které nedodržují konvence JavaBeans, bez upozornění přeskočí. Důrazně proto doporučujeme
v jednotkovém testu asociovaná data uložit, znovu načíst a ověřit, že se uložily všechny potřebné údaje:

``` java
@Test
void verifyProductStockAvailabilityIsProperlySerialized() {
    final EntityBuilder entity = new InitialEntityBuilder("product");
    final ProductStockAvailability beforeStore = new ProductStockAvailability();
    entity.setAssociatedData("stockAvailability", beforeStore);
    //some custom logic to load proper entity
    final SealedEntity loadedEntity = entity();
    final ProductStockAvailability afterLoad = loadedEntity.getAssociatedData(
        "stockAvailability", ProductStockAvailability.class
    );
    assertEquals(
        beforeStore, afterLoad,
        "ProductStockAvailability was not entirely serialized!"
    );
}
```

### Deserializace

Komplexní typ z entity načtete takto:

<SourceCodeTabs requires="/documentation/user/en/use/examples/storing.java" local>

[Načtení asociovaných dat z entity](/documentation/user/en/use/examples/loading.java)

</SourceCodeTabs>

Komplexní typy se interně převádějí na typ
<SourceClass>evita_common/src/main/java/io/evitadb/dataType/ComplexDataObject.java</SourceClass>,
který lze bezpečně uložit do úložiště evitaDB. Serializace a deserializace chrání před ztrátou dat a umožňují
měnit datový model.

Při deserializaci mohou nastat dvě výjimky:

- <SourceClass>evita_common/src/main/java/io/evitadb/dataType/exception/UnsupportedDataTypeException.java</SourceClass>
  nastane, pokud některá vlastnost neodpovídá zadanému [kontraktu](#podporované-typy-vlastností)
  a nelze ji deserializovat.
- <SourceClass>evita_common/src/main/java/io/evitadb/dataType/exception/IncompleteDeserializationException.java</SourceClass>
  nastane, pokud některá data nelze deserializovat, protože cílové třídě chybí metoda pro nastavení hodnoty.

#### Podpora změn modelu

##### Odstranění pole

Výjimka <SourceClass>evita_common/src/main/java/io/evitadb/dataType/exception/IncompleteDeserializationException.java</SourceClass>
chrání vývojáře před neúmyslnou ztrátou dat, pokud je v modelu v Javě chyba a následují tyto kroky:

- načtení existujícího komplexního typu
- úprava několika vlastností
- opětovné uložení do evitaDB

Pokud chcete záměrně odstranit některá data uložená se starší verzí aplikace, můžete na třídu komplexního typu
přidat anotaci <SourceClass>evita_common/src/main/java/io/evitadb/dataType/data/DiscardedData.java</SourceClass>.
Tím určíte, která data smí deserializace zahodit.

<Note type="example">
Asociovaná data byla uložena s touto definicí třídy:

``` java
@Data
public class ProductStockAvailability implements Serializable {
    private int id;
    private String stockName;
}
```

Vývojář se v další verzi rozhodne pole `id` odstranit. Ve starších datech ho ale předchozí verze aplikace stále
má uložené. Při odstranění pole proto musí databázi povolit, aby při deserializaci hodnotu `id` ignorovala,
přestože pro ni nová verze třídy už nemá pole. O hodnotu definitivně přijdete, až nová verze třídy přepíše
asociovaná data:

``` java
@Data
@DiscardedData("id")
public class ProductStockAvailability implements Serializable {
    private String stockName;
}
```
</Note>

##### Přejmenování pole a řízená migrace

Pole můžete potřebovat přejmenovat například kvůli překlepu ve starší verzi typu JavaBean. I v tomto případě
narazíte na výjimku
<SourceClass>evita_common/src/main/java/io/evitadb/dataType/exception/IncompleteDeserializationException.java</SourceClass>
při deserializaci typu s opravenou definicí JavaBean. K migraci starších verzí dat můžete použít anotaci
<SourceClass>evita_common/src/main/java/io/evitadb/dataType/data/RenamedData.java</SourceClass>.

<Note type="example">
První verze typu v Javě s překlepem:

``` java
@Data
public class ProductStockAvailability implements Serializable {
    private String stockkName;
}
```

V další verzi se pokusíme překlep opravit:

``` java
@Data
public class ProductStockAvailability implements Serializable {
    @RenamedData("stockkName")
    private String stockname;
}
```

V opravě však uděláme další chybu, proto ji opravíme ještě jednou:

``` java
@Data
public class ProductStockAvailability implements Serializable {
    @RenamedData({"stockkName", "stockname"})
    private String stockName;
}
```
</Note>

Anotace můžeme odebrat, až budeme mít jistotu, že v evitaDB nezůstala data ve staré podobě.
Anotace <SourceClass>evita_common/src/main/java/io/evitadb/dataType/data/RenamedData.java</SourceClass>
umožňuje také při změně modelu automaticky převést data ze starého formátu do nového.

<Note type="example">
Starý model:

``` java
@Data
public class ProductStockAvailability implements Serializable {
    private String stockName;
}
```

Nový model:

``` java
@Data
public class ProductStockAvailability implements Serializable {
    private String upperCasedStockName;

    @RenamedData
    public void setStockName(String stockName) {
        this.upperCasedStockName = stockName == null ?
            null : stockName.toUpperCase();
    }
}
```
</Note>

</LS>