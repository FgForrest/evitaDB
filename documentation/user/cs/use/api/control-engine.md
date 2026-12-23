---
title: Řídicí modul
perex: Databázový engine evitaDB lze plně ovládat programově prostřednictvím jeho Control API. Toto API umožňuje vývojářům spravovat katalogy, monitorovat stav enginu a provádět různé administrativní úkoly přímo z jejich aplikací. Naše webová konzole evitaLab využívá toto API pro veškeré své řídicí funkce. Tento dokument poskytuje přehled všech podporovaných operací na úrovni enginu, které máte k dispozici.
date: '31.10.2025'
author: Ing. Jan Novotný
proofreading: needed
preferredLang: java
translated: 'true'
commit: dcf0391bf9f0d015db204c75b0c3963ac4abfec0
---
<LS to="j">
Engine API je dostupné z hlavního rozhraní <SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaContract.java</SourceClass>. Řídicí metody obvykle existují ve dvou variantách – jedna je asynchronní, vrací <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/progress/Progress.java</SourceClass>, a druhá je synchronní blokující varianta. Asynchronní metody mají v názvu příponu `WithProgress`.

Neblokující varianty vrací objekt `Progress`, který umožňuje sledovat průběh operace a přistupovat k její [CompletionStage](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/concurrent/CompletionStage.html) pomocí metody `onCompletion()`. Synchronní metody blokují aktuální vlákno, dokud není operace dokončena, a výsledek vrací přímo, ale v pozadí také využívají asynchronní variantu.

<SourceCodeTabs setup="/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java" langSpecificTabOnly local>

[Oživení katalogu asynchronním způsobem](/documentation/user/en/use/api/example/engine-control-nonblocking.java)

</SourceCodeTabs>

Nyní se podívejme, jak definovat nový katalog a učinit jej neaktivním pomocí blokujícího přístupu:

<SourceCodeTabs setup="/documentation/user/en/get-started/example/complete-startup.java" langSpecificTabOnly local>

[Definování nového katalogu a jeho deaktivace blokujícím způsobem](/documentation/user/en/use/api/example/engine-control-blocking.java)

</SourceCodeTabs>

Existuje také obecná metoda `applyMutation`, která přijímá mutace pro řízení enginu a vrací <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/progress/Progress.java</SourceClass>. Tato metoda je skutečnou implementací všech řídicích operací. Každá řídicí operace má svou vlastní třídu mutace, která je této metodě předána.

<SourceCodeTabs setup="/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java" langSpecificTabOnly local>

[Oživení katalogu pomocí obecné metody](/documentation/user/en/use/api/example/engine-control-generic.java)

</SourceCodeTabs>

Na úrovni enginu jsou podporovány následující operace:

