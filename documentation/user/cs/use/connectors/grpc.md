---
title: gRPC
perex: gRPC API byla navržena tak, aby poskytovala velmi výkonný a jednotný způsob ovládání databáze evitaDB z různých programovacích jazyků pomocí stávající Java API evitaDB.
date: '26.7.2023'
author: Ing. Tomáš Pozler
preferredLang: java
translated: 'true'
commit: e8e06af7e9b2183c73ba8a77c6bc034e39ac6129
---
<LS to="e,g,r">
Tato kapitola popisuje gRPC protokol pro evitaDB a vztahuje se pouze na ovladače pro Javu nebo C#. Pokud vás zajímají
detaily implementace gRPC, změňte prosím preferovaný jazyk v pravém horním rohu.
</LS>
<LS to="j,c">
Hlavní myšlenkou návrhu bylo definovat univerzální komunikační protokol, který vychází z návrhu [Java API](https://github.com/FgForrest/evitaDB/tree/dev/evita_api/src/main/java/io/evitadb/api).
Na rozdíl od [REST](rest.md) a [GraphQL](graphql.md) není toto API určeno pro přímé použití koncovými uživateli / vývojáři, ale
primárně jako stavební kámen pro ovladače evitaDB nebo podobné nástroje vytvořené pro spotřebitele databáze.

## Struktura API

S evitaDB se pracuje pomocí kontraktů vystavených v [evita_api](https://github.com/FgForrest/evitaDB/tree/dev/evita_api/src/main/java/io/evitadb/api),
konkrétně rozhraní <SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaContract.java</SourceClass> a
<SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaSessionContract.java</SourceClass>.
Navrhované gRPC API si klade za cíl definovat odpovídající služby s co nejmenšími odchylkami, ale v některých případech
bylo nutné model přizpůsobit možnostem gRPC. V návrhu nebylo možné přímo modelovat generika,
dědičnost nebo lambda funkce, ale tyto problémy bylo možné obejít úpravou definovaných modelů za cenu redundantních informací.

Není také možné volat metody na instancích objektů umístěných na serveru, jako jsou sessiony, které se používají
pro většinu operací manipulace s daty a jejich získávání. Tyto problémy však lze řešit implementací
knihovny ovladače s bohatým API. Použití těchto metod na objektu session bylo nahrazeno nutností
specifikovat identifikátor uživatelem vytvořené session, který pak musí být předán v metadatech dotazu u všech metod
založených na rozhraní EvitaSessionContract.

Jedním ze způsobů, jak tento proces zjednodušit, je uložit ID session do sdíleného paměťového prostoru (příklad třídy `SessionIdHolder`
vložené v <SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/interceptor/ClientSessionInterceptor.java</SourceClass>)
a nastavit jej do metadat při každém volání metody pomocí <SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/interceptor/ClientSessionInterceptor.java</SourceClass>.
Kromě `sessionId` lze do metadat nastavit další identifikátory pro [pozorovatelnost](../../operate/observe.md).
Konkrétně se jedná o parametry `clientId` a `clientVersion`, jejichž nastavení slouží k přidání informací o
klientovi, který v dané instanci databázi používá (například to může být název aplikace využívající evitaDB)
a případně další identifikátor pro každý dotaz nebo provedenou metodu. Nastavení a použití těchto dvou parametrů je
zcela volitelné.

gRPC funguje na principu vzdáleného volání metod (RPC), tj. klient používá metody definované v protobuf službách ve
svém kódu a jejich implementace je volána na serveru, kde je požadavek zpracován a odpověď je odeslána zpět
klientovi. Pro výše zmíněné kontrakty <SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaContract.java</SourceClass>
a <SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaSessionContract.java</SourceClass> existují odpovídající
služby ve formě <SourceClass>evita_external_api/evita_external_api_grpc/server/src/main/java/io/evitadb/externalApi/grpc/services/EvitaService.java</SourceClass>
a <SourceClass>evita_external_api/evita_external_api_grpc/server/src/main/java/io/evitadb/externalApi/grpc/services/EvitaSessionService.java</SourceClass>
s obsaženými metodami podporujícími stejnou funkcionalitu jako základní [Java API](https://github.com/FgForrest/evitaDB/tree/dev/evita_api/src/main/java/io/evitadb/api), ale méně pohodlným způsobem
kvůli omezením protokolu gRPC.

### Protocol buffers

Protocol buffers jsou způsob, jak definovat strukturu dat pomocí zpráv s využitím podporovaných datových typů a struktur.
Nejsou náhradou za formáty JSON nebo XML používané pro serializaci dat, ale spíše jazykově a platformově nezávislou alternativou.

Hlavní výhodou použití protocol buffers je, že umožňují reprezentovat data strukturovaným způsobem. Objekty, které
odpovídají definovaným typům zpráv, lze serializovat do proudu bajtů pomocí příslušné knihovny.

V kombinaci s knihovnou gRPC je proces serializace ještě jednodušší. Není třeba přímo manipulovat se soubory protobuf a knihovna gRPC se postará o kompilaci protobuf souborů do nativních tříd a automatickou serializaci objektů.

Všechny *protobuf* soubory, které definují gRPC protokol, lze najít [ve složce META-INF](https://github.com/FgForrest/evitaDB/tree/dev/evita_external_api/evita_external_api_grpc/shared/src/main/resources/META-INF/io/evitadb/externalApi/grpc).
Níže je ukázka návrhu <SourceClass>evita_external_api/evita_external_api_grpc/server/src/main/java/io/evitadb/externalApi/grpc/services/EvitaSessionService.java</SourceClass>
a několik vybraných procedur v protobuf souboru <SourceClass>evita_external_api/evita_external_api_grpc/shared/src/main/resources/META-INF/io/evitadb/externalApi/grpc/GrpcEvitaSessionAPI.proto</SourceClass>:

```protobuf
service EvitaSessionService {
  rpc GoLiveAndClose(google.protobuf.Empty) returns (GrpcGoLiveAndCloseResponse);
  rpc Query(GrpcQueryRequest) returns (GrpcQueryResponse);
}
```

spolu s definicí použitých vstupních/výstupních zpráv
(kromě typu [Empty](https://protobuf.dev/reference/protobuf/google.protobuf/#empty), který pochází
[z kolekce standardních typů zpráv](https://protobuf.dev/reference/protobuf/google.protobuf/), jež jsou součástí
protokolu a proto jsou zahrnuty v knihovně):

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

Všechny protobuf soubory, které definují gRPC API protokol, by měly být vždy synchronizovány mezi klientem a serverem.
Ačkoli gRPC poskytuje určité mechanismy pro zpětnou kompatibilitu, neexistuje záruka, že klient bude schopen
se serverem komunikovat, pokud protokol není stejný. Nezměněné RPC by měly fungovat i při rozdílném protokolu, jakékoli změny nebo rozšíření však fungovat nebudou.

Java klient, který poskytujeme, zachovává stejný schéma verzování jako serverová knihovna. Verzi serveru lze snadno
získat ze serveru zavoláním metody `ServerStatus` ze služby `GrpcEvitaManagementAPI`. Měli byste
se snažit udržovat hlavní/vedlejší verzi klientské a serverové knihovny stejnou, ale patch verze se může lišit.

</Note>

## Připojení k serveru a vytváření session

Pro připojení k serveru je třeba vytvořit kanál a stub pro službu, kterou chcete používat. Můžete použít jednoduchého
gRPC java klienta nebo výkonnější implementaci klienta jako [Armeria](https://armeria.dev/), která poskytuje další
funkce jako poolování spojení, vyvažování zátěže a další. Protože Armerii používáme i na straně serveru, doporučujeme
použít také jejich klienta.

Nejprve je třeba vytvořit evita službu, ze které můžete vytvořit session. Za druhé je třeba vytvořit službu session,
která je klíčová pro všechny operace manipulace s daty a odesílání dotazů. Session je vždy vázána na
konkrétní katalog a je třeba ji dekorovat pomocí <SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/interceptor/ClientSessionInterceptor.java</SourceClass>, který bude propagovat ID session na server při každém volání
služby session v gRPC metadatech.

<SourceCodeTabs>

[Příklad vytvoření Armeria gRPC klienta a připojení k serveru](/documentation/user/en/use/connectors/examples/grpc-create-session.java)

</SourceCodeTabs>

## Dotazování na databázi

Jednou z výzev návrhu bylo najít způsob, jak reprezentovat databázové dotazy s využitím možností protobuf. Zatímco je
možné definovat typ zprávy, která reprezentuje dotaz a předat serializovaný dotaz v binární podobě, rozhodli jsme se
pro parametrizovanou řetězcovou podobu, kde parametry lze nahradit symbolem `?` a seznam parametrů lze předat s takovým
dotazem. Alternativou je použití pojmenovaných parametrů s prefixem `@`, které se používají s unikátním názvem v dotazu a zároveň jsou vloženy do mapy jako klíče, kde každý pojmenovaný parametr má
odpovídající hodnotu. Tato forma je vývojářské komunitě dobře známá a používá ji mnoho databázových ovladačů – zejména
ve formě JDBC statementů nebo [pojmenovaných dotazů](https://www.baeldung.com/spring-jdbc-jdbctemplate#2-queries-with-named-parameters)
zavedených frameworkem Spring.

V této podobě uživatel odešle dotaz na server, který zpracuje řetězcovou podobu a vytvoří objekt reprezentující
požadovaný dotaz, připravený k provedení databází.

<SourceCodeTabs requires="/documentation/user/en/use/connectors/examples/grpc-create-session.java">

[Příklad vytvoření gRPC kanálu a služby nad ním a provedení dotazu](/documentation/user/en/use/connectors/examples/grpc-client-query-call.java)

</SourceCodeTabs>

Příklad využívá metodu `convertQueryParam` ze třídy <SourceClass>evita_external_api/evita_external_api_grpc/shared/src/main/java/io/evitadb/externalApi/grpc/query/QueryConverter.java</SourceClass>. Podobnou metodu je třeba implementovat v cílovém jazyce gRPC klienta pro registraci
vstupních parametrů konkrétního gRPC datového typu pro dotaz.

Hlavním účelem evitaDB je provádění dotazů. Jak však ukazuje výše uvedený příklad, práce s databází
tímto způsobem není nejpohodlnější. Bohužel v současné době není k dispozici podpora pro intellisense ani
validaci dotazů a zatím jsme nevyvinuli žádné IDE nástroje, které by tuto nevýhodu řešily.

<Note type="info">

<NoteTitle toggles="false">

##### Existuje lepší způsob, jak volat dotazy přes gRPC API?
</NoteTitle>

Ano, existuje, a v našich integračních testech tento způsob použití neuvidíte. Místo toho pracujeme s dotazem v jeho
původní typově bezpečné podobě:

<SourceCodeTabs requires="/documentation/user/en/use/connectors/examples/grpc-create-session.java">

[Příklad alternativního volání gRPC dotazu](/documentation/user/en/use/connectors/examples/grpc-optimized-client-query-call.java)

</SourceCodeTabs>

Tento přístup však vyžaduje, aby model dotazovacího jazyka byl implementován v cílovém gRPC jazyce, což
vyžaduje značné úsilí. Vždy doporučujeme používat vhodné klientské ovladače, pokud jsou pro cílový jazyk k dispozici,
protože to posouvá vývojářský zážitek na vyšší úroveň.

</Note>

## Doporučené použití

Pro maximální využití gRPC API důrazně doporučujeme použít některý z námi implementovaných ovladačů nebo si vytvořit vlastní nástroj pro
usnadnění dotazování. To výrazně zlepší vaši zkušenost s evitaDB. Přímé použití gRPC API vývojáři nebylo zamýšleno a bylo navrženo spíše jako rozhraní „stroj-stroj“.

Pokud začínáte vyvíjet ovladač pro svůj preferovaný jazyk, doporučujeme prostudovat si ovladač
<SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/EvitaClient.java</SourceClass>,
který obsahuje mnoho inspirativních řešení pro lepší výkon, například jak řešit poolování kanálů nebo jak vytvářet a
používat cache schémat.

Důležité je také nezapomenout na TLS certifikáty, které je třeba správně nastavit jak na straně serveru, tak na straně
klienta. gRPC komunikuje přes HTTP/2 a data jsou posílána přes TCP spojení, přičemž obecně se doporučuje
používat TLS pro šifrování obousměrné komunikace. Naše API to vyžaduje, proto doporučujeme přečíst si
[instrukce](../../operate/tls.md) týkající se TLS a v případě potřeby jej nastavit na serveru.

Pokud zvažujete vývoj vlastního ovladače, rádi vám nabídneme podporu a vedení v průběhu celého procesu. Jsme více než ochotni poskytnout potřebnou zpětnou vazbu, doporučení a asistenci, abychom zajistili
bezproblémové fungování vašeho ovladače. Na vašem úspěchu nám záleží a jsme odhodláni s vámi úzce spolupracovat,
aby integrace vašeho ovladače s naším API byla úspěšná a přínosná zkušenost. Neváhejte nás kontaktovat.
Jsme tu, abychom vám pomohli!

### Doporučené nástroje

Je důležité si uvědomit, že gRPC je navrženo pro použití z jakéhokoliv podporovaného programovacího jazyka pomocí
tříd generovaných na základě protobuf, případně s přívětivým IDE, které poskytuje výhody jako intellisense, takže jeho použití je poměrně přímočaré a na webu je k dispozici mnoho zdrojů a návodů.
Pro testovací účely bez psaní kódu, tedy pro vyzkoušení dostupných služeb a volání poskytovaných procedur,
lze použít klasické nástroje pro testování API jako [Postman](https://www.postman.com/) nebo
[Insomnia](https://insomnia.rest/), které již podporují komunikaci s gRPC API.
Pokud však s gRPC začínáte, doporučujeme nástroj [BloomRPC](https://github.com/bloomrpc/bloomrpc), i když je
deprecated, protože je intuitivnější a věnovaný této technologii. Alternativně existuje mnoho skvělých
alternativ pro testování gRPC API, které lze najít [zde](https://github.com/grpc-ecosystem/awesome-grpc).

### Doporučené knihovny

Všechny oficiálně udržované knihovny najdete na webu [gRPC](https://grpc.io), odkud si můžete vybrat knihovnu pro
váš vlastní programovací jazyk. Spolu s knihovnou je také třeba stáhnout vhodný protokolový [kompilátor](https://grpc.io/docs/protoc-installation/),
který není přímo součástí žádné z knihoven. Přichází ve formě pluginů, nástrojů nebo zcela samostatných
knihoven – záleží jen na použitém jazyce.
</LS>