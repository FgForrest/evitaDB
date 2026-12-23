---
title: Dotazy nad naší datovou sadou
perex: Tento článek vám ukáže, jak se připojit k naší ukázkové instanci nebo jak spustit ukázkovou instanci na vlastním hardwaru a experimentovat s dotazovacím jazykem evitaDB.
date: '17.1.2023'
author: Ing. Jan Novotný
proofreading: done
preferredLang: java
translated: 'true'
commit: '9fce2ef90e45132cf96c17ec225a1ae3361ed266'
---
Nejvíc vám dá práce se schématem a daty, které odpovídají tomu, co ve svém e-shopu řešíte. Mnozí z vás si ale
budou chtít dotazovací API nejdřív vyzkoušet bez větší námahy. Proto jsme připravili ukázkové schéma
virtuálního e-shopu s daty o více než tisíci produktech, se kterými můžete začít pracovat hned.

Ukázkovou datovou sadu si můžete vyzkoušet dvěma způsoby:

1. jednoduchý, ale s omezeními: [použijte náš server na evitadb.io](#použijte-náš-server-na-evitadbio)
2. složitější, ale bez omezení: [spusťte si vlastní server evitaDB s naší datovou sadou](#spusťte-si-vlastní-server-evitadb-s-naší-datovou-sadou)

## Použijte náš server na evitadb.io

Ukázkovou datovou sadu hostujeme přímo na [evitadb.io](https://evitadb.io). Aby byla spolehlivě dostupná všem,
zpřístupnili jsme ji jen pro čtení. Data tedy nemůžete měnit, můžete si na nich ale vyzkoušet všechna naše
webová API i všechny podporované ovladače.

Server navíc běží na levné sdílené infrastruktuře [hostingu Contabo](https://contabo.com/en/vps/),
který je známý tím, že pro levný hosting nakupuje starší servery. Náš server má následující
parametry:

![Parametry serveru](../../en/get-started/assets/contabo-hosting.png)

Pokud zaznamenáte pomalé odezvy, dejte nám vědět a
[vyzkoušejte evitaDB na svém vlastním hardwaru](#spusťte-si-vlastní-server-evitadb-s-naší-datovou-sadou).

Všechna naše API jsou dostupná na těchto adresách:

- `graphQL` API: [https://demo.evitadb.io:5555/gql/](https://demo.evitadb.io:5555/gql/evita)
   - API GraphQL si s naší datovou sadou můžete vyzkoušet v [online editoru GraphiQL](https://cloud.hasura.io/public/graphiql?endpoint=https%3A%2F%2Fdemo.evitadb.io%3A5555%2Fgql%2Fevita) (podrobnosti najdete v [dokumentaci GraphQL](../use/connectors/graphql.md))
- `REST` API: [https://demo.evitadb.io:5555/rest/](https://demo.evitadb.io:5555/rest/evita)
   - schéma OpenAPI získáte odesláním požadavku GET na tuto adresu (podrobnosti najdete v [dokumentaci REST](../use/connectors/rest.md))
- `gRPC` API: [https://demo.evitadb.io:5555/](https://demo.evitadb.io:5555/)

## Spusťte si vlastní server evitaDB s naší datovou sadou

Tato možnost vyžaduje více práce, ale budete mít kontrolu nad výkonem a budete moci libovolně upravovat data.
Na vlastním hardwaru postupujte takto:

1. [stáhnout archiv s datovou sadou](https://evitadb.io/download/evita-demo-dataset.zip)
   ```shell
   wget https://evitadb.io/download/evita-demo-dataset.zip
   ```

2. rozbalit obsah do složky `data`
   ```shell
   unzip -d data evita-demo-dataset.zip
   ```

3. stáhnout image evitaDB pro Docker
   ```shell
   docker pull index.docker.io/evitadb/evitadb:latest
   ```
4. spustit server evitaDB
   ```shell
   docker run --name evitadb -i --net=host \          
          -v "./data:/evita/data" \
          index.docker.io/evitadb/evitadb:latest

   # je otevřený issue https://github.com/docker/roadmap/issues/238 pro Windows / Mac OS
   # a je potřeba ručně otevřít porty a propagovat IP adresu hostitele do kontejneru
   docker run --name evitadb -i -p 5555:5555 \        
          -v "./data:/evita/data" \
          index.docker.io/evitadb/evitadb:latest
   ```

Po dokončení tohoto postupu byste měli v konzoli vidět podobný výstup:

```plain

            _ _        ____  ____
  _____   _(_) |_ __ _|  _ \| __ )
 / _ \ \ / / | __/ _` | | | |  _ \
|  __/\ V /| | || (_| | |_| | |_) |
 \___| \_/ |_|\__\__,_|____/|____/

beta build 2026.3.0 (keep calm and report bugs 😉)
Visit us at: https://evitadb.io

19:45:37.088 INFO  i.e.s.c.DefaultCatalogPersistenceService - Catalog `evita` is being loaded and  it contains:
	- Group (10)
	- ShippingMethod (0)
	- ObsoleteProduct (0)
	- Category (36)
	- ParameterValue (3319)
	- ProductBundle (0)
	- Product (4223)
	- PickupPoint (9747)
	- Brand (57)
	- AdjustedPricePolicy (2)
	- ParameterGroup (5)
	- Parameter (113)
	- PaymentMethod (0)
	- Tag (18)
	- PriceList (20)
	- Stock (1)
19:45:37.091 INFO  i.e.s.c.DefaultCatalogPersistenceService - Catalog loaded in 0.054817170s
19:45:41.363 INFO  i.e.c.Evita - Catalog evita fully loaded.
Server certificate fingerprint:         43:51:C6:A0:9C:21:9A:8A:BE:18:2B:53:93:CF:4E:1A:CE:7F:FF:B0:16:99:A5:4C:22:52:25:09:72:6F:5C:E3
API `graphQL` listening on              https://localhost:5555/gql/
API `rest` listening on                 https://localhost:5555/rest/
API `gRPC` listening on                 https://localhost:5555/
API `system` listening on               http://localhost:5555/system/
   - server name served at:             http://localhost:5555/system/server-name
   - server certificate served at:      http://localhost:5555/system/server.crt
```

Výpis potvrzuje, že server evitaDB běží a načetl katalog `evita`
s několika tisíci produktů.

<LS to="e,j">

## Připojení Java klienta

Otevřete vývojové prostředí pro Javu a přidejte do projektu následující závislost:

<CodeTabs>
<CodeTabsBlock>
```Maven
<dependency>
    <groupId>io.evitadb</groupId>
    <artifactId>evita_java_driver</artifactId>
    <version>2026.3.0</version>
</dependency>
```
</CodeTabsBlock>
<CodeTabsBlock>
```Gradle
implementation 'io.evitadb:evita_java_driver:2026.3.0'
```
</CodeTabsBlock>
</CodeTabs>

Poté vytvořte instanci <SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/EvitaClient.java</SourceClass>:

<SourceCodeTabs langSpecificTabOnly local>
[Připojení k demo serveru](/documentation/user/en/get-started/example/connect-demo-server.java)
</SourceCodeTabs>

Pak můžete otevřít novou relaci a vyzkoušet libovolný dotaz v evitaQL popsaný v
[referenční dokumentaci](../query/basics.md):

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Dotazování na demo server](/documentation/user/en/get-started/example/query-demo-server.java)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Potřebujete podrobnější návod?

</NoteTitle>

Kompletní návod k nastavení klienta pro Javu najdete v [kapitole o ovladačích pro Javu](../use/connectors/java.md).
Další tipy k dotazování najdete v [kapitole o dotazovacím API](../use/api/query-data.md).

</Note>

</LS>

<LS to="c">

## Připojení C# klienta

Otevřete vývojové prostředí pro .NET a vytvořte instanci <SourceClass>EvitaDB.Client/EvitaClient.cs</SourceClass>:

<SourceCodeTabs langSpecificTabOnly local>
[Připojení k demo serveru](/documentation/user/en/get-started/example/connect-demo-server.cs)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Proč se EvitaClient inicializuje statickou asynchronní metodou?

</NoteTitle>

Při inicializaci si klient načte `server-name` z endpointu *system* v evitaDB. Pokud server používá vygenerovaný
certifikát podepsaný sebou samým, klient si ze serveru stáhne i tento certifikát. Obě operace jsou v .NET
asynchronní, proto jsme asynchronně vyřešili i inicializaci. V konstruktoru by tato volání blokovala hlavní
vlákno aplikace, což by mohlo způsobit vážné problémy. Použili jsme proto statickou
asynchronní metodu.

</Note>

Pak můžete otevřít novou relaci a vyzkoušet libovolný dotaz v evitaQL popsaný v
[referenční dokumentaci](../query/basics.md):

<SourceCodeTabs requires="/documentation/user/en/get-started/example/connect-demo-server.java" langSpecificTabOnly>

[Dotazování na demo server](/documentation/user/en/get-started/example/query-demo-server.cs)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Potřebujete podrobnější návod?

</NoteTitle>

Kompletní návod k nastavení klienta pro C# najdete v [kapitole o ovladačích pro C#](../use/connectors/c-sharp.md).
Další tipy k dotazování najdete v [kapitole o dotazovacím API](../use/api/query-data.md).

</Note>

</LS>

<LS to="g">

## Připojení ke GraphQL API

Otevřete [klienta pro GraphQL](../use/connectors/graphql.md#doporučená-ide) podle svého výběru a zadejte
adresu API s daty ukázkového katalogu `https://demo.evitadb.io:5555/gql/evita`.

Pak můžete na tuto adresu posílat požadavky GraphQL a vyzkoušet libovolný dotaz popsaný v
[referenční dokumentaci](../query/basics.md):

<SourceCodeTabs langSpecificTabOnly>

[Dotazování na demo server](/documentation/user/en/get-started/example/query-demo-server.graphql)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Potřebujete podrobnější návod?

</NoteTitle>

Kompletní návod k nastavení klienta pro GraphQL najdete v [kapitole o ovladačích pro GraphQL](../use/connectors/graphql.md).
Další tipy k dotazování najdete v [kapitole o dotazovacím API](../use/api/query-data.md).

</Note>

</LS>

<LS to="r">

## Připojení k REST API

Otevřete [klienta pro REST](../use/connectors/rest.md#doporučené-ide) podle svého výběru a zadejte
základní adresu API s daty ukázkového katalogu `https://demo.evitadb.io:5555/rest/evita`.

Pak můžete posílat požadavky na různé varianty této adresy a vyzkoušet libovolný dotaz REST popsaný v
[referenční dokumentaci](../query/basics.md):

<SourceCodeTabs langSpecificTabOnly>

[Dotazování na demo server](/documentation/user/en/get-started/example/query-demo-server.rest)

</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Potřebujete podrobnější návod?

</NoteTitle>

Kompletní návod k nastavení klienta pro REST najdete v [kapitole o ovladačích pro REST](../use/connectors/rest.md).
Další tipy k dotazování najdete v [kapitole o dotazovacím API](../use/api/query-data.md).

</Note>

</LS>