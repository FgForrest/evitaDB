---
translated: 'true'
commit: '5d3e6c74d0eddd9cd8fa1c2ed9f71f5dd2be8588'
---
### Události Java Flight Recorder (JFR)

#### API

<dl>
  <dt><SourceClass>evita_external_api/evita_external_api_core/src/main/java/io/evitadb/externalApi/event/Http2GoAwayEvent.java</SourceClass> Ukončení spojení HTTP/2 rámcem GOAWAY</dt>
  <dd>Událost nastane, když spojení HTTP/2 ukončí chybový rámec GOAWAY, který server buď odešle, nebo přijme od protistrany.</dd>
  <dt><SourceClass>evita_external_api/evita_external_api_core/src/main/java/io/evitadb/externalApi/event/Http2RstFloodEvent.java</SourceClass> Záplava rámců RST_STREAM ve spojení HTTP/2</dt>
  <dd>Událost nastane, když v jediném spojení HTTP/2 překročí počet rámců RST_STREAM (zrušených požadavků) odeslaných v jednom časovém okně práh pro hlášení.</dd>
  <dt><SourceClass>evita_external_api/evita_external_api_core/src/main/java/io/evitadb/externalApi/event/ReadinessEvent.java</SourceClass> Readiness probe</dt>
  <dd>Událost nastane, když kontrolu připravenosti spustí klient nebo server.</dd>
  <dt><SourceClass>evita_external_api/evita_external_api_core/src/main/java/io/evitadb/externalApi/event/RequestEvent.java</SourceClass> Požadavek</dt>
  <dd>Událost nastane po dokončení požadavku a zaznamená počty úspěchů a chyb, časy a velikosti přenesených dat.</dd>
</dl>

#### API / GraphQL / Instance / Schéma

<dl>
  <dt><SourceClass>evita_external_api/evita_external_api_graphql/src/main/java/io/evitadb/externalApi/graphql/metric/event/instance/BuiltEvent.java</SourceClass> Vytvoření instance GraphQL</dt>
  <dd>Událost nastane při vytvoření instance GraphQL.</dd>
</dl>

#### API / gRPC

<dl>
  <dt><SourceClass>evita_external_api/evita_external_api_grpc/server/src/main/java/io/evitadb/externalApi/grpc/metric/event/EvitaProcedureCalledEvent.java</SourceClass> Volání procedury gRPC evitaDB</dt>
  <dd>Událost nastane při volání procedury gRPC evitaDB.</dd>
  <dt><SourceClass>evita_external_api/evita_external_api_grpc/server/src/main/java/io/evitadb/externalApi/grpc/metric/event/SessionProcedureCalledEvent.java</SourceClass> Volání procedury gRPC pro relaci</dt>
  <dd>Událost nastane při volání procedury gRPC pro relaci.</dd>
</dl>

#### CDC

<dl>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/cdc/ChangeCatalogCaptureStatisticsEvent.java</SourceClass> Celkové statistiky CDC katalogu</dt>
  <dd>Událost v pravidelných intervalech zaznamenává základní statistiky CDC.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/cdc/ChangeCatalogCaptureStatisticsPerAreaEvent.java</SourceClass> Statistiky CDC katalogu podle oblasti</dt>
  <dd>Událost v pravidelných intervalech zaznamenává základní statistiky CDC podle oblasti.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/cdc/ChangeCatalogCaptureStatisticsPerEntityTypeEvent.java</SourceClass> Statistiky CDC katalogu podle typu entity</dt>
  <dd>Událost v pravidelných intervalech zaznamenává základní statistiky CDC podle typu entity.</dd>
</dl>

#### ExternalAPI / GraphQL / Požadavek

<dl>
  <dt><SourceClass>evita_external_api/evita_external_api_graphql/src/main/java/io/evitadb/externalApi/graphql/metric/event/request/ExecutedEvent.java</SourceClass> Zpracování požadavku GraphQL</dt>
  <dd>Událost nastane při zpracování požadavku GraphQL.</dd>
</dl>

#### ExternalAPI / REST / Instance / Schéma

<dl>
  <dt><SourceClass>evita_external_api/evita_external_api_rest/src/main/java/io/evitadb/externalApi/rest/metric/event/instance/BuiltEvent.java</SourceClass> Vytvoření instance REST API</dt>
  <dd>Událost nastane při vytvoření instance REST API.</dd>
</dl>

#### ExternalAPI / REST / Požadavek

<dl>
  <dt><SourceClass>evita_external_api/evita_external_api_rest/src/main/java/io/evitadb/externalApi/rest/metric/event/request/ExecutedEvent.java</SourceClass> Zpracování požadavku REST</dt>
  <dd>Událost nastane při zpracování požadavku REST.</dd>
</dl>

#### Cache výsledků vzorců

