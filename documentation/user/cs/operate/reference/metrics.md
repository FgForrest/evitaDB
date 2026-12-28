---
translated: 'true'
commit: '45d9a98ffbdb8497a1bc61c7c05e42043b8f8116'
---
### Metriky

<UsedTerms>
  <h4>Popisky použité v metrikách</h4>
  <dl>
    <dt>api</dt>
    <dd><strong>Typ API</strong>: Které API požadavek volá.</dd>
    <dt>api_type</dt>
    <dd><strong>Typ API</strong>: Externí API, u kterého metrika udává připravenost (REST, GraphQL, gRPC, …).</dd>
    <dt>area</dt>
    <dd><strong>Oblast</strong>: Oblast, pro kterou systém publikuje události.</dd>
    <dt>buildType</dt>
    <dd><strong>Typ sestavení</strong>: Typ sestavení instance (NEW nebo REFRESH).</dd>
    <dt>catalogName</dt>
    <dd><strong>Katalog</strong>: Název katalogu, ke kterému se událost nebo metrika vztahuje.</dd>
    <dt>catalogName</dt>
    <dd><strong>Název katalogu</strong>: Název schématu katalogu z kontextu ověření.</dd>
    <dt>commit</dt>
    <dd><strong>Hash commitu</strong>: Zkrácený hash commitu v Gitu, který se při sestavení zapíše do manifestu.</dd>
    <dt>conflictPolicy</dt>
    <dd><strong>Pravidlo pro řešení konfliktů</strong>: Pravidlo na úrovni katalogu, kolekce či entity, které platí pro rozsah konfliktu (NONE/CATALOG/COLLECTION/ENTITY).</dd>
    <dt>conflictScope</dt>
    <dd><strong>Rozsah konfliktu</strong>: Úroveň, na které došlo ke konfliktu klíčů (např. entita, atribut, cena nebo reference).</dd>
    <dt>direction</dt>
    <dd><strong>Směr GOAWAY</strong>: SENT, pokud spojení uzavřel server, a RECEIVED, pokud ho uzavřela protistrana.</dd>
    <dt>entityType</dt>
    <dd><strong>Typ entity</strong>: Název souvisejícího typu entity (kolekce).</dd>
    <dt>entityType</dt>
    <dd><strong>Typ entity</strong>: Typ entity z požadavku na ověření.</dd>
    <dt>errorCode</dt>
    <dd><strong>Kód chyby GOAWAY</strong>: Kód chyby podle RFC 9113, který rámec GOAWAY obsahuje, například ENHANCE_YOUR_CALM(11).</dd>
    <dt>error_type</dt>
    <dd><strong>Typ chyby</strong>: Třída chyby, jejíž výskyty metrika počítá.</dd>
    <dt>fileType</dt>
    <dd><strong>Typ souboru</strong>: Typ souboru zapsaného na disk (CATALOG, ENTITY_COLLECTION, WAL nebo BOOTSTRAP).</dd>
    <dt>formulaClass</dt>
    <dd><strong>Třída vzorce</strong>: Plně kvalifikovaný název třídy vzorce z cache nebo třídy komponenty pro výpočet doplňkových výsledků. Popisek označuje třídu, u níž se výsledek lišil.</dd>
    <dt>graphQLInstanceType</dt>
    <dd><strong>Typ instance GraphQL</strong>: Doména API GraphQL, ke které se událost nebo metrika vztahuje (SYSTEM, SCHEMA nebo DATA).</dd>
    <dt>graphQLOperationType</dt>
    <dd><strong>Typ operace GraphQL</strong>: Typ operace uvedený v požadavku GraphQL (QUERY, MUTATION nebo SUBSCRIPTION).</dd>
    <dt>grpcResponseStatus</dt>
    <dd><strong>Stav odpovědi gRPC</strong>: Stav odpovědi gRPC (OK, ERROR nebo CANCELLED).</dd>
    <dt>httpMethod</dt>
    <dd><strong>Metoda HTTP</strong>: Metoda HTTP použitá v požadavku.</dd>
    <dt>httpStatusCode</dt>
    <dd><strong>Stavový kód HTTP</strong>: Stavový kód odpovědi HTTP, kterou server poslal klientovi.</dd>
    <dt>initiator</dt>
    <dd><strong>Kdo zahájil volání</strong>: Klient nebo server podle toho, kdo zahájil volání gRPC.</dd>
    <dt>instanceId</dt>
    <dd><strong>ID instance serveru</strong>: Unikátní název serveru převzatý z konfiguračního souboru.</dd>
    <dt>java_version</dt>
    <dd><strong>Verze JVM</strong>: Systémová vlastnost <code>java.version</code> virtuálního stroje, na kterém běží evitaDB.</dd>
    <dt>methodName</dt>
    <dd><strong>Název metody</strong>: Koncový bod nebo název metody z RequestLog.</dd>
    <dt>name</dt>
    <dd><strong>Logický název souboru</strong>: Upřesňuje, který soubor se zapsal na disk.</dd>
    <dt>operationId</dt>
    <dd><strong>ID operace</strong>: ID provedené operace.</dd>
    <dt>operationName</dt>
    <dd><strong>Operace GraphQL</strong>: Název operace uvedený v požadavku GraphQL.</dd>
    <dt>prefetched</dt>
    <dd><strong>Přednačtení entit</strong>: Zda dotaz využil plán přednačtení. Ten načte dotazované entity předem a vyhodnotí dotaz přímo nad nimi (bez přístupu k indexům).</dd>
    <dt>probeResult</dt>
    <dd><strong>Výsledek kontroly připravenosti</strong>: Výsledek kontroly připravenosti (ok, timeout, error).</dd>
    <dt>problem_type</dt>
    <dd><strong>Typ provozního problému</strong>: Identifikátor právě trvajícího problému.</dd>
    <dt>procedureName</dt>
    <dd><strong>Název procedury</strong>: Název volané procedury gRPC (název metody).</dd>
    <dt>prospective</dt>
    <dd><strong>Perspektiva (klient/server)</strong>: Udává, zda metrika zachycuje připravenost z pohledu serveru, nebo klienta.
Čas naměřený klientem HTTP ovlivňují jeho časové limity. Server naproti tomu měří skutečnou
dobu kontroly připravenosti.</dd>
    <dt>reason</dt>
    <dd><strong>Důvod</strong>: Proč se záznamy nebo relace neuložily (např. SAMPLING, MEMORY_SHORTAGE, DISK_SHORTAGE, IO_ERROR, SERIALIZATION_ERROR).</dd>
    <dt>recordType</dt>
    <dd><strong>Typ záznamu</strong>: Typ záznamů, které se změnily v OffsetIndexu.</dd>
    <dt>requestResult</dt>
    <dd><strong>Výsledek požadavku</strong>: Zjednodušený výsledek požadavku (SUCCESS, ERROR, TIMED_OUT, CANCELLED).</dd>
    <dt>resolution</dt>
    <dd><strong>Výsledek transakce</strong>: Jak transakce skončila (commit nebo rollback).</dd>
    <dt>resolutionLayer</dt>
    <dd><strong>Úroveň určení pravidla</strong>: Odkud se převzalo pravidlo pro řešení konfliktů (ENTITY_SCHEMA/CATALOG_SCHEMA/ENGINE_DEFAULT).</dd>
    <dt>responseStatus</dt>
    <dd><strong>Stav odpovědi</strong>: Stav odpovědi (OK, ERROR, CANCELLED nebo TIMEOUT).</dd>
    <dt>restInstanceType</dt>
    <dd><strong>Typ instance REST</strong>: Doména API REST, ke které se událost nebo metrika vztahuje (SYSTEM nebo CATALOG).</dd>
    <dt>restOperationType</dt>
    <dd><strong>Typ operace REST</strong>: Typ provedené operace (QUERY nebo MUTATION).</dd>
    <dt>serverVersion</dt>
    <dd><strong>Verze serveru</strong>: Přesná verze serveru evitaDB.</dd>
    <dt>serviceName</dt>
    <dd><strong>Název služby</strong>: Název volané služby gRPC (název třídy v Javě).</dd>
    <dt>sessionProtocol</dt>
    <dd><strong>Protokol relace</strong>: Protokol relace (např. H1C, H1, H2C nebo H2).</dd>
    <dt>stage</dt>
    <dd><strong>Fáze transakce</strong>: Název fáze, na kterou transakce čeká.</dd>
    <dt>taskName</dt>
    <dd><strong>Název úlohy</strong>: Název úlohy na pozadí.</dd>
    <dt>version</dt>
    <dd><strong>Verze evitaDB</strong>: Verze běžícího sestavení evitaDB podle Mavenu.</dd>
  </dl>
</UsedTerms>

#### API

