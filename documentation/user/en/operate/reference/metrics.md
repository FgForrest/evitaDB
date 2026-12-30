### Metrics

<UsedTerms>
  <h4>Labels used in metrics</h4>
  <dl>
    <dt>api</dt>
    <dd><strong>API type</strong>: The identification of the API being called.</dd>
    <dt>api_type</dt>
    <dd><strong>API type</strong>: External API whose readiness is being reported (REST, GraphQL, gRPC, ...).</dd>
    <dt>area</dt>
    <dd><strong>Area</strong>: Area for which events are published.</dd>
    <dt>buildType</dt>
    <dd><strong>Build type</strong>: Type of the instance build: NEW or REFRESH</dd>
    <dt>catalogName</dt>
    <dd><strong>Catalog</strong>: The name of the catalog to which this event/metric is associated.</dd>
    <dt>catalogName</dt>
    <dd><strong>Catalog name</strong>: Catalog schema name from the verification context.</dd>
    <dt>commit</dt>
    <dd><strong>Commit hash</strong>: Abbreviated Git commit hash injected into the manifest at build time.</dd>
    <dt>conflictPolicy</dt>
    <dd><strong>Conflict policy</strong>: The coarse conflict policy (NONE/CATALOG/COLLECTION/ENTITY) in force for the conflicting scope.</dd>
    <dt>conflictScope</dt>
    <dd><strong>Conflict scope</strong>: The granularity of the conflicting key (e.g. entity, attribute, price, reference).</dd>
    <dt>dimension</dt>
    <dd><strong>Prometheus dimension</strong>: Name of the dimension under which an exported query label appears on the query metrics (the sanitized configured name).</dd>
    <dt>direction</dt>
    <dd><strong>GOAWAY direction</strong>: SENT when the server closed the connection, RECEIVED when the peer did.</dd>
    <dt>entityType</dt>
    <dd><strong>Entity type</strong>: The name of the related entity type (collection).</dd>
    <dt>entityType</dt>
    <dd><strong>Entity type</strong>: Entity type from the verification request.</dd>
    <dt>errorCode</dt>
    <dd><strong>GOAWAY error code</strong>: The RFC 9113 error code carried by the GOAWAY frame, for example ENHANCE_YOUR_CALM(11).</dd>
    <dt>error_type</dt>
    <dd><strong>Error type</strong>: Class of the error being counted.</dd>
    <dt>fileType</dt>
    <dd><strong>File type</strong>: The type of the file that was flushed. One of: CATALOG, ENTITY_COLLECTION, WAL, or BOOTSTRAP</dd>
    <dt>formulaClass</dt>
    <dd><strong>Formula class</strong>: Fully qualified class name of the cached formula or extra-result computer whose result differed.</dd>
    <dt>graphQLInstanceType</dt>
    <dd><strong>GraphQL instance type</strong>: Domain of the GraphQL API used in connection with this event/metric: SYSTEM, SCHEMA, or DATA</dd>
    <dt>graphQLOperationType</dt>
    <dd><strong>GraphQL operation type</strong>: The type of operation specified in the GQL request: QUERY, MUTATION, or SUBSCRIPTION.</dd>
    <dt>grpcResponseStatus</dt>
    <dd><strong>gRPC response status</strong>: State of the gRPC response (OK, ERROR, or CANCELLED).</dd>
    <dt>httpMethod</dt>
    <dd><strong>HTTP method</strong>: The HTTP method of the request.</dd>
    <dt>httpStatusCode</dt>
    <dd><strong>HTTP status code</strong>: The HTTP response status code that was sent to client.</dd>
    <dt>initiator</dt>
    <dd><strong>Initiator of the call</strong>: Initiator of the gRPC call (either client or server).</dd>
    <dt>instanceId</dt>
    <dd><strong>Server instance id</strong>: Unique server name taken from the configuration file.</dd>
    <dt>java_version</dt>
    <dd><strong>JVM version</strong>: The <code>java.version</code> system property of the JVM running evitaDB.</dd>
    <dt>methodName</dt>
    <dd><strong>Method name</strong>: The endpoint or method name from RequestLog.</dd>
    <dt>name</dt>
    <dd><strong>Logical file name</strong>: The logical name of the file that was flushed. Identifies the file more precisely.</dd>
    <dt>operationId</dt>
    <dd><strong>Operation ID</strong>: The ID of the operation that was executed.</dd>
    <dt>operationName</dt>
    <dd><strong>GraphQL operation</strong>: The name of the operation specified in the GQL request.</dd>
    <dt>prefetched</dt>
    <dd><strong>Prefetched vs. non-prefetched query</strong>: Whether or not the query used a prefetch plan. Prefetch plan optimistically fetches queried entities in advance and executes directly on them (without accessing the indexes).</dd>
    <dt>probeResult</dt>
    <dd><strong>Probe result</strong>: The result of the readiness probe (ok, timeout, error).</dd>
    <dt>problem_type</dt>
    <dd><strong>Health problem type</strong>: Identifier of the active health problem.</dd>
    <dt>procedureName</dt>
    <dd><strong>Procedure name</strong>: Name of the gRPC procedure that was called (the method name).</dd>
    <dt>prospective</dt>
    <dd><strong>Prospective (client/server)</strong>: Identifies whether the event represents whether event represents server or client view of readiness.
Client view is the duration viewed from the HTTP client side affected by timeouts, server view is the real
duration of the probe.</dd>
    <dt>query_label</dt>
    <dd><strong>Query label</strong>: Name of a query label listed in <code>exportedQueryLabels</code>, as configured.</dd>
    <dt>reason</dt>
    <dd><strong>Reason</strong>: Why the records/sessions were not persisted (e.g. SAMPLING, MEMORY_SHORTAGE, DISK_SHORTAGE, IO_ERROR, SERIALIZATION_ERROR).</dd>
    <dt>recordType</dt>
    <dd><strong>Record type</strong>: Type of records that changed in the OffsetIndex.</dd>
    <dt>requestResult</dt>
    <dd><strong>Request result</strong>: Simplified result of the request (SUCCESS, ERROR, TIMED_OUT, CANCELLED).</dd>
    <dt>resolution</dt>
    <dd><strong>Transaction resolution</strong>: The resolution of the transaction (either commit or rollback).</dd>
    <dt>resolutionLayer</dt>
    <dd><strong>Resolution layer</strong>: The schema layer the policy was resolved from (ENTITY_SCHEMA/CATALOG_SCHEMA/ENGINE_DEFAULT).</dd>
    <dt>responseStatus</dt>
    <dd><strong>Response status</strong>: The status of the response: OK, ERROR, CANCELLED, or TIMEOUT.</dd>
    <dt>restInstanceType</dt>
    <dd><strong>REST instance type</strong>: Domain of the REST API used in connection with this event/metric: SYSTEM, or CATALOG</dd>
    <dt>restOperationType</dt>
    <dd><strong>REST operation type</strong>: The type of operation that was executed. One of: QUERY, MUTATION.</dd>
    <dt>serverVersion</dt>
    <dd><strong>Server version</strong>: Precise version of the evitaDB server.</dd>
    <dt>serviceName</dt>
    <dd><strong>Service name</strong>: Name of the gRPC service that was called (the name of the Java class).</dd>
    <dt>sessionProtocol</dt>
    <dd><strong>Session protocol</strong>: The session protocol (H1C, H1, H2C, H2, etc.).</dd>
    <dt>stage</dt>
    <dd><strong>Transaction stage</strong>: The name of the stage the transaction is waiting for.</dd>
    <dt>taskName</dt>
    <dd><strong>Task name</strong>: Name of the background task.</dd>
    <dt>version</dt>
    <dd><strong>evitaDB version</strong>: The Maven version of the running evitaDB build.</dd>
  </dl>
</UsedTerms>

#### API

