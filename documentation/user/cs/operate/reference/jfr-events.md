---
translated: 'true'
commit: '5d3e6c74d0eddd9cd8fa1c2ed9f71f5dd2be8588'
---
### Události Java Flight Recorder (JFR)

#### API

<dl>
  <dt><SourceClass>evita_external_api/evita_external_api_core/src/main/java/io/evitadb/externalApi/event/Http2GoAwayEvent.java</SourceClass> HTTP/2 spojení ukončeno s GOAWAY</dt>
  <dd>Událost, která je vyvolána, když je HTTP/2 spojení ukončeno chybovým rámcem GOAWAY, buď odeslaným serverem, nebo přijatým od protistrany.</dd>
  <dt><SourceClass>evita_external_api/evita_external_api_core/src/main/java/io/evitadb/externalApi/event/Http2RstFloodEvent.java</SourceClass> HTTP/2 RST_STREAM záplava</dt>
  <dd>Událost, která je vyvolána, když jedno HTTP/2 spojení odešle více rámců RST_STREAM (zrušený požadavek) v jednom okně, než povoluje prahová hodnota pro hlášení.</dd>
  <dt><SourceClass>evita_external_api/evita_external_api_core/src/main/java/io/evitadb/externalApi/event/ReadinessEvent.java</SourceClass> Readiness probe</dt>
  <dd>Událost, která je vyvolána, když je readiness probe buď spuštěn klientem, nebo vyvolán na straně serveru.</dd>
  <dt><SourceClass>evita_external_api/evita_external_api_core/src/main/java/io/evitadb/externalApi/event/RequestEvent.java</SourceClass> Požadavek</dt>
  <dd>Událost, která je vyvolána po dokončení požadavku, sleduje počty úspěchů/chyb, časy a velikosti dat.</dd>
</dl>

#### API / GraphQL / Instance / Schema

<dl>
  <dt><SourceClass>evita_external_api/evita_external_api_graphql/src/main/java/io/evitadb/externalApi/graphql/metric/event/instance/BuiltEvent.java</SourceClass> GraphQL instance vytvořena</dt>
  <dd>Událost, která je vyvolána při vytvoření GraphQL instance.</dd>
</dl>

#### API / gRPC

<dl>
  <dt><SourceClass>evita_external_api/evita_external_api_grpc/server/src/main/java/io/evitadb/externalApi/grpc/metric/event/EvitaProcedureCalledEvent.java</SourceClass> gRPC evitaDB procedura zavolána</dt>
  <dd>Událost, která je vyvolána při zavolání gRPC procedury evitaDB.</dd>
  <dt><SourceClass>evita_external_api/evita_external_api_grpc/server/src/main/java/io/evitadb/externalApi/grpc/metric/event/SessionProcedureCalledEvent.java</SourceClass> gRPC session procedura zavolána</dt>
  <dd>Událost, která je vyvolána při zavolání session gRPC procedury.</dd>
</dl>

#### CDC

<dl>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/cdc/ChangeCatalogCaptureStatisticsEvent.java</SourceClass> Celkové CDC - statistiky katalogu</dt>
  <dd>Událost, která je v pravidelných intervalech vyvolána pro zachycení základních statistik CDC.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/cdc/ChangeCatalogCaptureStatisticsPerAreaEvent.java</SourceClass> CDC statistiky katalogu dle oblasti</dt>
  <dd>Událost, která je v pravidelných intervalech vyvolána pro zachycení základních statistik CDC dle oblasti.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/cdc/ChangeCatalogCaptureStatisticsPerEntityTypeEvent.java</SourceClass> CDC statistiky katalogu dle typu entity</dt>
  <dd>Událost, která je v pravidelných intervalech vyvolána pro zachycení základních statistik CDC dle typu entity.</dd>
</dl>

#### ExternalAPI / GraphQL / Request

<dl>
  <dt><SourceClass>evita_external_api/evita_external_api_graphql/src/main/java/io/evitadb/externalApi/graphql/metric/event/request/ExecutedEvent.java</SourceClass> GraphQL požadavek vykonán</dt>
  <dd>Událost, která je vyvolána při vykonání GraphQL požadavku.</dd>
</dl>

#### ExternalAPI / REST / Instance / Schema

<dl>
  <dt><SourceClass>evita_external_api/evita_external_api_rest/src/main/java/io/evitadb/externalApi/rest/metric/event/instance/BuiltEvent.java</SourceClass> REST API instance vytvořena</dt>
  <dd>Událost, která je vyvolána při vytvoření REST API instance.</dd>
</dl>

#### ExternalAPI / REST / Request

<dl>
  <dt><SourceClass>evita_external_api/evita_external_api_rest/src/main/java/io/evitadb/externalApi/rest/metric/event/request/ExecutedEvent.java</SourceClass> REST požadavek vykonán</dt>
  <dd>Událost, která je vyvolána při vykonání REST požadavku.</dd>
</dl>

#### Formula cache