<dl>
  <dt><code>io_evitadb_external_api_http2_go_away_total</code> (COUNTER)</dt>
  <dd>Celkový počet spojení HTTP/2 uzavřených rámcem GOAWAY s chybovým kódem<br/><br/><strong>Popisky:</strong> <Term>direction</Term>, <Term>errorCode</Term><br/></dd>
  <dt><code>io_evitadb_external_api_http2_rst_flood_total</code> (COUNTER)</dt>
  <dd>Celkový počet zjištěných zahlcení spojení HTTP/2 rámci RST_STREAM</dd>
  <dt><code>io_evitadb_external_api_readiness_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>Doba trvání kontroly připravenosti<br/><br/><strong>Popisky:</strong> <Term>api</Term>, <Term>probeResult</Term>, <Term>prospective</Term><br/></dd>
  <dt><code>io_evitadb_external_api_readiness_total</code> (COUNTER)</dt>
  <dd>Celkový počet spuštěných kontrol připravenosti<br/><br/><strong>Popisky:</strong> <Term>api</Term>, <Term>probeResult</Term>, <Term>prospective</Term><br/></dd>
  <dt><code>io_evitadb_external_api_request_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>Celková doba trvání požadavku<br/><br/><strong>Popisky:</strong> <Term>api</Term>, <Term>httpStatusCode</Term>, <Term>methodName</Term>, <Term>requestResult</Term>, <Term>sessionProtocol</Term><br/></dd>
  <dt><code>io_evitadb_external_api_request_request_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Doba příjmu požadavku</strong>: Čas potřebný k přijetí celého těla požadavku v milisekundách.<br/><br/><strong>Popisky:</strong> <Term>api</Term>, <Term>httpStatusCode</Term>, <Term>methodName</Term>, <Term>requestResult</Term>, <Term>sessionProtocol</Term><br/></dd>
  <dt><code>io_evitadb_external_api_request_request_length_bytes</code> (HISTOGRAM)</dt>
  <dd><strong>Délka požadavku</strong>: Délka obsahu požadavku v bajtech.<br/><br/><strong>Popisky:</strong> <Term>api</Term>, <Term>httpStatusCode</Term>, <Term>methodName</Term>, <Term>requestResult</Term>, <Term>sessionProtocol</Term><br/></dd>
  <dt><code>io_evitadb_external_api_request_response_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Doba odeslání odpovědi</strong>: Čas potřebný k odeslání odpovědi v milisekundách.<br/><br/><strong>Popisky:</strong> <Term>api</Term>, <Term>httpStatusCode</Term>, <Term>methodName</Term>, <Term>requestResult</Term>, <Term>sessionProtocol</Term><br/></dd>
  <dt><code>io_evitadb_external_api_request_response_length_bytes</code> (HISTOGRAM)</dt>
  <dd><strong>Délka odpovědi</strong>: Délka obsahu odpovědi v bajtech.<br/><br/><strong>Popisky:</strong> <Term>api</Term>, <Term>httpStatusCode</Term>, <Term>methodName</Term>, <Term>requestResult</Term>, <Term>sessionProtocol</Term><br/></dd>
  <dt><code>io_evitadb_external_api_request_total</code> (COUNTER)</dt>
  <dd>Celkový počet požadavků<br/><br/><strong>Popisky:</strong> <Term>api</Term>, <Term>httpStatusCode</Term>, <Term>methodName</Term>, <Term>requestResult</Term>, <Term>sessionProtocol</Term><br/></dd>
  <dt><code>io_evitadb_external_api_request_total_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Celková doba trvání</strong>: Doba od začátku do konce požadavku v milisekundách.<br/><br/><strong>Popisky:</strong> <Term>api</Term>, <Term>httpStatusCode</Term>, <Term>methodName</Term>, <Term>requestResult</Term>, <Term>sessionProtocol</Term><br/></dd>
</dl>

#### API / GraphQL / Instance / Schéma

<dl>
  <dt><code>io_evitadb_external_api_graphql_instance_built_graph_ql_instance_build_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Doba sestavení API</strong>: Doba sestavení jednoho API v milisekundách.<br/><br/><strong>Popisky:</strong> <Term>buildType</Term>, <Term>catalogName</Term>, <Term>graphQLInstanceType</Term><br/></dd>
  <dt><code>io_evitadb_external_api_graphql_instance_built_graph_ql_schema_build_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Doba sestavení schématu GraphQL</strong>: Doba sestavení jednoho schématu API GraphQL v milisekundách.<br/><br/><strong>Popisky:</strong> <Term>buildType</Term>, <Term>catalogName</Term>, <Term>graphQLInstanceType</Term><br/></dd>
  <dt><code>io_evitadb_external_api_graphql_instance_built_graph_ql_schema_dsl_lines</code> (GAUGE)</dt>
  <dd><strong>Počet řádků</strong>: Počet řádků, které vznikly při sestavení schématu GraphQL v DSL.<br/><br/><strong>Popisky:</strong> <Term>buildType</Term>, <Term>catalogName</Term>, <Term>graphQLInstanceType</Term><br/></dd>
  <dt><code>io_evitadb_external_api_graphql_instance_built_total</code> (COUNTER)</dt>
  <dd>Celkový počet sestavených instancí GraphQL<br/><br/><strong>Popisky:</strong> <Term>buildType</Term>, <Term>catalogName</Term>, <Term>graphQLInstanceType</Term><br/></dd>
</dl>

#### API / gRPC

<dl>
  <dt><code>io_evitadb_api_grpc_evita_procedure_called_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>Doba volání procedury evitaDB přes gRPC<br/><br/><strong>Popisky:</strong> <Term>grpcResponseStatus</Term>, <Term>initiator</Term>, <Term>procedureName</Term>, <Term>serviceName</Term><br/></dd>
  <dt><code>io_evitadb_api_grpc_evita_procedure_called_total</code> (COUNTER)</dt>
  <dd>Celkový počet volání procedur evitaDB přes gRPC<br/><br/><strong>Popisky:</strong> <Term>grpcResponseStatus</Term>, <Term>initiator</Term>, <Term>procedureName</Term>, <Term>serviceName</Term><br/></dd>
  <dt><code>io_evitadb_api_grpc_session_procedure_called_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>Doba volání procedury relace přes gRPC<br/><br/><strong>Popisky:</strong> <Term>grpcResponseStatus</Term>, <Term>initiator</Term>, <Term>procedureName</Term>, <Term>serviceName</Term><br/></dd>
  <dt><code>io_evitadb_api_grpc_session_procedure_called_total</code> (COUNTER)</dt>
  <dd>Celkový počet volání procedur relace přes gRPC<br/><br/><strong>Popisky:</strong> <Term>grpcResponseStatus</Term>, <Term>initiator</Term>, <Term>procedureName</Term>, <Term>serviceName</Term><br/></dd>
</dl>

#### CDC

<dl>
  <dt><code>io_evitadb_cdc_change_catalog_capture_statistics_events_published_total</code> (COUNTER)</dt>
  <dd><strong>Publikované události</strong>: Počet událostí publikovaných všem odběratelům.</dd>
  <dt><code>io_evitadb_cdc_change_catalog_capture_statistics_lagging_subscribers</code> (GAUGE)</dt>
  <dd><strong>Opoždění odběratelé</strong>: Počet odběratelů načítajících záznamy WAL.</dd>
  <dt><code>io_evitadb_cdc_change_catalog_capture_statistics_per_area_events_published_total</code> (COUNTER)</dt>
  <dd><strong>Publikované události</strong>: Počet událostí publikovaných všem odběratelům.<br/><br/><strong>Popisky:</strong> <Term>area</Term><br/></dd>
  <dt><code>io_evitadb_cdc_change_catalog_capture_statistics_per_entity_type_events_published_total</code> (COUNTER)</dt>
  <dd><strong>Publikované události</strong>: Počet událostí publikovaných všem odběratelům.<br/><br/><strong>Popisky:</strong> <Term>entityType</Term><br/></dd>
  <dt><code>io_evitadb_cdc_change_catalog_capture_statistics_shared_publishers</code> (GAUGE)</dt>
  <dd><strong>Počet vydavatelů událostí</strong>: Počet aktivních sdílených vydavatelů událostí v systému.</dd>
  <dt><code>io_evitadb_cdc_change_catalog_capture_statistics_subscribers</code> (GAUGE)</dt>
  <dd><strong>Počet odběratelů</strong>: Počet aktivních odběratelů v systému.</dd>
</dl>

#### ExternalAPI / GraphQL / Požadavek

