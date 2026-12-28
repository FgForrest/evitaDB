---
title: Konfigurace
perex: Tento článek je kompletním průvodcem konfigurací instance evitaDB.
date: '14.7.2024'
author: Ing. Jan Novotný
proofreading: done
translated: 'true'
commit: '1caae07d834ffb048038dae546f90e8a1bb42f2b'
---
Server evitaDB se konfiguruje ve formátu YAML. Následující ukázka obsahuje výchozí nastavení:

```yaml
name: evitaDB                                     # [viz Konfigurace názvu](#název)

server:                                           # [viz Konfigurace serveru](#konfigurace-serveru)
  requestThreadPool:
    minThreadCount: 4
    maxThreadCount: 16
    threadPriority: 5
    queueSize: 100
  transactionThreadPool:
    minThreadCount: 4
    maxThreadCount: 16
    threadPriority: 5
    queueSize: 100
  serviceThreadPool:
    minThreadCount: 4
    maxThreadCount: 16
    threadPriority: 5
    queueSize: 100
  queryTimeoutInMilliseconds: 5s
  transactionTimeoutInMilliseconds: 5m
  closeSessionsAfterSecondsOfInactivity: 60
  dropCollationKeysAfterSecondsOfInactivity: 300
  readOnly: false
  quiet: false
  usageStatisticsTracking: true
  engineMutationProgressRetentionInSeconds: 300
  engineMutationProgressRetentionLimit: 100
  trafficRecording:
    enabled: false
    sourceQueryTracking: false
    trafficMemoryBufferSizeInBytes: 4MB
    trafficDiskBufferSizeInBytes: 32MB
    exportFileChunkSizeInBytes: 16MB
    trafficSamplingPercentage: 100
    trafficFlushIntervalInMilliseconds: 1m

storage:                                          # [viz Konfigurace úložiště](#konfigurace-úložiště)
  storageDirectory: "./data"
  workDirectory: "/tmp"
  lockTimeoutSeconds: 60
  waitOnCloseSeconds: 60
  outputBufferSize: 4MB
  maxOpenedReadHandles: 80
  syncWrites: true
  computeCRC32C: true
  compress: false
  minimalActiveRecordShare: 0.5
  fileSizeCompactionThresholdBytes: 100MB
  timeTravelEnabled: false
  timeTravelSizeLimitBytes: 1GB
  minCompactionIntervalMilliseconds: 1m
  maxWasteActiveShare: 0.1

export:                                           # [viz Konfigurace exportu](#konfigurace-exportu)
  fileSystem:
    enabled: null
    sizeLimitBytes: 1G
    historyExpirationSeconds: 7d
    directory: "./export"
  s3:
    enabled: null
    sizeLimitBytes: 1G
    historyExpirationSeconds: 7d
    endpoint: null
    bucket: null
    accessKey: null
    secretKey: null
    region: null
    requestTimeoutInMillis: 30s

transaction:                                      # [viz Konfigurace transakcí](#konfigurace-transakcí)
  transactionWorkDirectory: /tmp/evita/transaction
  transactionMemoryBufferLimitSizeBytes: 16MB
  transactionMemoryRegionCount: 256
  walFileSizeBytes: 16MB
  walFileCountKept: 8
  waitForTransactionAcceptanceInMillis: 20s
  flushFrequencyInMillis: 10s
  checkpointIntervalInMillis: 1s
  conflictRingBufferSize: 65536
  conflictPolicy: ENTITY

cache:                                            # [viz Konfigurace cache](#konfigurace-cache)
  enabled: false
  reflection: CACHE
  minimalComplexityThreshold: 10K
  cacheSizeInBytes: null                           # bajty; null zvolí výchozí rozpočet, 0 vypne cache
  dropEntriesAfterSecondsOfInactivity: 600          # sekundy
  verifyOneHitIn: 1000                             # náhodně ověřit jeden z 1000 zásahů

api:                                              # [viz Konfigurace API](#konfigurace-api)
  workerGroupThreads: 4
  idleTimeoutInMillis: 60K
  requestTimeoutInMillis: 2K  
  maxEntitySizeInBytes: 2MB
  accessLog: false
  headers:
    forwardedUri: ["X-Forwarded-Uri"]
    forwardedFor: ["Forwarded", "X-Forwarded-For", "X-Real-IP"]
    label: ["X-EvitaDB-Label"]
    clientId: ["X-EvitaDB-ClientID"]
    traceParent: ["traceparent"]
  certificate:                                    # [viz Konfigurace TLS](#konfigurace-tls) 
    generateAndUseSelfSigned: true
    folderPath: './evita-server-certificates/'
    custom:
      certificate: null
      privateKey: null
      privateKeyPassword: null
  endpointDefaults:
    enabled: true
    host: ":5555"
    exposeOn: "localhost:5555"
    tlsMode: FORCE_TLS
    keepAlive: true
    mTLS:
      enabled: false
      allowedClientCertificatePaths: []
  endpoints:
    system:                                       # [viz Konfigurace System API](#konfigurace-system-api)
      enabled: null
      host: null
      exposeOn: null
      tlsMode: FORCE_NO_TLS
      keepAlive: null
      mTLS:
        enabled: null
        allowedClientCertificatePaths: null
    graphQL:                                      # [viz Konfigurace GraphQL API](#konfigurace-graphql-api)
      enabled: null
      host: null
      exposeOn: null
      tlsMode: null
      keepAlive: null
      parallelize: true
      documentCacheSizeInBytes: 16MB
      maxQueryDepth: 100
      maxQueryFieldsCount: 100000
      mTLS:
        enabled: null
        allowedClientCertificatePaths: null
    rest:                                         # [viz Konfigurace REST API](#konfigurace-rest-api)
      enabled: null
      host: null
      exposeOn: null
      tlsMode: null
      keepAlive: null
      mTLS:
        enabled: null
        allowedClientCertificatePaths: null
    gRPC:                                         # [viz Konfigurace gRPC API](#konfigurace-grpc-api)
      enabled: null
      host: null
      exposeOn: null
      tlsMode: null
      keepAlive: null
      exposeDocsService: false
      streamingRequestTimeoutInMillis: 300K
      mTLS:
        enabled: null
        allowedClientCertificatePaths: null
    lab:                                          # [viz Konfigurace evitaLab](#konfigurace-evitalab)
      enabled: null
      host: null
      exposeOn: null
      tlsMode: null
      keepAlive: null
      gui:
        enabled: true
        readOnly: false    
      mTLS:
        enabled: null
        allowedClientCertificatePaths: null
    observability:                                # [viz Konfigurace Observability](#konfigurace-observability)
      enabled: null
      host: null
      exposeOn: null
      tlsMode: FORCE_NO_TLS
      keepAlive: null
      tracing:
        serviceName: evitaDB
        endpoint: null
        protocol: grpc
      allowedEvents: null
      exportedQueryLabels: null
      readinessCatalogActivationTimeoutInMillis: 300K
      errorOriginLogging: INTERNAL
      mTLS:
        enabled: null
        allowedClientCertificatePaths: null
```

<Note type="info">

<NoteTitle toggles="true">

##### Existují nějaké zkratky pro velká čísla?
</NoteTitle>

Pro počty a velikosti můžete použít metrické zkratky. Všechny **rozlišují velká a malá písmena**.
Následující tabulky uvádějí také zkratky pro čas:

<Table caption="Formáty čísel">
    <Thead>
        <Tr>
            <Th>Zkratka</Th>
            <Th>Význam</Th>
            <Th>Příklad</Th>
        </Tr>
    </Thead>
    <Tbody>
        <Tr>
            <Td>K</Td>
            <Td>tisíc</Td>
            <Td>1K &rightarrow; 1 000</Td>
        </Tr>
        <Tr>
            <Td>M</Td>
            <Td>milion</Td>
            <Td>1M &rightarrow; 1 000 000</Td>
        </Tr>
        <Tr>
            <Td>G</Td>
            <Td>miliarda</Td>
            <Td>1G &rightarrow; 1 000 000 000</Td>
        </Tr>
        <Tr>
            <Td>T</Td>
            <Td>bilion</Td>
            <Td>1T &rightarrow; 1 000 000 000 000</Td>
        </Tr>
    </Tbody>
</Table>

<Table caption="Formáty velikostí">
    <Thead>
        <Tr>
            <Th>Zkratka</Th>
            <Th>Význam</Th>
            <Th>Příklad</Th>
        </Tr>
    </Thead>
    <Tbody>
        <Tr>
            <Td>KB</Td>
            <Td>kilobajt</Td>
            <Td>1KB &rightarrow; 1 024</Td>
        </Tr>
        <Tr>
            <Td>MB</Td>
            <Td>megabajt</Td>
            <Td>1MB &rightarrow; 1 048 576</Td>
        </Tr>
        <Tr>
            <Td>GB</Td>
            <Td>gigabajt</Td>
            <Td>1GB &rightarrow; 1 073 741 824</Td>
        </Tr>
        <Tr>
            <Td>TB</Td>
            <Td>terabajt</Td>
            <Td>1TB &rightarrow; 1 099 511 627 776</Td>
        </Tr>
    </Tbody>
</Table>

<Table caption="Formáty času">
    <Thead>
        <Tr>
            <Th>Zkratka</Th>
            <Th>Význam</Th>
            <Th>Příklad</Th>
        </Tr>
    </Thead>
    <Tbody>
        <Tr>
            <Td>s</Td>
            <Td>jedna sekunda</Td>
            <Td>1s &rightarrow; 1 sek.</Td>
        </Tr>
        <Tr>
            <Td>m</Td>
            <Td>jedna minuta</Td>
            <Td>1m &rightarrow; 60 sek.</Td>
        </Tr>
        <Tr>
            <Td>h</Td>
            <Td>jedna hodina</Td>
            <Td>1h &rightarrow; 3 600 sek.</Td>
        </Tr>
        <Tr>
            <Td>d</Td>
            <Td>jeden den</Td>
            <Td>1d &rightarrow; 86 400 sek.</Td>
        </Tr>
        <Tr>
            <Td>w</Td>
            <Td>jeden týden</Td>
            <Td>1w &rightarrow; 604 800 sek.</Td>
        </Tr>
        <Tr>
            <Td>y</Td>
            <Td>jeden rok</Td>
            <Td>1y &rightarrow; 31 556 926 sek.</Td>
        </Tr>
    </Tbody>
</Table>

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Kde najdu výchozí konfiguraci dodávanou s Docker image?
</NoteTitle>

Výchozí konfiguraci najdete v souboru <SourceClass>evita_server/src/main/resources/evita-configuration.yaml</SourceClass>.
Obsahuje zástupné proměnné, do kterých server při spuštění dosadí argumenty příkazové řádky nebo proměnné prostředí.
Soubor používá následující zápis:

```
${argument_name:defaultValue}
```
</Note>

## Přepisování výchozích hodnot

Existuje několik způsobů, jak přepsat výchozí hodnoty uvedené v souboru <SourceClass>evita_server/src/main/resources/evita-configuration.yaml</SourceClass> 
na classpath.

### Proměnné prostředí

Každou konfigurační vlastnost můžete přepsat proměnnou prostředí. Její název odvoďte od proměnné ve výchozím
konfiguračním souboru, jejíž název vždy vychází z cesty k vlastnosti. Převeďte název na velká písmena, nahraďte
tečky podtržítky a přidejte předponu `EVITADB_`. Vlastnost `server.requestThreadPool.minThreadCount` tak přepíšete
proměnnou prostředí `EVITADB_SERVER_REQUESTTHREADPOOL_MINTHREADCOUNT`.

### Argumenty příkazové řádky

