---
title: Ovládání databázového stroje
perex: Databázový stroj evitaDB lze plně ovládat programově prostřednictvím jeho Control API. Toto API umožňuje vývojářům spravovat katalogy, monitorovat stav databázového stroje a provádět různé administrativní úkoly přímo z jejich aplikací. Naše webová konzole evitaLab využívá toto API pro veškeré své řídicí funkce. Tento dokument poskytuje přehled všech podporovaných operací na úrovni databázového stroje, které máte k dispozici.
date: '31.10.2025'
author: Ing. Jan Novotný
proofreading: needed
preferredLang: java
translated: 'true'
commit: dcf0391bf9f0d015db204c75b0c3963ac4abfec0
---
<LS to="j">
API databázového stroje je dostupné z hlavního rozhraní <SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaContract.java</SourceClass>. Většina řídicích metod má dvě varianty. Asynchronní vrací <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/progress/Progress.java</SourceClass>, synchronní blokuje volající vlákno. Asynchronní metody mají v názvu příponu `WithProgress`.

Neblokující varianty vracejí objekt `Progress`. Z něj můžete sledovat průběh operace a metodou `onCompletion()` získat její [CompletionStage](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/concurrent/CompletionStage.html). Synchronní metody interně volají asynchronní variantu, blokují aktuální vlákno až do dokončení operace a výsledek vracejí přímo.

<SourceCodeTabs setup="/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java" langSpecificTabOnly local>

[Asynchronní oživení katalogu](/documentation/user/en/use/api/example/engine-control-nonblocking.java)

</SourceCodeTabs>

Blokující variantou můžete nový katalog definovat a pak ho deaktivovat:

<SourceCodeTabs setup="/documentation/user/en/get-started/example/complete-startup.java" langSpecificTabOnly local>

[Vytvoření a deaktivace katalogu pomocí blokujících metod](/documentation/user/en/use/api/example/engine-control-blocking.java)

</SourceCodeTabs>

Obecná metoda `applyMutation` přijímá mutace pro řízení databázového stroje a vrací <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/progress/Progress.java</SourceClass>. Tato metoda provádí všechny řídicí operace. Každá má vlastní třídu mutace, jejíž instanci metodě předáte.

<SourceCodeTabs setup="/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java" langSpecificTabOnly local>

[Oživení katalogu pomocí obecné metody](/documentation/user/en/use/api/example/engine-control-generic.java)

</SourceCodeTabs>

Databázový stroj podporuje tyto řídicí operace:

<dl>
    <dt>Vytvořit nový katalog</dt>
    <dd>Definuje nový katalog. Zadejte jeho název a počáteční schéma.</dd>
    <dt>Duplikovat existující katalog</dt>
    <dd>Vytvoří binární kopii existujícího katalogu pod novým názvem. Kopie je zpočátku neaktivní. Číst z ní nebo do ní zapisovat můžete až po aktivaci.</dd>
    <dt>Změnit název katalogu</dt>
    <dd>Přejmenuje existující katalog (`renameCatalog`). Chcete-li jím nahradit jiný katalog a převzít jeho název, použijte operaci nahrazení (`replaceCatalog`).</dd>
    <dt>Upravit schéma katalogu</dt>
    <dd>Upraví schéma katalogu. Tato mutace patří výhradně do relace nad konkrétním katalogem a vyžaduje rozhraní <SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaSessionContract.java</SourceClass>.</dd>
    <dt>Oživit katalog</dt>
    <dd>Přepne katalog ze stavu `WARMING_UP` do stavu `ALIVE`. Katalog ve stavu `ALIVE` už obsahuje všechna počáteční data a je připravený obsluhovat dotazy. Všechny mutace katalogu pak probíhají transakčně.</dd>
    <dt>Obnovit katalog</dt>
    <dd>Interní operace databázového stroje zaregistruje nový neaktivní katalog. Jeho obsah už musí být ve správném stavu v datovém adresáři. Operace pouze zpřístupní existující katalog databázovému stroji.</dd>
    <dt>Nastavit režim zápisu</dt>
    <dd>Přepíná katalog mezi režimy `read-only` a `read-write`. V režimu `read-only` nemůžete otevřít novou relaci v režimu `read-write` a jejím prostřednictvím měnit katalog. Už otevřené relace `read-write` mutace neovlivní ani neuzavře.</dd>
    <dt>Nastavit stav katalogu</dt>
    <dd>Načte obsah katalogu do paměti nebo ho z ní uvolní. Aktivní katalogy mají klíčová data v paměti a mohou obsluhovat dotazy i zápisy. Neaktivní katalogy zůstávají v trvalém úložišti, nespotřebovávají systémové prostředky a neobsluhují dotazy ani zápisy. Databázový stroj katalog sám deaktivuje, pokud po selhání [hromadného indexování](../../deep-dive/bulk-vs-incremental-indexing.md#selhání-která-vyžadují-obnovu-katalogu) nelze změny vrátit zpět. Při další aktivaci načte poslední publikovaný stav katalogu.</dd>
</dl>

<Note type="info">

<NoteTitle toggles="false">

##### Seznam všech řídicích mutací databázového stroje
</NoteTitle>

- **<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/engine/CreateCatalogSchemaMutation.java</SourceClass>**
- **<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/engine/DuplicateCatalogMutation.java</SourceClass>**
- **<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/engine/MakeCatalogAliveMutation.java</SourceClass>**
- **<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/engine/ModifyCatalogSchemaMutation.java</SourceClass>**
- **<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/engine/ModifyCatalogSchemaNameMutation.java</SourceClass>**
- **<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/engine/RestoreCatalogSchemaMutation.java</SourceClass>**
- **<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/engine/SetCatalogMutabilityMutation.java</SourceClass>**
- **<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/schema/mutation/engine/SetCatalogStateMutation.java</SourceClass>**

</Note>

</LS>
<LS to="g,r">
Databázový stroj můžete řídit přes <LS to="g">[systémové API](/documentation/user/en/use/connectors/graphql.md#graphql-api-instances)</LS><LS to="r">[systémové API](/documentation/user/en/use/connectors/rest.md#rest-api-instances)</LS>.
Stejně jako v API pro Javu máte k dispozici blokující a asynchronní variantu. Blokující varianta čeká na dokončení operace a vrátí výsledný katalog. Asynchronní odpoví, jakmile databázový stroj operaci přijme, a vrátí identifikátor `progressId`. Pomocí `progressId` se pak můžete přihlásit k odběru průběhu a výsledku operace.

<LS to="g">

| Operace                          | Blokující mutace         | Asynchronní mutace                   |
|----------------------------------|--------------------------|--------------------------------------|
| Vytvořit nový katalog            | `createNewCatalog`       | -                                    |
| Aktivovat katalog                | `activateCatalog`        | `activateCatalogWithProgress`        |
| Deaktivovat katalog              | `deactivateCatalog`      | `deactivateCatalogWithProgress`      |
| Smazat katalog                   | `deleteCatalogIfExists`  | `deleteCatalogIfExistsWithProgress`  |
| Duplikovat katalog               | `duplicateCatalog`       | `duplicateCatalogWithProgress`       |
| Oživit katalog                   | `makeCatalogAlive`       | `makeCatalogAliveWithProgress`       |
| Nastavit katalog jen pro čtení   | `makeCatalogImmutable`   | `makeCatalogImmutableWithProgress`   |
| Nastavit katalog pro zápis       | `makeCatalogMutable`     | `makeCatalogMutableWithProgress`     |
| Přejmenovat katalog              | `renameCatalog`          | `renameCatalogWithProgress`          |
| Nahradit katalog jiným           | `replaceCatalog`         | `replaceCatalogWithProgress`         |

Přejmenování i nahrazení vyžadují, aby byly katalogy načtené v paměti (mimo stav `INACTIVE`).

Blokující mutace vracejí výsledný katalog jako `CatalogUnion`: načtený `Catalog`, případně `UnusableCatalog`, pokud katalog není v paměti (například po deaktivaci nebo duplikaci). Mutace `deleteCatalogIfExists` vrací informaci o tom, zda katalog existoval. Takto pomocí blokujících mutací definujete nový katalog a pak ho deaktivujete:

</LS>
<LS to="r">

| Operace                          | Blokující endpoint                                         | Asynchronní endpoint                               |
|----------------------------------|------------------------------------------------------------|----------------------------------------------------|
| Vytvořit nový katalog            | `POST /catalogs` s `{"name": "..."}`                      | -                                                  |
| Aktivovat katalog                | `PATCH /catalogs/{name}` s `{"state": "ALIVE"}`           | `PATCH /catalogs-async/{name}`                     |
| Deaktivovat katalog              | `PATCH /catalogs/{name}` s `{"state": "INACTIVE"}`        | `PATCH /catalogs-async/{name}`                     |
| Oživit katalog                   | `PATCH /catalogs/{name}` s `{"state": "ALIVE"}`           | `PATCH /catalogs-async/{name}`                     |
| Nastavit katalog jen pro čtení/zápis | `PATCH /catalogs/{name}` s `{"readOnly": true/false}` | `PATCH /catalogs-async/{name}`                     |
| Přejmenovat katalog              | `PATCH /catalogs/{name}` s `{"name": "newName"}`          | `PATCH /catalogs-async/{name}`                     |
| Smazat katalog                   | `DELETE /catalogs/{name}`                                 | `DELETE /catalogs-async/{name}`                    |
| Duplikovat katalog               | `POST /catalogs/{name}/actions/duplicate/{newName}`        | `POST /catalogs-async/{name}/actions/duplicate/{newName}` |
| Nahradit katalog `{newName}`     | `POST /catalogs/{name}/actions/replace/{newName}`          | `POST /catalogs-async/{name}/actions/replace/{newName}`   |

Požadavek `PATCH` provádí právě jednu operaci, a proto musí obsahovat právě jedno z polí `name`, `state` a `readOnly`. Hodnota `ALIVE` aktivuje neaktivní katalog nebo přepne katalog ze stavu `WARMING_UP` do stavu `ALIVE`. Po aktivaci se katalog vrátí do stavu před deaktivací. Pokud byl v době deaktivace ve stavu `WARMING_UP`, je potřeba poslat `ALIVE` ještě jednou. Při nahrazení převezme katalog `{name}` místo katalogu `{newName}` a jeho původní obsah se odstraní. Přejmenování i nahrazení vyžadují, aby byly katalogy načtené v paměti (mimo stav `INACTIVE`).

Blokující endpointy vracejí výsledný katalog (načtený `Catalog`, případně `UnusableCatalog`, pokud katalog není v paměti). Endpoint `DELETE` odpovídá stavem `204 No Content`. Pokud katalog chybí, server odpoví stavem `404 Not Found`. Takto katalog zkopírujete pomocí blokujícího endpointu:

</LS>

<SourceCodeTabs setup="/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java" langSpecificTabOnly local>

[Změna katalogů pomocí blokujících mutací](/documentation/user/en/use/api/example/system-api-engine-control-blocking.graphql)

</SourceCodeTabs>

Asynchronní <LS to="g">mutace</LS><LS to="r">endpointy odpovídají stavem `202 Accepted` a</LS> vracejí
`progressId` přijaté operace<LS to="g">, v tomto případě oživení katalogu</LS><LS to="r">, v tomto případě duplikace katalogu</LS>:

<SourceCodeTabs setup="/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java" langSpecificTabOnly local>

[Asynchronní spuštění operace](/documentation/user/en/use/api/example/system-api-engine-control-nonblocking.graphql)

</SourceCodeTabs>

<LS to="g">

Průběh operace pak můžete sledovat odběrem `onEngineMutationProgressChange`:

```plain
subscription {
  onEngineMutationProgressChange(progressId: "c2d0b1e4-8f3a-4c6e-9b1d-2a7f5e3c8d90") {
    progressId
    percentCompleted
    finished
    catalogVersion
    catalogSchemaVersion
  }
}
```

Klienti bez možnosti odběru se mohou na aktuální stav operace dotazovat opakovaně:

```plain
query {
  engineMutationProgress(progressId: "c2d0b1e4-8f3a-4c6e-9b1d-2a7f5e3c8d90") {
    percentCompleted
    finished
    failed
    errorCode
    publicMessage
  }
}
```

Pokud server ID nezná nebo výsledek už neuchovává, vrátí `null`.

</LS>
<LS to="r">

Průběh operace pak můžete sledovat přes endpoint WebSocket `GET /catalogs-async/progress`. Odběr používá stejný
subprotokol jako stream [Change Data Capture](/documentation/user/en/use/connectors/rest.md) a předává tato data:

```json
{
  "progressId": "c2d0b1e4-8f3a-4c6e-9b1d-2a7f5e3c8d90"
}
```

Klienti bez možnosti použít WebSocket se mohou na aktuální stav operace dotazovat opakovaně:
`GET /catalogs-async/progress/{progressId}` vrací `percentCompleted`, `finished` a v případě neúspěšné operace
`failed: true` s `errorCode` a `publicMessage`. Pokud server ID nezná nebo výsledek už neuchovává, odpoví stavem `404`.

Pokud operace hlásí verze, zpráva přes WebSocket i odpověď na dotaz uvádějí `catalogVersion` v JSON jako řetězec s číslem v desítkové soustavě a `catalogSchemaVersion` jako celé číslo. U operací, které verze nehlásí, obě pole chybějí.

</LS>

První zpráva uvádí stav operace při přihlášení k odběru, další zprávy pak jeho změny. Pokud klient zpracovává zprávy pomaleji, než operace postupuje, některé mezilehlé hodnoty v procentech mohou ve streamu chybět. Po úspěchu server ukončí stream zprávou, v níž má `finished` hodnotu `true`. U operací, které hlásí verze, například při oživení, přejmenování nebo nahrazení katalogu, přidá výsledné hodnoty `catalogVersion` a `catalogSchemaVersion`. Při selhání stream končí chybou s popisem příčiny. Pokud se k odběru přihlásíte až po dokončení operace, server vám výsledek pošle, dokud ho ještě uchovává. Dobu a limit uchovávání určují nastavení
[`engineMutationProgressRetentionInSeconds` a `engineMutationProgressRetentionLimit`](/documentation/user/en/operate/configure.md#server-configuration).
Server uchovává výsledky pouze v paměti. Po restartu už `progressId` nezná a stream skončí chybou. V takovém případě zjistěte stav přímo z katalogu.

<Note type="warning">

<NoteTitle toggles="false">

##### Na co asynchronní varianta čeká
</NoteTitle>

Asynchronní varianta čeká na *přijetí* operace. Databázový stroj ověří, že ji může provést. Při přejmenování, nahrazení a oživení katalogu navíc uzavře otevřené relace a nechá doběhnout rozpracované commity. Obvykle to trvá milisekundy. Pokud relace nebo commity neskončí včas, server požadavek odmítne. Stejně postupuje, pokud při přijímání zjistí, že katalog chybí, názvy kolidují nebo server běží v režimu pouze pro čtení. Chyby po přijetí operace server hlásí už jen ve streamu průběhu.

Blokující varianta drží serverové vlákno po celou dobu operace a vztahuje se na ni časový limit požadavku API. U delších operací, například při aktivaci velkého katalogu, dejte přednost asynchronní variantě.
</Note>

</LS>
<LS to="e,c">
Databázový stroj lze v současnosti řídit pouze přes API pro [Javu](control-engine.md?lang=java), [GraphQL](control-engine.md?lang=graphql) a [REST](control-engine.md?lang=rest).
</LS>