<dl>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/cache/FormulaCacheMismatchEvent.java</SourceClass> Neshoda cache vzorce</dt>
  <dd>Výsledek z cache se lišil od výsledku nezávislého přepočtu.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/cache/FormulaCacheStatisticsEvent.java</SourceClass> Statistika cache vzorců</dt>
  <dd>Změny hodnot počítadel a aktuální hodnoty měřidel cache výsledků vzorců.</dd>
</dl>

#### Dotaz

<dl>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/query/EntityEnrichEvent.java</SourceClass> Entita obohacena</dt>
  <dd>Událost nastane při přímém obohacení entity.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/query/EntityFetchEvent.java</SourceClass> Entita načtena</dt>
  <dd>Událost nastane při přímém načtení entity.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/query/FinishedEvent.java</SourceClass> Dotaz dokončen</dt>
  <dd>Událost nastane při dokončení dotazu.</dd>
  <dt><SourceClass>evita_store/evita_traffic_engine/src/main/java/io/evitadb/store/traffic/event/TrafficRecorderSkippedRecordsEvent.java</SourceClass> Vynechané záznamy provozu</dt>
  <dd>Událost hlásí přeskočené nebo zahozené záznamy provozu a relace podle důvodu vynechání.</dd>
  <dt><SourceClass>evita_store/evita_traffic_engine/src/main/java/io/evitadb/store/traffic/event/TrafficRecorderStatisticsEvent.java</SourceClass> Statistiky záznamu provozu</dt>
  <dd>Událost pravidelně zaznamenává statistiky záznamu provozu.</dd>
</dl>

#### Relace

<dl>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/session/ClosedEvent.java</SourceClass> Relace uzavřena</dt>
  <dd>Událost nastane při uzavření relace.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/session/KilledEvent.java</SourceClass> Relace ukončena</dt>
  <dd>Událost nastane, když relace skončí po vypršení časového limitu.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/session/OpenedEvent.java</SourceClass> Relace otevřena</dt>
  <dd>Událost nastane při zahájení relace.</dd>
</dl>

#### Úložiště

<dl>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/storage/CatalogCheckpointEvent.java</SourceClass> Checkpoint katalogu</dt>
  <dd>Událost nastane, když úložiště zajistí trvalý zápis datových souborů katalogu a zapíše inicializační záznam.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/storage/CatalogStatisticsEvent.java</SourceClass> Katalog zapsán</dt>
  <dd>Událost nastane při zápisu nové verze katalogu na disk.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/storage/DataFileCompactEvent.java</SourceClass> Kompakce souboru OffsetIndex</dt>
  <dd>Událost nastane při kompakci souboru OffsetIndex.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/storage/ObservableOutputChangeEvent.java</SourceClass> Sdílené buffery rámců</dt>
  <dd>Událost hlásí alokaci a uvolňování bufferů rámců ve všech databázových strojích a katalozích.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/storage/OffsetIndexFlushEvent.java</SourceClass> OffsetIndex zapsán na disk</dt>
  <dd>Událost nastane při zápisu souboru OffsetIndex na disk.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/storage/OffsetIndexHistoryKeptEvent.java</SourceClass> Uchování posledního záznamu v OffsetIndex</dt>
  <dd>Událost vyvolaná při změně dat historie uložených v paměti.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/storage/OffsetIndexNonFlushedEvent.java</SourceClass> Nezapsané záznamy v OffsetIndex</dt>
  <dd>Událost nastane při změně počtu nezapsaných záznamů v OffsetIndex.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/storage/OffsetIndexRecordTypeCountChangedEvent.java</SourceClass> Změna počtu záznamů určitého typu v OffsetIndex</dt>
  <dd>Událost nastane při změně počtu záznamů určitého typu v souboru OffsetIndex.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/storage/ReadOnlyHandleClosedEvent.java</SourceClass> Uzavření deskriptoru souboru pro čtení</dt>
  <dd>Událost nastane při uzavření deskriptoru souboru pro čtení.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/storage/ReadOnlyHandleOpenedEvent.java</SourceClass> Otevření deskriptoru souboru pro čtení</dt>
  <dd>Událost nastane při otevření nového deskriptoru souboru pro čtení.</dd>
</dl>

#### Systém