<dl>
  <dt><code>io_evitadb_external_api_graphql_request_executed_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>Doba provedení požadavku GraphQL<br/><br/><strong>Popisky:</strong> <Term>catalogName</Term>, <Term>graphQLInstanceType</Term>, <Term>graphQLOperationType</Term>, <Term>operationName</Term>, <Term>responseStatus</Term><br/></dd>
  <dt><code>io_evitadb_external_api_graphql_request_executed_execution_api_overhead_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Režie zpracování požadavku</strong>: Doba zpracování celého požadavku v milisekundách po odečtení doby zpracování v jádře evitaDB.<br/><br/><strong>Popisky:</strong> <Term>catalogName</Term>, <Term>graphQLInstanceType</Term>, <Term>graphQLOperationType</Term>, <Term>operationName</Term>, <Term>responseStatus</Term><br/></dd>
  <dt><code>io_evitadb_external_api_graphql_request_executed_input_deserialization_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Doba deserializace vstupu</strong>: Doba převodu příchozího požadavku GraphQL z JSON do interní struktury v milisekundách.<br/><br/><strong>Popisky:</strong> <Term>catalogName</Term>, <Term>graphQLInstanceType</Term>, <Term>graphQLOperationType</Term>, <Term>operationName</Term>, <Term>responseStatus</Term><br/></dd>
  <dt><code>io_evitadb_external_api_graphql_request_executed_internal_evitadb_input_reconstruction_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Doba převodu vstupu pro evitaDB</strong>: Doba převodu vstupu do formátu jádra evitaDB v milisekundách. Obvykle jde o převod dotazu nebo mutací z JSON do interní reprezentace evitaDB.<br/><br/><strong>Popisky:</strong> <Term>catalogName</Term>, <Term>graphQLInstanceType</Term>, <Term>graphQLOperationType</Term>, <Term>operationName</Term>, <Term>responseStatus</Term><br/></dd>
  <dt><code>io_evitadb_external_api_graphql_request_executed_operation_execution_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Doba provedení</strong>: Doba, za kterou server GraphQL provede celou operaci po parsování a validaci, v milisekundách. Zahrnuje veškerou aplikační logiku pro načítání dat, včetně převodu vstupu pro evitaDB a provedení dotazu v evitaDB.<br/><br/><strong>Popisky:</strong> <Term>catalogName</Term>, <Term>graphQLInstanceType</Term>, <Term>graphQLOperationType</Term>, <Term>operationName</Term>, <Term>responseStatus</Term><br/></dd>
  <dt><code>io_evitadb_external_api_graphql_request_executed_parse_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Doba parsování požadavku</strong>: Doba, za kterou server GraphQL rozebere dotaz a proměnné z interní struktury pro validaci a provedení, v milisekundách.<br/><br/><strong>Popisky:</strong> <Term>catalogName</Term>, <Term>graphQLInstanceType</Term>, <Term>graphQLOperationType</Term>, <Term>operationName</Term>, <Term>responseStatus</Term><br/></dd>
  <dt><code>io_evitadb_external_api_graphql_request_executed_preparation_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Doba přípravy požadavku</strong>: Doba, za kterou server GraphQL připraví a inicializuje prostředí pro parsování a provedení požadavku, v milisekundách.<br/><br/><strong>Popisky:</strong> <Term>catalogName</Term>, <Term>graphQLInstanceType</Term>, <Term>graphQLOperationType</Term>, <Term>operationName</Term>, <Term>responseStatus</Term><br/></dd>
  <dt><code>io_evitadb_external_api_graphql_request_executed_result_serialization_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Doba serializace výsledku</strong>: Doba převodu výsledku požadavku do výstupního JSON v milisekundách.<br/><br/><strong>Popisky:</strong> <Term>catalogName</Term>, <Term>graphQLInstanceType</Term>, <Term>graphQLOperationType</Term>, <Term>operationName</Term>, <Term>responseStatus</Term><br/></dd>
  <dt><code>io_evitadb_external_api_graphql_request_executed_root_fields_processed</code> (GAUGE)</dt>
  <dd><strong>Počet kořenových polí požadavku</strong>: Počet kořenových polí (dotazů a mutací), která server zpracoval v jednom požadavku GraphQL.<br/><br/><strong>Popisky:</strong> <Term>catalogName</Term>, <Term>graphQLInstanceType</Term>, <Term>graphQLOperationType</Term>, <Term>operationName</Term>, <Term>responseStatus</Term><br/></dd>
  <dt><code>io_evitadb_external_api_graphql_request_executed_total</code> (COUNTER)</dt>
  <dd>Celkový počet zpracovaných požadavků GraphQL<br/><br/><strong>Popisky:</strong> <Term>catalogName</Term>, <Term>graphQLInstanceType</Term>, <Term>graphQLOperationType</Term>, <Term>operationName</Term>, <Term>responseStatus</Term><br/></dd>
  <dt><code>io_evitadb_external_api_graphql_request_executed_validation_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Doba validace</strong>: Doba, za kterou server GraphQL po parsování ověří dotaz a proměnné před provedením, v milisekundách.<br/><br/><strong>Popisky:</strong> <Term>catalogName</Term>, <Term>graphQLInstanceType</Term>, <Term>graphQLOperationType</Term>, <Term>operationName</Term>, <Term>responseStatus</Term><br/></dd>
</dl>

#### ExternalAPI / REST / Instance / Schéma

<dl>
  <dt><code>io_evitadb_external_api_rest_instance_built_registered_rest_endpoints</code> (GAUGE)</dt>
  <dd><strong>Počet koncových bodů</strong>: Počet koncových bodů registrovaných v sestaveném schématu OpenAPI.<br/><br/><strong>Popisky:</strong> <Term>buildType</Term>, <Term>catalogName</Term>, <Term>restInstanceType</Term><br/></dd>
  <dt><code>io_evitadb_external_api_rest_instance_built_rest_instance_build_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Doba sestavení API</strong>: Doba sestavení jednoho API v milisekundách.<br/><br/><strong>Popisky:</strong> <Term>buildType</Term>, <Term>catalogName</Term>, <Term>restInstanceType</Term><br/></dd>
  <dt><code>io_evitadb_external_api_rest_instance_built_rest_schema_build_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Doba sestavení schématu REST</strong>: Doba sestavení jednoho schématu API REST v milisekundách.<br/><br/><strong>Popisky:</strong> <Term>buildType</Term>, <Term>catalogName</Term>, <Term>restInstanceType</Term><br/></dd>
  <dt><code>io_evitadb_external_api_rest_instance_built_rest_schema_dsl_lines</code> (GAUGE)</dt>
  <dd><strong>Počet řádků</strong>: Počet řádků, které vznikly při sestavení schématu REST v DSL.<br/><br/><strong>Popisky:</strong> <Term>buildType</Term>, <Term>catalogName</Term>, <Term>restInstanceType</Term><br/></dd>
  <dt><code>io_evitadb_external_api_rest_instance_built_total</code> (COUNTER)</dt>
  <dd>Celkový počet sestavených instancí REST API<br/><br/><strong>Popisky:</strong> <Term>buildType</Term>, <Term>catalogName</Term>, <Term>restInstanceType</Term><br/></dd>
</dl>

#### ExternalAPI / REST / Požadavek

<dl>
  <dt><code>io_evitadb_external_api_rest_request_executed_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>Doba provedení požadavku REST<br/><br/><strong>Popisky:</strong> <Term>catalogName</Term>, <Term>entityType</Term>, <Term>httpMethod</Term>, <Term>operationId</Term>, <Term>responseStatus</Term>, <Term>restInstanceType</Term>, <Term>restOperationType</Term><br/></dd>
  <dt><code>io_evitadb_external_api_rest_request_executed_execution_api_overhead_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Režie zpracování požadavku</strong>: Doba zpracování požadavku v milisekundách po odečtení doby zpracování v jádře evitaDB.<br/><br/><strong>Popisky:</strong> <Term>catalogName</Term>, <Term>entityType</Term>, <Term>httpMethod</Term>, <Term>operationId</Term>, <Term>responseStatus</Term>, <Term>restInstanceType</Term>, <Term>restOperationType</Term><br/></dd>
  <dt><code>io_evitadb_external_api_rest_request_executed_input_deserialization_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Doba deserializace vstupu</strong>: Doba převodu příchozího požadavku REST z JSON do interní struktury v milisekundách.<br/><br/><strong>Popisky:</strong> <Term>catalogName</Term>, <Term>entityType</Term>, <Term>httpMethod</Term>, <Term>operationId</Term>, <Term>responseStatus</Term>, <Term>restInstanceType</Term>, <Term>restOperationType</Term><br/></dd>
  <dt><code>io_evitadb_external_api_rest_request_executed_internal_evitadb_input_reconstruction_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Doba převodu vstupu pro evitaDB</strong>: Doba převodu vstupu do formátu jádra evitaDB v milisekundách. Obvykle jde o převod dotazu nebo mutací z JSON do interní reprezentace evitaDB.<br/><br/><strong>Popisky:</strong> <Term>catalogName</Term>, <Term>entityType</Term>, <Term>httpMethod</Term>, <Term>operationId</Term>, <Term>responseStatus</Term>, <Term>restInstanceType</Term>, <Term>restOperationType</Term><br/></dd>
  <dt><code>io_evitadb_external_api_rest_request_executed_operation_execution_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Doba provedení</strong>: Doba, za kterou server provede celou operaci REST po parsování a validaci, v milisekundách. Zahrnuje veškerou aplikační logiku obsluhy požadavku, včetně převodu vstupu pro evitaDB a provedení dotazu v evitaDB.<br/><br/><strong>Popisky:</strong> <Term>catalogName</Term>, <Term>entityType</Term>, <Term>httpMethod</Term>, <Term>operationId</Term>, <Term>responseStatus</Term>, <Term>restInstanceType</Term>, <Term>restOperationType</Term><br/></dd>
  <dt><code>io_evitadb_external_api_rest_request_executed_result_serialization_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Doba serializace výsledku</strong>: Doba převodu výsledku požadavku do výstupního JSON v milisekundách.<br/><br/><strong>Popisky:</strong> <Term>catalogName</Term>, <Term>entityType</Term>, <Term>httpMethod</Term>, <Term>operationId</Term>, <Term>responseStatus</Term>, <Term>restInstanceType</Term>, <Term>restOperationType</Term><br/></dd>
  <dt><code>io_evitadb_external_api_rest_request_executed_total</code> (COUNTER)</dt>
  <dd>Celkový počet zpracovaných požadavků REST<br/><br/><strong>Popisky:</strong> <Term>catalogName</Term>, <Term>entityType</Term>, <Term>httpMethod</Term>, <Term>operationId</Term>, <Term>responseStatus</Term>, <Term>restInstanceType</Term>, <Term>restOperationType</Term><br/></dd>
</dl>

#### Cache vzorců

