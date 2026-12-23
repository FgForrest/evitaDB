---
title: Zachycení změn
perex: |
  Change Data Capture (CDC) je vzor pro detekci a streamování vkládání, aktualizací a mazání ze zdrojové databáze v téměř reálném čase.
  Umožňuje replikaci dat s nízkou latencí, workflow založené na událostech a udržuje služby synchronizované bez náročných dávkových úloh. Pokud vás zajímá, jak je CDC implementováno v evitaDB a jak zajišťujeme jeho spolehlivost, čtěte dále.
date: '1.11.2025'
author: Jan Novotný, Lukáš Hornych
translated: 'true'
commit: '5398d835087982371e518141bb5d1caaadc0bfee'
---
Change Data Capture (CDC) je v podstatě filtrovaný proud logických operací čtených z Write-Ahead Logu (WAL) databáze. Když potvrdíte změny v databázi, tyto změny jsou nejprve zapsány do WAL, než jsou aplikovány do skutečného sdíleného stavu databáze a jejích datových souborů. To zajišťuje, že v případě havárie nebo selhání může databáze stále aplikovat všechny transakce, které byly potvrzeny a označeny jako trvalé.

V evitaDB je WAL implementován jako sekvence operací zabalených do hranic transakcí. Pokud byste mohli číst náš binární formát, viděli byste něco jako toto:

```
TRANSACTION: txId=16c9...40c7, version=41, mutationCount = 2, walSizeInBytes=891, commitTimestamp=2025-10-23T13:31:12.283+02:00
ENTITY_UPSERT: entityPrimaryKey=1234, entityType="Product", entityExistence=MAY_EXIST, localMutations={
    UPSERT_ATTRIBUTE: attributeName="title", locale=Locale.ENGLISH, value="New product title"
    UPSERT_PRICE: priceId=5678, priceList="DEFAULT", currency="USD", priceWithTax=199.99, priceWithoutTax=179.99, taxRate=20
}
TRANSACTION: ...
```

## Java implementace

Přirozený způsob, jak implementovat streamování změn v Javě, je použít `Flow API`, které bylo představeno v Javě 9. Definuje standard pro asynchronní zpracování proudů s neblokujícím zpětným tlakem (backpressure). Hlavními stavebními bloky Flow API jsou `Publisher`, `Subscriber` a `Subscription`. `Publisher` produkuje položky a posílá je `Subscriberům`, kteří se k němu přihlásili. `Subscription` reprezentuje vztah mezi `Publisherem` a `Subscriberem`, což umožňuje `Subscriberovi` požadovat položky a zrušit odběr.

Rozhraní je velmi minimalistické a nedává nám mnoho prostoru pro návrh. Protože potřebujeme umožnit klientům definovat strategii filtrování změn, které chtějí přijímat, musíme ji uzavřít do metody, která vytváří `Publisher`. Samotný publisher pak obsahuje pouze metodu `void subscribe(Subscriber)`. To se může na první pohled zdát složité, protože klient obvykle nepotřebuje přihlásit více subscriberů ke stejnému CDC streamu, ale je to jediný způsob, jak vyhovět specifikaci Flow API (která nám přináší potřebnou interoperabilitu). Takže pro vytvoření CDC streamu, který zachytává všechny změny schématu a dat s plnými těly mutací, by kód vypadal takto:

```java
// otevřete pouze pro čtení session pro přístup ke katalogu
try (final EvitaSessionContract session = evita.createReadOnlySession("evita")) {
    // načtěte historii změn z katalogu
    final ChangeCapturePublisher<ChangeCatalogCapture> changePublisher =
	    session.registerChangeCatalogCapture(
	        ChangeCatalogCaptureRequest.builder()
	            // zachytávejte změny schématu i dat
	            .criteria(
	                // zachytávejte všechny změny schématu
	                ChangeCatalogCaptureCriteria.builder()
	                    .schemaArea()
	                    .build(),
	                // zachytávejte všechny změny dat
	                ChangeCatalogCaptureCriteria.builder()
	                    .dataArea()
	                    .build()
	            )
	            // zahrňte plná těla mutací
	            .content(ChangeCaptureContent.BODY)
	            .build()
        );

    // přihlaste jednoho nebo více subscriberů ke stejnému publisheru
	changePublisher.subscribe(
        ... implementace subscriberu ...
	);
}
```

### Zpracování zpětného tlaku (backpressure)