<dl>
  <dt><code>io_evitadb_external_api_http2_go_away_total</code> (COUNTER)</dt>
  <dd>HTTP/2 connections closed with an erroneous GOAWAY total<br/><br/><strong>Labels:</strong> <Term>direction</Term>, <Term>errorCode</Term><br/></dd>
  <dt><code>io_evitadb_external_api_http2_rst_flood_total</code> (COUNTER)</dt>
  <dd>HTTP/2 RST_STREAM floods detected total</dd>
  <dt><code>io_evitadb_external_api_readiness_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>Readiness probe duration<br/><br/><strong>Labels:</strong> <Term>api</Term>, <Term>probeResult</Term>, <Term>prospective</Term><br/></dd>
  <dt><code>io_evitadb_external_api_readiness_total</code> (COUNTER)</dt>
  <dd>Readiness probe invoked total<br/><br/><strong>Labels:</strong> <Term>api</Term>, <Term>probeResult</Term>, <Term>prospective</Term><br/></dd>
  <dt><code>io_evitadb_external_api_request_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>Request total duration<br/><br/><strong>Labels:</strong> <Term>api</Term>, <Term>httpStatusCode</Term>, <Term>methodName</Term>, <Term>requestResult</Term>, <Term>sessionProtocol</Term><br/></dd>
  <dt><code>io_evitadb_external_api_request_request_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Request receive duration</strong>: Time to receive the full request body in milliseconds.<br/><br/><strong>Labels:</strong> <Term>api</Term>, <Term>httpStatusCode</Term>, <Term>methodName</Term>, <Term>requestResult</Term>, <Term>sessionProtocol</Term><br/></dd>
  <dt><code>io_evitadb_external_api_request_request_length_bytes</code> (HISTOGRAM)</dt>
  <dd><strong>Request length</strong>: Request content length in bytes.<br/><br/><strong>Labels:</strong> <Term>api</Term>, <Term>httpStatusCode</Term>, <Term>methodName</Term>, <Term>requestResult</Term>, <Term>sessionProtocol</Term><br/></dd>
  <dt><code>io_evitadb_external_api_request_response_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Response send duration</strong>: Time to send the response in milliseconds.<br/><br/><strong>Labels:</strong> <Term>api</Term>, <Term>httpStatusCode</Term>, <Term>methodName</Term>, <Term>requestResult</Term>, <Term>sessionProtocol</Term><br/></dd>
  <dt><code>io_evitadb_external_api_request_response_length_bytes</code> (HISTOGRAM)</dt>
  <dd><strong>Response length</strong>: Response content length in bytes.<br/><br/><strong>Labels:</strong> <Term>api</Term>, <Term>httpStatusCode</Term>, <Term>methodName</Term>, <Term>requestResult</Term>, <Term>sessionProtocol</Term><br/></dd>
  <dt><code>io_evitadb_external_api_request_total</code> (COUNTER)</dt>
  <dd>Requests invoked total<br/><br/><strong>Labels:</strong> <Term>api</Term>, <Term>httpStatusCode</Term>, <Term>methodName</Term>, <Term>requestResult</Term>, <Term>sessionProtocol</Term><br/></dd>
  <dt><code>io_evitadb_external_api_request_total_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Total duration</strong>: End-to-end request duration in milliseconds.<br/><br/><strong>Labels:</strong> <Term>api</Term>, <Term>httpStatusCode</Term>, <Term>methodName</Term>, <Term>requestResult</Term>, <Term>sessionProtocol</Term><br/></dd>
</dl>

#### API / GraphQL / Instance / Schema

<dl>
  <dt><code>io_evitadb_external_api_graphql_instance_built_graph_ql_instance_build_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>API build duration</strong>: Duration of build of a single API in milliseconds.<br/><br/><strong>Labels:</strong> <Term>buildType</Term>, <Term>catalogName</Term>, <Term>graphQLInstanceType</Term><br/></dd>
  <dt><code>io_evitadb_external_api_graphql_instance_built_graph_ql_schema_build_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>GraphQL schema build duration</strong>: Duration of build of a single GraphQL API schema in milliseconds.<br/><br/><strong>Labels:</strong> <Term>buildType</Term>, <Term>catalogName</Term>, <Term>graphQLInstanceType</Term><br/></dd>
  <dt><code>io_evitadb_external_api_graphql_instance_built_graph_ql_schema_dsl_lines</code> (GAUGE)</dt>
  <dd><strong>Number of lines</strong>: Number of lines generated in the built GraphQL schema DSL.<br/><br/><strong>Labels:</strong> <Term>buildType</Term>, <Term>catalogName</Term>, <Term>graphQLInstanceType</Term><br/></dd>
  <dt><code>io_evitadb_external_api_graphql_instance_built_total</code> (COUNTER)</dt>
  <dd>GraphQL instance built total<br/><br/><strong>Labels:</strong> <Term>buildType</Term>, <Term>catalogName</Term>, <Term>graphQLInstanceType</Term><br/></dd>
</dl>

#### API / gRPC

<dl>
  <dt><code>io_evitadb_api_grpc_evita_procedure_called_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>gRPC evitaDB procedure called duration<br/><br/><strong>Labels:</strong> <Term>grpcResponseStatus</Term>, <Term>initiator</Term>, <Term>procedureName</Term>, <Term>serviceName</Term><br/></dd>
  <dt><code>io_evitadb_api_grpc_evita_procedure_called_total</code> (COUNTER)</dt>
  <dd>gRPC evitaDB procedure called total<br/><br/><strong>Labels:</strong> <Term>grpcResponseStatus</Term>, <Term>initiator</Term>, <Term>procedureName</Term>, <Term>serviceName</Term><br/></dd>
  <dt><code>io_evitadb_api_grpc_session_procedure_called_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>gRPC session procedure called duration<br/><br/><strong>Labels:</strong> <Term>grpcResponseStatus</Term>, <Term>initiator</Term>, <Term>procedureName</Term>, <Term>serviceName</Term><br/></dd>
  <dt><code>io_evitadb_api_grpc_session_procedure_called_total</code> (COUNTER)</dt>
  <dd>gRPC session procedure called total<br/><br/><strong>Labels:</strong> <Term>grpcResponseStatus</Term>, <Term>initiator</Term>, <Term>procedureName</Term>, <Term>serviceName</Term><br/></dd>
</dl>

#### CDC

<dl>
  <dt><code>io_evitadb_cdc_change_catalog_capture_statistics_events_published_total</code> (COUNTER)</dt>
  <dd><strong>Published events</strong>: The number of events published to all subscribers.</dd>
  <dt><code>io_evitadb_cdc_change_catalog_capture_statistics_lagging_subscribers</code> (GAUGE)</dt>
  <dd><strong>Lagging subscribers</strong>: The number of subscribers fetching the WAL records.</dd>
  <dt><code>io_evitadb_cdc_change_catalog_capture_statistics_per_area_events_published_total</code> (COUNTER)</dt>
  <dd><strong>Published events</strong>: The number of events published to all subscribers.<br/><br/><strong>Labels:</strong> <Term>area</Term><br/></dd>
  <dt><code>io_evitadb_cdc_change_catalog_capture_statistics_per_entity_type_events_published_total</code> (COUNTER)</dt>
  <dd><strong>Published events</strong>: The number of events published to all subscribers.<br/><br/><strong>Labels:</strong> <Term>entityType</Term><br/></dd>
  <dt><code>io_evitadb_cdc_change_catalog_capture_statistics_shared_publishers</code> (GAUGE)</dt>
  <dd><strong>Publisher count</strong>: The number of shared publishers active in the system.</dd>
  <dt><code>io_evitadb_cdc_change_catalog_capture_statistics_subscribers</code> (GAUGE)</dt>
  <dd><strong>Subscriber count</strong>: The number of subscribers active in the system.</dd>
</dl>

#### ExternalAPI / GraphQL / Request