<dl>
  <dt><code>io_evitadb_cache_formula_cache_mismatch_total</code> (COUNTER)</dt>
  <dd>Potvrzené neshody výsledků v cache vzorců<br/><br/><strong>Popisky:</strong> <Term>catalogName</Term>, <Term>entityType</Term>, <Term>formulaClass</Term><br/></dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_active</code> (GAUGE)</dt>
  <dd><strong>Dostupnost cache</strong>: Hodnota 1 znamená, že cache lze používat. Po vypnutí nebo potvrzené neshodě má metrika hodnotu 0.</dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_admissions</code> (COUNTER)</dt>
  <dd><strong>Přijetí jedinečných položek do cache</strong>: Počet přijetí jedinečných položek do cache od posledního hlášení metriky.</dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_duplicate_admissions</code> (COUNTER)</dt>
  <dd><strong>Duplicitní přijetí do cache</strong>: Počet duplicitních přijetí do cache od posledního hlášení metriky.</dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_duplicate_bytes</code> (COUNTER)</dt>
  <dd><strong>Velikost duplicitních výpočtů v bajtech</strong>: Objem dat duplicitních výpočtů v bajtech od posledního hlášení metriky.</dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_duplicate_compute_millis</code> (COUNTER)</dt>
  <dd><strong>Doba duplicitních výpočtů v milisekundách</strong>: Čas strávený duplicitními výpočty od posledního hlášení metriky v milisekundách.</dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_entries</code> (GAUGE)</dt>
  <dd><strong>Počet položek v cache</strong>: Počet položek uložených v cache v okamžiku měření.</dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_evicted_weight_bytes</code> (COUNTER)</dt>
  <dd><strong>Váha vyřazených položek v bajtech</strong>: Součet vah položek vyřazených z cache od posledního hlášení metriky v bajtech.</dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_evictions</code> (COUNTER)</dt>
  <dd><strong>Vyřazení z cache</strong>: Počet vyřazení z cache od posledního hlášení metriky.</dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_hits</code> (COUNTER)</dt>
  <dd><strong>Zásahy do cache</strong>: Počet případů, kdy cache obsahovala hledanou položku, od posledního hlášení metriky.</dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_maximum_weight_bytes</code> (GAUGE)</dt>
  <dd><strong>Maximální váha v bajtech</strong>: Horní limit celkové váhy položek v cache v okamžiku měření, v bajtech.</dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_mismatches</code> (COUNTER)</dt>
  <dd><strong>Potvrzené neshody</strong>: Počet potvrzených neshod od posledního hlášení metriky.</dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_misses</code> (COUNTER)</dt>
  <dd><strong>Nenalezené položky v cache</strong>: Počet případů, kdy cache neobsahovala hledanou položku, od posledního hlášení metriky.</dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_prefetch_bypasses</code> (COUNTER)</dt>
  <dd><strong>Vynechání cache při přednačtení</strong>: Počet vynechání cache kvůli přednačtení od posledního hlášení metriky.</dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_refused_oversized</code> (COUNTER)</dt>
  <dd><strong>Odmítnuté příliš velké položky</strong>: Počet položek, které cache kvůli jejich velikosti odmítla od posledního hlášení metriky.</dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_refused_unsized</code> (COUNTER)</dt>
  <dd><strong>Odmítnuté položky bez údaje o velikosti</strong>: Počet položek, které cache kvůli neznámé velikosti odmítla od posledního hlášení metriky.</dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_transaction_bypasses</code> (COUNTER)</dt>
  <dd><strong>Vynechání cache při transakci</strong>: Počet vynechání cache kvůli transakci od posledního hlášení metriky.</dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_verification_millis</code> (COUNTER)</dt>
  <dd><strong>Doba ověřování v milisekundách</strong>: Čas strávený ověřováním od posledního hlášení metriky v milisekundách.</dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_verified_hits</code> (COUNTER)</dt>
  <dd><strong>Ověřené zásahy do cache</strong>: Počet ověřených zásahů do cache od posledního hlášení metriky.</dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_weighted_size_bytes</code> (GAUGE)</dt>
  <dd><strong>Celková váha položek v bajtech</strong>: Součet vah položek uložených v cache v okamžiku měření, v bajtech.</dd>
</dl>

#### Dotaz

<dl>
  <dt><code>io_evitadb_query_entity_enrich_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>Doba obohacení entity v milisekundách<br/><br/><strong>Popisky:</strong> <Term>entityType</Term><br/></dd>
  <dt><code>io_evitadb_query_entity_enrich_records</code> (COUNTER)</dt>
  <dd><strong>Celkový počet obohacených záznamů</strong>: Celkový počet záznamů, které evitaDB obohatila.<br/><br/><strong>Popisky:</strong> <Term>entityType</Term><br/></dd>
  <dt><code>io_evitadb_query_entity_enrich_size_bytes</code> (HISTOGRAM)</dt>
  <dd><strong>Velikost doplněných dat v bajtech</strong>: Velikost dat, která evitaDB dodatečně načetla a doplnila, v bajtech.<br/><br/><strong>Popisky:</strong> <Term>entityType</Term><br/></dd>
  <dt><code>io_evitadb_query_entity_enrich_total</code> (COUNTER)</dt>
  <dd>Obohacená entita<br/><br/><strong>Popisky:</strong> <Term>entityType</Term><br/></dd>
  <dt><code>io_evitadb_query_entity_fetch_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>Doba načtení entity v milisekundách<br/><br/><strong>Popisky:</strong> <Term>entityType</Term><br/></dd>
  <dt><code>io_evitadb_query_entity_fetch_records</code> (COUNTER)</dt>
  <dd><strong>Celkový počet načtených záznamů</strong>: Celkový počet záznamů, které evitaDB načetla.<br/><br/><strong>Popisky:</strong> <Term>entityType</Term><br/></dd>
  <dt><code>io_evitadb_query_entity_fetch_size_bytes</code> (HISTOGRAM)</dt>
  <dd><strong>Velikost načtených dat v bajtech</strong>: Celková velikost načtených dat v bajtech.<br/><br/><strong>Popisky:</strong> <Term>entityType</Term><br/></dd>
  <dt><code>io_evitadb_query_entity_fetch_total</code> (COUNTER)</dt>
  <dd>Načtená entita<br/><br/><strong>Popisky:</strong> <Term>entityType</Term><br/></dd>
  <dt><code>io_evitadb_query_finished_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>Doba trvání dotazu v milisekundách<br/><br/><strong>Popisky:</strong> <Term>entityType</Term>, <Term>prefetched</Term><br/></dd>
  <dt><code>io_evitadb_query_finished_estimated</code> (HISTOGRAM)</dt>
  <dd><strong>Odhadovaná složitost dotazu</strong>: Odhadovaná složitost dotazu.<br/><br/><strong>Popisky:</strong> <Term>entityType</Term>, <Term>prefetched</Term><br/></dd>
  <dt><code>io_evitadb_query_finished_execution_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Doba provedení dotazu v milisekundách</strong>: Doba potřebná k vykonání vybraného plánu dotazu.<br/><br/><strong>Popisky:</strong> <Term>entityType</Term>, <Term>prefetched</Term><br/></dd>
  <dt><code>io_evitadb_query_finished_fetched</code> (HISTOGRAM)</dt>
  <dd><strong>Celkový počet načtených záznamů</strong>: Celkový počet záznamů načtených z datového úložiště (bez záznamů nalezených v cache).<br/><br/><strong>Popisky:</strong> <Term>entityType</Term>, <Term>prefetched</Term><br/></dd>
  <dt><code>io_evitadb_query_finished_fetched_size_bytes</code> (HISTOGRAM)</dt>
  <dd><strong>Velikost načtených dat v bajtech</strong>: Celková velikost načtených dat v bajtech.<br/><br/><strong>Popisky:</strong> <Term>entityType</Term>, <Term>prefetched</Term><br/></dd>
  <dt><code>io_evitadb_query_finished_found</code> (HISTOGRAM)</dt>
  <dd><strong>Celkový počet nalezených záznamů</strong>: Celkový počet záznamů, které odpovídají dotazu.<br/><br/><strong>Popisky:</strong> <Term>entityType</Term>, <Term>prefetched</Term><br/></dd>
  <dt><code>io_evitadb_query_finished_plan_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Doba plánování dotazu v milisekundách</strong>: Doba potřebná k sestavení všech variant plánu dotazu.<br/><br/><strong>Popisky:</strong> <Term>entityType</Term>, <Term>prefetched</Term><br/></dd>
  <dt><code>io_evitadb_query_finished_real</code> (HISTOGRAM)</dt>
  <dd><strong>Složitost filtru</strong>: Skutečná složitost dotazu.<br/><br/><strong>Popisky:</strong> <Term>entityType</Term>, <Term>prefetched</Term><br/></dd>
  <dt><code>io_evitadb_query_finished_returned</code> (HISTOGRAM)</dt>
  <dd><strong>Celkový počet vrácených záznamů</strong>: Celkový počet vrácených záznamů (zahrnutých ve výsledku).<br/><br/><strong>Popisky:</strong> <Term>entityType</Term>, <Term>prefetched</Term><br/></dd>
  <dt><code>io_evitadb_query_finished_scanned</code> (HISTOGRAM)</dt>
  <dd><strong>Celkový počet prohledaných záznamů</strong>: Celkový počet prohledaných záznamů (zahrnutých do výpočtu).<br/><br/><strong>Popisky:</strong> <Term>entityType</Term>, <Term>prefetched</Term><br/></dd>
  <dt><code>io_evitadb_query_finished_total</code> (COUNTER)</dt>
  <dd>Dokončený dotaz<br/><br/><strong>Popisky:</strong> <Term>entityType</Term>, <Term>prefetched</Term><br/></dd>
  <dt><code>io_evitadb_store_traffic_traffic_recorder_skipped_records_dropped_sessions</code> (COUNTER)</dt>
  <dd><strong>Zahozené relace</strong>: Počet celých relací, které evitaDB z tohoto důvodu zahodila od posledního hlášení metriky.<br/><br/><strong>Popisky:</strong> <Term>reason</Term><br/></dd>
  <dt><code>io_evitadb_store_traffic_traffic_recorder_skipped_records_missed_records</code> (COUNTER)</dt>
  <dd><strong>Neuložené záznamy</strong>: Počet záznamů provozu, které evitaDB z tohoto důvodu neuložila od posledního hlášení metriky.<br/><br/><strong>Popisky:</strong> <Term>reason</Term><br/></dd>
  <dt><code>io_evitadb_store_traffic_traffic_recorder_statistics_active_sessions</code> (GAUGE)</dt>
  <dd><strong>Aktivní relace</strong>: Počet běžících relací, které právě drží bloky off-heap paměti.</dd>
  <dt><code>io_evitadb_store_traffic_traffic_recorder_statistics_blocks_allocated</code> (COUNTER)</dt>
  <dd><strong>Alokované bloky paměti</strong>: Počet bloků off-heap paměti alokovaných od posledního hlášení metriky.</dd>
  <dt><code>io_evitadb_store_traffic_traffic_recorder_statistics_created_sessions</code> (COUNTER)</dt>
  <dd><strong>Vytvořené relace</strong>: Počet relací přijatých k záznamu od posledního hlášení metriky.</dd>
  <dt><code>io_evitadb_store_traffic_traffic_recorder_statistics_disk_buffer_used_bytes</code> (GAUGE)</dt>
  <dd><strong>Obsazená kapacita diskového bufferu v bajtech</strong>: Počet bajtů, které v kruhovém bufferu na disku zabírají právě uložené relace.</dd>
  <dt><code>io_evitadb_store_traffic_traffic_recorder_statistics_disk_bytes_appended</code> (COUNTER)</dt>
  <dd><strong>Bajty zapsané na disk</strong>: Počet bajtů zapsaných do kruhového bufferu na disku od posledního hlášení metriky.</dd>
  <dt><code>io_evitadb_store_traffic_traffic_recorder_statistics_disk_resident_sessions</code> (GAUGE)</dt>
  <dd><strong>Relace uložené na disku</strong>: Počet relací právě uložených v kruhovém bufferu na disku.</dd>
  <dt><code>io_evitadb_store_traffic_traffic_recorder_statistics_finalized_sessions_backlog</code> (GAUGE)</dt>
  <dd><strong>Uzavřené relace čekající na zápis</strong>: Počet uzavřených relací, které čekají na zápis na disk.</dd>
  <dt><code>io_evitadb_store_traffic_traffic_recorder_statistics_finished_sessions</code> (COUNTER)</dt>
  <dd><strong>Dokončené relace</strong>: Počet relací, které se od posledního hlášení metriky řádně uzavřely a zařadily do fronty k zápisu na disk.</dd>
  <dt><code>io_evitadb_store_traffic_traffic_recorder_statistics_recorded_records</code> (COUNTER)</dt>
  <dd><strong>Zachycené záznamy provozu</strong>: Počet záznamů provozu, které evitaDB úspěšně zachytila od posledního hlášení metriky.</dd>
  <dt><code>io_evitadb_store_traffic_traffic_recorder_statistics_total_memory_blocks</code> (GAUGE)</dt>
  <dd><strong>Celkový počet bloků paměti</strong>: Celkový počet bloků off-heap paměti dostupných pro záznam provozu.</dd>
  <dt><code>io_evitadb_store_traffic_traffic_recorder_statistics_used_memory_blocks</code> (GAUGE)</dt>
  <dd><strong>Využité bloky paměti</strong>: Počet právě využívaných bloků off-heap paměti. Hlavní ukazatel toho, jak moc je paměť vytížená.</dd>
