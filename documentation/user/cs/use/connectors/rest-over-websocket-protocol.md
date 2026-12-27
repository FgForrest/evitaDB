---
translated: 'true'
commit: '4c7c4716566189b47000b3e3cd46581b58ccbe7f'
---
# Protokol WebSocket pro REST API

Tento protokol určuje, jak komunikovat s endpointy WebSocket v REST API evitaDB.
Vychází z [protokolu GraphQL Transport WS](https://github.com/enisdenjo/graphql-ws/blob/master/PROTOCOL.md).

## Terminologie

- **Socket** je hlavní komunikační kanál WebSocket mezi _serverem_ a _klientem_.
- **Connection** je spojení **v rámci již navázaného socketu**, přes které klient posílá požadavky na operace.

## Komunikace

Při navazování spojení použijte subprotokol `rest-transport-ws` a připojte hlavičku `Origin` odpovídající HTTP(S) originu serveru.

Server i klient posílají zprávy jako řetězce JSON a oba musí dodržovat předepsanou strukturu zpráv.

Pole `type` ve **všech** zprávách určuje, o jakou akci jde.

Zprávy odpovídající operacím musí obsahovat pole `id`, které slouží k jednoznačné identifikaci odpovědí serveru a jejich propojení s požadavky klienta.

Současně může běžet více operací s různými ID a jejich zprávy mohou v rámci jednoho spojení přicházet na přeskáčku.

Server může socket kdykoli uzavřít, a tím klienta odpojit. V události uzavření klientovi sdělí, k jaké závažné chybě došlo.

Při běžném ukončení klient uzavře socket i spojení tím, že serveru pošle událost `1000: Normal Closure`.

## Typy zpráv

### `ConnectionInit`

Směr: **Klient -> Server**

Klient touto zprávou žádá o navázání spojení v rámci existujícího socketu. Zprávu posílá jako rámec po již otevřeném kanálu WebSocket a žádá v ní server o povolení dalších požadavků na operace.

**Poznámka:** Server na tuto zprávu čeká bez zvláštního časového limitu. Nemá parametr `connectionInitWaitTimeout` a neposílá událost uzavření `4408`. Pokud klient nepošle `ConnectionInit`, socket zůstane otevřený, dokud ho klient neuzavře nebo dokud se podkladové spojení neukončí jinak.

Pokud server v rámci jednoho socketu dostane více než jednu zprávu `ConnectionInit`, uzavře ho událostí `4429: Too many initialisation requests`.

Pokud chce server spojení odmítnout, například během autentizace, doporučuje se uzavřít socket s událostí `4403: Forbidden`.

```typescript
interface ConnectionInitMessage {
  type: 'connection_init';
  payload?: Record<string, unknown> | null;
}
```

### `ConnectionAck`

Směr: **Server -> Klient**

Touto odpovědí na zprávu `ConnectionInit` server potvrzuje, že se spojení podařilo navázat.

Do volitelného pole `payload` může server přidat další informace o spojení.

```typescript
interface ConnectionAckMessage {
  type: 'connection_ack';
  payload?: Record<string, unknown> | null;
}
```

Klient nyní **může** požádat o odběr.

### `Ping`

Směr: **obousměrný**

Zpráva slouží ke zjišťování výpadků spojení, zobrazování metrik latence nebo dalším síťovým testům.

Příjemce musí na zprávu `Ping` co nejdříve odpovědět zprávou `Pong`.

Zprávu `Ping` lze poslat kdykoli po otevření socketu.

Volitelné pole `payload` může obsahovat další informace o pingu.

```typescript
interface PingMessage {
  type: 'ping';
  payload?: Record<string, unknown> | null;
}
```

### `Pong`

Směr: **obousměrný**

Odpověď na zprávu `Ping`. Příjemce ji musí poslat ihned po přijetí zprávy `Ping`.

Zprávu `Pong` lze poslat kdykoli po otevření socketu. I nevyžádaný `Pong` může sloužit jako jednosměrný heartbeat.

Volitelné pole `payload` může obsahovat další informace o pongu.

```typescript
interface PongMessage {
  type: 'pong';
  payload?: Record<string, unknown> | null;
}
```

### `Subscribe`

Směr: **Klient -> Server**

Klient žádá o nový odběr, který nabízí endpoint WebSocket. Parametry odběru předá v poli `payload`. Jedinečné ID (doporučujeme UUID) umožňuje přiřadit zprávy z odběru k požadované operaci.

Pokud už má operace se zadaným ID aktivního odběratele, server **musí** socket okamžitě uzavřít událostí `4409: Subscriber for <unique-operation-id> already exists`, bez ohledu na typ operace.

Server musí ID evidovat jen po dobu aktivního odběru. Jakmile klient operaci dokončí, může toto ID znovu použít.

```typescript
interface SubscribeMessage {
  id: '<unique-operation-id>';
  type: 'subscribe';
  payload: Record<string, unknown>;
}
```

Klient smí požádat o provedení operace **až poté**, co server potvrdí spojení zprávou `ConnectionAck`. Při předčasném požadavku server socket okamžitě uzavře událostí `4401: Unauthorized`.

### `Next`

Směr: **Server -> Klient**

Zpráva přenáší výsledky operace ze zdrojového streamu, který vznikl na základě příslušné zprávy `Subscribe`. Po odeslání všech výsledků server ukončí stream zprávou `Complete`.

```typescript
interface NextMessage {
  id: '<unique-operation-id>';
  type: 'next';
  payload: {
    data: Record<string, unknown> | null;
    error: { message: string } | null;
  }
}
```

### `Error`

Směr: **Server -> Klient**

Zpráva hlásí chybu operace požadované zprávou `Subscribe`. Chyba může nastat _před_ spuštěním operace, obvykle při validaci, nebo _během_ zpracování požadavku. Touto zprávou server operaci ukončí a další zprávy k ní už nepošle.

```typescript
interface ErrorMessage {
  id: '<unique-operation-id>';
  type: 'error';
  payload: { 
    error: { message: string } | null;
  };
}
```

### `Complete`

Směr: **obousměrný**

- **Server -> Klient** oznamuje dokončení požadované operace. Pokud server v reakci na původní zprávu `Subscribe` poslal zprávu `Error`, zprávu `Complete` už nepošle.

- **Klient -> Server** oznamuje, že klient přestal čekat na zprávy a chce odběr ukončit. Server by už neměl posílat další události k danému odběru. Pokud klient pošle zprávu `Complete` před dokončením _operace s jediným výsledkem_, server by její výsledek už neměl poslat.

Při asynchronní obousměrné komunikaci může klient poslat zprávu `Complete`, zatímco k němu ještě putují zprávy od serveru nebo když server už operaci ukončil zprávou `Error` či `Complete`. Obě strany proto musí počítat s tím, že mohou dostat zprávu k operaci, kterou už považují za dokončenou, a takovou zprávu ignorovat.

```typescript
interface CompleteMessage {
  id: '<unique-operation-id>';
  type: 'complete';
}
```

### Neplatná zpráva

Směr: **obousměrný**

Pokud některá strana přijme zprávu typu nebo formátu, který tento dokument nedefinuje, **okamžitě** uzavře socket událostí `4400: <error-message>`. V `<error-message>` může stručně uvést, proč je zpráva neplatná.

Zpráva (jiná než `Subscribe`) s ID už dokončené operace se nepovažuje za chybu. Všechna _neznámá_ ID lze ignorovat a spojení nechat otevřené.

## Příklady

Následující příklad ukazuje, jak komunikace probíhá.

<h3 id="successful-connection-initialisation">Úspěšná inicializace spojení</h3>

1. _Klient_ zahájí handshake pro WebSocket se subprotokolem `rest-transport-ws`.
1. _Server_ přijme handshake a otevře komunikační kanál WebSocket (socket).
1. _Klient_ ihned pošle zprávu `ConnectionInit`. Může k ní připojit data podle dohody se serverem.
1. _Server_ ověří požadavek na navázání spojení a při úspěchu pošle klientovi zprávu `ConnectionAck`.
1. _Klient_ dostane potvrzení a může žádat o provedení operací.