Každou konfigurační vlastnost můžete přepsat také argumentem příkazové řádky v tomto formátu:

```shell
java -jar "target/evita-server.jar" "storage.storageDirectory=../data"
```

Argumenty aplikace mají přednost před proměnnými prostředí.

<Note type="info">

<NoteTitle toggles="true">

##### Jak nastavím argumenty aplikace v kontejneru Dockeru?

</NoteTitle>

V kontejneru Dockeru můžete argumenty aplikace předat proměnnou prostředí `EVITA_ARGS`:

```shell
docker run -i --rm --net=host -e EVITA_ARGS="storage.storageDirectory=../data" index.docker.io/evitadb/evitadb:latest
```

</Note>

### Vlastní konfigurační soubor

Výchozí konfiguraci můžete přepsat vlastním konfiguračním souborem v adresáři, který určíte argumentem
`configDir`. Soubor musí používat stejný formát YAML jako výchozí konfigurace. Stačí uvést vlastnosti, které
chcete změnit. Můžete použít i více souborů. Server je načte v abecedním pořadí podle názvu. Při sestavování
vlastní Docker image můžete konfigurační soubor přidat následujícím příkazem:

```shell
COPY "your_file.yaml" "$EVITA_CONFIG_DIR"
```

Ve složitější pipeline můžete do adresáře kopírovat soubory v různých fázích. Názvy zvolte tak, aby abecední
pořadí odpovídalo pořadí, v jakém se mají hodnoty přepisovat.

## Název

Každá instance serveru evitaDB by měla mít jedinečný název. Pokud ponecháte výchozí název `evitaDB`, server k němu
automaticky připojí hash z názvu hostitele, hlavní cesty k adresáři úložiště a času vytvoření tohoto adresáře.
Názvy se tak rozliší i při více spuštěních serveru na stejném stroji. Klienti podle názvu rozlišují servery
a přiřazují jim příslušné certifikáty.

## Konfigurace serveru

V obecném nastavení serveru evitaDB najdete například konfiguraci thread poolů, front a časových limitů.

