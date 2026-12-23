---
title: Observe
perex: Nástroje pro sledovatelnost v evitaDB jsou navrženy tak, aby vám pomohly monitorovat běžící instance evitaDB a zároveň optimalizovat vaši aplikaci během vývoje. Všechny monitorovací nástroje vycházejí z našich provozních zkušeností a vývoje e-commerce projektů.
date: '17.1.2023'
author: Ing. Jan Novotný
proofreading: done
preferredLang: java
translated: 'true'
commit: '5d3e6c74d0eddd9cd8fa1c2ed9f71f5dd2be8588'
---
**Práce na dokumentu probíhá**

Funkcionalita není finální – [viz issue #18](https://github.com/FgForrest/evitaDB/issues/18) 
a [issue #628](https://github.com/FgForrest/evitaDB/issues/628).

## Logování

evitaDB používá pro logování jak aplikačních, tak přístupových logovacích zpráv logovací fasádu [SLF4J](https://www.slf4j.org/). Ve výchozím nastavení
jsou povoleny pouze aplikační logovací zprávy, přístupové logovací zprávy je nutné [povolit v konfiguraci](#přístupový-log).

Naši výchozí konfiguraci logbacku můžete přepsat tím, že poskytnete vlastní `logback.xml` a nakonfigurujete jej standardním
způsobem, jak je [zdokumentováno na stránkách Logbacku](https://logback.qos.ch/manual/configuration.html#auto_configuration). Například předáním
`logback.configurationFile=/path/to/logback.xml` jako argument JVM.

Naši výchozí konfiguraci Logbacku najdete v GitHub repozitáři:
<SourceClass>https://github.com/FgForrest/evitaDB/blob/dev/evita_server/src/main/resources/META-INF/logback.xml</SourceClass>

### Přístupový log

Pokud je vlastnost `accessLog` nastavena na `true` v [konfiguraci](configure.md#konfigurace-api), server bude logovat
přístupové logovací zprávy pro všechna API pomocí
logovací fasády [Slf4j](https://www.slf4j.org/). Tyto zprávy jsou logovány na úrovni `INFO` a obsahují marker `ACCESS_LOG`,
který můžete použít k oddělení standardních zpráv od přístupových logovacích zpráv. Přístupové logovací zprávy jsou logovány
loggerem `com.linecorp.armeria.logging.access` (viz [dokumentace Armeria](https://armeria.dev/docs/server-access-log)).

### Serverové Logback utility

evitaDB server je připraven s několika vlastními utilitami pro snadnější konfiguraci vlastních logovaných dat.

*Poznámka:* Tyto utility jsou dostupné pouze v serveru evitaDB, protože zbytek kódu evitaDB
není závislý na konkrétní implementaci logovací fasády [Slf4j](https://www.slf4j.org/).
Pokud je evitaDB použita jako embedded instance, následující nástroje nejsou dostupné, ale mohou sloužit jako reference pro
vlastní implementaci ve zvoleném frameworku.

#### Nástroje pro logovací agregátory

Pokud je použit logovací agregátor pro konzumaci logovacích zpráv evitaDB, je často užitečné logovat aplikační zprávy jako jednorázové JSON objekty.
Proto je připraven [Logback](https://logback.qos.ch/) layout pro snadné logování aplikačních zpráv jako JSON objektů.
Tento layout loguje zprávy jako JSON objekty a zajišťuje, že vše je správně escapováno, včetně znaků nového řádku
v logovacích zprávách (např. stack traces).

Layout je `io.evitadb.server.log.AppLogJsonLayout` pro logování aplikačních zpráv a může být použit následovně:
```xml
<configuration>
    <!-- ... -->
    <appender name="STDOUT" class="ch.qos.logback.core.ConsoleAppender">
        <target>System.out</target>
        <filter class="ch.qos.logback.classic.filter.ThresholdFilter">
            <level>INFO</level>
        </filter>
        <encoder class="ch.qos.logback.core.encoder.LayoutWrappingEncoder">
            <layout class="io.evitadb.server.log.AppLogJsonLayout"/>
        </encoder>
    </appender>
    <!-- ... -->
</configuration>
```

Každý řádek, který layout zapíše, je JSON objekt s těmito poli:

| Pole | Přítomno když | Význam |
|---|---|---|
| `timestamp` | vždy, pokud není `logTimestamp` nastaveno na `false` | kdy byl řádek zapsán |
| `level` | vždy | úroveň logu |
| `message` | vždy | logovací zpráva, včetně případného stack trace, escapovaná |
| `client_id` | je znám identifikátor klienta pro požadavek | identifikátor, který klient poslal s požadavkem |
| `trace_id` | je povoleno trasování a je aktivní span | identifikátor trace, pro korelaci s distribuovaným trasováním |
| `duration_ms` | řádek patří k požadavku, jehož začátek je znám | milisekundy od začátku požadavku |

`duration_ms` je měřeno od okamžiku zahájení požadavku do okamžiku, kdy byl řádek zapsán. Na řádku, který
přístupový log zapíše po dokončení požadavku, je to celková doba trvání požadavku; na řádku zapsaném během
zpracování požadavku je to, jak daleko v požadavku byl řádek zapsán. Rozlišení je podle toho,
do jakého appenderu řádek šel — layout nevypisuje název loggeru, takže logovací agregátor, který slučuje aplikační
log a přístupový log do jednoho indexu, je nemůže rozlišit pouze podle polí.

Řádky, které nepatří k žádnému požadavku — údržba na pozadí, start a vypnutí — nenesou `duration_ms`.

<Note type="info">

<NoteTitle toggles="true">

##### Vytvoření vlastního layoutu
</NoteTitle>

Výše uvedený layout vypisuje záměrně malou sadu polí. Pokud potřebujete jiná, kontext požadavku je publikován do
[MDC SLF4J](https://www.slf4j.org/manual.html#mdc) a jakýkoli vlastní layout jej může číst. Tyto klíče jsou
naplněny pro vlákno zpracovávající požadavek a jsou přenášeny i do pracovních vláken, na kterých evitaDB požadavek zpracovává:

| MDC klíč | Význam |
|---|---|
| `clientId` | identifikátor, který klient poslal s požadavkem |
| `traceId` | identifikátor trace aktivního spanu |
| `clientIp` | IP adresa klienta |
| `clientUri` | URI požadavku, převzato z nastavené hlavičky forwarded-URI |
| `requestStart` | epochální milisekundy, kdy požadavek začal |

`requestStart` je textový a je třeba jej parsovat; odečtěte jej od timestampu události, která se renderuje, abyste získali
uplynulý čas, a výsledek omezte na nulu, protože oba jsou měření reálného času.

</Note>

## Readiness a liveness probe

Server evitaDB poskytuje endpointy pro Kubernetes [readiness a liveness probe](https://kubernetes.io/docs/tasks/configure-pod-container/configure-liveness-readiness-startup-probes/). Liveness probe je také 
ve výchozím nastavení nakonfigurována jako [healthcheck](https://docs.docker.com/reference/dockerfile/#healthcheck) v našem Docker image.
Healthcheck má startovací periodu pět minut, během které se nezapočítávají neúspěšné kontroly. Startovací perioda je
součástí image a nelze ji změnit pomocí environmentální proměnné – přepište ji při startu kontejneru pomocí
`docker run --health-start-period=10m ...` nebo pomocí `healthcheck.start_period` v Docker Compose.

<Note type="warning">

<NoteTitle toggles="false">

##### Pokud změníte port systémového API, nezapomeňte nastavit proměnnou prostředí `SYSTEM_API_PORT`
</NoteTitle>

Healthcheck v Docker image je nakonfigurován pro výchozí port systémového API, což je `5555`. Pokud port změníte,
healthcheck okamžitě nahlásí nezdravý kontejner, protože se nebude moci připojit k endpointu probe. Musíte zadat nový port
pomocí proměnné prostředí `SYSTEM_API_PORT` v Docker kontejneru.

</Note>

Obě probe jsou dostupné v `system` API a jsou přístupné na následujících endpointech:

### Readiness probe

```shell
curl -k "http://localhost:5555/system/readiness" \
     -H 'Content-Type: application/json'
```

Probe vrátí `200 OK`, pokud je server připraven přijímat provoz, jinak vrátí `503 Service Unavailable`.
Probe interně volá všechna povolená API přes HTTP volání na straně serveru, aby ověřila, zda jsou připravena obsluhovat provoz.

Po startu serveru probe také čeká na katalogy. Katalog přestane probe blokovat, když:

- je aktivní a každé povolené API, které obsluhuje katalogy (GraphQL a REST), jej dokončilo aktivovat,
- se jej nepodařilo načíst – je označen jako poškozený a důvod je zapsán do logu,
- je neaktivní nebo chybí, takže nemá být načten.

Aktivace katalogu má dvě části: načtení z disku a sestavení jeho GraphQL a REST API. Načítání není časově omezeno – velký katalog udrží probe na `503` tak dlouho, jak se načítá. Sestavení API je omezeno nastavením
[`readinessCatalogActivationTimeoutInMillis`](configure.md#konfigurace-observability) (výchozí je pět minut). Limit platí pro každý katalog zvlášť, od okamžiku, kdy se načte, takže při více katalozích se limity nesčítají: katalogy blokují probe maximálně tuto dobu po načtení posledního z nich.
API, které se nepodaří katalog aktivovat, nebo nestihne včas, je zalogováno jako chyba a přestane probe blokovat, takže server se vždy stane připraveným. Probe kontroluje katalogy pouze do chvíle, kdy jej žádný z nich neblokuje – poté už vytváření, aktivace, deaktivace nebo přejmenování katalogu výsledek probe neovlivní.
Stav serveru reportovaný gRPC API se řídí stejným pravidlem.

Ukázka odpovědi:

```json
{
  "status": "READY",
  "apis": {
	"rest": "ready",
	"system": "ready",
	"graphQL": "ready",
	"lab": "ready",
	"observability": "ready",
	"gRPC": "ready"
  }
}
```

Celkový stav může být jednou z následujících konstant:

<dl>
    <dt>STARTING</dt>
    <dd>Alespoň jedno API ještě není připraveno, nebo alespoň jeden katalog stále blokuje probe.</dd>
    <dt>READY</dt>
    <dd>Server je připraven obsluhovat provoz.</dd>
    <dt>STALLING</dt>
    <dd>Alespoň jedno API, které bylo připraveno, už připraveno není.</dd>
    <dt>SHUTDOWN</dt>
    <dd>Server se vypíná. Žádné z API není připraveno.</dd>
</dl>

Každé z povolených API má svůj vlastní stav, abyste mohli vidět, které konkrétní API není připraveno v případě stavu `STARTING`
nebo `STALLING`. Dokud probe čeká na katalogy, odpověď také obsahuje `catalogsPending` – počet katalogů, které jej stále blokují:

```json
{
  "status": "STARTING",
  "catalogsPending": 2,
  "apis": {
	"gRPC": "ready",
	"graphQL": "ready",
	"lab": "ready",
	"observability": "ready",
	"rest": "ready",
	"system": "ready"
  }
}
```

### Liveness probe

```shell
curl -k "http://localhost:5555/system/liveness" \
     -H 'Content-Type: application/json'
```

Pokud je server zdravý, probe vrátí `200 OK`. Jinak vrátí `503 Service Unavailable`.
Na rozdíl od readiness probe nečeká na aktivaci katalogů.
Ukázka odpovědi:

```json
{
  "status": "healthy",
  "problems": []
}
```

Pokud je server nezdravý, odpověď vypíše seznam problémů.

<dl>
    <dt>MEMORY_SHORTAGE</dt>
    <dd>Signalizováno, když spotřebovaná paměť nikdy neklesne pod 85 % maximální velikosti heapu a GC se alespoň jednou pokusí uvolnit old generation. To vede k opakovaným pokusům o náročné GC old generation a zátěži CPU hostitele.</dd>
    <dt>INPUT_QUEUES_OVERLOADED</dt>
    <dd>Signalizováno, když jsou vstupní fronty plné a server není schopen zpracovávat příchozí požadavky. Problém je hlášen, když je poměr odmítnutých úloh k přijatým >= 2. Tato vlajka je odstraněna, když poměr klesne pod stanovený práh, což signalizuje, že server je opět schopen zpracovávat požadavky.</dd>
    <dt>JAVA_INTERNAL_ERRORS</dt>
    <dd>Signalizováno při výskytu interních chyb Javy. Tyto chyby jsou obvykle způsobeny samotným serverem a nesouvisí s požadavky klienta. Java chyby signalizují fatální problémy uvnitř JVM.</dd>
    <dt>EXTERNAL_API_UNAVAILABLE</dt>
    <dd>Signalizováno, když readiness probe signalizuje, že alespoň jedno externí API, které je nakonfigurováno jako povolené, neodpovídá na interní HTTP kontrolní volání.</dd>
</dl>

## Metriky

Server evitaDB může publikovat [metriky](https://en.wikipedia.org/wiki/Observability_(software)#Metrics).
Jako populární řešení pro jejich zpřístupnění mimo aplikaci byla zvolena možnost použití [Prometheus](https://prometheus.io/).
evitaDB vystavuje scraping endpoint, na který aplikace v pravidelných intervalech publikuje nasbírané metriky, které lze následně vizualizovat v libovolném nástroji, například [Grafana](https://grafana.com/).

Prometheus nabízí 4 typy metrik, které lze z aplikací publikovat, více v oficiální [dokumentaci](https://prometheus.io/docs/concepts/metric_types/):

- Counter: kumulativní metrika, která reprezentuje monotónně rostoucí čítač, jehož hodnota může pouze růst nebo být při startu resetována na nulu.
- Gauge: reprezentuje jednu číselnou hodnotu, která může libovolně růst i klesat.
- Histogram: vzorkuje pozorování (obvykle např. dobu trvání požadavků nebo velikosti odpovědí) a počítá je do konfigurovatelných bucketů. Také poskytuje součet všech pozorovaných hodnot.
- Summary: Podobně jako histogram, summary vzorkuje pozorování (obvykle např. dobu trvání požadavků a velikosti odpovědí). Kromě celkového počtu pozorování a součtu všech hodnot počítá konfigurovatelné kvantily v klouzavém časovém okně.

Databázový server vystavuje dva typy metrik:

- Metriky týkající se JVM: umožňují vizualizovat důležité systémové informace, které nám mohou dát přehled např. o stavu JVM, jako je využití CPU a paměti databází, počet vláken nebo aktuální stav Garbage Collectoru.
- Interní metriky evitaDB: mají přímou vazbu na stav databáze, její data, indexy, rychlost zpracování dotazů atd.

### Nastavení Prometheus endpointu

Pro sběr metrik a jejich publikování na scrape endpoint není třeba dělat nic jiného, než mít v konfiguraci evitaDB povolené
API *observability* – toto je výchozí chování. Lze také nastavit cestu k YAML souboru, kterým lze omezit, jaké metriky se skutečně sbírají. Bez jeho specifikace (nebo s prázdným souborem)
jsou automaticky sbírány všechny metriky z obou skupin. Metriky jsou pak dostupné na URL: 
*http://[evita-server-name]:5555/observability/metrics*.

Níže je ukázka relevantní části konfiguračního souboru týkající se metrik.

```yaml
api:
  endpoints:
    observability:
      enabled: ${api.endpoints.observability.enabled:true}
      host: ${api.endpoints.observability.host:":5555"}
      exposeOn: ${api.endpoints.observability.exposeOn:"localhost:5555"}
      tlsMode: ${api.endpoints.observability.tlsMode:FORCE_NO_TLS}
      allowedEvents: !include ${api.endpoints.observability.allowedEvents:null}
```

Jak bylo zmíněno výše, lze z obou skupin metrik (systémové – JVM, interní – databázové) určit samostatné skupiny pro omezení sbíraných dat. U JVM kategorie (
více [zde](https://prometheus.github.io/client_java/instrumentation/jvm/)), lze publikované metriky omezit
výběrem názvů v YAML poli:

- `AllMetrics`
- `JvmThreadsMetrics`
- `JvmBufferPoolMetrics`
- `JvmClassLoadingMetrics`
- `JvmCompilationMetrics`
- `JvmGarbageCollectorMetrics`
- `JvmMemoryPoolAllocationMetrics`
- `JvmMemoryMetrics`
- `JvmRuntimeInfoMetric`
- `ProcessMetrics`

Z interní sekce metrik lze metriky také omezit pomocí *wildcard* vzoru ve spojení s Java package. Lze tedy zadat název balíčku, který obsahuje metriky, které chceme povolit, se sufixem ".*",
což povolí sběr všech událostí v této kategorii (balíčku). Je také možné určit jednotlivé metriky zadáním plného názvu jejich třídy (*package_path.class_name*).

Interní metriky jsou zdokumentovány v sekci [Reference metrik](#referenční-dokumentace).

### Exportování query labelů do Promethea

Query [labely](../query/header/label.md) jsou ve výchozím stavu viditelné pouze ve tracech, záznamech provozu a JFR událostech –
ne v Prometheu – protože hodnoty labelů jsou libovolná data dodaná klientem a často neomezená (viz
[poznámky o bezpečnosti kardinality labelů](../query/header/label.md#kardinalita-labelů-a-export-do-promethea)). Můžete povolit
export jednotlivých názvů labelů jako dimenze Promethea u query metrik tím, že je uvedete v konfiguraci `exportedQueryLabels`
(`job_name` a `rest_method` níže jsou pouze příklady – názvy jsou zcela na vás):

```yaml
api:
  endpoints:
    observability:
      enabled: ${api.endpoints.observability.enabled:true}
      host: ${api.endpoints.observability.host:":5555"}
      exposeOn: ${api.endpoints.observability.exposeOn:"localhost:5555"}
      tlsMode: ${api.endpoints.observability.tlsMode:FORCE_NO_TLS}
      exportedQueryLabels:
        - job_name
        - rest_method
```

evitaDB nerezervuje žádné názvy labelů – každý zadaný název je pouze porovnán s tím, jaké labely dotaz nese, a stává se dimenzí metriky pojmenovanou podle Prometheus-sanitizované podoby (znaky mimo `[a-zA-Z0-9_]` se změní na `_`). Dotaz, který nenese zadaný label, vykreslí tuto dimenzi jako `N/A`.

Na rozdíl od `allowedEvents` znamená nenastavené nebo prázdné `exportedQueryLabels`, že se *nic* neexportuje – toto je bezpečné výchozí nastavení,
protože neomezený label povýšený na dimenzi by způsobil explozi kardinality časových řad v Prometheu. Uvedení názvu zde je vaším výslovným potvrzením, že jeho hodnoty jsou omezené. Několik systémem automaticky připojovaných labelů s inherentně vysokou kardinalitou – `trace-id`, `client-id`, `ip-address` a `uri` – je rezervováno a nikdy je nelze exportovat;
server se nespustí s jasnou chybou, pokud se některý z nich (nebo dva názvy, které se sanitizují na stejnou dimenzi) objeví v seznamu.

Dvě další poznámky k exportovaným query labelům:
- Zadaný název, jehož sanitizovaná podoba koliduje s vestavěnou dimenzí metriky (pro query metriky
  `entityType` nebo `prefetched`), je odmítnut při registraci metrik krátce po startu – toto je zalogováno a
  inicializace sběru metrik selže, místo aby se přerušil start serveru jako v případě dvou výše uvedených kontrol konfigurace.
- Hodnoty se čtou z čárkou/rovnítkem odděleného pytle, proto se vyhněte čárkám (`,`) nebo rovnítkům (`=`) uvnitř hodnot
  exportovaných labelů; udržujte je omezené a jednoduché, jak vyžaduje bezpečnost jejich kardinality.

### JFR události

[JFR události](https://docs.oracle.com/javacomponents/jmc-5-4/jfr-runtime-guide/about.htm#JFRUH170) mohou být také
spojeny s metrikami, které slouží pro lokální diagnostiku Java aplikací a mohou poskytnout hlubší pohled na jejich fungování. Na rozdíl od metrik, které publikují různé typy dat (counter, gauge, ...), JFR (Java Flight Recorder) 
reaguje na vyvolání jakékoli z událostí cílených aktuálním záznamem. Obvykle je žádoucí
spustit streamovací záznam, který sbírá data o všech registrovaných událostech po dobu svého běhu, a lze jej uložit do souboru
po zastavení záznamu, pokud si to přejete. Pomocí JFR lze také zjistit, jak dlouho trvalo zpracování sledovaných událostí nebo
kolikrát byla každá událost během sledovaného času vyvolána. Tyto interní události, které v případě evitaDB
sdílí třídu s Prometheus metrikami, nesou pomocné informace (název katalogu, parametry dotazu atd.), které mohou pomoci
při řešení složitějších problémů a hledání výkonových úzkých míst. Mimo jiné jsou samozřejmě v souvislosti s těmito daty
ukládány i případné stack traces.

V evitaDB je tento koncept integrován do zmíněného Observability API (URL: */observability/*), na kterém
existují tyto endpointy pro ovládání JFR:

#### Kontrola, zda běží záznam

Protože může běžet pouze jeden záznam najednou, je nutné ověřit, zda je záznam aktuálně spuštěn.
To lze ověřit zavoláním následujícího endpointu:

```shell
curl -k "http://localhost:5555/observability/checkRecording" \
     -H 'Content-Type: application/json'
```

Odpověď bude prázdná, pokud není aktivní žádný JFR záznam. Pokud je aktivní záznam, odpověď
vrátí JSON objekt reprezentující úlohu:

```json
{
  "taskType": "JfrRecorderTask",
  "taskName": "JFR recording",
  "taskId": "e36303cd-9e20-4e51-8972-2b98c9945dd4",
  "catalogName": null,
  "issued": "2024-07-22T17:20:28.157+02:00",
  "started": "2024-07-22T17:20:28.16+02:00",
  "finished": null,
  "progress": 0,
  "settings": {
    "allowedEvents": [
      "io.evitadb.query",
      "MemoryAllocation"
    ],
    "maxSizeInBytes": null,
    "maxAgeInSeconds": null
  },
  "result": null,
  "publicExceptionMessage": null,
  "exceptionWithStackTrace": null
}
```

#### Výpis skupin událostí pro záznam

Pro spuštění záznamu JFR událostí musíte určit, které skupiny JFR událostí chcete do záznamu zahrnout.
Všechny dostupné skupiny událostí vypíšete zavoláním následujícího endpointu:

```shell
curl -k "http://localhost:5555/observability/getRecordingEventTypes" \
     -H 'Content-Type: application/json'
```

A získáte seznam všech dostupných skupin událostí:

```json
[
  {
    "id": "io.evitadb.cache",
    "name": "evitaDB - Formula cache",
    "description": "Formula result cache statistics and confirmed verification mismatches."
  },
  {
    "id": "io.evitadb.externalApi.graphql.instance",
    "name": "evitaDB - GraphQL API",
    "description": "evitaDB events relating to GraphQL API."
  },
  ... a další ...
]
```

Vlastnost `id` je identifikátor skupiny, který musíte zadat při spuštění záznamu. 
Ostatní vlastnosti pouze skupinu popisují.

#### Spuštění záznamu

Záznam se spouští zavoláním následujícího endpointu:

```shell
curl -k -X POST "http://localhost:5555/observability/startRecording" \
     -H 'Content-Type: application/json' \
     -d '{
           "allowedEvents": [
             "io.evitadb.query",
             "MemoryAllocation"
           ]
         }'
```

Vlastnost `allowedEvents` je pole ID skupin událostí, které chcete do záznamu zahrnout.

<Note type="info">

Najednou může běžet pouze jeden záznam. Pokud se pokusíte spustit nový záznam, když už jeden běží, 
server vrátí chybu.

</Note>

#### Zastavení záznamu

Záznam lze zastavit zavoláním následujícího endpointu:

```shell
curl -k -X POST "http://localhost:5555/observability/stopRecording" \
     -H 'Content-Type: application/json'
```

A získáte podobnou odpověď jako při kontrole, zda záznam běží:

```json
{
  "taskType": "JfrRecorderTask",
  "taskName": "JFR recording",
  "taskId": "e36303cd-9e20-4e51-8972-2b98c9945dd4",
  "catalogName": null,
  "issued": "2024-07-22T17:20:28.157+02:00",
  "started": "2024-07-22T17:20:28.16+02:00",
  "finished": "2024-07-22T17:28:00.729+02:00",
  "progress": 100,
  "settings": {
    "allowedEvents": [
      "io.evitadb.query",
      "MemoryAllocation"
    ],
    "maxSizeInBytes": null,
    "maxAgeInSeconds": null
  },
  "result": {
    "fileId": "45cee61c-a233-4c36-ad3c-fa2325434bf6",
    "name": "jfr_recording_2024-07-22T17-20-28.157316739-02-00.jfr",
    "description": "JFR recording started at 2024-07-22T17:20:28.157619773+02:00 with events: [io.evitadb.query, MemoryAllocation].",
    "contentType": "application/octet-stream",
    "totalSizeInBytes": 180281,
    "created": "2024-07-22T17:20:28.158+02:00",
    "origin": [
      "JfrRecorderTask"
    ]
  },
  "publicExceptionMessage": null,
  "exceptionWithStackTrace": null
}
```

Hlavní rozdíl je v tom, že výsledek úlohy JFR záznamu obsahuje soubor, který si můžete stáhnout ze serveru nebo
najít přímo ve složce exportu serveru. Soubor je automaticky odstraněn po uplynutí nastavené doby. Soubor
se musí vejít do exportního úložiště, jehož celková velikost je omezena nastavením `sizeLimitBytes` v
[file system](configure.md#konfigurace-exportu-do-souborového-systému) nebo [S3](configure.md#konfigurace-exportu-do-s3) exportní konfiguraci. Záznam, který by překročil limit, se zastaví hned po jeho překročení: nic neuloží a úloha
selže s chybou, která pojmenuje nastavení, které je třeba zvýšit.

<Note type="info">

Protože vzniklé JFR soubory jsou binární a tedy přímo nečitelné (JDK nabízí terminálový nástroj *JMC*,
ale ten není ideální z hlediska čitelnosti a orientace ve výstupu), plánujeme přidat vizualizér do evitaLab.

</Note>

## Trasování

Jako další nástroj pro podporu observability nabízí evitaDB podporu trasování, která je zde implementována
pomocí [OpenTelemetry](https://opentelemetry.io/).
Umožňuje sbírat užitečné informace o všech dotazech do databáze v rámci požadavku provedeného přes libovolné externí
API. Tato data jsou z databáze exportována pomocí
[OTLP exporteru](https://opentelemetry.io/docs/specs/otel/protocol/exporter/) a následně předávána
[OpenTelemetry collectoru](https://opentelemetry.io/docs/collector/). Ten může data třídit, redukovat a předávat
dalším aplikacím, které je mohou vizualizovat, například (nástroje jako [Grafana](https://grafana.com/)
s modulem [Tempo](https://grafana.com/oss/tempo/), [Jaeger](https://www.jaegertracing.io/), ...). Pro maximalizaci
efektu trasování je také možné použít tzv. distribuované trasování, kdy se v rámci publikovaných dat dotazu sbírají a předávají nejen data z evitaDB
týkající se provedených požadavků, ale také data z konzumních aplikací, které s databází komunikují přes API.

Publikované informace (`spans` pomocí jejich `spanId`) lze agregovat podle stejného `traceId`, kde span je
v terminologii [OpenTelemetry](https://opentelemetry.io/) jeden konkrétní zaznamenaný údaj z
libovolné aplikace s metadaty o jeho zpracování, jako je délka provádění dané akce a další vlastní atributy. `Span` může volitelně mít rodičovský span (`parent span`), který se stará o zpracování (
rozhodovací procesy o zachování či zahazování částí stromu `span`) a propagaci výsledných rozhodnutí z
rodičovských `span` na jejich potomky (`child spans`).

### Nastavení trasování v evitaDB

Stejně jako u metrik vyžaduje trasování povolené a nakonfigurované API *observability* v konfiguraci evitaDB a je ve výchozím stavu povoleno. Pro konfiguraci je třeba zadat URL
[OpenTelemetry collectoru](https://opentelemetry.io/docs/collector/) a také protokol (HTTP, GRPC), přes který budou data
odesílána.

```yaml
Observability:
  enabled: ${api.endpoints.observability.enabled:true}
  host: ${api.endpoints.observability.host:":5555"}
  exposeOn: ${api.endpoints.observability.exposeOn:"localhost:5555"}
  tlsMode: ${api.endpoints.observability.tlsMode:FORCE_NO_TLS}
  tracing:
    serviceName: ${api.endpoints.observability.tracing.serviceName:evitaDB}
    endpoint: ${api.endpoints.observability.tracing.endpoint:null}
    protocol: ${api.endpoints.observability.tracing.protocol:grpc}
```

<LS to="j,c">

Při použití driverů evitaDB je možné předat instanci [OpenTelemetry](https://opentelemetry.io/), která je
v konzumní aplikaci použita, do konfigurační třídy driveru. Tato instance může být v aplikaci pouze jedna
a protože drivery jsou pouze knihovny určené pro použití z aplikací, byla zvolena tato cesta místo
rekonfigurace endpointu [OpenTelemetry collectoru](https://opentelemetry.io/docs/collector/), což je v souladu
s přístupem ostatních autoinstrumentačních knihoven.

</LS>

### Propojení konzumních aplikací

[OpenTelemetry](https://opentelemetry.io/) nabízí oficiální knihovny (pro vybrané technologie s možností
autoinstrumentace v konzumních aplikacích) pro trasování relevantních částí, jako je HTTP komunikace nebo
databázové operace. Pro většinu aplikací využívajících implicitní podporu nebo doplňkové knihovny není třeba žádná další
konfigurace pro povolení trasování, včetně automatického předávání do dalších služeb. Výše zmíněný
automatizovaný přístup však omezuje možnosti přidání vlastních trace, pro které je třeba použít tracing SDK k ručnímu vytvoření a integraci s dalšími informacemi do stromu trace. Pro evitaDB zatím taková knihovna není, proto je nutné ručně nakonfigurovat [OpenTelemetry](https://opentelemetry.io/) včetně
zmíněného [OTLP exporteru](https://opentelemetry.io/docs/specs/otel/protocol/exporter/) a nastavit
[propagaci kontextu](https://opentelemetry.io/docs/concepts/context-propagation/) – pro podporované technologie najdete návod na oficiálním webu [OpenTelemetry](https://opentelemetry.io/).

Oficiální knihovny nabízejí metody `inject` a `extract`
na [Context](https://opentelemetry.io/docs/specs/otel/context/), které lze použít k nastavení (nebo extrakci) identifikátorů aktuálního kontextu do otevřeného spojení transportní vrstvy (HTTP, gRPC, ...). Tento přístup je úzce
integrován do [OpenTelemetry](https://opentelemetry.io/) a je kompatibilní napříč všemi podporovanými technologiemi,
kde je použití této knihovny velmi podobné a tedy není obtížné ji integrovat do více služeb.

Interně [OpenTelemetry](https://opentelemetry.io/) používá hodnotu `traceparent` pro propagaci kontextu napříč službami, která může vypadat 
například takto: `00-d4cda95b652f4a1592b449d5929fda1b-6e0c63257de34c92-01`.

Ta se skládá ze čtyř částí:

- **00:** reprezentuje verzi `TraceContext`, dnes je tato hodnota neměnná,
- **d4cda95b652f4a1592b449d5929fda1b:** `traceId`,
- **6e0c63257de34c92:** `spanId` – případně může reprezentovat `parent-span-id`,
- **01:** rozhodnutí o vzorkování, tedy zda má být tento span a jeho potomci publikováni (`01` znamená, že span bude
  publikován, `00` znamená, že nebude publikován).

Dostupné SDK poskytují možnosti získání aktuálního tracing kontextu obsahujícího `traceId` a `spanId` napříč
aplikací, často mají metody na třídě Context název `current` nebo `active`.

<LS to="r,g">

Pro propojení aplikací používajících REST a GraphQL API je třeba poslat HTTP hlavičku `traceparent` přes nějakou formu otevřeného
HTTP spojení do evitaDB. Zmíněné metody `inject` a `extract` vloží hodnotu `traceparent` do HTTP hlavičky (nebo ji z hlavičky extrahují z aktuálního kontextu).

</LS>

<LS to="j,c">

Pro propojení aplikací využívajících gRPC API je třeba poslat v metadatech zasílaných s dotazy přes gRPC kanál do
evitaDB. Naší doporučenou metodou je v tuto chvíli použití gRPC [Interceptoru](https://grpc.io/docs/guides/interceptors/).
Zmíněné metody `inject` a `extract` vloží hodnotu `traceparent` do gRPC Metadata (nebo ji extrahují z hlavičky aktuálního kontextu).

</LS>

<LS to="j">

evitaDB poskytuje dvě základní metody pro účely trasování na rozhraní `TracingContext`, které se používá jak
interně, tak z externích API. Tyto metody zahrnují:

- executeWithinBlock: vytvoří rodičovský `span`, který včetně všech dalších exportovaných trace uvnitř předané lambda
  funkce bude implicitně zalogován a odeslán do
  [OpenTelemetry collectoru](https://opentelemetry.io/docs/collector/),
- executeWithinBlockIfParentContextAvailable: metoda pro trasování, pokud je aktuálně otevřen rodičovský kontext (záměrně
  jsou tímto způsobem potlačeny některé interní trace, které nepocházejí z externích API).

</LS>

#### Zahrnutí `traceId` do logů

Identifikátory trace lze také použít ke skupinování aplikačních logovacích zpráv podle trace a span pro snadnější ladění
chyb, které nastaly během konkrétního požadavku. To je zajištěno pomocí podpory [MDC](https://www.slf4j.org/manual.html#mdc).
evitaDB předává identifikátory trace a span do MDC kontextu pod názvy `traceId` a `spanId`.

Konkrétní použití závisí na použité implementaci logovací fasády [SLF4J](https://www.slf4j.org/). Například
v [Logback](https://logback.qos.ch/index.html) lze použít vzory `%X{traceId}` a `%X{spanId}` v logovacím patternu:

```xml
<encoder>
	<pattern>%d{HH:mm:ss.SSS} %-5level %logger{10} C:%X{traceId} R:%X{spanId} - %msg%n</pattern>
</encoder>
```

## Záznam provozu

Kromě výše zmíněných nástrojů pro pozorovatelnost nabízí evitaDB také možnost zaznamenávat veškerý příchozí provoz 
na server. Tato funkce je užitečná pro ladění a vývoj, protože umožňuje přehrávat zaznamenaný provoz a podrobně analyzovat 
chování serveru. Funkce záznamu provozu je ve výchozím nastavení vypnuta a je nutné ji povolit v [konfiguraci](configure.md#konfigurace-záznamu-provozu) serveru.

Pro lokální vývoj se doporučují tato nastavení:

```yaml
  trafficRecording:
    enabled: true
    sourceQueryTracking: true      
    trafficFlushIntervalInMilliseconds: 0
```

Pro testovací/staging prostředí vynechte `trafficFlushIntervalInMilliseconds` a ponechte výchozí hodnotu. Pokud povolíte 
záznam provozu v produkci, zakažte `sourceQueryTracking`, protože obvykle nebudete potřebovat přístup ke zdrojovému kódu 
dotazu v produkci. V produkci pravděpodobně budete chtít nastavit míru vzorkování pomocí `trafficSamplingPercentage`.

Kromě přístupu na záložku `Active Traffic Recording` v evitaLab, kde můžete procházet všechny relace, dotazy, mutace a načítání entit, můžete také spustit úlohu pro export provozu, která uloží data o provozu do ZIP souboru a zpřístupní jej ke stažení. Tento soubor lze použít pro další analýzu nebo pro přehrání provozu na jiných instancích evitaDB. Soubor se musí vejít do exportního úložiště, jehož celková velikost je omezena nastavením `sizeLimitBytes` v [konfiguraci souborového systému](configure.md#konfigurace-exportu-do-souborového-systému) nebo 
[S3](configure.md#konfigurace-exportu-do-s3) exportu. Záznam, který by překročil tento limit, se zastaví okamžitě po jeho překročení: neuloží se nic a úloha skončí chybou, která pojmenuje nastavení, které je třeba navýšit. Totéž platí i pro export na vyžádání popsaný níže.

Zaznamenaný provoz lze procházet a filtrovat v evitaLab a jakýkoli dotaz lze snadno spustit v příslušném konzoli dotazů na aktuální datové sadě. Záznamy lze také filtrovat podle vlastních [štítků](../query/header/label.md#label), 
traceId nebo typů protokolů. Snadno tak můžete izolovat sady záznamů provozu, které souvisejí s jedním obchodním případem, například s jedním vykreslením stránky nebo jedním voláním API.

### Export záznamu provozu na vyžádání

Výše popsaná úloha exportu provozu *zahájí* nový záznam a průběžně jej ukládá do ZIP souboru. Pokud však potřebujete provoz, který je *již* uložen v mezipaměti — tedy aktuální okno, které server uchovává na disku bez ohledu na to, zda běží exportní úloha — použijte export na vyžádání. Ten pořídí konzistentní, jednorázový snímek aktuálního okna mezipaměti a zapíše jej do stažitelného ZIP souboru bez zahájení, zastavení nebo jiného přerušení živého záznamu.

Export se spouští přes gRPC API pro záznam provozu (`ExportTrafficRecording` na `GrpcEvitaTrafficRecordingService`), 
případně s volitelným zadáním cílové velikosti chunk-souboru v bajtech; uložené relace jsou rozděleny do několika souborů `traffic_recording_*.bin` 
přibližně této velikosti v rámci archivu. Výsledný ZIP soubor se získává stejně jako jakýkoli jiný exportní soubor serveru, 
prostřednictvím API pro stahování souborů (`ListFilesToFetch` pro jeho nalezení, `FetchFile` pro stažení), a je automaticky odstraněn 
ze složky exportů serveru po uplynutí nastavené doby uchování.

Každý `.bin` chunk obsahuje surové, doslovné záznamy relací, které lze přehrát na jiné instanci evitaDB. Archiv 
také obsahuje soubor `metadata.txt` shrnující běh; kromě časových a bajtových souhrnů sdílených se streamovaným exportem 
navíc export na vyžádání uvádí, kolik relací bylo `skipped` (vysunuto z mezipaměti nebo uzamčeno pro zápis živým rekordérem během pořizování snímku — takové relace jsou pouze započítány, nikdy částečně exportovány) a kolik relací obsahoval zmrazený `snapshot contained` celkem. Vygenerovaný soubor je označen původem exportní úlohy 
(`TrafficRecordingExportTask`, na rozdíl od streamovaného exportu `TrafficRecorderTask`), takže klient, který vypisuje soubory přes 
`ListFilesToFetch`, může snadno rozlišit exporty na vyžádání od streamovaných záznamů.

## Snímání změn dat (Change data capture)

Snímání změn dat umožňuje sledovat změny probíhající v databázi téměř v reálném čase. Můžete se přihlásit k odběru změn 
schématu katalogu nebo změn dat u entit v konkrétních katalozích. Můžete také sledovat nejvyšší úrovně mutací enginu, jako je vytvoření nebo odstranění katalogu. Funkce je podporována ve všech vašich API — včetně webových, 
jako jsou gRPC, REST a GraphQL. Více informací o této funkci najdete v kapitole [Snímání změn dat](../use/api/capture-changes.md).

## Referenční dokumentace

<MDInclude>[Události Java Flight Recorderu](/documentation/user/en/operate/reference/jfr-events.md)</MDInclude>

<MDInclude>[Metriky](/documentation/user/en/operate/reference/metrics.md)</MDInclude>