</dl>

#### Relace

<dl>
  <dt><code>io_evitadb_session_closed_active_sessions</code> (GAUGE)</dt>
  <dd><strong>Počet stále aktivních relací</strong>: Kolik relací zůstalo aktivních při uzavření této relace.</dd>
  <dt><code>io_evitadb_session_closed_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>Doba trvání relace v milisekundách</dd>
  <dt><code>io_evitadb_session_closed_mutations</code> (HISTOGRAM)</dt>
  <dd><strong>Počet mutací v relaci</strong>: Počet mutací provedených během této relace.</dd>
  <dt><code>io_evitadb_session_closed_oldest_session_timestamp_seconds</code> (GAUGE)</dt>
  <dd><strong>Časové razítko nejstarší relace</strong>: Časové razítko nejstarší relace v okamžiku uzavření této relace.</dd>
  <dt><code>io_evitadb_session_closed_queries</code> (HISTOGRAM)</dt>
  <dd><strong>Počet dotazů provedených v relaci</strong>: Počet požadavků provedených během této relace.</dd>
  <dt><code>io_evitadb_session_closed_total</code> (COUNTER)</dt>
  <dd>Uzavřené relace</dd>
  <dt><code>io_evitadb_session_killed_total</code> (COUNTER)</dt>
  <dd>Ukončené relace</dd>
  <dt><code>io_evitadb_session_opened_total</code> (COUNTER)</dt>
  <dd>Otevřené relace</dd>
</dl>

#### Úložiště

<dl>
  <dt><code>io_evitadb_storage_catalog_checkpoint_cadence_milliseconds</code> (GAUGE)</dt>
  <dd><strong>Interval kontrolních bodů v milisekundách</strong>: Doba od dokončení předchozího kontrolního bodu. Metrika sama ukazuje jen to, jak často kontrolní body vznikají. U katalogu, do kterého se zapisuje zřídka, jsou hodnoty nad nastaveným intervalem běžné. Upozornění nastavte podle prodlevy do trvalého zápisu a při vyhodnocování sledujte obě metriky společně.</dd>
  <dt><code>io_evitadb_storage_catalog_checkpoint_fence_depth_milliseconds</code> (GAUGE)</dt>
  <dd><strong>Prodleva do trvalého zápisu v milisekundách</strong>: Jak dlouho nejstarší změna zahrnutá do kontrolního bodu čekala na trvalý zápis. Měření začíná koncem prvního kola, které trvalý zápis odložilo, tedy ještě před zahájením synchronizace s diskem. Prodleva určuje horní mez doby uchování záznamů ve WAL i množství záznamů, které je třeba při restartu přehrát. Pokud kolo vytvořilo kontrolní bod bez odkladu, je hodnota nulová.</dd>
  <dt><code>io_evitadb_storage_catalog_checkpoint_files_forced</code> (GAUGE)</dt>
  <dd><strong>Počet souborů synchronizovaných s diskem</strong>: Počet datových souborů, které kontrolní bod synchronizoval s fyzickým úložištěm.</dd>
  <dt><code>io_evitadb_storage_catalog_checkpoint_force_duration_milliseconds</code> (GAUGE)</dt>
  <dd><strong>Doba synchronizace s diskem v milisekundách</strong>: Doba potřebná k synchronizaci datových souborů s fyzickým úložištěm. Interval kontrolních bodů tuto režii rozkládá, protože synchronizace probíhá jednou za kontrolní bod místo při každém kole zápisu.</dd>
  <dt><code>io_evitadb_storage_catalog_checkpoint_total</code> (COUNTER)</dt>
  <dd>Kontrolní body katalogu.</dd>
  <dt><code>io_evitadb_storage_catalog_statistics_entity_collections</code> (GAUGE)</dt>
  <dd><strong>Počet kolekcí entit</strong>: Počet aktivních kolekcí entit (typů entit) v katalogu.</dd>
  <dt><code>io_evitadb_storage_catalog_statistics_occupied_disk_space_bytes</code> (GAUGE)</dt>
  <dd><strong>Celková velikost katalogu na disku v bajtech</strong>: Celkový prostor, který katalog zabírá na disku, v bajtech.</dd>
  <dt><code>io_evitadb_storage_catalog_statistics_oldest_catalog_version_timestamp_seconds</code> (GAUGE)</dt>
  <dd><strong>Časové razítko nejstarší dostupné verze katalogu v sekundách</strong>: Stáří této verze v sekundách určuje, jak daleko do minulosti se můžete vrátit.</dd>
  <dt><code>io_evitadb_storage_catalog_statistics_retained_history_size_bytes</code> (GAUGE)</dt>
  <dd><strong>Velikost uchovávané historie v bajtech</strong>: Místo na disku, které nad rámec aktivní datové sady zabírají historické soubory pro time travel. Když je time travel vypnutý, je hodnota nulová. Horní mez určuje nastavení `timeTravelSizeLimitBytes`.</dd>
  <dt><code>io_evitadb_storage_data_file_compact_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>Doba kompakce OffsetIndexu.<br/><br/><strong>Popisky:</strong> <Term>fileType</Term>, <Term>name</Term><br/></dd>
  <dt><code>io_evitadb_storage_data_file_compact_total</code> (COUNTER)</dt>
  <dd>Kompakce OffsetIndexu.<br/><br/><strong>Popisky:</strong> <Term>fileType</Term>, <Term>name</Term><br/></dd>
  <dt><code>io_evitadb_storage_observable_output_change_occupied_memory_bytes</code> (GAUGE)</dt>
  <dd><strong>Paměť obsazená vypůjčenými a volnými buffery pro rámce v bajtech</strong>: Celková velikost vypůjčených a volných polí ve sdíleném poolu bufferů pro rámce v celé JVM, v bajtech.</dd>
  <dt><code>io_evitadb_storage_observable_output_change_opened_buffers</code> (GAUGE)</dt>
  <dd><strong>Počet vypůjčených a volných bufferů pro rámce</strong>: Celkový počet vypůjčených a volných polí ve sdíleném poolu bufferů pro rámce v celé JVM.</dd>
  <dt><code>io_evitadb_storage_observable_output_change_total</code> (COUNTER)</dt>
  <dd>Alokace a vyřazení sdílených bufferů pro rámce.</dd>
  <dt><code>io_evitadb_storage_offset_index_flush_active_disk_size_bytes</code> (GAUGE)</dt>
  <dd><strong>Velikost aktivní části na disku v bajtech</strong>: Velikost aktivní části OffsetIndexu na disku v bajtech.<br/><br/><strong>Popisky:</strong> <Term>fileType</Term>, <Term>name</Term><br/></dd>
  <dt><code>io_evitadb_storage_offset_index_flush_active_records</code> (GAUGE)</dt>
  <dd><strong>Počet aktivních záznamů</strong>: Počet aktivních (přístupných) záznamů v OffsetIndexu.<br/><br/><strong>Popisky:</strong> <Term>fileType</Term>, <Term>name</Term><br/></dd>
  <dt><code>io_evitadb_storage_offset_index_flush_disk_size_bytes</code> (GAUGE)</dt>
  <dd><strong>Velikost na disku v bajtech</strong>: Velikost OffsetIndexu na disku v bajtech.<br/><br/><strong>Popisky:</strong> <Term>fileType</Term>, <Term>name</Term><br/></dd>
  <dt><code>io_evitadb_storage_offset_index_flush_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>Doba zápisu OffsetIndexu na disk.<br/><br/><strong>Popisky:</strong> <Term>fileType</Term>, <Term>name</Term><br/></dd>
  <dt><code>io_evitadb_storage_offset_index_flush_estimated_memory_size_bytes</code> (GAUGE)</dt>
  <dd><strong>Odhad velikosti v paměti v bajtech</strong>: Odhadovaná velikost OffsetIndexu v paměti v bajtech.<br/><br/><strong>Popisky:</strong> <Term>fileType</Term>, <Term>name</Term><br/></dd>
  <dt><code>io_evitadb_storage_offset_index_flush_max_record_size</code> (GAUGE)</dt>
  <dd><strong>Největší záznam v bajtech</strong>: Velikost největšího záznamu v OffsetIndexu v bajtech.<br/><br/><strong>Popisky:</strong> <Term>fileType</Term>, <Term>name</Term><br/></dd>
  <dt><code>io_evitadb_storage_offset_index_flush_oldest_record_timestamp_seconds</code> (GAUGE)</dt>
  <dd><strong>Časové razítko nejstaršího nezapsaného záznamu v sekundách</strong>: Časové razítko nejstaršího záznamu v paměti, který ještě není zapsaný na disku, v sekundách.<br/><br/><strong>Popisky:</strong> <Term>fileType</Term>, <Term>name</Term><br/></dd>
  <dt><code>io_evitadb_storage_offset_index_flush_total</code> (COUNTER)</dt>
  <dd>Zápisy OffsetIndexu na disk.<br/><br/><strong>Popisky:</strong> <Term>fileType</Term>, <Term>name</Term><br/></dd>
  <dt><code>io_evitadb_storage_offset_index_history_kept_oldest_record_timestamp_seconds</code> (GAUGE)</dt>
  <dd><strong>Časové razítko nejstarších dat katalogu v paměti v sekundách</strong>: Časové razítko nejstarších dat verze katalogu, která evitaDB drží v paměti, v sekundách. Data z dřívějších verzí zajišťují izolaci SNAPSHOT pro otevřené relace, které stále pracují se staršími verzemi katalogu. Pokud evitaDB žádná taková data neuchovává, je hodnota nulová.<br/><br/><strong>Popisky:</strong> <Term>fileType</Term>, <Term>name</Term><br/></dd>
  <dt><code>io_evitadb_storage_offset_index_non_flushed_record_size_bytes</code> (GAUGE)</dt>
  <dd><strong>Velikost záznamů čekajících na zápis v bajtech</strong>: Velikost záznamů v OffsetIndexu, které čekají na zápis na disk, v bajtech.<br/><br/><strong>Popisky:</strong> <Term>fileType</Term>, <Term>name</Term><br/></dd>
  <dt><code>io_evitadb_storage_offset_index_non_flushed_records</code> (GAUGE)</dt>
  <dd><strong>Počet záznamů čekajících na zápis</strong>: Počet záznamů v OffsetIndexu, které ještě nejsou zapsané na disku.<br/><br/><strong>Popisky:</strong> <Term>fileType</Term>, <Term>name</Term><br/></dd>
  <dt><code>io_evitadb_storage_offset_index_record_type_count_changed_records</code> (GAUGE)</dt>
  <dd><strong>Počet záznamů</strong>: Celkový počet záznamů daného typu v OffsetIndexu.<br/><br/><strong>Popisky:</strong> <Term>fileType</Term>, <Term>name</Term>, <Term>recordType</Term><br/></dd>
  <dt><code>io_evitadb_storage_read_only_handle_closed_total</code> (COUNTER)</dt>
  <dd>Uzavřené souborové deskriptory pro čtení.<br/><br/><strong>Popisky:</strong> <Term>fileType</Term>, <Term>name</Term><br/></dd>
  <dt><code>io_evitadb_storage_read_only_handle_opened_total</code> (COUNTER)</dt>
  <dd>Otevřené souborové deskriptory pro čtení.<br/><br/><strong>Popisky:</strong> <Term>fileType</Term>, <Term>name</Term><br/></dd>
