---
title: Spuštění
perex: Pokud chcete provozovat evitaDB jako samostatnou službu na svém serveru, můžete použít Docker. Tato kapitola popisuje, jak spustit evitaDB v Dockeru a jak ji nakonfigurovat.
date: '17.1.2023'
author: Ing. Jan Novotný
proofreading: done
translated: 'true'
commit: '5b3889243f9c6cc88c5bc7360875a72804d1126e'
---
Docker image je založen na image Azul Zulu OpenJDK 21 (viz <SourceClass>docker/Dockerfile</SourceClass>)
a je publikován na [Docker Hub](https://hub.docker.com/repository/docker/evitadb/evitadb/general).

### Instalace Dockeru

Než začneme, musíte si nainstalovat Docker. Návod pro vaši platformu najdete v
[dokumentaci Dockeru](https://docs.docker.com/get-docker/).

### Stažení a spuštění image

Jakmile je Docker nainstalován, musíte stáhnout image evitaDB z
[Docker Hub](https://hub.docker.com/repository/docker/evitadb/evitadb/general) a vytvořit kontejner.
Obojí můžete provést jedním příkazem pomocí `docker run`. Toto je nejjednodušší způsob, jak spustit evitaDB pro testovací účely:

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
                přiřadí kontejneru jméno `evitadb`.

                pokud kontejneru jméno nedáte, Docker mu vygeneruje náhodné jméno.
            </Td>
        </Tr>
        <Tr>
            <Td>`-i`</Td>
            <Td>
                udržuje STDIN otevřený – kontejner poběží v popředí a v konzoli uvidíte standardní/chybový výstup
                kontejneru. Kontejner můžete zastavit odesláním signálu terminálu (obvykle klávesová zkratka
                `Ctrl`+`C` nebo `Command`+`.` na MacOS).
            </Td>
        </Tr>
        <Tr>
            <Td>`--rm`</Td>
            <Td>
                odstraní souborový systém (data) vytvořený evitaDB, po zastavení evitaDB tímto příkazem nezůstane
                na vašem systému nic, tento argument je zvláště užitečný pro testovací účely
            </Td>
        </Tr>
        <Tr>
            <Td>`--net=host`</Td>
            <Td>
            instruuje Docker, aby přímo použil síťový stack hostitelského systému, tímto způsobem se evitaDB chová,
            jako by běžela přímo na síti hostitelského systému. Pokud je port nastavený v konfiguraci evitaDB již
            na systému obsazen, Evita nedokáže nastavit příslušné webové API (viz další kapitola pro přemapování portů
            nebo [konfigurace evitaDB](configure.md) pro specifikaci otevřených portů)
            </Td>
        </Tr>
    </Tbody>
</Table>
</Note>

#### Otevření / přemapování portů

Zjednodušený příkaz sdílí síť s hostitelem, což není vždy nejlepší přístup. Můžete selektivně
otevírat/přemapovávat porty otevřené uvnitř Docker kontejneru následujícím způsobem:

```shell
# běžet v popředí, zničit kontejner po ukončení, použít přesné mapování portů hostitele
docker run --name evitadb -i --rm \
        -p 5555:5555 \              
        index.docker.io/evitadb/evitadb:latest
```

<Note type="info">

Argument `-e "EVITA_ARGS=api.endpointDefaults.exposeOn=localhost"` by měl být použit, pokud je evitaLab a/nebo Open API
schéma generováno a používáno z hostitelského systému, na kterém běží docker kontejner. Tento argument není nutný,
pokud kontejner sdílí síť s hostitelem pomocí argumentu `--net=host`. Argument říká evitaDB běžící v kontejneru,
aby pro generované URL ve schématech a síťové požadavky evitaLab použila jako doménu `localhost`. Jinak by byla
použita vnitřní hostname kontejneru, která není z vnějšího hostitelského systému přístupná.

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
            přemapování portů ve formátu `host port`:`container port`, takže můžete přemapovat výchozí porty
            otevřené evitaDB uvnitř kontejneru na jiné porty na hostitelském systému.
            </Td>
        </Tr>
    </Tbody>
</Table>
</Note>

### Konfigurace perzistentního úložiště databáze

Pro běžné použití budete pravděpodobně chtít určit složku pro ukládání dat evitaDB a snadno k nim přistupovat
ve struktuře souborového systému hostitele. Můžete určit libovolnou (zpočátku) prázdnou složku hostitele pro
ukládání databázových souborů evitaDB:

```shell
## běžet v popředí, použít hostitelské porty bez NAT, určit vlastní datový adresář
docker run -i --net=host \
-v "__data_dir__:/evita/data" \
index.docker.io/evitadb/evitadb:latest
```

<Note type="info">
Je potřeba nahradit `__data_dir__` cestou ke složce na vašem hostitelském systému.
</Note>

Složka se začne plnit daty, jakmile vytvoříte první katalogy a kolekce entit. Organizace
složky bude vypadat takto:

```plain
├── catalogA
├── catalogB
└── catalogC
```

Každá složka bude obsahovat jeden nebo více souborů reprezentujících obsah katalogu.

<Note type="question">

<NoteTitle toggles="true">

##### Chcete vědět více o DB souborech, zálohování a obnově?
</NoteTitle>

Podrobnosti o struktuře složek a obsahu souborů jsou popsány v kapitole
[zálohování a obnovení](backup-restore.md).

</Note>

### Konfigurace evitaDB v kontejneru

Všechna nastavení evitaDB v kontejneru můžete ovládat pomocí proměnných prostředí zadaných v příkazu `run`:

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
Příklad výše spouští evitaDB a otevírá Java debug na portu `5000`. Také zakazuje GraphQL a gRPC webová API
a ponechává běžet pouze REST API (ve výchozím nastavení evitaDB spouští všechna dostupná API).
</Note>

Můžete využít všechny následující proměnné:

<Table caption="Seznam všech konfigurovatelných proměnných prostředí">
    <Thead>
        <Tr>
            <Th>Název proměnné</Th>
            <Th>Význam</Th>
        </Tr>
    </Thead>
    <Tbody>
        <Tr>
            <Td>EVITA_CONFIG_DIR</Td>
            <Td>Cesta ke složce s konfiguračními soubory, výchozí: `/evita/conf/`</Td>
        </Tr>
        <Tr>
            <Td>EVITA_STRICT_CONFIG_FILE_CHECK</Td>
            <Td>Volitelný příznak, který může nastavit validaci konfiguračních souborů na přísnou. Výchozí: `false`</Td>
        </Tr>
        <Tr>
            <Td>EVITA_STORAGE_DIR</Td>
            <Td>Cesta ke složce pro ukládání dat, výchozí: `/evita/data/`</Td>
        </Tr>
        <Tr>
            <Td>EVITA_EXPORT_DIR</Td>
            <Td>Cesta ke složce pro export (dočasné úložiště pro zálohy a exporty), výchozí: `/evita/export/`</Td>
        </Tr>
        <Tr>
            <Td>EVITA_CERTIFICATE_DIR</Td>
            <Td>Cesta ke složce s automaticky generovanými serverovými certifikáty. Výchozí: `/evita/certificates/`</Td>
        </Tr>
        <Tr>
            <Td>EVITA_LOG_FILE</Td>
            <Td>Cesta ke konfiguračnímu souboru Logback, výchozí: `/evita/logback.xml`</Td>
        </Tr>
        <Tr>
            <Td>EVITA_JAVA_OPTS</Td>
            <Td>Java příkazové argumenty
            (seznam základních argumentů [najdete zde](https://docs.oracle.com/en/java/javase/21/docs/specs/man/java.html#overview-of-java-options)),
            výchozí: žádné (prázdný řetězec). Příznaky `--add-opens`, které evitaDB potřebuje, jsou již součástí
            entrypointu image. Pokud spouštíte `evita-server.jar` sami, předejte stejné příznaky jako `docker/entrypoint.sh`,
            jinak selžou upserty referencí se schémovým výrazem na JDK 21.</Td>
        </Tr>
        <Tr>
            <Td>EVITA_ARGS</Td>
            <Td>
            Příkazové argumenty serveru evitaDB, výchozí: žádné (prázdný řetězec)

            seznam všech dostupných argumentů je uveden v konfiguračním souboru:
            <SourceClass>evita_server/src/main/resources/evita-configuration.yaml</SourceClass>
            formát argumentu je viditelný ve tvaru proměnných `${argument_name:default_value}`

            pro předání argumentu Java aplikaci je třeba jej předřadit `-D`, správný název argumentu pro
            proměnnou `${storage.lockTimeoutSeconds:50}` je `-Dstorage.lockTimeoutSeconds=90`
            </Td>
        </Tr>
    </Tbody>
</Table>

### SIMD bitmapové jádra

Image spouští server s `--add-modules jdk.incubator.vector`, což zpřístupňuje inkubující
[Vector API](https://openjdk.org/jeps/448) v JDK. Bitmapové indexy evitaDB jej využívají pro výpočty počtu jedniček
(population-count) a booleovských operací, které stojí za každým průnikem, sjednocením a rozdílem dvou hustých bitmap,
takže tyto operace běží jako SIMD instrukce na CPU, které nabízí vektorové registry alespoň 256 bitů široké.

Modul je volitelný. Pokud v runtime chybí, pokud CPU nabízí pouze úzké vektory nebo pokud JVM běží bez optimalizujícího
JIT kompilátoru (`-Xint`, `-XX:TieredStopAtLevel` pod 4), stejná aritmetika se počítá skalárním kódem, který dává
identické výsledky. Který z režimů je aktivní, je oznámeno jedním řádkem při startu:

```
roaring vector kernels: bitmap=vector(512-bit) array=scalar (bitmap: jdk.incubator.vector present, JIT compiler available, self-test passed; array: no usable vector implementation)
```

JVM také vypíše jeden řádek `WARNING: Using incubator modules: jdk.incubator.vector`, což je oznámení JDK o použití
inkubujícího modulu.

Výběr režimu lze ovlivnit dvěma systémovými vlastnostmi, které jsou určeny pro diagnostiku:

<Table caption="Systémové vlastnosti pro výběr bitmapových jader">
    <Thead>
        <Tr>
            <Th>Vlastnost</Th>
            <Th>Význam</Th>
        </Tr>
    </Thead>
    <Tbody>
        <Tr>
            <Td>-Devita.roaring.vector=false</Td>
            <Td>Spustí skalární jádra bez ohledu na možnosti runtime</Td>
        </Tr>
        <Tr>
            <Td>-Devita.roaring.vector.bitmap=false</Td>
            <Td>Spustí skalární jádra pouze pro aritmetiku hustých bitmap</Td>
        </Tr>
    </Tbody>
</Table>

Obojí lze předat přes `EVITA_JAVA_OPTS`.

<Note type="info">

<NoteTitle toggles="true">

##### Alternativní způsob konfigurace evitaDB
</NoteTitle>

Celý konfigurační YAML soubor můžete také poskytnout pomocí speciálního svazku následujícím způsobem:

</Note>

```shell
## běžet interaktivně, zničit kontejner po ukončení, použít hostitelské porty bez NAT, určit vlastní datový adresář a konfigurační soubor
docker run --name evitadb -i --net=host \
-v "__config_file__:/evita/conf/evita-configuration.yaml" \
-v "__data_dir__:/evita/data" \
-v "__certificate_dir__:/evita/certificates" \
index.docker.io/evitadb/evitadb:latest
```

Je potřeba nahradit `__config_file__` cestou k YAML souboru a `__data_dir__`, `__certificate_dir__`
existujícími složkami na hostitelském systému.

<Note type="info">

Obsah by měl odpovídat výchozímu konfiguračnímu souboru
<SourceClass>evita_server/src/main/resources/evita-configuration.yaml</SourceClass>, ale v některých nastaveních
můžete uvádět konstanty místo proměnných.

</Note>

### Kontrola stavu kontejneru

Stav kontejneru můžete zkontrolovat spuštěním příkazu `docker ps`, a uvidíte podobný výstup:

```shell
host@username:~ $ docker ps
CONTAINER ID   IMAGE                    COMMAND            CREATED         STATUS         PORTS     NAMES
0e4483f9c32e   evitadb/evitadb:latest   "/entrypoint.sh"   7 seconds ago   Up 6 seconds             evitadb
```

<Note type="info">

Pokud používáte síťový stack hostitele (`--net=host`), neuvidíte ve výstupu žádné porty. Pokud použijete
[přemapování/otevření portů](#otevření--přemapování-portů), uvidíte zde také konfiguraci portů.

</Note>

### Kontrola stavů API

Stav všech povolených API můžete zkontrolovat pomocí příkazu `curl` a naší [readiness probe](observe.md#readiness-probe).
Tato sonda ověří, že API jsou připravena obsluhovat požadavky pomocí interních HTTP volání a vrátí jejich stav v jedné
odpovědi.

Stavy GraphQL a REST API můžete také zkontrolovat ručně pomocí příkazu `curl`.

#### GraphQL

Pro GraphQL API spusťte (platí pro výchozí konfiguraci evitaDB):
```shell
curl -k -X POST "https://localhost:5555/gql/system" \
  -H 'Content-Type: application/json' \
  -d '{"query":"{liveness}"}'
```
mělo by se vrátit následující potvrzení o živosti GraphQL API:
```json
{"data":{"liveness":true}}
```

#### REST

Pro REST API spusťte (platí pro výchozí konfiguraci evitaDB):
```shell
curl -k "https://localhost:5555/rest/system/liveness" \
  -H 'Content-Type: application/json'
```
mělo by se vrátit následující potvrzení o živosti REST API:
```json
{"liveness":true}
```

### Řízení logování

evitaDB používá logovací fasádu [Slf4j](https://www.slf4j.org/) s implementací [Logback](https://logback.qos.ch/),
ale můžete ji libovolně změnit. Výchozí konfigurace logback je definována v souboru
<SourceClass>evita_server/src/main/resources/META-INF/logback.xml</SourceClass>.

Výchozí konfiguraci logback můžete zcela přepsat poskytnutím vlastního
[logback konfiguračního souboru](https://logback.qos.ch/manual/configuration.html#syntax) ve svazku:

```shell
## běžet interaktivně, zničit kontejner po ukončení, použít hostitelské porty bez NAT, určit vlastní datový adresář a konfigurační soubor
docker run --name evitadb -i --net=host \
-v "__config_file__:/evita/conf/evita-configuration.yaml" \
-v "__data_dir__:/evita/data" \
-v "__certificate_dir__:/evita/certificates" \
-v "__path_to_log_file__:/evita/logback.xml" \
index.docker.io/evitadb/evitadb:latest
```

Je potřeba nahradit `__path_to_log_file__` cestou ke svému logback konfiguračnímu souboru.

### Restartování existujícího kontejneru

Běžící (a pojmenovaný) kontejner můžete zastavit a znovu spustit pomocí následujících příkazů:

```shell
# restart běžícího kontejneru
docker restart evitadb
```

Alternativně můžete použít `docker ps` pro získání ID běžícího kontejneru a restartovat jej pomocí
[krátkého UUID identifikátoru](https://docs.docker.com/engine/reference/run/#name---name):

```shell
docker restart b0c7b140c6a7
```

### Docker Compose

Pokud chcete používat evitaDB v orchestraci s dalšími službami nebo s vlastní dockerizovanou aplikací, můžete
evitaDB použít v souboru Docker compose. Základní konfigurace může vypadat takto:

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

- použijte [proměnné prostředí](#konfigurace-evitadb-v-kontejneru) pro konfiguraci evitaDB
- použijte [svazky](#konfigurace-perzistentního-úložiště-databáze) pro nastavení datové složky
- použijte [porty](#otevření--přemapování-portů) pro mapování portů v docker kompozici