<dl>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/system/BackgroundTaskFinishedEvent.java</SourceClass> Dokončení úlohy na pozadí</dt>
  <dd>Událost nastane při dokončení úlohy na pozadí.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/system/BackgroundTaskRejectedEvent.java</SourceClass> Odmítnutí úlohy na pozadí</dt>
  <dd>Událost nastane, když jsou fronty plné a systém úlohu na pozadí odmítne.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/system/BackgroundTaskStartedEvent.java</SourceClass> Spuštění úlohy na pozadí</dt>
  <dd>Událost nastane při spuštění úlohy na pozadí.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/system/BackgroundTaskTimedOutEvent.java</SourceClass> Vypršení časového limitu úlohy na pozadí</dt>
  <dd>Událost nastane, když úloze na pozadí vyprší časový limit a systém ji zruší.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/system/EvitaStatisticsEvent.java</SourceClass> Evita spuštěna</dt>
  <dd>Událost nastane při spuštění instance evitaDB.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/system/RequestThreadPoolStatisticsEvent.java</SourceClass> Statistiky thread poolu pro požadavky</dt>
  <dd>Událost v pravidelných intervalech zaznamenává statistiky thread poolu pro zpracování požadavků.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/system/RingBufferStatisticsEvent.java</SourceClass> Statistiky kruhového bufferu</dt>
  <dd>Událost pravidelně zaznamenává statistiky kruhového bufferu v paměti.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/system/ScheduledExecutorStatisticsEvent.java</SourceClass> Statistiky executoru pro plánované úlohy</dt>
  <dd>Událost v pravidelných intervalech zaznamenává statistiky executoru pro plánované úlohy.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/system/TransactionThreadPoolStatisticsEvent.java</SourceClass> Statistiky thread poolu pro transakce</dt>
  <dd>Událost v pravidelných intervalech zaznamenává statistiky thread poolu pro zpracování transakcí.</dd>
</dl>

#### Transakce

<dl>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/transaction/CatalogGoesLiveEvent.java</SourceClass> Přepnutí katalogu do provozu</dt>
  <dd>Událost nastane při přepnutí katalogu do provozu, kdy katalog začne podporovat transakce.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/transaction/IsolatedWalFileClosedEvent.java</SourceClass> Uzavření souboru izolovaného WAL</dt>
  <dd>Událost nastane při uzavření a smazání souboru izolovaného úložiště WAL.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/transaction/IsolatedWalFileOpenedEvent.java</SourceClass> Otevření souboru izolovaného WAL</dt>
  <dd>Událost nastane při otevření nového souboru izolovaného úložiště WAL.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/transaction/NewCatalogVersionPropagatedEvent.java</SourceClass> Zpřístupnění nové verze katalogu</dt>
  <dd>Událost nastane, když se nová verze katalogu promítne do sdíleného pohledu.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/transaction/OffHeapMemoryAllocationChangeEvent.java</SourceClass> Změna alokace paměti mimo haldu</dt>
  <dd>Událost nastane při změně alokace paměti mimo haldu.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/transaction/TransactionAcceptedEvent.java</SourceClass> Transakce přijata</dt>
  <dd>Událost vyvolaná, když transakce projde fází řešení konfliktů.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/transaction/TransactionAppendedToWalEvent.java</SourceClass> Transakce přidána do WAL</dt>
  <dd>Událost vyvolaná, když transakce projde fází řešení konfliktů.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/transaction/TransactionConflictEvent.java</SourceClass> Konflikt transakce</dt>
  <dd>Událost nastane, když evitaDB vrátí transakci zpět, protože podle platné politiky řešení konfliktů byly její změny v konfliktu se souběžně potvrzenou transakcí. Události se člení podle použité politiky na obecné úrovni, vrstvy schématu, ze které politika pochází, a rozsahu konfliktu.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/transaction/TransactionFinishedEvent.java</SourceClass> Transakce dokončena</dt>
  <dd>Událost nastane, když se transakce dokončí potvrzením nebo vrácením zpět a příslušná relace se uzavře. Zahrnuje i čekání na požadovaný stav zpracování transakce.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/transaction/TransactionIncorporatedToTrunkEvent.java</SourceClass> Transakce začleněna do trunku</dt>
  <dd>Událost nastane při začlenění transakce do sdílené datové struktury.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/transaction/TransactionProcessedEvent.java</SourceClass> Transakce zpracována a viditelná</dt>
  <dd>Událost nastane, když se transakce promítne do sdíleného pohledu.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/transaction/TransactionQueuedEvent.java</SourceClass> Transakce čeká ve frontě</dt>
  <dd>Událost v každé fázi zpracování ukazuje, jak dlouho transakce čekala ve frontě, než na ni přišla řada.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/transaction/TransactionStartedEvent.java</SourceClass> Transakce spuštěna</dt>
  <dd>Událost nastane při spuštění transakce.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/transaction/WalCacheSizeChangedEvent.java</SourceClass> Změna velikosti cache WAL</dt>
  <dd>Událost nastane při změně velikosti cache sdíleného umístění WAL.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/transaction/WalRotationEvent.java</SourceClass> Rotace WAL</dt>
  <dd>Událost nastane při rotaci sdíleného WAL.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/transaction/WalStatisticsEvent.java</SourceClass> Statistika WAL</dt>
  <dd>Událost nastane při načtení katalogu a kontrole WAL.</dd>
</dl>