<dl>
  <dt><code>io_evitadb_external_api_graphql_request_executed_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>GraphQL request execution duration<br/><br/><strong>Labels:</strong> <Term>catalogName</Term>, <Term>graphQLInstanceType</Term>, <Term>graphQLOperationType</Term>, <Term>operationName</Term>, <Term>responseStatus</Term><br/></dd>
  <dt><code>io_evitadb_external_api_graphql_request_executed_execution_api_overhead_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Request execution overhead</strong>: Time to execute the entire request in milliseconds without internal evitaDB execution.<br/><br/><strong>Labels:</strong> <Term>catalogName</Term>, <Term>graphQLInstanceType</Term>, <Term>graphQLOperationType</Term>, <Term>operationName</Term>, <Term>responseStatus</Term><br/></dd>
  <dt><code>io_evitadb_external_api_graphql_request_executed_input_deserialization_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Input deserialization duration</strong>: Time to deserialize the incoming JSON input GraphQL request to internal structure in milliseconds.<br/><br/><strong>Labels:</strong> <Term>catalogName</Term>, <Term>graphQLInstanceType</Term>, <Term>graphQLOperationType</Term>, <Term>operationName</Term>, <Term>responseStatus</Term><br/></dd>
  <dt><code>io_evitadb_external_api_graphql_request_executed_internal_evitadb_input_reconstruction_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>evitaDB input reconstruction duration</strong>: Time to reconstruct query input into evitaDB engine in milliseconds. Usually converts JSON query into internal evitaDB query representation or JSON mutations into internal evitaDB mutation representation.<br/><br/><strong>Labels:</strong> <Term>catalogName</Term>, <Term>graphQLInstanceType</Term>, <Term>graphQLOperationType</Term>, <Term>operationName</Term>, <Term>responseStatus</Term><br/></dd>
  <dt><code>io_evitadb_external_api_graphql_request_executed_operation_execution_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Execution duration</strong>: Time to execute the entire parsed and validated GraphQL operation by the GraphQL server engine in milliseconds. Includes all data fetcher business logic, including evitaDB input reconstruction and evitaDB query execution.<br/><br/><strong>Labels:</strong> <Term>catalogName</Term>, <Term>graphQLInstanceType</Term>, <Term>graphQLOperationType</Term>, <Term>operationName</Term>, <Term>responseStatus</Term><br/></dd>
  <dt><code>io_evitadb_external_api_graphql_request_executed_parse_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Request parsing duration</strong>: Time to parse the GraphQL request (query and variables) by the GraphQL server engine from internal structure for validation and execution in milliseconds.<br/><br/><strong>Labels:</strong> <Term>catalogName</Term>, <Term>graphQLInstanceType</Term>, <Term>graphQLOperationType</Term>, <Term>operationName</Term>, <Term>responseStatus</Term><br/></dd>
  <dt><code>io_evitadb_external_api_graphql_request_executed_preparation_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Request preparation duration</strong>: Time to prepare and initialize the GraphQL server engine for parsing and executing the incoming request in milliseconds.<br/><br/><strong>Labels:</strong> <Term>catalogName</Term>, <Term>graphQLInstanceType</Term>, <Term>graphQLOperationType</Term>, <Term>operationName</Term>, <Term>responseStatus</Term><br/></dd>
  <dt><code>io_evitadb_external_api_graphql_request_executed_result_serialization_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Result serializatio duration</strong>: Time to serialize the final request result into output JSON in milliseconds.<br/><br/><strong>Labels:</strong> <Term>catalogName</Term>, <Term>graphQLInstanceType</Term>, <Term>graphQLOperationType</Term>, <Term>operationName</Term>, <Term>responseStatus</Term><br/></dd>
  <dt><code>io_evitadb_external_api_graphql_request_executed_root_fields_processed</code> (GAUGE)</dt>
  <dd><strong>Request root fields count</strong>: Number of root fields (queries, mutations) processed within a single GraphQL request.<br/><br/><strong>Labels:</strong> <Term>catalogName</Term>, <Term>graphQLInstanceType</Term>, <Term>graphQLOperationType</Term>, <Term>operationName</Term>, <Term>responseStatus</Term><br/></dd>
  <dt><code>io_evitadb_external_api_graphql_request_executed_total</code> (COUNTER)</dt>
  <dd>GraphQL request executed total<br/><br/><strong>Labels:</strong> <Term>catalogName</Term>, <Term>graphQLInstanceType</Term>, <Term>graphQLOperationType</Term>, <Term>operationName</Term>, <Term>responseStatus</Term><br/></dd>
  <dt><code>io_evitadb_external_api_graphql_request_executed_validation_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Validation duration</strong>: Time to validate the parsed request (query and variables) by the GraphQL server engine before execution in milliseconds.<br/><br/><strong>Labels:</strong> <Term>catalogName</Term>, <Term>graphQLInstanceType</Term>, <Term>graphQLOperationType</Term>, <Term>operationName</Term>, <Term>responseStatus</Term><br/></dd>
</dl>

#### ExternalAPI / REST / Instance / Schema

<dl>
  <dt><code>io_evitadb_external_api_rest_instance_built_registered_rest_endpoints</code> (GAUGE)</dt>
  <dd><strong>Endpoints count</strong>: Number of registered endpoints in built OpenAPI schema<br/><br/><strong>Labels:</strong> <Term>buildType</Term>, <Term>catalogName</Term>, <Term>restInstanceType</Term><br/></dd>
  <dt><code>io_evitadb_external_api_rest_instance_built_rest_instance_build_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>API build duration</strong>: Duration of build of a single API in milliseconds.<br/><br/><strong>Labels:</strong> <Term>buildType</Term>, <Term>catalogName</Term>, <Term>restInstanceType</Term><br/></dd>
  <dt><code>io_evitadb_external_api_rest_instance_built_rest_schema_build_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>REST schema build duration</strong>: Duration of build of a single REST API schema in milliseconds.<br/><br/><strong>Labels:</strong> <Term>buildType</Term>, <Term>catalogName</Term>, <Term>restInstanceType</Term><br/></dd>
  <dt><code>io_evitadb_external_api_rest_instance_built_rest_schema_dsl_lines</code> (GAUGE)</dt>
  <dd><strong>Number of lines</strong>: Number of lines generated in the built REST schema DSL.<br/><br/><strong>Labels:</strong> <Term>buildType</Term>, <Term>catalogName</Term>, <Term>restInstanceType</Term><br/></dd>
  <dt><code>io_evitadb_external_api_rest_instance_built_total</code> (COUNTER)</dt>
  <dd>REST API instance built total<br/><br/><strong>Labels:</strong> <Term>buildType</Term>, <Term>catalogName</Term>, <Term>restInstanceType</Term><br/></dd>
</dl>

#### ExternalAPI / REST / Request

<dl>
  <dt><code>io_evitadb_external_api_rest_request_executed_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>REST request execution duration<br/><br/><strong>Labels:</strong> <Term>catalogName</Term>, <Term>entityType</Term>, <Term>httpMethod</Term>, <Term>operationId</Term>, <Term>responseStatus</Term>, <Term>restInstanceType</Term>, <Term>restOperationType</Term><br/></dd>
  <dt><code>io_evitadb_external_api_rest_request_executed_execution_api_overhead_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Request execution overhead</strong>: Time to execute the request in milliseconds without internal evitaDB execution.<br/><br/><strong>Labels:</strong> <Term>catalogName</Term>, <Term>entityType</Term>, <Term>httpMethod</Term>, <Term>operationId</Term>, <Term>responseStatus</Term>, <Term>restInstanceType</Term>, <Term>restOperationType</Term><br/></dd>
  <dt><code>io_evitadb_external_api_rest_request_executed_input_deserialization_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Input deserialization duration</strong>: Time to deserialize the incoming JSON input REST request to internal structure in milliseconds.<br/><br/><strong>Labels:</strong> <Term>catalogName</Term>, <Term>entityType</Term>, <Term>httpMethod</Term>, <Term>operationId</Term>, <Term>responseStatus</Term>, <Term>restInstanceType</Term>, <Term>restOperationType</Term><br/></dd>
  <dt><code>io_evitadb_external_api_rest_request_executed_internal_evitadb_input_reconstruction_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>evitaDB input reconstruction duration</strong>: Time to reconstruct query input into evitaDB engine in milliseconds. Usually converts JSON query into internal evitaDB query representation or JSON mutations into internal evitaDB mutation representation.<br/><br/><strong>Labels:</strong> <Term>catalogName</Term>, <Term>entityType</Term>, <Term>httpMethod</Term>, <Term>operationId</Term>, <Term>responseStatus</Term>, <Term>restInstanceType</Term>, <Term>restOperationType</Term><br/></dd>
  <dt><code>io_evitadb_external_api_rest_request_executed_operation_execution_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Execution duration</strong>: Time to execute the entire parsed and validated REST operation by the server engine in milliseconds. Includes all handler business logic, including evitaDB input reconstruction and evitaDB query execution.<br/><br/><strong>Labels:</strong> <Term>catalogName</Term>, <Term>entityType</Term>, <Term>httpMethod</Term>, <Term>operationId</Term>, <Term>responseStatus</Term>, <Term>restInstanceType</Term>, <Term>restOperationType</Term><br/></dd>
  <dt><code>io_evitadb_external_api_rest_request_executed_result_serialization_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Result serializatio duration</strong>: Time to serialize the final request result into output JSON in milliseconds.<br/><br/><strong>Labels:</strong> <Term>catalogName</Term>, <Term>entityType</Term>, <Term>httpMethod</Term>, <Term>operationId</Term>, <Term>responseStatus</Term>, <Term>restInstanceType</Term>, <Term>restOperationType</Term><br/></dd>
  <dt><code>io_evitadb_external_api_rest_request_executed_total</code> (COUNTER)</dt>
  <dd>REST request executed total<br/><br/><strong>Labels:</strong> <Term>catalogName</Term>, <Term>entityType</Term>, <Term>httpMethod</Term>, <Term>operationId</Term>, <Term>responseStatus</Term>, <Term>restInstanceType</Term>, <Term>restOperationType</Term><br/></dd>
</dl>

#### Formula cache

