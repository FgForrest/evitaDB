---
title: Spuštění evitaDB
perex: Pokud jste v evitaDB noví, vyzkoušejte tyto jednoduché kroky pro spuštění vlastního serveru.
date: '1.3.2023'
author: Ing. Jan Novotný
proofreading: done
preferredLang: java
translated: 'true'
commit: '9fce2ef90e45132cf96c17ec225a1ae3361ed266'
---
evitaDB je [aplikace v Javě](https://openjdk.org/), kterou můžete spustit jako
[vestavěnou databázi](../use/connectors/java.md) v libovolné aplikaci v Javě nebo jako
[samostatnou službu](../operate/run.md). K té se aplikace připojují přes HTTPS pomocí některého z webových API.

<LS to="j">

<Note type="question">

<NoteTitle toggles="true">

##### Jaké platformy jsou podporovány?
</NoteTitle>

Aplikace v Javě běží na různých platformách podle toho, jaké platformy podporuje
[dodavatel JRE/JDK](https://wiki.openjdk.org/display/Build/Supported+Build+Platforms). Mezi podporované platformy
patří všechny hlavní hardwarové architektury (x86_64, ARM64) a operační systémy (Linux, macOS, Windows).
Máme malý tým, takže evitaDB pravidelně testujeme jen na Linuxu AMD64. Ten můžete používat i ve Windows díky
[subsystému Windows pro Linux](https://learn.microsoft.com/en-us/windows/wsl/install). V jiných prostředích může
být výkon nižší a mohou se objevit drobné problémy. Pokud na chybu narazíte, dejte nám prosím vědět. Pokusíme se ji
co nejdřív opravit.
</Note>

<Note type="question">

<NoteTitle toggles="true">

##### Jaké jsou výhody a nevýhody spuštění vestavěné evitaDB?
</NoteTitle>

Vestavěná evitaDB je rychlejší, protože můžete pracovat přímo s datovými objekty načtenými z disku a obejít vrstvy,
které zajišťují převod dat při vzdáleném přístupu přes API. Můžete také vypnout všechna standardní API a tím se obejít
bez vestavěného HTTP serveru, který zatěžuje systém.

Velké datové struktury indexů evitaDB ovšem zabírají místo na heapu aplikace a ztěžují hledání úniků paměti.
Vestavěnou evitaDB doporučujeme při [psaní testů](../use/api/write-tests.md). Zjednodušuje integrační testy
a umožňuje rychle připravit a odstranit testovací data.
</Note>

<Note type="info">
Tento úvod popisuje, jak spustit evitaDB jako vestavěnou databázi. Pokud chcete databázi provozovat jako samostatný
server, přečtěte si, [jak spustit evitaDB v Dockeru](../operate/run.md) a [jak nastavit EvitaClient](../use/connectors/java.md).
</Note>

### Přidejte evitaDB do aplikace

Při integraci evitaDB do projektu postupujte podle následujících kroků.

<CodeTabs>
<CodeTabsBlock>
```Maven
<dependency>
    <groupId>io.evitadb</groupId>
    <artifactId>evita_db</artifactId>
    <version>2026.3.0</version>
    <type>pom</type>
</dependency>
```
</CodeTabsBlock>
<CodeTabsBlock>
```Gradle
implementation 'io.evitadb:evita_db:2026.3.0'
```
</CodeTabsBlock>
</CodeTabs>

#### Slaďte verze pomocí BOM

Importujte `evita_bom`, aby všechny závislosti na evitaDB používaly stejnou verzi. BOM spravuje jen artefakty evitaDB.
Verze knihoven třetích stran určujete v aplikaci sami.

<CodeTabs>
<CodeTabsBlock>
```Maven
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>io.evitadb</groupId>
            <artifactId>evita_bom</artifactId>
            <version>2026.3.0</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>
<dependencies>
    <dependency>
        <groupId>io.evitadb</groupId>
        <artifactId>evita_db</artifactId>
        <type>pom</type>
    </dependency>
</dependencies>
```
</CodeTabsBlock>
<CodeTabsBlock>
```Gradle
implementation platform('io.evitadb:evita_bom:2026.3.0')
implementation 'io.evitadb:evita_db'
```
</CodeTabsBlock>
</CodeTabs>

### Spusťte server evitaDB

Server evitaDB spustíte vytvořením instance <SourceClass>evita_engine/src/main/java/io/evitadb/core/Evita.java</SourceClass>.
Uchovejte si na ni referenci, aby ji aplikace mohla používat podle potřeby.
Vytvoření instance <SourceClass>evita_engine/src/main/java/io/evitadb/core/Evita.java</SourceClass> je náročné na prostředky,
protože při startu načítá všechny indexy do paměti.

<SourceCodeTabs local>
[Příklad povolení webového API v Javě](/documentation/user/en/get-started/example/server-startup.java)
</SourceCodeTabs>

<Note type="warning">
Než uvolníte referenci na instanci <SourceClass>evita_engine/src/main/java/io/evitadb/core/Evita.java</SourceClass>,
zavolejte metodu `close`. Jinak zůstanou otevřené souborové deskriptory a můžete přijít o poslední změny databáze,
které jsou zatím jen v cache.
</Note>

### Povolení webových API evitaDB

Chcete-li webová API zpřístupnit, musíte je [nastavit v konfiguraci](../operate/configure.md) a přidat závislosti
pro jednotlivá API. Pokud některá závislost chybí, při povolení příslušného API v konfiguraci evitaDB dostanete
výjimku <SourceClass>evita_external_api/evita_external_api_core/src/main/java/io/evitadb/externalApi/exception/ExternalApiInternalError.java</SourceClass>.

#### gRPC

<CodeTabs>
<CodeTabsBlock>
```Maven
<dependency>
    <groupId>io.evitadb</groupId>
    <artifactId>evita_external_api_grpc</artifactId>
    <version>2026.3.0</version>
</dependency>
```
</CodeTabsBlock>
<CodeTabsBlock>
```Gradle
implementation 'io.evitadb:evita_external_api_grpc:2026.3.0'
```
</CodeTabsBlock>
</CodeTabs>

#### GraphQL

<CodeTabs>
<CodeTabsBlock>
```Maven
<dependency>
    <groupId>io.evitadb</groupId>
    <artifactId>evita_external_api_graphql</artifactId>
    <version>2026.3.0</version>
</dependency>
```
</CodeTabsBlock>
<CodeTabsBlock>
```Gradle
implementation 'io.evitadb:evita_external_api_graphql:2026.3.0'
```
</CodeTabsBlock>
</CodeTabs>

#### REST

<CodeTabs>
<CodeTabsBlock>
```Maven
<dependency>
    <groupId>io.evitadb</groupId>
    <artifactId>evita_external_api_rest</artifactId>
    <version>2026.3.0</version>
</dependency>
```
</CodeTabsBlock>
<CodeTabsBlock>
```Gradle
implementation 'io.evitadb:evita_external_api_rest:2026.3.0'
```
</CodeTabsBlock>
</CodeTabs>

### Spusťte HTTP server webového API

Webová API evitaDB spravuje samostatná třída <SourceClass>evita_external_api/evita_external_api_core/src/main/java/io/evitadb/externalApi/http/ExternalApiServer.java</SourceClass>.
Vytvořte a nakonfigurujte její instanci a předejte jí referenci na instanci
<SourceClass>evita_engine/src/main/java/io/evitadb/core/Evita.java</SourceClass>:

<SourceCodeTabs local>
[Příklad spuštění webového API v Javě](/documentation/user/en/get-started/example/api-startup.java)
</SourceCodeTabs>

<Note type="warning">
Při ručním propojení `ExternalApiServer` s `Evita` použijte `new Evita(config, false)` místo konstruktoru
s jediným argumentem. Logický příznak odloží načítání katalogů až do volání `ExternalApiServer.start()`, kdy už
všichni poskytovatelé API odebírají systémový CDC stream. Jinak se rychle načítané katalogy mohou načíst ještě před
připojením odběratelů a jejich endpointy GraphQL a REST se nezaregistrují. Události CDC hostitele se totiž posílají
jen živě, bez zpětného přehrání. Třída `EvitaServer` toto pořadí zajistí sama.
</Note>

<Note type="warning">
Nezapomeňte při ukončení aplikace zavřít API zavoláním metody `close` na instanci
<SourceClass>evita_external_api/evita_external_api_core/src/main/java/io/evitadb/externalApi/http/ExternalApiServer.java</SourceClass>.
Můžete k tomu například použít obsluhu ukončení procesu Javy:

<SourceCodeTabs requires="/documentation/user/en/get-started/example/api-startup.java" local>
[Příklad ukončení webového API v Javě](/documentation/user/en/get-started/example/server-teardown.java)
</SourceCodeTabs>

</Note>

Po spuštění HTTP serveru webového API by se v konzoli měly objevit následující informace:

```plain
Server certificate fingerprint:         SERVER CERTIFICATE FINGERPRINT
API `gRPC` listening on                 https://your-domain:5555/
API `graphQL` listening on              https://your-domain:5555/gql/
API `rest` listening on                 https://your-domain:5555/rest/
API `system` listening on               http://your-domain:5555/system/
```

</LS>
<LS to="e,g,r,c">

### Instalace Dockeru

Nejprve nainstalujte Docker. Pokyny pro svou platformu najdete v
[dokumentaci Dockeru](https://docs.docker.com/get-docker/).

### Stažení a spuštění image

Po instalaci Dockeru stáhněte image evitaDB z
[Docker Hubu](https://hub.docker.com/repository/docker/evitadb/evitadb/general) a vytvořte kontejner.
Obojí zvládne příkaz `docker run`. Je to nejjednodušší způsob, jak spustit evitaDB pro testování:

```shell
# Varianta pro Linux: běžet v popředí, zničit kontejner po ukončení, použít hostitelské porty bez NAT
docker run --name evitadb -i --rm --net=host \       
       index.docker.io/evitadb/evitadb:latest

# Windows / MacOS: je zde otevřený issue https://github.com/docker/roadmap/issues/238
# a je potřeba otevřít porty ručně a předat IP adresu hostitele do kontejneru
docker run --name evitadb -i --rm -p 5555:5555 \      
       index.docker.io/evitadb/evitadb:latest
```

Po spuštění serveru evitaDB by se v konzoli měly objevit následující informace:

```plain
            _ _        ____  ____
  _____   _(_) |_ __ _|  _ \| __ )
 / _ \ \ / / | __/ _` | | | |  _ \
|  __/\ V /| | || (_| | |_| | |_) |
 \___| \_/ |_|\__\__,_|____/|____/

beta build 2026.3.0 (keep calm and report bugs 😉)
Visit us at: https://evitadb.io

Log config used: META-INF/logback.xml
Server name: evitaDB-a22be76c5dbd8c33
13:40:48.034 INFO  i.e.e.g.GraphQLManager - Built GraphQL API in 0.000002503s
13:40:48.781 INFO  i.e.e.r.RestManager - Built REST API in 0.000000746s
13:40:49.612 INFO  i.e.e.l.LabManager - Built Lab in 0.000000060s
Server certificate fingerprint:         8A:78:A6:ED:E9:D6:83:0F:8D:99:A6:F2:1A:D5:41:B9:12:40:24:67:55:84:2C:4A:65:F7:B5:E7:33:00:35:9C
API `graphQL` listening on              https://localhost:5555/gql/
API `rest` listening on                 https://localhost:5555/rest/
API `gRPC` listening on                 https://localhost:5555/
API `system` listening on               http://localhost:5555/system/
   - server name served at:             http://localhost:5555/system/server-name
   - server certificate served at:      http://localhost:5555/system/server.crt
API `lab` listening on                  https://localhost:5555/lab/
```

Více informací o spuštění serveru evitaDB v Dockeru najdete v [samostatné kapitole](../operate/run.md).

</LS>

## Co dál?

Můžete [vytvořit svou první databázi](create-first-database.md) nebo [vyzkoušet naši datovou sadu](query-our-dataset.md).