---
title: gRPC
perex: Rozhraní gRPC bylo navrženo tak, aby poskytovalo velmi výkonný a jednotný způsob ovládání databáze evitaDB z různých programovacích jazyků pomocí stávajícího rozhraní Java API evitaDB.
date: '26.7.2023'
author: Ing. Tomáš Pozler
preferredLang: java
translated: 'true'
commit: e8e06af7e9b2183c73ba8a77c6bc034e39ac6129
---
<LS to="e,g,r">
Tato kapitola popisuje protokol gRPC pro evitaDB a týká se pouze ovladačů pro Javu a C#. Pokud vás zajímají
podrobnosti implementace gRPC, změňte preferovaný jazyk v pravém horním rohu.
</LS>
<LS to="j,c">
Cílem bylo navrhnout univerzální komunikační protokol podle [API pro Javu](https://github.com/FgForrest/evitaDB/tree/dev/evita_api/src/main/java/io/evitadb/api).
Zatímco [REST](rest.md) a [GraphQL](graphql.md) mohou používat přímo koncoví uživatelé a vývojáři, gRPC API slouží
především jako základ pro ovladače evitaDB a podobné nástroje pro práci s databází.

## Struktura API

S evitaDB se pracuje přes rozhraní z [evita_api](https://github.com/FgForrest/evitaDB/tree/dev/evita_api/src/main/java/io/evitadb/api),
konkrétně rozhraní <SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaContract.java</SourceClass> a
<SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaSessionContract.java</SourceClass>.
Při návrhu gRPC API jsme se snažili, aby odpovídající služby co nejvěrněji kopírovaly tato rozhraní. Někde jsme
ale model museli přizpůsobit možnostem gRPC. Generika, dědičnost a lambda funkce nešlo vyjádřit přímo. Úpravou
modelů to šlo obejít za cenu nadbytečných údajů.

Přímo nelze volat ani metody objektů na serveru, například relací, přes které se provádí většina operací čtení
a úprav dat. Tento problém může řešit knihovna ovladače s vlastním API. Identifikátor relace, kterou uživatel vytvořil,
se pak předává v metadatech požadavku při každém volání metody založené na rozhraní EvitaSessionContract.

Pro zjednodušení můžete ID relace uložit do sdílené paměti (viz třída `SessionIdHolder` vnořená do
<SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/interceptor/ClientSessionInterceptor.java</SourceClass>)
a při každém volání metody ho doplnit do metadat pomocí <SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/interceptor/ClientSessionInterceptor.java</SourceClass>.
Kromě `sessionId` lze do metadat nastavit další identifikátory pro [pozorovatelnost](../../operate/observe.md).
Pomocí parametrů `clientId` a `clientVersion` můžete doplnit údaje o klientovi (například název aplikace, která
používá evitaDB) a případně přidat další identifikátor pro každý dotaz nebo volání metody. Oba parametry jsou volitelné.

gRPC využívá vzdálené volání metod (RPC). Klient ve svém kódu volá metody služeb definovaných v protobufu. Server
provede jejich implementaci, zpracuje požadavek a pošle klientovi odpověď. Rozhraním
<SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaContract.java</SourceClass>
a <SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaSessionContract.java</SourceClass> odpovídají služby
<SourceClass>evita_external_api/evita_external_api_grpc/server/src/main/java/io/evitadb/externalApi/grpc/services/EvitaService.java</SourceClass>
a <SourceClass>evita_external_api/evita_external_api_grpc/server/src/main/java/io/evitadb/externalApi/grpc/services/EvitaSessionService.java</SourceClass>.
Jejich metody nabízejí stejné funkce jako základní [API pro Javu](https://github.com/FgForrest/evitaDB/tree/dev/evita_api/src/main/java/io/evitadb/api),
omezení protokolu gRPC ale práci s nimi ztěžují.

### Protocol buffers

Protocol buffers definují strukturu dat pomocí zpráv složených z podporovaných datových typů a struktur.
Při serializaci dat představují alternativu k formátům JSON a XML nezávislou na jazyce a platformě.

Hlavní výhodou protocol buffers je strukturovaný zápis dat. Objekty odpovídající definovaným typům zpráv můžete
pomocí příslušné knihovny serializovat do proudu bajtů.

S knihovnou gRPC je serializace ještě jednodušší. Se soubory protobuf nemusíte pracovat přímo. Knihovna z nich
vygeneruje třídy v cílovém jazyce a objekty serializuje automaticky.

Všechny soubory *protobuf*, které definují protokol gRPC, najdete [ve složce META-INF](https://github.com/FgForrest/evitaDB/tree/dev/evita_external_api/evita_external_api_grpc/shared/src/main/resources/META-INF/io/evitadb/externalApi/grpc).
Níže je ukázka návrhu <SourceClass>evita_external_api/evita_external_api_grpc/server/src/main/java/io/evitadb/externalApi/grpc/services/EvitaSessionService.java</SourceClass>
a několik vybraných procedur ze souboru protobuf <SourceClass>evita_external_api/evita_external_api_grpc/shared/src/main/resources/META-INF/io/evitadb/externalApi/grpc/GrpcEvitaSessionAPI.proto</SourceClass>:

```protobuf
service EvitaSessionService {
  rpc GoLiveAndClose(google.protobuf.Empty) returns (GrpcGoLiveAndCloseResponse);
  rpc Query(GrpcQueryRequest) returns (GrpcQueryResponse);
}
```

Následují definice použitých vstupních a výstupních zpráv
(kromě typu [Empty](https://protobuf.dev/reference/protobuf/google.protobuf/#empty), který pochází
[ze sady standardních typů zpráv](https://protobuf.dev/reference/protobuf/google.protobuf/) protokolu,
a proto je součástí knihovny):

```protobuf
message GrpcGoLiveAndCloseResponse {
  bool success = 1;
}

message GrpcQueryRequest {
  string query = 1;
  repeated GrpcQueryParam positionalQueryParams = 2;
  map<string, GrpcQueryParam> namedQueryParams = 3;
}

message GrpcQueryResponse {
  GrpcDataChunk recordPage = 1;
  GrpcExtraResults extraResults = 2;
}
```

<Note type="warning">

Klient i server by vždy měly používat stejné soubory protobuf s definicí protokolu gRPC API. gRPC sice nabízí
mechanismy zpětné kompatibility, spojení mezi klientem a serverem s různými verzemi protokolu ale nezaručuje.
Nezměněná volání RPC by měla fungovat i při rozdílných verzích protokolu. Změněná ani přidaná volání fungovat nebudou.

Náš klient pro Javu používá stejné schéma verzování jako serverová knihovna. Verzi serveru zjistíte voláním metody
`ServerStatus` služby `GrpcEvitaManagementAPI`. Hlavní i vedlejší verzi klientské a serverové knihovny udržujte
pokud možno shodnou. Číslo opravné verze se může lišit.

</Note>

## Připojení k serveru a vytváření relací

Pro připojení k serveru je třeba vytvořit kanál a stub pro službu, kterou chcete používat. Můžete použít jednoduchého
klienta gRPC pro Javu nebo vybavenějšího klienta, například [Armerii](https://armeria.dev/), která nabízí správu
poolu spojení, vyvažování zátěže a další funkce. Armerii používáme i na serveru, proto doporučujeme jejího klienta.

Nejprve vytvořte službu evita, přes kterou založíte relaci. Poté vytvořte službu relace, přes kterou budete pracovat
s daty a odesílat dotazy. Relace je vždy vázaná na konkrétní katalog. Ke službě relace připojte interceptor
<SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/interceptor/ClientSessionInterceptor.java</SourceClass>,
který při každém volání služby předá serveru ID relace v metadatech gRPC.

<SourceCodeTabs>

[Příklad vytvoření klienta gRPC v Armerii a připojení k serveru](/documentation/user/en/use/connectors/examples/grpc-create-session.java)

</SourceCodeTabs>

## Dotazy do databáze

Při návrhu jsme hledali způsob, jak databázový dotaz vyjádřit pomocí protobufu. Dotaz by šlo definovat jako typ
zprávy a posílat ho v binární podobě. Zvolili jsme parametrizovaný textový zápis. V dotazu můžete místo hodnot
napsat znak `?` a hodnoty předat v seznamu. Druhou možností jsou pojmenované parametry s předponou `@`. Každý
má v dotazu jedinečný název, který slouží i jako klíč v mapě hodnot. Tento zápis znají vývojáři z mnoha databázových
ovladačů, například z příkazů JDBC nebo z [dotazů s pojmenovanými parametry](https://www.baeldung.com/spring-jdbc-jdbctemplate#2-queries-with-named-parameters)
ve frameworku Spring.

Po odeslání server text dotazu rozebere a sestaví z něj objekt, který databáze může rovnou použít k provedení dotazu.

<SourceCodeTabs requires="/documentation/user/en/use/connectors/examples/grpc-create-session.java">

[Příklad vytvoření kanálu gRPC, vytvoření služby a provedení dotazu](/documentation/user/en/use/connectors/examples/grpc-client-query-call.java)

</SourceCodeTabs>

Příklad využívá metodu `convertQueryParam` ze třídy
<SourceClass>evita_external_api/evita_external_api_grpc/shared/src/main/java/io/evitadb/externalApi/grpc/query/QueryConverter.java</SourceClass>.
V jazyce klienta gRPC potřebujete obdobnou metodu, která do dotazu přidá vstupní parametry s příslušným datovým typem gRPC.

Hlavním účelem evitaDB je provádět dotazy. Jak ale ukazuje příklad, práce s databází tímto způsobem není příliš
pohodlná. Zatím chybí podpora automatického doplňování i kontroly dotazů a pro tento účel jsme dosud nevytvořili
žádný nástroj do IDE.

<Note type="info">

<NoteTitle toggles="false">

##### Jak pohodlněji posílat dotazy přes gRPC API?
</NoteTitle>

V integračních testech pracujeme s dotazem v jeho původní typově bezpečné podobě:

<SourceCodeTabs requires="/documentation/user/en/use/connectors/examples/grpc-create-session.java">

[Příklad odeslání typově bezpečného dotazu přes gRPC](/documentation/user/en/use/connectors/examples/grpc-optimized-client-query-call.java)

</SourceCodeTabs>

Tento přístup však vyžaduje implementaci modelu dotazovacího jazyka v programovacím jazyce klienta gRPC, což je
pracné. Pokud je pro daný jazyk k dispozici vhodný ovladač, doporučujeme ho použít. Práce s databází je pak pohodlnější.

</Note>

## Doporučené použití

Práci s evitaDB vám výrazně usnadní některý z našich ovladačů nebo vlastní nástroj pro sestavování dotazů. gRPC API
jsme navrhli především pro komunikaci mezi aplikacemi.

Pokud začínáte vyvíjet ovladač pro svůj preferovaný jazyk, doporučujeme prostudovat si ovladač
<SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/EvitaClient.java</SourceClass>,
ve kterém najdete postupy pro zlepšení výkonu, například jak využít pool kanálů nebo jak vytvořit a používat cache schémat.

Zkontrolujte také nastavení certifikátů TLS na serveru i u klienta. gRPC komunikuje přes HTTP/2 na spojení TCP.
Pro šifrování obousměrné komunikace se obecně doporučuje TLS a naše API ho vyžaduje. Přečtěte si proto
[pokyny k nastavení TLS](../../operate/tls.md) a podle potřeby TLS nastavte na serveru.

Pokud zvažujete vývoj vlastního ovladače, ozvěte se nám. Rádi s vámi budeme spolupracovat od návrhu až po integraci
s naším API. Poskytneme vám zpětnou vazbu, doporučení i technickou pomoc, aby ovladač fungoval spolehlivě.

### Doporučené nástroje

gRPC můžete používat z kteréhokoli podporovaného programovacího jazyka přes třídy vygenerované z definic protobuf.
Práci usnadňuje IDE s funkcemi, jako je automatické doplňování, a na webu najdete řadu návodů. Chcete-li si dostupné
služby a volání procedur vyzkoušet bez psaní kódu, můžete použít běžné nástroje pro testování API, například
[Postman](https://www.postman.com/) nebo [Insomnia](https://insomnia.rest/), které gRPC API podporují.
Pokud s gRPC začínáte, doporučujeme intuitivní nástroj [BloomRPC](https://github.com/bloomrpc/bloomrpc), který byl
vytvořen přímo pro gRPC, i když se už nevyvíjí. K dispozici je také
[přehled dalších nástrojů](https://github.com/grpc-ecosystem/awesome-grpc) pro testování gRPC API.

### Doporučené knihovny

Na webu [gRPC](https://grpc.io) najdete všechny oficiálně udržované knihovny a můžete si vybrat tu pro svůj jazyk.
Spolu s knihovnou je potřeba stáhnout i vhodný [kompilátor definic protokolu](https://grpc.io/docs/protoc-installation/),
který samotné knihovny neobsahují. Podle použitého jazyka je k dispozici jako plugin, nástroj nebo samostatná knihovna.
</LS>