</dl>

#### Systém

<dl>
  <dt><code>io_evitadb_system_background_task_finished_total</code> (COUNTER)</dt>
  <dd>Dokončené úlohy na pozadí<br/><br/><strong>Popisky:</strong> <Term>taskName</Term><br/></dd>
  <dt><code>io_evitadb_system_background_task_rejected_total</code> (COUNTER)</dt>
  <dd>Odmítnuté úlohy na pozadí<br/><br/><strong>Popisky:</strong> <Term>taskName</Term><br/></dd>
  <dt><code>io_evitadb_system_background_task_started_total</code> (COUNTER)</dt>
  <dd>Zahájené úlohy na pozadí<br/><br/><strong>Popisky:</strong> <Term>taskName</Term><br/></dd>
  <dt><code>io_evitadb_system_background_task_timed_out_timed_out_tasks</code> (COUNTER)</dt>
  <dd><strong>Úlohy zrušené po vypršení časového limitu</strong>: Počet úloh, které systém po vypršení časového limitu zrušil.<br/><br/><strong>Popisky:</strong> <Term>taskName</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_catalogs</code> (GAUGE)</dt>
  <dd><strong>Počet katalogů</strong>: Počet přístupných katalogů spravovaných touto instancí evitaDB.<br/><br/><strong>Popisky:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_close_sessions_after_seconds_of_inactivity</code> (GAUGE)</dt>
  <dd><strong>Uzavírání neaktivních relací</strong>: Počet sekund nečinnosti, po kterých evitaDB relaci uzavře.<br/><br/><strong>Popisky:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_compaction_file_size_threshold_bytes</code> (GAUGE)</dt>
  <dd><strong>Minimální velikost souboru pro kompakci v bajtech</strong>: Nastavená minimální velikost souboru v bajtech, od které může začít kompakce (`storage.fileSizeCompactionThresholdBytes`).<br/><br/><strong>Popisky:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_compaction_minimal_active_record_share_percent</code> (GAUGE)</dt>
  <dd><strong>Minimální podíl aktivních záznamů v souboru v procentech</strong>: Nastavená hranice podílu aktivních záznamů pro spuštění kompakce (`storage.minimalActiveRecordShare`).<br/><br/><strong>Popisky:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_corrupted_catalogs</code> (GAUGE)</dt>
  <dd><strong>Počet poškozených katalogů</strong>: Počet poškozených katalogů, které evitaDB nedokázala načíst.<br/><br/><strong>Popisky:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_inactive_catalogs</code> (GAUGE)</dt>
  <dd><strong>Počet neaktivních katalogů</strong>: Počet katalogů v adresáři úložiště této instance evitaDB, které nejsou přístupné, protože nejsou načtené v paměti.<br/><br/><strong>Popisky:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_query_timeout_seconds</code> (GAUGE)</dt>
  <dd><strong>Časový limit požadavku pouze pro čtení v sekundách</strong>: Časový limit požadavku pouze pro čtení, přepočtený z nastavení `server.queryTimeoutInMilliseconds` na sekundy.<br/><br/><strong>Popisky:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_read_only_handles_limit</code> (GAUGE)</dt>
  <dd><strong>Maximální počet otevřených deskriptorů pro čtení</strong>: Limit počtu otevřených souborových deskriptorů pro čtení podle nastavení `storage.maxOpenedReadHandles`.<br/><br/><strong>Popisky:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_request_max_threads</code> (GAUGE)</dt>
  <dd><strong>Maximální počet vláken pro požadavky pouze pro čtení</strong>: Limit počtu vláken pro obsluhu požadavků pouze pro čtení podle nastavení `server.requestThreadPool.maxThreadCount`.<br/><br/><strong>Popisky:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_request_max_threads_queue_size</code> (GAUGE)</dt>
  <dd><strong>Maximální velikost fronty požadavků pouze pro čtení</strong>: Kapacita fronty pro obsluhu požadavků pouze pro čtení podle nastavení `server.requestThreadPool.queueSize`.<br/><br/><strong>Popisky:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_service_max_threads</code> (GAUGE)</dt>
  <dd><strong>Maximální počet vláken pro servisní úlohy</strong>: Nastavený limit pro maximální počet vláken pro servisní úlohy (`server.serviceThreadPool.maxThreadCount`).<br/><br/><strong>Popisky:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_service_max_threads_queue_size</code> (GAUGE)</dt>
  <dd><strong>Maximální velikost fronty pro servisní úlohy</strong>: Nastavený limit pro maximální velikost fronty pro servisní úlohy (`server.serviceThreadPool.queueSize`).<br/><br/><strong>Popisky:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_session_max_inactive_age_seconds</code> (GAUGE)</dt>
  <dd><strong>Maximální doba nečinnosti relace v sekundách</strong>: Nastavená mez nečinnosti relace v sekundách (`server.closeSessionsAfterSecondsOfInactivity`).<br/><br/><strong>Popisky:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_time_travel_enabled</code> (GAUGE)</dt>
  <dd><strong>Time travel</strong>: Příznak udává, zda je time travel zapnutý.<br/><br/><strong>Popisky:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_time_travel_size_limit_bytes</code> (GAUGE)</dt>
  <dd><strong>Limit velikosti historie pro time travel v bajtech</strong>: Nastavený limit místa na disku, které smí v každém katalogu zabrat historie nad rámec aktivní datové sady (`storage.timeTravelSizeLimitBytes`). Záporná hodnota znamená, že velikost historie je neomezená.<br/><br/><strong>Popisky:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_total</code> (COUNTER)</dt>
  <dd>Celkový počet spuštění evitaDB<br/><br/><strong>Popisky:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_traffic_recording_enabled</code> (GAUGE)</dt>
  <dd><strong>Záznam provozu</strong>: Příznak udává, zda je záznam provozu zapnutý.<br/><br/><strong>Popisky:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_transaction_flush_frequency_in_millis</code> (GAUGE)</dt>
  <dd><strong>Interval zápisu transakcí</strong>: Interval zápisu transakcí na disk v milisekundách.<br/><br/><strong>Popisky:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_transaction_max_threads</code> (GAUGE)</dt>
  <dd><strong>Maximální počet vláken pro požadavky na čtení/zápis</strong>: Nastavený limit pro maximální počet vláken pro požadavky na čtení/zápis (`server.transactionThreadPool.maxThreadCount`).<br/><br/><strong>Popisky:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_transaction_max_threads_queue_size</code> (GAUGE)</dt>
  <dd><strong>Maximální velikost fronty pro požadavky na čtení/zápis</strong>: Nastavený limit pro maximální velikost fronty pro požadavky na čtení/zápis (`server.transactionThreadPool.queueSize`).<br/><br/><strong>Popisky:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_transaction_memory_buffer_limit_size_bytes</code> (GAUGE)</dt>
  <dd><strong>Velikost bufferu off-heap paměti pro transakce v bajtech</strong>: Nastavený limit velikosti bufferu off-heap paměti pro transakce v bajtech (`transaction.transactionMemoryBufferLimitSizeBytes`).<br/><br/><strong>Popisky:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_transaction_memory_regions</code> (GAUGE)</dt>
  <dd><strong>Počet regionů off-heap paměti pro transakce</strong>: Nastavený limit počtu regionů off-heap paměti pro transakce (`transaction.transactionMemoryRegionCount`).<br/><br/><strong>Popisky:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_transaction_timeout_seconds</code> (GAUGE)</dt>
  <dd><strong>Časový limit požadavku na čtení a zápis v sekundách</strong>: Časový limit požadavku na čtení a zápis, přepočtený z nastavení `server.transactionTimeoutInMilliseconds` na sekundy.<br/><br/><strong>Popisky:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_wal_max_file_count_kept</code> (GAUGE)</dt>
  <dd><strong>Maximální počet uchovávaných souborů WAL</strong>: Nastavený limit počtu uchovávaných souborů WAL (`transaction.walFileCountKept`).<br/><br/><strong>Popisky:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_wal_max_file_size_bytes</code> (GAUGE)</dt>
  <dd><strong>Maximální velikost souboru WAL v bajtech</strong>: Nastavený limit velikosti souboru WAL v bajtech (`transaction.walFileSizeBytes`).<br/><br/><strong>Popisky:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_request_thread_pool_statistics_active</code> (GAUGE)</dt>
  <dd><strong>Aktivní úlohy</strong>: Přibližný počet vláken, která právě vykonávají úlohy</dd>
  <dt><code>io_evitadb_system_request_thread_pool_statistics_completed</code> (COUNTER)</dt>
  <dd><strong>Dokončené úlohy</strong>: Počet úloh dokončených od předchozího měření. Sběr metrik tyto přírůstky sčítá v celkovém počítadle dokončených úloh.</dd>
  <dt><code>io_evitadb_system_request_thread_pool_statistics_largest_pool_size</code> (GAUGE)</dt>
  <dd><strong>Dosud nejvyšší počet vláken</strong>: Nejvyšší počet vláken, která byla kdy současně v thread poolu.</dd>
  <dt><code>io_evitadb_system_request_thread_pool_statistics_pool_core</code> (GAUGE)</dt>
  <dd><strong>Minimální počet vláken</strong>: Základní počet vláken v thread poolu.</dd>
  <dt><code>io_evitadb_system_request_thread_pool_statistics_pool_max</code> (GAUGE)</dt>
  <dd><strong>Maximální počet vláken</strong>: Nejvyšší povolený počet vláken v thread poolu.</dd>
  <dt><code>io_evitadb_system_request_thread_pool_statistics_pool_size</code> (GAUGE)</dt>
  <dd><strong>Aktuální počet vláken</strong>: Počet vláken, která právě patří do thread poolu.</dd>
  <dt><code>io_evitadb_system_request_thread_pool_statistics_queue_remaining</code> (GAUGE)</dt>
  <dd><strong>Zbývající kapacita fronty</strong>: Přibližný počet dalších úloh, které může vykonavatel zařadit do fronty. U thread poolů pro požadavky a transakce jde o rezervu do nastaveného měkkého limitu fronty. U plánovaných úloh jde o zbývající kapacitu fronty vykonavatele.</dd>
  <dt><code>io_evitadb_system_request_thread_pool_statistics_queued</code> (GAUGE)</dt>
  <dd><strong>Úlohy ve frontě</strong>: Přibližný počet úloh ve frontě čekajících na provedení</dd>
  <dt><code>io_evitadb_system_ring_buffer_statistics_items_accepted</code> (COUNTER)</dt>
  <dd><strong>Přijaté položky</strong>: Celkový počet položek přijatých do bufferu od jeho vytvoření.</dd>
  <dt><code>io_evitadb_system_ring_buffer_statistics_items_available</code> (GAUGE)</dt>
  <dd><strong>Dostupné položky</strong>: Počet položek, které lze právě procházet nebo kopírovat v mezích platné koncové hranice bufferu.</dd>
  <dt><code>io_evitadb_system_ring_buffer_statistics_items_copied</code> (COUNTER)</dt>
  <dd><strong>Zkopírované položky</strong>: Celkový počet položek, které se z bufferu zkopírovaly od jeho vytvoření.</dd>
  <dt><code>io_evitadb_system_ring_buffer_statistics_items_present</code> (GAUGE)</dt>
  <dd><strong>Položky v bufferu</strong>: Počet položek, které jsou právě v bufferu.</dd>
  <dt><code>io_evitadb_system_ring_buffer_statistics_items_scanned</code> (COUNTER)</dt>
  <dd><strong>Procházené položky</strong>: Celkový počet položek, které operace forEach prošly od vytvoření bufferu.</dd>
  <dt><code>io_evitadb_system_scheduled_executor_statistics_active</code> (GAUGE)</dt>
  <dd><strong>Aktivní úlohy</strong>: Přibližný počet vláken, která právě vykonávají úlohy</dd>
  <dt><code>io_evitadb_system_scheduled_executor_statistics_completed</code> (COUNTER)</dt>
  <dd><strong>Dokončené úlohy</strong>: Počet úloh dokončených od předchozího měření. Sběr metrik tyto přírůstky sčítá v celkovém počítadle dokončených úloh.</dd>
  <dt><code>io_evitadb_system_scheduled_executor_statistics_largest_pool_size</code> (GAUGE)</dt>
  <dd><strong>Dosud nejvyšší počet vláken</strong>: Nejvyšší počet vláken, která byla kdy současně v thread poolu.</dd>
  <dt><code>io_evitadb_system_scheduled_executor_statistics_pool_core</code> (GAUGE)</dt>
  <dd><strong>Minimální počet vláken</strong>: Základní počet vláken v thread poolu.</dd>
  <dt><code>io_evitadb_system_scheduled_executor_statistics_pool_max</code> (GAUGE)</dt>
  <dd><strong>Maximální počet vláken</strong>: Nejvyšší povolený počet vláken v thread poolu.</dd>
  <dt><code>io_evitadb_system_scheduled_executor_statistics_pool_size</code> (GAUGE)</dt>
  <dd><strong>Aktuální počet vláken</strong>: Počet vláken, která právě patří do thread poolu.</dd>
  <dt><code>io_evitadb_system_scheduled_executor_statistics_queue_remaining</code> (GAUGE)</dt>
  <dd><strong>Zbývající kapacita fronty</strong>: Přibližný počet dalších úloh, které může vykonavatel zařadit do fronty. U thread poolů pro požadavky a transakce jde o rezervu do nastaveného měkkého limitu fronty. U plánovaných úloh jde o zbývající kapacitu fronty vykonavatele.</dd>
  <dt><code>io_evitadb_system_scheduled_executor_statistics_queued</code> (GAUGE)</dt>
  <dd><strong>Úlohy ve frontě</strong>: Přibližný počet úloh ve frontě čekajících na provedení</dd>
  <dt><code>io_evitadb_system_transaction_thread_pool_statistics_active</code> (GAUGE)</dt>
  <dd><strong>Aktivní úlohy</strong>: Přibližný počet vláken, která právě vykonávají úlohy</dd>
  <dt><code>io_evitadb_system_transaction_thread_pool_statistics_completed</code> (COUNTER)</dt>
  <dd><strong>Dokončené úlohy</strong>: Počet úloh dokončených od předchozího měření. Sběr metrik tyto přírůstky sčítá v celkovém počítadle dokončených úloh.</dd>
  <dt><code>io_evitadb_system_transaction_thread_pool_statistics_largest_pool_size</code> (GAUGE)</dt>
  <dd><strong>Dosud nejvyšší počet vláken</strong>: Nejvyšší počet vláken, která byla kdy současně v thread poolu.</dd>
  <dt><code>io_evitadb_system_transaction_thread_pool_statistics_pool_core</code> (GAUGE)</dt>
  <dd><strong>Minimální počet vláken</strong>: Základní počet vláken v thread poolu.</dd>
  <dt><code>io_evitadb_system_transaction_thread_pool_statistics_pool_max</code> (GAUGE)</dt>
  <dd><strong>Maximální počet vláken</strong>: Nejvyšší povolený počet vláken v thread poolu.</dd>
  <dt><code>io_evitadb_system_transaction_thread_pool_statistics_pool_size</code> (GAUGE)</dt>
  <dd><strong>Aktuální počet vláken</strong>: Počet vláken, která právě patří do thread poolu.</dd>
  <dt><code>io_evitadb_system_transaction_thread_pool_statistics_queue_remaining</code> (GAUGE)</dt>
  <dd><strong>Zbývající kapacita fronty</strong>: Přibližný počet dalších úloh, které může vykonavatel zařadit do fronty. U thread poolů pro požadavky a transakce jde o rezervu do nastaveného měkkého limitu fronty. U plánovaných úloh jde o zbývající kapacitu fronty vykonavatele.</dd>
  <dt><code>io_evitadb_system_transaction_thread_pool_statistics_queued</code> (GAUGE)</dt>
  <dd><strong>Úlohy ve frontě</strong>: Přibližný počet úloh ve frontě čekajících na provedení</dd>
