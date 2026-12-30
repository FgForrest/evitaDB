# WebSocket protocol

<LS to="e,j,c">

Select **GraphQL** or **REST** in the language selector to see the WebSocket messages for that API.

</LS>
<LS to="g,r">

Use a WebSocket to [subscribe to changes](../api/capture-changes.md). One socket can carry several subscriptions.
Each has its own string `id`, so you can route interleaved messages to the right subscriber.

## Communication

Open a `ws://` or `wss://` connection. Include an `Origin` header matching the server's HTTP or HTTPS origin
and request the subprotocol in `Sec-WebSocket-Protocol`.

<LS to="g">

Request `graphql-transport-ws` on the same path you use for HTTP, for example `/gql/system`.
evitaDB accepts only subscriptions over WebSocket. Send queries and mutations over HTTP.
See the [GraphQL over WebSocket specification](https://github.com/enisdenjo/graphql-ws/blob/master/PROTOCOL.md).

</LS>
<LS to="r">

Request `rest-transport-ws` on `/rest/system/change-captures` for engine changes or
`/rest/{catalogName}/change-captures` for changes to a catalog. This evitaDB protocol follows the
[GraphQL over WebSocket](https://github.com/enisdenjo/graphql-ws/blob/master/PROTOCOL.md) message lifecycle.
The endpoint determines the operation and the structure of its request.

</LS>

## Message types

Send each message as a JSON object in a WebSocket text frame. The `type` field identifies the message.
The examples below subscribe to engine changes, report events and stop the subscription.

### `ConnectionInit`

After the socket opens, the client sends this message once. An optional `payload` may contain a JSON object.
evitaDB has no separate timeout for this step.

```json
{"type":"connection_init"}
```

### `ConnectionAck`

Wait for the server to acknowledge initialization before starting any subscriptions.

```json
{"type":"connection_ack"}
```

### `Ping`

Either peer can check the connection at any time, even before initialization.

```json
{"type":"ping"}
```

### `Pong`

Reply to a `ping` promptly. evitaDB replies with the following message and accepts unsolicited `pong` messages.

```json
{"type":"pong"}
```

### `Subscribe`

Choose an `id` that is unique among active subscriptions on this socket. The server uses it in every response
for this operation. To start another subscription, send another `subscribe` with a different `id`.

<LS to="g">

The `payload.query` field contains a GraphQL subscription document. You can also supply `operationName`,
`variables` and `extensions`. This example uses the system API at `/gql/system`.

```json
{
  "id": "changes",
  "type": "subscribe",
  "payload": {
    "query": "subscription { onSystemChangeUntyped { version operation body } }"
  }
}
```

</LS>
<LS to="r">

Set `payload` to a `ChangeSystemCaptureRequest` or `ChangeCatalogCaptureRequest` according to the endpoint.
This example requests the body of each event from `/rest/system/change-captures`.

```json
{
  "id": "changes",
  "type": "subscribe",
  "payload": { "content": "BODY" }
}
```

</LS>

### `Next`

For each event the server sends a `next` message with the subscription `id` and a `payload`.

<LS to="g">

The payload is a GraphQL execution result. In this example, read the event from
`payload.data.onSystemChangeUntyped`. Check `payload.errors` for field errors.

</LS>
<LS to="r">

Read the event object from `payload.data`. For a successful delivery, `payload.error` is `null`.

```typescript
interface NextMessage {
  id: string;
  type: 'next';
  payload: { data: Record<string, unknown>; error: null };
}
```

</LS>

### `Error`

An `error` message ends the operation identified by `id`. The server sends no subsequent `complete` for it.
Other subscriptions on the socket can continue.

<LS to="g">

The payload is an array of GraphQL errors. Read the `message` of each entry.

```json
{"type":"error","id":"changes","payload":[{"message":"Invalid subscription"}]}
```

</LS>
<LS to="r">

The payload contains a single error object. Read `payload.error.message`.

```json
{"type":"error","id":"changes","payload":{"error":{"message":"Invalid subscription"}}}
```

</LS>

### `Complete`

Send `complete` to cancel one subscription. The server sends it when an event stream ends normally.
Ignore messages already in transit for a completed operation. You can reuse its `id` once the operation ends.
Close the socket with code `1000` when you have finished with all subscriptions.

```json
{"type":"complete","id":"changes"}
```

### Invalid message

A protocol violation closes the socket and ends **all** its subscriptions.

| Close code | Reason |
| --- | --- |
| `4400` | Invalid JSON, unknown message type or missing required field such as the subscription ID. |
| `4401` | The client sent `subscribe` or `complete` before initialization. |
| `4409` | The subscription ID is already in use. |
| `4429` | The client sent `connection_init` more than once. |

</LS>