<dl>
    <dt>Vytvořit nový katalog</dt>
    <dd>Definuje nový katalog v rámci enginu. Je nutné zadat název katalogu a jeho počáteční schéma.</dd>
    <dt>Duplikovat existující katalog</dt>
    <dd>Vytvoří kopii existujícího katalogu pod novým názvem. Duplikovaný katalog je binární kopií původního katalogu a je vytvořen ve stavu „neaktivní“, což znamená, že jej nelze okamžitě dotazovat ani aktualizovat, dokud jej neaktivujete.</dd>
    <dt>Změnit název katalogu</dt>
    <dd>Změní název existujícího katalogu na nový (`renameCatalog`). Pokud chcete převzít název jiného existujícího katalogu a nahradit jej tímto katalogem, použijte místo toho samostatnou operaci nahrazení (`replaceCatalog`).</dd>
    <dt>Upravit schéma katalogu</dt>
    <dd>Umožňuje upravit schéma katalogu. Tuto mutaci nelze použít jako řídicí mutaci enginu – je použitelná pouze v kontextu konkrétního katalogu a vyžaduje <SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaSessionContract.java</SourceClass> pro provedení.</dd>
    <dt>Oživit katalog</dt>
    <dd>Umožňuje přechod katalogu ze stavu `WARMING_UP` do stavu `ALIVE`. Katalog ve stavu `ALIVE` znamená, že je plně naplněn do svého počátečního stavu a je připraven k dotazování. Také všechny mutace katalogu jsou prováděny transakčně.</dd>
    <dt>Obnovit katalog</dt>
    <dd>Tato operace je interní pro engine a neočekává se její použití. Zavádí nový „neaktivní“ katalog do enginu. Obsah katalogu musí být již přítomen ve správném stavu v datové složce souborového systému. Tato operace pouze „odhalí“ katalog systému.</dd>
    <dt>Nastavit mutabilitu</dt>
    <dd>Umožňuje přepínat konkrétní katalog mezi režimy `read-only` a `read-write`. Pokud je katalog v režimu `read-only`, není dovoleno vytvářet nové relace v režimu `read-write` a provádět změny v katalogu. Tato mutace enginu neovlivňuje aktuálně otevřené relace `read-write`, ani je nenutí k uzavření.</dd>
    <dt>Nastavit stav katalogu</dt>
    <dd>Umožňuje načíst nebo uvolnit obsah katalogu do/z paměti. Katalogy v „aktivním“ stavu mají všechna svá klíčová data v paměti a lze je dotazovat a aktualizovat. Naopak „neaktivní“ katalogy leží nečinně v perzistentním úložišti a nespotřebovávají žádné systémové prostředky, ale také je nelze dotazovat ani aktualizovat. Engine také sám deaktivuje katalog v případě, že selhání během [hromadného indexování](../../deep-dive/bulk-vs-incremental-indexing.md#selhání-která-nelze-vrátit-zpět) nelze vrátit zpět – opětovná aktivace načte poslední stav, který katalog publikoval.</dd>
</dl>

<Note type="info">

<NoteTitle toggles="false">

##### Seznam všech řídicích mutací enginu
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
Engine je ovládán prostřednictvím <LS to="g">[system API](/documentation/user/en/use/connectors/graphql.md#graphql-api-instances)</LS><LS to="r">[system API](/documentation/user/en/use/connectors/rest.md#rest-api-instances)</LS>.
Každá operace existuje ve dvou variantách, stejně jako v Java API: blokující, která čeká na dokončení operace a vrací výsledný katalog, a asynchronní, která vrací odpověď ihned po přijetí operace enginem, s handlem obsahujícím `progressId` operace. `progressId` se pak používá k odběru průběhu a výsledku operace.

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

Přejmenování a nahrazení vyžaduje, aby byly katalogy načteny v paměti (ne `INACTIVE`).

Blokující mutace vrací výsledný katalog jako `CatalogUnion` – načtený `Catalog`, nebo `UnusableCatalog`, pokud katalog není načten v paměti (například po deaktivaci nebo duplikaci); `deleteCatalogIfExists` vrací, zda katalog existoval. Takto lze definovat nový katalog a učinit jej neaktivním pomocí blokujících mutací:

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

`PATCH` požadavek musí obsahovat právě jeden z `name`, `state` a `readOnly` – jeden požadavek provádí právě jednu operaci. `ALIVE` aktivuje neaktivní katalog nebo přepne katalog ve stavu `WARMING_UP` do stavu `ALIVE`. Katalog se po aktivaci vrací do stavu, ve kterém byl deaktivován, takže katalog deaktivovaný během zahřívání se vrací jako `WARMING_UP` a potřebuje ještě jednou `ALIVE`. Akce nahrazení způsobí, že katalog `{name}` převezme místo katalogu `{newName}`, jehož původní obsah je odstraněn. Přejmenování a nahrazení vyžaduje, aby byly katalogy načteny v paměti (ne `INACTIVE`).

Blokující endpointy vrací výsledný katalog (načtený `Catalog`, nebo `UnusableCatalog`, pokud katalog není načten v paměti), endpoint `DELETE` odpovídá `204 No Content`. Chybějící katalog je odpovězen jako `404 Not Found`. Takto lze duplikovat katalog pomocí blokujícího endpointu:

</LS>

<SourceCodeTabs setup="/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java" langSpecificTabOnly local>

[Změna katalogů blokujícím způsobem](/documentation/user/en/use/api/example/system-api-engine-control-blocking.graphql)

</SourceCodeTabs>

Asynchronní <LS to="g">mutace</LS><LS to="r">endpointy odpovídají `202 Accepted` a</LS> vrací handle s
`progressId` přijaté operace<LS to="g"> – zde oživení katalogu</LS><LS to="r"> – zde duplikace katalogu</LS>:

<SourceCodeTabs setup="/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java" langSpecificTabOnly local>

[Spuštění operace asynchronním způsobem](/documentation/user/en/use/api/example/system-api-engine-control-nonblocking.graphql)

</SourceCodeTabs>

<LS to="g">

Průběh operace je pak sledován pomocí subscription `onEngineMutationProgressChange`:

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

Klienti, kteří nemohou odebírat, mohou místo toho průběžně dotazovat aktuální stav operace:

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

Pro neznámé id nebo výsledek, který již není uchováván, vrací `null`.

</LS>
<LS to="r">

Průběh operace je pak sledován přes WebSocket endpoint `GET /catalogs-async/progress`, s použitím
stejného sub-protokolu jako [change data capture](/documentation/user/en/use/connectors/rest.md) stream, s payloadem pro subscription:

```json
{
  "progressId": "c2d0b1e4-8f3a-4c6e-9b1d-2a7f5e3c8d90"
}
```

Klienti, kteří nemohou použít WebSockety, mohou místo toho průběžně dotazovat aktuální stav operace:
`GET /catalogs-async/progress/{progressId}` vrací `percentCompleted`, `finished` a v případě neúspěšné operace
`failed: true` s `errorCode` a `publicMessage`. Pro neznámé id nebo výsledek, který již není uchováván, odpovídá `404`.

Pokud operace hlásí verze, jak WebSocket zpráva, tak odpověď na dotaz vrací `catalogVersion` jako desetinný JSON řetězec a `catalogSchemaVersion` jako JSON celé číslo. Obě pole jsou vynechána, pokud operace verze nehlásí.

</LS>

První zpráva nese stav operace v okamžiku přihlášení k odběru, následující pak její změny – mezilehlá procenta mohou být přeskočena, pokud klient přijímá zprávy pomaleji, než operace postupuje. Úspěšná operace ukončí stream zprávou s `finished` nastaveným na `true` (s výsledným `catalogVersion` a `catalogSchemaVersion` u operací, které je hlásí, jako je oživení, přejmenování nebo nahrazení katalogu), neúspěšná operace končí chybou s popisem selhání. Přihlášení k odběru po dokončení operace stále doručí její výsledek, pokud jej server ještě uchovává – viz nastavení
[`engineMutationProgressRetentionInSeconds` a `engineMutationProgressRetentionLimit`](/documentation/user/en/operate/configure.md#server-configuration).
Výsledky jsou uchovávány pouze v paměti: po restartu serveru je `progressId` neznámé a stream končí chybou – stav katalogu je nutné zjistit jinak.

<Note type="warning">

<NoteTitle toggles="false">

##### Co asynchronní varianta nezaručuje
</NoteTitle>

Asynchronní varianta nečeká na dokončení operace, ale stále čeká na její *přijetí*: engine ověří, že operaci lze provést, a – u přejmenování, nahrazení a oživení katalogu – uzavře relace otevřené na katalogu a nechá doběhnout probíhající commity. To obvykle trvá milisekundy; pokud relace nebo commity neskončí včas, požadavek je odmítnut. Selhání zjištěná při přijetí (chybějící katalog, kolize názvů, server pouze pro čtení) způsobí okamžité odmítnutí požadavku; selhání po přijetí se k klientovi dostanou pouze přes stream průběhu.

Blokující varianta drží serverové vlákno po celou dobu operace a podléhá timeoutu požadavku API – pro dlouhotrvající operace, jako je aktivace velkého katalogu, preferujte asynchronní variantu.
</Note>

</LS>
<LS to="e,c">
Řízení enginu je aktuálně podporováno pouze v [Java](control-engine.md?lang=java), [GraphQL](control-engine.md?lang=graphql) a [REST](control-engine.md?lang=rest).
</LS>