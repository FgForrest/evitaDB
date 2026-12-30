---
translated: 'true'
commit: '4b918981be23eae03c383ff508613eae4df54585'
---
# Protokol WebSocket

<LS to="e,j,c">

V nabídce jazyků vyberte **GraphQL** nebo **REST**. Zobrazí se zprávy protokolu WebSocket pro vybrané API.

</LS>
<LS to="g,r">

Přes WebSocket se můžete [přihlásit k odběru změn](../api/capture-changes.md). Na jednom spojení může běžet více odběrů.
Každý má vlastní řetězcový identifikátor `id`, podle kterého poznáte, ke kterému odběru zpráva patří.

## Komunikace

Otevřete spojení přes `ws://` nebo `wss://`. V hlavičce `Origin` uveďte schéma HTTP nebo HTTPS, hostitele
a port odpovídající serveru. V hlavičce `Sec-WebSocket-Protocol` požádejte o příslušný subprotokol.

<LS to="g">

Na stejné cestě jako pro HTTP, například `/gql/system`, požádejte o `graphql-transport-ws`.
Přes WebSocket přijímá evitaDB pouze odběry. Dotazy a mutace posílejte přes HTTP.
Podrobnosti najdete ve [specifikaci GraphQL over WebSocket](https://github.com/enisdenjo/graphql-ws/blob/master/PROTOCOL.md).

</LS>
<LS to="r">

Pro změny na úrovni serveru požádejte o `rest-transport-ws` na cestě `/rest/system/change-captures`,
pro změny v katalogu na `/rest/{catalogName}/change-captures`. Tento protokol evitaDB přebírá posloupnost
zpráv z [GraphQL over WebSocket](https://github.com/enisdenjo/graphql-ws/blob/master/PROTOCOL.md).
Cesta určuje operaci i strukturu požadavku.

</LS>

## Typy zpráv

Každou zprávu pošlete jako objekt JSON v textovém rámci WebSocketu. Pole `type` určuje typ zprávy.
Následující příklady ukazují, jak se přihlásit k odběru změn na serveru, přijímat události a odběr ukončit.

### `ConnectionInit`

Po otevření spojení klient jednou odešle následující zprávu. Volitelné pole `payload` může obsahovat objekt JSON.
Pro tento krok nemá evitaDB samostatný časový limit.

```json
{"type":"connection_init"}
```

### `ConnectionAck`

Před zahájením prvního odběru počkejte, až server potvrdí inicializaci.

```json
{"type":"connection_ack"}
```

### `Ping`

Obě strany mohou kdykoli ověřit spojení, a to i před inicializací.

```json
{"type":"ping"}
```

### `Pong`

Na zprávu `ping` odpovězte co nejdříve. Server odpovídá následující zprávou a přijímá i nevyžádané zprávy `pong`.

```json
{"type":"pong"}
```

### `Subscribe`

Zvolte `id`, které je mezi aktivními odběry na tomto spojení jedinečné. Server ho uvede v každé odpovědi
pro daný odběr. Další odběr zahájíte zprávou `subscribe` s jiným `id`.

<LS to="g">

Pole `payload.query` obsahuje dokument GraphQL s odběrem. Můžete přidat i `operationName`,
`variables` a `extensions`. Příklad používá systémové API na cestě `/gql/system`.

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

Podle zvolené cesty vložte do `payload` objekt `ChangeSystemCaptureRequest` nebo `ChangeCatalogCaptureRequest`.
Příklad požaduje tělo každé události z `/rest/system/change-captures`.

```json
{
  "id": "changes",
  "type": "subscribe",
  "payload": { "content": "BODY" }
}
```

</LS>

### `Next`

Pro každou událost server odešle zprávu `next` s identifikátorem odběru `id` a polem `payload`.

<LS to="g">

V poli `payload` je výsledek operace GraphQL. V tomto příkladu najdete událost v
`payload.data.onSystemChangeUntyped`. Případné chyby polí najdete v `payload.errors`.

</LS>
<LS to="r">

Objekt události najdete v `payload.data`. Při úspěšném doručení má `payload.error` hodnotu `null`.

```typescript
interface NextMessage {
  id: string;
  type: 'next';
  payload: { data: Record<string, unknown>; error: null };
}
```

</LS>

### `Error`

Zpráva `error` ukončuje odběr s daným `id`. Server už pro něj nepošle `complete`.
Ostatní odběry na témže spojení mohou pokračovat.

<LS to="g">

Pole `payload` obsahuje seznam chyb GraphQL. U každé položky si přečtěte `message`.

```json
{"type":"error","id":"changes","payload":[{"message":"Invalid subscription"}]}
```

</LS>
<LS to="r">

V poli `payload` je jeden chybový objekt. Popis chyby najdete v `payload.error.message`.

```json
{"type":"error","id":"changes","payload":{"error":{"message":"Invalid subscription"}}}
```

</LS>

### `Complete`

Zprávou `complete` zrušíte jeden odběr. Server ji odešle při řádném ukončení proudu událostí.
Zprávy, které byly při ukončení odběru ještě na cestě, ignorujte. Po ukončení můžete jeho `id` použít znovu.
Až skončíte se všemi odběry, uzavřete spojení s kódem `1000`.

```json
{"type":"complete","id":"changes"}
```

### Neplatná zpráva

Porušení protokolu uzavře spojení a ukončí **všechny** jeho odběry.

| Kód | Důvod |
| --- | --- |
| `4400` | Neplatný JSON, neznámý typ zprávy nebo chybějící povinné pole, například identifikátor odběru. |
| `4401` | Klient před inicializací odeslal `subscribe` nebo `complete`. |
| `4409` | Identifikátor odběru už používá jiný aktivní odběr. |
| `4429` | Klient odeslal `connection_init` vícekrát. |

</LS>
