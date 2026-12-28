---
title: Transakce
perex: Transakce jsou základní součástí databázového systému. Zajišťují, že databáze zůstává v konzistentním stavu i v případě selhání nebo souběžného přístupu více uživatelů. V tomto článku se budeme zabývat konceptem transakcí, jejich vlastnostmi a způsobem, jakým jsou implementovány v evitaDB.
date: '27.11.2026'
author: Jan Novotný
translated: 'true'
commit: '17883166f98d0a6b4c9220ac56f6e562260038c3'
---
Pokud znáte úrovně izolace databázových transakcí, můžete tento úvod přeskočit. Popisuje [snapshot isolation](https://en.wikipedia.org/wiki/Snapshot_isolation), jedinou úroveň izolace, kterou evitaDB podporuje.

Změny provedené v otevřené transakci vidí jen tato transakce. Při víceverzovém řízení souběžnosti se tomu říká „snapshot isolation“. Každá relace se chová, jako by měla úplnou kopii databáze ve stavu z okamžiku otevření. Relace pouze pro čtení transakci neotevírá a po celou dobu čte verzi katalogu, která platila při jejím otevření. Relace pro čtení i zápis otevře transakci při svém vzniku a potvrdí ji při uzavření (viz [práce s relacemi a transakcemi](../use/api/write-data.md#relace--transakce)). Změny uvidí relace otevřené poté, co commit dosáhne [kroku 4](#4-propagace-nové-verze-katalogu). Podle výchozí [politiky řešení konfliktů](#úrovně-řešení-konfliktů) evitaDB vrátí zpět transakci, která se pokusí jako druhá potvrdit souběžnou změnu stejné entity. Tato úroveň izolace však nezabrání konfliktům mezi čtením a zápisem, známým jako write skew. Představte si, že transakce A přečte záznam X, přičte k hodnotě 1 a výsledek uloží do Y. Souběžně transakce B přečte Y, odečte od hodnoty 1 a výsledek uloží do X. Obě transakce lze potvrdit bez konfliktu. Pro bankovní systémy evitaDB nedoporučujeme. Pro většinu ostatních případů použití tato úroveň izolace stačí.

## Atomicita jednotlivých mutací entit

Snapshot isolation určuje, jak je transakce oddělená od ostatních. V rámci jedné transakce
evitaDB navíc zaručuje, že **každý běžný zápis entity je atomický sám o sobě**. Volání `upsertEntity` nebo
`deleteEntity` se buď provede celé včetně všech změn indexů (atributy, reference, fasety, ceny, umístění v hierarchii,
reflektované reference), nebo vůbec.

Mutace entity může selhat uprostřed zápisu, například když po zápisu některých položek indexu narazí na omezení
unikátnosti nebo jiné pravidlo konzistence. evitaDB v takovém případě vrátí jen dílčí změny této entity. Klient může výjimku zachytit, pokračovat v zápisech v téže transakci a nakonec ji potvrdit. Entity zapsané před chybou zůstávají platné a v indexu nezůstanou žádné neúplné změny, například faseta bez odpovídající entity nebo fantomová cena.

Zápis entity může také automaticky vytvořit kolekci nebo implicitně upravit její schéma. Pokud tato změna schématu
selže, může už být možné transakci jen vrátit zpět, včetně entit zapsaných před chybou. Volání vyhodí výjimku.
Pokud pak `isRollbackOnly()` vrátí `true`, uzavření relace vrátí všechny změny transakce zpět
a vyhodí `RollbackException` s příčinou chyby. Klient pak musí celou transakci zopakovat v nové relaci.
Při běžné chybě během mutace entity se dál vracejí jen změny této entity.

Tato záruka se vztahuje na jednotlivé entity, zatímco [atomicita transakce](#atomické-transakce) na celou transakci. Platí i bez otevřené transakce, například při hromadném indexování ve fázi WARM-UP (viz [Hromadné vs. inkrementální indexování](bulk-vs-incremental-indexing.md#atomicita-jednotlivých-zápisů)).

## Životní cyklus transakce

Nejprve si popíšeme potvrzení transakce a potom ukážeme, jak oddělujeme změny v souběžných, dosud nepotvrzených transakcích. Potvrzení probíhá v několika krocích. Změny bezpečně zapíšeme do databáze a čtenářům je zpřístupníme, až se promítnou do všech indexů:

1. řešení konfliktů paralelních transakcí
2. zápis transakce do write-ahead logu (WAL)
3. zpracování obsahu WAL a vytvoření nové verze katalogu
   - přehrání mutací do indexů a zápis změněných datových záznamů a stránek indexu do datových souborů
   - kompakce datových souborů, pokud je to nutné ([podrobněji popsáno zde](storage-model.md#kompakce-datových-souborů))
4. nahrazení aktuální verze katalogu novou verzí
5. checkpoint, tedy synchronizace datových souborů s diskem a zveřejnění nového zaváděcího záznamu, který na ně odkazuje

V budoucím [clusterovém nasazení](#horizontální-škálování) přibude šestý krok, který přenese změny na uzly pro čtení.

Nastavením chování commitu v relaci klient určí, do kterého kroku bude čekat na odpověď. S `WAIT_FOR_CONFLICT_RESOLUTION` se volání vrátí po kroku 1, s `WAIT_FOR_WAL_PERSISTENCE` po trvalém uložení transakce v kroku 2 a s `WAIT_FOR_CHANGES_VISIBLE` (výchozí) po zpřístupnění změn nově otevřeným relacím v kroku 4. Krok 5 běží samostatně a žádný commit na něj nečeká.

V následujících sekcích popíšeme každý z těchto kroků podrobně.

### 1. Řešení konfliktů

Zpracovatel transakcí nejprve ověří, že se změny ze souběžných transakcí vzájemně nevylučují. Každá transakce zná verzi databáze (`catalogVersion`), nad kterou začala pracovat, tedy *verzi snapshotu*. Při potvrzení dostane novou `catalogVersion`, tedy *verzi commitu*, do níž se její změny promítnou. Číslo verze katalogu roste s každou transakcí o jedna.

Tyto dvě verze určují, které dvojice transakcí mohou být v konfliktu. Transakce na sebe **navazují**, pokud je verze snapshotu pozdější transakce alespoň tak vysoká jako verze commitu dřívější transakce. Pozdější transakce už vidí změny z dřívější, takže mezi nimi konflikt nevznikne. Transakce jsou **souběžné**, pokud je verze commitu dřívější transakce vyšší než verze snapshotu pozdější transakce. Pozdější transakce pak změny z té dřívější ve svém snapshotu nevidí. Při řešení konfliktů proto evitaDB prochází změny od verze následující po snapshotu potvrzované transakce až po poslední verzi zapsanou do WAL. Zahrne i trvale zapsané transakce, které v aktuálním pohledu ještě nejsou vidět. Každá mutace vytváří klíč konfliktu, který evitaDB porovná s klíči transakcí potvrzených v tomto rozmezí. Klíče eviduje pod verzí commitu příslušné transakce. Při konfliktu vyhodí výjimku a změny právě potvrzované transakce vrátí zpět. Vždy vyhrává transakce, kterou potvrzuje jako první.

Změny schématu kontroluje evitaDB stejným způsobem. Dvě souběžné transakce jsou v konfliktu, když mění schéma stejné
kolekce, když zavádějí názvy kolekcí, které se vzájemně vylučují, nebo když jedna z nich závisí na schématu kolekce,
které druhá mění, například když přidává referenci na kolekci, kterou druhá odstraňuje.

<Note type="info">

Klíče konfliktů z nedávno potvrzených transakcí uchovává evitaDB v kruhovém bufferu s nastavitelnou velikostí. Pokud se potvrzuje transakce nad tak starým snapshotem, že potřebné klíče už v bufferu nejsou (například při velmi dlouhé relaci a vysoké zátěži zápisem), evitaDB přečte klíče z chybějícího období přímo z WAL. Kontrola tak proběhne i v tomto případě.

</Note>

Horní mez kardinality reflektované reference i reference, kterou zrcadlí, platí při každé politice řešení konfliktů. Pokud značka může mít jen jeden produkt a dvě souběžné transakce ji přiřadí různým produktům, jsou v konfliktu a evitaDB odmítne tu, která se potvrdí později. Reflektovaná reference, která kardinalitu dědí, nemá vlastní limit. Při přesunu entity mezi rozsahy evitaDB ověřuje limit jen v transakci, která přesun provádí.

#### Úrovně řešení konfliktů

Politika řešení konfliktů má dvě části. Povinný **základní rozsah** určuje, na jaké úrovni jsou dva zápisy v konfliktu. Volitelná **upřesnění** zužují rozsah `ENTITY` na jednotlivé části entity.

Pro základní rozsah můžete vybrat právě jednu hodnotu:

| Základní rozsah | Dvě transakce jsou v konfliktu, když obě mění… |
|---|---|
| `NONE` | nikdy — konfliktní změny jsou povoleny (vítězí poslední zápis) |
| `CATALOG` | stejný katalog (jakákoli změna jakékoli entity je v konfliktu) |
| `COLLECTION` | stejnou kolekci entit |
| `ENTITY` | stejnou entitu (výchozí) |

Rozsah `ENTITY` můžete upřesnit tak, aby kolidovaly jen zápisy do *stejné části* entity. S každým upřesněním klesá počet rollbacků, za cenu možnosti určité anomálie typu write skew:

| Upřesnění | Konflikt při změně stejné části entity |
|---|---|
| `ENTITY_ATTRIBUTE` | atribut entity |
| `ASSOCIATED_DATA` | asociovaná data entity |
| `PRICE` | cenu entity |
| `HIERARCHY` | umístění entity v hierarchii |
| `REFERENCE` | referenci entity |
| `REFERENCE_ATTRIBUTE` | atribut reference entity |

Upřesnění mají smysl jen v rozsahu `ENTITY`. Zámek `CATALOG` nebo `COLLECTION` už zahrnuje každý užší rozsah.

#### Kde se politika nastavuje a jak ji evitaDB vybírá

Pro každý zápis evitaDB postupně odpovídá na dvě otázky:

1. **Které nastavení `ConflictResolution` platí pro tento typ entity?** Stačí zjistit jednou pro každý typ entity.
2. **Jaký klíč konfliktu odpovídá podle této politiky *tomuto poli*?** Určuje se pro každou zapisovanou položku.

V prvním kroku evitaDB vybere *politiku*. Ve druhém podle ní vytvoří *klíče* a jejich porovnáním zjistí konflikty.

##### Krok 1 – výběr nejkonkrétnější politiky

Politiku určuje **schéma**. Souběžné transakce, které mění stejný typ entity, tak vždy použijí stejnou politiku a mohou vytvořit shodné klíče při zápisu i při přepočtu. evitaDB prochází tato tři místa v uvedeném pořadí a použije **první**, kde najde `ConflictResolution`:

1. **Schéma entity** — volitelný `ConflictResolution` na kolekci entit.
2. **Schéma katalogu** — volitelný `ConflictResolution` na katalogu.
3. **Výchozí nastavení databázového stroje** – položka `conflictPolicy` v [konfiguraci transakcí](#nastavení-řešení-konfliktů) (`ENTITY` ve výchozím stavu).

První nalezené nastavení `ConflictResolution` platí jako celek, včetně základního rozsahu i upřesnění. Položky z nižších úrovní se nepřebírají. `ConflictResolution` obsahuje základní rozsah (`NONE` / `CATALOG` / `COLLECTION` / `ENTITY`) a u rozsahu `ENTITY` může obsahovat i upřesnění, například `ENTITY_ATTRIBUTE`.

<Note type="question">

<NoteTitle toggles="true">

##### Co v praxi znamenají jednotlivé rozsahy?
</NoteTitle>

Základní rozsah určuje, které souběžné zápisy mohou být v konfliktu. Možnosti jsou seřazené od nejširší po nejužší:

- **`CATALOG`** – Dvě transakce, které v katalogu cokoli změní, jsou v konfliktu i při změnách nesouvisejících entit v různých kolekcích. Pokud transakce A přidá `Brand` a transakce B ze stejné verze katalogu upraví cenu entity `Product`, evitaDB jednu z nich vrátí zpět. Z jedné verze katalogu tak může uspět nejvýše jedna zapisující transakce. Tento rozsah použijte, jen když zápis potřebuje plně konzistentní, neměnný snapshot *celého* katalogu, například při hromadném importu nebo plošném přecenění. Tato záruka snižuje propustnost.

- **`COLLECTION`** – Dvě transakce jsou v konfliktu, jen když obě mění entity *stejného typu*. Dva zápisy do `Product` kolidují i u různých produktů (například č. 42 a č. 99). Zápis do `Product` a souběžný zápis do `Category` mohou oba uspět. Tento rozsah chrání pravidla platná pro celý typ entity před anomálií write skew, která může nastat při změnách *různých* entit. Příklad takového pravidla je „nejvýše jeden `Product` může být označen jako hlavní produkt ve výloze“. Pokud každá transakce označí jiný produkt, s rozsahem `ENTITY` uspějí obě a ve výloze budou dva hlavní produkty. S rozsahem `COLLECTION` se zápisy do `Product` střetnou a evitaDB jeden vrátí zpět. Rozsah serializuje i zápisy do produktů v nesouvisejících kategoriích. Použijte ho proto jen pro pravidlo, které nelze spojit s jedinou entitou. Pravidlo „právě jeden výchozí produkt na kategorii“ například patří **kategorii**. Uložte tedy `defaultProductId` na `Category`. Oba zápisy pak zasáhnou stejnou entitu a postačí levnější rozsah `ENTITY`. Rozsah pro skupinu entit se stejnou hodnotou atributu mezi `ENTITY` a `COLLECTION` evitaDB nemá.

- **`ENTITY`** (výchozí) – Dvě transakce jsou v konfliktu, jen když mění *stejnou* entitu (shoduje se typ **i** primární klíč). Souběžné změny dvou různých produktů tak nekolidují. Tento rozsah vyhovuje většině případů a jako jediný ho lze dále zúžit upřesněním (viz [krok 2](#krok-2--určení-klíče-pro-každé-zapisované-pole)).

- **`NONE`** – Souběžné zápisy nekolidují. Bez upozornění platí poslední potvrzená změna (viz varování na konci).

Každý širší rozsah zahrnuje užší. Klíč `CATALOG` zahrnuje všechny klíče `COLLECTION`, `ENTITY` i klíče pro jednotlivé části entit v katalogu. Klíč `COLLECTION` zahrnuje všechny klíče entit v dané kolekci. Podrobnosti popisuje [část o hierarchii klíčů](#konflikty-mezi-klíči-širšího-a-užšího-rozsahu).

</Note>

##### Krok 2 – určení klíče pro každé zapisované pole

Jakmile evitaDB zná politiku entity, určí klíč konfliktu pro každé zapisované pole:

- V rozsahu `NONE`, `CATALOG` nebo `COLLECTION` rozhoduje základní rozsah. Pro `NONE` nevznikne žádný klíč, v ostatních dvou případech vznikne jeden klíč za katalog nebo kolekci. **Nastavení jednotlivých položek zde nemá vliv.**
- V rozsahu `ENTITY` použije každé pole buď vlastní klíč, nebo klíč celé entity. Rozhoduje:
  - **nastavení `ConflictResolutionOverride`** daného pole (`INHERITED` / `GRANULAR` / `ENTITY`) ve schématu atributu, asociovaných dat nebo reference, případně
  - **upřesnění** v politice entity, pokud pole nastavení dědí (například zda politika obsahuje `ENTITY_ATTRIBUTE`).

  S `GRANULAR` dostane pole vlastní klíč. S `ENTITY` použije klíč celé entity a s výchozím `INHERITED` se řídí upřesněními politiky entity. Nastavení jednotlivých položek má vliv jen v rozsahu `ENTITY`. Nastavíte-li tedy `GRANULAR` na poli entity s politikou `NONE`, nic se nezmění. Detekci znovu zapnete změnou základního rozsahu.

<Note type="question">

<NoteTitle toggles="true">

##### Jak zjišťovat konflikty jen při úpravách stejného atributu?
</NoteTitle>

Představte si, že dva lidé současně upravují tentýž `Product`. Jeden mění `quantity`, druhý `name`. Obě změny se mají uložit, ale při souběžné úpravě **stejného** atributu má nastat konflikt, aby se například neztratila aktualizace stavu zásob. Ve schématu entity k tomu nastavte upřesnění `ENTITY_ATTRIBUTE`:

```java
session.defineEntitySchema("Product")
	.withConflictResolution(
		new ConflictResolution(
			ConflictPolicy.ENTITY,
			EnumSet.of(GranularConflictPolicy.ENTITY_ATTRIBUTE)
		)
	)
	.withAttribute("quantity", Integer.class)
	.withAttribute("name", String.class)
	.updateVia(session);
```

Každý zápis atributu pak dostane klíč pro *daný atribut* (`quantity of Product #42`). Dva takové zápisy jsou v konfliktu, jen když se jejich klíče shodují:

| Transakce A zapisuje | Transakce B zapisuje | Konflikt? | Proč |
|---|---|---|---|
| `quantity` of #42 | `quantity` of #42 | **ano** | shodný klíč — `quantity of Product #42` |
| `quantity` of #42 | `name` of #42 | ne | různé klíče — nezávislé části stejné entity |
| `name` of #42 | `name` of #42 | **ano** | shodný klíč — `name of Product #42` |
| `quantity` of #42 | `quantity` of #99 | ne | jiná entita |

Různé atributy jsou při tomto nastavení nezávislé. Dvě souběžné změny stejného atributu `name` ale dál kolidují (řádek 3). Pravidlo „vítězí poslední zápis“ záměrně nelze nastavit pro jednotlivý atribut. Nejužší dostupné pravidlo zjišťuje konflikt pouze při zápisu do stejného atributu a platí stejně pro všechny atributy. Úplné vypnutí detekce vyžaduje nastavit základní rozsah na `NONE`, což ji vypne pro celou entitu (viz varování níže).

Pokud upřesnění `ENTITY_ATTRIBUTE` odeberete a ponecháte jen `new ConflictResolution(ConflictPolicy.ENTITY)`, každý zápis atributu opět použije klíč celé entity. Konflikt pak nastane i ve druhém řádku.

</Note>

<Note type="question">

<NoteTitle toggles="true">

##### Jak zúžit detekci konfliktů jen u jednoho pole entity?
</NoteTitle>

Předchozí schéma zapíná detekci po jednotlivých atributech pro celý typ `Product`. Pokud chcete zúžit detekci jen u jednoho často upravovaného pole, například když několik lidí nezávisle mění `description`, nastavte pro toto pole `ConflictResolutionOverride`. Na ostatních polích se dál použije klíč celé entity:

```java
session.defineEntitySchema("Product")
	// entita jako celek zůstává na úrovni kolize celé entity…
	.withConflictResolution(new ConflictResolution(ConflictPolicy.ENTITY))
	.withAttribute(
		"description", String.class,
		// …kromě tohoto pole, které má vlastní klíč na úrovni atributu
		whichIs -> whichIs.withConflictResolutionOverride(ConflictResolutionOverride.GRANULAR)
	)
	.withAttribute("quantity", Integer.class) // INHERITED → kolize na celé entitě
	.updateVia(session);
```

Zápis do `quantity` (nebo do jiného pole s nastavením `INHERITED`) dál koliduje se souběžnými zápisy do zbytku produktu. Dva zápisy do `description` kolidují mezi sebou. Pokud naopak u jednoho pole potřebujete klíč celé entity a u ostatních klíče jednotlivých atributů, nastavte u tohoto pole `ConflictResolutionOverride.ENTITY`.

</Note>

##### Mutace schématu

U mutací schématu nelze politiku řešení konfliktů nastavit. Změna schématu entity koliduje se změnami v téže kolekci a změna schématu katalogu se změnami v témže katalogu.

#### Konflikty mezi klíči širšího a užšího rozsahu

Při detekci konfliktů evitaDB zohledňuje shodu klíčů i to, **zda jeden klíč zahrnuje druhý**. Klíč širšího rozsahu koliduje s každým užším klíčem, který zahrnuje, bez ohledu na pořadí potvrzení transakcí. Hierarchie vede od užších klíčů k širším takto: `reference-attribute → reference → entity`, `attribute / associated-data / price / hierarchy → entity` a `entity → collection`. Klíč `CATALOG` zahrnuje vše v katalogu.

Proto jsou v konfliktu i následující dvojice operací s různým rozsahem:

- **smazání entity** vs. jemná aktualizace atributu této entity,
- **změna rozsahu** (přesun entity mezi rozsahy) vs. jemná aktualizace,
- **odstranění reference** vs. aktualizace atributu této reference,
- dvě souběžné operace **vytvoření entity** se stejným primárním klíčem přiřazeným klientem, i když zapisují do různých atributů (při vytvoření vždy vzniká klíč celé entity),
- smazání entity a zápis pomocí komutativní mutace **delta**.

<Note type="info">

Konfliktům mohou předejít některé typy mutací. Nejužitečnější je **mutace atributu typu delta**, která přičítá nebo odečítá hodnotu. Dvě mutace typu delta nad stejným atributem jsou komutativní, takže spolu nekolidují. Použijte je, pokud více transakcí zvyšuje nebo snižuje stejnou často měněnou hodnotu, třeba stav zásob nebo čítač. Absolutní zápis použijte, když potřebujete hodnotu přepsat. Delta s kontrolou výsledného rozsahu (například „výsledek musí zůstat ≥ 0“) dál koliduje s každým *absolutním* přepisem téhož atributu. Přepis by totiž mohl způsobit, že kontrola rozsahu přestane platit.

</Note>

<Note type="warning">

**`NONE` (vítězí poslední zápis) vypíná detekci konfliktů.** S nastavením `NONE` evitaDB nevytváří klíče konfliktů. Výjimkou je delta s kontrolou výsledného rozsahu, kterou musí provést i nadále. Pokud se zápisy střetnou, bez upozornění uspěje ten z naposledy potvrzené transakce. Podobné riziko mají i upřesnění. Pokud atribut dostane vlastní klíč, dvě transakce mohou souběžně změnit *různé* části jedné entity a obě uspět. Mohou tím porušit pravidla, která platí pro více částí entity (typická anomálie write skew). Nejužší rozsah volte jen pro části, jejichž nezávislost můžete zaručit.

</Note>

#### Diagnostika konfliktu

Pokud evitaDB kvůli konfliktu vrátí transakci zpět, výjimka `ConflictingCatalogMutationException` uvádí kolidující **klíč konfliktu**, **verzi katalogu**, v níž se kolidující změna potvrdila, **použitou politiku** a **úroveň nastavení**, ze které ji evitaDB převzala (schéma entity, schéma katalogu nebo výchozí nastavení databázového stroje). Hned tak poznáte, zda rollback způsobilo příliš široké výchozí nastavení, nebo širší rozsah záměrně nastavený ve schématu.

#### Nastavení řešení konfliktů

Výchozí politiku databázového stroje určuje položka `transaction.conflictPolicy` v [konfiguraci serveru](../operate/configure.md). Přijímá objekt se základním rozsahem `policy` a volitelným seznamem upřesnění `granularity`:

```yaml
transaction:
  conflictPolicy:
    policy: ENTITY
    granularity: [ ENTITY_ATTRIBUTE, PRICE ]
```

Pokud nastavujete jen základní rozsah, stačí uvést samotnou hodnotu (`conflictPolicy: ENTITY`).

### 2. Zápis do write-ahead logu

evitaDB všechny transakce a jejich mutace nejprve zapíše do [write-ahead logu](https://en.wikipedia.org/wiki/Write-ahead_logging), zkráceně WAL. Podrobněji ho popisuje [článek o úložném modelu](storage-model.md#write-ahead-log-wal). Transakce přibývají do WAL ve vzestupném pořadí podle verze katalogu. Transakce je uložená trvale a lze ji obnovit po pádu, jakmile se její zápis ve WAL synchronizuje s diskem.

Zpracovatel transakcí přidá transakci do WAL a hned se věnuje další. Samostatná úloha synchronizuje WAL s diskem a teprve potom ohlásí, které transakce jsou trvale uložené. Vše, co do WAL přibude během jedné synchronizace, zapíše na disk ta následující. Jedna synchronizace tak obslouží celou dávku transakcí (technika *group commit*). Při zátěži může commit čekat o něco déle ve frontě, ale odpadá režie samostatné synchronizace disku pro každou transakci. Pokud synchronizace WAL selže, katalog přestane přijímat další commity, protože nemůže zaručit jejich trvalé uložení.

<Note type="info">

Každá otevřená transakce zaznamenává mutace do vlastního, izolovaného WAL, takže se souběžné transakce při zápisu navzájem neblokují. Izolovaný WAL leží v jedné z oblastí bufferu mimo heap. Každý katalog si rezervuje buffer o velikosti `transactionMemoryBufferLimitSizeBytes`, rozdělený na `transactionMemoryRegionCount` oblastí (viz [konfigurace transakcí](../operate/configure.md#konfigurace-transakcí)). Když žádná oblast není volná nebo transakce svou oblast zaplní, zápis pokračuje v dočasném souboru v `transactionWorkDirectory`, což je pomalejší. Při commitu evitaDB připojí izolovaný WAL do sdíleného WAL katalogu v jediném bloku bez deserializace mutací a uvolní oblast nebo soubor.

**Poznámka:** Návrh jsme zjednodušili tím, že do všech datových souborů zapisuje jediný zapisovatel. Transakce tak můžeme zpracovávat postupně. Pokud bychom věděli, že transakce zapisují do různých datových souborů, mohli bychom zapisovat souběžně. S takovým případem ale běžně nepočítáme, a proto ho nepodporujeme.

</Note>

Na soubory WAL se běžná [kompakce](storage-model.md#kompakce-datových-souborů) nevztahuje. Aby nerostly bez omezení, má každý soubor nastavenou maximální velikost. Po dosažení limitu evitaDB začne zapisovat do dalšího souboru (segmentu) a předchozí ponechá. Celá transakce se musí vejít do jediného segmentu WAL. Pokud je větší než nastavený limit, evitaDB ji odmítne s výjimkou <SourceClass>evita_api/src/main/java/io/evitadb/api/exception/TransactionTooBigException.java</SourceClass>. Počet souborů WAL je omezený, ale evitaDB soubor smaže, až když všechny transakce v něm pokrývá zveřejněný [checkpoint](#5-checkpoint). Do té doby je WAL jedinou trvalou kopií těchto změn a počet souborů může limit dočasně překročit.

Soubory WAL jsou pro databázi zásadní a slouží k těmto účelům:

* promítnutí potvrzených transakcí, které se před pádem nestihly zpracovat, do indexů na primárním uzlu
* replikace změn na uzly pro čtení v budoucím [clusterovém nasazení](#horizontální-škálování)
* [zálohování a obnova k určitému okamžiku (PITR)](../operate/backup-restore.md)
* [zachycení změn dat (CDC)](../use/api/capture-changes.md) — streamování změn do externích systémů
* audit změn v evitaLab

Pokud až do tohoto bodu nastane chyba, evitaDB transakci vrátí zpět a ostatní transakce pokračují. Jestliže však WAL nelze synchronizovat s diskem, katalog přestane přijímat commity.

### 3. Zpracování obsahu WAL

V této fázi čteme dosud nezpracovanou část WAL a mutace z ní přehráváme nad aktuální verzí katalogu. Změny promítáme do indexů a upravené datové záznamy a stránky indexů zapisujeme do datových souborů. Ostatní čtenáři změny zatím nevidí. Během jednoho kola přehrajeme tolik transakcí, kolik stihneme v časovém okně `flushFrequencyInMillis`. Po uplynutí tohoto času nebo po dosažení konce WAL zpracovatel transakcí sloučí změny z celého kola do nové instance datové struktury katalogu a přiřadí jí verzi poslední zpracované transakce. Nová instance přejde do další fáze. Do datových souborů zapisujeme už během kola a s diskem je synchronizujeme až při dalším [checkpointu](#5-checkpoint).

evitaDB nikdy nepřeskočí potvrzenou transakci uloženou ve WAL. Pokud přehrání transakce selže, zahodí změny z celého kola a úloha na pozadí je po krátké době zkusí znovu. Pokud příčina vypadá přechodně, například při dočasně nečitelném konci WAL, úloha pokus opakuje. Další pokus spustí i každá nově potvrzená transakce. Opakované selhání přehrávání zadrží všechny pozdější transakce a signalizuje chybu v databázovém stroji, kterou je třeba najít a opravit.

Pokud chyba nastane při zápisu změn kola do datových souborů nebo při jejich slučování do nové instance katalogu, opakování kola nepomůže. evitaDB zpracování transakcí pro daný katalog pozastaví, odmítne další commity a commity čekající ve frontě skončí chybou. Čtenáři dál dostávají data z poslední úspěšně zpracované verze. Log uvádí, která ze dvou situací nastala. Pokud se verze, při níž nastala chyba, nedostala na disk, zůstala na něm neporušená poslední dostupná verze a při opětovném načtení katalogu se transakce přehraje z WAL. Pokud se verze stihla zapsat na disk, je třeba ji před opětovným načtením ověřit a případně katalog obnovit ze zálohy.

<Note type="info">

Do datových souborů evitaDB lze záznamy pouze přidávat. Zapsaný záznam v souboru už nelze změnit ani smazat. Tím se vyhneme složité synchronizaci vláken pro čtení a zápis. Záznamy v souboru vyhledáváme pomocí ukazatelů v indexech. Na záznam bez ukazatele v indexu už nikdo neodkazuje, takže ho evitaDB při příští kompakci automaticky odstraní.

</Note>

### 4. Propagace nové verze katalogu

Tento krok je velmi rychlý. Kořenový ukazatel na dosavadní instanci katalogu přepneme na nově vytvořenou instanci. Nově otevřené relace pak uvidí změny ze zpracovaných transakcí a čekající volání s `WAIT_FOR_CHANGES_VISIBLE` se vrátí. Starou instanci ponecháme v paměti, dokud se nezavřou všechny relace, která danou verzi používají. To vyžaduje snapshot isolation. Jakmile už starou instanci žádná relace nepotřebuje, přestaneme na ni odkazovat a paměť může uvolnit garbage collector Javy.

### 5. Checkpoint

Když evitaDB zpřístupní novou verzi katalogu, mohou bajty zapsané ve fázi 3 stále čekat v page cache operačního systému. Checkpoint je synchronizuje s diskem a pak zapíše [zaváděcí záznam](storage-model.md#zaváděcí-soubor), který na ně odkazuje. Teprve podle tohoto záznamu po restartu katalog načte nový stav. Checkpointy probíhají v intervalu `checkpointIntervalInMillis` (ve výchozím nastavení každou sekundu) nebo na konci každého kola, pokud nastavíte interval na `0`.

Záruky pro klienta zůstávají stejné. Trvalé uložení potvrzené transakce zajišťuje WAL, ze kterého se po restartu přehrají všechny změny od posledního checkpointu. Interval ovlivňuje, kolik dat je třeba uchovat ve WAL, jak dlouho trvá přehrávání po restartu a jakou propustnost mají zápisy. Každý checkpoint totiž vyžaduje stejný počet synchronizací s diskem bez ohledu na počet transakcí, které pokrývá. Při vypnutém `storage.syncWrites` nemá nastavení žádný vliv.

## Horizontální škálování

<Note type="warning">

Distribuovaný režim evitaDB je stále ve fázi vývoje (viz [issue #109](https://github.com/FgForrest/evitaDB/issues/109)).

</Note>

evitaDB je určená pro prostředí s převahou čtení. V distribuovaném režimu proto bude všechny zápisy přijímat jediný vedoucí uzel, který povede primární [WAL](storage-model.md#write-ahead-log-wal). Repliky budou WAL průběžně číst a přehrávat u sebe. Jakmile transakce na vedoucím uzlu dosáhne fáze [propagace katalogu](#4-propagace-nové-verze-katalogu), uzel pošle její mutace replikám. Všechny konflikty vyřeší před zápisem transakce do WAL, takže každá replika by měla všechny mutace úspěšně přehrát.

Uzly se budou koordinovat pomocí protokolu [Viewstamped Replication](https://dspace.mit.edu/handle/1721.1/71763). Ten počítá s jediným primárním uzlem, jehož roli v případě selhání převezme některá z replik:

- informace o topologii clusteru budou mít vlastní verze a budou součástí stavu databázového stroje, který se mění jen na vedoucím uzlu
- vedoucí uzel si bude udržovat roli pomocí zámku s časově omezenou platností. Pokud platnost neprodlouží nebo uzel selže, může kterákoli replika, která tento sdílený zámek získá, zahájit převzetí role
- transakce ponesou číslo epochy, aby původní vedoucí uzel nemohl po převzetí role dál zapisovat
- evitaDB pro tento protokol definuje obecné API s první implementací pro Kubernetes

Klienti budou používat dva endpointy: `evita-ro` pro relace pouze pro čtení a `evita-rw` pro relace pro čtení i zápis. Pokud vedoucí uzel selže, od endpointu `evita-rw` se odpojí a nový vedoucí uzel se k němu přihlásí, až sladí svůj stav. Do té doby cluster umožní jen čtení. Pokud se klientovi přeruší spojení pro čtení i zápis, musí se znovu připojit a operaci zopakovat.

Nová replika začne s binární kopií datových souborů jiného uzlu a pak dožene zpoždění přehráním WAL. Kopie neobsahuje zastaralé záznamy stejně jako při [zálohování za provozu](storage-model.md#zálohování-a-obnovení). Do datových souborů záznamy pouze přibývají (append-only), takže uzel při vytváření kopie nemusí přerušit zpracování transakcí. Binární kopírování také umožní přidat repliku poměrně rychle.

## Izolace souběžných transakcí podrobně

Izolovat musíme dvě části:

1. datová část záznamu (payload)
2. indexy odkazující na tato data

### Izolace nepotvrzených dat záznamů

Nepotvrzená transakce drží změny na dvou místech a po commitu nebo rollbacku obě uvolní. Mutace zaznamenává do izolovaného WAL (viz [zápis do WAL](#2-zápis-do-write-ahead-logu)), který leží mimo heap a při zaplnění pokračuje v dočasném souboru. Změny indexů a datové části záznamů drží v diff vrstvách na heapu Javy. Dlouhé transakce s velkým objemem dat mohou v současnosti narušit chod databáze, proto doporučujeme se jim vyhnout.

<Note type="warning">

Diff vrstvy leží na heapu Javy spolu s ostatními klíčovými datovými strukturami evitaDB. Velká transakce může vyčerpat dostupnou paměť a způsobit `OutOfMemoryError`, který zasáhne i zbytek systému včetně relací pouze pro čtení. Potřebujeme proto omezit velikost transakcí. Velikost datových struktur se však na [platformě Java](https://dzone.com/articles/java-object-size-estimation-measuring-verifying) zjišťuje obtížně a lze ji jen hrubě odhadnout. Plánujeme podle tohoto odhadu omezit velikost jednotlivé transakce i součet velikostí všech souběžně zpracovávaných transakcí, aby nemohly vyčerpat volnou paměť. Na změně stále pracujeme (viz [issue #877](https://github.com/FgForrest/evitaDB/issues/877)).

</Note>

### Izolace změn v paměťových indexech

Složitější je izolace indexů. Databáze často zamykají tabulky nebo řádky, případně ukládají ID transakce vedle ukazatele na záznam v B-stromu. Při čtení nebo aktualizaci záznamu v transakci se pak řídí tímto ID. Podrobnosti najdete v práci [Modern B-Tree Techniques od Goetze Graefeho](https://doi.org/10.1561/1900000028) nebo v práci týmu Helsinské technické univerzity [Concurrency Control for B-Trees with Differential Indices](https://doi.org/10.1109/IDEAS.2000.880589).

Všechny indexy držíme v paměti, takže osmibajtová hodnota `catalogVersion` u každého záznamu by zabrala hodně místa. Můžeme proto použít softwarovou transakční paměť. Původní datovou strukturu ponecháme neměnnou a vytvoříme diff vrstvu. Při čtení změněných dat ji použije jen vlákno, které zpracovává otevřenou transakci. Více transakcí tak může souběžně číst ze stejného základu a zapisovat do vlastních vrstev bez zamykání indexů.

Indexy se skládají z několika [transakčních datových struktur](#transakční-datové-struktury).

#### Softwarová transakční paměť

Souběžné změny indexů z různých vláken ukládáme do samostatných bloků paměti jako diff vrstvy, které překrývají původní neměnnou strukturu a umožňují čtení i zápis. Při čtení se změny z vrstvy promítnou do čtených dat, takže transakce vidí vlastní zápisy. Pokud transakce nic nemění, diff vrstvu nepotřebuje a čte přímo z podkladové struktury. Vrstvy držíme v objektu ThreadLocal vázaném na vlákno dané transakce, takže transakce navzájem své změny nevidí. Tomuto přístupu se říká [softwarová transakční paměť (STM)](https://en.wikipedia.org/wiki/Software_transactional_memory).

##### Atomické transakce

Aby se všechny změny provedly atomicky, shromažďujeme je v dočasné diff vrstvě přístupné pouze dané transakci. Dokud je transakce otevřená, může přes vrstvu číst vlastní změny. Samotné mutace zaznamenává do izolovaného WAL. Při commitu vrstvu zahodíme. Změny promítáme do sdíleného katalogu až ve [fázi 3](#3-zpracování-obsahu-wal), kdy mutace jedné nebo více potvrzených transakcí přehrajeme z WAL nad nejnovější verzí katalogu, opět do diff vrstev. Ty pak najednou sloučíme do nové instance datové struktury katalogu s novými instancemi změněných kolekcí entit, indexů a dalších struktur. Nová instance nahradí dosavadní katalog jediným atomickým přepnutím reference.

<Note type="info">

Při velkých datových sadách by kopírování celé datové struktury katalogu bylo příliš nákladné. Nové instance proto vytváříme jen pro změněné části a pro samotný katalog. Představte si datovou strukturu katalogu jako orientovaný acyklický graf s instancí katalogu na vrcholu a vnitřními daty pod ní. Nové instance potřebujeme jen pro změněnou strukturu a pro všechny její předky po cestě ke katalogu. Tato technika se nazývá [path copying](https://en.wikipedia.org/wiki/Persistent_data_structure#Path_copying).

</Note>

Při rollbacku odebereme celý blok diff vrstvy z proměnné ThreadLocal, uvolníme izolovaný WAL transakce a o zbytek se postará garbage collector Javy.

<Note type="info">

Výjimkou je <SourceClass>evita_store/evita_store_key_value/src/main/java/io/evitadb/store/offsetIndex/OffsetIndex.java</SourceClass>. Index si pozice záznamů v datovém souboru pamatuje v mapě a k datům přistupuje v čase O(1). Pro každou uchovávanou verzi katalogu si místo diff vrstvy drží neměnnou [perzistentní hash mapu](https://en.wikipedia.org/wiki/Hash_array_mapped_trie) pozic. Nová verze kopíruje jen změněnou část mapy a zbytek sdílí s předchozí verzí, takže více verzí zabírá jen málo paměti navíc. Relace nad starší verzí katalogu jedním vyhledáním bez zámků najde nejnovější mapu, která není novější než její verze katalogu. Verze, které už žádná relace nepoužívá, evitaDB uvolní při zpřístupnění další verze.

</Note>

##### Prevence ztráty aktualizací

Pokud při vytváření nové instance katalogu zapomeneme promítnout diff vrstvu do původní datové struktury, aktualizace se ztratí.

Proto evidujeme každou diff vrstvu vytvořenou v transakci. Při commitu ji označíme za zpracovanou, jakmile se její změny promítnou do nové instance. Na konci transakce zkontrolujeme, zda jsou takto označené všechny vrstvy. Pokud některá chybí, vyhodíme výjimku a transakci vrátíme zpět. Připomíná to [podvojné účetnictví](https://www.investopedia.com/terms/d/double-entry.asp), kde má každý kladný zápis odpovídající záporný zápis.

Takové chyby potřebujeme při vývoji najít a opravit. Diff vrstev mohou být tisíce a zjistit, kdo vytvořil konkrétní vrstvu, je obtížné. Při vytvoření vrstvy proto přiřazujeme jedinečné ID verze transakčního objektu a uvádíme ho ve výjimce za nezpracovanou vrstvu. Když chybnou transakci zopakujeme v testu, vrstva opět dostane stejné ID verze. Přesný okamžik a místo jejího vzniku pak najdeme pomocí podmíněného breakpointu ve třídě, která ID generuje.

##### Testování

Integrita datových struktur je pro databázi zásadní. Kromě běžných jednotkových testů má každá struktura jeden generativní test založený na [ověřování vlastností](https://en.wikipedia.org/wiki/Property_testing). Test pracuje s naší implementací STM a s náhradou pro testování ([test double](https://en.wikipedia.org/wiki/Test_double)), za kterou použijeme prověřenou externí implementaci. Například pro <SourceClass>evita_engine/src/main/java/io/evitadb/index/map/TransactionalMap.java</SourceClass> je touto implementací HashMap z JDK.

Testovací sekvence je vždy podobná.

1. Test vytvoří instanci testované struktury i její náhrady.
2. Obě naplní stejnými náhodnými daty.
3. V každém z náhodně zvoleného počtu opakování:
   - vybere náhodnou operaci a provede ji s náhodnou hodnotou na obou instancích (například „vložit hodnotu X“ nebo „odstranit hodnotu Y“)
   - ověří, že změny jsou na testované instanci hned vidět
   - potvrdí transakci
4. Po commitu ověří shodu obsahu obou struktur.
5. Vytvoří nové instance a naplní je daty z výsledku commitu.
6. Kroky 3–5 opakuje do vypršení časového limitu. Pro každý běh zvolí nové náhodné semínko a vypíše ho, aby šlo případné selhání přesně zopakovat.

Po několika minutách běhu generativního testu bez chyb máme důvod věřit, že implementace datové struktury STM je správná. Pořád ovšem existuje malá možnost, že chyba je v samotném testu. [Quis custodiet ipsos custodes?](https://en.wikipedia.org/wiki/Quis_custodiet_ipsos_custodes%3F)

## Transakční datové struktury

Indexy se skládají z několika transakčních datových struktur. Původní instance musí pro ostatní čtenáře zůstat beze změny. Náklady commitu proto závisí na tom, jak velkou část struktury je potřeba zkopírovat. B+ stromy, perzistentní hash mapy a bitmapy uchovávají velké objemy dat nebo data, která se často mění. S předchozí verzí sdílejí všechny nezměněné části a kopírují jen ty, kterých se transakce dotkla. Náklady commitu tak odpovídají velikosti změny. Podobně funguje zápis na disk. Velký stromový index ukládáme po jednotlivých listových stránkách a při commitu zapisujeme jen ty změněné.

### Transakční pole (seřazené)

<SourceClass>evita_engine/src/main/java/io/evitadb/index/array/TransactionalIntArray.java</SourceClass> napodobuje chování obyčejného pole hodnot primitivního typu `int`. Pole udržuje hodnoty seřazené a nepřipouští duplicity. Při vložení nebo odebrání hodnoty si samo určí, které pozice se změní. Volající nemůže zapsat hodnotu přímo na zvolenou pozici. Databáze pole používá pro malé množiny ID záznamů, například pro potomky uzlu v hierarchickém indexu.

V transakčním režimu zaznamenává transakční vrstva všechny změny:

- vložení na určitou pozici do interního pole vložených hodnot
- odebrání z určité pozice do interního pole odstraněných pozic

Z těchto informací může pole STM sestavit nové pole s původními hodnotami i všemi změnami. Optimalizované metody pracují přímo s diff vrstvou, aby při každé operaci nemusely alokovat nové pole:

* `contains`
* `getLength`
* `isEmpty`

### Transakční neuspořádané pole

Tato verze transakčního pole na rozdíl od [předchozí](#transakční-pole-seřazené) hodnoty sama neřadí. Klient může určit, na kterou pozici vloží novou hodnotu nebo ze které stávající odebere. Hodnoty zůstávají unikátní. Databáze používá jedinou implementaci <SourceClass>evita_engine/src/main/java/io/evitadb/index/array/TransactionalUnorderedIntArray.java</SourceClass>, která drží pořadí záznamů v indexech pro řazení a v řetězených indexech.

Pole nemá vlastní diff vrstvu. Je to fasáda nad dvěma [B+ stromy](#b-strom), které spolupracují. *Strom pozic* uchovává hodnoty v jejich logickém pořadí a zjišťuje pozice podle počtů v uzlech. *Index hodnot* mapuje každou hodnotu na její místo ve stromu pozic. Oba stromy izolují transakční změny stejně jako ostatní B+ stromy. Vložení, odebrání i vyhledání pozice hodnoty (`indexOf`) trvá O(log N) a nevyžaduje alokaci celého pole.

### Transakční mapa

Třída <SourceClass>evita_engine/src/main/java/io/evitadb/index/map/TransactionalMap.java</SourceClass> napodobuje rozhraní Javy `java.util.Map` a může obsahovat libovolné dvojice klíč–hodnota. Diff vrstva obsahuje množinu klíčů odebraných z původní mapy a mapu všech přidaných nebo změněných dvojic.

Při vyhledávání hodnoty se mapa nejprve podívá do diff vrstvy. Zjistí tak, jestli byl klíč přidán do vrstvy nebo jestli stále existuje v původní mapě a vrstva ho neoznačila k odstranění. Iterátor položek, klíčů nebo hodnot nejprve projde stávající položky, které nebyly odebrány, a potom položky přidané do diff vrstvy.

Běžná transakční mapa při commitu znovu sestaví celou podkladovou mapu. Pro velké nebo často měněné mapy používáme perzistentní variantu založenou na hash trie [CHAMP](https://michael.steindorfer.name/publications/oopsla15.pdf). Během transakce připraví stejnou diff vrstvu, ale při commitu ji promítne do neměnného snapshotu tak, že zkopíruje pouze cesty ke změněným klíčům a zbytek sdílí. Náklady commitu tak odpovídají počtu změněných klíčů.

### Transakční množina

Třída <SourceClass>evita_engine/src/main/java/io/evitadb/index/set/TransactionalSet.java</SourceClass> napodobuje rozhraní Javy `java.util.Set`. Diff vrstva obsahuje množinu odebraných prvků a množinu přidaných prvků.

### Transakční bitmapa

Bitmapa je množina unikátních celých čísel v rostoucím pořadí. Tato datová struktura je podobná [transakčnímu poli](#transakční-pole-seřazené), ale je omezena pouze na celá čísla a umožňuje mnohem rychlejší operace s množinou čísel. Je postavena na [RoaringBitmap](https://github.com/RoaringBitmap/RoaringBitmap). Důvody pro použití této datové struktury jsou uvedeny v [kapitole o vyhodnocování dotazů](https://evitadb.io/research/in-memory/thesis#boolean-algebra). evitaDB používá vlastní fork této knihovny, synchronizovaný s upstream projektem, a skrývá jej za rozhraním <SourceClass>evita_engine/src/main/java/io/evitadb/index/bitmap/Bitmap.java</SourceClass>, takže zbytek kódu nikdy nepracuje přímo s implementací bitmapy.

<SourceClass>evita_engine/src/main/java/io/evitadb/index/bitmap/TransactionalBitmap.java</SourceClass> zaznamenává vložené a odebrané hodnoty do diff vrstvy. Při čtení vypočítá aktuální obsah za běhu. Vložené hodnoty přidá operací OR a odebrané vyřadí operací AND NOT. Výsledek drží v cache do dalšího zápisu.

RoaringBitmap interně rozděluje číselný rozsah do samostatných kontejnerů. Náš fork sdílí všechny nezměněné kontejnery mezi zdrojovou bitmapou a výsledkem operace nebo klonem. Kontejner kopíruje až při jeho změně. Paměť potřebná pro novou verzi bitmapy tak odpovídá počtu kontejnerů, kterých se transakce dotkla.

### B+ strom

Jde o standardní implementaci B+ stromu s transakční diff vrstvou. Transakce zkopíruje měněný list i všechny uzly na cestě od něj ke kořeni. Odkazy mimo tuto cestu dál vedou na původní, nezměněné uzly. Nový strom vznikne při commitu. Postup připomíná kopírování při zápisu (copy-on-write) a kopírované bloky jsou proti celému stromu poměrně malé.

evitaDB používá více variant B+ stromů podle typu klíčů a hodnot. Primitivní typy tak nemusí balit do objektů. Stromy uchovávají například hodnoty filtračních, unikátních a rozsahových indexů nebo indexů pro řazení i cenové záznamy, tedy data, u nichž je potřeba mít klíče seřazené. Strom s více než jedním listem ukládáme na disk po jednotlivých listech, takže commit zapíše jen změněné listové stránky.

### Sekvence

evitaDB používá několik sekvencí pro přiřazování unikátních, monotónně rostoucích identifikátorů různým objektům. Sekvence fungují mimo transakce a při rollbacku se jejich hodnota nevrací zpět. Každá sekvence používá `AtomicLong` nebo `AtomicInteger`, takže může bezpečně vydávat další hodnoty z více vláken.

V [distribuovaném nasazení](#horizontální-škálování) s více zapisovateli nepočítáme. Pro sekvence nám proto stačí atomické typy Javy, protože nová čísla vydává jediný vedoucí uzel (JVM).

evitaDB spravuje tyto sekvence:

* sekvence typů entit: přiřazuje nové ID každé kolekci entit, aby na ni šlo odkazovat malým číslem a nebylo třeba opakovaně ukládat její název
* sekvence primárních klíčů entit: přiřazuje nové ID každé vytvořené entitě, pokud schéma entity vyžaduje automatické přiřazení primárního klíče
* sekvence primárních klíčů indexů: přiřazuje nové ID každému vytvořenému internímu indexu
* sekvence ID cen: přiřazuje nové interní ID každé vytvořené ceně

Každou transakci identifikuje náhodné UUID.