<dl>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/cache/FormulaCacheMismatchEvent.java</SourceClass> Neshoda cache vzorce</dt>
  <dd>Uložený výsledek se lišil od jeho nezávislého přepočtu.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/cache/FormulaCacheStatisticsEvent.java</SourceClass> Statistika cache vzorců</dt>
  <dd>Delta počitadla cache výsledků vzorců a aktuální hodnoty měřidel.</dd>
</dl>

#### Dotaz

<dl>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/query/EntityEnrichEvent.java</SourceClass> Entita obohacena</dt>
  <dd>Událost vyvolaná, když je entita přímo obohacena.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/query/EntityFetchEvent.java</SourceClass> Entita načtena</dt>
  <dd>Událost vyvolaná, když je entita přímo načtena.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/query/FinishedEvent.java</SourceClass> Dotaz dokončen</dt>
  <dd>Událost, která je vyvolána při dokončení dotazu.</dd>
  <dt><SourceClass>evita_store/evita_traffic_engine/src/main/java/io/evitadb/store/traffic/event/TrafficRecorderSkippedRecordsEvent.java</SourceClass> Traffic recorder přeskočené záznamy</dt>
  <dd>Událost, která hlásí přeskočené nebo zahozené záznamy a relace traffic recorderu, rozdělené dle důvodu.</dd>
  <dt><SourceClass>evita_store/evita_traffic_engine/src/main/java/io/evitadb/store/traffic/event/TrafficRecorderStatisticsEvent.java</SourceClass> Statistika traffic recorderu</dt>
  <dd>Událost, která pravidelně monitoruje statistiky traffic recorderu.</dd>
</dl>

#### Relace

<dl>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/session/ClosedEvent.java</SourceClass> Relace uzavřena</dt>
  <dd>Událost, která je vyvolána při uzavření relace.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/session/KilledEvent.java</SourceClass> Relace ukončena</dt>
  <dd>Událost, která je vyvolána při ukončení relace z důvodu timeoutu.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/session/OpenedEvent.java</SourceClass> Relace otevřena</dt>
  <dd>Událost, která je vyvolána při zahájení relace.</dd>
</dl>

#### Úložiště

<dl>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/storage/CatalogCheckpointEvent.java</SourceClass> Katalog checkpointován</dt>
  <dd>Událost, která je vyvolána, když jsou datové soubory katalogu zajištěny a je zapsán bootstrap záznam.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/storage/CatalogStatisticsEvent.java</SourceClass> Katalog zapsán</dt>
  <dd>Událost, která je vyvolána při zapsání nové verze katalogu.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/storage/DataFileCompactEvent.java</SourceClass> Komprimace OffsetIndex</dt>
  <dd>Událost, která je vyvolána při komprimaci souboru OffsetIndex.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/storage/ObservableOutputChangeEvent.java</SourceClass> Sdílené frame buffery</dt>
  <dd>Událost hlásící alokace a uvolnění frame bufferů napříč všemi enginy a katalogy.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/storage/OffsetIndexFlushEvent.java</SourceClass> OffsetIndex zapsán na disk</dt>
  <dd>Událost, která je vyvolána při zapsání souboru OffsetIndex.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/storage/OffsetIndexHistoryKeptEvent.java</SourceClass> OffsetIndex poslední záznam uchován</dt>
  <dd>Událost vyvolaná při změně dat historie uložených v paměti.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/storage/OffsetIndexNonFlushedEvent.java</SourceClass> OffsetIndex nezapsané záznamy</dt>
  <dd>Událost vyvolaná při změně počtu nezapsaných záznamů v offset indexu.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/storage/OffsetIndexRecordTypeCountChangedEvent.java</SourceClass> OffsetIndex změna počtu typů záznamů</dt>
  <dd>Událost, která je vyvolána při změně počtu záznamů určitého typu v souboru OffsetIndex.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/storage/ReadOnlyHandleClosedEvent.java</SourceClass> Uzavření read handle souboru</dt>
  <dd>Událost, která je vyvolána při uzavření read handle souboru.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/storage/ReadOnlyHandleOpenedEvent.java</SourceClass> Otevření read handle souboru</dt>
  <dd>Událost, která je vyvolána při otevření nového read handle souboru.</dd>
</dl>

#### Systém