</dl>

#### Transakce

<dl>
  <dt><code>io.evitadb.transaction.WalStatistics.oldestWalEntryTimestampSeconds</code> (GAUGE)</dt>
  <dd><strong>Časové razítko nejstaršího záznamu WAL</strong>: Časové razítko nejstaršího záznamu WAL v souborech WAL (aktivních nebo historických).</dd>
  <dt><code>io.evitadb.transaction.WalStatistics.oldestWalEntryTimestampSeconds</code> (GAUGE)</dt>
  <dd><strong>Časové razítko nejstaršího záznamu WAL</strong>: Časové razítko nejstaršího záznamu WAL v souborech WAL (aktivních nebo historických).</dd>
  <dt><code>io_evitadb_transaction_catalog_goes_live_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>Doba přechodu katalogu do provozu</dd>
  <dt><code>io_evitadb_transaction_catalog_goes_live_total</code> (COUNTER)</dt>
  <dd>Počet vyvolání přechodu katalogu do provozu</dd>
  <dt><code>io_evitadb_transaction_isolated_wal_file_closed_total</code> (COUNTER)</dt>
  <dd>Uzavřené soubory izolovaného úložiště WAL.</dd>
  <dt><code>io_evitadb_transaction_isolated_wal_file_opened_total</code> (COUNTER)</dt>
  <dd>Otevřené soubory izolovaného úložiště WAL.</dd>
  <dt><code>io_evitadb_transaction_new_catalog_version_propagated_collapsed_transactions</code> (COUNTER)</dt>
  <dd><strong>Transakce promítnuté do aktuálního pohledu</strong>: Počet transakcí, jejichž změny se při jediném přechodu promítly do aktuálního pohledu.</dd>
  <dt><code>io_evitadb_transaction_new_catalog_version_propagated_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>Doba zpřístupnění nové verze katalogu v milisekundách</dd>
  <dt><code>io_evitadb_transaction_new_catalog_version_propagated_total</code> (COUNTER)</dt>
  <dd>Zpřístupněné verze katalogu</dd>
  <dt><code>io_evitadb_transaction_off_heap_memory_allocation_change_allocated_memory_bytes</code> (GAUGE)</dt>
  <dd><strong>Alokovaná paměť v bajtech</strong>: Množství paměti alokované pro off-heap úložiště v bajtech.</dd>
  <dt><code>io_evitadb_transaction_off_heap_memory_allocation_change_used_memory_bytes</code> (GAUGE)</dt>
  <dd><strong>Využitá paměť v bajtech</strong>: Množství paměti využité pro off-heap úložiště v bajtech.</dd>
  <dt><code>io_evitadb_transaction_transaction_accepted_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>Doba řešení konfliktu v milisekundách<br/><br/><strong>Popisky:</strong> <Term>resolution</Term><br/></dd>
  <dt><code>io_evitadb_transaction_transaction_accepted_total</code> (COUNTER)</dt>
  <dd>Přijaté transakce<br/><br/><strong>Popisky:</strong> <Term>resolution</Term><br/></dd>
  <dt><code>io_evitadb_transaction_transaction_appended_to_wal_appended_atomic_mutations</code> (COUNTER)</dt>
  <dd><strong>Zapsané atomické mutace</strong>: Počet atomických mutací (mutací schématu, schématu katalogu nebo entit) zapsaných do sdíleného WAL.</dd>
  <dt><code>io_evitadb_transaction_transaction_appended_to_wal_appended_wal_bytes</code> (COUNTER)</dt>
  <dd><strong>Velikost zápisu do WAL v bajtech</strong>: Objem dat zapsaných do WAL v bajtech.</dd>
  <dt><code>io_evitadb_transaction_transaction_appended_to_wal_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>Doba zápisu transakce do sdíleného WAL v milisekundách</dd>
  <dt><code>io_evitadb_transaction_transaction_appended_to_wal_total</code> (COUNTER)</dt>
  <dd>Transakce zapsané do WAL</dd>
  <dt><code>io_evitadb_transaction_transaction_conflict_total</code> (COUNTER)</dt>
  <dd>Zjištěné konflikty transakcí<br/><br/><strong>Popisky:</strong> <Term>conflictPolicy</Term>, <Term>conflictScope</Term>, <Term>resolutionLayer</Term><br/></dd>
  <dt><code>io_evitadb_transaction_transaction_finished_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>Doba trvání transakce v milisekundách<br/><br/><strong>Popisky:</strong> <Term>resolution</Term><br/></dd>
  <dt><code>io_evitadb_transaction_transaction_finished_oldest_transaction_timestamp_seconds</code> (GAUGE)</dt>
  <dd><strong>Časové razítko nejstarší transakce</strong>: Časové razítko nejstarší nedokončené (běžící) transakce v katalogu.<br/><br/><strong>Popisky:</strong> <Term>resolution</Term><br/></dd>
  <dt><code>io_evitadb_transaction_transaction_finished_total</code> (COUNTER)</dt>
  <dd>Dokončené transakce<br/><br/><strong>Popisky:</strong> <Term>resolution</Term><br/></dd>
  <dt><code>io_evitadb_transaction_transaction_incorporated_to_trunk_collapsed_transactions</code> (COUNTER)</dt>
  <dd><strong>Transakce začleněné do sdílených datových struktur</strong>: N/A</dd>
  <dt><code>io_evitadb_transaction_transaction_incorporated_to_trunk_incorporation_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>Doba začlenění v milisekundách</dd>
  <dt><code>io_evitadb_transaction_transaction_incorporated_to_trunk_processed_atomic_mutations</code> (COUNTER)</dt>
  <dd><strong>Zpracované atomické mutace</strong>: N/A</dd>
  <dt><code>io_evitadb_transaction_transaction_incorporated_to_trunk_processed_local_mutations</code> (COUNTER)</dt>
  <dd><strong>Zpracované lokální mutace</strong>: N/A</dd>
  <dt><code>io_evitadb_transaction_transaction_processed_lag_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Zpoždění transakce</strong>: Doba od commitu do promítnutí změn transakce do sdíleného pohledu, kde jsou viditelné pro všechny nové relace.</dd>
  <dt><code>io_evitadb_transaction_transaction_queued_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>Doba čekání transakce ve frontě.<br/><br/><strong>Popisky:</strong> <Term>stage</Term><br/></dd>
  <dt><code>io_evitadb_transaction_transaction_started_total</code> (COUNTER)</dt>
  <dd>Zahájené transakce</dd>
  <dt><code>io_evitadb_transaction_wal_cache_size_changed_locations_cached</code> (GAUGE)</dt>
  <dd><strong>Pozice v souboru WAL uložené v cache</strong>: Celkový počet pozic ve sdíleném souboru WAL, které cache uchovává pro rychlé vyhledávání mutací.</dd>
  <dt><code>io_evitadb_transaction_wal_rotation_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>Doba rotace WAL v milisekundách</dd>
  <dt><code>io_evitadb_transaction_wal_rotation_total</code> (COUNTER)</dt>
  <dd>Rotace WAL</dd>
