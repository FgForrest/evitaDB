---
title: Zálohování a obnovení
perex: Zjistěte, jak zálohovat a obnovovat svá data v evitaDB pomocí různých metod, včetně aktuálních snímků, snímků v konkrétním čase a úplných kopií souborového systému.
date: '24.8.2025'
author: Ing. Jan Novotný
translated: 'true'
commit: d5e645018ad5caf4f9e1005b8406b16f7d2bb098
---
evitaDB nabízí několik způsobů zálohování vašich dat a všechny jsou dostupné prostřednictvím gRPC/Java API, evitaLab a [REST a GraphQL systémových API](#zálohování-a-obnova-přes-rest-a-graphql-api). Existují tři hlavní způsoby zálohování dat – PIT (point-in-time) záloha je dostupná pouze tehdy, když je v [konfiguraci](configure.md#konfigurace-úložiště) povolena možnost *time-travel*:

![Možnosti zálohování v evitaLab](../../en/operate/assets/backup-options.png "Možnosti zálohování v evitaLab")

Žádná z těchto možností zálohování nezasahuje do běžného provozu databáze; během vytváření zálohy můžete data nadále číst i zapisovat. Díky architektuře pouze pro přidávání (append-only) může proces zálohování běžet bezpečně bez blokování jakýchkoli operací. Mějte však na paměti, že vytváření zálohy může mít určitý dopad na výkon.

Ať už si vyberete jakoukoli možnost, záloha se musí vejít do exportního úložiště, jehož celková velikost je omezena nastavením `sizeLimitBytes` v [konfiguraci souborového systému](configure.md#konfigurace-exportu-do-souborového-systému) nebo [S3](configure.md#konfigurace-exportu-do-s3). Konečná velikost zálohy závisí na tom, jak dobře se data komprimují, takže ji nelze předem určit. Záloha, která by překročila limit, se zastaví ihned po jeho překročení: neuchová nic a úloha skončí chybou, která pojmenuje nastavení, které je třeba navýšit. Navýšte limit a restartujte server před dalším pokusem. Mějte na paměti, že úložiště odstraňuje své nejstarší soubory, kdykoli celková velikost překročí limit, takže velká záloha může vytlačit starší exporty. U backendu souborového systému k tomu může dojít i během zápisu zálohy, i když je nakonec odmítnuta.

<Note type="info">

Pokud potřebujete vědět více o architektuře úložiště a interních principech, na kterých jsou tyto možnosti zálohování založeny, podívejte se do [dokumentace modelu úložiště](../deep-dive/storage-model.md#zálohování-a-obnovení).

</Note>

## Aktuální snímek

Aktuální snímek obsahuje kopii aktuálních dat a volitelně obsah transakčního logu (WAL), pokud si tuto možnost při vytváření zálohy vyžádáte. Obsah transakčního logu je zkopírován celý a může obsahovat operace, které jsou již ve snímku zohledněny, i operace, které ještě nebyly aplikovány. Při obnově dat z takové zálohy je nejprve obnoven snímek a poté jsou všechny nezpracované operace z transakčního logu aplikovány v pořadí, v jakém byly původně provedeny. Tímto způsobem můžete obnovit databázi do přesného stavu, v jakém byla v okamžiku vytvoření zálohy. Pokud do zálohy nezahrnete transakční log, databáze bude obnovena do stavu v době vytvoření snímku, ale může chybět některé nezpracované aktualizace. Výhodou tohoto přístupu je, že záloha snímku bez WAL je nejmenší možná záloha, kterou můžete vytvořit.

## Snímek v čase (point-in-time snapshot)

Snímek v čase (PIT snapshot) je speciální typ zálohy, kterou lze vytvořit pouze tehdy, když je v [konfiguraci](configure.md#konfigurace-úložiště) povolena možnost *time-travel*. Tento typ zálohy obsahuje kopii databáze v konkrétním okamžiku v minulosti. Při vytváření takové zálohy určíte přesné časové razítko, které chcete zálohovat. Systém pak vytvoří snímek databáze tak, jak v daném okamžiku vypadala. To je zvláště užitečné, když potřebujete obnovit databázi do konkrétního historického stavu, například po nechtěném smazání nebo poškození dat.

Pro vytváření PIT snímků existuje omezené časové okno v minulosti. Toto okno je omezeno dvěma nezávislými limity a ten, který je dosažen jako první, určuje, jak daleko do minulosti můžete jít.

Prvním je retenční období transakčního logu, které je konfigurováno v [konfiguraci transakcí](configure.md#konfigurace-transakcí) pomocí parametrů *walFileSizeBytes* a *walFileCountKept*. Databáze uchovává všechna historická data pro všechny potvrzené transakce, které jsou stále přítomny v souborech transakčního logu (WAL). Když je WAL soubor smazán, jsou s ním smazány i všechny soubory s historickými daty, na které tento WAL soubor odkazuje.

Druhým je *timeTravelSizeLimitBytes* v [konfiguraci úložiště](configure.md#konfigurace-úložiště), který omezuje, kolik místa na disku může uchovávaná historie zabírat nad rámec aktivní datové sady (výchozí je 1 GB). Když uchovávaná historie tento limit překročí, nejstarší historická data jsou odstraněna, dokud se opět nevejdou. Oba limity počítají různé věci a neexistuje mezi nimi pevný vztah: rotace WAL je řízena přidávanými bajty mutací, zatímco velikostní limit je řízen kopiemi datových souborů, které <a href="../deep-dive/storage-model.md#cleaning-up-the-clutter">kompaktace</a> zanechává. Katalog, který často kompaktní, může tedy vyčerpat svůj velikostní rozpočet mnohem dříve, než se jeho WAL soubory protočí.

Pokud se pokusíte vytvořit PIT snímek pro časové razítko starší, než je nejstarší uchovávaná historická data, operace selže. Úpravou těchto konfiguračních parametrů můžete ovlivnit, jak daleko do minulosti lze PIT snímky vytvářet. Toto období je silně závislé na aktivitě databáze – čím více aktualizací provádíte, tím více historických dat se generuje a tím rychleji se WAL soubory rotují a velikostní rozpočet spotřebovává.

<Note type="info">

Do PIT snímku můžete také zahrnout soubory transakčního logu (WAL), ale toto je určeno pouze pro ladicí účely. Při obnově z PIT snímku, který obsahuje WAL soubory, je databáze obnovena do zadaného okamžiku a poté jsou aplikovány všechny operace z přiložených WAL souborů, které byly provedeny po tomto okamžiku. Skončíte tedy se současným stavem databáze, stejně jako při obnově aktuálního snímku, který obsahuje WAL soubory.

</Note>

## Úplná kopie souborového systému

Úplná kopie souborového systému je nejjednodušší způsob zálohování databáze. Zkopíruje a zkomprimuje celý adresář úložiště katalogu, přičemž soubory jsou zpracovány ve správném pořadí. Může být poměrně velká, ale obsahuje všechna data včetně historických dat. Při obnově z takové zálohy je databáze obnovena do přesného stavu, v jakém byla v okamžiku vytvoření zálohy. Z databáze obnovené tímto způsobem můžete stále provádět PIT zálohy, protože všechna historická data jsou stále přítomna.

## Obnova katalogu do předchozí verze

Katalog, který je v provozu, lze jedinou operací vrátit do stavu, v jakém byl v dřívější verzi – právě to dělá akce *Restore to this version* v evitaLab. Zadáte název katalogu, verzi (nebo okamžik), do kterého jej chcete vrátit, a volitelně katalog, pod kterým má být výsledek zpřístupněn; vše ostatní je provedeno za vás:

1. je vytvořen snímek v čase požadované verze,
2. snímek je obnoven do dočasného katalogu,
3. dočasný katalog je načten a jsou vytvořeny jeho indexy,
4. dočasný katalog zaujme místo cílového katalogu.

Pouze poslední krok je viditelný vašim klientům a jedná se o výměnu ukazatele, která trvá zanedbatelně dlouho bez ohledu na velikost katalogu. Vše před tím probíhá vedle běžícího katalogu, který po celou dobu odpovídá na dotazy a přijímá zápisy. Relace otevřené přes výměnu jsou uzavřeny a musí být znovu otevřeny; rozpracovaný dotaz je vždy dokončen.

Celá operace je sledována jako jedna úloha na pozadí, takže uživatelské rozhraní může zobrazovat její průběh a oznámit, kdy je katalog připraven.

<Note type="warning">

**Tato operace ničí data a žádná z nich nelze následně obnovit.**

- Katalog, který je nahrazován, je **odstraněn spolu s celou svou historií**. Vytvořte si nejprve [úplnou kopii souborového systému](#úplná-kopie-souborového-systému), pokud byste se k tomuto stavu chtěli vrátit.
- Obnovený katalog **neobsahuje žádný transakční log**. Jeho historie začíná v okamžiku obnovení, takže jej nelze vrátit do starší verze. Log je záměrně vyloučen: obnova, která by jej zahrnovala, by log přehrála vpřed a skončila by ve stavu, který se snažíte opustit.
- Zápisy potvrzené v nahrazovaném katalogu po vybrané verzi jsou s ním odstraněny. To zahrnuje i zápisy potvrzené během běhu operace, protože katalog je přijímá až do výměny.

</Note>

Jak daleko zpět můžete jít, je omezeno uchovávanou historií, stejně jako u [snímku v čase](#snímek-v-čase-point-in-time-snapshot): požadavek na verzi, která již není uchována, selže ihned, ještě před zahájením jakékoli práce. Požadavek bez uvedení verze zkopíruje katalog v jeho aktuálním stavu, což nevyžaduje uchovávanou historii a je způsobem, jak si pořídit obrannou kopii katalogu pod jiným názvem.

Pokud zadáte cílový katalog odlišný od zdroje, zdroj zůstane nedotčen a obnovený stav bude pod tímto názvem – nahradí katalog, který jej drží, nebo jej vytvoří, pokud je název volný. Který katalog má být nahrazen, se rozhodne při spuštění operace a operace se tohoto rozhodnutí drží: pokud je cíl odstraněn, nahrazen jiným katalogem, nebo – pokud byl volný – obsazen jiným během obnovy, obnova selže místo toho, aby publikovala nad katalog, na který nebyla zaměřena.

Pokud operace selže nebo je zrušena před finální výměnou, katalog, který měl být nahrazen, zůstane přesně takový, jaký byl, a mezitím dokončený snímek zůstane mezi soubory dostupnými ke stažení, takže obnovení lze zopakovat ručně. Zrušení je zaznamenáno pouze na hranicích mezi kroky, takže zrušení, které dorazí po zahájení výměny, ji nezastaví – výměna se dokončí a katalog je nahrazen bez ohledu na to. Operace, která dospěje k výměně, snímek uvolní; snímek, který nelze odstranit, je zaznamenán v logu místo selhání operace, takže může občas přežít i úspěšný běh.

Selhání *uvnitř* samotné výměny je jediný případ, kdy výměnu nelze vzít zpět. Po určitém bodě je úložiště obnoveného katalogu již přejmenováno, zatímco engine ještě nezaznamenal výměnu, a není cesty zpět ani k jednomu koncovému stavu. Katalog, který jste nahrazovali, si ponechá svůj původní obsah a obnovená kopie je odstraněna místo publikování – je označena jako poškozená pod dočasným názvem a poté odstraněna. Restartování serveru ji neobnoví, protože obnovená data jsou vyhledávána podle názvu a ten se nikdy nezměnil. V tomto případě je snímek zachován, takže obnovení lze zopakovat z něj.

Dočasný katalog je pojmenován podle katalogu, který je obnovován, následovaného `_restore_` a osmi hexadecimálními znaky — například `myCatalog_restore_3f7a1c02`. Je vytvářen a odstraňován samotnou operací, s jednou výjimkou: **pokud je server zastaven nebo havaruje během probíhající obnovy, dočasný katalog přežije restart** a objeví se v seznamu katalogů jako každý jiný. Je bezpečné jej smazat. Havárie může kromě něj zanechat ještě jeden artefakt – kopii snímku v pracovním adresáři, pojmenovanou podle id souboru snímku – i tu je bezpečné smazat; čisté zastavení, zrušení a běžné selhání tento soubor odstraní za vás. Velikost snímku stojí za zvážení před zahájením, protože snímek je zapisován do exportního úložiště, které je [velikostně omezené](configure.md#konfigurace-exportu-do-souborového-systému). Snímek, který se nevejde, zastaví obnovu ještě před rozbalením, s chybou pojmenovávající nastavení, které je třeba navýšit, a katalog, který měl být nahrazen, zůstává nedotčen.

## Zálohování a obnova přes REST a GraphQL API

Systémová API REST (`/rest/system`) a GraphQL (`/gql/system`) zpřístupňují stejné operace jako gRPC API, takže
zálohy lze skriptovat pouze pomocí `curl`. Každé zálohování a obnova běží na serveru jako úloha na pozadí
(*task*): požadavek pouze ověří vstup, vytvoří úlohu a ihned vrátí její stav. Dále sledujete
úlohu až do jejího ukončení – buď jejím opakovaným dotazováním, nebo přihlášením k odběru jejích změn.

<Note type="warning">

Systémové API vydává kompletní kopie vašich dat a přijímá data, která nahrazují celé katalogy. Chraňte přístup k němu
stejně jako chráníte gRPC API – síťovými pravidly nebo mTLS. Pro stahování záloh neexistuje samostatný přepínač.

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

REST odpovídá na operace, které vytvářejí úlohu, kódem `202 Accepted`, stavem úlohy v těle a
hlavičkou `Location` ukazující na `/tasks/{taskId}`. Chybějící katalog nebo soubor je odpovězen kódem `404`; GraphQL vrací chybu nebo `null`. Všechny žijí pod `/catalogs-async/`, protože jsou asynchronní, ale sledují se podle svého `taskId` – ne podle `progressId`, který vracejí [engine operace](../use/api/control-engine.md).

Dokončená zálohovací úloha nese archiv v `resultFile` (`fileId`, `totalSizeInBytes`, ...). Stáhněte jej co nejdříve,
protože exportní úložiště odstraňuje staré soubory, jakmile překročí svůj velikostní limit nebo retenční období, a poté jej ze serveru smažte:

```plain
# zahájení zálohy – 202 Accepted se stavem úlohy
curl -X POST -H 'Content-Type: application/json' -d '{"includingWal": false}' \
  https://localhost:5555/rest/system/catalogs-async/evita/actions/backup
# dotazujte, dokud simplifiedState není FINISHED nebo FAILED (FAILED nese publicExceptionMessage)
curl https://localhost:5555/rest/system/tasks/{taskId}
# stáhněte archiv pojmenovaný v resultFile.fileId
curl -o evita.zip https://localhost:5555/rest/system/files/{fileId}/content
```

Stahování je prostý binární stream s `Content-Length` a `Content-Disposition`; přerušený přenos poznáte podle toho, že přijatá délka nedosáhne `Content-Length`. Pomalé, ale postupující stahování nikdy nevyprší – časový limit požadavku se obnovuje po každém bloku a pouze přenos, který 5 minut nepostupuje, je opuštěn.

### Sledování úlohy

Stav úlohy (`taskType`, `simplifiedState`, `progress`, `resultFile` nebo `resultText`, `publicExceptionMessage`,
...) nikdy neobsahuje stack trace selhání, pouze jeho veřejnou zprávu. `FINISHED` a `FAILED` jsou koncové stavy;
zrušená úloha skončí jako `FAILED`. Dokončená úloha je na serveru uchovávána 5 minut – pokud se podíváte později, najděte archiv mezi soubory (`GET /files?origin=BackupTask`).

Subscription (nebo WebSocket) doručí nejprve aktuální stav, poté každou změnu – kontrolováno jednou za sekundu –
a končí po dosažení koncového stavu. Selhání je běžná zpráva s `publicExceptionMessage`, nikoli chyba; neznámá nebo expirovaná úloha ukončí stream chybou.

Pokud nelze doručit odpověď na požadavek, který vytvořil úlohu – požadavek vypršel nebo spojení spadlo – úloha je zrušena, takže klient, který viděl selhání požadavku, nikdy nenechá běžet operaci, o které nic neví. Odpověď se může ztratit i po jejím odeslání; takovou úlohu najdete v seznamu úloh.

### Chyby, které stojí za to znát

- Záloha, která překročí velikostní limit exportního úložiště, skončí jako `FAILED` se zprávou pojmenovávající nastavení, které je třeba navýšit. Opakování nepomůže, dokud limit nezvýšíte.
- Katalog pouze pro čtení nelze zálohovat – požadavek je odmítnut s kódem `400` (chyba v GraphQL), stejně jako v gRPC, a žádná úloha není vytvořena.
- Obnova vyžaduje název, který žádný katalog nepoužívá; obsazený nebo neplatný název je ihned odmítnut. Obnovený katalog je
  `INACTIVE` a musí být aktivován (`PATCH /catalogs-async/{name}` s `{"state": "ALIVE"}`, nebo
  `activateCatalogWithProgress`).
- Obnova ze souboru uloženého na serveru zkopíruje archiv z exportního úložiště jako první fázi obnovovací úlohy, takže požadavek se vrací ihned i pro velký archiv.

### Nahrávání zálohy od klienta

Těla požadavků jsou omezena nastavením `api.maxEntitySizeInBytes` (výchozí 2 MB; větší požadavek je odmítnut s kódem `413`), takže zálohový archiv se nahrává po částech – např. po 1 MB, posílaných jeden za druhým:

```plain
POST /rest/system/catalogs-async/restore-upload?name=evita&totalSizeInBytes=5242880&offset=0
Content-Type: application/octet-stream

<první část>
```

Odpověď obsahuje `fileId` nahrávky, počet dosud přijatých bajtů (`read`) a stav obnovovací `task`. Každá další část nese stejné `name` a `totalSizeInBytes`, `fileId` a `offset`, na kterém začíná. Obnova začne sama, jakmile přijaté bajty dosáhnou `totalSizeInBytes`.

`offset` umožňuje bezpečně opakovat část: část, kterou server již přijal, je potvrzena bez opětovného zápisu, a část, která nenavazuje na přijaté bajty, je odmítnuta s kódem `400` a sdělením, kolik bajtů server má. Opakovaná první část (bez `fileId`) zahájí novou nahrávku; nahrávka, která neobdrží žádnou část po dobu 10 minut, je zrušena spolu se svými daty.

### Zálohovací skript

Repozitář obsahuje [`tools/evita-backup.sh`](https://github.com/FgForrest/evitaDB/blob/dev/tools/evita-backup.sh),
který zálohuje všechny katalogy serveru do lokální složky a obnovuje je pomocí libovolného API. Potřebuje pouze `bash`,
`curl`, `jq`, `dd` a `sha256sum` (nebo `shasum`):

```plain
tools/evita-backup.sh backup|restore --api rest|graphql --url https://localhost:5555 --dir ./backups
  [--catalog <name>]... [--full] [--include-wal]
  [--snapshot <timestamp>] [--on-conflict fail|skip|replace]
  [--cacert <file> | --insecure] [--cert <file> --key <file>]
  [--poll-interval <sekundy>] [--timeout <sekundy>] [--chunk-size <bajty>]
```

- `backup` zapisuje každý běh do nové složky `<dir>/<timestamp>/` s jedním `<catalog>.zip` na katalog a
  `manifest.json` zaznamenávající výsledek, velikost a SHA-256 každého archivu. Neaktivní, nepoužitelné a pouze pro čtení katalogy jsou přeskočeny. Archiv je stažen jako `<catalog>.zip.part` a přejmenován až po ověření velikosti, a poté je ze serveru smazán. Selhaná záloha je opakována dvakrát, kromě případů překročení velikostního limitu.
- `restore` obnovuje archivy z `<dir>`, nebo ze zálohy vybrané pomocí `--snapshot`. Bez `--snapshot` vypíše dostupné zálohy a skončí – nikdy žádnou nevybere sám, pokud neběží v terminálu a nevyberete ji. Obnovují se pouze archivy, které manifest označuje jako úspěšné, po ověření jejich velikosti a SHA-256. Katalog, který již existuje, zůstane beze změny s `--on-conflict fail` (výchozí), je pouze aktivován, pokud je neaktivní, s `skip`, a nahrazen s `replace`: archiv je obnoven pod dočasným názvem, aktivován a poté vyměněn za existující katalog, který zůstane nedotčen, pokud cokoli selže. Obnovené katalogy jsou aktivovány – katalog, který byl zálohován během zahřívání, je také přepnut na `ALIVE`. Pozor, `skip` neověřuje, že existující katalog pochází z této zálohy; pokud na tom záleží, použijte `replace`.

Skript končí nenulovým kódem, pokud jakýkoli katalog selhal.