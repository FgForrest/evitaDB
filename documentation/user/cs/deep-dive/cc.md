---
title: Zachycení změn
perex: |
  Change Data Capture (CDC) je vzor pro detekci a streamování událostí o vkládání, aktualizaci a mazání dat ze zdrojové databáze v téměř reálném čase.
  Umožňuje replikaci dat s nízkou latencí, pracovní postupy řízené událostmi a synchronizaci služeb bez náročných dávkových úloh. Pokud vás zajímá, jak je CDC implementováno v evitaDB a jak zajišťujeme jeho spolehlivost, čtěte dále.
date: '1.11.2025'
author: Jan Novotný, Lukáš Hornych
translated: 'true'
commit: '5398d835087982371e518141bb5d1caaadc0bfee'
---
Change Data Capture (CDC) je v podstatě filtrovaný proud logických operací ze zápisového protokolu databáze (Write-Ahead Log, WAL). Když potvrdíte změny v databázi, databáze je nejprve zapíše do WAL a teprve potom je promítne do sdíleného stavu a datových souborů. Po havárii nebo jiném selhání tak může znovu provést všechny transakce, u nichž potvrdila trvalé uložení.

WAL v evitaDB ukládá operace v pořadí a vyznačuje hranice transakcí. Po přečtení binárního formátu by výpis vypadal přibližně takto:

```
TRANSACTION: txId=16c9...40c7, version=41, mutationCount = 2, walSizeInBytes=891, commitTimestamp=2025-10-23T13:31:12.283+02:00
ENTITY_UPSERT: entityPrimaryKey=1234, entityType="Product", entityExistence=MAY_EXIST, localMutations={
    UPSERT_ATTRIBUTE: attributeName="title", locale=Locale.ENGLISH, value="New product title"
    UPSERT_PRICE: priceId=5678, priceList="DEFAULT", currency="USD", priceWithTax=199.99, priceWithoutTax=179.99, taxRate=20
}
TRANSACTION: ...
```

## Implementace v Javě

Pro streamování změn v Javě se nabízí `Flow API`, které přinesla Java 9. Definuje standard pro asynchronní zpracování streamů s neblokujícím zpětným tlakem (backpressure). Základními rozhraními Flow API jsou `Publisher`, `Subscriber` a `Subscription`. `Publisher` vytváří položky a posílá je přihlášeným odběratelům typu `Subscriber`. `Subscription` představuje odběr mezi rozhraními `Publisher` a `Subscriber`. Odběratel si přes něj může vyžádat položky nebo odběr zrušit.

Rozhraní je velmi jednoduché a nechává nám málo prostoru pro vlastní návrh. Aby si klient mohl zvolit, které změny chce dostávat, předává kritéria filtrování metodě, která vytváří `Publisher`. Samotný publisher pak obsahuje pouze metodu `void subscribe(Subscriber)`. Na první pohled to může působit složitě, protože klient obvykle nepotřebuje přihlásit více odběratelů ke stejnému CDC streamu. Jen tak ale vyhovíme specifikaci Flow API a zajistíme potřebnou interoperabilitu. CDC stream se všemi změnami schématu a dat včetně úplných těl mutací vytvoříte takto:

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

Rychlost čtení CDC streamu závisí na latenci sítě a na tom, jak rychle klient data zpracovává. Server nesmí pomalým klientům posílat víc dat, než stačí zpracovat. Zároveň se kvůli nim nesmí zpomalit zpracování WAL ani vyčerpat paměť serveru hromaděním příliš velkého množství dat v bufferech. Rychlým klientům potřebujeme změny doručovat s co nejmenším zpožděním. Čtení ze souboru WAL pro každého klienta zvlášť by bylo pomalé a náročné na prostředky.

Proto CDC pracuje ve dvou režimech. Vycházíme ze dvou předpokladů:

1. většinu klientů CDC zajímají nejnovější změny
2. většina klientů CDC s přiměřeně velkým bufferem stíhá číst změny tak rychle, jak se promítají do sdíleného stavu

Pro každou odlišnou strategii filtrování (predikát) máme samostatnou sdílenou instanci <SourceClass>evita_engine/src/main/java/io/evitadb/core/cdc/ChangeCatalogCaptureSharedPublisher.java</SourceClass> s interním kruhovým bufferem omezené velikosti. Když transakční engine zpracuje mutaci, předá objektovou reprezentaci záznamu WAL všem sdíleným publisherům. Každý z nich použije vlastní predikát. Pokud mu mutace vyhoví, publisher ji převede na událost CDC určenou k doručení klientovi a hned ji zapíše do kruhového bufferu. Objekty mutací z WAL tak držíme v paměti jen po nezbytnou dobu a uchováváme jen události CDC, které potřebuje alespoň jeden odběratel.

Události ještě nemusí být připravené k odeslání, protože se mutace zatím nemusely promítnout do sdíleného stavu databáze. Změny smějí být vidět až na konci transakce a více menších transakcí zpracováváme a promítáme do sdíleného stavu hromadně v časových oknech. Každý publisher si proto v kruhovém bufferu drží vlastní mezní pozici (watermark). Číst lze jen události starší než poslední „publikovaná“ transakce. Odběratelé tak nikdy nečtou události o změnách, které ve sdíleném stavu databáze ještě nejsou vidět.

