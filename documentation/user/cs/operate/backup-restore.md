---
title: Zálohování a obnovení
perex: Zjistěte, jak zálohovat a obnovovat svá data v evitaDB pomocí různých metod, včetně aktuálních snímků, snímků v konkrétním čase a úplných kopií souborového systému.
date: '24.8.2025'
author: Ing. Jan Novotný
translated: 'true'
commit: d5e645018ad5caf4f9e1005b8406b16f7d2bb098
---
Data v evitaDB můžete zálohovat třemi hlavními způsoby. Všechny jsou dostupné přes gRPC/Java API, evitaLab a [systémová API REST a GraphQL](#zálohování-a-obnova-přes-api-rest-a-graphql). K vytvoření zálohy k určitému okamžiku (PIT, point-in-time) musíte v [konfiguraci](configure.md#konfigurace-úložiště) zapnout *time-travel*:

![Možnosti zálohování v evitaLab](../../en/operate/assets/backup-options.png "Možnosti zálohování v evitaLab")

Během zálohování můžete dál číst i zapisovat data. Úložiště nové záznamy jen připojuje (append-only), takže zálohování může bezpečně běžet bez blokování ostatních operací. Může ale ovlivnit výkon databáze.

Každá záloha se musí vejít do úložiště exportů. Jeho velikost omezuje nastavení `sizeLimitBytes` v konfiguraci exportu [do souborového systému](configure.md#konfigurace-exportu-do-souborového-systému) nebo [do S3](configure.md#konfigurace-exportu-do-s3). Konečnou velikost zálohy nelze předem určit, protože závisí na tom, jak dobře se data komprimují. Jakmile záloha limit překročí, server vytváření zálohy zastaví a ze zálohy nic neuloží. Úloha skončí chybou, která uvede nastavení, jež máte změnit. Před dalším pokusem zvyšte limit a restartujte server. Kdykoli celková velikost úložiště překročí limit, server odstraňuje nejstarší soubory. Velká záloha tak může vytlačit starší exporty. U úložiště v souborovém systému k tomu může dojít už během zápisu zálohy, i když ji server nakonec odmítne.

<Note type="info">

Podrobnosti o architektuře úložiště a fungování záloh najdete v [dokumentaci modelu úložiště](../deep-dive/storage-model.md#zálohování-a-obnovení).

</Note>

## Aktuální snímek

Aktuální snímek obsahuje kopii aktuálních dat. Při vytváření zálohy do ní můžete zahrnout i transakční log (WAL). Databáze ho zkopíruje celý. Může obsahovat operace, které se už do snímku promítly, i operace, které ještě neproběhly. Při obnově databáze nejprve načte snímek a potom přehraje dosud nezpracované operace z transakčního logu v původním pořadí. Tím obnoví přesný stav z okamžiku vytvoření zálohy. Bez transakčního logu se databáze vrátí do stavu zachyceného ve snímku a některé dosud nezpracované aktualizace mohou chybět. Snímek bez WAL je ale nejmenší možná záloha.

## Snímek k určitému okamžiku (point-in-time snapshot)

Snímek k určitému okamžiku (PIT snapshot) můžete vytvořit, jen pokud je v [konfiguraci](configure.md#konfigurace-úložiště) zapnutý *time-travel*. Zadáte přesné časové razítko a databáze vytvoří kopii stavu, který v tomto okamžiku měla. To se hodí, když potřebujete obnovit určitý historický stav, třeba po nechtěném smazání nebo poškození dat.

Dva nezávislé limity určují, jak daleko do minulosti můžete s PIT snímkem zajít. Rozhoduje ten, na který narazíte dřív.

Prvním je doba uchovávání transakčního logu, kterou určují parametry *walFileSizeBytes* a *walFileCountKept* v [konfiguraci transakcí](configure.md#konfigurace-transakcí). Databáze uchovává všechna historická data potvrzených transakcí, které ještě mají záznam v transakčním logu (WAL). Když databáze smaže soubor WAL, smaže i všechny soubory s historickými daty, na které odkazuje.

Druhý limit, *timeTravelSizeLimitBytes* v [konfiguraci úložiště](configure.md#konfigurace-úložiště), určuje, kolik místa na disku smí historie zabrat nad rámec aktivní datové sady (výchozí hodnota je 1 GB). Pokud historie limit překročí, databáze odstraňuje nejstarší historická data, dokud se historie znovu nevejde. Mezi limity není pevný vztah. Rotaci souborů WAL určuje objem zapsaných mutací, zatímco místo vyhrazené historii zabírají kopie datových souborů, které po sobě zanechává <a href="../deep-dive/storage-model.md#kompakce-datových-souborů">kompakce</a>. Katalog, u něhož často probíhá kompakce, tak může vyčerpat prostor pro historii dlouho před rotací souborů WAL.

Pokud si vyžádáte PIT snímek k okamžiku, který předchází nejstarším uchovávaným datům, operace selže. Změnou nastavení můžete ovlivnit, jak daleko do minulosti se lze vrátit. Záleží také na aktivitě databáze. Čím více aktualizací provádíte, tím víc historických dat vzniká, soubory WAL se mění rychleji a prostor pro historii se dřív zaplní.

<Note type="info">

Do PIT zálohy můžete pro účely ladění zahrnout i soubory transakčního logu (WAL). Při obnově z takové zálohy se databáze nejprve vrátí do zadaného okamžiku a poté přehraje všechny pozdější operace z přiložených souborů WAL. Výsledkem je tedy aktuální stav databáze, stejně jako při obnově aktuálního snímku s WAL.

</Note>

## Úplná kopie souborového systému

Úplná kopie souborového systému je nejjednodušší způsob zálohování databáze. Databáze zkopíruje a zkomprimuje celý adresář úložiště katalogu a dbá přitom na správné pořadí souborů. Výsledná záloha může být poměrně velká, protože obsahuje všechna data včetně historie. Obnova z takové zálohy vrátí databázi do přesného stavu z okamžiku vytvoření zálohy. Protože se zachovají i všechna historická data, můžete po obnově dál vytvářet PIT zálohy.

## Návrat katalogu k dřívější verzi

Katalog v provozu můžete vrátit k dřívější verzi jedinou akcí *Restore to this version* v evitaLab. Zadejte název zdrojového katalogu, verzi nebo okamžik, ke kterému se chcete vrátit, a případně název cílového katalogu. Zbytek provede databáze:

1. Vytvoří snímek požadované verze.
2. Obnoví snímek do dočasného katalogu.
3. Načte dočasný katalog a sestaví jeho indexy.
4. Dočasným katalogem nahradí cílový katalog.

Klienti zaznamenají jen poslední krok, výměnu ukazatele, která trvá stejně zanedbatelnou dobu bez ohledu na velikost katalogu. Předchozí kroky probíhají vedle běžícího katalogu, který dál odpovídá na dotazy a přijímá zápisy. Při výměně databáze uzavře otevřené relace. Musíte je otevřít znovu, ale rozpracované dotazy vždy doběhnou.

Celá operace běží jako jedna úloha na pozadí. Uživatelské rozhraní tak může zobrazit průběh a oznámit, kdy je katalog připravený.

<Note type="warning">

**Při této operaci dojde k nevratnému smazání dat.**

- Databáze **odstraní nahrazovaný katalog i celou jeho historii**. Pokud se k tomuto stavu budete chtít vrátit, nejprve vytvořte [úplnou kopii souborového systému](#úplná-kopie-souborového-systému).
- Obnovený katalog **neobsahuje transakční log**. Jeho historie začíná okamžikem obnovy a do dřívější verze se vrátit nemůžete. Databáze log záměrně vynechává. Kdyby ho přehrála, skončila by ve stavu, ze kterého se chcete vrátit.
- S nahrazovaným katalogem zmizí i zápisy potvrzené po vybrané verzi. Platí to i pro zápisy potvrzené během obnovy, protože katalog je přijímá až do výměny.

</Note>

Stejně jako u [snímku k určitému okamžiku](#snímek-k-určitému-okamžiku-point-in-time-snapshot) se můžete vrátit jen k verzím, které databáze uchovává. Pokud požadovanou verzi už nemá, požadavek ihned odmítne. Pokud verzi nezadáte, zkopíruje katalog v aktuálním stavu. Tak si můžete vytvořit kopii katalogu pod jiným názvem i bez uchovávané historie.

Když uvedete jiný cílový název, obnova zdrojový katalog nezmění. Pod cílovým názvem nahradí existující katalog nebo vytvoří nový, pokud je název volný. Databáze určí cíl hned na začátku. Jestliže během obnovy někdo cílový katalog smaže či nahradí nebo obsadí původně volný název, obnova selže. Databáze tak nepřepíše katalog, na který požadavek nesměřoval.

Pokud operace selže nebo ji zrušíte před výměnou, cílový katalog zůstane beze změny. Jestliže už databáze vytvořila snímek, zůstane mezi soubory ke stažení a obnovu z něj můžete zopakovat ručně. Databáze kontroluje zrušení pouze mezi kroky. Jakmile výměna začne, dokončí ji a katalog nahradí i po požadavku na zrušení. Po dokončení výměny databáze snímek odstraní. Pokud se to nepodaří, zapíše chybu do logu, takže soubor může zůstat i po úspěšné obnově.

Jediný případ, kdy výměnu nelze vzít zpět, je selhání během *samotné výměny*. Po určitém bodě už databázový stroj přejmenoval úložiště obnoveného katalogu, ale výměnu ještě nezaznamenal. V takové situaci už výměnu nelze dokončit ani vrátit. Nahrazovaný katalog si ponechá původní obsah. Obnovenou kopii databáze označí pod dočasným názvem jako poškozenou a poté ji odstraní. Restart serveru ji neobnoví, protože databáze při obnově dohledává data podle názvu katalogu a výměna názvů se nedokončila. Snímek v tomto případě zůstane k dispozici a obnovu z něj můžete zopakovat.

Název dočasného katalogu tvoří název obnovovaného katalogu, přípona `_restore_` a osm šestnáctkových znaků, například `myCatalog_restore_3f7a1c02`. Databáze dočasný katalog při obnově sama vytvoří a odstraní. Pokud se ale **server během obnovy zastaví nebo havaruje, dočasný katalog zůstane i po restartu** a najdete ho v seznamu katalogů. Můžete ho bezpečně smazat. Po havárii může v pracovním adresáři zůstat také kopie snímku pojmenovaná podle identifikátoru souboru. I tu můžete bezpečně smazat. Při řádném zastavení serveru, zrušení operace nebo běžném selhání obnovy databáze tento soubor odstraní sama. Před zahájením obnovy zvažte velikost snímku, protože databáze ho ukládá do úložiště exportů s [omezenou velikostí](configure.md#konfigurace-exportu-do-souborového-systému). Pokud se snímek nevejde, obnova se zastaví ještě před rozbalením. Chyba uvede nastavení, jehož limit je třeba zvýšit, a cílový katalog zůstane beze změny.

## Zálohování a obnova přes API REST a GraphQL

Systémová API REST (`/rest/system`) a GraphQL (`/gql/system`) zpřístupňují stejné operace jako gRPC API, takže
k automatizaci záloh stačí `curl`. Zálohování i obnova běží na serveru jako úloha na pozadí
(*task*). Server po přijetí požadavku ověří vstup, vytvoří úlohu a ihned vrátí její stav. Průběh můžete
sledovat až do konce opakovanými dotazy na stav nebo odběrem jeho změn.

<Note type="warning">

Přes systémové API lze stáhnout úplné kopie dat a nahradit celé katalogy. Přístup k němu chraňte stejně jako
přístup ke gRPC API, tedy síťovými pravidly nebo mTLS. Pro stahování záloh neexistuje samostatný přepínač.

</Note>

### Operace

| Operace | REST | GraphQL |
|---|---|---|
| záloha (snímek, volitelně PIT nebo s WAL) | `POST /catalogs-async/{name}/actions/backup` s `{pastMoment?, catalogVersion?, includingWal?}` | `mutation backupCatalog(name, pastMoment, catalogVersion, includingWal)` |
| úplná záloha | `POST /catalogs-async/{name}/actions/full-backup` | `mutation fullBackupCatalog(name)` |
| obnova ze souboru uloženého na serveru | `POST /catalogs-async/restore` s `{fileId, name}` | `mutation restoreCatalogFromFile(name, fileId)` |
| obnova ze souboru klienta | `POST /catalogs-async/restore-upload` (po částech, viz níže) | stejná prostá HTTP cesta pod `/gql/system` |
| obnova do předchozí verze | `POST /catalogs-async/{name}/actions/restore-to-version` s `{pastMoment?, catalogVersion?, targetCatalogName?}` | `mutation restoreCatalogToVersion(name, pastMoment, catalogVersion, targetCatalogName)` |
| stav úlohy | `GET /tasks/{taskId}`, `GET /tasks?taskType=..&state=..&pageNumber=..&pageSize=..` | `query task(taskId)`, `query tasks(taskTypes, states, pageNumber, pageSize)` |
| změny stavu úlohy | WebSocket `GET /tasks/progress` s payloadem `{"taskId": "..."}` | `subscription onTaskStatusChange(taskId)` |
| zrušení úlohy | `DELETE /tasks/{taskId}` | `mutation cancelTask(taskId)` |
| soubory exportního úložiště | `GET /files?origin=..`, `GET /files/{fileId}` | `query files(origins, ..)`, `query file(fileId)` |
| stažení souboru | `GET /files/{fileId}/content` | `GET` na `downloadUrl` z `FileForFetch` (prostá HTTP cesta pod `/gql/system`) |
| smazání souboru | `DELETE /files/{fileId}` | `mutation deleteFile(fileId)` |

API REST při vytvoření úlohy vrátí kód `202 Accepted`, stav úlohy v těle odpovědi a hlavičku `Location`
s adresou `/tasks/{taskId}`. Pokud katalog nebo soubor chybí, REST vrátí kód `404`, GraphQL vrátí chybu nebo `null`. Všechny operace, které vytvářejí úlohu, mají kvůli své asynchronní povaze cesty pod `/catalogs-async/`. Jejich průběh sledujte podle `taskId`. Identifikátor `progressId` používají [operace databázového stroje](../use/api/control-engine.md).

Údaje o archivu dokončené zálohy najdete v `resultFile` (`fileId`, `totalSizeInBytes`, ...). Stáhněte archiv
co nejdřív a pak ho ze serveru smažte. Úložiště exportů odstraňuje staré soubory po překročení velikostního limitu nebo po uplynutí doby uchovávání:

```plain
# zahájení zálohy – 202 Accepted se stavem úlohy
curl -X POST -H 'Content-Type: application/json' -d '{"includingWal": false}' \
  https://localhost:5555/rest/system/catalogs-async/evita/actions/backup
# dotazujte, dokud simplifiedState není FINISHED nebo FAILED (FAILED nese publicExceptionMessage)
curl https://localhost:5555/rest/system/tasks/{taskId}
# stáhněte archiv pojmenovaný v resultFile.fileId
curl -o evita.zip https://localhost:5555/rest/system/files/{fileId}/content
```

Server posílá soubor jako binární stream s hlavičkami `Content-Length` a `Content-Disposition`. Při přerušeném přenosu je počet přijatých bajtů menší než hodnota `Content-Length`. Po každém bloku se časový limit počítá znovu. Server proto ukončí přenos až po pěti minutách bez jediného bloku, i když samotné stahování trvá déle.

### Sledování úlohy

Stav úlohy (`taskType`, `simplifiedState`, `progress`, `resultFile` nebo `resultText`, `publicExceptionMessage`,
...) při selhání obsahuje jen veřejnou chybovou zprávu. Výpis zásobníku server neposílá. `FINISHED` a `FAILED`
jsou koncové stavy. Zrušená úloha skončí jako `FAILED`. Server uchovává dokončenou úlohu pět minut. Později archiv najdete mezi soubory (`GET /files?origin=BackupTask`).

Při odběru změn přes GraphQL nebo WebSocket dostanete nejprve aktuální stav a poté každou další změnu. Server
stav kontroluje jednou za sekundu a odběr ukončí při dosažení koncového stavu. Selhání úlohy pošle jako běžnou zprávu s `publicExceptionMessage`. Pokud je úloha neznámá nebo vypršela doba jejího uchovávání, stream skončí chybou.

Pokud server nemůže odeslat odpověď na požadavek, který vytvořil úlohu, úlohu zruší. Stane se to například při vypršení časového limitu požadavku nebo při výpadku spojení. Operace tak dál nepoběží bez vědomí klienta. Odpověď se může ztratit i po odeslání. V takovém případě úlohu najdete v seznamu úloh.

### Chyby, které stojí za to znát

- Záloha, která překročí velikostní limit úložiště exportů, skončí jako `FAILED`. Zpráva uvede nastavení, v němž je třeba limit zvýšit. Opakování nepomůže, dokud limit nezvýšíte.
- Katalog určený jen pro čtení nelze zálohovat. Stejně jako u gRPC server úlohu nevytvoří a požadavek odmítne. REST vrátí kód `400`, GraphQL chybu.
- Pro obnovu ze souboru zadejte volný název katalogu. Obsazený nebo neplatný název server ihned odmítne.
  Obnovený katalog je ve stavu `INACTIVE` a musíte ho aktivovat (`PATCH /catalogs-async/{name}` s `{"state": "ALIVE"}` nebo
  `activateCatalogWithProgress`).
- Při obnově ze souboru uloženého na serveru se archiv zkopíruje z úložiště exportů až v prvním kroku úlohy. Server tedy na požadavek odpoví ihned i u velkého archivu.

### Nahrávání zálohy od klienta

Velikost těla požadavku omezuje nastavení `api.maxEntitySizeInBytes` (výchozí hodnota je 2 MB). Větší požadavek server odmítne s kódem `413`. Archiv zálohy proto nahrávejte po částech, třeba po 1 MB, postupně za sebou:

```plain
POST /rest/system/catalogs-async/restore-upload?name=evita&totalSizeInBytes=5242880&offset=0
Content-Type: application/octet-stream

<první část>
```

Odpověď obsahuje `fileId` nahrávaného souboru, počet dosud přijatých bajtů (`read`) a stav úlohy obnovy `task`. S každou další částí pošlete stejné hodnoty `name` a `totalSizeInBytes`, identifikátor `fileId` a pozici `offset`, na které část začíná. Obnova se spustí automaticky, jakmile počet přijatých bajtů dosáhne `totalSizeInBytes`.

Díky `offset` můžete část bezpečně odeslat znovu. Server potvrdí už přijatou část, aniž by ji znovu zapsal. Pokud část nenavazuje na přijaté bajty, server ji odmítne s kódem `400` a uvede, kolik bajtů dosud přijal. Pokud znovu pošlete první část (bez `fileId`), zahájíte nové nahrávání. Když server deset minut nepřijme žádnou další část, nahrávání zruší a přijaté části smaže.

### Zálohovací skript

Repozitář obsahuje [`tools/evita-backup.sh`](https://github.com/FgForrest/evitaDB/blob/dev/tools/evita-backup.sh),
který zálohuje všechny katalogy serveru do místního adresáře a obnovuje je přes REST nebo GraphQL. Potřebuje pouze `bash`,
`curl`, `jq`, `dd` a `sha256sum` (nebo `shasum`):

```plain
tools/evita-backup.sh backup|restore --api rest|graphql --url https://localhost:5555 --dir ./backups
  [--catalog <name>]... [--full] [--include-wal]
  [--snapshot <timestamp>] [--on-conflict fail|skip|replace]
  [--cacert <file> | --insecure] [--cert <file> --key <file>]
  [--poll-interval <sekundy>] [--timeout <sekundy>] [--chunk-size <bajty>]
```

- `backup` pro každý běh vytvoří nový adresář `<dir>/<timestamp>/` s jedním archivem `<catalog>.zip` pro každý
  katalog a se souborem `manifest.json`, v němž zaznamenává výsledek, velikost a SHA-256 každého archivu. Neaktivní, nepoužitelné a jen pro čtení dostupné katalogy skript přeskočí. Archiv stáhne jako `<catalog>.zip.part`, po ověření velikosti ho přejmenuje a poté ho smaže ze serveru. Pokud zálohování selže, skript ho zkusí ještě dvakrát, ledaže archiv překročil velikostní limit.
- `restore` obnoví archivy z `<dir>` nebo ze zálohy vybrané pomocí `--snapshot`. Bez `--snapshot` vypíše dostupné zálohy. Pokud běží v terminálu, můžete si jednu vybrat, jinak skript skončí. Skript obnovuje jen archivy, které manifest označuje jako úspěšné, a vždy nejprve ověří jejich velikost a SHA-256. Pokud katalog už existuje, s výchozím nastavením `--on-conflict fail` zůstane beze změny. S volbou `skip` ho skript pouze aktivuje, pokud je neaktivní. S volbou `replace` skript obnoví archiv pod dočasným názvem, obnovený katalog aktivuje a pak jím nahradí existující katalog. Pokud některý krok selže, existující katalog zůstane beze změny. Skript obnovené katalogy aktivuje, takže do stavu `ALIVE` přepne i katalog zálohovaný ve fázi hromadného indexování. Volba `skip` neověřuje, zda existující katalog pochází z této zálohy. Pokud na tom záleží, použijte `replace`.

Pokud operace selže alespoň u jednoho katalogu, skript skončí s nenulovým návratovým kódem.