<dl>
  <dt><code>io_evitadb_cache_formula_cache_mismatch_total</code> (COUNTER)</dt>
  <dd>Confirmed formula cache mismatches<br/><br/><strong>Labels:</strong> <Term>catalogName</Term>, <Term>entityType</Term>, <Term>formulaClass</Term><br/></dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_active</code> (GAUGE)</dt>
  <dd><strong>Cache active</strong>: Cache active: 1 when usable, 0 after shutdown or a confirmed mismatch.</dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_admissions</code> (COUNTER)</dt>
  <dd><strong>Unique admissions</strong>: Unique admissions since the previous emission.</dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_duplicate_admissions</code> (COUNTER)</dt>
  <dd><strong>Duplicate admissions</strong>: Duplicate admissions since the previous emission.</dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_duplicate_bytes</code> (COUNTER)</dt>
  <dd><strong>Duplicate computation bytes</strong>: Duplicate computation bytes since the previous emission.</dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_duplicate_compute_millis</code> (COUNTER)</dt>
  <dd><strong>Duplicate computation milliseconds</strong>: Duplicate computation milliseconds since the previous emission.</dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_entries</code> (GAUGE)</dt>
  <dd><strong>Retained entries</strong>: Retained entries at this observation.</dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_evicted_weight_bytes</code> (COUNTER)</dt>
  <dd><strong>Evicted weight bytes</strong>: Evicted weight bytes since the previous emission.</dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_evictions</code> (COUNTER)</dt>
  <dd><strong>Cache evictions</strong>: Cache evictions since the previous emission.</dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_hits</code> (COUNTER)</dt>
  <dd><strong>Cache hits</strong>: Cache hits since the previous emission.</dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_maximum_weight_bytes</code> (GAUGE)</dt>
  <dd><strong>Maximum weight bytes</strong>: Maximum weight bytes at this observation.</dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_mismatches</code> (COUNTER)</dt>
  <dd><strong>Confirmed mismatches</strong>: Confirmed mismatches since the previous emission.</dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_misses</code> (COUNTER)</dt>
  <dd><strong>Cache misses</strong>: Cache misses since the previous emission.</dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_prefetch_bypasses</code> (COUNTER)</dt>
  <dd><strong>Prefetch bypasses</strong>: Prefetch bypasses since the previous emission.</dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_refused_oversized</code> (COUNTER)</dt>
  <dd><strong>Oversized entries refused</strong>: Oversized entries refused since the previous emission.</dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_refused_unsized</code> (COUNTER)</dt>
  <dd><strong>Unsized entries refused</strong>: Unsized entries refused since the previous emission.</dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_transaction_bypasses</code> (COUNTER)</dt>
  <dd><strong>Transaction bypasses</strong>: Transaction bypasses since the previous emission.</dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_verification_millis</code> (COUNTER)</dt>
  <dd><strong>Verification milliseconds</strong>: Verification milliseconds since the previous emission.</dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_verified_hits</code> (COUNTER)</dt>
  <dd><strong>Verified hits</strong>: Verified hits since the previous emission.</dd>
  <dt><code>io_evitadb_cache_formula_cache_statistics_weighted_size_bytes</code> (GAUGE)</dt>
  <dd><strong>Retained weight bytes</strong>: Retained weight bytes at this observation.</dd>
</dl>

#### Query

<dl>
  <dt><code>io_evitadb_query_entity_enrich_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>Entity enrichment duration in milliseconds<br/><br/><strong>Labels:</strong> <Term>entityType</Term><br/></dd>
  <dt><code>io_evitadb_query_entity_enrich_records</code> (COUNTER)</dt>
  <dd><strong>Records enriched total</strong>: The total number of records that were enriched.<br/><br/><strong>Labels:</strong> <Term>entityType</Term><br/></dd>
  <dt><code>io_evitadb_query_entity_enrich_size_bytes</code> (HISTOGRAM)</dt>
  <dd><strong>Enrichment size in bytes</strong>: The size in Bytes of the additional fetched and enriched data.<br/><br/><strong>Labels:</strong> <Term>entityType</Term><br/></dd>
  <dt><code>io_evitadb_query_entity_enrich_total</code> (COUNTER)</dt>
  <dd>Entity enriched<br/><br/><strong>Labels:</strong> <Term>entityType</Term><br/></dd>
  <dt><code>io_evitadb_query_entity_fetch_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>Entity fetch duration in milliseconds<br/><br/><strong>Labels:</strong> <Term>entityType</Term><br/></dd>
  <dt><code>io_evitadb_query_entity_fetch_records</code> (COUNTER)</dt>
  <dd><strong>Records fetched total</strong>: The total number of records that were fetched.<br/><br/><strong>Labels:</strong> <Term>entityType</Term><br/></dd>
  <dt><code>io_evitadb_query_entity_fetch_size_bytes</code> (HISTOGRAM)</dt>
  <dd><strong>Fetched size in bytes</strong>: The total size of the fetched data in Bytes.<br/><br/><strong>Labels:</strong> <Term>entityType</Term><br/></dd>
  <dt><code>io_evitadb_query_entity_fetch_total</code> (COUNTER)</dt>
  <dd>Entity fetched<br/><br/><strong>Labels:</strong> <Term>entityType</Term><br/></dd>
  <dt><code>io_evitadb_query_finished_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>Query duration in milliseconds<br/><br/><strong>Labels:</strong> <Term>entityType</Term>, <Term>prefetched</Term><br/></dd>
  <dt><code>io_evitadb_query_finished_estimated</code> (HISTOGRAM)</dt>
  <dd><strong>Estimated complexity info</strong>: The estimated complexity of the query.<br/><br/><strong>Labels:</strong> <Term>entityType</Term>, <Term>prefetched</Term><br/></dd>
  <dt><code>io_evitadb_query_finished_execution_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Query execution duration in milliseconds</strong>: The time it took to execute the selected execution plan for the query.<br/><br/><strong>Labels:</strong> <Term>entityType</Term>, <Term>prefetched</Term><br/></dd>
  <dt><code>io_evitadb_query_finished_fetched</code> (HISTOGRAM)</dt>
  <dd><strong>Records fetched total</strong>: The total number of records fetched from the data storage (excluding records found in the cache).<br/><br/><strong>Labels:</strong> <Term>entityType</Term>, <Term>prefetched</Term><br/></dd>
  <dt><code>io_evitadb_query_finished_fetched_size_bytes</code> (HISTOGRAM)</dt>
  <dd><strong>Fetched size in bytes</strong>: The total size of the fetched data in Bytes.<br/><br/><strong>Labels:</strong> <Term>entityType</Term>, <Term>prefetched</Term><br/></dd>
  <dt><code>io_evitadb_query_finished_found</code> (HISTOGRAM)</dt>
  <dd><strong>Records found total</strong>: The total number of records found (matching the query).<br/><br/><strong>Labels:</strong> <Term>entityType</Term>, <Term>prefetched</Term><br/></dd>
  <dt><code>io_evitadb_query_finished_plan_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Query planning duration in milliseconds</strong>: The time it took to build all the query execution plan variants.<br/><br/><strong>Labels:</strong> <Term>entityType</Term>, <Term>prefetched</Term><br/></dd>
  <dt><code>io_evitadb_query_finished_real</code> (HISTOGRAM)</dt>
  <dd><strong>Filter complexity</strong>: The real complexity of the query.<br/><br/><strong>Labels:</strong> <Term>entityType</Term>, <Term>prefetched</Term><br/></dd>
  <dt><code>io_evitadb_query_finished_returned</code> (HISTOGRAM)</dt>
  <dd><strong>Records returned total</strong>: The total number of records returned (included in the result).<br/><br/><strong>Labels:</strong> <Term>entityType</Term>, <Term>prefetched</Term><br/></dd>
  <dt><code>io_evitadb_query_finished_scanned</code> (HISTOGRAM)</dt>
  <dd><strong>Records scanned total</strong>: The total number of records scanned (included in the calculation).<br/><br/><strong>Labels:</strong> <Term>entityType</Term>, <Term>prefetched</Term><br/></dd>
  <dt><code>io_evitadb_query_finished_total</code> (COUNTER)</dt>
  <dd>Query finished<br/><br/><strong>Labels:</strong> <Term>entityType</Term>, <Term>prefetched</Term><br/></dd>
  <dt><code>io_evitadb_store_traffic_traffic_recorder_skipped_records_dropped_sessions</code> (COUNTER)</dt>
  <dd><strong>Dropped sessions</strong>: Number of whole sessions dropped for this reason since the previous emission.<br/><br/><strong>Labels:</strong> <Term>reason</Term><br/></dd>
  <dt><code>io_evitadb_store_traffic_traffic_recorder_skipped_records_missed_records</code> (COUNTER)</dt>
  <dd><strong>Missed records</strong>: Number of traffic records not persisted for this reason since the previous emission.<br/><br/><strong>Labels:</strong> <Term>reason</Term><br/></dd>
  <dt><code>io_evitadb_store_traffic_traffic_recorder_statistics_active_sessions</code> (GAUGE)</dt>
  <dd><strong>Active sessions</strong>: Number of live in-flight sessions currently holding off-heap blocks.</dd>
  <dt><code>io_evitadb_store_traffic_traffic_recorder_statistics_blocks_allocated</code> (COUNTER)</dt>
  <dd><strong>Memory blocks allocated</strong>: Number of off-heap memory blocks allocated since the previous emission.</dd>
  <dt><code>io_evitadb_store_traffic_traffic_recorder_statistics_created_sessions</code> (COUNTER)</dt>
  <dd><strong>Created sessions</strong>: Number of sessions admitted for recording since the previous emission.</dd>
  <dt><code>io_evitadb_store_traffic_traffic_recorder_statistics_disk_buffer_used_bytes</code> (GAUGE)</dt>
  <dd><strong>Disk buffer used bytes</strong>: Number of bytes currently occupied by resident sessions in the disk ring buffer.</dd>
  <dt><code>io_evitadb_store_traffic_traffic_recorder_statistics_disk_bytes_appended</code> (COUNTER)</dt>
  <dd><strong>Disk bytes appended</strong>: Number of bytes appended to the disk ring buffer since the previous emission.</dd>
  <dt><code>io_evitadb_store_traffic_traffic_recorder_statistics_disk_resident_sessions</code> (GAUGE)</dt>
  <dd><strong>Disk resident sessions</strong>: Number of sessions currently resident in the disk ring buffer.</dd>
  <dt><code>io_evitadb_store_traffic_traffic_recorder_statistics_finalized_sessions_backlog</code> (GAUGE)</dt>
  <dd><strong>Finalized sessions backlog</strong>: Number of closed sessions waiting to be drained to disk (flush backlog).</dd>
  <dt><code>io_evitadb_store_traffic_traffic_recorder_statistics_finished_sessions</code> (COUNTER)</dt>
  <dd><strong>Finished sessions</strong>: Number of sessions closed cleanly and queued to disk since the previous emission.</dd>
  <dt><code>io_evitadb_store_traffic_traffic_recorder_statistics_recorded_records</code> (COUNTER)</dt>
  <dd><strong>Recorded records</strong>: Number of traffic records successfully captured since the previous emission.</dd>
  <dt><code>io_evitadb_store_traffic_traffic_recorder_statistics_total_memory_blocks</code> (GAUGE)</dt>
  <dd><strong>Total memory blocks</strong>: Total number of off-heap memory blocks available to the recorder.</dd>
  <dt><code>io_evitadb_store_traffic_traffic_recorder_statistics_used_memory_blocks</code> (GAUGE)</dt>
  <dd><strong>Used memory blocks</strong>: Number of off-heap memory blocks currently in use (primary memory-pressure signal).</dd>
