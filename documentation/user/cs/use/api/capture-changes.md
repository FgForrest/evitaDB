---
title: Zachytávání změn dat
perex: Zachytávání změn dat (CDC) je návrhový vzor používaný ke sledování a zachycování změn provedených ve schématu a datech v databázi. evitaDB podporuje CDC prostřednictvím všech svých API, což umožňuje vývojářům velmi snadno monitorovat a reagovat na změny dat téměř v reálném čase v jejich preferovaném programovacím jazyce. Tento dokument vysvětluje, jak implementovat CDC pomocí našeho API.
date: '21.10.2025'
author: Ing. Jan Novotný
proofreading: needed
preferredLang: java
translated: 'true'
commit: '4c7c4716566189b47000b3e3cd46581b58ccbe7f'
---
Databáze zapisuje všechny změny do logu [Write-Ahead Log (WAL)](https://en.wikipedia.org/wiki/Write-ahead_logging). Tento log zajišťuje integritu a trvanlivost dat a slouží také k zachytávání změn dat (CDC). Jakmile se katalog přepne do transakčního stavu `ACTIVE`, mohou klienti začít odebírat změny schématu i dat katalogu.

Změny můžete odebírat také na úrovni celého databázového enginu. Tento odběr sleduje operace jako vytvoření nebo smazání katalogu a další globální události (podrobnosti naleznete v [kapitole Control Engine](control-engine.md)).

<Note type="warning">

U katalogů ve stavu `WARMING_UP` není zachytávání změn dostupné, protože se v této fázi do WAL nezapisuje.
Jde o úvodní fázi, ve které by klienti ještě neměli katalog dotazovat. Počkejte, až katalog přejde do stavu `ACTIVE`, a berte jeho data v tomto okamžiku jako konzistentní snapshot první verze katalogu.

</Note>

<Note type="info">

Změny enginu a změny katalogu nelze odebírat v jediném streamu, protože každý pracuje na jiné úrovni. Odběr změn katalogu je vždy vázaný na konkrétní název katalogu. Pokud potřebujete sledovat změny ve všech katalozích, přihlaste se k odběru změn enginu a pak zvlášť k odběru změn každého katalogu. Stream změn enginu vás upozorní na vznik a smazání katalogů, takže podle těchto událostí můžete katalogové odběry zakládat a rušit.

</Note>

Základní princip ve všech API je stejný:

1. klienti určí podmínku, podle které se vybírají změny,
2. zvolí verzi katalogu, od které chtějí změny dostávat,
3. a přihlásí se k odběru streamu změn.

Od té chvíle dostávají klienti oznámení o všech změnách, které odpovídají jejich kritériím. Změny přicházejí v pořadí, v jakém proběhly, a klienti je tak mohou ve stejném pořadí zpracovat. Druhý krok je volitelný. Bez výchozí verze začne stream od příští verze katalogu.

## Životní cyklus odběru

Stream změn po přihlášení běží, dokud nenastane jedna z následujících situací:

1. klient výslovně zruší odběr
2. klient nestíhá zpracovávat příchozí změny (backpressure)
3. klient během zpracování vyvolá výjimku
4. klient nezareaguje v časovém limitu
5. server se vypne nebo někdo katalog smaže či nahradí
6. server nezareaguje v časovém limitu
7. vyprší TTL (time-to-live) odběru – viz [nastavení konfigurace](../connectors/java.md#konfigurace)
8. katalog nemůže poskytnout změny od požadované pozice (viz [obnovení odběru změn katalogu](#obnovení-odběru-změn-katalogu))

Odběr může skončit z různých důvodů a klient by s tím měl počítat. Obvykle stačí v odběrateli implementovat rozhraní `AutoCloseable` a v metodě `close()` odběr obnovit nebo jeho obnovení naplánovat v jiné službě aplikace. Odběratel by si měl ukládat pozici poslední úspěšně zpracované události, aby po obnovení mohl pokračovat od správného místa. U odběru změn katalogu tuto pozici tvoří `catalogId`, `version` a `index` záznamu. Odběr začíná zadanou verzí a indexem včetně. Pokud tedy první událost po obnovení odpovídá naposledy zpracované verzi a indexu, přeskočte ji.

### Obnovení odběru změn katalogu

Číslo verze má význam jen v rámci jedné instance katalogu. Když katalog nahradíte (třeba po úplné reindexaci do dočasného katalogu), obnovíte ze zálohy nebo pod jeho název dosadíte kopii, má katalog pod tímto názvem jinou identitu a vlastní řadu verzí. Přejmenování katalogu ani restart serveru jeho identitu a verze nemění. Pozici pro obnovení odběru změn katalogu proto tvoří trojice `(catalogId, version, index)`:

- Každý záznam změny katalogu obsahuje `catalogId`, tedy identifikátor instance katalogu, ve které změna vznikla.
- Uložte si ho spolu s hodnotami `version` a `index` posledního zpracovaného záznamu.
- Při opětovném přihlášení k odběru pošlete všechny tři hodnoty v požadavku jako `catalogId`, `sinceVersion` a `sinceIndex`.

Pokud katalog nemůže poskytnout změny od požadované pozice, odběr skončí výjimkou <SourceClass>evita_api/src/main/java/io/evitadb/api/exception/ChangeCaptureResumePositionInvalidException.java</SourceClass>. Výjimka uvádí důvod:

<dl>
  <dt>`DIFFERENT_INCARNATION`</dt>
  <dd>
    Hodnota `catalogId` v požadavku se liší od identifikátoru katalogu s daným názvem. Od uložení pozice někdo katalog nahradil, obnovil ze zálohy nebo pod jeho název dosadil kopii. Rozhoduje pouze identita katalogu. Odběr selže bez ohledu na to, jestli má nová instance verze nižší, nebo vyšší než požadovaná verze.
  </dd>
  <dt>`AHEAD_OF_CATALOG`</dt>
  <dd>
    Hodnota `sinceVersion` je vyšší než číslo příští verze katalogu. Pozice uložená v této instanci může ukazovat nejvýš na příští verzi, kterou dostane následující změna a od které začíná i odběr bez `sinceVersion`. Požadovaná pozice tedy pochází odjinud. Kontrola probíhá bez ohledu na to, zda požadavek obsahuje `catalogId`. U požadavku bez `catalogId` jde o jedinou kontrolu a ta zachytí jen zastaralou pozici, která leží příliš daleko v budoucnu. Pokud zastaralá pozice leží před aktuální verzí nové instance, odběr začne v nesouvisející řadě verzí. Proto vždy posílejte `catalogId`.
  </dd>
  <dt>`OUTSIDE_RETENTION`</dt>
  <dd>
    WAL už neobsahuje změny, na které pozice ukazuje. Pozice patří k této instanci, ale odběratel se dostal příliš daleko pozadu a zmeškané změny už nelze přehrát. Kontrola probíhá při dohánění změn z WAL, takže výjimka může ukončit i probíhající odběr.
  </dd>
</dl>

Výjimka dědí z <SourceClass>evita_api/src/main/java/io/evitadb/api/exception/TemporalDataNotAvailableException.java</SourceClass>, takže obsluha výjimky pro už nedostupná data pokryje všechny tyto důvody. Obsahuje také `catalogId` a `currentCatalogVersion` katalogu, vůči kterému evitaDB pozici ověřila. Zděděné pole `catalogVersion` udává nejstarší dosud dostupnou verzi katalogu, pokud ji evitaDB zná.

<LS to="j">

Ve vestavěném databázovém enginu vyvolá `registerChangeCatalogCapture` výjimku, pokud pozice patří k jiné instanci nebo ukazuje dál než na příští verzi katalogu. Pokud požadované změny už v logu nejsou, dostane odběratel výjimku přes `onError`. Java klient kontaktuje server až při volání `subscribe()` na publisheru. V takovém případě výjimku vyvolá `subscribe()` a odběratel ji dostane také přes `onError`. Typ výjimky i její pole jsou ve všech případech stejné.

</LS>
<LS to="g,r">

Odběr skončí chybou. Chybová zpráva uvádí důvod, požadovanou pozici a aktuální identifikátor a verzi katalogu.

</LS>

Ať už odběr skončil z kteréhokoli z těchto důvodů, odběratel nemůže pokračovat od poslední uložené pozice. Změny od té doby buď už nejsou dostupné, nebo patří k jiné sadě dat, která má shodou okolností stejný název. Neposouvejte pozici potichu zpět. Pokud si odběratel ze streamu odvozuje vlastní stav (třeba cache nebo projekci), vznikla v něm mezera a je potřeba ho sestavit znovu:

1. Zahoďte odvozený stav spolu s uloženou pozicí pro obnovení odběru.
2. Sestavte stav znovu z jediného konzistentního snapshotu katalogu. Data načtěte v jedné relaci, která po celou dobu čte tutéž verzi katalogu.
3. Navažte hned za snapshotem. Použijte jeho `catalogId`, do `sinceVersion` zadejte číslo verze, která následuje po verzi snapshotu a `sinceIndex` na `0`.
4. Pokud katalog odmítne i tuto pozici, sestavení trvalo déle, než WAL uchovává změny. Sestavte stav znovu.

<LS to="j">

V Javě získáte identifikátor a verzi snapshotu metodami `getCatalogId()` a `getCatalogVersion()` na relaci, ze které při sestavování stavu čtete data.

</LS>

Když po dokončení sestavení zahájíte odběr od aktuálního konce streamu (bez `sinceVersion`), přijdete o změny. Konec streamu se mezitím posunul a změny potvrzené během sestavování se do odvozeného stavu nepromítnou. Můžete také nejprve založit odběr, během sestavování ukládat příchozí záznamy do bufferu a po dokončení je použít. Tento postup funguje, pokud nevadí použít i změny, které už sestavený stav obsahuje.

## Hierarchie mutací

Mutace probíhají na různých úrovních a některé obsahují další mutace. Například operace upsert nad entitou může zahrnovat několik operací s atributy, asociovanými daty nebo cenami. Hierarchie mutací vypadá takto:

- <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/mutation/EngineMutation.java</SourceClass> ([úplný výpis](control-engine.md), dostupné v [engine change capture](#zachytávání-změn-na-úrovni-engine))
    - <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/mutation/CatalogBoundMutation.java</SourceClass> ([úplný výpis](../schema.md), dostupné v [catalog schema change capture](#zachytávání-změn-katalogu))
        - <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/LocalCatalogSchemaMutation.java</SourceClass>
            - <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/LocalEntitySchemaMutation.java</SourceClass>
                - <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/reference/ModifyReferenceAttributeSchemaMutation.java</SourceClass> 
    - <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/mutation/EntityMutation.java</SourceClass> ([úplný výpis](../data-model.md), dostupné v [catalog data change capture](#zachytávání-změn-katalogu))
        - <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/mutation/LocalMutation.java</SourceClass>
- <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/transaction/TransactionMutation.java</SourceClass> (dostupné ve všech streamech zachytávání změn)

Bez filtračních kritérií dostanete mutace ze všech úrovní hierarchie v jediném plochém streamu. Například upsert atributu dostanete jednou jako součást upsertu entity a podruhé jako samostatnou mutaci atributu. V praxi klient většinou potřebuje buď přehled změn na úrovni entit, nebo úzce vymezené změny na nižší úrovni, třeba jen změny atributů s určitým názvem. Plochý stream filtrovaný jedinou podmínkou pokrývá obě situace a dá se snadno použít.

<LS to="g">

## Nastavení GraphQL klienta

Pokud chcete odebírat změny, nastavte klienta GraphQL tak, aby požadavky na odběr posílal
serveru přes WebSocket pomocí protokolu
[GraphQL over WebSocket](https://github.com/enisdenjo/graphql-ws/blob/master/PROTOCOL.md).
WebSocket používá stejné adresy URL jako dotazy a mutace.
Dotazy a mutace GraphQL posílejte přes HTTP. Endpoint WebSocket přijímá pouze odběry.
Při navazování spojení WebSocket pošlete hlavičku `Origin` s původem odpovídajícím HTTP(S) adrese serveru.

Každá [instance API](/documentation/user/en/use/connectors/graphql.md#graphql-api-instances) nabízí vlastní odběry
podle svého zaměření (viz níže). Některé odběry CDC jsou dostupné ve všech instancích.

Každý odběr v naší implementaci GraphQL má dvě verze:

- typovaný
- netypovaný

Specifikace GraphQL vyžaduje, aby klient u každého odběru vyjmenoval všechna výstupní pole, která potřebuje. U CDC to může
být pracné, protože server umí poslat desítky typů mutací a v běžném GraphQL API by klient musel vyjmenovat pole všech
typů. Když filtrujete jen několik typů, může se to hodit. Jindy ale klient musí umět zpracovat širokou škálu mutací nebo i všechny.
Proto nabízíme obě verze.

Typovaná verze odpovídá specifikaci GraphQL. U každého typu mutace vyjmenujte výstupní pole, která potřebujete, v mezích daných některými typy union.
Netypovaná verze nabízí `body` jako obecný `Object`.
Klient tak dostane všechny typy mutací i jejich úplná data v jediném výstupním poli. Musí si ale sám namapovat objekt JSON a vybrat z něj potřebné údaje.
Tuto možnost používejte pouze v případě, že klient skutečně potřebuje všechna data.

---

## Nastavení REST klienta

Pokud chcete odebírat změny, nastavte klienta WebSocket tak, aby požadavky na odběr posílal
serveru pomocí našeho
[vlastního WebSocket protokolu](/documentation/user/en/use/connectors/rest-over-websocket-protocol.md) založeného na
protokolu [GraphQL over WebSocket](https://github.com/enisdenjo/graphql-ws/blob/master/PROTOCOL.md).
WebSocket používá stejné adresy URL jako dotazy a mutace.
Při navazování spojení WebSocket pošlete hlavičku `Origin` s původem odpovídajícím HTTP(S) adrese serveru.

<Note type="info">

<NoteTitle toggles="true">

##### REST over WebSocket protokol

</NoteTitle>

Specifikace OpenAPI neurčuje standard pro API s aktualizacemi v reálném čase a takové API v ní ani nelze popsat. Proto jsme vytvořili
[vlastní WebSocket protokol](/documentation/user/en/use/connectors/rest-over-websocket-protocol.md) založený na
protokolu [GraphQL over WebSocket](https://github.com/enisdenjo/graphql-ws/blob/master/PROTOCOL.md).
Vlastní protokol v základní specifikaci OpenAPI přímo popsat nemůžeme. Zahrnuli jsme do ní aspoň typy CDC,
například objekty mutací a událostí, aby se o ně mohli opřít vývojáři klientů.

</Note>

</LS>

<LS to="j,g,r">

## Zachytávání změn na úrovni engine

<LS to="j,r">

<LS to="j">

Stream zachytávání na úrovni engine přijímá <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeSystemCaptureRequest.java</SourceClass> 
pro vytvoření [Java Flow Publisher](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/concurrent/Flow.Publisher.html). Jeden nebo více klientů se pak může přihlásit k tomuto publisheru a přijímat 
instance <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeSystemCapture.java</SourceClass> reprezentující změny provedené v engine.

</LS>
<LS to="r">

Stream zachytávání na úrovni engine přijímá <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeSystemCaptureRequest.java</SourceClass>
pro vytvoření CDC streamu. Klienti pak přijímají instance <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeSystemCapture.java</SourceClass>
reprezentující změny provedené v engine.

</LS>

Požadavek umožňuje zadat následující parametry:

<dl>
  <dt>long `sinceVersion` (volitelné)</dt>
  <dd>
    Verze enginu, od které chcete přijímat změny, včetně této verze. Když ji nezadáte, dostanete změny od příští verze enginu. Tuto verzi udává čítač příslušné instance evitaDB, který se s každou mutací enginu zvýší. Jednotlivé katalogy mají vlastní verze, které dostáváte v katalogovém streamu.
  </dd>
  <dt>int `sinceIndex` (volitelné)</dt>
  <dd>
    Index první mutace, kterou chcete v rámci transakce dostat. Pokud ho nezadáte, stream začne první mutací zadané verze. Index se hodí, pokud jste už některé mutace této verze zpracovali.
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeSystemCaptureCriteria.java</SourceClass>[] `criteria` (volitelné)</dt>
  <dd>
    Pole kritérií, která určují, o které oblasti systémového streamu máte zájem. Pokud je zadáno více kritérií, stačí splnění kteréhokoli z nich (logika OR). Každé kritérium aktuálně vybírá jednu <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/SystemCaptureArea.java</SourceClass>:
    <ul>
        <li>`ENGINE` — trvalé, mutace enginu replikované prostřednictvím WAL (obsahuje těla <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/mutation/EngineMutation.java</SourceClass>).</li>
        <li>`HOST` — nereplikované události o aktuálním stavu katalogů na daném hostiteli (obsahuje těla <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/HostSystemEvent.java</SourceClass>). Viz [Události systémového hostitele](#události-hostitelského-systému) níže.</li>
    </ul>
    **Odlišnost výchozích kritérií oproti streamu katalogu.** Pokud není tato vlastnost zadána (nebo je `null`), odběr zahrnuje jen oblast `ENGINE`. Události `HOST` dostanete **jen** tehdy, když je výslovně povolíte kritériem. Katalogový stream ve výchozím nastavení zahrnuje všechny oblasti. Systémový stream se omezuje na mutace enginu, protože starší klienti si odběr oblasti `HOST` výslovně nevyžádali. Jde o místní události hostitele, které přicházejí jen živě a nelze je zpětně přehrát.
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCaptureContent.java</SourceClass> `content`</dt>
  <dd>
    Výčtový typ určující, zda klient požaduje detailní informace o každé mutaci, nebo pouze základní informaci, že došlo k určitému typu mutace. Výčtový typ má následující hodnoty:
    <ul>
        <li>`HEADER` - odesílá se pouze hlavička události</li>
        <li>`BODY` - odesílá se celý obsah mutace, která událost vyvolala</li>
    </ul>
  </dd>
</dl>

Záznam změny enginu <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeSystemCapture.java</SourceClass> obsahuje následující údaje:

<LS to="j">

<dl>
  <dt>long `version`</dt>
  <dd>
    Verze databázového enginu, při které k mutaci došlo.
  </dd>
  <dt>int `index`</dt>
  <dd>
    Index mutace v rámci transakce. Index `0` vždy patří infrastrukturní mutaci typu <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/transaction/TransactionMutation.java</SourceClass>.
  </dd>
  <dt>`operation`</dt>
  <dd>
    Typ operace podle výčtu:
    <ul>
        <li>`UPSERT` - Vytvoří data, případně aktualizuje existující data se stejnou identitou.</li>
        <li>`REMOVE` - Odstraní existující data s danou identitou.</li>
        <li>`TRANSACTION` - Operace označující začátek transakce.</li>
    </ul>
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/SystemCaptureBody.java</SourceClass> `body` (volitelné)</dt>
  <dd>
    Volitelné tělo události, pokud je požadováno nastavením <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCaptureContent.java</SourceClass>. Tělo je polymorfní. Pro oblast `ENGINE` obsahuje <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/mutation/EngineMutation.java</SourceClass>, pro oblast `HOST` obsahuje <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/HostSystemEvent.java</SourceClass> (viz [Události systémového hostitele](#události-hostitelského-systému) níže).
  </dd>
</dl>

</LS>
<LS to="r">

<dl>
  <dt>long `version`</dt>
  <dd>
    Verze databázového enginu, při které k mutaci došlo.
  </dd>
  <dt>int `index`</dt>
  <dd>
    Index mutace v rámci transakce. Index `0` vždy patří infrastrukturní mutaci typu <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/transaction/TransactionMutation.java</SourceClass>.
  </dd>
  <dt>`operation`</dt>
  <dd>
    Typ operace podle výčtu:
    <ul>
        <li>`UPSERT` - Vytvoří data, případně aktualizuje existující data se stejnou identitou.</li>
        <li>`REMOVE` - Odstraní existující data s danou identitou.</li>
        <li>`TRANSACTION` - Operace označující začátek transakce.</li>
    </ul>
  </dd>
  <dt>`SystemCaptureBodyUnion` `body` (volitelné)</dt>
  <dd>
    Volitelné tělo události, pokud je požadováno nastavením <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCaptureContent.java</SourceClass>. Tělo má typ union. Pro oblast `ENGINE` obsahuje hodnotu `EngineMutationUnion`, pro oblast `HOST` hodnotu `HostSystemEventUnion` (viz [Události systémového hostitele](#události-hostitelského-systému) níže).
  </dd>
</dl>

</LS>

### Jak nastavit nové zachytávání změn na úrovni engine

<LS to="j">

Nastavení je velmi jednoduché a skládá se ze tří kroků:

1. vytvořte [Java Flow Publisher](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/concurrent/Flow.Publisher.html) pomocí <SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaContract.java</SourceClass>
2. vytvořte odběratele, který implementuje [Java Flow Subscriber](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/concurrent/Flow.Subscriber.html)
3. přihlaste odběratele k publisheru

Příklad nastavení zachytávání změn na úrovni engine v Javě:

<SourceCodeTabs setup="/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java,/documentation/user/en/use/api/example/finalization-of-warmup-mode.java" langSpecificTabOnly local>

[Nastavení minimálního zachytávání změn na úrovni engine](/documentation/user/en/use/api/example/engine-change-capture.java)

</SourceCodeTabs>

Odběratel dostává události, jakmile k příslušným změnám v enginu dojde. Stream je nekonečný, takže se metoda `onComplete` odběratele nikdy nevolá.

</LS>
<LS to="r">

Stream zachytávání na úrovni engine je dostupný v system API prostřednictvím endpointu `/rest/system/change-captures`.

Nastavení je velmi jednoduché:
1. otevřete spojení WebSocket požadavkem `GET` s přechodem na protokol WebSocket,
2. v rámci WebSocket spojení odešlete zprávu `connection_init`
3. v rámci WebSocket spojení odešlete zprávu `subscribe` s objektem `ChangeSystemCaptureRequest` definujícím
   strategii filtrování (dle [specifikace WebSocket](/documentation/user/en/use/connectors/rest-over-websocket-protocol.md)).

CDC stream nyní bude klientovi zasílat objekty `ChangeSystemCapture` zabalené do zpráv `next`.

Příklad nastavení zachytávání změn na úrovni engine v REST přes WebSocket API:

<SourceAlternativeTabs variants="rest">

[Nastavení minimálního zachytávání změn na úrovni engine](/documentation/user/en/use/api/example/engine-change-capture-rest.json)

</SourceAlternativeTabs>

Odběratel dostává události, jakmile k příslušným změnám v enginu dojde. Stream je nekonečný, takže se metoda `Complete` odběratele nikdy nevolá.

</LS>
</LS>
<LS to="g">

Stream zachytávání na úrovni engine umožňuje klientům přihlásit se k odběru instancí `ChangeSystemCapture` (nebo `GenericChangeSystemCapture`,
v závislosti na zvoleném typu odběru), které reprezentují změny provedené v engine.

Požadavek umožňuje zadat následující parametry:

<dl>
  <dt>long `sinceVersion` (volitelné)</dt>
  <dd>
    Verze enginu, od které chcete přijímat změny, včetně této verze. Když ji nezadáte, dostanete změny od příští verze enginu. Tuto verzi udává čítač příslušné instance evitaDB, který se s každou mutací enginu zvýší. Jednotlivé katalogy mají vlastní verze, které dostáváte v katalogovém streamu.
  </dd>
  <dt>int `sinceIndex` (volitelné)</dt>
  <dd>
    Index první mutace, kterou chcete v rámci transakce dostat. Pokud ho nezadáte, stream začne první mutací zadané verze. Index se hodí, pokud jste už některé mutace této verze zpracovali.
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeSystemCaptureCriteria.java</SourceClass>[] `criteria` (volitelné)</dt>
  <dd>
    Pole kritérií, která určují, o které oblasti systémového streamu máte zájem. Pokud je zadáno více kritérií, stačí splnění kteréhokoli z nich (logika OR). Každé kritérium aktuálně vybírá jednu <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/SystemCaptureArea.java</SourceClass>:
    <ul>
        <li>`ENGINE` — trvalé, mutace enginu replikované prostřednictvím WAL.</li>
        <li>`HOST` — nereplikované události o aktuálním stavu katalogů na daném hostiteli (viz [Události systémového hostitele](#události-hostitelského-systému) níže).</li>
    </ul>
    **Odlišnost výchozích kritérií oproti streamu katalogu.** Pokud není tato vlastnost zadána, odběr zahrnuje jen oblast `ENGINE`. Události `HOST` dostanete **jen** tehdy, když je výslovně povolíte kritériem. Katalogový stream ve výchozím nastavení zahrnuje všechny oblasti. Systémový stream se omezuje na mutace enginu, protože starší klienti si odběr oblasti `HOST` výslovně nevyžádali. Jde o místní události hostitele, které přicházejí jen živě a nelze je zpětně přehrát.
  </dd>
</dl>

Záznam změny enginu má podle typu odběru podobu objektu `ChangeSystemCapture` nebo `GenericChangeSystemCapture` a obsahuje následující údaje:

<dl>
  <dt>long `version`</dt>
  <dd>
    Verze databázového enginu, při které k mutaci došlo.
  </dd>
  <dt>int `index`</dt>
  <dd>
    Index mutace v rámci transakce. Index `0` vždy patří infrastrukturní mutaci typu <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/transaction/TransactionMutation.java</SourceClass>.
  </dd>
  <dt>`operation`</dt>
  <dd>
    Typ operace podle výčtu:
    <ul>
        <li>`UPSERT` - Vytvoří data, případně aktualizuje existující data se stejnou identitou.</li>
        <li>`REMOVE` - Odstraní existující data s danou identitou.</li>
        <li>`TRANSACTION` - Operace označující začátek transakce.</li>
    </ul>
  </dd>
  <dt>`SystemCaptureBodyUnion` `body`</dt>
  <dd>
    Tělo události. Tělo má typ union. Pro oblast `ENGINE` obsahuje hodnotu `EngineMutationUnion`, pro oblast `HOST` hodnotu `HostSystemEventUnion` (viz [Události systémového hostitele](#události-hostitelského-systému) níže).
  </dd>
</dl>

### Jak nastavit nové zachytávání změn na úrovni engine

Stream zachytávání na úrovni engine je dostupný v system API prostřednictvím následujících typů odběrů:

- `onSystemChange`
- `onSystemChangeUntyped`

Zadejte požadované parametry odběru a přihlaste se ke streamu přes WebSocket. Klient pak dostává události
s výstupními poli uvedenými v odběru.

<SourceCodeTabs langSpecificTabOnly ignoreTest>

[Nastavení minimálního zachytávání změn na úrovni engine](/documentation/user/en/use/api/example/engine-change-capture-graphql.graphql)

</SourceCodeTabs>

Odběratel dostává události, jakmile k příslušným změnám v enginu dojde. Stream je nekonečný, takže se metoda `Complete` odběratele nikdy nevolá.

</LS>

<Note type="info">

Do jedné transakce zatím nelze zahrnout více mutací enginu. Každá operace enginu má vlastní transakční mutaci. Ve streamu proto po transakční mutaci vždy následuje právě jedna mutace enginu nejvyšší úrovně.

</Note>

### Události hostitelského systému

Systémový stream CDC může vedle trvalých mutací enginu doručovat také **události hostitelského systému**. Jde o místní oznámení o aktuálním stavu katalogů na hostiteli, které se nereplikují. Oznamují změny stavu, které samotná mutace enginu nevystihuje. Patří sem hlavně okamžik, kdy lze na daném hostiteli skutečně používat katalog po automatickém upgradu při startu. Mezi zápisem trvalé mutace upgradu do WAL a zařazením reference na katalog do aktuálního přehledu katalogů v paměti totiž může uplynout určitá doba.

Události hostitelského systému typu <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/HostSystemEvent.java</SourceClass> mají dvě varianty:

<dl>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/HostSystemEvent.java</SourceClass>`.CatalogInstalledIntoLiveView`</dt>
  <dd>
    Hostitel ji vyšle pokaždé, když katalog přidá nebo znovu zařadí do aktuálního přehledu katalogů. Událost obsahuje název katalogu a výsledný stav <SourceClass>evita_api/src/main/java/io/evitadb/api/CatalogState.java</SourceClass>. V aktivních stavech (`ALIVE`, `WARMING_UP`) můžete katalog dotazovat. V ustálených neaktivních stavech (`INACTIVE`, `OUT_OF_DATE`, `CORRUPTED`, `MISSING`) ho externí API nezpřístupňují.
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/HostSystemEvent.java</SourceClass>`.CatalogRemovedFromLiveView`</dt>
  <dd>
    Hostitel ji vyšle, když katalog vyřadí z aktuálního přehledu, například po smazání nebo označení za chybějící. Událost obsahuje název katalogu. Odběratel by měl pro tento katalog zahodit endpointy i schéma uložené v cache.
  </dd>
</dl>

#### Sémantika doručování

Pro události hostitelského systému záměrně platí slabší záruky doručení než pro mutace enginu:

- **Pouze živé události.** Události hostitele se neukládají a při pozdějším odběru přes `sinceVersion` se **nepřehrávají**. Pokud zadáte starší `sinceVersion`, dostanete mutace enginu od této verze dál, ale události hostitele až od okamžiku připojení k odběru.
- **Pomalí odběratelé.** Odběr přes WebSocket může v bufferu držet až 256 událostí, které čekají na odeslání. Pokud odběratel nestíhá a vyčerpá počet událostí, které si vyžádal, události hostitele vzniklé v té době zmešká. Mutace enginu si může načíst dodatečně.
- **Pouze na daném hostiteli, bez replikace.** Každý hostitel vytváří vlastní události, které odrážejí jeho aktuální přehled katalogů. Události se nezapisují do WAL a nešíří se mezi replikami.
- **Výslovné přihlášení.** Události hostitele dostanete jen tehdy, když v parametru `criteria` výslovně zahrnete oblast `HOST`. Bez kritérií dostanete pouze události z oblasti `ENGINE`.
- **Verze slouží jen k přiřazení k mutacím.** Záznam události hostitele obsahuje verzi enginu platnou při vyslání. Podle ní můžete událost spojit s okolními mutacemi. Samotné vyslání události čítač verzí enginu nezvyšuje a tato verze neslouží jako pozice pro obnovení odběru.
- **Pořadí doručení se může lišit od pořadí vzniku.** Události hostitele a mutace enginu doručují samostatné úlohy. Událost hostitele tak může dorazit až po mutacích, které proběhly později, a dvě události hostitele mohou dorazit v libovolném pořadí. Pokud chcete po hlášení o neaktivním nebo odstraněném katalogu zahodit jeho endpointy, nejdřív ověřte aktuální stav katalogu (`getCatalogState`). Pod stejným názvem už může být novější, aktivní katalog.

## Zachytávání změn katalogu

<LS to="j,r">

<LS to="j">

Stream pro zachytávání na úrovni katalogu přijímá <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCatalogCaptureRequest.java</SourceClass>
pro vytvoření [Java Flow Publisher](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/concurrent/Flow.Publisher.html). Jeden nebo více klientů se pak může přihlásit k tomuto publisheru, aby přijímali 
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCatalogCapture.java</SourceClass> 
instance reprezentující změny provedené v katalogu.

</LS>
<LS to="r">

Stream pro zachytávání na úrovni katalogu přijímá <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCatalogCaptureRequest.java</SourceClass>
pro vytvoření CDC streamu. Klienti pak obdrží
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCatalogCapture.java</SourceClass>
instance reprezentující změny provedené v katalogu.

</LS>

V požadavku můžete zadat následující parametry:

<dl>
  <dt>UUID `catalogId` (volitelné)</dt>
  <dd>
    Identifikátor instance katalogu, ve které jste výchozí pozici zaznamenali. Použijte `catalogId` posledního zpracovaného záznamu. Pokud se liší od identifikátoru katalogu, k jehož změnám se hlásíte, evitaDB odběr odmítne. Tím zabrání tomu, aby odběr pokračoval v nesouvisející řadě verzí. Viz [obnovení odběru změn katalogu](#obnovení-odběru-změn-katalogu).
  </dd>
  <dt>long `sinceVersion` (volitelné)</dt>
  <dd>
    Verze katalogu, od které chcete přijímat změny, včetně této verze. Když ji nezadáte, dostanete až změny od příští verze katalogu. Nejzazší přípustná hodnota je číslo příští verze katalogu.
  </dd>
  <dt>int `sinceIndex` (volitelné)</dt>
  <dd>
    Index první mutace, kterou chcete v rámci transakce dostat. Pokud ho nezadáte, stream začne první mutací zadané verze. Index se hodí, pokud jste už některé mutace této verze zpracovali.
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCatalogCaptureCriteria.java</SourceClass>[] `criteria` (volitelné)</dt>
  <dd>
    Pole kritérií, která určují, o jaké změny máte zájem. Pokud není specifikováno, jsou zachyceny všechny změny. Pokud je zadáno více kritérií, stačí splnění kteréhokoliv z nich (logika OR). Každé kritérium se skládá z:
    <ul>
        <li>`area` - oblast zachytávání (<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/CaptureArea.java</SourceClass>)</li>
        <li>`site` - místo zachytávání (<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/CaptureSite.java</SourceClass>) umožňující detailnější filtrování</li>
    </ul>
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCaptureContent.java</SourceClass> `content`</dt>
  <dd>
    Výčtový typ, který určuje, zda klient chce detailní informace o každé mutaci, nebo pouze základní informaci o tom, že došlo k určitému typu mutace. Výčet má následující hodnoty:
    <ul>
        <li>`HEADER` - je zaslána pouze hlavička události</li>
        <li>`BODY` - je zasláno celé tělo mutace, která událost vyvolala</li>
    </ul>
  </dd>
</dl>

Záznam změny katalogu <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCatalogCapture.java</SourceClass> obsahuje následující údaje:

<LS to="j">

<dl>
  <dt>UUID `catalogId`</dt>
  <dd>
    Identifikátor instance katalogu, ve které změna vznikla. Uložte ho spolu s hodnotami `version` a `index` jako pozici pro obnovení odběru. Viz [obnovení odběru změn katalogu](#obnovení-odběru-změn-katalogu).
  </dd>
  <dt>long `version`</dt>
  <dd>
    Verze katalogu, ve které k mutaci došlo.
  </dd>
  <dt>int `index`</dt>
  <dd>
    Index mutace v rámci transakce. Index `0` vždy patří infrastrukturní mutaci typu <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/transaction/TransactionMutation.java</SourceClass>.
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/CaptureArea.java</SourceClass> `area`</dt>
  <dd>
    Oblast, do které operace patří:
    <ul>
        <li>`SCHEMA` - jsou zachyceny změny ve schématu</li>
        <li>`DATA` - jsou zachyceny změny v datech</li>
        <li>`INFRASTRUCTURE` - infrastrukturní mutace mimo oblast schématu a dat</li>
    </ul>
  </dd>
  <dt>String `entityType` (volitelné)</dt>
  <dd>
    Název typu entity, kterého se operace týká. Pokud operace mění přímo schéma katalogu, má pole hodnotu null.
  </dd>
  <dt>Integer `entityPrimaryKey` (volitelné)</dt>
  <dd>
    Primární klíč entity, které se operace týká. Pole se vyplňuje jen u operací v oblasti dat.
  </dd>
  <dt>`operation`</dt>
  <dd>
    Typ operace podle výčtu:
    <ul>
        <li>`UPSERT` - Vytvoří data, případně aktualizuje existující data se stejnou identitou.</li>
        <li>`REMOVE` - Odstraní existující data s danou identitou.</li>
        <li>`TRANSACTION` - Operace označující začátek transakce.</li>
    </ul>
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/mutation/CatalogBoundMutation.java</SourceClass> `body` (volitelné)</dt>
  <dd>
    Volitelné tělo operace, pokud si ho vyžádáte prostřednictvím <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCaptureContent.java</SourceClass>.
  </dd>
</dl>

</LS>
<LS to="r">

<dl>
  <dt>UUID `catalogId`</dt>
  <dd>
    Identifikátor instance katalogu, ve které změna vznikla. Uložte ho spolu s hodnotami `version` a `index` jako pozici pro obnovení odběru. Viz [obnovení odběru změn katalogu](#obnovení-odběru-změn-katalogu).
  </dd>
  <dt>long `version`</dt>
  <dd>
    Verze katalogu, ve které k mutaci došlo.
  </dd>
  <dt>int `index`</dt>
  <dd>
    Index mutace v rámci transakce. Index `0` vždy patří infrastrukturní mutaci typu <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/transaction/TransactionMutation.java</SourceClass>.
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/CaptureArea.java</SourceClass> `area`</dt>
  <dd>
    Oblast, do které operace patří:
    <ul>
        <li>`SCHEMA` - jsou zachyceny změny ve schématu</li>
        <li>`DATA` - jsou zachyceny změny v datech</li>
        <li>`INFRASTRUCTURE` - infrastrukturní mutace mimo oblast schématu a dat</li>
    </ul>
  </dd>
  <dt>String `entityType` (volitelné)</dt>
  <dd>
    Název typu entity, kterého se operace týká. Pokud operace mění přímo schéma katalogu, má pole hodnotu null.
  </dd>
  <dt>Integer `entityPrimaryKey` (volitelné)</dt>
  <dd>
    Primární klíč entity, které se operace týká. Pole se vyplňuje jen u operací v oblasti dat.
  </dd>
  <dt>`operation`</dt>
  <dd>
    Typ operace podle výčtu:
    <ul>
        <li>`UPSERT` - Vytvoří data, případně aktualizuje existující data se stejnou identitou.</li>
        <li>`REMOVE` - Odstraní existující data s danou identitou.</li>
        <li>`TRANSACTION` - Operace označující začátek transakce.</li>
    </ul>
  </dd>
  <dt>`CatalogBoundMutationUnion` `body` (volitelné)</dt>
  <dd>
    Volitelné tělo operace, pokud si ho vyžádáte prostřednictvím <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCaptureContent.java</SourceClass>.
  </dd>
</dl>

</LS>

### Záruky pořadí

Stream doručuje změny podle vzestupných verzí katalogu, bez přeskakování a ve stejném pořadí, v jakém proběhly commity transakcí.

V rámci jedné transakce (jedna verze katalogu):

- Jako první dorazí mutace, která označuje začátek transakce. Má `operation = TRANSACTION` a vždy `index = 0`.
- `index` označuje jeden fyzický záznam mutace v transakci. Z jedné mutace entity nebo schématu může vzniknout několik událostí. Například při upsertu entity dostanete událost za celou entitu a další události za jednotlivé změny atributů, cen nebo referencí. Všechny mají stejnou dvojici `(version, index)`. Dvojice `(version, index)` tedy označuje změnu na úrovni entity nebo schématu včetně všech událostí, které z ní vznikly.
- evitaDB přiřazuje `index` ještě před filtrováním, takže ho kritéria neovlivní. Obnovení od dané dvojice `(version, index)` funguje stejně, ať odebíráte všechny změny, nebo změny jediného atributu.

### Kontrola úplnosti

Jedné dvojici `(version, index)` může odpovídat více událostí. Ze samotného počtu doručených událostí tedy nepoznáte, jestli jste dostali všechny záznamy z transakce nebo mutace. Úplnost můžete ověřit dvěma údaji:

- Hodnota `TransactionMutation.mutationCount` v těle záznamu s `operation = TRANSACTION` udává počet záznamů mutací nejvyšší úrovně v transakci.
- Počet položek v seznamu lokálních mutací v těle záznamu na úrovni entity udává, kolik událostí sdílí dvojici `(version, index)` této entity.

Oba údaje jsou k dispozici při nastavení `content = BODY`. Režim `HEADER` je neposkytuje.

Oba údaje popisují *nefiltrovanou* transakci. Hodnotu `mutationCount` evitaDB zapíše jednou při commitu transakce, ještě před přihlášením odběratelů. Každý odběratel dostane stejné číslo bez ohledu na svá kritéria, protože pokrývá všechny záznamy mutací nejvyšší úrovně v transakci. Totéž platí pro seznam lokálních mutací entity. Kontrola je proto spolehlivá jen bez filtrování. Musíte odebírat všechny tři oblasti a vynechat omezení na místě zachytávání, třeba `entityType`.

Pokud odebíráte jen oblast `SCHEMA` nebo `DATA`, filtr vyřadí i hlavičku transakce z oblasti `INFRASTRUCTURE` a hodnotu `mutationCount` nezjistíte. Když do kritérií výslovně přidáte `CaptureArea.INFRASTRUCTURE` bez místa zachytávání, hlavička zase dorazí. Filtr hlavičku záměrně nevyjímá automaticky. Tímto postupem lze čítač znovu *přečíst*, jeho hodnota se ale pořád vztahuje na celou transakci. Jestli stream dále filtrujete třeba na jeden typ entity nebo název atributu, nebude odpovídat počtu záznamů ve streamu.

### Oblasti a místa zachytávání

Katalogové CDC rozlišuje tři různé **oblasti zachytávání**, které odpovídají různým typům operací:

#### Oblast zachytávání schématu

Oblast zachytávání schématu sleduje změny ve schématu katalogu a schématech entit. To zahrnuje operace jako:

- Vytváření, aktualizace nebo odstraňování schémat entit
- Úpravy atributů entit, referencí a definic asociovaných dat
- Změny nastavení schématu na úrovni katalogu

Pro filtrování v oblasti schématu slouží <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/SchemaSite.java</SourceClass>. K dispozici máte následující parametry:

<dl>
  <dt>String `entityType` (volitelné)</dt>
  <dd>
    Zadejte název typu entity, jehož změny chcete odebírat. Bez tohoto filtru dostanete změny všech typů entit.
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/Operation.java</SourceClass>[] `operation` (volitelné)</dt>
  <dd>
    Filtrování podle typu operace. Pokud není zadáno, jsou zachyceny všechny operace. Možné hodnoty:
    <ul>
      <li>`UPSERT` - Vytvoření nebo aktualizace</li>
      <li>`REMOVE` - Odstranění</li>
    </ul>
  </dd>
  <dt><SourceClass>evita_common/src/main/java/io/evitadb/dataType/ContainerType.java</SourceClass>[] `containerType` (volitelné)</dt>
  <dd>
    Filtrování podle typu kontejneru. Pokud není zadáno, jsou zachyceny změny všech typů kontejnerů. Možné hodnoty:
    <ul>
      <li>`CATALOG` - Změny schématu na úrovni katalogu</li>
      <li>`ENTITY` - Změny schématu entity</li>
      <li>`ATTRIBUTE` - Změny schématu atributu</li>
      <li>`ASSOCIATED_DATA` - Změny schématu asociovaných dat</li>
      <li>`PRICE` - Změny schématu ceny</li>
      <li>`REFERENCE` - Změny schématu reference</li>
    </ul>
  </dd>
</dl>

#### Oblast zachytávání dat

Oblast zachytávání dat sleduje změny dat entit v rámci katalogu. To zahrnuje operace jako:

- Vytváření, aktualizace nebo odstraňování entit
- Úpravy atributů entit, referencí a hodnot asociovaných dat
- Aktualizace cen a hierarchického zařazení

Pro filtrování v oblasti dat slouží <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/DataSite.java</SourceClass>. K dispozici máte následující parametry:

<dl>
  <dt>String `entityType` (volitelné)</dt>
  <dd>
    Zadejte název typu entity, jehož změny chcete odebírat. Bez tohoto filtru dostanete změny všech typů entit.
  </dd>
  <dt>Integer `entityPrimaryKey` (volitelné)</dt>
  <dd>
    Zadejte primární klíč entity, jejíž změny chcete odebírat. Bez tohoto filtru dostanete změny všech entit.
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/Operation.java</SourceClass>[] `operation` (volitelné)</dt>
  <dd>
    Filtrování podle typu operace. Pokud není zadáno, jsou zachyceny všechny operace. Možné hodnoty:
    <ul>
      <li>`UPSERT` - Vytvoření nebo aktualizace</li>
      <li>`REMOVE` - Odstranění</li>
    </ul>
  </dd>
  <dt><SourceClass>evita_common/src/main/java/io/evitadb/dataType/ContainerType.java</SourceClass>[] `containerType` (volitelné)</dt>
  <dd>
    Filtrování podle typu kontejneru. Pokud není zadáno, jsou zachyceny změny všech typů kontejnerů. Možné hodnoty:
    <ul>
      <li>`ENTITY` - Změny na úrovni entity</li>
      <li>`ATTRIBUTE` - Změny hodnot atributů</li>
      <li>`ASSOCIATED_DATA` - Změny hodnot asociovaných dat</li>
      <li>`PRICE` - Změny cen</li>
      <li>`REFERENCE` - Změny referencí</li>
    </ul>
  </dd>
  <dt>String[] `containerName` (volitelné)</dt>
  <dd>
    Zadejte název kontejneru, například název atributu `name` nebo `code`. Bez tohoto filtru dostanete změny všech kontejnerů.
  </dd>
</dl>

#### Oblast zachytávání infrastruktury

Oblast zachytávání infrastruktury sleduje transakční a další infrastrukturní mutace, které nespadají do kategorií schématu nebo dat. To zahrnuje:

- Operace ohraničující transakce
- Operace na úrovni systému

Oblast infrastruktury nepoužívá žádné místo zachytávání pro filtrování — aktuálně zachycuje všechny infrastrukturní mutace reprezentované <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/transaction/TransactionMutation.java</SourceClass>.

<dl>
  <dt>Žádné filtrační parametry</dt>
  <dd>
    Oblast infrastruktury zachycuje všechny transakční a systémové mutace bez jakýchkoli možností filtrování. Pro zachycení infrastrukturních mutací specifikujte `CaptureArea.INFRASTRUCTURE` ve vašich kritériích bez místa zachytávání.
  </dd>
</dl>

Hranice transakcí a systémové operace tvoří samostatnou oblast nezávislou na změnách schématu a dat. Klienti tak mohou sledovat hranice transakcí samostatně, aby správně seskupili události a zachovali konzistenci.

### Jak nastavit nové zachytávání změn katalogu

Odběr změn katalogu nastavujete pro konkrétní katalog. Odběr změn enginu se nastavuje pro celou instanci.

<LS to="j">

Nastavení se skládá z:

1. Otevřete relaci ke katalogu pro čtení nebo pro čtení i zápis.
2. Zavolejte `registerChangeCatalogCapture` s <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCatalogCaptureRequest.java</SourceClass>
3. Zpracujte vrácený stream událostí <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCatalogCapture.java</SourceClass>

Příklad získání historie změn katalogu v Javě:

<SourceCodeTabs setup="/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java,/documentation/user/en/use/api/example/finalization-of-warmup-mode.java" langSpecificTabOnly local>

[Nastavení minimálního zachytávání změn katalogu](/documentation/user/en/use/api/example/catalog-change-capture.java)

</SourceCodeTabs>

Níže najdete také další užitečné příklady:

<Note type="info">

<NoteTitle toggles="true">

##### Získání transakčních oddělovačů a změn pro všechny entity konkrétního typu

</NoteTitle>

Tento publisher doručí všechny transakční oddělovače a všechny změny provedené na entitách typu `Product` počínaje
následující verzí katalogu.

<SourceCodeTabs setup="/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java,/documentation/user/en/use/api/example/finalization-of-warmup-mode.java" langSpecificTabOnly local>

[Žádost o změny na úrovni entity v transakčních blocích](/documentation/user/en/use/api/example/capture-entity-mutations-with-transaction.java)

</SourceCodeTabs>

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Získání změn pro atribut s názvem `quantityOnStock` konkrétní entity typu `Product`

</NoteTitle>

Následující publisher doručí všechny změny provedené na atributu `quantityOnStock` entity typu `Product` s primárním
klíčem `745` počínaje následující verzí katalogu.

<SourceCodeTabs setup="/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java,/documentation/user/en/use/api/example/finalization-of-warmup-mode.java" langSpecificTabOnly local>

[Žádost o změny na úrovni entity](/documentation/user/en/use/api/example/capture-attribute-mutation.java)

</SourceCodeTabs>

</Note>

</LS>
<LS to="r">

Stream pro zachytávání na úrovni katalogu je dostupný v katalogovém API přes endpoint `/rest/{catalogName}/change-captures`.

Nastavení je velmi jednoduché:
1. otevřete spojení WebSocket požadavkem `GET` s přechodem na protokol WebSocket,
2. odešlete zprávu `connection_init` v rámci WebSocket připojení
3. odešlete zprávu `subscribe` v rámci WebSocket připojení s `ChangeCatalogCaptureRequest` definujícím
   strategii filtrování (jak je specifikováno ve
   [WebSocket specifikaci](/documentation/user/en/use/connectors/rest-over-websocket-protocol.md)).

Klient pak ze streamu dostává objekty `ChangeCatalogCapture` ve zprávách `next`.
Záznam obsahuje `entityType`, pokud se operace týká dat entity nebo jejího schématu. Pokud se operace týká konkrétní entity,
obsahuje i `entityPrimaryKey`. Transakční oddělovač neobsahuje ani jedno z těchto polí.

Příklad získání historie změn katalogu v protokolu WebSocket pro REST:

<SourceAlternativeTabs variants="rest">

[Nastavení minimálního zachytávání změn katalogu](/documentation/user/en/use/api/example/catalog-change-capture-rest.json)

</SourceAlternativeTabs>

Níže najdete také další užitečné příklady:

<Note type="info">

<NoteTitle toggles="true">

##### Získání transakčních oddělovačů a změn pro všechny entity konkrétního typu

</NoteTitle>

Tento odběr doručí všechny transakční oddělovače a všechny změny provedené na entitách typu `Product` počínaje
následující verzí katalogu.

<SourceAlternativeTabs variants="rest">

[Žádost o změny na úrovni entity v transakčních blocích](/documentation/user/en/use/api/example/capture-entity-mutations-with-transaction-rest.json)

</SourceAlternativeTabs>

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Získání změn pro atribut s názvem `quantityOnStock` konkrétní entity typu `Product`

</NoteTitle>

Následující odběr doručí všechny změny provedené na atributu `quantityOnStock` entity typu `Product` s primárním
klíčem `745` počínaje následující verzí katalogu.

<SourceAlternativeTabs variants="rest">

[Žádost o změny na úrovni entity](/documentation/user/en/use/api/example/capture-attribute-mutation-rest.json)

</SourceAlternativeTabs>

</Note>

</LS>

<LS to="j">

### Získání historie mutací

Vedle živého odběru budoucích změn můžete v relaci jednorázově načíst omezený úsek historie mutací
z WAL katalogu. Slouží k tomu metody rozhraní
<SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaSessionContract.java</SourceClass>:

<dl>
  <dt>`getMutationsHistoryForward`</dt>
  <dd>
    Vrací `Stream<ChangeCatalogCapture>` od starších mutací k novějším. Hodnota `sinceVersion` udává dolní
    hranici včetně. Když ji nezadáte, stream začne nejstarší verzí v historii mutací katalogu.
  </dd>
  <dt>`getMutationsHistoryReversed`</dt>
  <dd>
    Vrací stejný typ streamu v opačném chronologickém pořadí. Hodnota `sinceVersion` udává horní
    hranici včetně. Když ji nezadáte, stream začne naposledy potvrzenou verzí.
  </dd>
</dl>

Obě metody přijímají stejný <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCatalogCaptureRequest.java</SourceClass>
jako živý odběr a vracejí stream, který lze zavřít. Vždy ho zpracovávejte v bloku try-with-resources,
protože po celou dobu, kdy je otevřený, drží otevřený soubor WAL.

I při čtení historie se bere v úvahu `catalogId` z požadavku. Pokud označuje jinou instanci katalogu, než ke které je relace připojená, požadavek skončí výjimkou <SourceClass>evita_api/src/main/java/io/evitadb/api/exception/ChangeCaptureResumePositionInvalidException.java</SourceClass> s důvodem `DIFFERENT_INCARNATION`. Každý vrácený záznam obsahuje `catalogId` relace. Verze vyšší než aktuální je přípustná. Pokud při čtení vpřed nastavíte `sinceVersion` za nejnovější verzi, dostanete prázdný stream.

Tato možnost je dostupná pouze přes ovladač pro Javu. GraphQL ani REST ji nenabízejí.

Směr ovlivňuje víc než jen pořadí iterace:

- Hlavička transakce (`operation = TRANSACTION`, `index = 0`) dorazí jako první v obou směrech.
- Stejný fyzický záznam mutace má stejný `index` v obou směrech čtení. Při čtení pozpátku
  ale indexy v rámci transakce neklesají od začátku. Nejdřív dostanete `index = 0` a pak záznamy
  sestupně od `mutationCount` do `1`.
- Směr mění také pořadí mutace entity a jejích lokálních mutací se stejnou dvojicí `(version, index)`.
  Při čtení vpřed dostanete nejprve záznam na úrovni entity a potom její lokální mutace. Při čtení pozpátku dorazí nejprve lokální mutace a nakonec záznam na úrovni entity.

<Note type="warning">

Pokud čtení přerušíte uprostřed transakce, například po naplnění dávky, můžete dostat jen hlavičku bez obsahu nebo obsah bez hlavičky. [Kontrola úplnosti](#kontrola-úplnosti) výše dává výsledek až po přečtení hlavičky transakce.

</Note>

### Často kladené otázky ohledně mechanismu zachytávání změn

<Note type="question">

<NoteTitle toggles="true">

##### Musím si uchovávat instanci publisheru?

</NoteTitle>

Ne. Publisher slouží jen k vytváření odběratelů a garbage collector ho může uvolnit. Jakmile odběratele vytvoříte a přihlásíte, udržuje si vlastní stav a spojení s enginem. Instanci odběratele drží klient evitaDB, takže ji garbage collector neuvolní, dokud klient běží.

Referenci na publisher si ponechte, pokud k němu chcete přihlásit více odběratelů.

</Note>

<Note type="question">

<NoteTitle toggles="true">

##### Potřebuji platnou relaci pro přihlášení k zachytávání změn katalogu?

</NoteTitle>

Ne, relaci potřebujete jen k vytvoření publisheru. Odběratele k němu můžete přihlásit i bez aktivní relace. Pokud odběr nezaložíte v aktivní relaci, publisher pro odběratele otevře samostatnou relaci.

</Note>

<Note type="question">

<NoteTitle toggles="true">

##### Co když se k publisheru přihlásím později — od kterého bodu budu přijímat změny?

</NoteTitle>

Publisher si při vytvoření uloží parametry požadavku CDC včetně případné počáteční verze. Pokud jste ji zadali, každý odběratel dostane změny od této verze bez ohledu na to, kdy se přihlásí. Pokud jste ji vynechali, každý odběratel začne od verze následující po té, která je aktuální v okamžiku jeho přihlášení.

</Note>

<Note type="question">

<NoteTitle toggles="true">

##### Mohu začít odebírat změny od budoucí verze katalogu?

</NoteTitle>

Ano, můžete začít nejvýš od příští verze katalogu, kterou dostane následující změna. Pokud zadáte vyšší `sinceVersion`, evitaDB odběr odmítne s důvodem `AHEAD_OF_CATALOG`, protože takovou pozici nedokáže odlišit od pozice uložené před nahrazením katalogu. Viz [obnovení odběru změn katalogu](#obnovení-odběru-změn-katalogu).

</Note>

<Note type="question">

<NoteTitle toggles="true">

##### Jak správně uzavřít a uvolnit prostředky?

</NoteTitle>

Pokud třída odběratele implementuje rozhraní [AutoCloseable](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/AutoCloseable.html), klient evitaDB zavolá metodu close automaticky při zrušení odběru nebo při svém zavření.

</Note>

</LS>
</LS>

<LS to="g">

Stream zachytávání na úrovni katalogu poskytuje přístup k
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCatalogCapture.java</SourceClass>
instancím reprezentujícím změny provedené v katalogu.

Záznam změny katalogu <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCatalogCapture.java</SourceClass> obsahuje následující údaje:

<dl>
  <dt>UUID `catalogId`</dt>
  <dd>
    Identifikátor instance katalogu, ve které změna vznikla. Uložte ho spolu s hodnotami `version` a `index` jako pozici pro obnovení odběru. Viz [obnovení odběru změn katalogu](#obnovení-odběru-změn-katalogu).
  </dd>
  <dt>long `version`</dt>
  <dd>
    Verze katalogu, ve které k mutaci dochází.
  </dd>
  <dt>int `index`</dt>
  <dd>
    Index mutace v rámci transakce. Index `0` vždy patří infrastrukturní mutaci typu <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/transaction/TransactionMutation.java</SourceClass>.
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/CaptureArea.java</SourceClass> `area`</dt>
  <dd>
    Oblast, do které operace patří:
    <ul>
        <li>`SCHEMA` - zachycují se změny ve schématu</li>
        <li>`DATA` - zachycují se změny v datech</li>
        <li>`INFRASTRUCTURE` - infrastrukturní mutace mimo oblast schématu a dat</li>
    </ul>
  </dd>
  <dt>String `entityType` (volitelné)</dt>
  <dd>
    Název typu entity, kterého se operace týká. Pokud operace mění přímo schéma katalogu, má pole hodnotu null.
  </dd>
  <dt>Integer `entityPrimaryKey` (volitelné)</dt>
  <dd>
    Primární klíč entity, které se operace týká. Pole se vyplňuje jen u operací v oblasti dat.
  </dd>
  <dt>`operation`</dt>
  <dd>
    Typ operace podle výčtu:
    <ul>
        <li>`UPSERT` - Vytvoří data, případně aktualizuje existující data se stejnou identitou.</li>
        <li>`REMOVE` - Odstraní existující data s danou identitou.</li>
        <li>`TRANSACTION` - Operace označující začátek transakce.</li>
    </ul>
  </dd>
  <dt>`CatalogBoundMutationUnion` `body` (volitelné)</dt>
  <dd>
    Volitelné tělo operace, pokud si ho vyžádáte prostřednictvím <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCaptureContent.java</SourceClass>.
  </dd>
</dl>

Existuje několik způsobů, jak přistupovat ke streamu zachytávání změn katalogu, každý s mírně odlišným účelem:

### System API

V GraphQL system API můžete přes odběr `onCatalogChange`/`onCatalogChangeUntyped` sledovat změny libovolného
katalogu a nastavit si vlastní filtrační kritéria.

Tento odběr se hodí, pokud potřebujete reagovat na **všechny** změny katalogu včetně transakčních událostí a změn dat i schématu.

Odběr přijímá následující parametry:

<dl>
  <dt>String `catalogName`</dt>
  <dd>
    Název katalogu, ke kterému se chcete přihlásit.
  </dd>
  <dt>UUID `catalogId` (volitelné)</dt>
  <dd>
    Identifikátor instance katalogu, ve které jste výchozí pozici zaznamenali. Použijte `catalogId` posledního zpracovaného záznamu. Pokud se liší od identifikátoru katalogu, k jehož změnám se hlásíte, evitaDB odběr odmítne. Tím zabrání tomu, aby odběr pokračoval v nesouvisející řadě verzí. Viz [obnovení odběru změn katalogu](#obnovení-odběru-změn-katalogu).
  </dd>
  <dt>long `sinceVersion` (volitelné)</dt>
  <dd>
    Verze katalogu, od které chcete přijímat změny, včetně této verze. Když ji nezadáte, dostanete až změny od příští verze katalogu. Nejzazší přípustná hodnota je číslo příští verze katalogu.
  </dd>
  <dt>int `sinceIndex` (volitelné)</dt>
  <dd>
    Index první mutace, kterou chcete v rámci transakce dostat. Pokud ho nezadáte, stream začne první mutací zadané verze. Index se hodí, pokud jste už některé mutace této verze zpracovali.
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/ChangeCatalogCaptureCriteria.java</SourceClass>[] `criteria` (volitelné)</dt>
  <dd>
    Pole kritérií, která určují, o jaké změny máte zájem. Pokud není zadáno, zachytávají se všechny změny. Pokud je zadáno více kritérií, stačí splnit alespoň jedno z nich (logika OR). Každé kritérium se skládá z:
    <ul>
        <li>`area` - oblast zachytávání (<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/CaptureArea.java</SourceClass>)</li>
        <li>`site` - místo zachytávání (<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/CaptureSite.java</SourceClass>) pro jemnější filtrování</li>
    </ul>
  </dd>
</dl>

#### Oblasti a místa zachytávání

Katalogové CDC rozlišuje tři různé **oblasti zachytávání**, které odpovídají různým typům operací:

##### Oblast zachytávání schématu

Oblast zachytávání schématu sleduje změny ve schématu katalogu a schématech entit. To zahrnuje operace jako:

- Vytváření, aktualizace nebo mazání schémat entit
- Úpravy definic atributů, referencí a asociovaných dat entit
- Změny nastavení schématu na úrovni katalogu

Pro filtrování v oblasti schématu slouží <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/SchemaSite.java</SourceClass>. K dispozici máte následující parametry:

<dl>
  <dt>String `entityType` (volitelné)</dt>
  <dd>
    Zadejte název typu entity, jehož změny chcete odebírat. Bez tohoto filtru dostanete změny všech typů entit.
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/Operation.java</SourceClass>[] `operation` (volitelné)</dt>
  <dd>
    Filtrování podle typu operace. Pokud není zadáno, zachycují se všechny operace. Možné hodnoty:
    <ul>
      <li>`UPSERT` - Vytvoření nebo aktualizace</li>
      <li>`REMOVE` - Odebrání</li>
    </ul>
  </dd>
  <dt><SourceClass>evita_common/src/main/java/io/evitadb/dataType/ContainerType.java</SourceClass>[] `containerType` (volitelné)</dt>
  <dd>
    Filtrování podle typu kontejneru. Pokud není zadáno, zachycují se změny všech typů kontejnerů. Možné hodnoty:
    <ul>
      <li>`CATALOG` - Změny schématu na úrovni katalogu</li>
      <li>`ENTITY` - Změny schématu entity</li>
      <li>`ATTRIBUTE` - Změny schématu atributu</li>
      <li>`ASSOCIATED_DATA` - Změny schématu asociovaných dat</li>
      <li>`PRICE` - Změny schématu cen</li>
      <li>`REFERENCE` - Změny schématu referencí</li>
    </ul>
  </dd>
</dl>

##### Oblast zachytávání dat

Oblast zachytávání dat sleduje změny v datech entit v rámci katalogu. To zahrnuje operace jako:

- Vytváření, aktualizace nebo mazání entit
- Úpravy hodnot atributů, referencí a asociovaných dat entit
- Aktualizace cen a hierarchického zařazení

Pro filtrování v oblasti dat slouží <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/DataSite.java</SourceClass>. K dispozici máte následující parametry:

<dl>
  <dt>String `entityType` (volitelné)</dt>
  <dd>
    Zadejte název typu entity, jehož změny chcete odebírat. Bez tohoto filtru dostanete změny všech typů entit.
  </dd>
  <dt>Integer `entityPrimaryKey` (volitelné)</dt>
  <dd>
    Zadejte primární klíč entity, jejíž změny chcete odebírat. Bez tohoto filtru dostanete změny všech entit.
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/Operation.java</SourceClass>[] `operation` (volitelné)</dt>
  <dd>
    Filtrování podle typu operace. Pokud není zadáno, zachycují se všechny operace. Možné hodnoty:
    <ul>
      <li>`UPSERT` - Vytvoření nebo aktualizace</li>
      <li>`REMOVE` - Odebrání</li>
    </ul>
  </dd>
  <dt><SourceClass>evita_common/src/main/java/io/evitadb/dataType/ContainerType.java</SourceClass>[] `containerType` (volitelné)</dt>
  <dd>
    Filtrování podle typu kontejneru. Pokud není zadáno, zachycují se změny všech typů kontejnerů. Možné hodnoty:
    <ul>
      <li>`ENTITY` - Změny na úrovni entity</li>
      <li>`ATTRIBUTE` - Změny hodnot atributů</li>
      <li>`ASSOCIATED_DATA` - Změny hodnot asociovaných dat</li>
      <li>`PRICE` - Změny cen</li>
      <li>`REFERENCE` - Změny referencí</li>
    </ul>
  </dd>
  <dt>String[] `containerName` (volitelné)</dt>
  <dd>
    Zadejte název kontejneru, například název atributu `name` nebo `code`. Bez tohoto filtru dostanete změny všech kontejnerů.
  </dd>
</dl>

##### Oblast zachytávání infrastruktury

Oblast zachytávání infrastruktury sleduje transakční a další infrastrukturní mutace, které nespadají do kategorií schéma nebo data. To zahrnuje:

- Operace ohraničující transakce
- Systémové operace

Oblast infrastruktury nepoužívá žádné místo zachytávání pro filtrování — aktuálně zachycuje všechny infrastrukturní mutace reprezentované <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/transaction/TransactionMutation.java</SourceClass>.

<dl>
  <dt>Žádné filtrační parametry</dt>
  <dd>
    Oblast infrastruktury zachycuje všechny transakční a systémové mutace bez jakýchkoli filtračních možností. Pro zachycení infrastrukturních mutací zadejte `CaptureArea.INFRASTRUCTURE` ve svých kritériích bez místa zachytávání.
  </dd>
</dl>

Hranice transakcí a systémové operace tvoří samostatnou oblast nezávislou na změnách schématu a dat. Klienti tak mohou sledovat hranice transakcí samostatně, aby správně seskupili události a zachovali konzistenci.

#### Jak nastavit nové zachytávání změn na úrovni katalogu v system API

Zadejte požadované parametry odběru a přihlaste se ke streamu přes WebSocket. Klient pak dostává události
s výstupními poli uvedenými v odběru.

Příklad získání historie změn katalogu v GraphQL system API:

<SourceCodeTabs langSpecificTabOnly ignoreTest>

[Nastavení minimálního zachytávání změn katalogu](/documentation/user/en/use/api/example/catalog-change-capture-graphql.graphql)

</SourceCodeTabs>

Níže naleznete také další užitečné příklady:

<Note type="info">

<NoteTitle toggles="true">

##### Získání transakčních oddělovačů a změn pro všechny entity určitého typu

</NoteTitle>

Tento odběr bude doručovat všechny transakční oddělovače a všechny změny provedené na entitách typu `Product` počínaje
další verzí katalogu.

<SourceCodeTabs langSpecificTabOnly ignoreTest>

[Požadavek na změny na úrovni entity v transakčních blocích](/documentation/user/en/use/api/example/capture-entity-mutations-with-transaction-graphql.graphql)

</SourceCodeTabs>

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Získání změn pro atribut s názvem `quantityOnStock` konkrétní entity typu `Product`

</NoteTitle>

Následující odběr bude doručovat všechny změny provedené na atributu `quantityOnStock` entity typu `Product` s primárním
klíčem `745` počínaje další verzí katalogu.

<SourceCodeTabs langSpecificTabOnly ignoreTest>

[Požadavek na změny na úrovni entity](/documentation/user/en/use/api/example/capture-attribute-mutation-graphql.graphql)

</SourceCodeTabs>

</Note>

### Catalogue data API

Pokud nepotřebujete všechny možnosti katalogového CDC v system API, GraphQL data API nabízí dva jednodušší odběry:

Přes `onDataChange`/`onDataChangeUntyped` můžete odebírat změny _dat_ ve všech kolekcích katalogu, pro který je API nastavené.

Tento odběr se hodí, pokud vás zajímají jen datové změny. Má jednodušší rozhraní
a nabízí méně typů mutací.

Odběr přijímá následující parametry:

<dl>
  <dt>UUID `catalogId` (volitelné)</dt>
  <dd>
    Identifikátor instance katalogu, ve které jste výchozí pozici zaznamenali. Použijte `catalogId` posledního zpracovaného záznamu. Pokud se liší od identifikátoru katalogu, k jehož změnám se hlásíte, evitaDB odběr odmítne. Tím zabrání tomu, aby odběr pokračoval v nesouvisející řadě verzí. Viz [obnovení odběru změn katalogu](#obnovení-odběru-změn-katalogu).
  </dd>
  <dt>long `sinceVersion` (volitelné)</dt>
  <dd>
    Verze katalogu, od které chcete přijímat změny, včetně této verze. Když ji nezadáte, dostanete až změny od příští verze katalogu. Nejzazší přípustná hodnota je číslo příští verze katalogu.
  </dd>
  <dt>int `sinceIndex` (volitelné)</dt>
  <dd>
    Index první mutace, kterou chcete v rámci transakce dostat. Pokud ho nezadáte, stream začne první mutací zadané verze. Index se hodí, pokud jste už některé mutace této verze zpracovali.
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/Operation.java</SourceClass>[] `operation` (volitelné)</dt>
  <dd>
    Filtrování podle typu operace. Pokud není zadáno, zachycují se všechny operace. Možné hodnoty:
    <ul>
      <li>`UPSERT` - Vytvoření nebo aktualizace</li>
      <li>`REMOVE` - Odebrání</li>
    </ul>
  </dd>
  <dt><SourceClass>evita_common/src/main/java/io/evitadb/dataType/ContainerType.java</SourceClass>[] `containerType` (volitelné)</dt>
  <dd>
    Filtrování podle typu kontejneru. Pokud není zadáno, zachycují se změny všech typů kontejnerů. Možné hodnoty:
    <ul>
      <li>`CATALOG` - Změny schématu na úrovni katalogu</li>
      <li>`ENTITY` - Změny schématu entity</li>
      <li>`ATTRIBUTE` - Změny schématu atributu</li>
      <li>`ASSOCIATED_DATA` - Změny schématu asociovaných dat</li>
      <li>`PRICE` - Změny schématu cen</li>
      <li>`REFERENCE` - Změny schématu referencí</li>
    </ul>
  </dd>
  <dt>String[] `containerName` (volitelné)</dt>
  <dd>
    Zadejte název kontejneru, například název atributu `name` nebo `code`. Bez tohoto filtru dostanete změny všech kontejnerů.
  </dd>
</dl>

Přes `on{entityType}DataChange`/`on{entityType}DataChangeUntyped` můžete v katalogu, pro který je API nastavené,
odebírat změny _dat_ v jedné konkrétní kolekci entit.

Tento odběr se hodí, pokud vás zajímají jen datové změny _konkrétní kolekce entit_.
Má jednodušší rozhraní a nabízí méně typů mutací.

Odběr přijímá následující parametry:

<dl>
  <dt>Integer `entityPrimaryKey` (volitelné)</dt>
  <dd>
    Zadejte primární klíč entity, jejíž změny chcete odebírat. Bez tohoto filtru dostanete změny všech entit.
  </dd>
  <dt>UUID `catalogId` (volitelné)</dt>
  <dd>
    Identifikátor instance katalogu, ve které jste výchozí pozici zaznamenali. Použijte `catalogId` posledního zpracovaného záznamu. Pokud se liší od identifikátoru katalogu, k jehož změnám se hlásíte, evitaDB odběr odmítne. Tím zabrání tomu, aby odběr pokračoval v nesouvisející řadě verzí. Viz [obnovení odběru změn katalogu](#obnovení-odběru-změn-katalogu).
  </dd>
  <dt>long `sinceVersion` (volitelné)</dt>
  <dd>
    Verze katalogu, od které chcete přijímat změny, včetně této verze. Když ji nezadáte, dostanete až změny od příští verze katalogu. Nejzazší přípustná hodnota je číslo příští verze katalogu.
  </dd>
  <dt>int `sinceIndex` (volitelné)</dt>
  <dd>
    Index první mutace, kterou chcete v rámci transakce dostat. Pokud ho nezadáte, stream začne první mutací zadané verze. Index se hodí, pokud jste už některé mutace této verze zpracovali.
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/Operation.java</SourceClass>[] `operation` (volitelné)</dt>
  <dd>
    Filtrování podle typu operace. Pokud není zadáno, zachycují se všechny operace. Možné hodnoty:
    <ul>
      <li>`UPSERT` - Vytvoření nebo aktualizace</li>
      <li>`REMOVE` - Odebrání</li>
    </ul>
  </dd>
  <dt><SourceClass>evita_common/src/main/java/io/evitadb/dataType/ContainerType.java</SourceClass>[] `containerType` (volitelné)</dt>
  <dd>
    Filtrování podle typu kontejneru. Pokud není zadáno, zachycují se změny všech typů kontejnerů. Možné hodnoty:
    <ul>
      <li>`CATALOG` - Změny schématu na úrovni katalogu</li>
      <li>`ENTITY` - Změny schématu entity</li>
      <li>`ATTRIBUTE` - Změny schématu atributu</li>
      <li>`ASSOCIATED_DATA` - Změny schématu asociovaných dat</li>
      <li>`PRICE` - Změny schématu cen</li>
      <li>`REFERENCE` - Změny schématu referencí</li>
    </ul>
  </dd>
  <dt>String[] `containerName` (volitelné)</dt>
  <dd>
    Zadejte název kontejneru, například název atributu `name` nebo `code`. Bez tohoto filtru dostanete změny všech kontejnerů.
  </dd>
</dl>

#### Jak nastavit nové zachytávání změn na úrovni katalogu v catalogue data API

Zadejte požadované parametry odběru a přihlaste se ke streamu přes WebSocket. Klient pak dostává události
s výstupními poli uvedenými v odběru.

Příklad získání historie změn katalogu v GraphQL catalogue data API:

<SourceCodeTabs langSpecificTabOnly ignoreTest>

[Nastavení minimálního zachytávání změn katalogu](/documentation/user/en/use/api/example/catalog-change-capture-data-api.graphql)

</SourceCodeTabs>

Níže naleznete také další užitečné příklady:

<Note type="info">

<NoteTitle toggles="true">

##### Získání změn pro atribut s názvem `quantityOnStock` konkrétní entity typu `Product`

</NoteTitle>

Následující odběr bude doručovat všechny změny provedené na atributu `quantityOnStock` entity typu `Product` s primárním
klíčem `745` počínaje další verzí katalogu.

<SourceCodeTabs langSpecificTabOnly ignoreTest>

[Požadavek na změny na úrovni entity](/documentation/user/en/use/api/example/capture-attribute-mutation-data-api.graphql)

</SourceCodeTabs>

</Note>

### Catalogue schema API

Pokud nepotřebujete všechny možnosti katalogového CDC v system API, GraphQL schema API nabízí dva jednodušší odběry:

Přes `onSchemaChange`/`onSchemaChangeUntyped` můžete odebírat změny _schématu_ ve všech kolekcích katalogu, pro který je API nastavené.

Tento odběr se hodí, pokud vás zajímají jen změny schématu. Má jednodušší rozhraní
a nabízí méně typů mutací.

Odběr přijímá následující parametry:

<dl>
  <dt>UUID `catalogId` (volitelné)</dt>
  <dd>
    Identifikátor instance katalogu, ve které jste výchozí pozici zaznamenali. Použijte `catalogId` posledního zpracovaného záznamu. Pokud se liší od identifikátoru katalogu, k jehož změnám se hlásíte, evitaDB odběr odmítne. Tím zabrání tomu, aby odběr pokračoval v nesouvisející řadě verzí. Viz [obnovení odběru změn katalogu](#obnovení-odběru-změn-katalogu).
  </dd>
  <dt>long `sinceVersion` (volitelné)</dt>
  <dd>
    Verze katalogu, od které chcete přijímat změny, včetně této verze. Když ji nezadáte, dostanete až změny od příští verze katalogu. Nejzazší přípustná hodnota je číslo příští verze katalogu.
  </dd>
  <dt>int `sinceIndex` (volitelné)</dt>
  <dd>
    Index první mutace, kterou chcete v rámci transakce dostat. Pokud ho nezadáte, stream začne první mutací zadané verze. Index se hodí, pokud jste už některé mutace této verze zpracovali.
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/Operation.java</SourceClass>[] `operation` (volitelné)</dt>
  <dd>
    Filtrování podle typu operace. Pokud není zadáno, zachycují se všechny operace. Možné hodnoty:
    <ul>
      <li>`UPSERT` - Vytvoření nebo aktualizace</li>
      <li>`REMOVE` - Odebrání</li>
    </ul>
  </dd>
  <dt><SourceClass>evita_common/src/main/java/io/evitadb/dataType/ContainerType.java</SourceClass>[] `containerType` (volitelné)</dt>
  <dd>
    Filtrování podle typu kontejneru. Pokud není zadáno, zachycují se změny všech typů kontejnerů. Možné hodnoty:
    <ul>
      <li>`CATALOG` - Změny schématu na úrovni katalogu</li>
      <li>`ENTITY` - Změny schématu entity</li>
      <li>`ATTRIBUTE` - Změny schématu atributu</li>
      <li>`ASSOCIATED_DATA` - Změny schématu asociovaných dat</li>
      <li>`PRICE` - Změny schématu cen</li>
      <li>`REFERENCE` - Změny schématu referencí</li>
    </ul>
  </dd>
</dl>


Přes `on{entityType}SchemaChange`/`on{entityType}SchemaChangeUntyped` můžete v katalogu, pro který je API nastavené,
odebírat změny _schématu_ v jedné konkrétní kolekci entit.

Tento odběr se hodí, pokud vás zajímají jen změny schématu _konkrétní kolekce entit_.
Má jednodušší rozhraní a nabízí méně typů mutací.

Odběr přijímá následující parametry:

<dl>
  <dt>UUID `catalogId` (volitelné)</dt>
  <dd>
    Identifikátor instance katalogu, ve které jste výchozí pozici zaznamenali. Použijte `catalogId` posledního zpracovaného záznamu. Pokud se liší od identifikátoru katalogu, k jehož změnám se hlásíte, evitaDB odběr odmítne. Tím zabrání tomu, aby odběr pokračoval v nesouvisející řadě verzí. Viz [obnovení odběru změn katalogu](#obnovení-odběru-změn-katalogu).
  </dd>
  <dt>long `sinceVersion` (volitelné)</dt>
  <dd>
    Verze katalogu, od které chcete přijímat změny, včetně této verze. Když ji nezadáte, dostanete až změny od příští verze katalogu. Nejzazší přípustná hodnota je číslo příští verze katalogu.
  </dd>
  <dt>int `sinceIndex` (volitelné)</dt>
  <dd>
    Index první mutace, kterou chcete v rámci transakce dostat. Pokud ho nezadáte, stream začne první mutací zadané verze. Index se hodí, pokud jste už některé mutace této verze zpracovali.
  </dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/cdc/Operation.java</SourceClass>[] `operation` (volitelné)</dt>
  <dd>
    Filtrování podle typu operace. Pokud není zadáno, zachycují se všechny operace. Možné hodnoty:
    <ul>
      <li>`UPSERT` - Vytvoření nebo aktualizace</li>
      <li>`REMOVE` - Odebrání</li>
    </ul>
  </dd>
  <dt><SourceClass>evita_common/src/main/java/io/evitadb/dataType/ContainerType.java</SourceClass>[] `containerType` (volitelné)</dt>
  <dd>
    Filtrování podle typu kontejneru. Pokud není zadáno, zachycují se změny všech typů kontejnerů. Možné hodnoty:
    <ul>
      <li>`CATALOG` - Změny schématu na úrovni katalogu</li>
      <li>`ENTITY` - Změny schématu entity</li>
      <li>`ATTRIBUTE` - Změny schématu atributu</li>
      <li>`ASSOCIATED_DATA` - Změny schématu asociovaných dat</li>
      <li>`PRICE` - Změny schématu cen</li>
      <li>`REFERENCE` - Změny schématu referencí</li>
    </ul>
  </dd>
</dl>

#### Jak nastavit nové zachytávání změn na úrovni katalogu v catalogue schema API

Zadejte požadované parametry odběru a přihlaste se ke streamu přes WebSocket. Klient pak dostává události
s výstupními poli uvedenými v odběru.

Příklad získání historie změn katalogu v GraphQL catalogue schema API:

<SourceCodeTabs langSpecificTabOnly ignoreTest>

[Nastavení minimálního zachytávání změn katalogu](/documentation/user/en/use/api/example/catalog-change-capture-schema-api.graphql)

</SourceCodeTabs>

Níže naleznete také další užitečné příklady:

<Note type="info">

<NoteTitle toggles="true">

##### Získání změn atributů konkrétní entity typu `Product`

</NoteTitle>

Od příští verze katalogu dostanete v tomto odběru všechny změny schématu atributů typu entity `Product`.

<SourceCodeTabs langSpecificTabOnly ignoreTest>

[Požadavek na změny na úrovni entity](/documentation/user/en/use/api/example/capture-attribute-mutation-schema-api.graphql)

</SourceCodeTabs>

</Note>

</LS>

</LS>

<LS to="c">
Klient pro C# zatím odběr CDC nepodporuje.
</LS>