Problém u CDC streamů je, že rychlost čtení závisí na latenci sítě a rychlosti zpracování klienta. Pokud je klient pomalý, server ho nesmí zahlcovat daty rychleji, než je schopen je zpracovat. Musíme také zabránit zpomalení zpracování WAL na serveru nebo vyčerpání paměti serveru tím, že by se pro pomalé klienty bufferovalo příliš mnoho dat. Na druhou stranu potřebujeme posílat data co nejrychleji rychlým klientům, abychom minimalizovali zpoždění mezi změnami dat a jejich doručením. Čtení z WAL souboru pro každého klienta zvlášť by bylo pomalé a náročné na zdroje.

Proto máme dvourychlostní implementaci, která staví na dvou předpokladech:

1. většinu CDC klientů zajímají nejnovější změny
2. většina CDC klientů dokáže držet krok s rychlostí, jakou jsou změny začleňovány do sdíleného stavu (s použitím rozumného bufferování)

Pro každou unikátní strategii filtrování (predikát) udržujeme samostatnou sdílenou instanci <SourceClass>evita_engine/src/main/java/io/evitadb/core/cdc/ChangeCatalogCaptureSharedPublisher.java</SourceClass>, která obsahuje interní kruhový buffer omezené velikosti. Když transakční engine databáze zpracuje mutaci, vloží objektovou reprezentaci záznamu WAL do každého sdíleného publisheru, který aplikuje svůj unikátní predikát. Pouze pokud predikát vyhovuje, publisher převede mutaci na CDC událost, která je odeslána klientovi. CDC události jsou okamžitě zapsány do interního kruhového bufferu. Tímto způsobem nedržíme objekty WAL mutací v paměti déle, než je nutné, a uchováváme pouze objekty CDC událostí, které jsou skutečně potřeba alespoň jednomu subscriberovi.

Tyto události nemusí být stále připraveny k odeslání subscriberům, protože účinky mutace ještě nemusely dosáhnout sdíleného stavu databáze (změny musí být viditelné až na konci transakce, a když je více malých transakcí, jsou zpracovány a aplikovány hromadně v časových oknech). Proto každý publisher udržuje svůj vlastní "watermark" v kruhovém bufferu a pouze události, které jsou starší než poslední "publikovaná" transakce, jsou dostupné ke čtení. Tím zajišťujeme, že subscribeři nikdy nečtou události, které ještě nejsou ve sdíleném stavu databáze viditelné.

Pro každého subscribera udržujeme jeho vlastní subscription s interní frontou obsahující události určené k doručení subscriberovi. Každá subscription si také udržuje svůj vlastní watermark poslední přečtené události (ve skutečnosti ukazatel na pozici ve WAL), takže ke stejnému publisheru může být připojeno více subscriberů, kteří čtou události různou rychlostí. Když subscriber požaduje více událostí, snažíme se je doručit z interní fronty. Pokud je fronta prázdná, pokusíme se načíst více událostí ze sdíleného kruhového bufferu publisheru a mohou nastat tři možné výsledky:

1. ve sdíleném kruhovém bufferu publisheru je další událost—načteme ji, vložíme do fronty subscription a doručíme subscriberovi
2. ve sdíleném kruhovém bufferu publisheru není žádná nová událost—přestaneme číst a čekáme na nové události
3. subscriber příliš zaostává a sdílený kruhový buffer publisheru již přepsal události, které subscriber ještě nepřečetl

Ve druhém případě "probudíme" všechny spící subscriptiony, když do sdíleného kruhového bufferu publisheru dorazí nové události. To zajišťuje, že všichni rychlí subscribeři dostanou své události co nejdříve (samozřejmě v případě vzdálených klientů je zde krátké zpoždění, než události převezme thread pool, který zajišťuje šíření událostí přes webová API). Periodická úloha také jednou za minutu probudí každou spící subscription s nevyřízeným požadavkem, takže když je thread pool serveru příliš zaneprázdněný na to, aby přijal probuzení, subscription si uchová svůj požadavek a je znovu probuzena při další události nebo při dalším běhu této úlohy.

Ve třetím případě přepneme subscription do "resync módu", kdy začneme číst mutace přímo ze souboru WAL, přeskočíme sdílený kruhový buffer publisheru, dokud nedosáhneme stavu, kdy lze subscribera bezpečně přepnout zpět na čtení ze sdíleného kruhového bufferu publisheru (až subscriber dožene zpoždění). Tímto způsobem zajišťujeme, že pomalí subscribeři neblokují celý CDC systém, ale vždy se mohou resynchronizovat na nejnovější stav.