</dl>

#### Session

<dl>
  <dt><code>io_evitadb_session_closed_active_sessions</code> (GAUGE)</dt>
  <dd><strong>Number of still active sessions</strong>: The number of still active sessions at the time this session was closed.</dd>
  <dt><code>io_evitadb_session_closed_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>Session lifespan duration in milliseconds</dd>
  <dt><code>io_evitadb_session_closed_mutations</code> (HISTOGRAM)</dt>
  <dd><strong>Number of mutation calls performed in session</strong>: The number of mutations made during this session.</dd>
  <dt><code>io_evitadb_session_closed_oldest_session_timestamp_seconds</code> (GAUGE)</dt>
  <dd><strong>Oldest session timestamp</strong>: The timestamp of the oldest session at the time that session was closed.</dd>
  <dt><code>io_evitadb_session_closed_queries</code> (HISTOGRAM)</dt>
  <dd><strong>Number of queries performed in session</strong>: The number of requests made during this session.</dd>
  <dt><code>io_evitadb_session_closed_total</code> (COUNTER)</dt>
  <dd>Sessions closed</dd>
  <dt><code>io_evitadb_session_killed_total</code> (COUNTER)</dt>
  <dd>Sessions killed</dd>
  <dt><code>io_evitadb_session_opened_total</code> (COUNTER)</dt>
  <dd>Sessions opened</dd>
</dl>

#### Storage

<dl>
  <dt><code>io_evitadb_storage_catalog_checkpoint_cadence_milliseconds</code> (GAUGE)</dt>
  <dd><strong>Checkpoint cadence in milliseconds</strong>: The time elapsed since the previous completed checkpoint. On its own this says only how often checkpoints happen, not whether that is healthy - a value above the configured checkpoint interval is the normal reading for a rarely written catalog. Alert on fence depth instead, and read this alongside it.</dd>
  <dt><code>io_evitadb_storage_catalog_checkpoint_fence_depth_milliseconds</code> (GAUGE)</dt>
  <dd><strong>Fence depth in milliseconds</strong>: How long the oldest change covered by this checkpoint waited to become durable - measured from the end of the first round that deferred, not from the start of the force. Bounds both the write-ahead log retention and the amount of replay a restart has to perform. Zero when the round checkpointed without deferring.</dd>
  <dt><code>io_evitadb_storage_catalog_checkpoint_files_forced</code> (GAUGE)</dt>
  <dd><strong>Number of files forced</strong>: The number of data files that were forced to the physical device by this checkpoint.</dd>
  <dt><code>io_evitadb_storage_catalog_checkpoint_force_duration_milliseconds</code> (GAUGE)</dt>
  <dd><strong>Device force duration in milliseconds</strong>: The time spent forcing the data files to the physical device. This is the cost the checkpoint interval exists to amortise - it is paid once per checkpoint instead of once per trunk round.</dd>
  <dt><code>io_evitadb_storage_catalog_checkpoint_total</code> (COUNTER)</dt>
  <dd>Catalog checkpoints.</dd>
  <dt><code>io_evitadb_storage_catalog_statistics_entity_collections</code> (GAUGE)</dt>
  <dd><strong>Entity collection count</strong>: The number of active entity collections (entity types) in the catalog.</dd>
  <dt><code>io_evitadb_storage_catalog_statistics_occupied_disk_space_bytes</code> (GAUGE)</dt>
  <dd><strong>Total occupied disk space in Bytes</strong>: The total amount of disk space used by the catalog in Bytes.</dd>
  <dt><code>io_evitadb_storage_catalog_statistics_oldest_catalog_version_timestamp_seconds</code> (GAUGE)</dt>
  <dd><strong>Timestamp of the oldest catalog version available in seconds</strong>: The age of the oldest available catalog version, in seconds. This value determines the furthest back in time the catalog can go.</dd>
  <dt><code>io_evitadb_storage_catalog_statistics_retained_history_size_bytes</code> (GAUGE)</dt>
  <dd><strong>Retained history size in Bytes</strong>: The disk space occupied by historical data files kept for time travel, on top of the active data set. Always zero unless time travel is enabled, and bounded by `timeTravelSizeLimitBytes`.</dd>
  <dt><code>io_evitadb_storage_data_file_compact_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>Duration of OffsetIndex compaction.<br/><br/><strong>Labels:</strong> <Term>fileType</Term>, <Term>name</Term><br/></dd>
  <dt><code>io_evitadb_storage_data_file_compact_total</code> (COUNTER)</dt>
  <dd>OffsetIndex compaction.<br/><br/><strong>Labels:</strong> <Term>fileType</Term>, <Term>name</Term><br/></dd>
  <dt><code>io_evitadb_storage_observable_output_change_occupied_memory_bytes</code> (GAUGE)</dt>
  <dd><strong>Memory occupied by borrowed and idle frame buffers in bytes</strong>: The total size in bytes of borrowed and idle arrays in the JVM-wide frame buffer pool.</dd>
  <dt><code>io_evitadb_storage_observable_output_change_opened_buffers</code> (GAUGE)</dt>
  <dd><strong>Number of borrowed and idle frame buffers</strong>: The total number of borrowed and idle arrays in the JVM-wide frame buffer pool.</dd>
  <dt><code>io_evitadb_storage_observable_output_change_total</code> (COUNTER)</dt>
  <dd>Shared frame buffer allocations and drops.</dd>
  <dt><code>io_evitadb_storage_offset_index_flush_active_disk_size_bytes</code> (GAUGE)</dt>
  <dd><strong>Active part of disk size in Bytes</strong>: The size in Bytes of the active part of the OffsetIndex on disk.<br/><br/><strong>Labels:</strong> <Term>fileType</Term>, <Term>name</Term><br/></dd>
  <dt><code>io_evitadb_storage_offset_index_flush_active_records</code> (GAUGE)</dt>
  <dd><strong>Number of active records</strong>: The number of active (accessible) records in the OffsetIndex.<br/><br/><strong>Labels:</strong> <Term>fileType</Term>, <Term>name</Term><br/></dd>
  <dt><code>io_evitadb_storage_offset_index_flush_disk_size_bytes</code> (GAUGE)</dt>
  <dd><strong>Disk size in Bytes</strong>: The size in Bytes of the OffsetIndex on disk.<br/><br/><strong>Labels:</strong> <Term>fileType</Term>, <Term>name</Term><br/></dd>
  <dt><code>io_evitadb_storage_offset_index_flush_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>Duration of OffsetIndex flush to disk.<br/><br/><strong>Labels:</strong> <Term>fileType</Term>, <Term>name</Term><br/></dd>
  <dt><code>io_evitadb_storage_offset_index_flush_estimated_memory_size_bytes</code> (GAUGE)</dt>
  <dd><strong>Estimated memory size in Bytes</strong>: The estimated size in Bytes of the OffsetIndex in memory.<br/><br/><strong>Labels:</strong> <Term>fileType</Term>, <Term>name</Term><br/></dd>
  <dt><code>io_evitadb_storage_offset_index_flush_max_record_size</code> (GAUGE)</dt>
  <dd><strong>Biggest record Bytes</strong>: The size in Bytes of the biggest record in the OffsetIndex.<br/><br/><strong>Labels:</strong> <Term>fileType</Term>, <Term>name</Term><br/></dd>
  <dt><code>io_evitadb_storage_offset_index_flush_oldest_record_timestamp_seconds</code> (GAUGE)</dt>
  <dd><strong>Oldest record kept in memory timestamp in seconds</strong>: The timestamp in seconds of the oldest volatile record kept in memory. Volatile records are records that are not yet flushed to disk.<br/><br/><strong>Labels:</strong> <Term>fileType</Term>, <Term>name</Term><br/></dd>
  <dt><code>io_evitadb_storage_offset_index_flush_total</code> (COUNTER)</dt>
  <dd>OffsetIndex flushes to disk.<br/><br/><strong>Labels:</strong> <Term>fileType</Term>, <Term>name</Term><br/></dd>
  <dt><code>io_evitadb_storage_offset_index_history_kept_oldest_record_timestamp_seconds</code> (GAUGE)</dt>
  <dd><strong>Oldest record kept in memory timestamp in seconds</strong>: The timestamp of the oldest catalog version data held in memory, in seconds. Data from previous versions is used to maintain the SNAPSHOT isolation contract for currently open sessions targeting older catalog versions. Zero if no data is retained.<br/><br/><strong>Labels:</strong> <Term>fileType</Term>, <Term>name</Term><br/></dd>
  <dt><code>io_evitadb_storage_offset_index_non_flushed_record_size_bytes</code> (GAUGE)</dt>
  <dd><strong>Size of records pending flush in Bytes</strong>: Size of records pending flush in Bytes in the OffsetIndex.<br/><br/><strong>Labels:</strong> <Term>fileType</Term>, <Term>name</Term><br/></dd>
  <dt><code>io_evitadb_storage_offset_index_non_flushed_records</code> (GAUGE)</dt>
  <dd><strong>Number of records pending flush</strong>: Number of volatile records pending flush in the OffsetIndex.<br/><br/><strong>Labels:</strong> <Term>fileType</Term>, <Term>name</Term><br/></dd>
  <dt><code>io_evitadb_storage_offset_index_record_type_count_changed_records</code> (GAUGE)</dt>
  <dd><strong>Number of records</strong>: Total number of records of the specified type in the OffsetIndex.<br/><br/><strong>Labels:</strong> <Term>fileType</Term>, <Term>name</Term>, <Term>recordType</Term><br/></dd>
  <dt><code>io_evitadb_storage_read_only_handle_closed_total</code> (COUNTER)</dt>
  <dd>Closed file read handles.<br/><br/><strong>Labels:</strong> <Term>fileType</Term>, <Term>name</Term><br/></dd>
  <dt><code>io_evitadb_storage_read_only_handle_opened_total</code> (COUNTER)</dt>
  <dd>Opened file read handles.<br/><br/><strong>Labels:</strong> <Term>fileType</Term>, <Term>name</Term><br/></dd>
