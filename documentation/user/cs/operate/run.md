---
title: Spuštění
perex: Pokud chcete provozovat evitaDB jako samostatnou službu na svém serveru, můžete použít Docker. Tato kapitola popisuje, jak spustit evitaDB v Dockeru a jak ji nakonfigurovat.
date: '17.1.2023'
author: Jan Novotný
proofreading: done
translated: 'true'
commit: '2ec0484977df0d44af56fb797ae7cbaee47f4f89'
---
Docker image pro evitaDB vychází z image Azul Zulu OpenJDK 27 (viz <SourceClass>docker/Dockerfile</SourceClass>)
a najdete ho na [Docker Hubu](https://hub.docker.com/repository/docker/evitadb/evitadb/general).

### Instalace Dockeru

Nejprve si nainstalujte Docker. Návod pro svou platformu najdete v
[dokumentaci Dockeru](https://docs.docker.com/get-docker/).

### Stažení a spuštění image

Po instalaci Dockeru stáhněte image evitaDB z
[Docker Hubu](https://hub.docker.com/repository/docker/evitadb/evitadb/general) a vytvořte kontejner.
Obojí zvládnete příkazem `docker run`. Je to nejjednodušší způsob, jak spustit evitaDB pro testování:

```shell
# Varianta pro Linux: běžet v popředí, zničit kontejner po ukončení, použít hostitelské porty bez NAT
docker run --name evitadb -i --rm --net=host \       
       index.docker.io/evitadb/evitadb:latest

# Windows / MacOS: je zde otevřený issue https://github.com/docker/roadmap/issues/238
# a je třeba ručně otevřít porty a propagovat IP adresu hostitele do kontejneru
docker run --name evitadb -i --rm -p 5555:5555 \       
       index.docker.io/evitadb/evitadb:latest
```

Když spustíte server evitaDB, měli byste v konzoli vidět následující informace:

```plain
            _ _        ____  ____
  _____   _(_) |_ __ _|  _ \| __ )
 / _ \ \ / / | __/ _` | | | |  _ \
|  __/\ V /| | || (_| | |_| | |_) |
 \___| \_/ |_|\__\__,_|____/|____/

You'll see some version here
Visit us at: https://evitadb.io

Server certificate fingerprint:         You'll see some fingerprint here
API `graphQL` listening on              https://your-server:5555/gql/
API `rest` listening on                 https://your-server:5555/rest/
API `gRPC` listening on                 https://your-server:5555/
API `system` listening on               http://your-server:5555/system/
```

<Note type="info">

<NoteTitle toggles="true">

##### Co znamenají argumenty příkazu?
</NoteTitle>

<Table>
    <Thead>
        <Tr>
            <Th>Argument</Th>
            <Th>Popis</Th>
        </Tr>
    </Thead>
    <Tbody>
        <Tr>
            <Td>`--name`</Td>
            <Td>
                Přiřadí kontejneru jméno `evitadb`.

                Pokud kontejner nepojmenujete, Docker mu vygeneruje náhodné jméno.
            </Td>
        </Tr>
        <Tr>
            <Td>`-i`</Td>
            <Td>
                Ponechá otevřený standardní vstup. Kontejner poběží v popředí a v konzoli uvidíte jeho standardní
                i chybový výstup. Kontejner můžete zastavit signálem z terminálu, obvykle klávesovou zkratkou
                `Ctrl`+`C` nebo na macOS `Command`+`.`.
            </Td>
        </Tr>
        <Tr>
            <Td>`--rm`</Td>
            <Td>
                Po zastavení evitaDB odstraní kontejner i data, která evitaDB vytvořila v jeho souborovém systému.
                Přepínač se hodí zejména při testování.
            </Td>
        </Tr>
        <Tr>
            <Td>`--net=host`</Td>
            <Td>
            Docker použije přímo síť hostitele, takže se evitaDB chová, jako by v ní běžela přímo. Pokud už port
            zadaný v konfiguraci někdo na hostiteli používá, evitaDB příslušné webové API nespustí. Porty
            můžete přemapovat podle následující části nebo je nastavit v [konfiguraci evitaDB](configure.md).
            </Td>
        </Tr>
    </Tbody>
</Table>
</Note>

#### Otevření a přemapování portů

V jednoduché variantě příkazu kontejner sdílí síť hostitele, což se nehodí vždy. Vybrané porty z kontejneru
můžete zpřístupnit nebo přemapovat takto:

```shell
# běžet v popředí, zničit kontejner po ukončení, použít přesné mapování portů hostitele
docker run --name evitadb -i --rm \
        -p 5555:5555 \              
        index.docker.io/evitadb/evitadb:latest
```

<Note type="info">

Argument `-e "EVITA_ARGS=api.endpointDefaults.exposeOn=localhost"` použijte, pokud z hostitelského systému
používáte evitaLab, vygenerované schéma OpenAPI nebo obojí. Pokud kontejner sdílí síť s hostitelem přes
`--net=host`, argument nepotřebujete. Nastavení říká evitaDB, aby jako doménu pro generované URL ve schématech
a v síťových požadavcích evitaLab použila `localhost`. Jinak použije interní název kontejneru,
který z hostitelského systému není dostupný.

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Co znamenají argumenty příkazu?
</NoteTitle>

<Table>
    <Thead>
        <Tr>
            <Th>Argument</Th>
            <Th>Popis</Th>
        </Tr>
    </Thead>
    <Tbody>
        <Tr>
            <Td>`-p`</Td>
            <Td>
            Mapuje porty ve formátu `host port`:`container port`. Výchozí porty, které evitaDB otevírá
            uvnitř kontejneru, tak můžete zpřístupnit na jiných portech hostitele.
            </Td>
        </Tr>
    </Tbody>
</Table>
</Note>

### Konfigurace perzistentního úložiště databáze

Pro běžný provoz se hodí zvolit složku pro data evitaDB tak, abyste k nim měli snadný přístup ze souborového
systému hostitele. Pro databázové soubory evitaDB můžete vybrat libovolnou složku hostitele, která je na začátku
prázdná:

```shell
## běžet v popředí, použít hostitelské porty bez NAT, určit vlastní datový adresář
docker run -i --net=host \
-v "__data_dir__:/evita/data" \
index.docker.io/evitadb/evitadb:latest
```

<Note type="info">
Nahraďte `__data_dir__` cestou ke složce na hostitelském systému.
</Note>

Složka se začne plnit daty, jakmile vytvoříte první katalogy a kolekce entit. Její struktura
bude vypadat takto:

```plain
├── catalogA
├── catalogB
└── catalogC
```

Každá složka bude obsahovat jeden nebo více souborů s daty katalogu.

<Note type="question">

<NoteTitle toggles="true">

##### Chcete vědět více o databázových souborech, zálohování a obnově?
</NoteTitle>

Podrobnosti o struktuře složek a obsahu souborů najdete v kapitole o
[zálohování a obnově](backup-restore.md).

</Note>

### Konfigurace evitaDB v kontejneru

Všechna nastavení evitaDB v kontejneru můžete měnit pomocí proměnných prostředí zadaných v příkazu `run`:

```shell
## běžet interaktivně, použít hostitelské porty bez NAT, určit vlastní datový adresář a další konfigurační možnosti
docker run --name evitadb -i --net=host \
-v "__data_dir__:/evita/data" \
-v "__certificate_dir__:/evita/certificates" \
-e "EVITA_JAVA_OPTS=-agentlib:jdwp=transport=dt_socket,server=y,suspend=n,address=*:5000" \
-e "EVITA_ARGS=api.endpoints.graphQL.enabled=false api.endpoints.grpc.enabled=false" \
index.docker.io/evitadb/evitadb:latest
```

<Note type="info">
Příkaz spouští evitaDB a zpřístupňuje ladění Javy na portu `5000`. Vypíná webová API GraphQL a gRPC
a ponechává běžet pouze REST API (ve výchozím nastavení evitaDB spouští všechna dostupná API).
</Note>

K dispozici jsou tyto proměnné prostředí:

<Table caption="Seznam všech konfigurovatelných proměnných prostředí">
    <Thead>
        <Tr>
            <Th>Název proměnné</Th>
            <Th>Význam</Th>
        </Tr>
    </Thead>
    <Tbody>
        <Tr>
            <Td>**`EVITA_CONFIG_DIR`**</Td>
            <Td>Cesta ke složce s konfiguračními soubory, výchozí: `/evita/conf/`</Td>
        </Tr>
        <Tr>
            <Td>**`EVITA_STRICT_CONFIG_FILE_CHECK`**</Td>
            <Td>Volitelný příznak pro přísnou kontrolu konfiguračních souborů. Výchozí hodnota je `false`.</Td>
        </Tr>
        <Tr>
            <Td>**`EVITA_STORAGE_DIR`**</Td>
            <Td>Cesta ke složce pro ukládání dat, výchozí: `/evita/data/`</Td>
        </Tr>
        <Tr>
            <Td>**`EVITA_EXPORT_DIR`**</Td>
            <Td>Cesta ke složce pro export (dočasné úložiště pro zálohy a exporty), výchozí: `/evita/export/`</Td>
        </Tr>
        <Tr>
            <Td>**`EVITA_CERTIFICATE_DIR`**</Td>
            <Td>Cesta ke složce s automaticky generovanými serverovými certifikáty. Výchozí: `/evita/certificates/`</Td>
        </Tr>
        <Tr>
            <Td>**`EVITA_LOG_FILE`**</Td>
            <Td>Cesta ke konfiguračnímu souboru Logback, výchozí: `/evita/logback.xml`</Td>
        </Tr>
        <Tr>
            <Td>**`EVITA_JAVA_OPTS`**</Td>
            <Td>Argumenty příkazové řádky Javy (viz
            [seznam základních argumentů](https://docs.oracle.com/en/java/javase/27/docs/specs/man/java.html#overview-of-java-options)).
            Výchozí hodnota je prázdný řetězec. Pokud spouštíte `evita-server.jar` sami, předejte JVM stejné
            přepínače jako `docker/entrypoint.sh`. Umožňují vytvářet proxy objekty pro výrazy ve schématu
            a načítat nativní knihovny Netty.</Td>
        </Tr>
        <Tr>
            <Td>**`EVITA_ARGS`**</Td>
            <Td>
            Argumenty příkazové řádky serveru evitaDB. Výchozí hodnota je prázdný řetězec.

            Seznam dostupných argumentů najdete v konfiguračním souboru
            <SourceClass>evita_server/src/main/resources/evita-configuration.yaml</SourceClass>
            ve formě proměnných `${argument_name:default_value}`.

            Při předání argumentu aplikaci v Javě použijte předponu `-D`. Například hodnotu proměnné
            `${storage.lockTimeoutSeconds:50}` nastavíte argumentem `-Dstorage.lockTimeoutSeconds=90`.
            </Td>
        </Tr>
    </Tbody>
</Table>

### Nativní paměť pro transakce

Do paměťového limitu kontejneru započítejte kromě haldy Javy také transakční buffery.
Jádro databáze i každý katalog si při prvním použití vyhradí až `transaction.transactionMemoryBufferLimitSizeBytes`.
Tyto buffery využívají nativní paměť mimo fond přímých bufferů JVM. Limit `-XX:MaxDirectMemorySize`
se na ně nevztahuje.

### SIMD jádra pro bitmapové operace

Image spouští server s přepínačem `--add-modules jdk.incubator.vector`, který zpřístupňuje inkubační modul JDK
[Vector API](https://openjdk.org/jeps/448). Bitmapové indexy evitaDB ho využívají k počítání jedničkových bitů
a k logickým operacím potřebným pro průnik, sjednocení a rozdíl dvou hustých bitmap. Na procesorech s vektorovými
registry širokými alespoň 256 bitů pak tyto operace využívají instrukce SIMD.

Modul je volitelný. Pokud chybí, procesor podporuje jen užší vektory nebo JVM běží bez optimalizujícího
kompilátoru JIT (`-Xint`, `-XX:TieredStopAtLevel` pod 4), výpočet provede skalární kód se stejnými výsledky.
Aktivní režim ohlásí jeden řádek při startu:

```
roaring vector kernels: bitmap=vector(512-bit) array=scalar (bitmap: jdk.incubator.vector present, JIT compiler available, self-test passed; array: no usable vector implementation)
```

JVM také vypíše řádek `WARNING: Using incubator modules: jdk.incubator.vector`, kterým oznamuje použití
inkubačního modulu.

Pro diagnostiku můžete režim zvolit pomocí dvou systémových vlastností:

<Table caption="Systémové vlastnosti pro výběr bitmapových jader">
    <Thead>
        <Tr>
            <Th>Vlastnost</Th>
            <Th>Význam</Th>
        </Tr>
    </Thead>
    <Tbody>
        <Tr>
            <Td>**`-Devita.roaring.vector=false`**</Td>
            <Td>Použije skalární kód bez ohledu na možnosti běhového prostředí</Td>
        </Tr>
        <Tr>
            <Td>**`-Devita.roaring.vector.bitmap=false`**</Td>
            <Td>Použije skalární kód pouze pro operace s hustými bitmapami</Td>
        </Tr>
    </Tbody>
</Table>

Obojí lze předat přes `EVITA_JAVA_OPTS`.

<Note type="info">

<NoteTitle toggles="true">

##### Alternativní způsob konfigurace evitaDB
</NoteTitle>

Celý konfigurační soubor YAML můžete také připojit jako samostatný svazek:

</Note>

```shell
## běžet interaktivně, zničit kontejner po ukončení, použít hostitelské porty bez NAT, určit vlastní datový adresář a konfigurační soubor
docker run --name evitadb -i --net=host \
-v "__config_file__:/evita/conf/evita-configuration.yaml" \
-v "__data_dir__:/evita/data" \
-v "__certificate_dir__:/evita/certificates" \
index.docker.io/evitadb/evitadb:latest
```

Nahraďte `__config_file__` cestou k souboru YAML a `__data_dir__` a `__certificate_dir__`
cestami k existujícím složkám na hostitelském systému.

<Note type="info">

Obsah by měl odpovídat výchozímu konfiguračnímu souboru
<SourceClass>evita_server/src/main/resources/evita-configuration.yaml</SourceClass>, ale v některých nastaveních
můžete uvádět konstanty místo proměnných.

</Note>

### Kontrola stavu kontejneru

Stav kontejneru zkontrolujete příkazem `docker ps`. Výstup bude vypadat přibližně takto:

```shell
host@username:~ $ docker ps
CONTAINER ID   IMAGE                    COMMAND            CREATED         STATUS         PORTS     NAMES
0e4483f9c32e   evitadb/evitadb:latest   "/entrypoint.sh"   7 seconds ago   Up 6 seconds             evitadb
```

<Note type="info">

Pokud kontejner používá síť hostitele (`--net=host`), ve výstupu žádné porty neuvidíte. Pokud porty
[otevřete nebo přemapujete](#otevření-a-přemapování-portů), výstup ukáže i jejich nastavení.

</Note>

### Kontrola stavu API

Stav všech povolených API můžete zkontrolovat příkazem `curl` přes [sondu připravenosti](observe.md#sonda-připravenosti).
Sonda interními požadavky HTTP ověří, zda jsou API připravena obsluhovat požadavky, a vrátí jejich stav v jedné
odpovědi.

Stav GraphQL a REST API můžete příkazem `curl` ověřit i jednotlivě.

#### GraphQL

Pro GraphQL API spusťte (platí pro výchozí konfiguraci evitaDB):
```shell
curl -k -X POST "https://localhost:5555/gql/system" \
  -H 'Content-Type: application/json' \
  -d '{"query":"{liveness}"}'
```
Pokud GraphQL API běží, vrátí následující odpověď:
```json
{"data":{"liveness":true}}
```

#### REST

Pro REST API spusťte (platí pro výchozí konfiguraci evitaDB):
```shell
curl -k "https://localhost:5555/rest/system/liveness" \
  -H 'Content-Type: application/json'
```
Pokud REST API běží, vrátí následující odpověď:
```json
{"liveness":true}
```

### Řízení logování

evitaDB používá logovací fasádu [Slf4j](https://www.slf4j.org/) s implementací [Logback](https://logback.qos.ch/),
kterou můžete změnit. Výchozí konfiguraci Logbacku najdete v souboru
<SourceClass>evita_server/src/main/resources/META-INF/logback.xml</SourceClass>.

Výchozí konfiguraci Logbacku můžete zcela nahradit připojením vlastního
[konfiguračního souboru Logbacku](https://logback.qos.ch/manual/configuration.html#syntax) jako svazku:

```shell
## běžet interaktivně, zničit kontejner po ukončení, použít hostitelské porty bez NAT, určit vlastní datový adresář a konfigurační soubor
docker run --name evitadb -i --net=host \
-v "__config_file__:/evita/conf/evita-configuration.yaml" \
-v "__data_dir__:/evita/data" \
-v "__certificate_dir__:/evita/certificates" \
-v "__path_to_log_file__:/evita/logback.xml" \
index.docker.io/evitadb/evitadb:latest
```

Nahraďte `__path_to_log_file__` cestou ke svému konfiguračnímu souboru Logbacku.

### Restartování existujícího kontejneru

Běžící pojmenovaný kontejner můžete zastavit a znovu spustit tímto příkazem:

```shell
# restart běžícího kontejneru
docker restart evitadb
```

ID běžícího kontejneru můžete také zjistit příkazem `docker ps` a restartovat kontejner pomocí
[zkráceného ID](https://docs.docker.com/engine/reference/run/#name---name):

```shell
docker restart b0c7b140c6a7
```

### Docker Compose

Pokud chcete evitaDB spouštět společně s dalšími službami nebo s vlastní aplikací v Dockeru, přidejte ji
do konfiguračního souboru Docker Compose. Základní konfigurace může vypadat takto:

```yaml
version: "3.7"
services:
  evita:
    image: index.docker.io/evitadb/evitadb:latest
    environment:
      - EVITA_JAVA_OPTS=-agentlib:jdwp=transport=dt_socket,server=y,suspend=n,address=*:5000
    volumes:
      - ./path/toYourDataDirectory:/evita/data
      - ./path/toYourCertificateDirectory:/evita/certificates
    ports:
      - 5000:5000
      - 5555:5555
```

Všechny dříve popsané možnosti použití Dockeru platí i pro Docker Compose:

- [proměnnými prostředí](#konfigurace-evitadb-v-kontejneru) nastavíte evitaDB
- [svazky](#konfigurace-perzistentního-úložiště-databáze) připojíte datovou složku
- v nastavení [portů](#otevření-a-přemapování-portů) určíte jejich mapování