<dl>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/system/BackgroundTaskFinishedEvent.java</SourceClass> Pozadí úloha dokončena</dt>
  <dd>Událost, která je vyvolána při dokončení úlohy na pozadí.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/system/BackgroundTaskRejectedEvent.java</SourceClass> Pozadí úloha odmítnuta</dt>
  <dd>Událost vyvolaná, když je úloha na pozadí odmítnuta kvůli plným frontám.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/system/BackgroundTaskStartedEvent.java</SourceClass> Pozadí úloha spuštěna</dt>
  <dd>Událost, která je vyvolána při spuštění úlohy na pozadí.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/system/BackgroundTaskTimedOutEvent.java</SourceClass> Pozadí úloha vypršela</dt>
  <dd>Událost, která je vyvolána, když úloze na pozadí vyprší čas a je zrušena.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/system/EvitaStatisticsEvent.java</SourceClass> Evita spuštěna</dt>
  <dd>Událost, která je spuštěna při startu instance evitaDB.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/system/RequestThreadPoolStatisticsEvent.java</SourceClass> Statistika vykonavatele požadavků</dt>
  <dd>Událost, která je v pravidelných intervalech vyvolána pro sledování statistik vykonavatele požadavků.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/system/RingBufferStatisticsEvent.java</SourceClass> Statistika ring bufferu</dt>
  <dd>Událost, která pravidelně monitoruje statistiky ring bufferu v paměti.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/system/ScheduledExecutorStatisticsEvent.java</SourceClass> Statistika plánovaného vykonavatele</dt>
  <dd>Událost, která je v pravidelných intervalech vyvolána pro sledování statistik plánovaného vykonavatele.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/system/TransactionThreadPoolStatisticsEvent.java</SourceClass> Statistika vykonavatele transakcí</dt>
  <dd>Událost, která je v pravidelných intervalech vyvolána pro sledování statistik vykonavatele transakcí.</dd>
</dl>

#### Transakce

<dl>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/transaction/CatalogGoesLiveEvent.java</SourceClass> Katalog spuštěn</dt>
  <dd>Událost, která je vyvolána, když je katalog spuštěn (stane se transakčním).</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/transaction/IsolatedWalFileClosedEvent.java</SourceClass> Izolovaný WAL soubor uzavřen</dt>
  <dd>Událost vyvolaná při uzavření a smazání souboru pro izolované WAL úložiště.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/transaction/IsolatedWalFileOpenedEvent.java</SourceClass> Izolovaný WAL soubor otevřen</dt>
  <dd>Událost vyvolaná při otevření nového souboru pro izolované WAL úložiště.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/transaction/NewCatalogVersionPropagatedEvent.java</SourceClass> Nová verze katalogu propagována</dt>
  <dd>Událost, která je vyvolána při propagaci nové verze katalogu do sdíleného pohledu.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/transaction/OffHeapMemoryAllocationChangeEvent.java</SourceClass> Změna alokace off-heap paměti</dt>
  <dd>Událost, která je vyvolána při změně alokace off-heap paměti.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/transaction/TransactionAcceptedEvent.java</SourceClass> Transakce přijata</dt>
  <dd>Událost vyvolaná, když transakce projde fází řešení konfliktů.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/transaction/TransactionAppendedToWalEvent.java</SourceClass> Transakce přidána do WAL</dt>
  <dd>Událost vyvolaná, když transakce projde fází řešení konfliktů.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/transaction/TransactionConflictEvent.java</SourceClass> Konflikt transakce</dt>
  <dd>Událost vyvolaná, když je transakce vrácena zpět, protože její změny byly v konfliktu se současně potvrzenou transakcí podle účinné politiky řešení konfliktů. Rozděleno podle použité hrubé politiky, vrstvy schématu, ze které byl konflikt vyřešen, a rozsahu konfliktu.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/transaction/TransactionFinishedEvent.java</SourceClass> Transakce dokončena</dt>
  <dd>Událost vyvolaná, když je transakce dokončena, buď potvrzením, nebo vrácením zpět, a odpovídající relace je uzavřena. Zahrnuje čekání na dosažení požadovaného stavu zpracování transakce.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/transaction/TransactionIncorporatedToTrunkEvent.java</SourceClass> Transakce začleněna do trunku</dt>
  <dd>Událost vyvolaná, když je transakce zahrnuta do sdílené datové struktury.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/transaction/TransactionProcessedEvent.java</SourceClass> Transakce zpracována a viditelná</dt>
  <dd>Událost vyvolaná, když transakce dosáhne sdíleného pohledu.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/transaction/TransactionQueuedEvent.java</SourceClass> Transakce čeká ve frontě</dt>
  <dd>Událost vyvolaná v každé fázi zpracování transakce pro indikaci doby, po kterou transakce čekala ve frontě před zahájením zpracování.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/transaction/TransactionStartedEvent.java</SourceClass> Transakce spuštěna</dt>
  <dd>Událost, která je vyvolána při spuštění transakce.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/transaction/WalCacheSizeChangedEvent.java</SourceClass> Změna velikosti cache WAL</dt>
  <dd>Událost vyvolaná při změně velikosti cache sdíleného umístění WAL.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/transaction/WalRotationEvent.java</SourceClass> WAL rotován</dt>
  <dd>Událost, která je vyvolána při rotaci sdíleného WAL.</dd>
  <dt><SourceClass>evita_engine/src/main/java/io/evitadb/core/metric/event/transaction/WalStatisticsEvent.java</SourceClass> Statistika WAL</dt>
  <dd>Událost, která je vyvolána při načtení katalogu a kontrole WAL.</dd>
</dl>