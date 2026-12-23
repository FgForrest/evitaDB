---
title: Konfigurace
perex: Tento článek je kompletním průvodcem konfigurací instance evitaDB.
date: '14.7.2024'
author: Ing. Jan Novotný
proofreading: done
translated: 'true'
commit: '5d3e6c74d0eddd9cd8fa1c2ed9f71f5dd2be8588'
---
Server evitaDB je konfigurován ve formátu YAML a jeho výchozí nastavení je nejlépe popsáno následujícím kódem:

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

Ano, existují – můžete použít standardizované metrické zkratky pro počty a velikosti (všechny zkratky jsou 
**case-sensitive**). Viz následující tabulka:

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
            <Td>1s</Td>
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
            <Td>d</Td>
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

##### Kde je výchozí konfigurace přiložená k Docker image?
</NoteTitle>

Výchozí konfigurační soubor se nachází ve souboru <SourceClass>evita_server/src/main/resources/evita-configuration.yaml</SourceClass>.
Jak můžete vidět, obsahuje proměnné, které umožňují propagaci argumentů z příkazové řádky / proměnných prostředí,
které jsou přítomny při spuštění serveru. Formát použitý v tomto souboru je:

```
${argument_name:defaultValue}
```
</Note>

## Přepisování výchozích hodnot

Existuje několik způsobů, jak přepsat výchozí hodnoty uvedené v souboru <SourceClass>evita_server/src/main/resources/evita-configuration.yaml</SourceClass> 
na classpath.

### Proměnné prostředí

Jakoukoliv konfigurační vlastnost lze přepsat nastavením proměnné prostředí se speciálně vytvořeným názvem. Název
proměnné lze vypočítat z proměnné použité ve výchozím konfiguračním souboru, který je vždy sestaven z 
cesty k vlastnosti v konfiguračním souboru. Výpočet spočívá v převedení názvu proměnné na velká písmena, 
nahrazení všech teček podtržítky a přidání prefixu `EVITADB_`. Například vlastnost `server.requestThreadPool.minThreadCount`
lze přepsat nastavením proměnné prostředí `EVITADB_SERVER_REQUESTTHREADPOOL_MINTHREADCOUNT`.

### Argumenty příkazové řádky

Jakoukoliv konfigurační vlastnost lze také přepsat nastavením argumentu příkazové řádky v následujícím formátu

```shell
java -jar "target/evita-server.jar" "storage.storageDirectory=../data"
```

Argumenty aplikace mají přednost před proměnnými prostředí.

<Note type="info">

<NoteTitle toggles="true">

##### Jak nastavím argumenty aplikace v Docker kontejneru?

</NoteTitle>

Při použití Docker kontejnerů můžete argumenty aplikace nastavit v proměnné prostředí `EVITA_ARGS` – například

```shell
docker run -i --rm --net=host -e EVITA_ARGS="storage.storageDirectory=../data" index.docker.io/evitadb/evitadb:latest
```

</Note>

### Vlastní konfigurační soubor

Nakonec lze konfigurační soubor přepsat zadáním vlastního konfiguračního souboru ve složce konfigurace
určené argumentem aplikace `configDir`. Vlastní konfigurační soubor musí být ve stejném YAML formátu jako 
výchozí konfigurace, ale může obsahovat pouze podmnožinu vlastností, které chcete přepsat. Je také možné 
definovat více přepisovacích souborů. Soubory jsou aplikovány v abecedním pořadí podle jejich názvů. Pokud si stavíte 
vlastní Docker image, můžete použít následující příkaz pro přepsání konfiguračního souboru:

```shell
COPY "your_file.yaml" "$EVITA_CONFIG_DIR"
```

Pokud máte složitější řetězec pipeline, můžete do této složky kopírovat více souborů v různých fázích 
pipeline – ale musíte zachovat správné abecední pořadí souborů, aby se přepsání aplikovala podle vašich představ.

## Název

Název serveru je unikátní název instance serveru evitaDB a měl by být unikátní pro každou instanci (prostředí) 
instalace evitaDB. Pokud není zadán žádný název a výchozí `evitaDB` zůstane nezměněn, automaticky se k němu připojí 
hash hodnota vypočítaná z názvu hostitele serveru, hlavní cesty ke složce úložiště serveru a 
časového razítka vytvoření složky úložiště. Toto je zajištěno proto, aby byl název serveru unikátní i v případě, 
že je server spuštěn vícekrát na stejném stroji. Název serveru se používá v klientech pro rozlišení jednoho serveru 
od druhého a pro správné zpracování unikátních serverových certifikátů.

## Konfigurace serveru

Tato sekce obsahuje obecná nastavení serveru evitaDB. Umožňuje konfigurovat thread pooly, fronty, timeouty:

<dl>
    <dt>requestThreadPool</dt>
    <dd>
        <p>Nastavuje limity hlavního thread poolu používaného pro obsluhu všech příchozích požadavků. Vlákna z tohoto poolu zpracovávají všechny 
        dotazy a aktualizace až do potvrzení/zrušení transakce. Více informací naleznete v [samostatné kapitole](#konfigurace-thread-poolu).</p>
    </dd>
    <dt>transactionThreadPool</dt>
    <dd>
        <p>Nastavuje limity thread poolu transakcí používaného pro zpracování transakcí při jejich potvrzení. Tj. řešení konfliktů,
        začlenění do hlavní větve a nahrazení používaných sdílených indexů. Více informací naleznete v [samostatné kapitole](#konfigurace-thread-poolu).</p>
    </dd>
    <dt>serviceThreadPool</dt>
    <dd>
        <p>Nastavuje limity thread poolu služeb používaného pro servisní úlohy jako údržba, vytváření záloh, obnova záloh
        a podobně. Více informací naleznete v [samostatné kapitole](#konfigurace-thread-poolu).</p>
    </dd>
    <dt>queryTimeoutInMilliseconds</dt>
    <dd>
        <p>**Výchozí:** `5s`</p>
        <p>Nastavuje timeout v milisekundách, po jehož uplynutí by měla vlákna provádějící pouze-čtecí požadavky na relaci vypršet a 
        ukončit svou činnost.</p>
    </dd>
    <dt>transactionTimeoutInMilliseconds</dt>
    <dd>
        <p>**Výchozí:** `5m`</p>
        <p>Nastavuje timeout v milisekundách, po jehož uplynutí by měla vlákna provádějící čtecí-zápisové požadavky na relaci vypršet a 
        ukončit svou činnost.</p>
    </dd>
    <dt>closeSessionsAfterSecondsOfInactivity</dt>
    <dd>
        <p>**Výchozí:** `60`</p>
        <p>Určuje maximální přípustnou dobu 
        <SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaSessionContract.java</SourceClass> neaktivity předtím, 
        než je relace serverovou stranou násilně ukončena.</p>
    </dd>
    <dt>dropCollationKeysAfterSecondsOfInactivity</dt>
    <dd>
        <p>**Výchozí:** `300` (5 minut); `0` uchovává klíče po dobu běhu procesu</p>
        <p>Určuje, jak dlouho může být uložený kolokační klíč neporovnán, než jej server uvolní. Řazení nebo
        indexování lokalizovaného atributu znamená konzultaci JVM collatoru pro pravidla dané lokalizace, což je zhruba o dva
        řády náročnější než porovnání dvou předpočítaných kolokačních klíčů, proto evitaDB tyto klíče pro každou lokalizaci cachuje.
        Zátěž, která porovnává téměř každou odlišnou hodnotu v korpusu – hromadný import nebo velká transakce nad řaditelným lokalizovaným atributem – 
        tuto cache naplní a výrazně zrychlí, za cenu paměti úměrné počtu odlišných hodnot. Běžné dotazování porovnává mnohem menší horkou podmnožinu 
        a nemá důvod platit za stopu importu; tento timeout omezuje, jak dlouho se nepoužívaný zbytek uchovává.</p>

        <Note type="info">

        <NoteTitle toggles="true">

        ##### Kdy má smysl nastavit?
        </NoteTitle>

        Uvolnění klíčů nestojí hromadný import nic – lokalizovaný import 972 000 článků naměřil stejnou dobu
        s povoleným i zakázaným uvolňováním, přičemž uvolnění vrací přibližně 146 MB na lokalizaci.

        Jediným místem, kde to dříve stálo čas, byla **první zápisová transakce po delší nečinnosti**, která musela znovu vypočítat
        uvolněné klíče: na katalogu se 640 000 odlišnými hodnotami tato transakce narostla z 7,4 s na
        12,9 s. Uchovávání bylo původně neomezené právě z tohoto důvodu. Tento náklad vznikal tím, že transakce znovu budovala
        celou strukturu odlišných hodnot svého sort indexu, což už se neděje – insert nyní ukotvuje pouze svůj vlastní
        bucket hodnot a dotýká se jen několika hodnot – proto se omezení uchovávání stalo lepším výchozím nastavením.

        Nasazení, která řadí podle velmi mála odlišných hodnot, nebo která chtějí držet klíče po celou dobu běhu procesu,
        mohou stále nastavit `0` a obnovit neomezené uchovávání.
        </Note>

        <p>Poznámka: *velikost* cache – strop, pod kterým tento timeout funguje – je počet slotů na lokalizaci
        konfigurovaný systémovou vlastností `evita.collationKeyCache.size`, nikoliv tímto souborem, protože musí být
        známa při načtení třídy cache, dlouho před načtením této konfigurace; `0` zde cache zcela vypne. Výchozí hodnota
        je odvozena od maximální velikosti heapu, takže obvykle není třeba ji měnit.</p>
    </dd>
    <dt>readOnly</dt>
    <dd>
        <p>**Výchozí:** `false`</p>
        <p>Přepíná server evitaDB do režimu pouze pro čtení, kdy nejsou povoleny žádné aktualizace a server poskytuje 
           pouze čtecí přístup k datům katalogů přítomných ve složce data při spuštění instance serveru.</p>
    </dd>
    <dt>quiet</dt>
    <dd>
        <p>**Výchozí:** `false`</p>
        <p>Zakáže logování pomocných informačních zpráv (např. informace o spuštění). Upozorňujeme, že to nezakáže hlavní logování
           zajišťované [Slf4j](https://www.slf4j.org/) logging facade.</p>
         <Note type="warning">
            Toto nastavení by nemělo být použito při běhu více instancí serveru v jedné JVM, protože aktuálně
            není thread-safe.            
        </Note>
    </dd>
    <dt>usageStatisticsTracking</dt>
    <dd>
        <p>**Výchozí:** `true`</p>
        <p>Řídí, zda engine počítá, jak často je každý index a každá příznaková schopnost schématu *dotazována* oproti tomu,
           jak často je *udržována*. Tyto údaje jsou základem volání správy `BrowseIndexes` a `ListSchemaCapabilityUsage`
           a ukazují, že příznak `filterable()` je placen při každém zápisu a nikdy není použit žádným dotazem.</p>
        <p>Vypnutím této funkce se vzdáváte této diagnostiky a získáváte zpět její náklady, které jsou většinou paměťové, nikoliv
           výkonnostní: na každý index se nealokuje držák aktivity (pět longů na každý, a velký katalog může mít
           stovky tisíc indexů), dotazovací cesta přestane řešit držák schopností na každý kandidátní plán a
           zápisová cesta přestane řešit jeden na každý dotčený prvek.</p>
        <p>Obě správcovská volání fungují i s vypnutým sledováním a stále vypisují každý index a každou deklarovanou schopnost –
           co se mění, je to, že každý řádek se hlásí jako **neměřený** místo toho, aby hlásil nuly. Tento rozdíl je důležitý:
           nula požadavků v živém pozorovacím okně znamená *"nikdo tuto schopnost nepoužívá, může být odstraněna"*, což je
           destruktivní závěr, pokud ve skutečnosti nikdo nepočítal.</p>
    </dd>
    <dt>engineMutationProgressRetentionInSeconds</dt>
    <dd>
        <p>**Výchozí:** `300` (5 minut); `0` zapomene výsledek ihned</p>
        <p>Každá operace na úrovni engine (vytvoření, přejmenování, nahrazení, duplikace, aktivace, deaktivace, smazání
           katalogu, jeho oživení nebo změna jeho mutability) je sledována pod ID průběhu. GraphQL a
           REST system API předávají toto ID klientovi asynchronního volání `...WithProgress` a klient
           se na průběh operace s tímto ID přihlásí. Toto nastavení určuje, jak dlouho, počítáno od dokončení,
           zůstává výsledek dokončené operace dostupný, aby klient, který se přihlásí až po dokončení operace, stále zjistil, jak skončila.
           Probíhající operace nejsou nikdy zapomenuty.</p>
        <p>Výsledky jsou uchovávány pouze v paměti: po restartu serveru nebo na jiném uzlu clusteru je ID
           neznámé a klient musí přečíst stav katalogu.</p>
    </dd>
    <dt>engineMutationProgressRetentionLimit</dt>
    <dd>
        <p>**Výchozí:** `100`; `0` neuchovává žádný výsledek</p>
        <p>Maximální počet uchovávaných výsledků dokončených operací najednou (viz
           `engineMutationProgressRetentionInSeconds`). Probíhající operace se do limitu nikdy nepočítají. Limit je
           sdílen všemi klienty a všemi API (včetně gRPC a Java API), takže nárazový provoz engine operací od
           jiných klientů může vyřadit výsledek dříve, než se na něj pomalý klient přihlásí.</p>
    </dd>
</dl>

### Konfigurace thread poolu

<dl>
    <dt>minThreadCount</dt>
    <dd>
        <p>**Výchozí:** `4`</p>
        <p>Definuje minimální počet vláken v hlavním thread poolu evitaDB, vlákna jsou používána pro zpracování dotazů, 
        transakčních aktualizací a servisních úloh (vakuování, revalidace cache). Hodnota by měla být alespoň rovna 
        počtu jader stroje.</p>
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
        <p>Definuje maximální počet úloh, které se mohou nahromadit ve frontě čekající na volné vlákno z thread poolu,
        které je zpracuje. Úlohy, které tento limit překročí, budou zahazovány (nové požadavky/jiné úlohy selžou s výjimkou).</p>
    </dd>
</dl>

### Konfigurace záznamu provozu

<dl>
    <dt>enabled</dt>
    <dd>
        <p>**Výchozí:** `false`</p>
        <p>Pokud je nastaveno na `true`, server zaznamenává veškerý provoz do databáze (všechny katalogy) do jednoho sdíleného paměťového
        a diskového bufferu, který může být volitelně uložen do souboru. Pokud je záznam provozu vypnutý, lze jej stále 
        zapnout na vyžádání přes API (ale nebude automaticky zapnut a zaznamenáván). Záznam je optimalizován pro nízkou 
        režii výkonu, ale neměl by být povolen na produkčních systémech (proto je výchozí hodnota `false`).</p>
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
        <p>Nastavuje velikost v bajtech paměťového bufferu používaného pro záznam provozu. I když je `enabled` nastaveno na `false`,
        tato vlastnost se použije při požadavku na záznam provozu na vyžádání. Tato vlastnost ovlivňuje počet 
        paralelních relací, které jsou zaznamenávány. Všechny požadavky v jedné relaci musí být nejprve shromážděny v tomto 
        paměťovém bufferu, než budou postupně uloženy do diskového bufferu.</p> 
    </dd>
    <dt>trafficDiskBufferSizeInBytes</dt>
    <dd>
        <p>**Výchozí:** `32MB`</p>
        <p>Nastavuje velikost v bajtech diskového bufferu používaného pro záznam provozu. I když je `enabled` nastaveno na `false`,
        tato vlastnost bude použita při požadavku na záznam provozu na vyžádání. Diskový buffer představuje kruhový
        buffer, který je indexován a dostupný k prohlížení v rozhraní evitaLab. Čím větší buffer, tím více 
        historických dat může uchovávat.</p>
    </dd>
    <dt>exportFileChunkSizeInBytes</dt>
    <dd>
        <p>**Výchozí:** `16MB`</p>
        <p>Nastavuje velikost v bajtech jednoho chunku exportovaného souboru. Soubor je při exportu obsahu záznamu provozu
        rozdělen na chunk-y této velikosti. Chunky jsou následně komprimovány a ukládány do exportního adresáře.</p>
    </dd>
    <dt>trafficSamplingPercentage</dt>
    <dd>
        <p>**Výchozí:** `100`</p>
        <p>Určuje procento provozu, které má být zachyceno. Hodnota je mezi 0 a 100 – nula znamená, že se nezachytí žádný 
           provoz (ekvivalent `enabled: false`) a 100 znamená, že se pokusí zachytit veškerý provoz.</p>
    </dd>
    <dt>trafficFlushIntervalInMilliseconds</dt>
    <dd>
        <p>**Výchozí:** `1m`</p>
        <p>Nastavuje interval v milisekundách, po kterém je buffer provozu flushován na disk. Pro vývoj 
        (tj. nízký provoz, okamžité ladění) lze nastavit na 0. Pro produkci by měla být nastavena rozumná 
        hodnota (např. 60000 = minuta).</p>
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
        <p>**Výchozí:** Java temp directory (systémová vlastnost `java.io.tmpdir`)</p>
        <p>Definuje složku, kde evitaDB vytváří dočasné infrastrukturní soubory s krátkou životností – maximálně
        po dobu existence jedné instance evitaDB. Cesta může být zadána relativně k pracovnímu adresáři
        aplikace nebo v absolutní podobě (doporučeno). Ve výchozím nastavení je použita dočasná složka Javy, ale lze ji
        přesměrovat, pokud je temp složka příliš malá nebo nevhodná pro dočasné pracovní soubory.</p>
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
        <p>Určuje časový limit, po který evitaDB čeká na uvolnění čtecích handlerů souboru. Pokud není handler
        uvolněn v rámci časového limitu, volající proces obdrží výjimku. Změna této hodnoty by neměla být
        nutná, pokud vše funguje správně.</p>
    </dd>
    <dt>outputBufferSize</dt>
    <dd>
        <p>**Výchozí:** `4MB`</p>
        <p>Záznamy jsou serializovány do paměťového bufferu této velikosti před tím, než jsou připojeny do datových souborů.
        Záznam, který se nevejde, je rozdělen do několika navazujících rámců, takže tato hodnota neomezuje velikost záznamu.
        Omezuje velikost jednoho rámce a jakéhokoliv jednotlivého řetězce nebo binární hodnoty uvnitř záznamu. Buffer této velikosti
        existuje pouze pro každý právě zapisovaný rámec, plus maximálně dva nečinné buffery na CPU jádro napříč všemi nastavenými velikostmi v
        JVM-wide poolu. Každý buffer si zachovává přesně svou nastavenou velikost. Komprese si při dokončování rámce půjčuje další buffer;
        limit nečinných bufferů pokrývá obě pole i na jednom CPU.</p>
    </dd>
    <dt>maxOpenedReadHandles</dt>
    <dd>
        <p>**Výchozí:** `počet CPU * 20`</p>
        <p>Definuje maximální počet současně otevřených čtecích handlerů souborů.</p>
        <Note type="warning">
            Toto nastavení by mělo být v souladu s nastavením handlerů souborů v operačním systému.
            Přečtěte si tyto články pro [Linux](https://www.baeldung.com/linux/limit-file-descriptors) nebo
            [MacOS](https://gist.github.com/tombigel/d503800a282fcadbee14b537735d202c)
        </Note>
    </dd>
    <dt>syncWrites</dt>
    <dd>
        <p>**Výchozí:** `true`</p>
        <p>Určuje, zda úložná vrstva nutí operační systém pravidelně v "bezpečných bodech" flushnout interní buffery na disk.
        Výchozí je true, aby nedošlo ke ztrátě dat při výpadku napájení.
        Existují situace, kdy vypnutí této funkce může zlepšit výkon a klient může akceptovat riziko
        ztráty dat (např. při spouštění automatizovaných testů apod.).</p>
    </dd>
    <dt>computeCRC32C</dt>
    <dd>
        <p>**Výchozí:** `true`</p>
        <p>Určuje, zda se pro zapisované záznamy v key/value úložišti počítají kontrolní součty CRC32C, a také zda se
        kontrolní součet CRC32C kontroluje při čtení záznamu.</p>
        <p>Toto nastavení také určuje **jak write-ahead log přežije pád systému**, což znamená, že jeho vypnutí je mnohem
        nákladnější než samotný výpočet kontrolního součtu. Pád systému může zanechat záznam s *dírou* – chybějícími bajty uprostřed,
        zatímco pozdější bajty se dostaly na zařízení – a přežití této situace vyžaduje buď detekci díry, nebo
        záruku, že nemůže nastat:</p>
        <ul>
            <li>**`true`** – kumulativní CRC32C řetězec WAL detekuje díru a při obnově se log zkrátí na poslední neporušenou
                transakci. Log lze tedy zapisovat při **jednom synchronizování zařízení na batch transakcí**,
                což umožňuje škálování propustnosti commitů s počtem souběžných zapisovačů.</li>
            <li>**`false`** – nic nerozpozná díru od platných dat, protože délka souboru se nezmění a záznam
                stále projde parsováním, takže poškození by bylo přehráno jako skutečná historie. WAL je proto otevřen s
                `DSYNC`, což synchronizuje **každý jednotlivý zápis** a tím zaručuje, že pád může zanechat pouze čistý
                prefix. To je správně, ale stojí to zhruba jedno synchronizování zařízení na zápis místo na batch.</li>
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
        <p>Určuje, zda se má data komprimovat. Pokud je nastaveno na true, budou všechna data komprimována, ale pouze ta,
        jejichž komprimovaná velikost je menší než původní, budou uložena v komprimované podobě. Nastavení této vlastnosti
        na `true` může zpomalit zápisy (i když ne výrazně) a zvýšit rychlost a propustnost čtení, protože je
        zapotřebí méně pomalých diskových I/O. V současnosti je používána standardní metoda ZIP/deflate.</p>
    </dd>
    <dt>minimalActiveRecordShare</dt>
    <dd>
        <p>**Výchozí:** `0.5` (při plýtvání nad 50 % je soubor zkompaktován)</p>
        <p>Minimální podíl aktivních záznamů v datovém souboru. Pokud je podíl nižší a velikost souboru překročí také
            limit `fileSizeCompactionThresholdBytes`, soubor bude zkompaktován. To znamená, že vedle původního souboru bude
            vytvořen nový soubor obsahující pouze aktivní záznamy.</p>
    </dd>
    <dt>fileSizeCompactionThresholdBytes</dt>
    <dd>
        <p>**Výchozí:** `100MB`</p>
        <p>Minimální velikost souboru pro spuštění kompakce. Pokud je velikost souboru menší, soubor nebude zkompaktován ani
            v případě, že podíl aktivních záznamů je nižší než minimální podíl.</p>
    </dd>
    <dt>timeTravelEnabled</dt>
    <dd>
        <p>**Výchozí:** `false`</p>
        <p>Pokud je nastaveno na true, datové soubory nejsou ihned po kompakci odstraněny, ale zůstávají na disku tak dlouho,
        dokud je k dispozici historie ve WAL logu. To umožňuje pořídit snímek databáze v libovolném bodě
        historie pokryté WAL logem. Ze snímku lze databázi obnovit do přesného bodu v čase se všemi daty dostupnými v té době.</p>
        <p>Kolik místa na disku může tato historie zabírat, je omezeno nastavením `timeTravelSizeLimitBytes`.</p>
    </dd>
    <dt>timeTravelSizeLimitBytes</dt>
    <dd>
        <p>**Výchozí:** `1GB`</p>
        <p>Horní hranice prostoru na disku, který může zabírat uchovávaná historie **nad rámec aktivní datové sady**, pro
            každý katalog. Nastavení je neaktivní, pokud není `timeTravelEnabled` nastaveno na `true`, protože jinak se žádná historická data
            neuchovávají.</p>
        <p>Náklady na time travel nejsou na transakci – je to jedna úplná kopie datového souboru na každou kompakci, protože
            při zapnutém time travel je zkompaktovaný soubor uchován místo smazání. Kompakce se spouští na základě plýtvání a velikosti
            jednotlivého souboru, zatímco rotace write-ahead logu se spouští podle přidaných bajtů, takže nastavení uchovávání WAL
            (`walFileSizeBytes` × `walFileCountKept`) omezuje bajty WAL, ale neříká nic o bajtech na disku. Toto omezení je to, co je skutečně omezuje:
            kdykoli uchovávaná historie překročí tento limit, nejstarší generace jsou odstraněny, dokud se opět nevejde.</p>
        <p>Způsob kompakce má dvě důsledky, které nelze konfigurovat:</p>
        <p>- Limit **nemůže omezit špičkové využití pod jednu generaci**. Kompakce zapíše plnou novou kopii předtím,
            než může být starý soubor odstraněn, takže přechodná špička je zhruba *aktivní + starý soubor* bez ohledu na zde nastavenou hodnotu.</p>
        <p>- Pokud limit **nepojme ani jednu generaci**, uchovávaná historie je fakticky nulová a time travel přestává fungovat.
            To je správný výklad instrukce, nikoliv chyba, proto je hlášeno varováním v logu místo přepsání hodnoty – minimální hranice
            uchovávání, která by překročila bajtový limit, by porušila kontrakt tohoto nastavení.</p>
        <p>Záporná hodnota znamená *bez limitu* a obnovuje chování před verzí 2026.2, kdy bylo uchovávání omezeno pouze
            write-ahead logem – což je charakteristika neomezeného růstu, kterou má tento limit odstranit. Hodnota
            `0` neuchovává žádnou historii.</p>
        <p>Vypnutí limitu **nevypíná úklid**: datové soubory, ke kterým již žádný uchovávaný bod v čase nevede, jsou
            uvolněny bez ohledu na zde nastavenou hodnotu. Tyto soubory nejsou historie – nelze se k nim vrátit – takže žádný rozpočet,
            jakkoli štědrý, není důvodem je uchovávat.</p>
    </dd>
    <dt>minCompactionIntervalMilliseconds</dt>
    <dd>
        <p>**Výchozí:** `1m` (60000 ms)</p>
        <p>Minimální čas v reálném čase, který musí uplynout od poslední kompakce datového souboru, než může být znovu zkompaktován
            pouze kvůli tomu, že je pod `minimalActiveRecordShare`. Kompaktovat datový soubor častěji nemá praktický smysl –
            I/O náklady na přepis celého souboru převyšují jakékoliv úspory. Soubor je zkompaktován
            nejdříve po uplynutí tohoto intervalu **pokud** jeho podíl aktivních záznamů neklesne pod `maxWasteActiveShare`, v
            takovém případě je zkompaktován ihned bez ohledu na interval. Hodnota `0` vypíná tuto bránu
            úplně, což znamená, že kompakce proběhne, jakmile je soubor vhodný ke kompakci
            (`minimalActiveRecordShare` a `fileSizeCompactionThresholdBytes` rozhodují samy, což odpovídá chování před verzí 2026.2).
            Má efekt pouze tehdy, pokud je `maxWasteActiveShare` nastaveno pod `minimalActiveRecordShare` –
            jinak nemá interval žádné okno pro odklad a je fakticky nečinný.</p>
    </dd>
    <dt>maxWasteActiveShare</dt>
    <dd>
        <p>**Výchozí:** `0.1` (90 % plýtvání)</p>
        <p>Podíl aktivních záznamů, pod který je kompakce vynucena ihned, bez ohledu na
            `minCompactionIntervalMilliseconds`. Toto je "nouzový" strop plýtvání – musí být nastaven pod
            `minimalActiveRecordShare`, aby měl `minCompactionIntervalMilliseconds` nějaký efekt. Výchozí hodnota
            `0.1` udržuje 1minutový interval smysluplně aktivní již v základu, místo aby jej přepsání vždy přebíjelo.</p>
    </dd>
</dl>

## Konfigurace exportu

Tato sekce obsahuje možnosti konfigurace pro exportní funkce. evitaDB podporuje export dat buď do
lokálního souborového systému, nebo do S3-kompatibilního úložiště. V jeden okamžik může být aktivní pouze jeden exportní backend – pokud
je více backendů nastaveno na `enabled: true`, při startu dojde k chybě.

### Konfigurace exportu do souborového systému

Konfigurace pro exportní backend lokálního souborového systému. Toto je výchozí backend, pokud není explicitně povolen jiný backend.

<dl>
    <dt>enabled</dt>
    <dd>
        <p>**Výchozí:** `null` (výchozí je true, pokud není povolen jiný backend)</p>
        <p>Pokud je nastaveno na `true`, povolí exportní backend lokálního souborového systému. Pokud jsou obě hodnoty
        `fileSystem.enabled` a `s3.enabled` `null`, je výchozí backend souborového systému použit automaticky.</p>
    </dd>
    <dt>sizeLimitBytes</dt>
    <dd>
        <p>**Výchozí:** `1G`</p>
        <p>Určuje maximální celkovou velikost všech exportovaných souborů uložených tímto backendem, včetně metadatového
        souboru uloženého vedle každého z nich. Pokud celková velikost překročí tento limit, nejstarší soubory jsou odstraněny,
        dokud celková velikost neklesne pod limit.</p>
        <p>Do tohoto limitu se musí vejít i jednotlivá záloha, JFR záznam nebo záznam provozu. Pokud by jej překročila,
        zastaví se ihned po překročení limitu, nic neuchová a její úloha selže s chybou pojmenovávající toto nastavení.
        Pro uchování většího souboru zvyšte limit a restartujte server.</p>
    </dd>
    <dt>historyExpirationSeconds</dt>
    <dd>
        <p>**Výchozí:** `7d`</p>
        <p>Určuje maximální stáří exportovaných souborů pro tento backend. Soubory starší než definované stáří budou
        automaticky odstraněny.</p>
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

Konfigurace pro exportní backend S3-kompatibilního úložiště. Vyžaduje modul `evita_export_s3` na classpath.

<dl>
    <dt>enabled</dt>
    <dd>
        <p>**Výchozí:** `null` (zakázáno)</p>
        <p>Pokud je nastaveno na `true`, povolí exportní backend S3-kompatibilního úložiště. Pole `endpoint`, `bucket`,
        `accessKey` a `secretKey` jsou povinná při zapnutí S3.</p>
    </dd>
    <dt>sizeLimitBytes</dt>
    <dd>
        <p>**Výchozí:** `1G`</p>
        <p>Určuje maximální celkovou velikost všech exportovaných souborů uložených tímto backendem. Pokud celková velikost
        překročí tento limit, nejstarší soubory jsou odstraněny, dokud celková velikost neklesne pod limit.</p>
        <p>Do tohoto limitu se musí vejít i jednotlivá záloha, JFR záznam nebo záznam provozu. Pokud by jej překročila,
        zastaví se ihned po překročení limitu, nic neuchová a její úloha selže s chybou pojmenovávající toto nastavení.
        Pro uchování většího souboru zvyšte limit a restartujte server.</p>
    </dd>
    <dt>historyExpirationSeconds</dt>
    <dd>
        <p>**Výchozí:** `7d`</p>
        <p>Určuje maximální stáří exportovaných souborů pro tento backend. Soubory starší než definované stáří budou
        automaticky odstraněny.</p>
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
        <p>AWS region pro S3 bucket (např. `us-east-1`). Volitelné – některé S3-kompatibilní služby
        nemusí region vyžadovat.</p>
    </dd>
    <dt>requestTimeoutInMillis</dt>
    <dd>
        <p>**Výchozí:** `30s`</p>
        <p>Určuje časový limit pro navázání spojení a jednotlivé zápisy a čtení socketů.
        Nahrávání může celkově trvat déle, pokud spojení stále postupuje. Stejná hodnota
        omezuje čekání na operace s bucketem, stahování, mazání a čtení metadat. Zvyšte tuto hodnotu,
        pokud váš S3 poskytovatel nebo síť vykazuje vyšší latence.</p>
    </dd>
</dl>

## Konfigurace transakcí

Tato sekce obsahuje možnosti konfigurace pro úložnou vrstvu databáze určenou pro zpracování transakcí.

<dl>
    <dt>transactionWorkDirectory</dt>
    <dd>
        <p>**Výchozí:** `/tmp/evita/transaction`</p>
        <p>Adresář na lokálním disku, kde Evita vytváří dočasné složky a soubory pro transakční transakce.
            Ve výchozím nastavení je použita dočasná složka – ale je vhodné nastavit vlastní adresář, abyste předešli problémům
            s místem na disku.</p>
    </dd>
    <dt>transactionMemoryBufferLimitSizeBytes</dt>
    <dd>
        <p>**Výchozí:** `16MB`</p>
        <p>Počet bajtů, které jsou alokovány v off-heap paměti pro transakční paměťový buffer. Tento buffer slouží k
            uchování dočasných (izolovaných) transakčních dat před jejich potvrzením do databáze.
            Pokud je buffer plný, transakční data jsou ihned zapsána na disk a zpracování transakce
            se zpomalí.</p>
        <p>Každý katalog si alokuje vlastní buffer při spuštění své první transakce a engine ještě jeden navíc pro své
            vlastní změny, jako je vytvoření katalogu. Buffer katalogu je uvolněn po uzavření katalogu a pokud už žádná
            transakce buffer nepoužívá – na JDK, které neumožňuje explicitní uvolnění, při uvolnění garbage collectorem.</p>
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
        <p>Počet uchovávaných WAL souborů. Zvyšte tuto hodnotu v kombinaci s `walFileSizeBytes`, pokud chcete
            uchovávat delší historii změn.</p>
    </dd>
    <dt>waitForTransactionAcceptanceInMillis</dt>
    <dd>
        <p>**Výchozí:** `20s`</p>
        <p>Maximální doba v milisekundách, po kterou systém čeká na přijetí zapisované transakce,
            tj. na zápis do sdíleného transakčního WAL. Tento časový úsek zahrnuje jak fázi řešení konfliktů,
            tak připojení do sdíleného WAL souboru. Při vypršení časového limitu bude celá transakce
            vrácena zpět.</p>
    </dd>
    <dt>flushFrequencyInMillis</dt>
    <dd>
        <p>**Výchozí:** `10s`</p>
        <p>Frekvence flushování transakčních dat na disk při jejich sekvenčním zpracování.
            Pokud databáze zpracuje (malou) transakci velmi rychle, může se rozhodnout zpracovat další transakci před
            flushnutím změn na disk. Pokud klient čeká na `WAIT_FOR_CHANGES_VISIBLE`, může čekat celých
            `flushFrequencyInMillis` milisekund, než obdrží odpověď.</p>
    </dd>
    <dt>checkpointIntervalInMillis</dt>
    <dd>
        <p>**Výchozí:** `1s`</p>
        <p>Jak často jsou datové soubory zajištěny (fsync) a je zapsán bootstrap záznam na ně ukazující.
            Zpracování transakcí vždy zapisuje své bajty, ale mezi checkpointy se dostanou pouze do page cache operačního systému –
            flush zařízení je to, co tento interval omezuje. Nastavte na `0` pro checkpoint na konci
            každého kola zpracování transakcí.</p>
        <p>Toto je záměrně jiné tempo než `flushFrequencyInMillis`: to omezuje, kdy se změny stanou
            **viditelnými**, toto omezuje, kdy se stanou **trvalými na datových souborech**. Trvalost potvrzeného
            commitu na tom nezávisí – write-ahead log je pro to zdrojem pravdy a vše zapsané
            po posledním checkpointu se při restartu přehraje z WAL. To, co interval vyvažuje, je uchovávání WAL
            a čas přehrání při restartu (obojí omezené intervalem) oproti propustnosti zápisu.</p>
        <p>Zisk je největší na málo zatížených systémech. Checkpoint stojí pevný počet flushů zařízení
            bez ohledu na počet pokrytých transakcí, takže když je v běhu málo transakcí, je tato cena rozpočítána
            mezi málo z nich: měřeno na zhruba 57 % kola zpracování se dvěma souběžnými zapisovači a
            zanedbatelné s čtyřiašedesáti. Zvýšení intervalu pomáhá hlavně v prvním případě; druhý je již
            ovlivněn jinou prací.</p>
        <p>Nastavení nemá žádný efekt, pokud je `storage.syncWrites` nastaveno na `false`, protože pak není co
            flushovat na zařízení.</p>
    </dd>
    <dt>conflictRingBufferSize</dt>
    <dd>
        <p>**Výchozí:** `65536`</p>
        <p>Kapacita in-memory ring bufferu každého katalogu, měřená ve verzovaných klíčích konfliktů.
            Musí být alespoň 2, protože evikce potřebuje samostatný slot pro nový nejstarší záznam.
            Když se buffer zaplní, nové klíče vytlačí nejstarší. Pokud buffer již nepokrývá
            snapshot commitující session, engine rekonstruuje chybějící klíče konfliktů z write-ahead logu.
            Viz [řešení konfliktů](../deep-dive/transactions.md#1-řešení-konfliktů).</p>
    </dd>
    <dt>conflictPolicy</dt>
    <dd>
        <p>**Výchozí:** `{ policy: ENTITY }`</p>
        <p>Výchozí engine-wide politika řešení konfliktů používaná k řešení konfliktů s jinými paralelními sessions během
            commitování transakce. Řídí granularitu, na které jsou detekovány a serializovány konflikty zápisu:
            čím jemnější rozsah, tím více mutací lze zpracovat souběžně bez blokování; čím hrubší rozsah,
            tím méně konfliktů je možné, ale za cenu nižší souběžnosti. Výchozí engine lze
            přepsat na úrovni katalogu, typu entity i schématické položky (atribut / associated data / reference) — viz
            [deep-dive řešení konfliktů](../deep-dive/transactions.md#1-řešení-konfliktů) pro celý model.
            Viz sekci [Politiky konfliktů](#politiky-konfliktů) pro popis dostupných politik.</p>
        <p>Hodnota je objekt s povinnou hrubou `policy` (`NONE` / `CATALOG` / `COLLECTION` / `ENTITY`) a
            volitelným seznamem `granularity` upřesňujícím rozsah `ENTITY`. Holý skalár je akceptován jako zkratka pro
            pouze hrubou politiku. Příklady:</p>
        <ul>
            <li>`{ policy: ENTITY }` (nebo jednoduše `ENTITY`) – výchozí, konflikty detekovány na úrovni entity</li>
            <li>`{ policy: ENTITY, granularity: [ENTITY_ATTRIBUTE, REFERENCE_ATTRIBUTE] }` – konflikty na úrovni entity,
                 upřesněné tak, že zápisy do různých atributů téže entity nekolidují</li>
            <li>`{ policy: NONE }` (nebo jednoduše `NONE`) – bez detekce konfliktů (vyhrává poslední zápis)</li>
        </ul>
    </dd>
</dl>

## Politiky konfliktů

Politiky konfliktů určují granularitu, na které jsou v evitaDB detekovány a serializovány konflikty zápisu. Pokud se více
transakcí pokouší současně upravit stejná data, politika konfliktů určuje, zda tyto operace
budou navzájem v konfliktu, nebo mohou proběhnout nezávisle.

EvitaDB odvozuje klíč konfliktu pro každou příchozí mutaci zápisu. Rozsah tohoto klíče je řízen politikou konfliktu:
čím jemnější rozsah, tím více mutací lze zpracovat souběžně bez blokování; čím hrubší rozsah,
tím méně konfliktů je možné, ale za cenu nižší souběžnosti.

### Dostupné politiky konfliktů

<dl>
    <dt>CATALOG</dt>
    <dd>
        <p>Tato politika generuje klíče konfliktů s rozsahem na celý katalog. Každý zápis do katalogu bude
            považován za potenciálně kolidující s jakýmkoliv jiným zápisem do téhož katalogu, což v praxi znamená,
            že nebude povolen žádný souběžný zápis do téhož katalogu.</p>
        <p>**Použití:** Maximální bezpečnost, pokud potřebujete zajistit striktní pořadí všech úprav katalogu,
            za cenu nejnižší souběžnosti.</p>
    </dd>
    <dt>COLLECTION</dt>
    <dd>
        <p>Tato politika generuje klíče konfliktů s rozsahem na kolekce v rámci katalogu. Mutace cílené
            na různé kolekce lze zpracovat souběžně, zatímco souběžné mutace cílené na stejnou kolekci
            budou generovat konflikty.</p>
        <p>**Použití:** Pokud potřebujete zajistit konzistenci v každé kolekci nezávisle, ale umožnit
            souběžné úpravy různých kolekcí.</p>
    </dd>
    <dt>ENTITY</dt>
    <dd>
        <p>**Výchozí politika.** Tato politika generuje klíče konfliktů s rozsahem na jednotlivé entity v rámci
            kolekce. Mutace cílené na různé entity lze zpracovat souběžně, zatímco souběžné
            mutace cílené na stejnou entitu budou generovat konflikty.</p>
        <p>**Použití:** Doporučeno pro většinu aplikací. Poskytuje dobrý kompromis mezi souběžností a bezpečností,
            zajišťuje, že úpravy téže entity jsou správně serializovány.</p>
    </dd>
    <dt>ENTITY_ATTRIBUTE</dt>
    <dd>
        <p>Tato politika generuje klíče konfliktů s rozsahem na konkrétní atributy entit. Souběžné mutace
            cílené na stejný atribut téže entity budou generovat konflikty, zatímco mutace cílené na různé
            atributy, části téže entity nebo různé entity lze zpracovat souběžně.</p>
        <p>**Poznámka:** Tato politika se nevztahuje na atributy referencí, viz <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/mutation/conflict/ConflictPolicy.java</SourceClass> pro tuto oblast.</p>
        <p>**Použití:** Maximální souběžnost, pokud lze různé části téže entity bezpečně upravovat
            nezávisle (např. současná aktualizace popisu a skladového množství produktu).</p>
    </dd>
    <dt>REFERENCE</dt>
    <dd>
        <p>Tato politika generuje klíče konfliktů s rozsahem na konkrétní reference entit. Souběžné mutace
            cílené na stejnou referenci téže entity budou generovat konflikty, zatímco mutace cílené na různé
            reference, části téže entity nebo různé entity lze zpracovat souběžně.</p>
        <p>**Použití:** Pokud potřebujete jemně řídit vztahy entit a chcete umožnit souběžné
            úpravy různých referencí téže entity.</p>
    </dd>
    <dt>REFERENCE_ATTRIBUTE</dt>
    <dd>
        <p>Tato politika generuje klíče konfliktů s rozsahem na konkrétní atributy referencí v rámci entit.
            Souběžné mutace cílené na stejný atribut téže reference téže entity budou generovat
            konflikty, zatímco mutace cílené na různé atributy, reference, části téže entity nebo různé
            entity lze zpracovat souběžně.</p>
        <p>**Použití:** Nejjemnější granularita pro atributy referencí, umožňuje maximální souběžnost při úpravách
            různých atributů referencí entit.</p>
    </dd>
    <dt>ASSOCIATED_DATA</dt>
    <dd>
        <p>Tato politika generuje klíče konfliktů s rozsahem na associated data entit. Souběžné mutace
            cílené na stejná associated data téže entity budou generovat konflikty, zatímco mutace cílené
            na různá associated data, části téže entity nebo různé entity lze zpracovat souběžně.</p>
        <p>**Použití:** Pokud potřebujete umožnit souběžné úpravy různých položek associated data
            téže entity.</p>
    </dd>
    <dt>PRICE</dt>
    <dd>
        <p>Tato politika generuje klíče konfliktů s rozsahem na ceny entit. Souběžné mutace
            cílené na stejnou cenu téže entity budou generovat konflikty, zatímco mutace cílené na různé
            ceny, části téže entity nebo různé entity lze zpracovat souběžně.</p>
        <p>**Použití:** Pokud potřebujete umožnit souběžné úpravy různých cen téže entity
            (např. nezávislá aktualizace různých ceníků).</p>
    </dd>
    <dt>HIERARCHY</dt>
    <dd>
        <p>Tato politika generuje klíče konfliktů s rozsahem na hierarchii entit. Souběžné mutace
            cílené na stejnou pozici v hierarchii téže entity budou generovat konflikty, zatímco mutace
            cílené na různé pozice, části téže entity nebo různé entity lze zpracovat souběžně.</p>
        <p>**Použití:** Pokud potřebujete zajistit konzistenci hierarchických vztahů a zároveň umožnit
            souběžné úpravy různých částí hierarchie.</p>
    </dd>
</dl>

### Výběr správné politiky konfliktů

Při výběru politik konfliktů pro vaši aplikaci zvažte:

1. **Požadavky na souběžnost:** Jemnější politiky (např. `ENTITY_ATTRIBUTE`, `REFERENCE_ATTRIBUTE`) umožňují více
   souběžných operací, ale vyžadují pečlivé zvážení závislostí v datech.

2. **Požadavky na konzistenci dat:** Hrubší politiky (např. `ENTITY`, `COLLECTION`) poskytují silnější
   záruky konzistence, ale mohou omezit souběžnost.

3. **Vzor použití aplikace:** Pokud vaše aplikace často současně upravuje různé části téže entity,
   zvažte použití více jemnozrnných politik současně.

4. **Kompromis výkon vs. bezpečnost:** Začněte s výchozí politikou `ENTITY` a přejděte na jemnější granularitu
   pouze pokud zjistíte konkrétní úzká místa v souběžnosti.

### Režim poslední zápis vítězí

Nastavte `conflictPolicy` na `{ policy: NONE }` nebo použijte zkratku `conflictPolicy: NONE` pro vypnutí detekce
konfliktů zápisu tam, kde se tato politika uplatňuje. Souběžné zápisy do stejných dat mohou být oba potvrzeny a pozdější zápis může
přepsat ten dřívější.

## Konfigurace cache

Mezivýsledková cache pro výsledky vzorců je **ve výchozím nastavení vypnuta**. Pokud je povolena, uchovává způsobilé výsledky výpočtů pro opětovné použití napříč dotazy. Její paměťový rozpočet je cílová hodnota odhadovaná podle velikostí uchovávaných položek; souběžné vkládání může tento rozpočet dočasně překročit. Paměť využívaná právě probíhajícími dotazy je mimo tento rozpočet. Viz [Cache výsledků vzorců](../deep-dive/cache.md) pro pravidla způsobilosti, vkládání a ověřování.

Možnosti cache přijímají pouze nezáporné prahy, rozpočty, doby vypršení a míry ověřování. Tyto výchozí hodnoty jsou sdíleny mezi vloženými instancemi a konfigurací serveru v YAML.

<dl>
    <dt>reflection</dt>
    <dd>
        <p>**Výchozí:** `CACHE`</p>
        <p>Řídí cachování metadat Java reflexe. `CACHE` je doporučeno pro běžný provoz; `NO_CACHE` zakáže cachování reflexe nezávisle na cachování výsledků vzorců.</p>
    </dd>
    <dt>enabled</dt>
    <dd>
        <p>**Výchozí:** `false`</p>
        <p>Povoluje nebo zakazuje mezidotazovou cache výsledků výpočtů vzorců. Použijte `false` pro vypnutí této cache. Cache je aktivní pouze pokud je `enabled` nastaveno na `true` a `cacheSizeInBytes` není `0`.</p>
    </dd>
    <dt>minimalComplexityThreshold</dt>
    <dd>
        <p>**Výchozí:** `10K` (`10000`)</p>
        <p>Minimální odhadovaná cena výpočtu, jehož výsledek může být cachován, v jednotkách ceny plánovače, nikoliv v uplynulém čase nebo bajtech. `0` odstraní tuto minimální hranici; ostatní pravidla způsobilosti a velikostní limity stále platí. Zvýšení tohoto prahu omezuje vkládání pouze na náročnější výpočty.</p>
    </dd>
    <dt>cacheSizeInBytes</dt>
    <dd>
        <p>**Výchozí:** `null` (25 % volného heapu změřeného při inicializaci `CacheOptions`)</p>
        <p>Cílový rozpočet v bajtech pro odhadované uchovávané payloady, klíče a režii položek. Výchozí hodnota je vypočtena jednorázově z maximálního heapu mínus aktuálně využitý heap, před načtením katalogu. Vynechání a `null` zvolí výchozí rozpočet. YAML přípony velikosti jako `MB` používají mocniny 1024; číselné přípony jako `M` používají mocniny 1000. `0` zakáže cachování výsledků vzorců bez ohledu na `enabled`; záporné hodnoty jsou odmítnuty.</p>
    </dd>
    <dt>dropEntriesAfterSecondsOfInactivity</dt>
    <dd>
        <p>**Výchozí:** `600`</p>
        <p>Doba nečinnosti v sekundách, po které položka expiruje, a zároveň interval údržby. Expirující položky jsou uvolňovány během údržby na základě nejlepší snahy. `0` zakáže expirační mechanismus i jeho časovač.</p>
    </dd>
    <dt>verifyOneHitIn</dt>
    <dd>
        <p>**Výchozí:** `1000`</p>
        <p>Míra vzorkování pro ověřování cachovaných výsledků přepočtem: `1000` dává každému zásahu šanci jedna ku tisíci na ověření, `1` ověřuje každý zásah a `0` ověřování zakáže. Potvrzený nesoulad způsobí selhání detekujícího dotazu a zakáže cachování výsledků vzorců po zbytek životnosti této instance enginu.</p>
    </dd>
</dl>

## Konfigurace API

Tato sekce konfigurace vám umožňuje selektivně povolit, zakázat a upravit konkrétní API.

<dl>
    <dt>workerGroupThreads</dt>
    <dd>
        <p>**Výchozí:** `počet CPU`</p>
        <p>Definuje počet IO vláken, která budou použita Armeria pro přijímání a odesílání HTTP payloadu.</p>
    </dd>
    <dt>idleTimeoutInMillis</dt>
    <dd>
        <p>**Výchozí:** `60K`</p>
        <p>Doba, po kterou může být spojení nečinné, než dojde k jeho ukončení. Nečinné spojení je takové, u kterého nedošlo k žádnému přenosu dat během této doby. Toto je poměrně hrubý mechanismus a malé hodnoty mohou způsobit problémy u požadavků s dlouhou dobou zpracování. Výchozí hodnota je bezpečně nad výchozím intervalem keep-alive ping Java driveru (30 s, viz [Možnosti spojení](../use/connectors/java.md#možnosti-spojení)), takže aktivně pingující klientské spojení nebude nikdy ukončeno.</p>
    </dd>
    <dt>requestTimeoutInMillis</dt>
    <dd>
        <p>**Výchozí:** `2K`</p>
        <p>Rozpočet na zpracování **celého požadavku**, měřený od jeho začátku do úplného odeslání odpovědi. Toto je vhodné pro jednorázové volání, kde je práce jeden omezený round trip. Pro dlouhotrvající streamovanou odpověď je to nevhodné, proto má gRPC API samostatnou možnost [streamingRequestTimeoutInMillis](#konfigurace-grpc-api).</p>
    </dd> 
    <dt>maxEntitySizeInBytes</dt>
    <dd>
        <p>**Výchozí:** `2MB`</p>
        <p>Výchozí maximální velikost entity požadavku. Pokud je tělo entity větší než tento limit, bude při čtení požadavku (při prvním čtení u požadavků s pevnou délkou, při překročení limitu u chunkovaných požadavků) vyhozena výjimka IOException.</p>
    </dd>
    <dt>accessLog</dt>
    <dd>
        <p>**Výchozí:** `false`</p>
        <p>Povoluje / zakazuje logování přístupových zpráv pro všechna API.</p>
    </dd> 
</dl>

### Konfigurace hlaviček

Hlavičky obsahují rozumné výchozí hodnoty, ale v některých případech je můžete chtít přepsat (například hlavička `X-Forwarded-For` je někdy používána proxy servery mezi klientem a serverem).

Běžná konfigurace je v podsekci `headers` v rámci `api`.
Umožňuje vám nastavit tato nastavení:

<dl>
    <dd>
        <p>Tato sekce obsahuje konfiguraci názvů HTTP hlaviček, které jsou rozpoznávány evitaDB.</p>
        <dl>
            <dt>forwardedUri</dt>
            <dd>
                <p>**Výchozí:** `["X-Forwarded-Uri"]`</p>
                <p>Pole názvů hlaviček, které jsou rozpoznávány jako hlavičky předaného URI. Tyto hlavičky se používají, když je evitaDB za proxy, pro určení původního URI požadovaného klientem.</p>
            </dd>
            <dt>forwardedFor</dt>
            <dd>
                <p>**Výchozí:** `["Forwarded", "X-Forwarded-For", "X-Real-IP"]`</p>
                <p>Pole názvů hlaviček, které jsou rozpoznávány jako hlavičky předané IP adresy klienta. Tyto hlavičky se používají, když je evitaDB za proxy, pro určení původní IP adresy klienta.</p>
            </dd>
            <dt>label</dt>
            <dd>
                <p>**Výchozí:** `["X-EvitaDB-Label"]`</p>
                <p>Pole názvů hlaviček pro meta štítky, které umožňují nastavit štítky pro záznam provozu prostřednictvím HTTP hlaviček.</p>
            </dd>
            <dt>clientId</dt>
            <dd>
                <p>**Výchozí:** `["X-EvitaDB-ClientID"]`</p>
                <p>Pole názvů hlaviček, které jsou rozpoznávány jako hlavičky identifikátoru klienta. Tyto hlavičky lze použít k identifikaci klientské aplikace, která požadavek odeslala.</p>
            </dd>
            <dt>traceParent</dt>
            <dd>
                <p>**Výchozí:** `["traceparent"]`</p>
                <p>Pole názvů hlaviček, které jsou rozpoznávány jako hlavičky trace parent. Tyto hlavičky se používají pro distribuované trasování k propojení požadavků napříč různými službami.</p>
            </dd>
        </dl>
    </dd>
</dl>

### Konfigurace TLS

Podpora TLS je ve výchozím nastavení povolena pro většinu API, ale lze ji individuálně zakázat pro každé API v jeho konfiguraci. Pokud nastavíte různé TLS nastavení pro každé API, každé API musí mít svůj vlastní port.

Běžná konfigurace je v podsekci `certificate` v rámci `api`.
Umožňuje nastavit tato nastavení:

<dl>
  <dt>generateAndUseSelfSigned</dt>
  <dd>
    <p>**Výchozí:** `true`</p>
    <p>Pokud je nastaveno na `true`, je při startu serveru automaticky vygenerována samo-podepsaná <Term location="/documentation/user/en/operate/tls.md">certifikační autorita</Term> 
    <Term location="/documentation/user/en/operate/tls.md">certifikát</Term> a jeho <Term location="/documentation/user/en/operate/tls.md">soukromý klíč</Term> a použity pro komunikaci s klienty.</p>
  </dd>
  <dt>folderPath</dt>
  <dd>
    <p>**Výchozí:** podsložka `evita-server-certificates` v pracovním adresáři</p>
    <p>Představuje cestu ke složce, kde jsou uložené vygenerované certifikáty autority a jejich soukromé klíče. Toto nastavení je použito pouze pokud je `generateAndUseSelfSigned` nastaveno na `true`.</p>
  </dd>
  <dt>custom</dt>
  <dd>
    <p>Tato sekce umožňuje nastavit externě dodaný <Term location="/documentation/user/en/operate/tls.md">certifikát</Term>. Používá se pouze pokud je `generateAndUseSelfSigned` nastaveno na `false`.</p>
    <p>Sekce vyžaduje tato vnořená nastavení:</p>
      - **`certificate`**: cesta k veřejné části souboru certifikátu (*.crt)
      - **`privateKey`**: cesta k soukromému klíči certifikátu (*.key)
      - **`privateKeyPassword`**: heslo k soukromému klíči

    <Note type="info">

    <NoteTitle toggles="false">
        
    ##### Tip

    </NoteTitle>

      Doporučuje se zadávat heslo k soukromému klíči pomocí argumentu příkazové řádky (proměnné prostředí) 
      `api.certificate.custom.privateKeyPasssword` a uložit jej v trezoru tajemství CI serveru.
    </Note>

    <Note type="question">

    <NoteTitle toggles="true">
    
    ##### Existuje alternativa k této ruční konfiguraci?

    </NoteTitle>

    Ano, existuje. Můžete použít standardizovaný způsob importu <Term location="/documentation/user/en/operate/tls.md">certifikační autority</Term> 
    <Term location="/documentation/user/en/operate/tls.md">certifikátu</Term> do Java trust store. Tento postup je podrobně popsán v [tomto článku](https://medium.com/expedia-group-tech/how-to-import-public-certificates-into-javas-truststore-from-a-browser-a35e49a806dc).

    </Note>
  </dd>
</dl>

Pokud není nastaven vlastní certifikát, server se nespustí a bude vyhozena výjimka. Server neposkytuje nezabezpečené spojení z bezpečnostních důvodů.

### Výchozí konfigurace endpointu

Výchozí nastavení endpointů jsou použita jako základ pro všechny endpointy, pokud nejsou přepsána v konkrétním endpointu. To vám umožňuje nastavit společná nastavení pro všechny endpointy na jednom místě. Server sloučí uživatelskou konfiguraci s vlastní zabalenou konfigurací a poté doplní všechny chybějící nebo `null` klíče endpointu z `api.endpointDefaults`. Neoznačená prázdná hodnota YAML (například `tlsMode:`) je také `null` a řídí se tímto pravidlem. Nastavení pouze `api.endpoints.system.tlsMode: null` tedy dědí sdílenou hodnotu `FORCE_TLS`; použijte `FORCE_NO_TLS` pro zachování tohoto endpointu na čistém HTTP.

Pokud jsou sdílené i endpoint `tlsMode` nastaveny na `null`, použijí se výchozí hodnoty endpointu: `FORCE_TLS` pro GraphQL, REST, gRPC a evitaLab, a `FORCE_NO_TLS` pro system a observability. Tyto výchozí hodnoty platí také při programovém vytváření možností endpointu bez určeného TLS režimu.

<dl>
    <dt>enabled</dt>
    <dd>
        <p>**Výchozí:** `true`</p>
        <p>Povoluje / zakazuje konkrétní webové API.</p>
    </dd>
    <dt>host</dt>
    <dd>
        <p>**Výchozí:** `:5555`</p>
        <p>Určuje hostitele a port, na kterém má konkrétní API naslouchat. Pokud hostitel není definován, použije se zástupná adresa `0.0.0.0` pro IPv4 a `::` pro IPv6. Pokud je hostitel definován jako platná IP adresa, použije se přímo. Pokud je zadán název domény, je přeložen na IP adresu pomocí Java DNS lookup a použit místo toho (výsledná IP adresa nemusí být ta, kterou jste očekávali – ale výsledná IP je zalogována do logu a konzole při startu serveru evitaDB, takže ji můžete snadno zkontrolovat).</p>
        <p>Můžete definovat více hostitelů / portů oddělených čárkou. Server bude naslouchat na všech.</p>
    </dd>
    <dt>exposeOn</dt>
    <dd>
        <p>**Výchozí:** `localhost`</p>
        <p>Když evitaDB běží v Docker kontejneru a porty jsou vystaveny na hostitelském systému, interně rozpoznané lokální jméno hostitele a port obvykle neodpovídají jménu hostitele a portu, na kterém je evitaDB dostupná na hostitelském systému.</p> 
        <p>Vlastnost `exposeOn` vám umožňuje přepsat nejen externí hostname a schéma, ale také zadat externí port, ale minimální konfigurací je hostname. Pokud nezadáte schéma / port, předpokládá se, že bude použito výchozí schéma / port nastavené pro webové API.</p>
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
        <p>Názvy jsou case-sensitive a musí přesně odpovídat `FORCE_TLS`, `FORCE_NO_TLS` nebo `RELAXED`. Jakákoli jiná nenulová hodnota endpointu, ať už nastavená přímo nebo zděděná z `api.endpointDefaults`, způsobí při startu serveru chybu konfigurace s identifikací neplatné hodnoty a akceptovaných názvů. To zahrnuje i prázdný řetězec v uvozovkách (`""`). Sdílená hodnota, kterou žádný endpoint nepřebírá, protože každý endpoint má vlastní nastavení, není nikdy použita a proto není kontrolována. Hodnota `null` se řídí výše uvedeným pravidlem dědění.</p>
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
        <p>Umožňuje definovat nula nebo více cest k souborům veřejných <Term location="/documentation/user/en/operate/tls.md" name="certificate">klientských certifikátů</Term>, které mohou komunikovat pouze s tímto API.</p>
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
        <p>Řídí, zda jsou GraphQL dotazy a mutace prováděny asynchronně na thread poolech evitaDB enginu – dotazy na `requestThreadPool`, mutace na `transactionThreadPool` (viz [konfigurace serveru](#konfigurace-serveru)) – což umožňuje souběžné získání top-level polí jednoho dotazu. Pokud je `false`, běží na vlákně, které zpracovává požadavek. Subscriptions nejsou ovlivněny.</p>
    </dd>
    <dt>documentCacheSizeInBytes</dt>
    <dd>
        <p>**Výchozí:** `16MB`</p>
        <p>Přibližný paměťový rozpočet cache parsovaných a validovaných GraphQL dokumentů. Pokud je stejný text dotazu odesílán opakovaně (typicky front store posílající statické dotazy s proměnnými), je lexikálně analyzován, parsován a validován pouze jednou a cachovaný dokument je znovu použit při dalších požadavcích. Cachují se pouze úspěšně validované dokumenty, neplatné dotazy jsou zpracovány při každém požadavku.</p>
        <p>Rozpočet platí **pro každou GraphQL instanci zvlášť** – tj. pro data API a schema API každého katalogu a pro system API – takže celkově může být využito více paměti. Velikost cachovaného dokumentu je odhadována jako 1 KB plus 8× délka jeho textu (měřeno na reálných e-commerce dotazech, parsovaný dokument zabírá přibližně 6,3–7,4× velikost textu, malé dokumenty jsou ovlivněny fixní režií několika set bajtů). Cache katalogu je odstraněna při každém znovuvytvoření GraphQL schématu (např. po změně schématu katalogu).</p>
        <p>Nastavte na `0` pro vypnutí cache. Záporné hodnoty jsou odmítnuty.</p>
    </dd>
    <dt>maxQueryDepth</dt>
    <dd>
        <p>**Výchozí:** `100`</p>
        <p>Maximální hloubka výběru polí v GraphQL dotazu, s rozbalenými fragmenty. Hlubší dotaz je odmítnut s validační chybou před jeho provedením. Limit je kontrolován na dotazovacím dokumentu zaslaném klientem, takže nezávisí na velikosti schématu katalogu ani výsledku.</p>
        <p>Introspekční dotazy jsou navíc omezeny graphql-java na hloubku 20 a 500 polí, bez ohledu na nastavené limity.</p>
        <p>Hodnota musí být kladná.</p>
    </dd>
    <dt>maxQueryFieldsCount</dt>
    <dd>
        <p>**Výchozí:** `100000`</p>
        <p>Maximální počet polí v GraphQL dotazu, počítáno se všemi rozbalenými fragmenty. Dotaz s více poli je odmítnut s validační chybou před jeho provedením. Stejně jako `maxQueryDepth` limit chrání server před zbytečně nákladnými dokumenty a platí pro dotazovací dokument, ne pro výsledek.</p>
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
        <p>Povoluje / zakazuje gRPC službu, která poskytuje dokumentaci pro gRPC API a umožňuje experimentálně volat libovolné služby z webového rozhraní a zkoumat jejich výstup.</p>
    </dd>
    <dt>streamingRequestTimeoutInMillis</dt>
    <dd>
        <p>**Výchozí:** `300K`</p>
        <p>Jak dlouho může **streamované** RPC nevykazovat žádný pokrok, než jej server opustí. Na rozdíl od sdíleného [requestTimeoutInMillis](#konfigurace-api) tento limit omezuje *ticho*, nikoliv celkovou dobu trvání: je znovu nastaven pokaždé, když je zpráva předána transportu, takže pomalý, ale stabilně postupující přenos jej nikdy nedosáhne, ať trvá jakkoli dlouho.</p>
        <p>Celkový rozpočet požadavku není vhodný pro stream, protože doba stahování závisí na velikosti souboru a rychlosti linky – ani jedno server nezná. Nastavte podle nejpomalejšího klienta, kterému chcete sloužit: musí pohodlně překročit dobu, kterou **jedna zpráva** potřebuje k dosažení tohoto klienta. Snížení směrem k `requestTimeoutInMillis` znovu zavádí minimální požadovanou rychlost linky pro velká stahování – RPC pro stahování souborů streamuje 1 MB bloky, takže 2s rozpočet by vyžadoval přibližně 4 Mbit/s trvale.</p>
        <p>Stejná hodnota omezuje, jak dlouho zůstane pracovník serveru čekat na klienta, který přestal číst, takže je to také bod, kdy je takový stream opuštěn s `DEADLINE_EXCEEDED`. Nenulová nebo záporná hodnota použije výchozí nastavení.</p>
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

Existuje speciální endpoint `api.endpoints.system`, který umožňuje přístup přes nezabezpečený HTTP protokol (jeho `tlsMode` je ve výchozím nastavení `FORCE_NO_TLS`). Ve výchozím nastavení sdílí port s ostatními API. Endpoint umožňuje komukoli stáhnout veřejnou část serverového certifikátu na `/system/server.crt`, pokud alespoň jeden endpoint vyžaduje TLS. Tato URL je vypsána při startu jak v režimu generovaného, tak vlastního certifikátu. Pokud je `api.certificate.generateAndUseSelfSigned` nastaveno na `false`, poskytuje `api.certificate.custom.certificate`. Před důvěrou certifikátu staženému přes čistý HTTP jej ověřte podle [otisku při startu serveru](tls.md#výchozí-chování-mtls-nebezpečné).

Umožňuje také stáhnout výchozí klientský privátní/veřejný klíč, pokud jsou současně nastaveny `api.certificate.generateAndUseSelfSigned` a některé z `api.*.mTLS` na `true`. Viz [výchozí nezabezpečené chování mTLS](tls.md#výchozí-chování-mtls-nebezpečné) pro více informací. Klientské certifikáty a privátní klíče nejsou v custom režimu distribuovány.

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

Konfigurace evitaLab primárně poskytuje přístup ke všem povoleným evitaDB API pro [webového klienta evitaLab](https://github.com/lukashornych/evitaLab).
Kromě toho může také vystavit a obsluhovat celou vestavěnou verzi webového klienta evitaLab. Ve výchozím nastavení bude vystaven vestavěný webový klient evitaLab s přednastaveným připojením k serveru evitaDB podle konfigurace ostatních API.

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

Tato konfigurace určuje, jak bude skutečný webový klient evitaLab poskytován přes HTTP protokol.

<dl>
    <dt>enabled</dt>
    <dd>
        <p>**Výchozí**: `true`</p>
        <p>Zda má evitaDB poskytovat vestavěného webového klienta evitaLab spolu s evitaLab API.</p>
    </dd>
    <dt>readOnly</dt>
    <dd>
        <p>**Výchozí**: `false`</p>
        <p>Zda má být webový klient evitaLab poskytován v režimu pouze pro čtení. To znamená, že jeho runtime data a konfigurace nemohou být měněny. Neznamená to, že vám neumožní měnit data připojené instance evitaDB. Toto je nutné nastavit na [úrovni instance evitaDB](#konfigurace-serveru).</p>
    </dd>
</dl>

### Konfigurace observability

Konfigurace řídí všechna observability rozhraní vystavená externím systémům. Aktuálně jde o endpoint pro scraping Prometheus metrik, OTEL trace exporter a záznamové možnosti Java Flight Recorderu.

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
        <p>Určuje jméno služby, pro kterou mají být trasování publikována.</p>
    </dd>
    <dt>tracing.endpoint</dt>
    <dd>
        <p>**Výchozí:** `null`</p>
        <p>Určuje URL na [OTEL collector](https://opentelemetry.io/docs/collector/), který sbírá trasování. Je vhodné spouštět collector na stejném hostiteli jako evitaDB, aby bylo možné dále filtrovat trasování a vyhnout se zbytečné síťové komunikaci.</p>
    </dd>
    <dt>tracing.protocol</dt>
    <dd>
        <p>**Výchozí:** `grpc`</p>
        <p>Určuje protokol použitý mezi aplikací a OTEL collectorem pro předávání trasování. Možné hodnoty jsou `grpc` a `http`. gRPC je mnohem výkonnější a je preferovanou volbou.</p>
    </dd>
    <dt>exportedQueryLabels</dt>
    <dd>
        <p>**Výchozí:** `null` (nic se neexportuje)</p>
        <p>Seznam názvů [štítků dotazů](../query/header/label.md), jejichž hodnota je vystavena jako dimenze Prometheus na metrikách dotazů. Názvy jsou libovolné a volí je operátor – evitaDB si žádné nerezervuje – a každý je vystaven pod svou Prometheus-sanitizovanou podobou. Na rozdíl od většiny ostatních seznamů v konfiguraci evitaDB znamená nenastavený nebo prázdný seznam, že se *nic* neexportuje, nikoliv vše – viz [poznámky k bezpečnosti kardinality štítků](../query/header/label.md#kardinalita-labelů-a-export-do-promethea), proč je toto výchozí nastavení obrácené. Vnitřně vysoce-kardinalitní štítky (`trace-id`, `client-id`, `ip-address`, `uri`) jsou rezervovány a při startu odmítnuty.</p>
    </dd>
    <dt>readinessCatalogActivationTimeoutInMillis</dt>
    <dd>
        <p>**Výchozí:** `300K` (pět minut)</p>
        <p>Jak dlouho, v milisekundách, [readiness probe](observe.md#readiness-probe) čeká, než GraphQL a REST dokončí aktivaci katalogu po jeho načtení z disku – tj. vytvoření API katalogu. API, které nedokáže katalog aktivovat, nebo to nestihne v tomto čase, je zalogováno jako chyba a již neblokuje readiness probe, takže server se vždy stane ready. Čas je měřen pro každý katalog zvlášť, od okamžiku jeho načtení, takže u více katalogů se limity nesčítají: katalogy blokují probe maximálně tuto dobu po načtení posledního z nich. Samotné načítání omezeno není – katalog drží probe čekající po celou dobu načítání. Hodnota musí být větší než nula. Nastavení platí i když je endpoint observability vypnutý.</p>
    </dd>
    <dt>errorOriginLogging</dt>
    <dd>
        <p>**Výchozí:** `INTERNAL`</p>
        <p>Určuje, které hierarchie chyb mají místo svého vzniku zapsané do logu při prvním výskytu. Samotné metriky chyb nejsou ovlivněny – `io_evitadb_errors_total` a `io_evitadb_client_errors_total` jsou vždy sbírány, pod stejnými názvy a štítky, bez ohledu na režim.</p>
        <p>Tyto metriky počítají vytvoření výjimky a nesou pouze název třídy, takže chyba, která je spolknuta – nebo vyhozena volajícímu, který již odpojil spojení – zvýší čítač, ale nezanechá žádnou selhanou odpověď, žádný error span ani logovací řádek. Toto nastavení je to, co promění takový pohyb čítače v místo, které můžete otevřít.</p>
        <p>Možné hodnoty jsou `NONE` (nikdy neřešit ani nelogovat původ), `INTERNAL` (pouze interní chyby – ty jsou ze své podstaty závady a vzácné) a `ALL` (také klientské chyby, které vznikají při běžných zamítacích cestách a jsou tedy mnohem častější). První výskyt každého místa je zalogován na úrovni `WARN` s plným stack trace; poté je pouze počítán a znovu zalogován, když počet dosáhne mocniny deseti. Java chyby nejsou nikdy zahrnuty: JVM vyhazuje předalokované instance `OutOfMemoryError` bez volání konstruktoru a alokace logovací zprávy uvnitř takové chyby je spolehlivý způsob, jak z přežitelného selhání udělat fatální.</p>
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