</dl>

#### System

<dl>
  <dt><code>io_evitadb_system_background_task_finished_total</code> (COUNTER)</dt>
  <dd>Background tasks finished<br/><br/><strong>Labels:</strong> <Term>taskName</Term><br/></dd>
  <dt><code>io_evitadb_system_background_task_rejected_total</code> (COUNTER)</dt>
  <dd>Background tasks rejected<br/><br/><strong>Labels:</strong> <Term>taskName</Term><br/></dd>
  <dt><code>io_evitadb_system_background_task_started_total</code> (COUNTER)</dt>
  <dd>Background tasks started<br/><br/><strong>Labels:</strong> <Term>taskName</Term><br/></dd>
  <dt><code>io_evitadb_system_background_task_timed_out_timed_out_tasks</code> (COUNTER)</dt>
  <dd><strong>Timed out tasks</strong>: Number of timed out and canceled tasks.<br/><br/><strong>Labels:</strong> <Term>taskName</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_catalogs</code> (GAUGE)</dt>
  <dd><strong>Catalog count</strong>: Number of accessible catalogs managed by this instance of evitaDB.<br/><br/><strong>Labels:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_close_sessions_after_seconds_of_inactivity</code> (GAUGE)</dt>
  <dd><strong>Close sessions after inactivity</strong>: Number of seconds after which the session is closed if it is inactive.<br/><br/><strong>Labels:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_compaction_file_size_threshold_bytes</code> (GAUGE)</dt>
  <dd><strong>Minimum file size threshold to start compress in bytes</strong>: Configured threshold for the minimum file size threshold to start compress in bytes (`storage.fileSizeCompactionThresholdBytes`).<br/><br/><strong>Labels:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_compaction_minimal_active_record_share_percent</code> (GAUGE)</dt>
  <dd><strong>Minimum percentage of active records in the file to start compacting in %.</strong>: Configured threshold for the minimum percentage of active records in the file to start compacting in % (`storage.minimalActiveRecordShare`).<br/><br/><strong>Labels:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_corrupted_catalogs</code> (GAUGE)</dt>
  <dd><strong>Corrupted catalog count</strong>: Number of corrupted catalogs that evitaDB could not load.<br/><br/><strong>Labels:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_inactive_catalogs</code> (GAUGE)</dt>
  <dd><strong>Inactive catalog count</strong>: Number of inaccessible (not loaded to memory) catalogs present in storage directory of this instance of evitaDB.<br/><br/><strong>Labels:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_query_timeout_seconds</code> (GAUGE)</dt>
  <dd><strong>Read-only request timeout in seconds</strong>: Configured threshold for the read-only request timeout in seconds (`server.queryTimeoutInMilliseconds`).<br/><br/><strong>Labels:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_read_only_handles_limit</code> (GAUGE)</dt>
  <dd><strong>Maximum number of open read-only handles</strong>: Configured threshold for the maximum number of open read-only handles (`storage.maxOpenedReadHandles`).<br/><br/><strong>Labels:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_request_max_threads</code> (GAUGE)</dt>
  <dd><strong>Maximum number of threads to handle read-only requests</strong>: Configured threshold for the maximum number of threads to handle read-only requests (`server.requestThreadPool.maxThreadCount`).<br/><br/><strong>Labels:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_request_max_threads_queue_size</code> (GAUGE)</dt>
  <dd><strong>Maximum queue size for read-only request handling</strong>: Configured threshold for the maximum queue size for read-only request handling (`server.requestThreadPool.queueSize`).<br/><br/><strong>Labels:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_service_max_threads</code> (GAUGE)</dt>
  <dd><strong>Maximum number of threads for service tasks</strong>: Configured threshold for the maximum number of threads for service tasks (`server.serviceThreadPool.maxThreadCount`).<br/><br/><strong>Labels:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_service_max_threads_queue_size</code> (GAUGE)</dt>
  <dd><strong>Maximum queue size for service tasks</strong>: Configured threshold for the maximum queue size for service tasks (`server.serviceThreadPool.queueSize`).<br/><br/><strong>Labels:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_session_max_inactive_age_seconds</code> (GAUGE)</dt>
  <dd><strong>Maximum session inactivity time in seconds</strong>: Configured threshold for the maximum session inactivity time in seconds (`server.closeSessionsAfterSecondsOfInactivity`).<br/><br/><strong>Labels:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_time_travel_enabled</code> (GAUGE)</dt>
  <dd><strong>Time travel enabled</strong>: Flag indicating whether the time travel is enabled.<br/><br/><strong>Labels:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_time_travel_size_limit_bytes</code> (GAUGE)</dt>
  <dd><strong>Time travel size limit in Bytes</strong>: Configured upper bound on the disk space retained history may occupy on top of the active data set, per catalog (`storage.timeTravelSizeLimitBytes`). Negative means no limit.<br/><br/><strong>Labels:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_total</code> (COUNTER)</dt>
  <dd>Evita started total<br/><br/><strong>Labels:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_traffic_recording_enabled</code> (GAUGE)</dt>
  <dd><strong>Traffic recording enabled</strong>: Flag indicating whether the traffic recording is enabled.<br/><br/><strong>Labels:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_transaction_flush_frequency_in_millis</code> (GAUGE)</dt>
  <dd><strong>Transaction flush frequency</strong>: Frequency of transaction flush in milliseconds.<br/><br/><strong>Labels:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_transaction_max_threads</code> (GAUGE)</dt>
  <dd><strong>Maximum number of threads for read/write requests</strong>: Configured threshold for the maximum number of threads for read/write requests (`server.transactionThreadPool.maxThreadCount`).<br/><br/><strong>Labels:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_transaction_max_threads_queue_size</code> (GAUGE)</dt>
  <dd><strong>Maximum queue size for read/write requests</strong>: Configured threshold for the maximum queue size for read/write requests (`server.transactionThreadPool.queueSize`).<br/><br/><strong>Labels:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_transaction_memory_buffer_limit_size_bytes</code> (GAUGE)</dt>
  <dd><strong>Off-heap memory buffer size for transactions in Bytes</strong>: Configured threshold for the off-heap memory buffer size for transactions in Bytes (`transaction.transactionMemoryBufferLimitSizeBytes`).<br/><br/><strong>Labels:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_transaction_memory_regions</code> (GAUGE)</dt>
  <dd><strong>Number of off-heap memory regions for transactions</strong>: Configured threshold for the number of off-heap memory regions for transactions (`transaction.transactionMemoryRegionCount`).<br/><br/><strong>Labels:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_transaction_timeout_seconds</code> (GAUGE)</dt>
  <dd><strong>Read/write request timeout in seconds</strong>: Configured threshold for the read/write request timeout in seconds (`server.transactionTimeoutInMilliseconds`).<br/><br/><strong>Labels:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_wal_max_file_count_kept</code> (GAUGE)</dt>
  <dd><strong>Maximum number of write-ahead log files to keep</strong>: Configured threshold for the maximum number of write-ahead log files to keep (`transaction.walFileCountKept`).<br/><br/><strong>Labels:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_evita_statistics_wal_max_file_size_bytes</code> (GAUGE)</dt>
  <dd><strong>Maximum write-ahead log file size in Bytes</strong>: Configured threshold for the maximum write-ahead log file size in Bytes (`transaction.walFileSizeBytes`).<br/><br/><strong>Labels:</strong> <Term>instanceId</Term>, <Term>serverVersion</Term><br/></dd>
  <dt><code>io_evitadb_system_request_thread_pool_statistics_active</code> (GAUGE)</dt>
  <dd><strong>Tasks active</strong>: The approximate number of threads that are actively executing tasks</dd>
  <dt><code>io_evitadb_system_request_thread_pool_statistics_completed</code> (COUNTER)</dt>
  <dd><strong>Tasks completed</strong>: The number of tasks that completed execution since the previous observation; the metrics pipeline accumulates these per-tick deltas into the total completed-task counter</dd>
  <dt><code>io_evitadb_system_request_thread_pool_statistics_largest_pool_size</code> (GAUGE)</dt>
  <dd><strong>Largest worker count</strong>: The largest number of threads that have ever simultaneously been in the pool</dd>
  <dt><code>io_evitadb_system_request_thread_pool_statistics_pool_core</code> (GAUGE)</dt>
  <dd><strong>Minimal worker count</strong>: The core number of threads for the pool</dd>
  <dt><code>io_evitadb_system_request_thread_pool_statistics_pool_max</code> (GAUGE)</dt>
  <dd><strong>Max worker count</strong>: The maximum allowed number of threads in the pool</dd>
  <dt><code>io_evitadb_system_request_thread_pool_statistics_pool_size</code> (GAUGE)</dt>
  <dd><strong>Current worker count</strong>: The current number of threads in the pool</dd>
  <dt><code>io_evitadb_system_request_thread_pool_statistics_queue_remaining</code> (GAUGE)</dt>
  <dd><strong>Queue remaining</strong>: The approximate number of additional tasks the executor can still admit to its backlog; the precise meaning is executor-specific (headroom to the configured soft queue limit for the request/transaction pools, or the backing queue's remaining capacity for the scheduled pool)</dd>
  <dt><code>io_evitadb_system_request_thread_pool_statistics_queued</code> (GAUGE)</dt>
  <dd><strong>Tasks queued</strong>: The approximate number of queued tasks that are waiting to be executed</dd>
  <dt><code>io_evitadb_system_ring_buffer_statistics_items_accepted</code> (COUNTER)</dt>
  <dd><strong>Accepted items</strong>: Total number of items accepted into the buffer since creation.</dd>
  <dt><code>io_evitadb_system_ring_buffer_statistics_items_available</code> (GAUGE)</dt>
  <dd><strong>Items available</strong>: Current number of items available to be scanned/copied respecting the effective end watermark.</dd>
  <dt><code>io_evitadb_system_ring_buffer_statistics_items_copied</code> (COUNTER)</dt>
  <dd><strong>Copied items</strong>: Total number of items copied out of the buffer via copy operations since creation.</dd>
  <dt><code>io_evitadb_system_ring_buffer_statistics_items_present</code> (GAUGE)</dt>
  <dd><strong>Items present</strong>: Current number of items present in the buffer.</dd>
  <dt><code>io_evitadb_system_ring_buffer_statistics_items_scanned</code> (COUNTER)</dt>
  <dd><strong>Scanned items</strong>: Total number of items scanned via forEach operations since creation.</dd>
  <dt><code>io_evitadb_system_scheduled_executor_statistics_active</code> (GAUGE)</dt>
  <dd><strong>Tasks active</strong>: The approximate number of threads that are actively executing tasks</dd>
  <dt><code>io_evitadb_system_scheduled_executor_statistics_completed</code> (COUNTER)</dt>
  <dd><strong>Tasks completed</strong>: The number of tasks that completed execution since the previous observation; the metrics pipeline accumulates these per-tick deltas into the total completed-task counter</dd>
  <dt><code>io_evitadb_system_scheduled_executor_statistics_largest_pool_size</code> (GAUGE)</dt>
  <dd><strong>Largest worker count</strong>: The largest number of threads that have ever simultaneously been in the pool</dd>
  <dt><code>io_evitadb_system_scheduled_executor_statistics_pool_core</code> (GAUGE)</dt>
  <dd><strong>Minimal worker count</strong>: The core number of threads for the pool</dd>
  <dt><code>io_evitadb_system_scheduled_executor_statistics_pool_max</code> (GAUGE)</dt>
  <dd><strong>Max worker count</strong>: The maximum allowed number of threads in the pool</dd>
  <dt><code>io_evitadb_system_scheduled_executor_statistics_pool_size</code> (GAUGE)</dt>
  <dd><strong>Current worker count</strong>: The current number of threads in the pool</dd>
  <dt><code>io_evitadb_system_scheduled_executor_statistics_queue_remaining</code> (GAUGE)</dt>
  <dd><strong>Queue remaining</strong>: The approximate number of additional tasks the executor can still admit to its backlog; the precise meaning is executor-specific (headroom to the configured soft queue limit for the request/transaction pools, or the backing queue's remaining capacity for the scheduled pool)</dd>
  <dt><code>io_evitadb_system_scheduled_executor_statistics_queued</code> (GAUGE)</dt>
  <dd><strong>Tasks queued</strong>: The approximate number of queued tasks that are waiting to be executed</dd>
  <dt><code>io_evitadb_system_transaction_thread_pool_statistics_active</code> (GAUGE)</dt>
  <dd><strong>Tasks active</strong>: The approximate number of threads that are actively executing tasks</dd>
  <dt><code>io_evitadb_system_transaction_thread_pool_statistics_completed</code> (COUNTER)</dt>
  <dd><strong>Tasks completed</strong>: The number of tasks that completed execution since the previous observation; the metrics pipeline accumulates these per-tick deltas into the total completed-task counter</dd>
  <dt><code>io_evitadb_system_transaction_thread_pool_statistics_largest_pool_size</code> (GAUGE)</dt>
  <dd><strong>Largest worker count</strong>: The largest number of threads that have ever simultaneously been in the pool</dd>
  <dt><code>io_evitadb_system_transaction_thread_pool_statistics_pool_core</code> (GAUGE)</dt>
  <dd><strong>Minimal worker count</strong>: The core number of threads for the pool</dd>
  <dt><code>io_evitadb_system_transaction_thread_pool_statistics_pool_max</code> (GAUGE)</dt>
  <dd><strong>Max worker count</strong>: The maximum allowed number of threads in the pool</dd>
  <dt><code>io_evitadb_system_transaction_thread_pool_statistics_pool_size</code> (GAUGE)</dt>
  <dd><strong>Current worker count</strong>: The current number of threads in the pool</dd>
  <dt><code>io_evitadb_system_transaction_thread_pool_statistics_queue_remaining</code> (GAUGE)</dt>
  <dd><strong>Queue remaining</strong>: The approximate number of additional tasks the executor can still admit to its backlog; the precise meaning is executor-specific (headroom to the configured soft queue limit for the request/transaction pools, or the backing queue's remaining capacity for the scheduled pool)</dd>
  <dt><code>io_evitadb_system_transaction_thread_pool_statistics_queued</code> (GAUGE)</dt>
  <dd><strong>Tasks queued</strong>: The approximate number of queued tasks that are waiting to be executed</dd>
</dl>

#### Transaction

<dl>
  <dt><code>io.evitadb.transaction.WalStatistics.oldestWalEntryTimestampSeconds</code> (GAUGE)</dt>
  <dd><strong>Oldest WAL entry timestamp</strong>: The timestamp of the oldest WAL entry in the WAL files (either active or historical).</dd>
  <dt><code>io.evitadb.transaction.WalStatistics.oldestWalEntryTimestampSeconds</code> (GAUGE)</dt>
  <dd><strong>Oldest WAL entry timestamp</strong>: The timestamp of the oldest WAL entry in the WAL files (either active or historical).</dd>
  <dt><code>io_evitadb_transaction_catalog_goes_live_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>Catalog transition to alive state duration</dd>
  <dt><code>io_evitadb_transaction_catalog_goes_live_total</code> (COUNTER)</dt>
  <dd>Catalog goes live invocation count</dd>
  <dt><code>io_evitadb_transaction_isolated_wal_file_closed_total</code> (COUNTER)</dt>
  <dd>Closed files for isolated WAL storage.</dd>
  <dt><code>io_evitadb_transaction_isolated_wal_file_opened_total</code> (COUNTER)</dt>
  <dd>Opened files for isolated WAL storage.</dd>
  <dt><code>io_evitadb_transaction_new_catalog_version_propagated_collapsed_transactions</code> (COUNTER)</dt>
  <dd><strong>Transactions propagated to live view.</strong>: The number of transactions that were propagated to the live view in a single transition.</dd>
  <dt><code>io_evitadb_transaction_new_catalog_version_propagated_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>New catalog version propagation duration in milliseconds</dd>
  <dt><code>io_evitadb_transaction_new_catalog_version_propagated_total</code> (COUNTER)</dt>
  <dd>Catalog versions propagated</dd>
  <dt><code>io_evitadb_transaction_off_heap_memory_allocation_change_allocated_memory_bytes</code> (GAUGE)</dt>
  <dd><strong>Allocated memory bytes</strong>: Amount of memory allocated for off-heap storage in Bytes.</dd>
  <dt><code>io_evitadb_transaction_off_heap_memory_allocation_change_used_memory_bytes</code> (GAUGE)</dt>
  <dd><strong>Used memory bytes</strong>: Amount of memory used for off-heap storage in Bytes.</dd>
  <dt><code>io_evitadb_transaction_transaction_accepted_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>Conflict resolution duration in milliseconds<br/><br/><strong>Labels:</strong> <Term>resolution</Term><br/></dd>
  <dt><code>io_evitadb_transaction_transaction_accepted_total</code> (COUNTER)</dt>
  <dd>Transactions accepted<br/><br/><strong>Labels:</strong> <Term>resolution</Term><br/></dd>
  <dt><code>io_evitadb_transaction_transaction_appended_to_wal_appended_atomic_mutations</code> (COUNTER)</dt>
  <dd><strong>Atomic mutations appended.</strong>: The number of atomic mutations (schema, catalog schema or entity mutations) appended to the shared WAL.</dd>
  <dt><code>io_evitadb_transaction_transaction_appended_to_wal_appended_wal_bytes</code> (COUNTER)</dt>
  <dd><strong>Size of the written WAL in Bytes.</strong>: The size of the written WAL in Bytes.</dd>
  <dt><code>io_evitadb_transaction_transaction_appended_to_wal_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>Appending transaction to shared WAL duration in milliseconds</dd>
  <dt><code>io_evitadb_transaction_transaction_appended_to_wal_total</code> (COUNTER)</dt>
  <dd>Transactions appended to WAL</dd>
  <dt><code>io_evitadb_transaction_transaction_conflict_total</code> (COUNTER)</dt>
  <dd>Transaction conflicts detected<br/><br/><strong>Labels:</strong> <Term>conflictPolicy</Term>, <Term>conflictScope</Term>, <Term>resolutionLayer</Term><br/></dd>
  <dt><code>io_evitadb_transaction_transaction_finished_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>Transaction lifespan duration in milliseconds<br/><br/><strong>Labels:</strong> <Term>resolution</Term><br/></dd>
  <dt><code>io_evitadb_transaction_transaction_finished_oldest_transaction_timestamp_seconds</code> (GAUGE)</dt>
  <dd><strong>Oldest transaction timestamp</strong>: The timestamp of the oldest non-finished (running) transaction in the catalog.<br/><br/><strong>Labels:</strong> <Term>resolution</Term><br/></dd>
  <dt><code>io_evitadb_transaction_transaction_finished_total</code> (COUNTER)</dt>
  <dd>Transactions finished<br/><br/><strong>Labels:</strong> <Term>resolution</Term><br/></dd>
  <dt><code>io_evitadb_transaction_transaction_incorporated_to_trunk_collapsed_transactions</code> (COUNTER)</dt>
  <dd><strong>Transactions incorporated into shared data structures.</strong>: N/A</dd>
  <dt><code>io_evitadb_transaction_transaction_incorporated_to_trunk_incorporation_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>Incorporation duration in milliseconds</dd>
  <dt><code>io_evitadb_transaction_transaction_incorporated_to_trunk_processed_atomic_mutations</code> (COUNTER)</dt>
  <dd><strong>Atomic mutations processed.</strong>: N/A</dd>
  <dt><code>io_evitadb_transaction_transaction_incorporated_to_trunk_processed_local_mutations</code> (COUNTER)</dt>
  <dd><strong>Local mutations processed.</strong>: N/A</dd>
  <dt><code>io_evitadb_transaction_transaction_processed_lag_milliseconds</code> (HISTOGRAM)</dt>
  <dd><strong>Transaction lag</strong>: The time it took for the transaction to become visible to all new sessions. In other words, the time between when the transaction was committed and when the shared view was affected.</dd>
  <dt><code>io_evitadb_transaction_transaction_queued_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>Transaction wait time in a queue.<br/><br/><strong>Labels:</strong> <Term>stage</Term><br/></dd>
  <dt><code>io_evitadb_transaction_transaction_started_total</code> (COUNTER)</dt>
  <dd>Transactions initiated</dd>
  <dt><code>io_evitadb_transaction_wal_cache_size_changed_locations_cached</code> (GAUGE)</dt>
  <dd><strong>Total cached locations in WAL file</strong>: The total number of cached locations (used for fast mutation lookups) in the shared WAL file.</dd>
  <dt><code>io_evitadb_transaction_wal_rotation_duration_milliseconds</code> (HISTOGRAM)</dt>
  <dd>WAL rotation duration in milliseconds</dd>
  <dt><code>io_evitadb_transaction_wal_rotation_total</code> (COUNTER)</dt>
  <dd>WAL rotations</dd>
</dl>

#### Static metrics

<dl>
  <dt><code>io_evitadb_build_info</code> (INFO)</dt>
  <dd><strong>evitaDB build information</strong>: a constant <code>info</code> metric exposing the running server's version, abbreviated git commit hash and JVM version. Useful for tracking deployments without consulting logs.<br/><br/><strong>Labels:</strong> <Term>version</Term>, <Term>commit</Term>, <Term>java_version</Term><br/></dd>
  <dt><code>io_evitadb_query_exported_label_info</code> (INFO)</dt>
  <dd><strong>Exported query labels</strong>: a constant <code>info</code> metric with one data point per query label listed in <code>exportedQueryLabels</code>, carrying its configured name and the Prometheus dimension it is exported under. Dashboards use it to discover the exported dimensions without knowing the server configuration; it has no data points when no query label is exported.<br/><br/><strong>Labels:</strong> <Term>query_label</Term>, <Term>dimension</Term><br/></dd>
  <dt><code>io_evitadb_probe_health_problem</code> (GAUGE)</dt>
  <dd><strong>Health problem indicator</strong>: set to <code>1</code> while the named health problem is active and reset to <code>0</code> once it clears.<br/><br/><strong>Labels:</strong> <Term>problem_type</Term><br/></dd>
  <dt><code>io_evitadb_probe_api_readiness</code> (GAUGE)</dt>
  <dd><strong>API readiness</strong>: <code>1</code> when the named external API is ready to serve traffic (verified via internal HTTP probe), <code>0</code> otherwise.<br/><br/><strong>Labels:</strong> <Term>api_type</Term><br/></dd>
  <dt><code>jvm_errors_total</code> (COUNTER)</dt>
  <dd><strong>JVM errors</strong>: total number of internal JVM errors, partitioned by error type.<br/><br/><strong>Labels:</strong> <Term>error_type</Term><br/></dd>
  <dt><code>io_evitadb_errors_total</code> (COUNTER)</dt>
  <dd><strong>evitaDB errors</strong>: total number of internal evitaDB errors, partitioned by error type.<br/><br/><strong>Labels:</strong> <Term>error_type</Term><br/></dd>
  <dt><code>io_evitadb_client_errors_total</code> (COUNTER)</dt>
  <dd><strong>Client errors</strong>: total number of <code>EvitaInvalidUsageException</code>s raised by client requests, partitioned by error type.<br/><br/><strong>Labels:</strong> <Term>error_type</Term><br/></dd>
</dl>