<dl>
    <dt>requestThreadPool</dt>
    <dd>
        <p>Nastavuje limity hlavního thread poolu používaného pro obsluhu všech příchozích požadavků. Vlákna z tohoto poolu zpracovávají všechny 
        dotazy a aktualizace až do potvrzení/zrušení transakce. Více informací naleznete v [samostatné kapitole](#konfigurace-thread-poolu).</p>
    </dd>
    <dt>transactionThreadPool</dt>
    <dd>
        <p>Nastavuje limity thread poolu pro potvrzování transakcí. Jeho vlákna řeší konflikty, začleňují změny
        do hlavní větve a nahrazují používané sdílené indexy. Podrobnosti najdete v [samostatné kapitole](#konfigurace-thread-poolu).</p>
    </dd>
    <dt>serviceThreadPool</dt>
    <dd>
        <p>Nastavuje limity thread poolu služeb používaného pro servisní úlohy jako údržba, vytváření záloh, obnova záloh
        a podobně. Více informací naleznete v [samostatné kapitole](#konfigurace-thread-poolu).</p>
    </dd>
    <dt>queryTimeoutInMilliseconds</dt>
    <dd>
        <p>**Výchozí:** `5s`</p>
        <p>Nastavuje časový limit v milisekundách, po jehož uplynutí mají vlákna ukončit zpracování požadavků
        relací pouze pro čtení.</p>
    </dd>
    <dt>transactionTimeoutInMilliseconds</dt>
    <dd>
        <p>**Výchozí:** `5m`</p>
        <p>Nastavuje časový limit v milisekundách, po jehož uplynutí mají vlákna ukončit zpracování požadavků
        relací pro čtení a zápis.</p>
    </dd>
    <dt>closeSessionsAfterSecondsOfInactivity</dt>
    <dd>
        <p>**Výchozí:** `60`</p>
        <p>Určuje maximální dobu nečinnosti relace
        <SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaSessionContract.java</SourceClass>, po které
        ji server sám ukončí.</p>
    </dd>
    <dt>dropCollationKeysAfterSecondsOfInactivity</dt>
    <dd>
        <p>**Výchozí:** `300` (5 minut); `0` uchovává klíče po dobu běhu procesu</p>
        <p>Určuje, jak dlouho server drží řadicí klíč v cache od jeho posledního použití při porovnávání.
        Práce s pravidly řazení JVM při řazení nebo indexování lokalizovaného atributu je zhruba o dva řády
        náročnější než porovnání dvou předem vypočtených klíčů. evitaDB proto drží klíče v cache podle jazykového
        nastavení. Hromadný import nebo velká transakce nad řaditelným lokalizovaným atributem porovnává téměř
        všechny různé hodnoty. Cache takovou operaci výrazně zrychlí za cenu paměti úměrné počtu různých hodnot.
        Běžné dotazy používají mnohem menší podmnožinu. Časový limit určuje, jak dlouho v cache zůstanou klíče,
        které po importu už nikdo nepoužívá.</p>

        <Note type="info">

        <NoteTitle toggles="true">

        ##### Kdy má smysl časový limit změnit?
        </NoteTitle>

        Hromadný import 972 000 lokalizovaných článků trval stejně dlouho se zapnutým i vypnutým uvolňováním klíčů.
        Uvolňování přitom vrátilo přibližně 146 MB na každé jazykové nastavení.

        Dříve se zpomalila jen **první zápisová transakce po delší nečinnosti**, protože musela uvolněné klíče znovu
        vypočítat. U katalogu se 640 000 různými hodnotami narostla její doba ze 7,4 s na 12,9 s. Proto se klíče
        původně uchovávaly bez omezení. Transakce tehdy znovu sestavovala celou strukturu různých hodnot v indexu
        pro řazení. Vložení dnes vychází z vlastního bucketu a pracuje jen s několika hodnotami. Jako výchozí
        nastavení je proto vhodnější doba uchovávání omezená.

        Nasazení, která řadí podle velmi mála odlišných hodnot, nebo která chtějí držet klíče po celou dobu běhu procesu,
        mohou stále nastavit `0` a obnovit neomezené uchovávání.
        </Note>

        <p>*Velikost* cache určuje maximální počet slotů pro jedno jazykové nastavení. Nastavuje se systémovou
        vlastností `evita.collationKeyCache.size`, protože ji JVM potřebuje už při načtení třídy cache, dlouho před
        načtením tohoto souboru. Hodnota `0` cache úplně vypne. Výchozí hodnota vychází z maximální velikosti heapu,
        takže ji obvykle nemusíte měnit.</p>
    </dd>
    <dt>readOnly</dt>
    <dd>
        <p>**Výchozí:** `false`</p>
        <p>Přepíná server evitaDB do režimu pouze pro čtení. Server povolí čtení dat katalogů, které byly v datovém
           adresáři při spuštění instance, a odmítne aktualizace.</p>
    </dd>
    <dt>quiet</dt>
    <dd>
        <p>**Výchozí:** `false`</p>
        <p>Vypne pomocné zprávy, například informace o spuštění. Hlavní logování přes rozhraní
           [Slf4j](https://www.slf4j.org/) běží dál.</p>
         <Note type="warning">
            Pokud v jedné JVM běží více instancí serveru, toto nastavení nepoužívejte. V současné podobě není
            bezpečné pro souběžný běh více vláken.
        </Note>
    </dd>
    <dt>usageStatisticsTracking</dt>
    <dd>
        <p>**Výchozí:** `true`</p>
        <p>Určuje, zda databázový stroj počítá, jak často dotazy využívají jednotlivé indexy a funkce zapnuté
           příznaky schématu a jak často je databáze při zápisu aktualizuje. Tyto údaje používají správcovská volání
           `BrowseIndexes` a `ListSchemaCapabilityUsage`. Ukážou například, že údržba indexu kvůli `filterable()`
           stojí čas při každém zápisu, ačkoli ho žádný dotaz nepoužívá.</p>
        <p>Vypnutím sledování přijdete o tyto údaje, ale ušetříte hlavně paměť. Pro každý index odpadne záznam
           aktivity s pěti hodnotami typu long. Velký katalog přitom může mít stovky tisíc indexů. Při plánování
           dotazu už databáze nevyhledává záznam o funkci pro každý zvažovaný plán a při zápisu ho nevyhledává pro
           každý dotčený prvek.</p>
        <p>Obě správcovská volání dál vypisují všechny indexy a všechny deklarované funkce. Místo nulových počtů označí
           každý řádek jako **neměřený**. Nula v době aktivního měření může vést k závěru „tuto funkci nikdo nepoužívá,
           můžeme ji odebrat“. Při vypnutém měření by takový závěr mohl vést k neoprávněnému odebrání funkce.</p>
    </dd>
    <dt>engineMutationProgressRetentionInSeconds</dt>
    <dd>
        <p>**Výchozí:** `300` (5 minut); `0` zapomene výsledek ihned</p>
        <p>Každá operace na úrovni databázového stroje má ID průběhu. Patří sem vytvoření, přejmenování,
           nahrazení, duplikace, aktivace, deaktivace a smazání katalogu, jeho přepnutí do provozu nebo změna
           možnosti zápisu. Systémová API GraphQL a REST vracejí toto ID klientovi při asynchronním volání
           `...WithProgress`. Klient se s ním může přihlásit k odběru informací o průběhu. Nastavení určuje, jak
           dlouho po dokončení zůstane výsledek dostupný i klientovi, který se přihlásí později. Dokud operace běží,
           server ji eviduje.</p>
        <p>Server drží výsledky jen v paměti. Po restartu nebo na jiném uzlu clusteru tedy klient musí zjistit stav
           katalogu přímo, protože tam ID průběhu není známé.</p>
    </dd>
    <dt>engineMutationProgressRetentionLimit</dt>
    <dd>
        <p>**Výchozí:** `100`; `0` neuchovává žádný výsledek</p>
        <p>Maximální počet výsledků dokončených operací, které server drží současně (viz
           `engineMutationProgressRetentionInSeconds`). Probíhající operace se do limitu nepočítají. Limit platí
           společně pro všechny klienty a všechna API včetně gRPC a API pro Javu. Pokud jiní klienti zadají v krátké
           době mnoho operací, výsledek může zmizet, než se k odběru přihlásí pomalejší klient.</p>
    </dd>
</dl>

### Konfigurace thread poolu

<dl>
    <dt>minThreadCount</dt>
    <dd>
        <p>**Výchozí:** `4`</p>
        <p>Určuje minimální počet vláken v hlavním thread poolu evitaDB. Vlákna zpracovávají dotazy, transakční
        aktualizace a servisní úlohy, například vakuování nebo opětovné ověření cache. Hodnota by měla být alespoň
        rovná počtu jader procesoru.</p>
    </dd>
    <dt>maxThreadCount</dt>
    <dd>
        <p>**Výchozí:** `16`</p>
        <p>Definuje maximální počet vláken v hlavním thread poolu evitaDB. Hodnota by měla být násobkem hodnoty 
        `minThreadCount`.</p>
    </dd>
    <dt>threadPriority</dt>
    <dd>
        <p>**Výchozí:** `5`</p>
        <p>Definuje prioritu vláken vytvořených v poolu (pro budoucí použití).</p> 
    </dd>
    <dt>queueSize</dt>
    <dd>
        <p>**Výchozí:** `100`</p>
        <p>Určuje maximální počet úloh, které mohou ve frontě čekat na volné vlákno. Při plné frontě nové
        požadavky a další úlohy selžou s výjimkou.</p>
    </dd>
</dl>

### Konfigurace záznamu provozu

<dl>
    <dt>enabled</dt>
    <dd>
        <p>**Výchozí:** `false`</p>
        <p>Při hodnotě `true` server zaznamenává provoz všech katalogů do společného bufferu v paměti a na disku.
        Záznam můžete uložit do souboru. Pokud automatický záznam vypnete, můžete jej přesto spustit na vyžádání
        přes API. Záznam je navržený s ohledem na nízkou režii, ale pro produkční systémy ho nedoporučujeme.
        Proto je výchozí hodnota `false`.</p>
    </dd>
    <dt>sourceQueryTracking</dt>
    <dd>
        <p>**Výchozí:** `false`</p>
        <p>Pokud je nastaveno na `true`, server zaznamená dotaz v jeho původní podobě (GraphQL / REST / gRPC) a sleduje 
        poddotazy související s původním dotazem. To je užitečné pro ladění a analýzu výkonu, ale není
        nutné pro přehrávání provozu.</p>
    </dd>
    <dt>trafficMemoryBufferSizeInBytes</dt>
    <dd>
        <p>**Výchozí:** `4MB`</p>
        <p>Velikost paměťového bufferu pro záznam provozu v bajtech. U záznamu na vyžádání platí i tehdy, když
        má `enabled` hodnotu `false`. Velikost ovlivňuje počet souběžně zaznamenávaných relací. Server do tohoto
        bufferu nejprve shromáždí všechny požadavky jedné relace a pak je postupně uloží do diskového bufferu.</p>
    </dd>
    <dt>trafficDiskBufferSizeInBytes</dt>
    <dd>
        <p>**Výchozí:** `32MB`</p>
        <p>Velikost diskového bufferu pro záznam provozu v bajtech. U záznamu na vyžádání platí i tehdy, když
        má `enabled` hodnotu `false`. Jde o indexovaný kruhový buffer, jehož obsah můžete procházet v evitaLab.
        Čím je větší, tím více historie uchová.</p>
    </dd>
    <dt>exportFileChunkSizeInBytes</dt>
    <dd>
        <p>**Výchozí:** `16MB`</p>
        <p>Nastavuje velikost jedné části exportovaného souboru v bajtech. Při exportu záznamu provozu server soubor
        rozdělí na části této velikosti, zkomprimuje je a uloží do exportního adresáře.</p>
    </dd>
    <dt>trafficSamplingPercentage</dt>
    <dd>
        <p>**Výchozí:** `100`</p>
        <p>Určuje procento provozu, které se server snaží zachytit. Při hodnotě 0 nezachytí žádný provoz
           (stejně jako při `enabled: false`). Při hodnotě 100 se snaží zachytit vše.</p>
    </dd>
    <dt>trafficFlushIntervalInMilliseconds</dt>
    <dd>
        <p>**Výchozí:** `1m`</p>
        <p>Nastavuje interval v milisekundách, ve kterém server zapisuje buffer provozu na disk. Při vývoji
        s nízkým provozem a potřebou okamžitého ladění můžete nastavit 0. V produkci zvolte přiměřený interval,
        například 60 000 ms (jednu minutu).</p>
    </dd>
</dl>

## Konfigurace úložiště

Tato sekce obsahuje možnosti konfigurace pro úložnou vrstvu databáze.

<dl>
    <dt>storageDirectory</dt>
    <dd>
        <p>**Výchozí:** `./data`</p>
        <p>Definuje složku, do které evitaDB ukládá svá katalogová data. Cesta může být zadána relativně k pracovnímu
        adresáři aplikace nebo v absolutní podobě (doporučeno).</p>
    </dd>
    <dt>workDirectory</dt>
    <dd>
        <p>**Výchozí:** dočasný adresář Javy (systémová vlastnost `java.io.tmpdir`)</p>
        <p>Adresář, ve kterém evitaDB vytváří dočasné provozní soubory. Soubory existují nejdéle po dobu běhu instance.
        Cestu můžete zadat relativně vůči pracovnímu adresáři aplikace nebo jako absolutní (doporučeno).
        Ve výchozím nastavení se používá dočasný adresář Javy. Pokud je příliš malý nebo se pro pracovní soubory
        nehodí, nastavte jiný.</p>
    </dd>
    <dt>lockTimeoutSeconds</dt>
    <dd>
        <p>**Výchozí:** `60`</p>
        <p>Určuje maximální dobu, po kterou může vlákno čekat na získání exkluzivního WRITE zámku na soubor pro zápis
        dat. Změna této hodnoty by neměla být nutná, pokud vše funguje správně.</p>
    </dd>
    <dt>waitOnCloseSeconds</dt>
    <dd>
        <p>**Výchozí:** `60`</p>
        <p>Určuje, jak dlouho evitaDB čeká na uvolnění deskriptorů souboru pro čtení. Pokud se některý včas
        neuvolní, volající proces dostane výjimku. Při běžném provozu tuto hodnotu zpravidla nemusíte měnit.</p>
    </dd>
    <dt>outputBufferSize</dt>
    <dd>
        <p>**Výchozí:** `4MB`</p>
        <p>Před připsáním záznamu do datového souboru ho evitaDB serializuje do paměťového bufferu této velikosti.
        Pokud se záznam nevejde, rozdělí ho do několika navazujících rámců. Hodnota tedy omezuje velikost jednotlivého
        rámce, řetězce nebo binární hodnoty uvnitř záznamu. Buffer této velikosti používá každý právě zapisovaný
        rámec. Společný pool v celé JVM navíc drží nejvýše dva nečinné buffery na jádro procesoru dohromady
        pro všechny nastavené velikosti. Každý buffer má přesně nastavenou velikost. Komprese si při dokončování
        rámce půjčuje další buffer. Do limitu nečinných bufferů se vejdou obě pole i na jediném jádru.</p>
    </dd>
    <dt>maxOpenedReadHandles</dt>
    <dd>
        <p>**Výchozí:** `počet CPU * 20`</p>
        <p>Určuje nejvyšší počet současně otevřených deskriptorů souborů pro čtení.</p>
        <Note type="warning">
            Hodnota by měla odpovídat limitům souborových deskriptorů v operačním systému.
            Přečtěte si tyto články pro [Linux](https://www.baeldung.com/linux/limit-file-descriptors) nebo
            [macOS](https://gist.github.com/tombigel/d503800a282fcadbee14b537735d202c).
        </Note>
    </dd>
    <dt>syncWrites</dt>
    <dd>
        <p>**Výchozí:** `true`</p>
        <p>Určuje, zda úložiště v pravidelných „bezpečných bodech“ vynutí zápis interních bufferů operačního systému
        na disk. Ve výchozím nastavení je zápis zapnutý kvůli ochraně dat při výpadku napájení.
        Existují situace, kdy vypnutí této funkce může zlepšit výkon a klient může akceptovat riziko
        ztráty dat (např. při spouštění automatizovaných testů apod.).</p>
    </dd>
    <dt>computeCRC32C</dt>
    <dd>
        <p>**Výchozí:** `true`</p>
        <p>Určuje, zda evitaDB počítá kontrolní součty CRC32C při zápisu záznamů do úložiště klíč–hodnota a zda
        tyto součty při čtení ověřuje.</p>
        <p>Nastavení zároveň určuje, **jak write-ahead log přežije pád systému**. Vypnutí proto stojí víc než
        samotný výpočet kontrolního součtu. Po pádu mohou uprostřed záznamu chybět bajty, i když se následující
        bajty stihly zapsat na zařízení. Úložiště musí takovou mezeru buď rozpoznat, nebo zajistit, aby nevznikla:</p>
        <ul>
            <li>**`true`** – řetězec kumulativních součtů CRC32C ve WAL odhalí mezeru a obnova zkrátí log po poslední
                neporušenou transakci. Stačí tak **jedna synchronizace se zařízením na dávku transakcí**, což umožňuje
                zvyšovat propustnost commitů s počtem souběžných zapisovačů.</li>
            <li>**`false`** – délka souboru se nemění a záznam stále projde parsováním, takže by se při obnově poškozená
                data přehrála jako platná historie. evitaDB proto otevírá WAL s příznakem `DSYNC`, který vynutí
                synchronizaci **každého jednotlivého zápisu**. Po pádu tak může zůstat jen souvislý neporušený začátek
                logu. Za tuto záruku platí úložiště zhruba jednou synchronizací na zápis místo na dávku.</li>
        </ul>
        <Note type="warning">
            Důrazně doporučujeme toto nastavení ponechat na `true`. Kromě toho, že co nejdříve hlásí potenciálně poškozené záznamy,
            umožňuje write-ahead logu dávkovat synchronizace zařízení – takže jeho vypnutí stojí
            výrazně více na propustnosti zápisu než samotný výpočet kontrolního součtu.
        </Note>
    </dd>
    <dt>compress</dt>
    <dd>
        <p>**Výchozí:** `false`</p>
        <p>Zapíná kompresi dat. Pokud ji povolíte, evitaDB zkusí zkomprimovat všechna data a komprimovanou podobu uloží
        jen tehdy, když je menší než původní. Hodnota `true` může mírně zpomalit zápis a zrychlit čtení, které pak
        potřebuje méně pomalých diskových operací. V současnosti se používá standardní metoda ZIP/deflate.</p>
    </dd>
    <dt>minimalActiveRecordShare</dt>
    <dd>
        <p>**Výchozí:** `0.5` (při plýtvání nad 50 % je soubor zkompaktován)</p>
        <p>Minimální podíl aktivních záznamů v datovém souboru. Pokud podíl klesne pod tuto hranici a soubor zároveň
            překročí velikost `fileSizeCompactionThresholdBytes`, evitaDB provede kompakci. Vedle původního souboru
            vytvoří nový soubor, do kterého zapíše jen aktivní záznamy.</p>
    </dd>
    <dt>fileSizeCompactionThresholdBytes</dt>
    <dd>
        <p>**Výchozí:** `100MB`</p>
        <p>Minimální velikost souboru pro spuštění kompakce. Menší soubor evitaDB nekompaktuje, ani když podíl
            aktivních záznamů klesne pod minimum.</p>
    </dd>
    <dt>timeTravelEnabled</dt>
    <dd>
        <p>**Výchozí:** `false`</p>
        <p>Pokud je time travel zapnutý, datové soubory po kompakci zůstávají na disku, dokud je ve WAL dostupná jejich
        historie. Můžete tak vytvořit snapshot databáze k libovolnému okamžiku z historie pokryté WAL a ze snapshotu
        obnovit databázi se všemi daty dostupnými v daném okamžiku.</p>
        <p>Množství místa na disku pro tuto historii omezuje nastavení `timeTravelSizeLimitBytes`.</p>
    </dd>
    <dt>timeTravelSizeLimitBytes</dt>
    <dd>
        <p>**Výchozí:** `1GB`</p>
        <p>Horní hranice prostoru na disku, který může zabírat uchovávaná historie **nad rámec aktivní datové sady**, pro
            každý katalog. Nastavení je neaktivní, pokud není `timeTravelEnabled` nastaveno na `true`, protože jinak se žádná historická data
            neuchovávají.</p>
        <p>Při zapnutém time travel zůstává po každé kompakci na disku jedna úplná kopie původního datového souboru.
            O kompakci rozhoduje velikost souboru a množství nevyužitého místa v něm. O rotaci write-ahead logu
            rozhoduje množství připsaných dat. Nastavení uchovávání WAL (`walFileSizeBytes` × `walFileCountKept`)
            proto omezuje jen velikost WAL. Pro velikost samotné historie platí tento limit. Při jeho překročení
            evitaDB postupně odstraní nejstarší generace, dokud se historie do limitu opět nevejde.</p>
        <p>Způsob kompakce má dvě důsledky, které nelze konfigurovat:</p>
        <p>- Limit **nemůže omezit špičkové využití pod jednu generaci**. Kompakce zapíše plnou novou kopii předtím,
            než může být starý soubor odstraněn, takže přechodná špička je zhruba *aktivní + starý soubor* bez ohledu na zde nastavenou hodnotu.</p>
        <p>- Pokud limit **nepojme ani jednu generaci**, uchovávaná historie je fakticky nulová a time travel přestává fungovat.
            To je správný výklad instrukce, nikoliv chyba, proto je hlášeno varováním v logu místo přepsání hodnoty – minimální hranice
            uchovávání, která by překročila bajtový limit, by porušila kontrakt tohoto nastavení.</p>
        <p>Záporná hodnota znamená *bez limitu* a obnovuje chování před verzí 2026.2, kdy bylo uchovávání omezeno pouze
            write-ahead logem – což je charakteristika neomezeného růstu, kterou má tento limit odstranit. Hodnota
            `0` neuchovává žádnou historii.</p>
        <p>Úklid probíhá **i při vypnutém limitu**. Pokud žádný z uchovaných okamžiků už daný soubor nepoužívá,
            evitaDB ho uvolní bez ohledu na nastavenou hodnotu. Z takového souboru už nelze obnovit žádný stav
            a nemá smysl ho dál uchovávat.</p>
    </dd>
    <dt>minCompactionIntervalMilliseconds</dt>
    <dd>
        <p>**Výchozí:** `1m` (60000 ms)</p>
        <p>Minimální doba od poslední kompakce datového souboru do další kompakce vyvolané poklesem pod
            `minimalActiveRecordShare`. Častější přepis celého souboru stojí víc diskových operací, než kolik ušetří.
            Pokud podíl aktivních záznamů klesne pod `maxWasteActiveShare`, evitaDB provede kompakci ihned bez
            ohledu na interval. Hodnota `0` čekání úplně vypíná. O kompakci pak rozhodují pouze
            `minimalActiveRecordShare` a `fileSizeCompactionThresholdBytes`, stejně jako před verzí 2026.2.
            Interval má účinek jen tehdy, když je `maxWasteActiveShare` menší než `minimalActiveRecordShare`.
            Jinak není žádná oblast, ve které by kompakci mohl odložit.</p>
    </dd>
    <dt>maxWasteActiveShare</dt>
    <dd>
        <p>**Výchozí:** `0.1` (90 % plýtvání)</p>
        <p>Podíl aktivních záznamů, pod kterým evitaDB provede kompakci ihned bez ohledu na
            `minCompactionIntervalMilliseconds`. Tato nouzová hranice musí být nižší než `minimalActiveRecordShare`,
            aby měl `minCompactionIntervalMilliseconds` účinek. Při výchozí hodnotě `0.1` tak výchozí minutový
            interval stále může kompakci odložit.</p>
    </dd>
</dl>

## Konfigurace exportu

evitaDB umí exportovat data do místního souborového systému nebo do úložiště kompatibilního s S3. Současně může být
aktivní jen jeden exportní backend. Pokud mají oba nastaveno `enabled: true`, server při spuštění ohlásí chybu.

### Konfigurace exportu do souborového systému

Místní souborový systém je výchozím cílem exportu, pokud výslovně nepovolíte jiný backend.

<dl>
    <dt>enabled</dt>
    <dd>
        <p>**Výchozí:** `null` (výchozí je true, pokud není povolen jiný backend)</p>
        <p>Hodnota `true` povolí export do místního souborového systému. Pokud mají `fileSystem.enabled`
        i `s3.enabled` hodnotu `null`, použije server souborový systém automaticky.</p>
    </dd>
    <dt>sizeLimitBytes</dt>
    <dd>
        <p>**Výchozí:** `1G`</p>
        <p>Určuje maximální celkovou velikost exportovaných souborů včetně souboru s metadaty ke každému exportu.
        Při překročení limitu server maže nejstarší soubory, dokud celková velikost neklesne pod limit.</p>
        <p>Do limitu se musí vejít i každá jednotlivá záloha, záznam JFR nebo záznam provozu. Při překročení server
        úlohu okamžitě zastaví a výstup neuloží. Chybová zpráva uvede název tohoto nastavení.
        Pro uchování většího souboru zvyšte limit a restartujte server.</p>
    </dd>
    <dt>historyExpirationSeconds</dt>
    <dd>
        <p>**Výchozí:** `7d`</p>
        <p>Určuje maximální stáří exportovaných souborů. Starší soubory server automaticky odstraní.</p>
    </dd>
    <dt>directory</dt>
    <dd>
        <p>**Výchozí:** `./export`</p>
        <p>Definuje složku, do které evitaDB ukládá exportované soubory. Cesta může být zadána relativně k pracovnímu
        adresáři aplikace nebo v absolutní podobě (doporučeno). Soubory jsou automaticky odstraňovány podle limitů
        definovaných v `historyExpirationSeconds` a `sizeLimitBytes`.</p>
    </dd>
</dl>

### Konfigurace exportu do S3

Export do úložiště kompatibilního s S3 vyžaduje modul `evita_export_s3` na classpath.

<dl>
    <dt>enabled</dt>
    <dd>
        <p>**Výchozí:** `null` (zakázáno)</p>
        <p>Hodnota `true` povolí export do úložiště kompatibilního s S3. Při zapnutí musíte vyplnit pole `endpoint`,
        `bucket`, `accessKey` a `secretKey`.</p>
    </dd>
    <dt>sizeLimitBytes</dt>
    <dd>
        <p>**Výchozí:** `1G`</p>
        <p>Určuje maximální celkovou velikost exportovaných souborů. Při překročení limitu server maže nejstarší soubory,
        dokud celková velikost neklesne pod limit.</p>
        <p>Do limitu se musí vejít i každá jednotlivá záloha, záznam JFR nebo záznam provozu. Při překročení server
        úlohu okamžitě zastaví a výstup neuloží. Chybová zpráva uvede název tohoto nastavení.
        Pro uchování většího souboru zvyšte limit a restartujte server.</p>
    </dd>
    <dt>historyExpirationSeconds</dt>
    <dd>
        <p>**Výchozí:** `7d`</p>
        <p>Určuje maximální stáří exportovaných souborů. Starší soubory server automaticky odstraní.</p>
    </dd>
    <dt>endpoint</dt>
    <dd>
        <p>**Výchozí:** `null`</p>
        <p>URL endpointu S3-kompatibilního úložiště (např. `https://s3.amazonaws.com` pro AWS S3 nebo
        `https://play.min.io` pro MinIO). Povinné při zapnutí S3.</p>
    </dd>
    <dt>bucket</dt>
    <dd>
        <p>**Výchozí:** `null`</p>
        <p>Název S3 bucketu, do kterého budou exportované soubory ukládány. Povinné při zapnutí S3.</p>
    </dd>
    <dt>accessKey</dt>
    <dd>
        <p>**Výchozí:** `null`</p>
        <p>Přístupový klíč pro autentizaci S3. Povinné při zapnutí S3.</p>
    </dd>
    <dt>secretKey</dt>
    <dd>
        <p>**Výchozí:** `null`</p>
        <p>Tajný klíč pro autentizaci S3. Povinné při zapnutí S3.</p>
    </dd>
    <dt>region</dt>
    <dd>
        <p>**Výchozí:** `null`</p>
        <p>Region AWS pro bucket S3, například `us-east-1`. Některé služby kompatibilní s S3 region nevyžadují.</p>
    </dd>
    <dt>requestTimeoutInMillis</dt>
    <dd>
        <p>**Výchozí:** `30s`</p>
        <p>Určuje časový limit pro navázání spojení a jednotlivé operace čtení a zápisu na socketu.
        Celé nahrávání může trvat déle, pokud data průběžně přicházejí. Stejná hodnota omezuje čekání na operace
        s bucketem, stahování, mazání a čtení metadat. Pokud má služba S3 nebo síť delší odezvu, limit zvyšte.</p>
    </dd>
</dl>

## Konfigurace transakcí

Tato nastavení určují, jak úložiště databáze zpracovává transakce.

<dl>
    <dt>transactionWorkDirectory</dt>
    <dd>
        <p>**Výchozí:** `/tmp/evita/transaction`</p>
        <p>Adresář na místním disku, kde evitaDB vytváří dočasné soubory a podadresáře pro transakce.
            Ve výchozím nastavení používá dočasný adresář. Vlastní adresář může předejít problémům s místem na disku.</p>
    </dd>
    <dt>transactionMemoryBufferLimitSizeBytes</dt>
    <dd>
        <p>**Výchozí:** `16MB`</p>
        <p>Velikost transakčního bufferu v bajtech mimo heap. Buffer uchovává dočasná izolovaná data transakce,
            dokud se transakce nepotvrdí. Když se buffer zaplní, evitaDB zapíše transakční data ihned na disk
            a zpracování transakce se zpomalí.</p>
        <p>Každý katalog si alokuje buffer při první transakci. Databázový stroj si alokuje ještě jeden pro vlastní
            změny, například vytvoření katalogu. Po uzavření katalogu může evitaDB jeho buffer uvolnit, jakmile
            ho přestanou používat všechny transakce. Pokud JDK přímé uvolnění neumožňuje, obstará ho garbage collector.</p>
    </dd>
    <dt>transactionMemoryRegionCount</dt>
    <dd>
        <p>**Výchozí:** `256`</p>
        <p>Počet částí bufferu `transactionMemoryBufferLimitSizeBytes`.
            Čím více částí, tím jsou menší a tím vyšší je pravděpodobnost, že buffer bude plný a bude
            nutné jej zapsat na disk.</p>
    </dd>
    <dt>walFileSizeBytes</dt>
    <dd>
        <p>**Výchozí:** `16MB`</p>
        <p>Velikost souboru Write-Ahead Logu (WAL) v bajtech před jeho rotací.</p>
    </dd>
    <dt>walFileCountKept</dt>
    <dd>
        <p>**Výchozí:** `8`</p>
        <p>Počet uchovávaných souborů WAL. Zvyšte tuto hodnotu v kombinaci s `walFileSizeBytes`, pokud chcete
            uchovávat delší historii změn.</p>
    </dd>
    <dt>waitForTransactionAcceptanceInMillis</dt>
    <dd>
        <p>**Výchozí:** `20s`</p>
        <p>Maximální doba v milisekundách, po kterou systém čeká na přijetí zápisové transakce, tedy na její zápis
            do sdíleného WAL. Zahrnuje řešení konfliktů i připsání transakce do sdíleného souboru WAL.
            Při vypršení limitu systém celou transakci vrátí zpět.</p>
    </dd>
    <dt>flushFrequencyInMillis</dt>
    <dd>
        <p>**Výchozí:** `10s`</p>
        <p>Interval zápisu transakčních dat na disk při sekvenčním zpracování. Pokud databáze zpracuje malou
            transakci rychle, může ještě před zápisem změn na disk zpracovat další. Klient, který zvolí
            `WAIT_FOR_CHANGES_VISIBLE`, může na odpověď čekat celých `flushFrequencyInMillis` milisekund.</p>
    </dd>
    <dt>checkpointIntervalInMillis</dt>
    <dd>
        <p>**Výchozí:** `1s`</p>
        <p>Určuje, jak často evitaDB zajistí trvalý zápis datových souborů (fsync) a zapíše inicializační záznam,
            který na ně odkazuje. Při zpracování transakcí se data zapisují vždy, ale mezi checkpointy končí v page
            cache operačního systému. Interval určuje četnost synchronizace se zařízením. Hodnota `0` znamená
            checkpoint na konci každého kola zpracování transakcí.</p>
        <p>Nastavení `flushFrequencyInMillis` omezuje dobu, za kterou se změny stanou **viditelnými**. Interval
            checkpointů omezuje dobu, za kterou se změny **trvale zapíšou do datových souborů**. Trvalost
            potvrzeného commitu zajišťuje WAL. Při restartu z něj evitaDB přehraje vše od posledního checkpointu.
            Interval určuje, kolik historie spoléhá na WAL a jak dlouho může trvat její přehrání po restartu.
            Delší interval umožní vyšší propustnost zápisu.</p>
        <p>Největší přínos mají delší intervaly na málo zatížených systémech. Checkpoint vždy vyžaduje stejný
            počet synchronizací se zařízením, takže při malém počtu souběžných transakcí připadá na každou větší díl
            nákladů. Se dvěma souběžnými zapisovači tvořily zhruba 57 % doby zpracování jednoho kola. Se
            čtyřiašedesáti byl jejich podíl zanedbatelný, protože čas určovaly jiné operace.</p>
        <p>Pokud má `storage.syncWrites` hodnotu `false`, tento interval nemá účinek. Databáze v takovém režimu
            synchronizaci se zařízením nevyžaduje.</p>
    </dd>
    <dt>conflictRingBufferSize</dt>
    <dd>
        <p>**Výchozí:** `65536`</p>
        <p>Kapacita kruhového bufferu katalogu v paměti, vyjádřená počtem verzovaných klíčů konfliktů.
            Musí být alespoň 2, protože při vyřazení záznamu potřebuje buffer samostatný slot pro nový nejstarší
            záznam. Po zaplnění bufferu nové klíče vytlačují nejstarší. Pokud buffer už nepokrývá snapshot relace,
            která potvrzuje transakci, databázový stroj obnoví chybějící klíče konfliktů z write-ahead logu.
            Viz [řešení konfliktů](../deep-dive/transactions.md#1-řešení-konfliktů).</p>
    </dd>
    <dt>conflictPolicy</dt>
    <dd>
        <p>**Výchozí:** `{ policy: ENTITY }`</p>
        <p>Výchozí politika databázového stroje pro řešení konfliktů se souběžnými relacemi při commitu transakce.
            Určuje, v jakém rozsahu databáze zjišťuje konflikty zápisu a řadí kolidující zápisy za sebe. Užší rozsah
            dovolí zpracovat více mutací souběžně bez blokování. Širší rozsah omezuje souběžnost a předchází tak
            části konfliktů. Výchozí politiku lze přepsat na úrovni katalogu, typu entity nebo položky schématu
            (atributu, asociovaných dat či reference). Celý model popisuje kapitola o
            [řešení konfliktů](../deep-dive/transactions.md#1-řešení-konfliktů). Přehled možností najdete v části
            [Politiky konfliktů](#politiky-konfliktů).</p>
        <p>Objekt obsahuje povinnou základní politiku `policy` (`NONE` / `CATALOG` / `COLLECTION` / `ENTITY`)
            a volitelný seznam `granularity`, který upřesňuje rozsah politiky `ENTITY`. Pokud zadáváte jen základní
            politiku, stačí uvést samotnou hodnotu:</p>
        <ul>
            <li>`{ policy: ENTITY }` (nebo jednoduše `ENTITY`) – výchozí, konflikty detekovány na úrovni entity</li>
            <li>`{ policy: ENTITY, granularity: [ENTITY_ATTRIBUTE, REFERENCE_ATTRIBUTE] }` – konflikty na úrovni entity,
                 upřesněné tak, že zápisy do různých atributů téže entity nekolidují</li>
            <li>`{ policy: NONE }` (nebo jednoduše `NONE`) – bez detekce konfliktů (vyhrává poslední zápis)</li>
        </ul>
    </dd>
</dl>

## Politiky konfliktů

Politiky konfliktů určují, v jakém rozsahu evitaDB zjišťuje konflikty zápisu a řadí kolidující zápisy za sebe.
Pokud se více transakcí pokouší současně upravit stejná data, politika určí, zda se operace střetnou, nebo mohou
proběhnout nezávisle.

evitaDB odvozuje klíč konfliktu pro každou příchozí zápisovou mutaci. Jeho rozsah určuje politika konfliktů.
Užší rozsah umožňuje zpracovat více mutací souběžně bez blokování. Širší rozsah omezuje souběžnost a předchází
tak části konfliktů.

### Dostupné politiky konfliktů

<dl>
    <dt>CATALOG</dt>
    <dd>
        <p>Klíč konfliktu platí pro celý katalog. Každý zápis může kolidovat s kterýmkoli jiným zápisem do stejného
            katalogu. Zápisy do téhož katalogu proto nemohou probíhat souběžně.</p>
        <p>**Použití:** Maximální bezpečnost, pokud potřebujete zajistit striktní pořadí všech úprav katalogu,
            za cenu nejnižší souběžnosti.</p>
    </dd>
    <dt>COLLECTION</dt>
    <dd>
        <p>Klíč konfliktu platí pro jednotlivou kolekci v katalogu. Mutace v různých kolekcích mohou probíhat
            souběžně. Souběžné mutace ve stejné kolekci kolidují.</p>
        <p>**Použití:** Pokud potřebujete zajistit konzistenci v každé kolekci nezávisle, ale umožnit
            souběžné úpravy různých kolekcí.</p>
    </dd>
    <dt>ENTITY</dt>
    <dd>
        <p>**Výchozí politika.** Klíč konfliktu platí pro jednotlivou entitu v kolekci. Mutace různých entit mohou
            probíhat souběžně. Souběžné mutace téže entity kolidují.</p>
        <p>**Použití:** Doporučujeme ji pro většinu aplikací. Umožňuje souběžné zpracování a zároveň zajistí,
            aby změny téže entity proběhly postupně.</p>
    </dd>
    <dt>ENTITY_ATTRIBUTE</dt>
    <dd>
        <p>Klíč konfliktu platí pro konkrétní atribut entity. Souběžné změny stejného atributu téže entity
            kolidují. Změny různých atributů, jiných částí téže entity nebo jiných entit mohou probíhat souběžně.</p>
        <p>**Poznámka:** Tato politika se nevztahuje na atributy referencí, viz <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/mutation/conflict/ConflictPolicy.java</SourceClass> pro tuto oblast.</p>
        <p>**Použití:** Maximální souběžnost, pokud lze různé části téže entity bezpečně upravovat
            nezávisle (např. současná aktualizace popisu a skladového množství produktu).</p>
    </dd>
    <dt>REFERENCE</dt>
    <dd>
        <p>Klíč konfliktu platí pro konkrétní referenci entity. Souběžné změny stejné reference téže entity
            kolidují. Změny různých referencí, jiných částí téže entity nebo jiných entit mohou probíhat souběžně.</p>
        <p>**Použití:** Pokud potřebujete jemně řídit vztahy entit a chcete umožnit souběžné
            úpravy různých referencí téže entity.</p>
    </dd>
    <dt>REFERENCE_ATTRIBUTE</dt>
    <dd>
        <p>Klíč konfliktu platí pro konkrétní atribut reference entity. Souběžné změny téhož atributu stejné
            reference téže entity kolidují. Změny různých atributů, referencí, jiných částí téže entity nebo jiných
            entit mohou probíhat souběžně.</p>
        <p>**Použití:** Nejužší rozsah pro atributy referencí umožňuje nejvyšší souběžnost při úpravách jejich
            různých atributů.</p>
    </dd>
    <dt>ASSOCIATED_DATA</dt>
    <dd>
        <p>Klíč konfliktu platí pro položku asociovaných dat entity. Souběžné změny stejné položky téže entity
            kolidují. Změny jiných položek, jiných částí téže entity nebo jiných entit mohou probíhat souběžně.</p>
        <p>**Použití:** Pokud potřebujete umožnit souběžné úpravy různých položek asociovaných dat
            téže entity.</p>
    </dd>
    <dt>PRICE</dt>
    <dd>
        <p>Klíč konfliktu platí pro konkrétní cenu entity. Souběžné změny stejné ceny téže entity kolidují.
            Změny různých cen, jiných částí téže entity nebo jiných entit mohou probíhat souběžně.</p>
        <p>**Použití:** Pokud potřebujete umožnit souběžné úpravy různých cen téže entity
            (např. nezávislá aktualizace různých ceníků).</p>
    </dd>
    <dt>HIERARCHY</dt>
    <dd>
        <p>Klíč konfliktu platí pro pozici entity v hierarchii. Souběžné změny stejné hierarchické pozice téže
            entity kolidují. Změny různých pozic, jiných částí téže entity nebo jiných entit mohou probíhat souběžně.</p>
        <p>**Použití:** Pokud potřebujete zajistit konzistenci hierarchických vztahů a zároveň umožnit
            souběžné úpravy různých částí hierarchie.</p>
    </dd>
</dl>

### Výběr správné politiky konfliktů

Při výběru politik konfliktů pro vaši aplikaci zvažte:

1. **Požadavky na souběžnost.** Politiky s užším rozsahem (například `ENTITY_ATTRIBUTE` a `REFERENCE_ATTRIBUTE`) umožňují více
   souběžných operací, ale vyžadují pečlivé zvážení závislostí v datech.

2. **Požadavky na konzistenci dat.** Politiky s širším rozsahem (například `ENTITY` a `COLLECTION`) poskytují silnější
   záruky konzistence, ale mohou omezit souběžnost.

3. **Způsob práce aplikace s daty.** Pokud aplikace často souběžně upravuje různé části téže entity,
   zvažte kombinaci více politik s užším rozsahem.

4. **Kompromis mezi výkonem a bezpečností.** Začněte s výchozí politikou `ENTITY` a rozsah zužte, jen pokud
   zjistíte, že politika omezuje souběžnost v konkrétním místě.

### Režim „poslední zápis vítězí“

Nastavte `conflictPolicy` na `{ policy: NONE }` nebo použijte zkratku `conflictPolicy: NONE` pro vypnutí detekce
konfliktů zápisu tam, kde se tato politika uplatňuje. Souběžné zápisy do stejných dat mohou být oba potvrzeny a pozdější zápis může
přepsat ten dřívější.

## Konfigurace cache

Cache výsledků vzorců je **ve výchozím nastavení vypnutá**. Po zapnutí uchovává výsledky výpočtů, které splňují podmínky pro uložení a mohou je využít další dotazy. Paměťový rozpočet je cílová hodnota založená na odhadu velikosti položek. Souběžné vkládání ho může dočasně překročit. Paměť právě zpracovávaných dotazů se do rozpočtu nepočítá. Podmínky pro uložení, způsob vkládání a ověřování popisuje kapitola [Cache výsledků vzorců](../deep-dive/cache.md).

Prahy, rozpočty, doby platnosti a míry ověřování cache musí být nezáporné. Vestavěné instance i server konfigurovaný v YAML používají stejné výchozí hodnoty.

<dl>
    <dt>reflection</dt>
    <dd>
        <p>**Výchozí:** `CACHE`</p>
        <p>Řídí ukládání metadat reflexe Javy do cache. Pro běžný provoz doporučujeme `CACHE`. Hodnota `NO_CACHE` vypne cache reflexe nezávisle na cache výsledků vzorců.</p>
    </dd>
    <dt>enabled</dt>
    <dd>
        <p>**Výchozí:** `false`</p>
        <p>Zapíná nebo vypíná sdílení výsledků vzorců mezi dotazy. Hodnotou `false` cache vypnete. Cache je aktivní jen tehdy, když má `enabled` hodnotu `true` a `cacheSizeInBytes` není `0`.</p>
    </dd>
    <dt>minimalComplexityThreshold</dt>
    <dd>
        <p>**Výchozí:** `10K` (`10000`)</p>
        <p>Nejnižší odhadované náklady výpočtu, při kterých se výsledek může uložit do cache. Vyjadřují se v nákladových jednotkách plánovače, nikoli v čase nebo bajtech. Hodnota `0` tuto hranici odstraní. Ostatní podmínky a velikostní limity dál platí. S vyšším prahem se ukládají jen výsledky náročnějších výpočtů.</p>
    </dd>
    <dt>cacheSizeInBytes</dt>
    <dd>
        <p>**Výchozí:** `null` (25 % volného heapu změřeného při inicializaci `CacheOptions`)</p>
        <p>Cílový rozpočet v bajtech na obsah, klíče a režii položek cache podle odhadu jejich velikosti. Výchozí rozpočet se počítá jednou před načtením katalogu z rozdílu mezi maximální velikostí heapu a jeho aktuálním využitím. Použije se, pokud hodnotu vynecháte nebo zadáte `null`. Přípony velikostí v YAML jako `MB` vycházejí z mocnin 1024, číselné přípony jako `M` z mocnin 1000. Hodnota `0` vypne cache výsledků vzorců bez ohledu na `enabled`. Záporné hodnoty nejsou povolené.</p>
    </dd>
    <dt>dropEntriesAfterSecondsOfInactivity</dt>
    <dd>
        <p>**Výchozí:** `600`</p>
        <p>Doba v sekundách, po kterou může položka zůstat bez použití, a současně interval údržby. Položky po uplynutí této doby se uvolňují podle možností při údržbě. Hodnota `0` vypne vyřazování podle stáří i jeho časovač.</p>
    </dd>
    <dt>verifyOneHitIn</dt>
    <dd>
        <p>**Výchozí:** `1000`</p>
        <p>Určuje, jak často evitaDB ověřuje výsledek z cache novým výpočtem. Při hodnotě `1000` má každý zásah šanci jedna ku tisíci, že ho evitaDB ověří. Hodnota `1` znamená kontrolu každého zásahu a `0` ověřování vypne. Pokud se neshoda potvrdí, dotaz, který ji odhalil, selže a cache výsledků vzorců se vypne po zbytek běhu dané instance databázového stroje.</p>
    </dd>
</dl>

## Konfigurace API

Jednotlivá API můžete zapnout, vypnout nebo nakonfigurovat samostatně.

<dl>
    <dt>workerGroupThreads</dt>
    <dd>
        <p>**Výchozí:** `počet CPU`</p>
        <p>Určuje počet vláken I/O, která Armeria používá k příjmu a odesílání dat HTTP.</p>
    </dd>
    <dt>idleTimeoutInMillis</dt>
    <dd>
        <p>**Výchozí:** `60K`</p>
        <p>Doba bez přenosu dat, po které server spojení ukončí. Příliš krátká doba může přerušit požadavky s dlouhým zpracováním. Výchozí hodnota je delší než běžný interval keep-alive pingů klienta pro Javu (30 s, viz [Možnosti spojení](../use/connectors/java.md#možnosti-spojení)), takže spojení s pravidelnými pingy tento limit nepřekročí.</p>
    </dd>
    <dt>requestTimeoutInMillis</dt>
    <dd>
        <p>**Výchozí:** `2K`</p>
        <p>Časový limit pro **celý požadavek** od jeho zahájení do úplného odeslání odpovědi. Hodí se pro jednorázové volání s jedním požadavkem a jednou odpovědí. Pro dlouhotrvající streamované odpovědi má gRPC API samostatný limit [streamingRequestTimeoutInMillis](#konfigurace-grpc-api).</p>
    </dd> 
    <dt>maxEntitySizeInBytes</dt>
    <dd>
        <p>**Výchozí:** `2MB`</p>
        <p>Výchozí maximální velikost těla požadavku. Při překročení limitu server vyvolá výjimku IOException. U požadavku s pevnou délkou ji vyvolá při prvním čtení, u požadavku přenášeného po částech při překročení limitu.</p>
    </dd>
    <dt>accessLog</dt>
    <dd>
        <p>**Výchozí:** `false`</p>
        <p>Zapíná nebo vypíná přístupový log pro všechna API.</p>
    </dd> 
</dl>

### Konfigurace hlaviček

Výchozí názvy hlaviček můžete přepsat podle potřeby. Například hlavičku `X-Forwarded-For` mohou používat proxy servery mezi klientem a serverem.

Společná nastavení najdete v sekci `headers` pod `api`:

<dl>
    <dd>
        <p>V této sekci určujete názvy HTTP hlaviček, které evitaDB rozpoznává.</p>
        <dl>
            <dt>forwardedUri</dt>
            <dd>
                <p>**Výchozí:** `["X-Forwarded-Uri"]`</p>
                <p>Pole názvů hlaviček s předaným URI. Pokud evitaDB běží za proxy, z těchto hlaviček zjistí původní URI požadované klientem.</p>
            </dd>
            <dt>forwardedFor</dt>
            <dd>
                <p>**Výchozí:** `["Forwarded", "X-Forwarded-For", "X-Real-IP"]`</p>
                <p>Pole názvů hlaviček s předanou IP adresou klienta. Pokud evitaDB běží za proxy, z těchto hlaviček zjistí původní IP adresu klienta.</p>
            </dd>
            <dt>label</dt>
            <dd>
                <p>**Výchozí:** `["X-EvitaDB-Label"]`</p>
                <p>Pole názvů HTTP hlaviček, kterými může klient nastavit štítky pro záznam provozu.</p>
            </dd>
            <dt>clientId</dt>
            <dd>
                <p>**Výchozí:** `["X-EvitaDB-ClientID"]`</p>
                <p>Pole názvů hlaviček, podle kterých evitaDB může identifikovat klientskou aplikaci, jež požadavek odeslala.</p>
            </dd>
            <dt>traceParent</dt>
            <dd>
                <p>**Výchozí:** `["traceparent"]`</p>
                <p>Pole názvů hlaviček s kontextem nadřazené stopy. Distribuované trasování podle nich propojuje požadavky mezi službami.</p>
            </dd>
        </dl>
    </dd>
</dl>

### Konfigurace TLS

Většina API má TLS ve výchozím nastavení zapnuté. V konfiguraci jednotlivých API ho můžete vypnout. Pokud jednotlivým API nastavíte odlišné režimy TLS, každé z nich musí mít vlastní port.

Společná nastavení najdete v sekci `certificate` pod `api`:

<dl>
  <dt>generateAndUseSelfSigned</dt>
  <dd>
    <p>**Výchozí:** `true`</p>
    <p>Při hodnotě `true` server během startu automaticky vytvoří pro <Term location="/documentation/user/en/operate/tls.md" name="certificate authority">certifikační autoritu</Term>
    samopodepsaný <Term location="/documentation/user/en/operate/tls.md" name="certificate">certifikát</Term> a k němu <Term location="/documentation/user/en/operate/tls.md" name="private key">soukromý klíč</Term>. Použije je při komunikaci s klienty.</p>
  </dd>
  <dt>folderPath</dt>
  <dd>
    <p>**Výchozí:** podsložka `evita-server-certificates` v pracovním adresáři</p>
    <p>Cesta k adresáři s vygenerovaným certifikátem autority a jeho soukromým klíčem. Použije se jen tehdy, když má `generateAndUseSelfSigned` hodnotu `true`.</p>
  </dd>
  <dt>custom</dt>
  <dd>
    <p>Tato sekce umožňuje nastavit externě dodaný <Term location="/documentation/user/en/operate/tls.md" name="certificate">certifikát</Term>. Používá se pouze pokud je `generateAndUseSelfSigned` nastaveno na `false`.</p>
    <p>Sekce vyžaduje tato vnořená nastavení:</p>
      - **`certificate`**: cesta k veřejné části souboru certifikátu (*.crt)
      - **`privateKey`**: cesta k soukromému klíči certifikátu (*.key)
      - **`privateKeyPassword`**: heslo k soukromému klíči

    <Note type="info">

    <NoteTitle toggles="false">
        
    ##### Tip

    </NoteTitle>

      Doporučuje se zadávat heslo k soukromému klíči pomocí argumentu příkazové řádky (proměnné prostředí) 
      `api.certificate.custom.privateKeyPassword` a uložit jej v trezoru tajemství CI serveru.
    </Note>

    <Note type="question">

    <NoteTitle toggles="true">
    
    ##### Existuje alternativa k této ruční konfiguraci?

    </NoteTitle>

    Ano. Certifikát můžete do úložiště důvěryhodných certifikátů Javy importovat standardním postupem. V tomto
    případě importujete pro <Term location="/documentation/user/en/operate/tls.md" name="certificate authority">certifikační autoritu</Term>
    její <Term location="/documentation/user/en/operate/tls.md" name="certificate">certifikát</Term>. Podrobný postup najdete v [tomto článku](https://medium.com/expedia-group-tech/how-to-import-public-certificates-into-javas-truststore-from-a-browser-a35e49a806dc).

    </Note>
  </dd>
</dl>

Pokud v režimu vlastního certifikátu žádný certifikát nenastavíte, server při startu skončí s výjimkou. Z bezpečnostních důvodů v tomto případě nepřejde na nezabezpečené spojení.

### Výchozí konfigurace endpointu

Společné výchozí hodnoty pro všechny endpointy stačí zadat na jednom místě. Nastavení jednotlivých endpointů je mohou přepsat. Server nejprve sloučí uživatelskou konfiguraci s dodávanou konfigurací a pak hodnoty, které u endpointu chybí nebo mají hodnotu `null`, doplní z `api.endpointDefaults`. Prázdná hodnota YAML bez uvozovek (například `tlsMode:`) se také vyhodnotí jako `null`. Pokud nastavíte jen `api.endpoints.system.tlsMode: null`, endpoint převezme společnou hodnotu `FORCE_TLS`. Pro samotné HTTP použijte `FORCE_NO_TLS`.

Pokud má společné nastavení i nastavení endpointu pro `tlsMode` hodnotu `null`, použije se výchozí režim daného endpointu. Pro GraphQL, REST, gRPC a evitaLab je to `FORCE_TLS`, pro system a observability `FORCE_NO_TLS`. Stejné hodnoty platí i při vytváření konfigurace endpointu v kódu bez zadání režimu TLS.

<dl>
    <dt>enabled</dt>
    <dd>
        <p>**Výchozí:** `true`</p>
        <p>Povoluje / zakazuje konkrétní webové API.</p>
    </dd>
    <dt>host</dt>
    <dd>
        <p>**Výchozí:** `:5555`</p>
        <p>Určuje hostitele a port, na kterých má API naslouchat. Pokud hostitele neuvedete, server použije zástupnou adresu `0.0.0.0` pro IPv4 a `::` pro IPv6. Zadanou platnou IP adresu použije přímo. Doménové jméno přeloží na IP adresu přes DNS v Javě. Výslednou adresu můžete při startu serveru ověřit v logu nebo na konzoli.</p>
        <p>Můžete zadat více kombinací hostitelů a portů oddělených čárkami. Server bude naslouchat na všech.</p>
    </dd>
    <dt>exposeOn</dt>
    <dd>
        <p>**Výchozí:** `localhost`</p>
        <p>Když evitaDB běží v kontejneru Dockeru a porty zpřístupníte na hostitelském systému, jméno hostitele a port zjištěné v kontejneru obvykle neodpovídají údajům, pod kterými je server dostupný na hostitelském systému.</p>
        <p>Vlastností `exposeOn` můžete přepsat vnější jméno hostitele, schéma URL i port. Stačí zadat jméno hostitele. Pokud schéma nebo port vynecháte, použije se výchozí hodnota webového API.</p>
    </dd>
    <dt>tlsMode</dt>
    <dd>
        <p>**Výchozí:** `FORCE_TLS`</p>
        <p>Zda povolit [TLS](tls.md) pro konkrétní API. K dispozici jsou tři režimy:</p>
        <ol>
            <li>`FORCE_TLS`: Povolená je pouze šifrovaná (TLS) komunikace.</li>
            <li>`FORCE_NO_TLS`: Povolená je pouze nešifrovaná (non-TLS) komunikace.</li>
            <li>`RELAXED`: Obě varianty budou dostupné podle volby klienta.</li>
        </ol>
        <p>Názvy rozlišují velká a malá písmena. Musí přesně odpovídat `FORCE_TLS`, `FORCE_NO_TLS` nebo `RELAXED`. Pokud endpoint dostane jinou hodnotu přímo nebo ji zdědí z `api.endpointDefaults`, server při startu ohlásí chybu s neplatnou hodnotou a seznamem povolených názvů. To platí i pro prázdný řetězec v uvozovkách (`""`). Společnou hodnotu server nekontroluje, pokud ji žádný endpoint nepřebírá. Pro `null` platí uvedené pravidlo dědění.</p>
    </dd>
    <dt>keepAlive</dt>
    <dd>
        <p>**Výchozí:** `true`</p>
        <p>Pokud je nastaveno na false, server uzavírá spojení přes HTTP `connection: close` po každém požadavku.</p>
    </dd>
    <dt>mTls.enabled</dt>
    <dd>
        <p>**Výchozí:** `false`</p>
        <p>Povoluje / zakazuje [vzájemnou autentizaci](tls.md#vzájemné-tls) pro konkrétní API.</p>
    </dd>
    <dt>mTls.allowedClientCertificatePaths</dt>
    <dd>
        <p>**Výchozí:** `[]`</p>
        <p>Volitelný seznam cest k souborům veřejných <Term location="/documentation/user/en/operate/tls.md" name="certificate">klientských certifikátů</Term>, které klienti mohou použít pro přístup k tomuto API. Seznam platí jen pro toto API.</p>
    </dd>
</dl>

### Konfigurace GraphQL API

<dl>
    <dt>enabled</dt>
    <dd>
        <p>**Výchozí:** `true`</p>
        <p>Viz [výchozí konfigurace endpointu](#výchozí-konfigurace-endpointu)</p>
    </dd>
    <dt>host</dt>
    <dd>
        <p>**Výchozí:** `:5555`</p>
        <p>Viz [výchozí konfigurace endpointu](#výchozí-konfigurace-endpointu)</p>
    </dd>
    <dt>exposeOn</dt>
    <dd>
        <p>**Výchozí:** `localhost:5555`</p>
        <p>Viz [výchozí konfigurace endpointu](#výchozí-konfigurace-endpointu)</p>
    </dd>
    <dt>tlsMode</dt>
    <dd>
        <p>**Výchozí:** `FORCE_TLS`</p>
        <p>Přijímané hodnoty: `FORCE_TLS`, `FORCE_NO_TLS`, `RELAXED`; neznámé názvy způsobí selhání spuštění.</p>
        <p>Viz [výchozí konfigurace endpointu](#výchozí-konfigurace-endpointu)</p>
    </dd>
    <dt>parallelize</dt>
    <dd>
        <p>**Výchozí:** `true`</p>
        <p>Určuje, zda se dotazy a mutace GraphQL zpracovávají asynchronně v thread poolech evitaDB. Dotazy používají `requestThreadPool` a mutace `transactionThreadPool` (viz [konfigurace serveru](#konfigurace-serveru)). Pole nejvyšší úrovně v jednom dotazu tak lze načítat souběžně. Při hodnotě `false` se vše zpracuje ve vlákně požadavku. Odběrů GraphQL se toto nastavení netýká.</p>
    </dd>
    <dt>documentCacheSizeInBytes</dt>
    <dd>
        <p>**Výchozí:** `16MB`</p>
        <p>Přibližný paměťový rozpočet cache pro naparsované a ověřené dokumenty GraphQL. Pokud klient opakovaně posílá stejný text dotazu, třeba když e-shop používá statické dotazy s proměnnými, server jej lexikálně analyzuje, naparsuje a ověří jen jednou. Při dalších požadavcích dokument převezme z cache. Do cache ukládá jen dokumenty, které ověřením prošly. Neplatné dotazy zpracuje pokaždé znovu.</p>
        <p>Rozpočet platí **pro každou instanci GraphQL zvlášť**. Vlastní rozpočet tedy má API pro data i API pro schéma každého katalogu a také systémové API. Celková spotřeba paměti může být násobkem nastavené hodnoty. Velikost uloženého dokumentu server odhaduje jako 1 KB plus osminásobek délky textu. Při měření běžných dotazů z e-shopů zabral naparsovaný dokument přibližně 6,3–7,4násobek velikosti textu. U malých dokumentů převažuje pevná režie několika set bajtů. Cache katalogu server zahodí při každém novém sestavení schématu GraphQL, například po změně schématu katalogu.</p>
        <p>Nastavte na `0` pro vypnutí cache. Záporné hodnoty jsou odmítnuty.</p>
    </dd>
    <dt>maxQueryDepth</dt>
    <dd>
        <p>**Výchozí:** `100`</p>
        <p>Maximální hloubka výběru polí v dotazu GraphQL po rozbalení fragmentů. Hlubší dotaz server při validaci odmítne ještě před spuštěním. Limit ověřuje v dokumentu dotazu od klienta, takže nezávisí na velikosti schématu katalogu ani výsledku.</p>
        <p>Knihovna graphql-java navíc omezuje introspekční dotazy na hloubku 20 a 500 polí bez ohledu na nastavené limity.</p>
        <p>Hodnota musí být kladná.</p>
    </dd>
    <dt>maxQueryFieldsCount</dt>
    <dd>
        <p>**Výchozí:** `100000`</p>
        <p>Maximální počet polí v dotazu GraphQL po rozbalení všech použitých fragmentů. Dotaz s větším počtem polí server při validaci odmítne ještě před spuštěním. Stejně jako `maxQueryDepth` tento limit chrání server před zbytečně nákladnými dokumenty a vztahuje se na dokument dotazu bez ohledu na výsledek.</p>
        <p>Hodnota musí být kladná.</p>
    </dd>
    <dt>mTls.enabled</dt>
    <dd>
        <p>**Výchozí:** `false`</p>
        <p>Viz [výchozí konfigurace endpointu](#výchozí-konfigurace-endpointu)</p>
    </dd>
    <dt>mTls.allowedClientCertificatePaths</dt>
    <dd>
        <p>**Výchozí:** `[]`</p>
        <p>Viz [výchozí konfigurace endpointu](#výchozí-konfigurace-endpointu)</p>
    </dd>
</dl>

### Konfigurace REST API

<dl>
    <dt>enabled</dt>
    <dd>
        <p>**Výchozí:** `true`</p>
        <p>Viz [výchozí konfigurace endpointu](#výchozí-konfigurace-endpointu)</p>
    </dd>
    <dt>host</dt>
    <dd>
        <p>**Výchozí:** `:5555`</p>
        <p>Viz [výchozí konfigurace endpointu](#výchozí-konfigurace-endpointu)</p>
    </dd>
    <dt>exposeOn</dt>
    <dd>
        <p>**Výchozí:** `localhost:5555`</p>
        <p>Viz [výchozí konfigurace endpointu](#výchozí-konfigurace-endpointu)</p>
    </dd>
    <dt>tlsMode</dt>
    <dd>
        <p>**Výchozí:** `FORCE_TLS`</p>
        <p>Přijímané hodnoty: `FORCE_TLS`, `FORCE_NO_TLS`, `RELAXED`; neznámé názvy způsobí selhání spuštění.</p>
        <p>Viz [výchozí konfigurace endpointu](#výchozí-konfigurace-endpointu)</p>
    </dd>
    <dt>mTls.enabled</dt>
    <dd>
        <p>**Výchozí:** `false`</p>
        <p>Viz [výchozí konfigurace endpointu](#výchozí-konfigurace-endpointu)</p>
    </dd>
    <dt>mTls.allowedClientCertificatePaths</dt>
    <dd>
        <p>**Výchozí:** `[]`</p>
        <p>Viz [výchozí konfigurace endpointu](#výchozí-konfigurace-endpointu)</p>
    </dd>
</dl>

### Konfigurace gRPC API

<dl>
    <dt>enabled</dt>
    <dd>
        <p>**Výchozí:** `true`</p>
        <p>Viz [výchozí konfigurace endpointu](#výchozí-konfigurace-endpointu)</p>
    </dd>
    <dt>host</dt>
    <dd>
        <p>**Výchozí:** `:5555`</p>
        <p>Viz [výchozí konfigurace endpointu](#výchozí-konfigurace-endpointu)</p>
    </dd>
    <dt>exposeOn</dt>
    <dd>
        <p>**Výchozí:** `localhost:5555`</p>
        <p>Viz [výchozí konfigurace endpointu](#výchozí-konfigurace-endpointu)</p>
    </dd>
    <dt>tlsMode</dt>
    <dd>
        <p>**Výchozí:** `FORCE_TLS`</p>
        <p>Přijímané hodnoty: `FORCE_TLS`, `FORCE_NO_TLS`, `RELAXED`; neznámé názvy způsobí selhání spuštění.</p>
        <p>Viz [výchozí konfigurace endpointu](#výchozí-konfigurace-endpointu)</p>
    </dd>
    <dt>exposeDocsService</dt>
    <dd>
        <p>**Výchozí:** `false`</p>
        <p>Zapíná nebo vypíná službu, která poskytuje dokumentaci k API gRPC. Ve webovém rozhraní si můžete volání jednotlivých služeb vyzkoušet a prohlédnout si výstup.</p>
    </dd>
    <dt>streamingRequestTimeoutInMillis</dt>
    <dd>
        <p>**Výchozí:** `300K`</p>
        <p>Doba bez pokroku, po které server ukončí **streamované** RPC. Sdílený limit [requestTimeoutInMillis](#konfigurace-api) platí pro celý požadavek. U streamu se časový limit začne počítat znovu při každém předání zprávy transportní vrstvě. I pomalý přenos tedy může běžet libovolně dlouho, pokud zprávy průběžně odcházejí.</p>
        <p>Doba stahování závisí na velikosti souboru a rychlosti spojení, které server předem nezná. Zvolte proto limit s rezervou podle doby, kterou potřebuje **jedna zpráva** k nejpomalejšímu klientovi. Když hodnotu snížíte k `requestTimeoutInMillis`, velká stahování budou znovu vyžadovat určitou minimální rychlost spojení. RPC posílá soubory v blocích o velikosti 1 MB, takže limit 2 s vyžaduje trvale přibližně 4 Mbit/s.</p>
        <p>Stejná hodnota určuje, jak dlouho vlákno serveru čeká na klienta, který přestal číst. Po vypršení limitu server ukončí stream s `DEADLINE_EXCEEDED`. Při nulové nebo záporné hodnotě použije výchozí nastavení.</p>
    </dd>
    <dt>mTls.enabled</dt>
    <dd>
        <p>**Výchozí:** `false`</p>
        <p>Viz [výchozí konfigurace endpointu](#výchozí-konfigurace-endpointu)</p>
    </dd>
    <dt>mTls.allowedClientCertificatePaths</dt>
    <dd>
        <p>**Výchozí:** `[]`</p>
        <p>Viz [výchozí konfigurace endpointu](#výchozí-konfigurace-endpointu)</p>
    </dd>
</dl>

### Konfigurace System API

Endpoint `api.endpoints.system` je ve výchozím nastavení dostupný přes nezabezpečené HTTP (`tlsMode` má hodnotu `FORCE_NO_TLS`) a sdílí port s ostatními API. Pokud alespoň jeden endpoint vyžaduje TLS, může si kdokoli na adrese `/system/server.crt` stáhnout veřejnou část certifikátu serveru. Server při startu vypíše tuto URL pro generovaný i vlastní certifikát. Pokud má `api.certificate.generateAndUseSelfSigned` hodnotu `false`, endpoint poskytne certifikát z `api.certificate.custom.certificate`. Certifikátu staženému přes HTTP důvěřujte až po ověření proti [otisku vypsanému při startu serveru](tls.md#mtls-s-výchozími-certifikáty-pro-vývoj).

Endpoint umožňuje také stáhnout výchozí pár soukromého a veřejného klientského klíče, pokud mají `api.certificate.generateAndUseSelfSigned` i některé nastavení z `api.*.mTLS` hodnotu `true`. Podrobnosti popisuje kapitola o [výchozím nezabezpečeném chování mTLS](tls.md#mtls-s-výchozími-certifikáty-pro-vývoj). V režimu vlastního certifikátu server klientské certifikáty ani soukromé klíče neposkytuje.

<dl>
    <dt>enabled</dt>
    <dd>
        <p>**Výchozí:** `true`</p>
        <p>Viz [výchozí konfigurace endpointu](#výchozí-konfigurace-endpointu)</p>
    </dd>
    <dt>host</dt>
    <dd>
        <p>**Výchozí:** `:5555`</p>
        <p>Viz [výchozí konfigurace endpointu](#výchozí-konfigurace-endpointu)</p>
    </dd>
    <dt>exposeOn</dt>
    <dd>
        <p>**Výchozí:** `localhost:5555`</p>
        <p>Viz [výchozí konfigurace endpointu](#výchozí-konfigurace-endpointu)</p>
    </dd>
    <dt>tlsMode</dt>
    <dd>
        <p>**Výchozí:** `FORCE_NO_TLS`</p>
        <p>Přijímané hodnoty: `FORCE_TLS`, `FORCE_NO_TLS`, `RELAXED`; neznámé názvy způsobí selhání spuštění.</p>
        <p>Viz [výchozí konfigurace endpointu](#výchozí-konfigurace-endpointu)</p>
    </dd>
    <dt>mTls.enabled</dt>
    <dd>
        <p>**Výchozí:** `false`</p>
        <p>Viz [výchozí konfigurace endpointu](#výchozí-konfigurace-endpointu)</p>
    </dd>
    <dt>mTls.allowedClientCertificatePaths</dt>
    <dd>
        <p>**Výchozí:** `[]`</p>
        <p>Viz [výchozí konfigurace endpointu](#výchozí-konfigurace-endpointu)</p>
    </dd>
</dl>

### Konfigurace evitaLab

Endpoint zpřístupňuje [webovému klientu evitaLab](https://github.com/lukashornych/evitaLab) všechna povolená API evitaDB.
Může poskytovat i samotného vestavěného webového klienta. Ve výchozím nastavení je klient dostupný a připojení k serveru evitaDB má přednastavené podle konfigurace ostatních API.

<dl>
    <dt>enabled</dt>
    <dd>
        <p>**Výchozí:** `true`</p>
        <p>Viz [výchozí konfigurace endpointu](#výchozí-konfigurace-endpointu)</p>
    </dd>
    <dt>host</dt>
    <dd>
        <p>**Výchozí:** `:5555`</p>
        <p>Viz [výchozí konfigurace endpointu](#výchozí-konfigurace-endpointu)</p>
    </dd>
    <dt>exposeOn</dt>
    <dd>
        <p>**Výchozí:** `localhost:5555`</p>
        <p>Viz [výchozí konfigurace endpointu](#výchozí-konfigurace-endpointu)</p>
    </dd>
    <dt>tlsMode</dt>
    <dd>
        <p>**Výchozí:** `FORCE_TLS`</p>
        <p>Přijímané hodnoty: `FORCE_TLS`, `FORCE_NO_TLS`, `RELAXED`; neznámé názvy způsobí selhání spuštění.</p>
        <p>Viz [výchozí konfigurace endpointu](#výchozí-konfigurace-endpointu)</p>
    </dd>
    <dt>gui</dt>
    <dd>
        <p>[Viz konfiguraci](#konfigurace-gui)</p>
    </dd>
    <dt>mTls.enabled</dt>
    <dd>
        <p>**Výchozí:** `false`</p>
        <p>Viz [výchozí konfigurace endpointu](#výchozí-konfigurace-endpointu)</p>
    </dd>
    <dt>mTls.allowedClientCertificatePaths</dt>
    <dd>
        <p>**Výchozí:** `[]`</p>
        <p>Viz [výchozí konfigurace endpointu](#výchozí-konfigurace-endpointu)</p>
    </dd>
</dl>

#### Konfigurace GUI

Tato nastavení určují, jak server zpřístupňuje webového klienta evitaLab přes HTTP.

<dl>
    <dt>enabled</dt>
    <dd>
        <p>**Výchozí**: `true`</p>
        <p>Zda má evitaDB poskytovat vestavěného webového klienta evitaLab spolu s evitaLab API.</p>
    </dd>
    <dt>readOnly</dt>
    <dd>
        <p>**Výchozí**: `false`</p>
        <p>Určuje, zda webový klient evitaLab poběží v režimu pouze pro čtení. V tomto režimu nemůžete měnit provozní data ani nastavení klienta. Zápis do připojené databáze se řídí nastavením na [úrovni instance evitaDB](#konfigurace-serveru).</p>
    </dd>
</dl>

### Konfigurace observability

Tato nastavení řídí rozhraní pro sledování provozu, která evitaDB poskytuje externím systémům. Patří sem endpoint pro sběr metrik v Prometheu, export tras OpenTelemetry a záznam událostí v Java Flight Recorderu.

<dl>
    <dt>enabled</dt>
    <dd>
        <p>**Výchozí:** `true`</p>
        <p>Viz [výchozí konfigurace endpointu](#výchozí-konfigurace-endpointu)</p>
    </dd>
    <dt>host</dt>
    <dd>
        <p>**Výchozí:** `:5555`</p>
        <p>Viz [výchozí konfigurace endpointu](#výchozí-konfigurace-endpointu)</p>
    </dd>
    <dt>exposeOn</dt>
    <dd>
        <p>**Výchozí:** `localhost:5555`</p>
        <p>Viz [výchozí konfigurace endpointu](#výchozí-konfigurace-endpointu)</p>
    </dd>
    <dt>tlsMode</dt>
    <dd>
        <p>**Výchozí:** `FORCE_NO_TLS`</p>
        <p>Přijímané hodnoty: `FORCE_TLS`, `FORCE_NO_TLS`, `RELAXED`; neznámé názvy způsobí selhání spuštění.</p>
        <p>Viz [výchozí konfigurace endpointu](#výchozí-konfigurace-endpointu)</p>
    </dd>
    <dt>tracing.serviceName</dt>
    <dd>
        <p>**Výchozí:** `evitaDB`</p>
        <p>Určuje název služby, pod kterým evitaDB publikuje stopy.</p>
    </dd>
    <dt>tracing.endpoint</dt>
    <dd>
        <p>**Výchozí:** `null`</p>
        <p>Určuje URL [collectoru OpenTelemetry](https://opentelemetry.io/docs/collector/), který sbírá stopy. Pokud collector běží na stejném hostiteli jako evitaDB, může stopy filtrovat ještě před odesláním po síti.</p>
    </dd>
    <dt>tracing.protocol</dt>
    <dd>
        <p>**Výchozí:** `grpc`</p>
        <p>Určuje protokol, kterým aplikace posílá stopy collectoru OpenTelemetry. Možné hodnoty jsou `grpc` a `http`. Doporučujeme gRPC, protože má výrazně vyšší výkon.</p>
    </dd>
    <dt>exportedQueryLabels</dt>
    <dd>
        <p>**Výchozí:** `null` (nic se neexportuje)</p>
        <p>Seznam názvů [štítků dotazů](../query/header/label.md), jejichž hodnoty se objeví jako dimenze metrik dotazů v Prometheu. Názvy vlastních štítků volí správce a evitaDB je při exportu upraví do formátu Promethea. Pokud seznam vynecháte nebo ponecháte prázdný, evitaDB neexportuje *žádný* štítek. Důvod popisují [poznámky ke kardinalitě štítků](../query/header/label.md#kardinalita-štítků-a-export-do-promethea). Interní štítky s vysokou kardinalitou (`trace-id`, `client-id`, `ip-address`, `uri`) jsou rezervované a server je při startu odmítne.</p>
    </dd>
    <dt>readinessCatalogActivationTimeoutInMillis</dt>
    <dd>
        <p>**Výchozí:** `300K` (pět minut)</p>
        <p>Doba v milisekundách, po kterou [kontrola připravenosti](observe.md#sonda-připravenosti) po načtení katalogu z disku čeká, až GraphQL a REST vytvoří jeho API. Pokud aktivace katalogu selže nebo překročí tento limit, server zapíše chybu do logu a dané API už kontrolu připravenosti neblokuje. Čas se počítá každému katalogu zvlášť od jeho načtení. Limity se tedy nesčítají a kontrola čeká nejvýše tuto dobu po načtení posledního katalogu. Na samotné načítání čeká bez časového limitu. Hodnota musí být kladná. Nastavení platí i při vypnutém endpointu observability.</p>
    </dd>
    <dt>errorOriginLogging</dt>
    <dd>
        <p>**Výchozí:** `INTERNAL`</p>
        <p>Určuje, u kterých skupin výjimek evitaDB při prvním výskytu zaznamená do logu místo vzniku. Metriky `io_evitadb_errors_total` a `io_evitadb_client_errors_total` se sbírají se stejnými názvy a štítky bez ohledu na zvolený režim.</p>
        <p>Metriky počítají vytvoření výjimky a uvádějí jen název její třídy. Když kód výjimku potlačí nebo ji vyvolá pro klienta, který se už odpojil, čítač se zvýší i bez chybové odpovědi, chybového spanu nebo záznamu v logu. Díky tomuto nastavení můžete dohledat místo, kde výjimka vznikla.</p>
        <p>Hodnota `NONE` vypíná zjišťování i logování původu. Režim `INTERNAL` sleduje jen vzácné interní chyby a režim `ALL` také mnohem častější chyby klienta vznikající při běžném odmítnutí požadavku. Při prvním výskytu daného místa server zapíše zprávu na úrovni `WARN` s úplným výpisem zásobníku. Další výskyty počítá a znovu je zaznamená, když počet dosáhne mocniny deseti. Chyby třídy Error v Javě se nesledují. JVM může vyvolat předem alokovanou instanci `OutOfMemoryError` bez volání konstruktoru a alokace zprávy během takové chyby může z jinak zvládnutelného selhání udělat fatální.</p>
    </dd>
    <dt>mTls.enabled</dt>
    <dd>
        <p>**Výchozí:** `false`</p>
        <p>Viz [výchozí konfigurace endpointu](#výchozí-konfigurace-endpointu)</p>
    </dd>
    <dt>mTls.allowedClientCertificatePaths</dt>
    <dd>
        <p>**Výchozí:** `[]`</p>
        <p>Viz [výchozí konfigurace endpointu](#výchozí-konfigurace-endpointu)</p>
    </dd>
</dl>