Abychom zabránili zbytečné spotřebě paměti, události jsou z fronty subscription odstraněny, jakmile jsou předány subscriberovi. Události ve sdíleném kruhovém bufferu publisheru jsou odstraněny, jakmile všechny známé subscriptiony posunou své watermarks za ně. Pokud jsou tedy všichni subscribeři dostatečně rychlí a poslali všechny události svým klientům, všechny fronty i kruhové buffery jsou prázdné (ale co je důležitější—všechny objekty CDC událostí mohou být uvolněny garbage collectorem).

### gRPC implementace

Náš Java klient staví na našem gRPC API, takže když v Java klientovi použijete publisher/subscriber API, pod povrchem využívá gRPC streamování pro příjem událostí ze serveru. Na klientovi nastavíme gRPC stream v okamžiku, kdy je na publisheru zavolána metoda `subscribe(...)`. Vytvoření instance publisheru pouze vytvoří novou definici v paměti klienta, připravenou vytvořit nové gRPC předplatné předáním filtračních kritérií serveru, ale zatím se serverem nekomunikuje.

Java Flow API a gRPC streaming API jsou na straně klienta překládány pomocí adapter tříd, které implementují rozhraní Flow API a používají gRPC streaming stuby pro komunikaci se serverem. Zpracování zpětného tlaku je implementováno pomocí mechanismů řízení toku v gRPC, takže když subscriber požaduje více položek, požadujeme více položek z gRPC streamu. Když je subscriber pomalý, přestaneme požadovat další položky z gRPC streamu, což automaticky zastaví server v odesílání dalších položek.

Díky možnostem gRPC streamování můžeme kdykoli zrušit subscription ze strany klienta, což uzavře gRPC stream a uvolní všechny prostředky i na straně serveru. Implementace CDC není omezena pouze na Java klienty. Jakýkoli klient podporující gRPC může implementovat CDC subscriber se stejnými filtračními kritérii a přijímat stejné události jako Java klient.

### GraphQL implementace

Náš GraphQL API používá [subscriptions API](https://graphql.org/learn/subscriptions/) pro možnost přihlásit se k odběru CDC událostí. Zvolili jsme protokol [GraphQL over WebSocket](https://github.com/enisdenjo/graphql-ws/blob/master/PROTOCOL.md) pro implementaci subscriptionů, aby se existující GraphQL klienti mohli snadno připojit ke streamu.

Pod povrchem je WebSocket stream od klienta překládán na Java Flow API stream pro příjem událostí z engine. Když klient otevře WebSocket stream se subscriptionem, požádá o nový publisher s CDC streamem z evitaDB engine, který posílá všechny budoucí události zpět přes WebSocket stream klientovi.

Zpracování zpětného tlaku je implementováno pomocí mechanismů řízení toku WebSocket, takže když klient požaduje více událostí, požadujeme více událostí z Java Flow streamu. Když je klient pomalý, přestaneme požadovat další události z Java Flow streamu. Díky možnostem streamování přes WebSocket můžeme kdykoli zrušit subscription ze strany klienta, což uzavře Java Flow stream na straně serveru a uvolní všechny prostředky.

### REST implementace

Naše REST API je implementováno podobně jako GraphQL API. Nicméně OpenAPI specifikace přímo nestanovuje žádný standard pro API s real-time aktualizacemi, ani není možné jej v základní OpenAPI specifikaci zdokumentovat. Proto jsme se rozhodli vytvořit [vlastní specifikaci WebSocket](/documentation/user/en/use/connectors/rest-over-websocket-protocol.md) založenou na protokolu [GraphQL over WebSocket](https://github.com/enisdenjo/graphql-ws/blob/master/PROTOCOL.md). Ačkoli základní OpenAPI specifikace nám neumožňuje přímo dokumentovat vlastní protokol, prozatím jsme do OpenAPI specifikace zahrnuli CDC typy, aby měli vývojáři klientů alespoň nějaký základ (např. objekty mutací, objekty CDC událostí atd.).

Pod povrchem je WebSocket stream od klienta překládán na Java Flow API stream pro příjem událostí z engine. Když klient otevře WebSocket stream se subscriptionem, požádá o nový publisher s CDC streamem z evitaDB engine, který posílá všechny budoucí události zpět přes WebSocket stream klientovi.

Zpracování zpětného tlaku funguje podobně jako u GraphQL implementace, pomocí mechanismů řízení toku WebSocket.