---
title: Datové typy
perex: Článek poskytuje úvod do datových typů v dotazovacím jazyce EvitaDB, včetně základních a složených typů, a obsahuje ukázky kódu pro demonstraci jejich použití.
date: '23.8.2023'
author: Ing. Jan Novotný
proofreading: done
preferredLang: java
translated: 'true'
commit: '5dbeaf06e5e3a02937a74ce86fe296b7adf1985b'
---
Tento dokument uvádí všechny datové typy podporované evitaDB, které lze použít v
[atributech](data-model.md#atributy-unikátní-filtrovatelné-řaditelné-lokalizované) nebo [asociovaných datech](data-model.md#asociovaná-data)
pro ukládání informací relevantních pro klienta.

Existují dvě kategorie datových typů:

1. [jednoduché datové typy](#jednoduché-datové-typy), které lze použít jak pro
    [atributy](data-model.md#atributy-unikátní-filtrovatelné-řaditelné-lokalizované), tak pro
    [asociovaná data](data-model.md#asociovaná-data)
2. [komplexní datové typy](#komplexní-datové-typy), které lze použít pouze pro [asociovaná data](data-model.md#asociovaná-data)

## Jednoduché datové typy

<LS to="e,j">

Datové typy evitaDB jsou omezeny na následující seznam:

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

Datové typy evitaDB jsou omezeny na následující seznam:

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
- [decimal](https://learn.microsoft.com/en-us/dotnet/api/system.decima),
  formátovaný jako `1.124`
- [DateTimeOffset](https://learn.microsoft.com/en-us/dotnet/api/system.datetimeoffset),
  formátovaný jako `2021-01-01T00:00:00+01:00`
- [DateTime](https://learn.microsoft.com/en-us/dotnet/api/system.datetime),
  formátovaný jako `2021-01-01T00:00:00`
- [DateOnly](https://learn.microsoft.com/en-us/dotnet/api/system.dateonly),
  formátovaný jako `00:00:00`
- [TimeOnly](https://learn.microsoft.com/en-us/dotnet/api/system.timeonly),
  formátovaný jako `2021-01-01`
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

Datové typy jsou založeny na datových typech Javy, protože takto jsou interně ukládány. Jediný rozdíl
je v tom, jak jsou formátovány. Datové typy evitaDB jsou omezeny na následující seznam:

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
    formátovaný jako `"00:00:00"`
- [LocalTime](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/time/LocalTime.html),
    formátovaný jako `"2021-01-01"`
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

Pole jednoduchého typu je stále jednoduchý datový typ. Všechny jednoduché typy mohou být zabaleny do pole. Není možné míchat
pole a ne-pole typy v rámci jednoho *atributu* / *asociovaného data* schématu. Jakmile schéma *atributu* nebo *asociovaných dat*
určí, že přijímá pole celých čísel, nemůže již ukládat jedinou hodnotu celého čísla, a naopak.
Atribut/asociovaná data typu integer nikdy nepřijmou pole celých čísel.

<Note type="warning">
Protože evitaDB uchovává všechna data v indexech v hlavní paměti, důrazně doporučujeme používat nejkratší/nejmenší datové typy,
které mohou pojmout vaše data. Snažíme se minimalizovat paměťovou náročnost databáze, ale klíčová rozhodnutí jsou na vaší straně,
proto pečlivě zvažte, jaký datový typ zvolíte a zda jej nastavíte jako filtrovatelný/řaditelný,
takže bude vyžadovat paměťový index.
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
[Typ string](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/String.html) je interně kódován znakovou sadou [UTF-8](https://en.wikipedia.org/wiki/UTF-8). Dotazovací jazyk evitaDB
a další I/O metody evitaDB implicitně používají toto kódování.
</LS>
<LS to="c">
[Typ string](https://learn.microsoft.com/en-us/dotnet/api/system.string) je interně kódován znakovou sadou [UTF-8](https://en.wikipedia.org/wiki/UTF-8). Dotazovací jazyk evitaDB
a další I/O metody evitaDB implicitně používají toto kódování.
</LS>

<LS to="g,r">

### Long

Protože datový typ [64bitové celé číslo long](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/Long.html) pochází z Javy,
některé jazyky (např. [JavaScript](https://stackoverflow.com/a/17320771)) mohou mít problémy s jeho velikostí při
parsování velkých čísel z JSON do svých výchozích číselných datových typů.
Proto jsme se rozhodli formátovat datový typ long jako řetězec. Tím pádem zde není žádný limit velikosti a
klient může vždy číslo správně naparsovat bez obav, že výchozí číselný datový typ není dostatečně velký pro zpracovávané číslo.

### BigDecimal

evitaDB podporuje datový typ [BigDecimal](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/math/BigDecimal.html)
místo základních datových typů float nebo double, které se nacházejí ve většině programovacích jazyků. Hlavním důvodem je, že datové typy float a double
nejsou dostatečně přesné pro finanční výpočty. Ze stejného důvodu jsou hodnoty BigDecimal formátovány jako řetězce.
I když formát JSON do určité míry umožňuje zajistit správnou přesnost, nemůžeme zaručit, že klientský programovací jazyk
při parsování čísla použije správný datový typ, který zachová přesnost.

</LS>

### Datum a čas

<LS to="j,e,g,r">
*Lokální* varianty data a času — například
[LocalDateTime](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/time/LocalDateTime.html) — jsou
prvotřídní datové typy atributů. Atribut deklarovaný jako `LocalDateTime` ukládá a vrací přesně hodnotu, kterou jste zadali,
a schéma entity zaznamenává `LocalDateTime` jako jeho datový typ — ať už jste atribut deklarovali předem, nebo nechali schéma
vyvinout z první zapsané hodnoty.

Lokální datum a čas nenese žádný offset, takže samo o sobě neidentifikuje konkrétní okamžik v čase — dva klienti v různých
časových pásmech čtou stejnou hodnotu jako stejný čas na hodinách, ne stejný okamžik. To je přesně to, co chcete pro
údaje typu "wall-clock", například otevírací dobu nebo opakující se rozvrh. Pokud jsou vaše data závislá na časovém pásmu,
pracujte přímo s
[OffsetDateTime](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/time/OffsetDateTime.html) na
straně klienta a buďte explicitní ohledně offsetu od prvního dne.

`OffsetDateTime` je porovnáván, řazen a indexován podle okamžiku, který označuje. Dvě hodnoty označující stejný okamžik při
různých offsetech — `2024-01-01T11:00+02:00` a `2024-01-01T10:00+01:00` — jsou považovány za shodné, ať už řadíte podle
atributu samotného, nebo podle složeného atributu obsahujícího tento atribut. Shoda je rozlišena jako každá jiná shoda v
řazení: podle dalšího prvku složeniny, nebo podle primárního klíče ve směru řazení. Hodnota, kterou načtete zpět,
si zachovává offset, který jste zadali.
</LS>
<LS to="c">
Ačkoli evitaDB podporuje *lokální* varianty data a času jako
[DateTime](https://learn.microsoft.com/en-us/dotnet/api/system.datetime), vždy
používá výchozí časové pásmo systému serveru evitaDB. Výchozí časové pásmo Javy můžete ovlivnit
[v několika ohledech](https://www.baeldung.com/java-jvm-time-zone). Pokud jsou vaše data závislá na časovém pásmu, doporučujeme pracovat
přímo s [DateTimeOffset](https://learn.microsoft.com/en-us/dotnet/api/system.datetimeoffset)
na straně klienta a být explicitní ohledně offsetu od prvního dne.

`DateTimeOffset` je porovnáván, řazen a indexován podle okamžiku, který označuje. Dvě hodnoty označující stejný okamžik při
různých offsetech — `2024-01-01T11:00+02:00` a `2024-01-01T10:00+01:00` — jsou považovány za shodné, ať už řadíte podle
atributu samotného, nebo podle složeného atributu obsahujícího tento atribut. Shoda je rozlišena jako každá jiná shoda v
řazení: podle dalšího prvku složeniny, nebo podle primárního klíče ve směru řazení. Hodnota, kterou načtete zpět,
si zachovává offset, který jste zadali.
</LS>

<Note type="question">

<LS to="j,e,g,r">
<NoteTitle toggles="true">

##### Proč interně používáme OffsetDateTime pro časové informace?
</NoteTitle>
</LS>

<LS to="c">
<NoteTitle toggles="true">

##### Proč interně používáme DateTimeOffset pro časové informace?
</NoteTitle>
</LS>

Zpracování offsetu/časového pásma se liší databázi od databáze. Chtěli jsme se vyhnout nastavování časového pásma v session nebo
konfiguračních vlastnostech databáze, protože tento mechanismus je náchylný k chybám a nepraktický. Ukládání/načítání data a času s
informací o časovém pásmu by bylo nejlepší možností, ale narážíme na problémy s
[parsováním](https://developer.mozilla.org/en-US/docs/Web/JavaScript/Reference/Global_Objects/Date/parse) v určitých
prostředích a pouze datum s informací o offsetu se zdá být široce podporováno. Informace o offsetu je pro náš případ dostatečná —
identifikuje globálně platný čas, který je znám v okamžiku uložení hodnoty.

</Note>

#### Přesnost na milisekundy

<LS to="j,e,g,r">
evitaDB ukládá a porovnává časové hodnoty s **milisekundovou** přesností. `OffsetDateTime`, `LocalDateTime` nebo
`LocalTime` je zkrácen na celé milisekundy v okamžiku, kdy vstupuje do databáze — jak při zápisu jako hodnota atributu,
tak při použití jako argument dotazovacího omezení. Číslice pod úrovní milisekundy jsou zahozena
a nelze je načíst zpět.

Zkrácení probíhá záměrně na obou cestách. Pokud by se zkracovala pouze uložená hodnota, mohla by přesnější dotazovací sonda
hledat hodnotu, která už neexistuje, a filtr by tiše nic nenašel. Protože obě poloviny jsou zkráceny na stejnou přesnost,
hodnota zapsaná jako `2026-05-20T12:19:26.123456789Z` je uložena jako `2026-05-20T12:19:26.123Z` a je
stále nalezena dotazem napsaným s původní, přesnější hodnotou. Dvě hodnoty, které se liší pouze pod úrovní milisekundy,
jsou nerozlišitelné — porovnávají se jako rovné, řadí se jako shodné a sdílejí jeden indexový záznam.

[DateTimeRange](#datetimerange) se řídí stejným pravidlem. Porovnává, řadí a porovnává své hranice s milisekundovou
přesností, takže dva rozsahy, jejichž hranice se liší pouze pod úrovní milisekundy, jsou stejný rozsah — porovnávají se
jako rovné, řadí se jako shodné a sdílejí jeden indexový záznam. Rozsah si uchovává podmilisekundové číslice zadaných hranic,
ale nic v databázi je nikdy nečte. Dva rozsahy, jejichž hranice se liší o milisekundu nebo více, jsou
různé rozsahy, i když hranice spadají do stejné sekundy.

`LocalDate` je jediný typ data/času, který je vynechán — nenese žádnou poddenní složku, takže není co zkracovat.

evitaDB uchovává každou časovou hodnotu jako celé číslo milisekund od epochy v 64bitovém čísle. Toto okno
zahrnuje přibližně ±292 milionů let kolem roku 1970, takže každý realistický kalendářní datum se do něj pohodlně vejde. Hodnota mimo toto okno
je oříznuta na nejbližší okraj — v praxi pouze extrémní sentinelové hodnoty JDK jako `OffsetDateTime.MAX`, které
proto fungují jako značky "odjakživa" / "do nekonečna".

<Note type="info">

<NoteTitle toggles="true">

##### Co se přesně stane s hodnotou mimo toto okno?
</NoteTitle>

Okno sahá od `-292275055-05-16T16:47:06Z` do `+292278994-08-17T07:12:54.999Z`. `OffsetDateTime` nebo
`LocalDateTime` mimo toto okno je oříznut na nejbližší okraj, jak při zápisu jako hodnota atributu, tak při použití
jako argument dotazovacího omezení. Týká se to extrémních sentinelových hodnot JDK — `LocalDateTime.MIN` /
`LocalDateTime.MAX` a jejich protějšků `OffsetDateTime`: `OffsetDateTime.MAX` je uložen jako nejpozdější podporovaný
okamžik, se zachováním jeho offsetu `-18:00` (`+292278994-08-16T13:12:54.999-18:00`), je načten zpět jako tato hodnota a
`attributeEquals("validUntil", OffsetDateTime.MAX)` jej najde, protože argument dotazu je oříznut na stejnou hodnotu.
`LocalDateTime` je oříznut jako čas na hodinách v UTC. Hranice `DateTimeRange` mimo okno je také oříznuta,
což způsobí, že se chová stejně jako otevřená hranice.

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Jak API gRPC přenáší extrémní hodnoty?
</NoteTitle>

API gRPC okno dále zužuje: přenáší časové hodnoty jako protobuf `Timestamp`, který zahrnuje
`0001-01-01T00:00:00Z` až `9999-12-31T23:59:59.999999999Z`. Hodnota mimo tento rozsah opouští server jako jeho
první nebo poslední sekunda. Hodnota, která dorazí na server přesně jako `0001-01-01T00:00:00Z`, nebo kdekoliv v poslední
sekundě rozsahu, je považována za sentinel `MIN` / `MAX` svého typu (pro `LocalDate` je první nebo poslední den
rozsahu). Každý jiný okamžik roku 1 nebo 9999 je uložen přesně tak, jak byl odeslán. Java klient tedy
přenáší `OffsetDateTime.MAX` jako `OffsetDateTime.MAX`, zatímco embedded API načítá oříznutou hodnotu.

</Note>

</LS>
<LS to="c">
evitaDB ukládá a porovnává časové hodnoty s **milisekundovou** přesností. `DateTimeOffset`, `DateTime` nebo `TimeOnly`
je zkrácen na celé milisekundy v okamžiku, kdy vstupuje do databáze — jak při zápisu jako hodnota atributu,
tak při použití jako argument dotazovacího omezení. Číslice pod úrovní milisekundy jsou zahozena a nelze je
načíst zpět.

Zkrácení probíhá záměrně na obou cestách. Pokud by se zkracovala pouze uložená hodnota, mohla by přesnější dotazovací sonda
hledat hodnotu, která už neexistuje, a filtr by tiše nic nenašel. Protože obě poloviny jsou zkráceny na stejnou přesnost,
hodnota zapsaná jako `2026-05-20T12:19:26.1234567Z` je uložena jako `2026-05-20T12:19:26.123Z` a je stále
nalezena dotazem napsaným s původní, přesnější hodnotou. Dvě hodnoty, které se liší pouze pod úrovní milisekundy,
jsou nerozlišitelné — porovnávají se jako rovné, řadí se jako shodné a sdílejí jeden indexový záznam.

[DateTimeRange](#datetimerange) se řídí stejným pravidlem. Porovnává, řadí a porovnává své hranice s milisekundovou
přesností, takže dva rozsahy, jejichž hranice se liší pouze pod úrovní milisekundy, jsou stejný rozsah — porovnávají se
jako rovné, řadí se jako shodné a sdílejí jeden indexový záznam. Rozsah si uchovává podmilisekundové číslice zadaných hranic,
ale nic v databázi je nikdy nečte. Dva rozsahy, jejichž hranice se liší o milisekundu nebo více, jsou
různé rozsahy, i když hranice spadají do stejné sekundy.

`DateOnly` je jediný typ data/času, který je vynechán — nenese žádnou poddenní složku, takže není co zkracovat.

evitaDB uchovává každou časovou hodnotu jako celé číslo milisekund od epochy v 64bitovém čísle. Toto okno
zahrnuje přibližně ±292 milionů let kolem roku 1970, takže pokrývá celý rozsah `DateTime` a `DateTimeOffset`.
`DateTime.MinValue` a `DateTime.MaxValue` fungují jako značky "odjakživa" / "do nekonečna".

<Note type="info">

<NoteTitle toggles="true">

##### Jak jsou `DateTime.MinValue` a `DateTime.MaxValue` ukládány?
</NoteTitle>

Časové hodnoty cestují na server jako protobuf `Timestamp`, který zahrnuje `0001-01-01T00:00:00Z` až
`9999-12-31T23:59:59.999999999Z`. Hodnota přesně na `0001-01-01T00:00:00Z` (`DateTime.MinValue`) nebo kdekoliv v poslední
sekundě tohoto rozsahu (včetně `DateTime.MaxValue`) je považována za sentinel "odjakživa" / "do nekonečna": server ji
ořízne na nejbližší okraj svého vlastního okna, jak při zápisu jako hodnota atributu, tak při použití jako argument
dotazovacího omezení, takže dotaz napsaný s `DateTime.MaxValue` najde atribut zapsaný s `DateTime.MaxValue`. Taková hodnota
je odeslána zpět jako `0001-01-01T00:00:00Z` nebo `9999-12-31T23:59:59Z`. `DateOnly` je zpracován stejně na úrovni dnů:
`0001-01-01` a `9999-12-31` jsou sentinelové hodnoty. Každý jiný okamžik roku 1 nebo 9999 je uložen přesně tak, jak byl odeslán.

</Note>

</LS>

### DateTimeRange

<LS to="j,e,g,r">
DateTimeRange představuje konkrétní implementaci
<SourceClass>evita_common/src/main/java/io/evitadb/dataType/Range.java</SourceClass>, která definuje hranice od a do
pomocí datových typů [OffsetDateTime](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/time/OffsetDateTime.html).
Offset date times jsou zapisovány ve formátu ISO. Obě hranice jsou porovnávány s
[milisekundovou přesností](#přesnost-na-milisekundy).
</LS>
<LS to="c">
DateTimeRange představuje konkrétní implementaci
<SourceClass>EvitaDB.Client/DataTypes/Range.cs</SourceClass>, která definuje hranice od a do
pomocí datových typů [DateTimeOffset](https://learn.microsoft.com/en-us/dotnet/api/system.datetimeoffset).
Offset date times jsou zapisovány ve formátu ISO. Obě hranice jsou porovnávány s
[milisekundovou přesností](#přesnost-na-milisekundy).
</LS>

**Rozsah je zapsán jako:**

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
definující hranice od a do pomocí datových typů [Number](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/Number.html).
Podporované číselné typy jsou: Byte, Short, Integer, Long a BigDecimal.

Obě hranice číselného rozsahu musí být stejného typu – nelze například použít BigDecimal jako dolní hranici
a Byte jako horní hranici.

</LS>
<LS to="c">
NumberRange představuje konkrétní implementaci
<SourceClass>EvitaDB.Client/DataTypes/Range.cs</SourceClass>
definující hranice od a do pomocí libovolného podporovaného
datového typu. Podporované číselné typy jsou: byte, short, int, long a decimal.

Obě hranice číselného rozsahu musí být stejného typu – nelze například použít decimal jako dolní hranici
a byte jako horní hranici.

</LS>

**Rozsah je zapsán jako:**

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
který se používá k definování jednosměrného propojeného seznamu entit stejného typu. Představuje ukazatel na předchozí entitu
v seznamu. Hlavní prvek je speciální případ a je reprezentován konstantou `Predecessor#HEAD`. Atribut predecessor lze použít pouze v
[atributech](data-model.md#atributy-unikátní-filtrovatelné-řaditelné-lokalizované) entity nebo její reference na jinou entitu. Nelze jej použít pro filtrování entit, ale je velmi užitečný pro řazení.

<LS to="g,r">

Pro atributy `Predecessor` a `ReferencedEntityPredecessor` GraphQL a REST přijímají a vracejí primární klíč předchůdce
jako celé číslo. Pro hlavu řetězce použijte hodnotu `-1`.

</LS>

#### Motivace pro propojené seznamy při řazení v databázi

Propojený seznam je velmi optimální datová struktura pro řazení entit v databázi, která obsahuje velké množství dat.
Vložení nového prvku do propojeného seznamu je operace v konstantním čase a vyžaduje pouze dvě aktualizace:

1) vložení nového prvku do seznamu, který ukazuje na existující prvek jako na svého předchůdce
2) aktualizace původního prvku ukazujícího na předchůdce tak, aby ukazoval na nový prvek.

Přesunutí (aktualizace) prvku nebo odstranění existujícího prvku z propojeného seznamu je také operace v konstantním čase,
vyžadující podobné dvě aktualizace. Nevýhodou propojeného seznamu je jeho špatný výkon při náhodném přístupu (získání prvku
na n-tém indexu) a při průchodu seznamem, což vyžaduje mnoho náhodných přístupů do různých částí paměti. Tyto nevýhody lze
však zmírnit tím, že se propojený seznam bude udržovat ve formě pole nebo binárního stromu správně umístěných primárních klíčů.

<Note type="info">

<NoteTitle toggles="true">

##### Nejsou lepší přístupy pro udržení seřazeného seznamu entit?
</NoteTitle>

Existují alternativní přístupy k tomuto problému, ale všechny mají své nevýhody. Některé z nich jsou shrnuty v
[článku "Keeping an ordered collection in PostgreSQL" od Nicolase Goye](https://medium.com/the-missing-bit/keeping-an-ordered-collection-in-postgresql-9da0348c4bbe). Prošli jsme podobnou cestou a
došli jsme k závěru, že propojený seznam je nejmenší zlo:

- Nevyžaduje hromadné aktualizace okolních entit nebo občasné "přeskupování".
- nekomplikuje logiku na straně klienta (a dobře funguje s UI pro přetahování pozic)
- je velmi efektivní z hlediska dat – vyžaduje pouze jedno <LS to="e,j,r,g">[int](https://docs.oracle.com/javase/tutorial/java/nutsandbolts/datatypes.html)</LS><LS to="c">[int](https://learn.microsoft.com/en-us/dotnet/api/system.int32)</LS>
  (4B) na jeden prvek v seznamu

</Note>

#### Udržování konzistence propojeného seznamu

Sestavení propojeného seznamu může být z hlediska konzistence složitý proces – zejména ve fázi
[warm-up](api/write-data.md#hromadné-indexování), kdy je potřeba rekonstruovat data z externího primárního úložiště.
Aby byla konzistence zachována za všech okolností, museli byste začít s entitou představující hlavu řetězce, pak vložit
jejího následníka, a naopak. To často není triviální, a pokud máte dva atributy predecessor s různým "pořadím" pro stejné entity,
je to naprosto nemožné.

Proto jsme navrhli naši implementaci propojeného seznamu tak, aby tolerovala částečné nekonzistence a aby se při vkládání
chybějících dat konvergovala do konzistentního stavu. Podporujeme tyto scénáře nekonzistence:

- více hlavních prvků
- více následníků pro jednoho předchůdce
- cyklické závislosti, kdy hlavní prvek ukazuje na prvek ve svém ocasu

Řazení podle nekonzistentního atributu predecessor řadí entity podle řetězců v následujícím pořadí:

1) řetězce začínající hlavním prvkem (od řetězce s nejvíce prvky po řetězec s nejméně prvky)
2) řetězce s prvky sdílejícími stejného předchůdce (od řetězce s nejvíce prvky po řetězec s nejméně prvky)
3) řetězce s cyklickými závislostmi (od řetězce s nejvíce prvky po řetězec s nejméně prvky)

Jakmile jsou závislosti opraveny, pořadí řazení se konverguje ke správnému.
<SourceClass>evita_engine/src/main/java/io/evitadb/index/attribute/ChainIndex.java</SourceClass> bude obsahovat pouze
jeden řetězec správně seřazených prvků a vrátí true při zavolání metody `isConsistent()`.

Nekonzistentní stav je povolen i v transakční fázi, ale doporučujeme se mu vyhnout a aktualizovat všechny
zúčastněné prvky (v libovolném pořadí) v rámci jedné transakce, což zajistí, že propojený seznam zůstane
konzistentní pro všechny ostatní transakce.

## Komplexní datové typy

<LS to="e,j,c">

Komplexní typy jsou typy, které nesplňují podmínky [jednoduchých typů evitaDB](#jednoduché-datové-typy) (nebo pole jednoduchých
typů evitaDB). Komplexní typy jsou ukládány do datové struktury
<LS to="e,j"><SourceClass>evita_common/src/main/java/io/evitadb/dataType/ComplexDataObject.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/DataTypes/ComplexDataObject.cs</SourceClass></LS>, která je
záměrně podobná datové struktuře JSON, aby bylo možné ji snadno převést do formátu JSON a zároveň přijímat
a ukládat jakýkoliv platný JSON dokument.

</LS>

<LS to="g,r">

Komplexní typy jsou všechny typy, které nesplňují podmínky [jednoduchých typů evitaDB](#jednoduché-datové-typy) (nebo pole jednoduchých
typů evitaDB). Komplexní typy jsou zapisovány jako objekty JSON, což umožňuje libovolnou strukturu objektu s jednoduchou serializací a deserializací.
To však přináší určitá omezení – datové typy vlastností komplexního typu jsou aktuálně omezeny pouze na datové typy,
které podporuje čistý JSON. To znamená, že například datum a čas můžete uložit jako řetězec, stejně jako byste to udělali u
[jednoduchých datových typů](#jednoduché-datové-typy), ale interně bude uložen jako obyčejný řetězec (protože nemáme
žádnou informaci o konkrétním datovém typu) a je na vás, abyste provedli ruční konverzi na straně klienta.

</LS>

<LS to="j">

Komplexní typ v Javě je třída, která implementuje rozhraní serializable a nepatří do balíčku `java`
nebo není přímo podporována [jednoduchými datovými typy](#jednoduché-datové-typy) (tj. `java.lang.URL` je zakázáno
ukládat do evitaDB, i když je serializovatelný a patří do balíčku `java`, protože není přímo podporován
[jednoduchými datovými typy](#jednoduché-datové-typy)). Komplexní typy jsou určeny pro klientské POJO
třídy, které mají nést větší množství dat nebo spojit jednoduchou logiku s daty.

</LS>
<LS to="c">

Komplexní typ v C# je záznam, který nepatří mezi `vestavěné` typy C#,
a není přímo podporován [jednoduchými datovými typy](#jednoduché-datové-typy) (tj. `System.Uri` je zakázáno
ukládat do evitaDB, i když je serializovatelný podle návrhu (implementuje rozhraní ISerializable) a patří mezi
`vestavěné` typy C#, protože není přímo podporován [jednoduchými datovými typy](#jednoduché-datové-typy)).
Komplexní typy jsou určeny pro klientské POCO třídy, které mají nést větší množství dat nebo spojit jednoduchou logiku s daty.

</LS>

<LS to="e,j">

<Note type="info">
Asociovaná data mohou dokonce obsahovat pole komplexních objektů. Takové pole je uloženo jako jeden `ComplexDataObject`,
jehož kořen je pole obsahující jednu položku na objekt – neexistuje samostatný typ pole pro komplexní objekty a
schéma deklaruje asociovaná data jako `ComplexDataObject`. Sestavovače entit automaticky převedou pole vašich objektů
do této podoby a proxy entit udělají totéž pro pole nebo kolekci. Pole instancí
`ComplexDataObject` (`ComplexDataObject[]`) není platná hodnota asociovaných dat a je odmítnuto.
</Note>

### Komplexní typ může obsahovat vlastnosti typu

- jakýkoliv [jednoduchý typ evitaDB](#jednoduché-datové-typy)
- jakýkoliv jiný komplexní typ (další vnitřní POJO)
- generické [Listy](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/List.html)
- generické [Sety](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Set.html)
- generické [Mapy](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Map.html)
- jakékoliv pole [jednoduchých typů evitaDB](#jednoduché-datové-typy) nebo [komplexních typů](#komplexní-datové-typy)

</LS>
<LS to="c">

<Note type="info">
Asociovaná data mohou dokonce obsahovat pole komplexních objektů. Takové pole je uloženo jako jeden `ComplexDataObject`,
jehož kořen je pole obsahující jednu položku na objekt – neexistuje samostatný typ pole pro komplexní objekty a
schéma deklaruje asociovaná data jako `ComplexDataObject`.
</Note>

### Komplexní typ může obsahovat vlastnosti typu

- jakýkoliv [jednoduchý typ evitaDB](#jednoduché-datové-typy)
- jakýkoliv jiný komplexní typ (další vnitřní POCO)
- generické [Listy](https://learn.microsoft.com/en-us/dotnet/api/system.collections.generic.ilist-1)
- generické [Sety](https://learn.microsoft.com/en-us/dotnet/api/system.collections.generic.iset-1)
- generické [Slovníky](https://learn.microsoft.com/cs-cz/dotnet/api/system.collections.idictionary)
- jakékoliv pole [jednoduchých typů evitaDB](#jednoduché-datové-typy) nebo [komplexních typů](#komplexní-datové-typy)

</LS>
<LS to="g,r">

<Note type="info">
Asociovaná data mohou dokonce obsahovat pole komplexních objektů. Takové pole je uloženo jako jediná hodnota typu
`ComplexDataObject`, jejímž obsahem je samotné pole – neexistuje samostatný typ pole pro komplexní objekty.
</Note>

</LS>

<LS to="c">

### Serializace

Všechny veřejné vlastnosti s veřejnými gettery a settery jsou serializovány do komplexního typu, pokud nejsou dekorovány
a nejsou anotovány <SourceClass>EvitaDB.Client/DataTypes/Data/NonSerializableDataAttribute.cs</SourceClass>.
Viz následující příklad:

<SourceCodeTabs local>
[Asociovaná data POCO](/documentation/user/en/use/examples/dto.cs)
</SourceCodeTabs>

Uložení komplexního typu do entity probíhá následovně:

<SourceCodeTabs requires="/documentation/user/en/use/examples/dto.java,/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java,/documentation/user/en/get-started/example/define-catalog-with-schema.java,/documentation/user/en/use/api/example/open-session-manually.java" local>

[Uložení asociovaných dat do entity](/documentation/user/en/use/examples/storing.cs)

</SourceCodeTabs>

Pokud proces serializace narazí na vlastnost, kterou nelze serializovat,
je vyhozena výjimka <SourceClass>EvitaDB.Client/Exceptions/EvitaInvalidUsageException.cs</SourceClass>.

### Deserializace

Načtení komplexního typu z entity probíhá následovně:

<SourceCodeTabs requires="/documentation/user/en/use/examples/storing.java" local>

[Načtení asociovaných dat z entity](/documentation/user/en/use/examples/loading.cs)

</SourceCodeTabs>

Komplexní typy jsou interně převedeny na typ
<SourceClass>EvitaDB.Client/DataTypes/ComplexDataObject.cs</SourceClass>,
který lze bezpečně uložit do úložiště evitaDB. Proces (de)serializace je navržen tak, aby zabránil ztrátě dat a
umožnil evoluci modelu.

Proces deserializace může selhat se dvěma výjimkami:

- [FormatException](https://learn.microsoft.com/en-us/dotnet/api/System.FormatException)
  je vyvolána, pokud některou vlastnost nelze deserializovat kvůli nekompatibilitě
  se specifikovaným [kontraktem](#komplexní-typ-může-obsahovat-vlastnosti-typu)
- [InvalidCastException](https://learn.microsoft.com/en-us/dotnet/api/System.InvalidCastException)
  je vyvolána, pokud některá ze serializovaných dat nebyla deserializována kvůli absenci mutační metody ve třídě, do které je převáděna

</LS>

<LS to="j">

### Serializace

Všechny [vlastnosti splňující pravidla pojmenování JavaBean](https://www.baeldung.com/java-pojo-class#what-is-a-javabean) a
mají jak accessor, tak mutátor (tj. metody `get` a `set` pro danou vlastnost) a nejsou anotovány
anotací <SourceClass>evita_common/src/main/java/io/evitadb/dataType/data/NonSerializedData.java</SourceClass>,
jsou serializovány do komplexního typu. Viz následující příklad:

<SourceCodeTabs local>
[Asociovaná data POJO](/documentation/user/en/use/examples/dto.java)
</SourceCodeTabs>

Uložení komplexního typu do entity probíhá následovně:

<SourceCodeTabs requires="/documentation/user/en/use/examples/dto.java,/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java,/documentation/user/en/get-started/example/define-catalog-with-schema.java,/documentation/user/en/use/api/example/open-session-manually.java" local>

[Uložení asociovaných dat do entity](/documentation/user/en/use/examples/storing.java)

</SourceCodeTabs>

Jak je vidět, anotace lze umístit buď na metody, nebo na pole vlastností, takže pokud používáte
[podporu Lombok](https://projectlombok.org/), můžete třídu snadno definovat i takto:

<SourceCodeTabs local>
[Asociovaná data Lombok POJO](/documentation/user/en/use/examples/dto-lombok.java)
</SourceCodeTabs>

Pokud proces serializace narazí na vlastnost, kterou nelze serializovat,
je vyhozena výjimka <SourceClass>evita_common/src/main/java/io/evitadb/dataType/exception/SerializationFailedException.java</SourceClass>.

#### Generické kolekce

V komplexních typech můžete používat kolekce, ale konkrétní typy kolekcí musí být zjistitelné z generik kolekce v době deserializace. Podívejte se na následující příklad:

<SourceCodeTabs local>
[Asociovaná data POJO s kolekcemi](/documentation/user/en/use/examples/dto-collection.java)
</SourceCodeTabs>

Tato třída se bude (de)serializovat bez problémů.

<Note type="warning">
Generika kolekcí musí být rozpoznatelná na přesnou třídu (to znamená, že zástupné znaky v generikách nejsou podporovány). Komplexní
typ může být také neměnnou třídou, která přijímá vlastnosti prostřednictvím parametrů konstruktoru. Neměnné třídy musí být
zkompilovány s argumentem javac `-parameters` a jejich názvy v konstruktoru musí odpovídat názvům vlastností getterů. Tato skutečnost velmi dobře funguje s [Lombok anotací @Data](https://projectlombok.org/features/Data).
</Note>

#### Doporučení pro testování

Protože metody, které neodpovídají kontraktu JavaBeans, jsou tiše přeskočeny, je vysoce doporučeno vždy
asociovaná data uložit a načíst v jednotkovém testu a ověřit, že všechna důležitá data jsou skutečně uložena:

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

Načtení komplexního typu z entity probíhá následovně:

<SourceCodeTabs requires="/documentation/user/en/use/examples/storing.java" local>

[Načtení asociovaných dat z entity](/documentation/user/en/use/examples/loading.java)

</SourceCodeTabs>

Komplexní typy jsou interně převedeny na typ
<SourceClass>evita_common/src/main/java/io/evitadb/dataType/ComplexDataObject.java</SourceClass>,
který lze bezpečně uložit do úložiště evitaDB. Proces (de)serializace je navržen tak, aby zabránil ztrátě dat a
umožnil evoluci modelu.

Proces deserializace může selhat se dvěma výjimkami:

- <SourceClass>evita_common/src/main/java/io/evitadb/dataType/exception/UnsupportedDataTypeException.java</SourceClass>
  je vyvolána, pokud některou vlastnost nelze deserializovat kvůli nekompatibilitě
  se specifikovaným [kontraktem](#komplexní-typ-může-obsahovat-vlastnosti-typu)
- <SourceClass>evita_common/src/main/java/io/evitadb/dataType/exception/IncompleteDeserializationException.java</SourceClass>
  je vyvolána, pokud některá ze serializovaných dat nebyla deserializována kvůli absenci mutační metody ve třídě, do které je převáděna

#### Podpora evoluce modelu

##### Odstranění pole

Výjimka <SourceClass>evita_common/src/main/java/io/evitadb/dataType/exception/IncompleteDeserializationException.java</SourceClass>
chrání vývojáře před neúmyslnou ztrátou dat při chybě v Java modelu a následném provedení:

- načtení existujícího komplexního typu
- úprava několika vlastností
- opětovné uložení do evitaDB

Pokud existuje legitimní důvod pro odstranění některých dat uložených spolu s jejich komplexním typem v předchozích verzích aplikace,
můžete použít anotaci <SourceClass>evita_common/src/main/java/io/evitadb/dataType/data/DiscardedData.java</SourceClass>
na jakoukoliv třídu komplexního typu a deklarovat, že je v pořádku data při deserializaci zahodit.

<Note type="example">
Asociovaná data byla uložena s touto definicí třídy:

``` java
@Data
public class ProductStockAvailability implements Serializable {
    private int id;
    private String stockName;
}
```

V budoucích verzích se vývojář rozhodne, že pole `id` již není potřeba a může být odstraněno. Ale existuje
spousta dat zapsaných předchozí verzí aplikace. Při odstraňování pole je tedy potřeba dát evitaDB vědět,
že přítomnost jakýchkoliv dat `id` je v pořádku, i když už pro ně není pole. Tato data budou
zahozena při přepsání asociovaných dat novou verzí třídy:

``` java
@Data
@DiscardedData("id")
public class ProductStockAvailability implements Serializable {
    private String stockName;
}
```
</Note>

##### Přejmenování pole a řízená migrace

Nastávají také situace, kdy potřebujete pole přejmenovat (například jste v předchozí verzi typu Java Bean udělali překlep).
V takovém případě také narazíte na
<SourceClass>evita_common/src/main/java/io/evitadb/dataType/exception/IncompleteDeserializationException.java</SourceClass>
když se pokusíte deserializovat typ s opravenou definicí Java Bean. V této situaci můžete použít
anotaci <SourceClass>evita_common/src/main/java/io/evitadb/dataType/data/RenamedData.java</SourceClass> pro migraci
starších verzí dat.

<Note type="example">
První verze Java typu s chybou:

``` java
@Data
public class ProductStockAvailability implements Serializable {
    private String stockkName;
}
```

Příště se pokusíme překlep opravit:

``` java
@Data
public class ProductStockAvailability implements Serializable {
    @RenamedData("stockkName")
    private String stockname;
}
```

Ale uděláme další chybu, takže je potřeba další oprava:

``` java
@Data
public class ProductStockAvailability implements Serializable {
    @RenamedData({"stockkName", "stockname"})
    private String stockName;
}
```
</Note>

Těchto anotací se můžeme zbavit, až si budeme jisti, že v evitaDB nejsou žádná data se starým obsahem.
Anotace <SourceClass>evita_common/src/main/java/io/evitadb/dataType/data/RenamedData.java</SourceClass>
může být také použita pro evoluci modelu – tj. automatický překlad starého datového formátu na nový.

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