</dl>

#### Statické metriky

<dl>
  <dt><code>io_evitadb_build_info</code> (INFO)</dt>
  <dd><strong>Informace o sestavení evitaDB</strong>: Konstantní metrika typu <code>info</code> uvádí verzi běžícího serveru, zkrácený hash commitu v Gitu a verzi JVM. Nasazení tak můžete sledovat přímo z metrik.<br/><br/><strong>Popisky:</strong> <Term>version</Term>, <Term>commit</Term>, <Term>java_version</Term><br/></dd>
  <dt><code>io_evitadb_probe_health_problem</code> (GAUGE)</dt>
  <dd><strong>Indikátor provozního problému</strong>: Má hodnotu <code>1</code>, dokud daný problém trvá, a po jeho odeznění se vrátí na <code>0</code>.<br/><br/><strong>Popisky:</strong> <Term>problem_type</Term><br/></dd>
  <dt><code>io_evitadb_probe_api_readiness</code> (GAUGE)</dt>
  <dd><strong>Připravenost API</strong>: Hodnota <code>1</code> znamená, že dané externí API může přijímat požadavky, což ověřuje interní kontrola přes HTTP. Jinak má metrika hodnotu <code>0</code>.<br/><br/><strong>Popisky:</strong> <Term>api_type</Term><br/></dd>
  <dt><code>jvm_errors_total</code> (COUNTER)</dt>
  <dd><strong>Chyby JVM</strong>: Celkový počet interních chyb JVM podle typu chyby.<br/><br/><strong>Popisky:</strong> <Term>error_type</Term><br/></dd>
  <dt><code>io_evitadb_errors_total</code> (COUNTER)</dt>
  <dd><strong>Chyby evitaDB</strong>: Celkový počet interních chyb evitaDB podle typu chyby.<br/><br/><strong>Popisky:</strong> <Term>error_type</Term><br/></dd>
  <dt><code>io_evitadb_client_errors_total</code> (COUNTER)</dt>
  <dd><strong>Chyby klienta</strong>: Celkový počet výjimek <code>EvitaInvalidUsageException</code>, které vyvolaly požadavky klientů, podle typu chyby.<br/><br/><strong>Popisky:</strong> <Term>error_type</Term><br/></dd>
</dl>