Každý odběratel má vlastní odběr s interní frontou událostí k doručení. Odběr si pamatuje pozici poslední přečtené události (jde o ukazatel na pozici ve WAL), takže několik odběratelů téhož publisheru může číst různou rychlostí. Když si odběratel vyžádá další události, zkusíme je doručit z interní fronty. Pokud je prázdná, zkusíme číst ze sdíleného kruhového bufferu publisheru. Mohou nastat tři situace:

1. Ve sdíleném kruhovém bufferu je další událost. Načteme ji, vložíme do fronty odběru a doručíme odběrateli.
2. Ve sdíleném kruhovém bufferu není žádná nová událost. Přestaneme číst a počkáme na další události.
3. Odběratel příliš zaostává a sdílený kruhový buffer už přepsal události, které ještě nepřečetl.

Ve druhém případě „probudíme“ všechny čekající odběry, jakmile do sdíleného kruhového bufferu dorazí nové události. Rychlí odběratelé je tak dostanou co nejdřív. U vzdálených klientů vzniká krátká prodleva, než události převezme thread pool, který je doručuje přes webová API. Pravidelná úloha navíc jednou za minutu probudí každý čekající odběr s nevyřízeným požadavkem. Pokud je thread pool serveru příliš vytížený, aby odběr probudil, požadavek zůstane čekat a odběr se probudí při další události nebo při příštím běhu úlohy.

Ve třetím případě přepneme odběr do režimu opětovné synchronizace. Mutace čteme přímo ze souboru WAL, dokud odběratel nedožene zpoždění a nebude možné bezpečně obnovit čtení ze sdíleného kruhového bufferu. Pomalí odběratelé tak neblokují celý systém CDC a vždy mohou dohnat nejnovější stav.

Abychom šetřili paměť, každou událost z fronty odběru odstraníme hned po předání odběrateli. Ze sdíleného kruhového bufferu ji odstraníme, jakmile ji minou čtecí pozice všech známých odběrů. Když všichni odběratelé stíhají a předají klientům všechny události, fronty i kruhové buffery zůstanou prázdné a garbage collector může objekty událostí CDC uvolnit.

### Implementace v gRPC

Klient pro Javu používá gRPC API. Když v něm využijete rozhraní publisheru a odběratele, klient přijímá události ze serveru přes gRPC stream. Stream otevře, až když na publisheru zavoláte metodu `subscribe(...)`. Vytvořením publisheru se do paměti klienta pouze uloží definice odběru. Kritéria filtrování klient serveru předá až při přihlášení k odběru.

Java Flow API a streamovací API gRPC na straně klienta propojují adaptéry. Implementují rozhraní Flow API a se serverem komunikují prostřednictvím streamovacích stubů gRPC. Zpětný tlak zajišťuje řízení toku v gRPC. Když si odběratel vyžádá další položky, klient si je vyžádá z gRPC streamu. Když odběratel nestíhá, klient si další položky přestane vyžadovat a server je automaticky přestane odesílat.

Odběr můžete kdykoli zrušit ze strany klienta. Tím se uzavře gRPC stream a uvolní se všechny prostředky i na serveru. Každý klient s podporou gRPC může implementovat odběratele CDC, použít stejná kritéria filtrování a přijímat stejné události jako klient pro Javu.

### Implementace v GraphQL

Přes [subscriptions API](https://graphql.org/learn/subscriptions/) v GraphQL se můžete přihlásit k odběru událostí CDC. Pro odběry jsme zvolili protokol [GraphQL over WebSocket](https://github.com/enisdenjo/graphql-ws/blob/master/PROTOCOL.md), aby se ke streamu mohli snadno připojit stávající klienti GraphQL.

Server propojí stream klienta přes WebSocket se streamem Java Flow API, ze kterého čte události databáze. Když klient otevře odběr přes WebSocket, vyžádá si nový publisher se streamem CDC z evitaDB. Všechny následné události se pak klientovi posílají přes WebSocket.

Zpětný tlak zajišťuje řízení toku přes WebSocket. Jakmile klient požádá o další události, vyžádáme si je ze streamu Java Flow. Pokud klient nestíhá, další události si ze streamu Java Flow přestaneme vyžadovat. Klient může odběr kdykoli zrušit. Stream Java Flow se pak na serveru uzavře a uvolní se všechny prostředky.

### Implementace v REST API

REST API funguje podobně jako GraphQL API. OpenAPI pro rozhraní s aktualizacemi v reálném čase přímo neurčuje žádný standard a takové rozhraní v základní specifikaci nelze ani popsat. Vytvořili jsme proto [vlastní specifikaci pro komunikaci přes WebSocket](/documentation/user/en/use/connectors/rest-over-websocket-protocol.md) založenou na protokolu [GraphQL over WebSocket](https://github.com/enisdenjo/graphql-ws/blob/master/PROTOCOL.md). Vlastní protokol v základní specifikaci OpenAPI přímo popsat nemůžeme. Pro vývojáře klientů jsme do ní zatím přidali alespoň typy CDC, například objekty mutací a událostí.

Server propojí stream klienta přes WebSocket se streamem Java Flow API, ze kterého čte události databáze. Když klient otevře odběr přes WebSocket, vyžádá si nový publisher se streamem CDC z evitaDB. Všechny následné události se pak klientovi posílají přes WebSocket.

Stejně jako u GraphQL zajišťuje zpětný tlak řízení toku přes WebSocket.