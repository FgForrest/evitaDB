---
title: Pozorovatelnost
perex: Nástroje pro pozorovatelnost v evitaDB jsou navrženy tak, aby vám pomohly monitorovat běžící instance evitaDB a zároveň optimalizovat vaši aplikaci během vývoje. Všechny monitorovací nástroje vycházejí z našich provozních zkušeností a vývoje projektů elektronického obchodu.
date: '17.1.2023'
author: Ing. Jan Novotný
proofreading: done
preferredLang: java
translated: 'true'
commit: '1caae07d834ffb048038dae546f90e8a1bb42f2b'
---
**Funkce se stále vyvíjejí**

Průběh vývoje můžete sledovat v [úloze č. 18](https://github.com/FgForrest/evitaDB/issues/18)
a [úloze č. 628](https://github.com/FgForrest/evitaDB/issues/628).

## Logování

evitaDB zapisuje aplikační i přístupové logy přes rozhraní [SLF4J](https://www.slf4j.org/). Ve výchozím nastavení
zapisuje jen aplikační zprávy. Přístupový log musíte [povolit v konfiguraci](#přístupový-log).

Výchozí konfiguraci Logbacku můžete nahradit vlastním souborem `logback.xml` podle
[dokumentace Logbacku](https://logback.qos.ch/manual/configuration.html#auto_configuration). Cestu k souboru
můžete například předat jako argument JVM `logback.configurationFile=/path/to/logback.xml`.

Výchozí konfiguraci Logbacku najdete v repozitáři na GitHubu:
<SourceClass>https://github.com/FgForrest/evitaDB/blob/dev/evita_server/src/main/resources/META-INF/logback.xml</SourceClass>

### Přístupový log

Pokud v [konfiguraci](configure.md#konfigurace-api) nastavíte `accessLog` na `true`, server bude přes
[SLF4J](https://www.slf4j.org/) zapisovat přístupové zprávy pro všechna API. Zapisuje je na úrovni `INFO`
a označuje je značkou `ACCESS_LOG`, podle které je můžete odlišit od běžných zpráv. Přístupové zprávy zapisuje
logger `com.linecorp.armeria.logging.access` (viz [dokumentace Armerie](https://armeria.dev/docs/server-access-log)).

### Nástroje pro Logback na serveru

Server evitaDB nabízí několik nástrojů, které usnadňují nastavení vlastního výstupu logů.

*Poznámka:* Tyto nástroje jsou k dispozici jen na serveru evitaDB, protože zbytek kódu evitaDB nezávisí
na konkrétní implementaci rozhraní [SLF4J](https://www.slf4j.org/). Pokud máte evitaDB vestavěnou v aplikaci,
můžete tyto nástroje použít jako vzor pro vlastní implementaci ve zvoleném frameworku.

#### Nástroje pro agregátory logů

Pokud logy evitaDB zpracovává agregátor, často se hodí zapisovat každou aplikační zprávu jako objekt JSON na jeden
řádek. Pro tento výstup máme připravený layout pro [Logback](https://logback.qos.ch/). Layout správně escapuje
i znaky nového řádku ve zprávách, například ve výpisech zásobníku.

Layout `io.evitadb.server.log.AppLogJsonLayout` pro aplikační zprávy můžete nastavit takto:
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

`duration_ms` udává čas od začátku požadavku do zápisu řádku. V přístupovém logu, který zapíše řádek po dokončení
požadavku, jde o celkovou dobu trvání. U řádku zapsaného během zpracování jde o dobu, která do zápisu uplynula.
Oba druhy řádků rozlišíte podle appenderu, do kterého míří. Layout nevypisuje název loggeru, takže pokud agregátor
sloučí aplikační a přístupové logy do jednoho indexu, podle samotných polí je nerozliší.

Řádky mimo požadavky, například při údržbě na pozadí, startu nebo vypnutí, pole `duration_ms` neobsahují.

<Note type="info">

<NoteTitle toggles="true">

##### Vytvoření vlastního layoutu
</NoteTitle>

Výše uvedený layout vypisuje záměrně jen několik polí. Pokud potřebujete další, můžete ve vlastním layoutu číst
kontext požadavku z [MDC v SLF4J](https://www.slf4j.org/manual.html#mdc). Následující klíče mají hodnoty ve vlákně,
které obsluhuje požadavek, a přenášejí se i do pracovních vláken, ve kterých evitaDB požadavek zpracovává:

| MDC klíč | Význam |
|---|---|
| `clientId` | identifikátor, který klient poslal s požadavkem |
| `traceId` | identifikátor trace aktivního spanu |
| `clientIp` | IP adresa klienta |
| `clientUri` | URI požadavku, převzato z nastavené hlavičky forwarded-URI |
| `requestStart` | epochální milisekundy, kdy požadavek začal |

`requestStart` nejprve převeďte z textu na číslo. Uplynulou dobu získáte odečtením této hodnoty od časového
razítka právě zapisované události. Obě hodnoty pocházejí ze systémových hodin, takže záporný výsledek nahraďte nulou.

</Note>

## Sondy připravenosti a živosti

Server evitaDB poskytuje endpointy pro [sondy připravenosti a živosti](https://kubernetes.io/docs/tasks/configure-pod-container/configure-liveness-readiness-startup-probes/)
v Kubernetes. V našem Docker image slouží sonda živosti standardně také jako [healthcheck](https://docs.docker.com/reference/dockerfile/#healthcheck).
Během prvních pěti minut se neúspěšné kontroly nepočítají. Tuto dobu určuje image a proměnnou prostředí ji nezměníte.
Při spuštění kontejneru ji můžete přepsat pomocí
`docker run --health-start-period=10m ...` nebo pomocí `healthcheck.start_period` v Docker Compose.

<Note type="warning">

<NoteTitle toggles="false">

##### Pokud změníte port systémového API, nezapomeňte nastavit proměnnou prostředí `SYSTEM_API_PORT`
</NoteTitle>

Healthcheck v Docker image používá výchozí port systémového API `5555`. Pokud port změníte a healthcheck se na
endpoint sondy nedostane, hned nahlásí problém s kontejnerem. Nový port zadejte v proměnné prostředí
`SYSTEM_API_PORT` kontejneru.

</Note>

Obě sondy mají vlastní endpoint v API `system`:

### Sonda připravenosti

```shell
curl -k "http://localhost:5555/system/readiness" \
     -H 'Content-Type: application/json'
```

Pokud je server připraven přijímat požadavky, sonda vrátí `200 OK`, jinak vrátí `503 Service Unavailable`.
Připravenost jednotlivých povolených API ověřuje interními požadavky HTTP na serveru.

Po startu serveru sonda čeká také na katalogy. Na katalog přestane čekat, když:

- je aktivní a každé povolené API, které obsluhuje katalogy (GraphQL a REST), dokončilo jeho aktivaci,
- ho server nedokáže načíst, označí ho za poškozený a zapíše příčinu do logu,
- je neaktivní nebo chybí, takže ho server nemá načítat.

Při aktivaci se katalog nejdřív načte z disku a pak se sestaví jeho GraphQL a REST API. Načítání nemá časový limit.
Sonda proto vrací `503` po celou dobu načítání velkého katalogu. Čas na sestavení API omezuje nastavení
[`readinessCatalogActivationTimeoutInMillis`](configure.md#konfigurace-observability), standardně na pět minut.
Limit běží pro každý katalog zvlášť od jeho načtení, takže se limity nesčítají. Po načtení posledního katalogu
čeká sonda na katalogy nejvýše po dobu nastaveného limitu. Pokud některé API katalog neaktivuje nebo překročí
limit, server zapíše chybu do logu a sonda na toto API přestane čekat. Chyba aktivace tedy serveru nezabrání přejít
do stavu připravenosti. Jakmile sonda přestane čekat na všechny katalogy, už je nekontroluje.
Pozdější vytvoření, aktivace, deaktivace nebo přejmenování katalogu tedy její výsledek nezmění.
Stejné pravidlo platí pro stav serveru, který vrací gRPC API.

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
    <dd>Alespoň jedno API ještě není připravené nebo sonda stále čeká na některý katalog.</dd>
    <dt>READY</dt>
    <dd>Server je připraven obsluhovat provoz.</dd>
    <dt>STALLING</dt>
    <dd>Alespoň jedno API, které bylo připraveno, už připraveno není.</dd>
    <dt>SHUTDOWN</dt>
    <dd>Server se vypíná. Žádné z API není připraveno.</dd>
</dl>

Odpověď uvádí stav každého povoleného API. Při stavu `STARTING` nebo `STALLING` tak zjistíte, které API není
připravené. Dokud sonda čeká na katalogy, pole `catalogsPending` v odpovědi udává, na kolik katalogů ještě čeká:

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

### Sonda živosti

```shell
curl -k "http://localhost:5555/system/liveness" \
     -H 'Content-Type: application/json'
```

Pokud je server v pořádku, sonda vrátí `200 OK`. Jinak vrátí `503 Service Unavailable`.
Sonda živosti na aktivaci katalogů nečeká.
Ukázka odpovědi:

```json
{
  "status": "healthy",
  "problems": []
}
```

Pokud sonda zjistí problémy, vypíše je v odpovědi.

<dl>
    <dt>MEMORY_SHORTAGE</dt>
    <dd>Využitá paměť neklesá pod 85 % maximální velikosti heapu a garbage collector se alespoň jednou pokusil
    uvolnit paměť ve staré generaci. To vede k opakovaným náročným pokusům o úklid staré generace a zatěžuje
    procesory hostitele.</dd>
    <dt>INPUT_QUEUES_OVERLOADED</dt>
    <dd>Vstupní fronty jsou plné a server nedokáže zpracovávat příchozí požadavky. Stav se hlásí, když poměr
    odmítnutých úloh k přijatým dosáhne alespoň 2. Po poklesu pod tuto hranici příznak zmizí, protože server
    opět zvládá příchozí požadavky.</dd>
    <dt>JAVA_INTERNAL_ERRORS</dt>
    <dd>Došlo k interním chybám Javy, které signalizují závažné problémy uvnitř JVM. Obvykle vznikají na serveru
    a nesouvisejí s požadavky klienta.</dd>
    <dt>EXTERNAL_API_UNAVAILABLE</dt>
    <dd>Sonda připravenosti zjistila, že alespoň jedno povolené externí API neodpovídá na interní kontrolní
    požadavek HTTP.</dd>
</dl>

## Metriky

Server evitaDB může publikovat [metriky](https://en.wikipedia.org/wiki/Observability_(software)#Metrics).
Mimo aplikaci jsou metriky dostupné přes běžně používaný systém [Prometheus](https://prometheus.io/). evitaDB má
endpoint, na kterém pravidelně zpřístupňuje nasbírané metriky. Zobrazit je můžete například v nástroji [Grafana](https://grafana.com/).

Prometheus nabízí čtyři typy metrik, které mohou aplikace publikovat. Podrobnosti najdete v oficiální
[dokumentaci](https://prometheus.io/docs/concepts/metric_types/).

- Counter je kumulativní čítač, jehož hodnota může jen růst. Při startu se může vynulovat.
- Gauge udává jednu číselnou hodnotu, která může růst i klesat.
- Histogram sleduje naměřené hodnoty, například dobu trvání požadavků nebo velikost odpovědí. Počítá je
  v nastavitelných bucketech a uvádí i součet všech hodnot.
- Summary podobně jako histogram sleduje naměřené hodnoty. Kromě jejich celkového počtu a součtu počítá
  nastavitelné kvantily v klouzavém časovém okně.

Databázový server zpřístupňuje dvě skupiny metrik:

- Metriky JVM ukazují například, kolik procesorového času, paměti a vláken databáze využívá a v jakém stavu
  je garbage collector.
- Interní metriky evitaDB popisují stav databáze, její data, indexy nebo rychlost zpracování dotazů.

### Nastavení endpointu pro Prometheus

Ke sběru a zpřístupnění metrik na endpointu stačí povolené API *observability*, které je ve výchozí konfiguraci
evitaDB zapnuté. Sběr můžete omezit zadáním cesty k souboru YAML. Pokud soubor nezadáte nebo ho necháte prázdný,
evitaDB sbírá všechny metriky z obou skupin. Metriky pak najdete na adrese
*http://[evita-server-name]:5555/observability/metrics*.

Ukázka obsahuje část konfigurace potřebnou pro metriky.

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

Sběr můžete omezit výběrem podskupin systémových i interních databázových metrik. U
[metrik JVM](https://prometheus.github.io/client_java/instrumentation/jvm/) stačí uvést vybrané názvy v poli YAML:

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

U interních metrik můžete použít název balíčku Javy se zástupnou příponou „.*“. Tím zapnete sběr všech metrik
v daném balíčku. Jednotlivé metriky můžete vybrat pomocí plně kvalifikovaného názvu jejich tříd (*package_path.class_name*).

Interní metriky popisuje [referenční dokumentace](#referenční-dokumentace).

### Export štítků dotazů do Promethea

[Štítky](../query/header/label.md) dotazů jsou standardně vidět jen ve stopách, v záznamech provozu a v událostech
JFR. Klient totiž může posílat libovolné hodnoty štítků, často bez omezení jejich počtu (viz
[poznámky ke kardinalitě štítků](../query/header/label.md#kardinalita-štítků-a-export-do-promethea)). Pokud chcete
některé štítky zpřístupnit jako dimenze metrik dotazů v Prometheu, uveďte jejich názvy v nastavení
`exportedQueryLabels`. Názvy `job_name` a `rest_method` v ukázce jsou jen příklady:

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

Názvy vlastních štítků si můžete zvolit. evitaDB hledá každý nastavený název mezi štítky dotazu a vytvoří dimenzi
metriky s názvem upraveným pro Prometheus (znaky mimo `[a-zA-Z0-9_]` nahradí znakem `_`). Pokud dotaz daný
štítek nemá, použije pro tuto dimenzi hodnotu `N/A`.

U `exportedQueryLabels` se prázdný nebo nezadaný seznam chová jinak než u `allowedEvents`. Neexportuje se žádný
štítek. Tím se předchází prudkému růstu počtu časových řad v Prometheu, k němuž by vedl export štítku s neomezeným
počtem hodnot. Uvedením názvu výslovně potvrzujete, že počet jeho hodnot je omezený. Systém automaticky přidává
vyhrazené štítky `trace-id`, `client-id`, `ip-address` a `uri`, které mají vysokou kardinalitu a nelze je
exportovat. Pokud seznam obsahuje některý z nich nebo dva názvy, které po úpravě vedou ke stejné dimenzi, server
při startu skončí s chybou, která uvede příčinu.

Při exportu štítků platí ještě dvě pravidla:
- Pokud se upravený název shoduje s vestavěnou dimenzí metriky (u metrik dotazů `entityType` nebo `prefetched`),
  server ho odmítne při registraci metrik krátce po startu. Chybu zapíše do logu a sběr metrik se nespustí.
  Server přitom zůstane v provozu.
- Hodnoty se čtou ze seznamu dvojic klíč a hodnota oddělených čárkami a rovnítky. Čárky (`,`) ani rovnítka (`=`)
  proto v hodnotách exportovaných štítků nepoužívejte. Hodnoty udržujte jednoduché a jejich počet omezený.

### Události JFR

[Události JFR](https://docs.oracle.com/javacomponents/jmc-5-4/jfr-runtime-guide/about.htm#JFRUH170) lze propojit s
metrikami. Události slouží k místní diagnostice aplikací v Javě a umožňují podrobněji zkoumat jejich chování.
Metriky publikují různé typy hodnot (counter, gauge apod.), zatímco JFR (Java Flight Recorder) reaguje na každý
výskyt události zahrnuté do záznamu. Obvykle spustíte průběžný záznam, který za běhu sbírá data o všech
registrovaných událostech. Po zastavení ho můžete uložit do souboru. V JFR zjistíte například dobu zpracování
sledovaných událostí nebo počet jejich výskytů. Interní události v evitaDB sdílejí třídu s metrikami pro Prometheus
a nesou údaje jako název katalogu nebo parametry dotazu. Ty pomáhají při řešení složitějších problémů a hledání
míst, která zpomalují aplikaci. Spolu s těmito údaji se ukládají i případné výpisy zásobníku.

V evitaDB můžete JFR ovládat přes následující endpointy API *observability* na adrese */observability/*.

#### Kontrola, zda běží záznam

Současně může běžet jen jeden záznam. Jestli už nějaký běží, zjistíte voláním tohoto endpointu:

```shell
curl -k "http://localhost:5555/observability/checkRecording" \
     -H 'Content-Type: application/json'
```

Pokud žádný záznam JFR neběží, dostanete prázdnou odpověď. Jinak dostanete objekt JSON s údaji o úloze:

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

Při spuštění záznamu JFR musíte určit, které skupiny událostí chcete zaznamenávat.
Všechny dostupné skupiny událostí vypíšete zavoláním následujícího endpointu:

```shell
curl -k "http://localhost:5555/observability/getRecordingEventTypes" \
     -H 'Content-Type: application/json'
```

Odpověď obsahuje seznam všech dostupných skupin událostí:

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

Vlastnost `id` obsahuje identifikátor skupiny, který zadáte při spuštění záznamu.
Ostatní vlastnosti pouze skupinu popisují.

#### Spuštění záznamu

Záznam spustíte voláním následujícího endpointu:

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

Záznam zastavíte voláním následujícího endpointu:

```shell
curl -k -X POST "http://localhost:5555/observability/stopRecording" \
     -H 'Content-Type: application/json'
```

Odpověď se podobá odpovědi při kontrole, zda záznam běží:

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

Výsledek úlohy obsahuje soubor se záznamem JFR. Můžete si ho stáhnout ze serveru nebo ho najít přímo ve složce
exportů. Po nastavené době ho server automaticky odstraní. Soubor se musí vejít do úložiště exportů, jehož
celkovou velikost omezuje nastavení `sizeLimitBytes` v konfiguraci exportu do
[souborového systému](configure.md#konfigurace-exportu-do-souborového-systému) nebo
[S3](configure.md#konfigurace-exportu-do-s3). Jakmile záznam překročí limit, zastaví se. Úloha nic neuloží a vrátí
chybu, která uvede, jaké nastavení je třeba zvýšit.

<Note type="info">

Soubory JFR jsou binární a nelze je číst přímo. Výstup terminálového nástroje `jfr`, který nabízí JDK, není
moc přehledný. Do evitaLab proto plánujeme přidat vizualizaci záznamů JFR.

</Note>

## Trasování

Pro trasování používá evitaDB [OpenTelemetry](https://opentelemetry.io/). U každého požadavku přes externí API
lze zaznamenat údaje o všech databázových dotazech, které při jeho zpracování proběhly. Databáze je přes
[exportér OTLP](https://opentelemetry.io/docs/specs/otel/protocol/exporter/) posílá do
[kolektoru OpenTelemetry](https://opentelemetry.io/docs/collector/). Ten je může roztřídit, omezit a předat dál,
například k vizualizaci v nástroji [Grafana](https://grafana.com/) s modulem [Tempo](https://grafana.com/oss/tempo/)
nebo v nástroji [Jaeger](https://www.jaegertracing.io/). Při distribuovaném trasování můžete údaje o požadavku
z evitaDB doplnit údaji z aplikací, které s databází komunikují přes API.

Publikované záznamy (`spans`) mají vlastní `spanId` a můžete je seskupit podle společného `traceId`. Span je v
terminologii [OpenTelemetry](https://opentelemetry.io/) záznam o jedné operaci v aplikaci. Nese metadata o jejím
provedení, například dobu trvání nebo vlastní atributy. `Span` může mít nadřazený span (`parent span`).
Rozhodnutí o zachování či zahození částí stromu `span` se předává z nadřazených záznamů (`spans`) na jejich
potomky (`child spans`).

### Nastavení trasování v evitaDB

Stejně jako metriky využívá trasování API *observability*, které je ve výchozím nastavení povolené. Pro trasování
zadejte URL [kolektoru OpenTelemetry](https://opentelemetry.io/docs/collector/) a protokol, kterým mu bude
evitaDB posílat data (HTTP nebo gRPC).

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

Při použití ovladačů evitaDB můžete do konfigurace ovladače předat instanci
[OpenTelemetry](https://opentelemetry.io/), kterou už používá vaše aplikace. V aplikaci může být jen jedna taková
instance. Ovladače jsou knihovny určené pro použití v aplikacích, proto převezmou jejich instanci i s nastavením
endpointu [kolektoru OpenTelemetry](https://opentelemetry.io/docs/collector/), podobně jako jiné knihovny pro
automatickou instrumentaci.

</LS>

### Zapojení klientských aplikací do trasování

[OpenTelemetry](https://opentelemetry.io/) nabízí pro vybrané technologie oficiální knihovny pro automatickou
instrumentaci v klientských aplikacích. Umí trasovat například komunikaci přes HTTP a databázové operace.
Většina aplikací s vestavěnou podporou nebo doplňkovou knihovnou může trasovat požadavky a automaticky předávat
kontext dalším službám bez další konfigurace. Pokud chcete přidat vlastní záznamy, musíte je vytvořit pomocí SDK
pro trasování a ručně je s doplňujícími údaji zařadit do stromu. Pro evitaDB zatím knihovna pro automatickou
instrumentaci není. Nakonfigurujte proto ručně [OpenTelemetry](https://opentelemetry.io/) včetně
[exportéru OTLP](https://opentelemetry.io/docs/specs/otel/protocol/exporter/) a nastavte
[předávání kontextu](https://opentelemetry.io/docs/concepts/context-propagation/). Návody pro podporované technologie
najdete na webu [OpenTelemetry](https://opentelemetry.io/).

Oficiální knihovny nabízejí metody `inject` a `extract` pro práci s
[Context](https://opentelemetry.io/docs/specs/otel/context/). Těmito metodami můžete předat identifikátory aktuálního
kontextu přes otevřené spojení (HTTP, gRPC apod.) nebo je z něj načíst. [OpenTelemetry](https://opentelemetry.io/)
používá tento postup ve všech podporovaných technologiích, takže ho snadno zapojíte do více služeb.

[OpenTelemetry](https://opentelemetry.io/) si mezi službami předává kontext pomocí hodnoty `traceparent`, například
`00-d4cda95b652f4a1592b449d5929fda1b-6e0c63257de34c92-01`.

Ta se skládá ze čtyř částí:

- **00:** verze `TraceContext`, v současnosti pevná hodnota,
- **d4cda95b652f4a1592b449d5929fda1b:** `traceId`,
- **6e0c63257de34c92:** `spanId`, případně `parent-span-id`,
- **01:** rozhodnutí o vzorkování, tedy zda má být tento span a jeho potomci publikováni (`01` znamená, že span bude
  publikován, `00` znamená, že nebude publikován).

Dostupné sady SDK umožňují získat aktuální kontext trasování s hodnotami `traceId` a `spanId` v celé aplikaci.
Příslušné metody třídy Context se často jmenují `current` nebo `active`.

<LS to="r,g">

Aplikace používající REST nebo GraphQL API posílají do evitaDB hlavičku HTTP `traceparent`. Metoda `inject` zapíše
hodnotu `traceparent` z aktuálního kontextu do hlavičky, metoda `extract` ji z hlavičky načte.

</LS>

<LS to="j,c">

Aplikace používající gRPC API předávají kontext v metadatech dotazů posílaných po kanálu gRPC do evitaDB.
Doporučujeme k tomu použít [interceptor gRPC](https://grpc.io/docs/guides/interceptors/). Metoda `inject` zapíše
hodnotu `traceparent` do metadat gRPC a metoda `extract` ji z nich načte.

</LS>

<LS to="j">

Rozhraní `TracingContext`, které evitaDB používá interně i v externích API, má dvě základní metody pro trasování:

- executeWithinBlock vytvoří nadřazený `span`. Ten se spolu s dalšími exportovanými záznamy z předané funkce
  lambda automaticky zaznamená a odešle do [kolektoru OpenTelemetry](https://opentelemetry.io/docs/collector/).
- executeWithinBlockIfParentContextAvailable trasuje pouze v otevřeném nadřazeném kontextu. Tím se záměrně vynechají
  některé interní záznamy, které nevznikly v externích API.

</LS>

#### Zahrnutí `traceId` do logů

Při ladění konkrétního požadavku můžete pomocí identifikátorů seskupovat zprávy aplikačního logu podle stop a spanů.
evitaDB předává oba identifikátory do kontextu [MDC](https://www.slf4j.org/manual.html#mdc) pod názvy
`traceId` a `spanId`.

Způsob zápisu závisí na implementaci rozhraní [SLF4J](https://www.slf4j.org/). Například v
[Logbacku](https://logback.qos.ch/index.html) můžete do vzoru logu přidat `%X{traceId}` a `%X{spanId}`:

```xml
<encoder>
	<pattern>%d{HH:mm:ss.SSS} %-5level %logger{10} C:%X{traceId} R:%X{spanId} - %msg%n</pattern>
</encoder>
```

## Záznam provozu

evitaDB může zaznamenávat veškerý provoz, který přichází na server. Při vývoji a ladění můžete záznam přehrát
a podrobně prozkoumat chování serveru. Záznam provozu je ve výchozím nastavení vypnutý. Zapnout ho můžete v
[konfiguraci serveru](configure.md#konfigurace-záznamu-provozu).

Pro lokální vývoj se doporučují tato nastavení:

```yaml
  trafficRecording:
    enabled: true
    sourceQueryTracking: true      
    trafficFlushIntervalInMilliseconds: 0
```

V testovacím a předprodukčním prostředí ponechte výchozí hodnotu a `trafficFlushIntervalInMilliseconds` neuvádějte.
Pokud zapnete záznam provozu v produkci, vypněte `sourceQueryTracking`. V produkci obvykle nepotřebujete původní
text dotazu. Četnost vzorkování tam můžete nastavit pomocí `trafficSamplingPercentage`.

Na záložce `Active Traffic Recording` v evitaLab můžete procházet všechny relace, dotazy, mutace i načítání entit.
Můžete také spustit úlohu, která záznam provozu uloží do archivu ZIP a nabídne ho ke stažení. Soubor můžete dál
analyzovat nebo záznam přehrát na jiné instanci evitaDB. Soubor se musí vejít do úložiště exportů, jehož celkovou
velikost omezuje nastavení `sizeLimitBytes` v konfiguraci exportu do
[souborového systému](configure.md#konfigurace-exportu-do-souborového-systému) nebo
[S3](configure.md#konfigurace-exportu-do-s3). Při překročení limitu se záznam okamžitě zastaví. Úloha nic neuloží
a skončí chybou, která uvede, jaké nastavení je třeba zvýšit. Totéž platí pro export na vyžádání.

V evitaLab můžete zaznamenaný provoz procházet a filtrovat. Každý dotaz můžete znovu spustit nad aktuálními daty
v příslušné konzoli. Záznamy můžete filtrovat i podle vlastních [štítků](../query/header/label.md#label),
identifikátoru stopy nebo typu protokolu. Snadno tak vyberete záznamy, které patří k jedné operaci, například
k vykreslení stránky nebo k jednomu volání API.

### Export záznamu provozu na vyžádání

Výše popsaná úloha *spustí* nový záznam provozu a průběžně ho zapisuje do archivu ZIP. Pokud potřebujete provoz,
který už server uložil do vyrovnávací paměti na disku, použijte export na vyžádání. Server tam uchovává záznamy
za poslední období bez ohledu na běh exportní úlohy. Export na vyžádání pořídí jednorázový konzistentní snapshot
aktuálního obsahu vyrovnávací paměti a uloží ho do archivu ZIP ke stažení, aniž by spouštěl, zastavoval nebo
jinak přerušoval probíhající záznam.

Export spustíte přes gRPC API pro záznam provozu (`ExportTrafficRecording` služby `GrpcEvitaTrafficRecordingService`).
Volitelně můžete zadat cílovou velikost dílčích souborů v bajtech. Uložené relace se v archivu rozdělí do několika
souborů `traffic_recording_*.bin` přibližně této velikosti. Výsledný archiv získáte stejně jako ostatní exporty
serveru přes API pro stahování souborů (`ListFilesToFetch` pro nalezení, `FetchFile` pro stažení). Po nastavené
době uchování server soubor ze složky exportů automaticky odstraní.

Každý dílčí soubor `.bin` obsahuje původní záznamy relací, které lze přehrát na jiné instanci evitaDB. Soubor
`metadata.txt` v archivu shrnuje průběh exportu. Kromě časových údajů a počtů bajtů, které uvádí i průběžný záznam,
obsahuje počet přeskočených relací (`skipped`) a celkový počet relací ve snapshotu (`snapshot contained`).
K přeskočení dojde, pokud se relace během čtení snapshotu vyřadí z vyrovnávací paměti nebo si ji běžící záznam
uzamkne pro zápis. Taková relace se pouze započte a do archivu se vůbec nezapíše. Soubor nese údaj o původu
(`TrafficRecordingExportTask` pro export na vyžádání a `TrafficRecorderTask` pro průběžný záznam), podle kterého
může klient výsledky v `ListFilesToFetch` rozlišit.

## Snímání změn dat (Change data capture)

Snímání změn dat umožňuje sledovat změny v databázi téměř v reálném čase. Můžete odebírat změny schématu katalogu
nebo změny dat entit v konkrétních katalozích. Sledovat můžete i mutace na úrovni databázového stroje, například
vytvoření nebo odstranění katalogu. Funkce je dostupná ve všech API včetně gRPC, REST a GraphQL. Podrobnosti najdete
v kapitole [Snímání změn dat](../use/api/capture-changes.md).

## Referenční dokumentace

<MDInclude>[Události Java Flight Recorderu](/documentation/user/en/operate/reference/jfr-events.md)</MDInclude>

<MDInclude>[Metriky](/documentation/user/en/operate/reference/metrics.md)</MDInclude>