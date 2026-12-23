---
title: Transakce
perex: Transakce jsou základní součástí databázového systému. Zajišťují, že databáze zůstává v konzistentním stavu i v případě selhání nebo souběžného přístupu více uživatelů. V tomto článku se budeme zabývat konceptem transakcí, jejich vlastnostmi a způsobem, jakým jsou implementovány v evitaDB.
date: '27.11.2026'
author: Jan Novotný
translated: 'true'
commit: '17883166f98d0a6b4c9220ac56f6e562260038c3'
---
Čtenáři, kteří jsou obeznámeni s úrovněmi izolace databází, si možná vzpomenou, že evitaDB podporuje pouze [snapshot isolation](https://en.wikipedia.org/wiki/Snapshot_isolation), takže mohou tuto úvodní kapitolu, která popisuje kontext vztahující se k této úrovni izolace, přeskočit.

Klíčovým konceptem transakce je, že data zapsaná transakcí jsou viditelná pouze v rámci této transakce a ne v jiných současně probíhajících sezeních. V terminologii řízení souběžnosti s více verzemi se tomu říká 'snapshot isolation': každé sezení se chová, jako by mělo plnou kopii databáze v podobě, v jaké byla při otevření sezení. Čistě čtecí sezení nikdy neotevírá transakci — po celou dobu svého trvání čte verzi katalogu, která byla aktuální při jeho spuštění. Čtecí-zápisové sezení otevírá svou transakci společně se sezením a potvrzuje ji při uzavření sezení (viz [práce se sezením a transakcemi](../use/api/write-data.md#relace--transakce)); změny se stanou viditelnými pro sezení otevřená po potvrzení, které dosáhlo [kroku 4 svého životního cyklu](#4-propagace-nové-verze-katalogu). Podle výchozí [politiky řešení konfliktů](#úrovně-řešení-konfliktů) tato úroveň izolace zabraňuje zápis-zápis konfliktům — pokud se dvě paralelní transakce pokusí aktualizovat stejnou entitu, ta, která potvrdí později, je vrácena zpět. Nezabrání však konfliktům čtení-zápis, známým také jako write skew. Například pokud existují dvě transakce A a B, transakce A přečte záznam X, přičte 1 k přečtené hodnotě a uloží výsledek do záznamu Y, a transakce B přečte záznam Y, odečte 1 od hodnoty a uloží výsledek do záznamu X, obě transakce budou úspěšně potvrzeny bez konfliktu. Nedoporučujeme používat evitaDB pro bankovní systémy, ale pro většinu ostatních případů použití je tato úroveň izolace dostačující.

## Atomicita jednotlivých mutací entit

Snapshot isolation popisuje, jak je celá transakce izolována od ostatních. V rámci jedné transakce
evitaDB navíc zaručuje, že **každý běžný zápis entity je atomický sám o sobě**. Volání `upsertEntity` nebo
`deleteEntity` spolu se všemi změnami indexů, které z toho vyplývají (atributy, reference, facety, ceny, umístění v hierarchii,
odrážené reference), se buď provede celé, nebo vůbec.

Pokud selže mutace jedné entity v průběhu — obvykle proto, že poruší unikátní omezení nebo jinou
konzistenční podmínku poté, co již některé její položky indexu byly zapsány — engine přesně tyto dílčí změny entity vrátí zpět a zbytek transakce zůstane nedotčen. Selhávající volání vyhodí výjimku, kterou může klient zachytit a poté pokračovat v dalších zápisech ve stejné transakci před potvrzením. Entity zapsané před chybou zůstávají platné a žádná napůl aplikovaná položka indexu (například osiřelý facet nebo fantomová cena) nezůstane pozadu.

Zápis entity může také automaticky vytvořit kolekci nebo implicitně upravit její schéma. Pokud tato změna schématu
selže, celá transakce se může stát pouze pro rollback, včetně entit zapsaných před chybou. Selhávající volání
vyhodí výjimku; když `isRollbackOnly()` poté vrátí `true`, uzavření sezení vrátí všechny změny transakce zpět
a vyhodí `RollbackException` s příčinou chyby, takže klient musí celou transakci zopakovat v novém
sezení. Běžné chyby při mutaci entity stále vrací zpět pouze tuto entitu, jak je popsáno výše.

Tato záruka na úrovni entity je jemnější než [atomicita na úrovni transakce popsaná níže](#atomické-transakce) a nezávisí na tom, zda je transakce otevřená: zápisy provedené během hromadného indexování ve fázi WARM-UP se chovají přesně stejně — viz [Hromadné vs. inkrementální indexování](bulk-vs-incremental-indexing.md#atomicita-jednotlivých-zápisů).

## Životní cyklus transakce

Nejprve si přibližme okamžik, kdy je transakce potvrzena. Poté vysvětlíme, jak izolujeme změny provedené nekompletními paralelními transakcemi. Potvrzení transakce je vícekrokový proces, který zajišťuje, že všechny změny provedené během transakce jsou bezpečně zapsány do databáze a zpřístupněny ostatním čtenářům, jakmile jsou plně integrovány do všech indexů. Proces potvrzení se skládá z následujících kroků:

1. řešení konfliktů paralelních transakcí
2. zápis transakce do write-ahead logu (WAL)
3. zpracování obsahu WAL a vytvoření nové "verze" katalogu
   - přehrání mutací do indexů a zápis změněných datových záznamů a stránek indexu do datových souborů
   - kompakce datových souborů, pokud je to nutné ([podrobněji popsáno zde](storage-model.md#čištění-nepořádku))
4. výměna nové verze katalogu za aktuální
5. checkpoint — zápis datových souborů na disk a publikování nového bootstrap záznamu, který na ně ukazuje

V budoucím [clusterovém nasazení](#horizontální-škálování) bude šestý krok šířit změny na čtecí uzly.

Klient si vybírá, jak daleko v tomto procesu jeho potvrzení čeká, pomocí chování potvrzení v rámci sezení: `WAIT_FOR_CONFLICT_RESOLUTION` vrací po dokončení kroku 1, `WAIT_FOR_WAL_PERSISTENCE` po zajištění trvanlivosti transakce v kroku 2 a `WAIT_FOR_CHANGES_VISIBLE` (výchozí) po zpřístupnění změn v kroku 4 nově otevřeným sezením. Krok 5 běží samostatně a žádné potvrzení na něj nečeká.

V následujících sekcích popíšeme každý z těchto kroků podrobně.

### 1. Řešení konfliktů

Prvním krokem je, aby procesor transakcí ověřil, že změny provedené paralelními transakcemi se vzájemně nevylučují. Každá transakce zná verzi databáze (`catalogVersion`), se kterou začala — svou *snapshot verzi*. Když je transakce potvrzena, je jí přiřazena nová `catalogVersion` — její *commit verze* — do které budou změny provedené touto transakcí začleněny. Verze katalogu je monotonicky rostoucí číslo, které se zvyšuje o jedna pro každou transakci.

Tyto dvě verze přesně určují, které dvojice transakcí mohou být v konfliktu. Dvě transakce jsou **následníci**, když snapshot verze pozdější transakce je větší nebo rovna commit verzi dřívější transakce — pozdější transakce už viděla změny té dřívější, takže mezi nimi nemůže nastat konflikt. Jsou **souběžné**, když commit verze dřívější transakce je větší než snapshot verze pozdější transakce — změny dřívější transakce byly pro snapshot pozdější neviditelné. Řešič konfliktů proto zkoumá každou změnu potvrzenou po snapshot verzi potvrzované transakce až po nejnovější verzi zapsanou do write-ahead logu — včetně transakcí, které jsou již trvalé, ale ještě nejsou viditelné v živém pohledu. Všechny mutace v transakci produkují tzv. konflikt klíč, který je porovnáván s konflikt klíči zaregistrovanými transakcemi potvrzenými v tomto okně (každý pod svou commit verzí). Pokud dojde ke konfliktu, vyhodí se výjimka a příchozí transakce je vrácena zpět — transakce, která potvrdila jako první, vždy vyhrává.

Změny schématu jsou kontrolovány stejným způsobem. Dvě souběžné transakce jsou v konfliktu, když mění schéma stejné
kolekce, když zavádějí názvy kolekcí, které se vzájemně vylučují, nebo když jedna z nich závisí na schématu kolekce,
které druhá mění, například když přidává referenci na kolekci, kterou druhá odstraňuje.

<Note type="info">

Nedávno potvrzené konflikt klíče jsou uchovávány v paměťovém kruhovém bufferu konfigurovatelné velikosti. Když transakce potvrzuje ze snapshotu tak starého, že buffer jej již nepokrývá (například velmi dlouho běžící sezení při vysoké zápisové zátěži), řešič konfliktů přepne na přehrání konflikt klíčů chybějícího okna přímo z write-ahead logu, takže kontrola souběžnosti nikdy není tiše přeskočena.

</Note>

Horní limit kardinality odrážené reference nebo reference, kterou odráží, je chráněn při každé politice konfliktů. Pokud značka může mít pouze jeden produkt, dvě paralelní transakce, které značku přiřadí různým produktům, jsou v konfliktu a ta, která potvrdí později, je odmítnuta. Odrážená reference, která dědí svou kardinalitu, nemá vlastní limit. Když se entita přesune mezi rozsahy, limit se kontroluje pouze v rámci transakce, která ji přesouvá.

#### Úrovně řešení konfliktů

Politika konfliktů má dvě části: povinný **hrubý rozsah** (úroveň, na které jsou dva zápisy považovány za kolidující) a volitelnou sadu **jemných upřesnění**, která zužují rozsah `ENTITY` na jednotlivé části entity.

Hrubý rozsah je jediná vzájemně se vylučující hodnota:

| Hrubý rozsah | Dvě transakce jsou v konfliktu, když obě zasahují… |
|---|---|
| `NONE` | nikdy — konfliktní změny jsou povoleny (vítězí poslední zápis) |
| `CATALOG` | stejný katalog (jakákoli změna jakékoli entity je v konfliktu) |
| `COLLECTION` | stejnou kolekci entit |
| `ENTITY` | stejnou entitu (výchozí) |

Pokud je hrubý rozsah `ENTITY`, lze jej upřesnit tak, že kolidují pouze zápisy do *stejné části* entity. Každé jemné upřesnění připouští konkrétní write-skew anomálii výměnou za méně rollbacků:

| Jemné upřesnění | Konflikty zúženy na stejnou… |
|---|---|
| `ENTITY_ATTRIBUTE` | atribut entity |
| `ASSOCIATED_DATA` | asociovaná data entity |
| `PRICE` | cenu entity |
| `HIERARCHY` | umístění entity v hierarchii |
| `REFERENCE` | referenci entity |
| `REFERENCE_ATTRIBUTE` | atribut reference entity |

Jemná upřesnění mají smysl pouze pod rozsahem `ENTITY` — zámek `CATALOG` nebo `COLLECTION` už zahrnuje každý jemnější rozsah.

#### Kde se politika deklaruje a jak se vyhodnocuje

Pro každý zápis evitaDB postupně odpovídá na dvě otázky:

1. **Který `ConflictResolution` řídí tento typ entity?** — řeší se jednou pro typ entity.
2. **Podle této politiky, jaký konflikt klíč vydává *toto konkrétní pole*?** — rozhoduje se pro každý zapisovaný prvek.

Oddělení těchto dvou kroků je klíčem k pochopení modelu. Krok 1 vybírá *politiku*; krok 2 proměňuje politiku na skutečné *klíče*, které se porovnávají pro kolize.

##### Krok 1 — vyhodnocení politiky (nejkonkrétnější vítězí, bez výjimky)

Politika pochází ze **schématu**, nikdy ze sezení — takže dvě souběžné transakce zasahující stejný typ entity vždy vyhodnotí *stejnou* politiku, což je přesně to, co umožňuje generátorům klíčů při zápisu i při přepočtu se shodnout. evitaDB hledá na třech místech, od nejkonkrétnějšího po nejméně konkrétní, a bere **první**, která deklaruje `ConflictResolution`:

1. **Schéma entity** — volitelný `ConflictResolution` na kolekci entit.
2. **Schéma katalogu** — volitelný `ConflictResolution` na katalogu.
3. **Výchozí engine** — nastavení `conflictPolicy` v [konfiguraci transakcí](#nastavení-řešení-konfliktů) (`ENTITY` ve výchozím stavu).

Toto je **přepis celého záznamu**: první deklarovaný `ConflictResolution` vítězí *zcela* — jeho hrubý rozsah *i* jeho jemná sada — bez slučování polí s nižšími úrovněmi. `ConflictResolution` je hrubý rozsah (`NONE` / `CATALOG` / `COLLECTION` / `ENTITY`) plus, pouze pod `ENTITY`, sada jemných upřesnění jako `ENTITY_ATTRIBUTE`.

<Note type="question">

<NoteTitle toggles="true">

##### Co v praxi znamenají hrubé rozsahy?
</NoteTitle>

Hrubý rozsah určuje *jak širokou síť* jeden zápis vrhá při hledání soupeřící transakce. Od nejširšího po nejužší:

- **`CATALOG`** — jakékoli dvě transakce, které obě změní *cokoli* v katalogu, jsou v konfliktu, i když zasahují zcela nesouvisející entity v různých kolekcích. Pokud transakce A přidá `Brand` a transakce B, spuštěná ze stejné verze katalogu, upraví cenu `Product`, jedna z nich je vrácena zpět. To efektivně serializuje všechny zápisy do katalogu: na jednu verzi katalogu přežije nejvýše jedna zápisová transakce. Používejte pouze tehdy, když zápis musí pozorovat plně konzistentní, zmrazený snapshot *celého* katalogu (hromadné importy, globální přecenění) — vyměňuje propustnost za nejsilnější záruku.

- **`COLLECTION`** — síť je nakreslena kolem jedné kolekce entit. Dvě transakce jsou v konfliktu pouze tehdy, když obě změní entitu *stejného typu* — dva zápisy `Product` kolidují (i na různých produktech, např. produkt #42 a produkt #99), ale zápis `Product` a souběžný zápis `Category` probíhají vedle sebe. Sáhněte po tom k obraně **invarianty na úrovni typu, kterou zámek na úrovni entity nevidí, protože soupeřící zápisy zasahují *různé* entity** — write-skew anomálie. Klasický případ: *"nejvýše jeden `Product` může být označen jako hrdina výlohy."* Dvě transakce, které každá nastaví příznak hrdiny *jinému* produktu, dopadnou na různé entity, takže pod `ENTITY` obě potvrdí a skončíte se dvěma hrdiny; `COLLECTION` způsobí, že dva zápisy `Product` kolidují, takže jeden je vrácen zpět. Cena je hrubost — serializuje *každý* zápis do kolekce, včetně produktů v nesouvisejících kategoriích — proto ji preferujte pouze tehdy, když invariana skutečně nemá žádnou vlastnickou entitu. Pokud ji má — například *"přesně jeden výchozí produkt na kategorii"* patří **kategorii** — modelujte příznak na této entitě vlastníka (`defaultProductId` na `Category`), aby soupeřící zápisy zasáhly *stejnou* entitu a zůstaly na levnějším rozsahu `ENTITY`. evitaDB nemá rozsah "skupiny entit sdílejících hodnotu atributu" mezi `ENTITY` a `COLLECTION`.

- **`ENTITY`** (výchozí) — síť je nakreslena kolem jedné entity. Dvě transakce jsou v konfliktu pouze tehdy, když mění *stejnou* entitu (stejný typ **a** stejný primární klíč); souběžné úpravy dvou různých produktů nikdy nekolidují. Toto je zlatá střední cesta pro většinu zátěží a je to jediný rozsah, který lze dále zúžit jemnými upřesněními (viz [Krok 2](#krok-2--proměna-politiky-na-klíče-pro-každé-zapisované-pole)).

- **`NONE`** — žádná síť: souběžné zápisy nikdy nekolidují a poslední potvrzení tiše vítězí (viz varování na konci).

Každý hrubší rozsah *obsahuje* jemnější: konflikt `CATALOG` zahrnuje jakýkoli konflikt `COLLECTION`, `ENTITY` nebo jemnější uvnitř něj a konflikt `COLLECTION` zahrnuje jakýkoli konflikt na úrovni entity v této kolekci. Toto zahrnutí formalizuje [další sekce](#zahrnutí--hrubá-politika-vždy-vítězí-nad-jemnější).

</Note>

##### Krok 2 — proměna politiky na klíče (pro každé zapisované pole)

Jakmile je známa politika entity, každé zapisované pole rozhoduje, jaký konflikt klíč přispívá:

- Pod hrubou politikou `NONE`, `CATALOG` nebo `COLLECTION` jednotlivá pole nemají vliv — dominuje hrubý rozsah (žádné klíče pod `NONE`; jeden klíč katalogu/kolekce jinak). **Přepis na úrovni položky se zde ignoruje.**
- Pod hrubou politikou `ENTITY` každé pole vydává buď svůj vlastní jemný klíč, nebo se vrací k celému klíči entity, podle:
  - **přepisu `ConflictResolutionOverride`** pole (`INHERITED` / `GRANULAR` / `ENTITY`) deklarovaného na schématu atributu / asociovaných dat / reference, a pokud pole dědí,
  - **jemné sady** politiky entity (např. obsahuje `ENTITY_ATTRIBUTE`?).

  `GRANULAR` nastaví tomuto poli vlastní klíč; `ENTITY` jej připne k celému klíči entity; `INHERITED` (výchozí) následuje jemnou sadu. Protože přepis na úrovni položky má vliv pouze pod hrubou politikou `ENTITY`, přepis `GRANULAR` na poli entity s vyhodnocenou politikou `NONE` nedělá **nic** — pro opětovné zapnutí detekce musíte zvýšit *hrubou* politiku, ne pole.

<Note type="question">

<NoteTitle toggles="true">

##### Jak zajistím, aby úpravy *stejného* atributu kolidovaly, ale úpravy *různých* atributů koexistovaly?
</NoteTitle>

Představte si, že dva editoři ukládají `Product` současně: jeden změní `quantity`, druhý změní `name`. Chcete, aby dvě souběžné úpravy **stejného** atributu kolidovaly (aby se aktualizace skladu nikdy tiše neztratila), ale úpravy **různých** atributů mohly koexistovat. Přepínačem je upřesnění `ENTITY_ATTRIBUTE`, deklarované na schématu entity:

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

Nyní každý zápis atributu nese klíč vázaný na *tento atribut* (`quantity of Product #42`) místo na celý produkt a dvě transakce kolidují pouze tehdy, když se jejich klíče shodují:

| Transakce A zapisuje | Transakce B zapisuje | Konflikt? | Proč |
|---|---|---|---|
| `quantity` of #42 | `quantity` of #42 | **ano** | shodný klíč — `quantity of Product #42` |
| `quantity` of #42 | `name` of #42 | ne | různé klíče — nezávislé části stejné entity |
| `name` of #42 | `name` of #42 | **ano** | shodný klíč — `name of Product #42` |
| `quantity` of #42 | `quantity` of #99 | ne | jiná entita |

Jedna jemnost stojí za explicitní zmínku: toto činí *různé* atributy nezávislými, ale **ne** vyjímá žádný atribut z detekce — dva editoři upravující stejný `name` stále kolidují (řádek 3). Záměrně neexistuje per-atributní "vítězí poslední zápis"; nejjemnější výjimka, kterou evitaDB nabízí, je *"kolidovat pouze na stejném atributu,"* a platí symetricky pro každý atribut. Pro úplné vypnutí detekce pro pole musíte snížit *hrubou* politiku na `NONE` (viz varování níže), což ji vypne pro celou entitu, ne pro jedno pole.

Odeberte upřesnění `ENTITY_ATTRIBUTE` (pouhý `new ConflictResolution(ConflictPolicy.ENTITY)`) a každý zápis atributu spadne zpět na klíč celé entity — řádek 2 by pak také kolidoval, protože entita jako celek je jednotkou kolize.

</Note>

<Note type="question">

<NoteTitle toggles="true">

##### Jak uvolním kolizi jen na jednom poli, ale zbytek entity nechám serializovaný?
</NoteTitle>

Výše uvedené schéma přepíná *každý* atribut `Product` na detekci na úrovni atributu. Pokud místo toho chcete, aby entita zůstala serializovaná jako celek, ale uvolnit kolizi na jednom často upravovaném poli — například `description`, které upravuje mnoho editorů nezávisle — deklarujte upřesnění na úrovni položky pomocí `ConflictResolutionOverride` místo na celé entitě:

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

Zde `quantity` (a každé další pole s `INHERITED`) stále koliduje s jakýmkoli souběžným zápisem do zbytku produktu, zatímco dvě úpravy `description` kolidují pouze mezi sebou. Zrcadlový případ — připnutí jednoho kritického pole k celé entitě, zatímco zbytek entity běží na granularitě atributů — použije na toto pole `ConflictResolutionOverride.ENTITY`.

</Note>

##### Mutace schématu

Mutace schématu neumožňují přizpůsobitelné politiky konfliktů a vždy používají stejnou strategii konflikt klíčů: mutace schématu entity zamítají změny stejné kolekce entit a mutace schématu katalogu zamítají změny stejného katalogu.

#### Zahrnutí — hrubá politika vždy vítězí nad jemnější

Detekce konfliktů je založena na **zahrnutí, ne pouze na rovnosti**. Hrubý konflikt klíč koliduje se všemi jemnějšími klíči, které obsahuje, v **obou** časových směrech (bez ohledu na to, která transakce potvrdila jako první). Hierarchie klíčů stoupá `reference-attribute → reference → entity`, `attribute / associated-data / price / hierarchy → entity` a `entity → collection`; klíč `CATALOG` obsahuje vše v katalogu.

To způsobuje, že následující dvojice kolidují, i když obě strany pracují na různých granularitách:

- **smazání entity** vs. jemná aktualizace atributu této entity,
- **změna rozsahu** (přesun entity mezi rozsahy) vs. jemná aktualizace,
- **odstranění reference** vs. aktualizace atributu této reference,
- dvě souběžné **vytvoření** stejného klientem přiřazeného primárního klíče s disjunktními sadami atributů (vytvoření vždy vydává klíč na úrovni entity),
- smazání entity vs. komutativní **delta** zápis.

<Note type="info">

Existují také speciální typy bezpečných mutací, které mohou pomoci minimalizovat konflikt. Nejvhodnější je **"delta" mutace atributu** (přičtení/odečtení hodnoty): dvě delta mutace stejného atributu jsou komutativní, takže spolu nikdy nekolidují. Sáhněte po delta mutacích vždy, když několik transakcí zvyšuje nebo snižuje stejnou horkou hodnotu (počty zásob, čítače), a k absolutním zápisům přistupujte pouze tehdy, když opravdu potřebujete přepsat. Delta, která nese kontrolu rozsahu po aplikaci (například "výsledek musí zůstat ≥ 0"), stále koliduje s jakýmkoli *absolutním* přepisem stejného atributu, protože přepis by zneplatnil rozsahovou podmínku.

</Note>

<Note type="warning">

**`NONE` (vítězí poslední zápis) vypíná detekci konfliktů.** Pod `NONE` se nevytvářejí žádné konflikt klíče (jedinou výjimkou je delta s omezením rozsahu, jejíž kontrola po aplikaci se musí stále provést), takže zápis-zápis konflikty jsou tiše vyřešeny transakcí, která potvrdí jako poslední. Stejné upozornění platí, v užší podobě, pro každé jemné upřesnění: vyjmutí atributu z detekce na úrovni entity znamená, že dvě transakce mohou současně změnit *různé* části stejné entity a obě uspějí, což může narušit invarianty napříč částmi (klasická write-skew anomálie). Nejjemnější granularitu volte pouze pro části, jejichž nezávislost můžete zaručit.

</Note>

#### Diagnostika konfliktu

Když konflikt vrátí transakci zpět, vyhozená `ConflictingCatalogMutationException` hlásí kolidující **konflikt klíč**, **verzi katalogu**, ve které byla kolidující změna potvrzena, **efektivní politiku**, která byla v platnosti, a **vrstvu schématu**, ze které byla vyhodnocena (schéma entity / schéma katalogu / výchozí engine). Díky tomu lze na první pohled poznat, zda rollback způsobil příliš široký výchozí stav nebo záměrně hrubé schéma.

#### Nastavení řešení konfliktů

Výchozí nastavení na úrovni engine je pod `transaction.conflictPolicy` v [konfiguraci serveru](../operate/configure.md). Přijímá objekt s hrubou `policy` a volitelným seznamem `granularity`:

```yaml
transaction:
  conflictPolicy:
    policy: ENTITY
    granularity: [ ENTITY_ATTRIBUTE, PRICE ]
```

Samotná hodnota je přijata jako zkratka pro politiku pouze s hrubým rozsahem (`conflictPolicy: ENTITY`).

### 2. Zápis do write ahead logu

Všechny transakce a jejich mutace v databázích evitaDB jsou nejprve zapsány do [write-ahead logu](https://en.wikipedia.org/wiki/Write-ahead_logging). Write-ahead log (zkráceně WAL) je podrobněji popsán v [článku o úložném modelu](storage-model.md#write-ahead-log-wal). Transakce jsou do WAL přidávány v pořadí svých verzí katalogu, takže verze katalogu každé transakce je vždy větší než předchozí. Transakce je trvalá — a obnovitelná po pádu — jakmile byl WAL zapsán na disk.

Procesor transakcí nečeká na toto zapsání, než vezme další transakci. Přidá transakci do WAL a pokračuje, zatímco samostatný úkol zapíše WAL na disk a teprve poté označí pokryté transakce jako trvalé. Vše, co je přidáno během jednoho zápisu na disk, je zapsáno při dalším zápisu, takže jedno synchronizované zapsání zařízení obslouží celou dávku transakcí (technika známá jako *group commit*). Při zatížení to znamená, že potvrzení může čekat o něco déle na konci fronty, výměnou za propustnost potvrzení, kterou neomezuje cena jednoho zápisu na disk na transakci. Pokud zápis WAL selže, katalog přestane přijímat další potvrzení, protože žádné z nich by nemohlo být trvalé.

<Note type="info">

Dokud je transakce otevřená, její mutace jsou zaznamenávány do vlastního WAL — "izolovaného" WAL — takže souběžné transakce mohou zaznamenávat své mutace paralelně bez vzájemného blokování. Izolovaný WAL je uchováván v oblasti paměťového bufferu mimo heap, kterou si každý katalog rezervuje pro tento účel (`transactionMemoryBufferLimitSizeBytes`, rozděleno na `transactionMemoryRegionCount` oblastí, viz [konfigurace transakcí](../operate/configure.md#konfigurace-transakcí)). Když není žádná oblast volná nebo transakce překročí svou oblast, izolovaný WAL pokračuje v dočasném souboru v `transactionWorkDirectory`, což je pomalejší. Při potvrzení je izolovaný WAL připojen do sdíleného WAL katalogu jako jeden blok, bez deserializace jeho mutací, a jeho oblast nebo soubor je uvolněn.

**Poznámka:** Usnadnili jsme si život tím, že jsme vynutili jednoho zapisovatele pro všechny datové soubory. Jinými slovy, to znamená, že můžeme zpracovávat transakce sekvenčně. Pokud bychom věděli, že transakce zapisují do nepřekrývajících se datových souborů, mohli bychom data zapisovat paralelně. Protože však toto není očekávaný běžný případ, rozhodli jsme se to neimplementovat.

</Note>

WAL se neúčastní standardního [procesu kompakce](storage-model.md#čištění-nepořádku), takže by rostl neomezeně. Proto je nastaven práh pro omezení maximální velikosti souboru WAL. Pokud je práh dosažen, evitaDB začne zapisovat do samostatného souboru (segmentu), ale původní soubor ponechá na místě. Jedna transakce musí být vždy plně zapsána do stejného WAL segmentu, takže transakce větší než nastavený limit je odmítnuta s <SourceClass>evita_api/src/main/java/io/evitadb/api/exception/TransactionTooBigException.java</SourceClass>. Počet uchovávaných WAL souborů je omezen a soubor je odstraněn až poté, co každá transakce v něm je pokryta publikovaným [checkpointem](#5-checkpoint) — do té doby je WAL jedinou trvalou kopií těchto změn, takže limit může být dočasně překročen.

WAL soubory jsou klíčovou součástí databáze a používají se k následujícím účelům:

* aplikace zmeškané potvrzené transakce do indexů na primárním uzlu (obnova po pádu).
* replikace změn na čtecí uzly v budoucím [clusterovém nasazení](#horizontální-škálování).
* [záloha a obnova v čase (PITR)](../operate/backup-restore.md)
* [zachycení změn dat (CDC)](../use/api/capture-changes.md) — streamování změn do externích systémů
* auditování v evitaLab

Až do tohoto bodu, pokud dojde k výjimce, je transakce efektivně vrácena zpět a ostatní transakce pokračují — s jednou výjimkou: když nelze WAL zapsat na disk, katalog přestane přijímat potvrzení, jak je popsáno výše.

### 3. Zpracování obsahu WAL

V této fázi čteme nezpracovaný obsah WAL a přehráváme jeho mutace na aktuální verzi katalogu, aplikujeme je do indexů a zapisujeme změněné datové záznamy a stránky indexu do datových souborů. Tyto změny jsou izolované a stále neviditelné ostatním čtenářům. Tato fáze pracuje v režimu "časového okna", což znamená, že se snaží přehrát co nejvíce transakcí v jednom kole, omezeném `flushFrequencyInMillis`. Když je dosaženo časového limitu nebo byl zpracován celý obsah WAL, procesor transakcí sloučí změny všech přehrávaných transakcí najednou do nové instance datové struktury katalogu s konkrétní verzí (tj. verzí poslední zpracované transakce). Tato nová instance je poté předána do další fáze. Datové soubory jsou zapsány v rámci kola, ale na disk jsou zapsány až při dalším [checkpointu](#5-checkpoint).

Engine nikdy nepřeskočí potvrzenou transakci uloženou ve WAL. Pokud přehrání transakce selže, změny kola jsou zahozeny a kolo se zkouší znovu: úloha na pozadí to opakuje krátce poté — opakovaně, pokud příčina vypadá přechodně, například když konec WAL ještě nelze přečíst — a každá nově potvrzená transakce spustí další pokus. Přehrání, které stále selhává, proto zadržuje všechny pozdější transakce, což značí chybu v databázovém engine, kterou je třeba analyzovat a opravit.

Pokud k chybě dojde při zápisu změn kola do datových souborů nebo při slučování do nové instance katalogu, opakování kola nepomůže, takže engine pozastaví zpracování transakcí pro tento katalog: další potvrzení jsou odmítnuta a potvrzení již čekající ve frontě selžou. Čtenáři nejsou ovlivněni; nadále obsluhují poslední verzi katalogu, která byla úspěšně zpracována. Log uvádí, která ze dvou situací nastala. Buď se selhaná verze nikdy nedostala na disk, který je neporušený na verzi, která se stále obsluhuje, a znovunačtení katalogu přehraje transakci z WAL; nebo selhaná verze již byla na disku, v takovém případě ji musí ověřit před znovunačtením katalogu a může být nutná obnova ze zálohy.

<Note type="info">

Úložný model evitaDB je striktně pouze přidávací. Jakmile je záznam zapsán do datového souboru, nelze jej změnit ani smazat. Toto zásadní rozhodnutí nám umožňuje vyhnout se složitosti synchronizace mezi zapisovacími a čtecími vlákny. Záznamy v souboru jsou lokalizovány pomocí ukazatelů uložených v indexech. Pokud v indexu není na záznam ukazatel, je záznam považován za odpad a je automaticky odstraněn při příští kompakci.

</Note>

### 4. Propagace nové verze katalogu

Tato fáze je velmi rychlá a spočívá jednoduše v nahrazení kořenového ukazatele "aktuální" instance katalogu nově vytvořenou. Jakmile je dokončena, nově vytvořená sezení vidí změny provedené ve zpracovaných transakcích a potvrzení čekající na `WAIT_FOR_CHANGES_VISIBLE` jsou uvolněna. Stará instance katalogu není ihned odstraněna, ale je držena v paměti, dokud nejsou všechna sezení používající tuto verzi katalogu uzavřena (jak vyžaduje úroveň snapshot isolation). Jakmile již žádné sezení starou instanci nepoužívá, je odstraněna z paměti a poté ji převezme garbage collector Javy.

### 5. Checkpoint

Zpřístupnění nové verze katalogu ještě neznamená, že datové soubory jsou trvalé: bajty zapsané ve fázi 3 mohou stále být v page cache operačního systému. Checkpoint je zapíše na disk a poté zapíše [bootstrap záznam](storage-model.md#zaváděcí-soubor), který na ně ukazuje — jediný akt, který způsobí, že se nový stav stane tím, ze kterého katalog po restartu startuje. Checkpointy běží každých `checkpointIntervalInMillis` (výchozí každou sekundu) nebo na konci každého kola, pokud je interval nastaven na `0`.

Tím není oslabena žádná záruka daná klientovi. Potvrzené potvrzení je trvalé, protože je ve WAL, ne proto, že byly datové soubory checkpointovány: vše, co bylo zapsáno po posledním checkpointu, je po restartu přehráno z WAL. To, co interval mění, je retence WAL a čas přehrání po restartu výměnou za propustnost zápisu — checkpoint stojí pevný počet zápisů na disk bez ohledu na to, kolik transakcí pokrývá. Nastavení nemá vliv, pokud je `storage.syncWrites` vypnuto.

## Horizontální škálování

<Note type="warning">

Distribuovaný režim evitaDB je stále ve fázi vývoje (viz [issue #109](https://github.com/FgForrest/evitaDB/issues/109)).

</Note>

evitaDB je navržena pro prostředí s převahou čtecích operací, takže v distribuovaném režimu bude existovat pouze jeden zapisovač: jeden uzel leader bude přijímat všechny zápisy a udržovat primární [WAL](storage-model.md#write-ahead-log-wal), zatímco repliky budou tento WAL streamovat a přehrávat lokálně. Jakmile transakce dosáhne fáze [propagace katalogu](#4-propagace-nové-verze-katalogu) na leaderu, její mutace budou streamovány do replik. Všechny konflikty jsou řešeny na leaderu před zápisem transakce do WAL, takže se očekává, že každá replika úspěšně přehraje každou mutaci.

Uzel budou koordinovat pomocí [Viewstamped Replication](https://dspace.mit.edu/handle/1721.1/71763), replikačního protokolu postaveného na jednom primárním uzlu, který v případě selhání přebírají repliky — model, který odpovídá výše popsanému návrhu s jedním zapisovačem:

- informace o topologii clusteru budou verzované a ukládány ve stavu enginu, který se bude měnit pouze na leaderu
- leader si udrží své vedení pomocí zamčeného zámku; pokud se mu nepodaří obnovit zámek nebo havaruje, jakákoli replika, která získá sdílený zámek, může zahájit převzetí vedení
- transakce budou nést epochu, aby bývalý leader nemohl pokračovat v zápisu po převzetí novým leaderem
- evitaDB definuje obecné API pro tento protokol, s počáteční implementací pro Kubernetes

Klienti budou používat dva endpointy: `evita-ro` pro read-only sezení a `evita-rw` pro read-write sezení. Když leader selže, bude odstraněn z endpointu `evita-rw` a nový leader se tam zaregistruje, jakmile si sladí svůj stav. Do té doby bude cluster poskytovat pouze čtení, takže klient, jehož read-write spojení se přeruší, se bude muset znovu připojit a operaci zopakovat.

Nový replikační uzel začne z binární kopie datových souborů jiného uzlu, očištěné od zastaralých záznamů stejným způsobem jako [aktivní záloha](storage-model.md#zálohování-a-obnovení), a poté dožene zpoždění přehráváním WAL. Protože datové soubory jsou pouze přidávací (append-only), uzel poskytující kopii nebude muset pozastavit své vlastní zpracování transakcí, a protože kopie probíhá na "binární úrovni", přidání repliky bude poměrně rychlý proces.

## Paralelní izolace transakcí podrobně

Je třeba řešit dvě oblasti související s transakcemi:

1. datová část záznamu (payload)
2. indexy odkazující na tato data

### Izolace necommitnutých datových částí záznamu

Necommitnuté transakce uchovávají své změny na dvou místech, která jsou uvolněna při ukončení transakce (ať už commit nebo rollback): mutace jsou zaznamenány v izolovaném WAL transakce (viz [WAL persistence](#2-zápis-do-write-ahead-logu)), který žije mimo heap a přetéká do dočasného souboru, a změněné indexové struktury a datové části záznamů jsou uchovávány v diff vrstvách na Java heapu. Dlouhé transakce s velkými datovými částmi mohou aktuálně ovlivnit zdraví databázového enginu, proto doporučujeme se takovým transakcím vyhýbat.

<Note type="warning">

Diff vrstvy se nacházejí na Java heapu spolu se všemi ostatními klíčovými datovými strukturami evitaDB. Pokud je transakce velmi velká, může spotřebovat veškerou dostupnou paměť, což způsobí `OutOfMemoryError` a ovlivní zbytek systému, včetně read-only sezení. Abychom tomu předešli, musíme omezit rozsah transakce. Získání informací o velikosti datových struktur však není na [Java platformě](https://dzone.com/articles/java-object-size-estimation-measuring-verifying) jednoduché a lze získat pouze hrubý odhad. Plánujeme vypočítat odhad velikosti transakce a omezit celkovou velikost transakce i celkovou velikost všech paralelně zpracovávaných transakcí, abychom zabránili vyčerpání veškeré volné paměti. Toto je však stále ve vývoji - [viz issue #877](https://github.com/FgForrest/evitaDB/issues/877).

</Note>

### Izolace změn v paměťových indexech

Druhá část — indexy — je místem, kde spočívá veškerá složitost. Často používaným přístupem v databázích je mechanismus zamykání tabulek/řádků nebo číslo ID transakce uložené vedle ukazatele na záznam v B-stromu. To se konzultuje, když má být záznam čten/aktualizován v konkrétní transakci (viz [Goetz Graefe Modern B-Tree Techniques](https://doi.org/10.1561/1900000028) nebo tým Helsinské univerzity [Concurrency Control for B-Trees with Differential Indices](https://doi.org/10.1109/IDEAS.2000.880589)).

Protože všechny indexy držíme v paměti, uchovávání 8B `catalogVersion` vedle každého záznamu by vyžadovalo hodně paměti, a proto můžeme použít jiný přístup: softwarová transakční paměť. Myšlenka je udržovat původní datovou strukturu neměnnou a vytvořit diff vrstvu, která se aplikuje za běhu při čtení změněných dat, ale pouze vláknem, které obsluhuje otevřenou transakci. Tímto způsobem se vyhneme zamykání indexů a umožníme více transakcím současně číst a zapisovat do sdílené "neměnné" základny.

Naše indexy se skládají z několika transakčních datových struktur, které jsou podrobněji vysvětleny v [referenční sekci](#transakční-datové-struktury).

#### Softwarová transakční paměť

Izolujeme souběžné aktualizace indexů prováděné různými vlákny, umístěním do samostatných paměťových bloků ve formě read-write diff overlaye, který obaluje původní, neměnnou datovou strukturu. Když vlákno čte data během transakce, přistupuje k nim přes overlay, který v reálném čase aplikuje diff, což transakci umožňuje dynamicky vidět vlastní změny. Pokud v transakci nejsou žádné aktualizace, nejsou ani diff vrstvy, což znamená, že transakce čte přímo z podkladové neměnné datové struktury. Diff overlaye jsou uloženy v ThreadLocal objektu vázaném na vlákno zpracovávající konkrétní transakci, takže transakce nemohou vidět změny ostatních. Tento přístup se často označuje jako softwarová transakční paměť [STM](https://en.wikipedia.org/wiki/Software_transactional_memory).

##### Atomické transakce

Jediný způsob, jak učinit transakční změny atomickými, je shromáždit všechny změny do volatilní diff vrstvy, kterou používá pouze konkrétní transakce. Během otevřené transakce tato vrstva umožňuje číst vlastní změny; samotné mutace jsou zaznamenány v izolovaném WAL. Při commitu je vrstva splnila svůj účel a je zahozena — změny jsou aplikovány do sdíleného katalogu ve [fázi 3](#3-zpracování-obsahu-wal), kde jsou mutace jedné nebo více commitnutých transakcí přehrány z WAL na nejnovější verzi katalogu, opět do diff vrstev, a najednou sloučeny do nové instance katalogové datové struktury (tj. nové instance aktualizovaných kolekcí entit, indexů atd.). Tato nová instance pak nahradí aktuální instanci katalogu jediným atomickým přepnutím reference.

<Note type="info">

Ačkoli uvádíme, že celá katalogová datová struktura bude reinstancována, není to úplně pravda. Pokud by tomu tak bylo, transakce by byly příliš nákladné pro velké datové sady a tento mechanismus by nebyl proveditelný. Ve skutečnosti vytváříme nové instance pouze pro změněné části katalogových datových struktur a samotného katalogu. Představte si katalogovou datovou strukturu jako strom, s instancí katalogu nahoře a všemi vnitřními daty jako orientovaným acyklickým grafem. Uvědomíte si, že nové instance jsou potřeba pouze pro změněnou datovou strukturu samotnou a všechny její "rodiče" směrem k instanci katalogu nahoře v grafu. Tato technika se nazývá [path copying](https://en.wikipedia.org/wiki/Persistent_data_structure#Path_copying).

</Note>

Pokud je transakce vrácena zpět (rollback), jednoduše zahodíme celý paměťový blok diff vrstvy z ThreadLocal proměnné, uvolníme její izolovaný WAL a necháme zasáhnout garbage collector Javy.

<Note type="info">

Přístup s diff vrstvou se nepoužívá ve speciálním případě <SourceClass>evita_store/evita_store_key_value/src/main/java/io/evitadb/store/offsetIndex/OffsetIndex.java</SourceClass>. Tento index sleduje pozici každého záznamu v datovém souboru v jedné mapě a poskytuje rychlý přístup O(1) k datovým záznamům. Místo diff vrstvy udržuje jednu neměnnou [persistentní hash mapu](https://en.wikipedia.org/wiki/Hash_array_mapped_trie) pozic záznamů pro každou uchovávanou verzi katalogu. Nová verze kopíruje pouze tu část mapy, která se změnila, a zbytek sdílí se svým předchůdcem, takže uchovávání mnoha verzí stojí málo paměti. Sezení zaměřené na starší verzi katalogu jednoduše čte mapu nejnovější verze, která nepřevyšuje jeho vlastní — jeden bezlockový lookup. Verze, které již žádné sezení nepoužívá, jsou uvolněny při publikování další verze.

</Note>

##### Prevence ztráty aktualizací

Klíčovým problémem popsaného přístupu je, že aktualizace mohou být snadno ztraceny, pokud diff vrstva není aplikována na původní datovou strukturu a zahrnuta do procesu nové instanciace katalogu.

Abychom tomuto problému předešli, sledujeme každou diff vrstvu vytvořenou v konkrétní transakci a označíme je jako spotřebované instančním procesem při commitu transakce. Nakonec na konci transakce ověříme, že všechny diff vrstvy byly označeny jako zpracované; pokud ne, je vyhozena výjimka a transakce je vrácena zpět. To připomíná [podvojné účetnictví](https://www.investopedia.com/terms/d/double-entry.asp), kde každá kladná operace musí být doprovázena zápornou.

Takové problémy se vyskytují během vývoje, proto musí existovat způsob, jak tyto problémy identifikovat a vyřešit. To je však velmi složité, protože může existovat tisíce diff vrstev a přiřadit konkrétní vrstvu jejímu tvůrci/vlastníkovi je náročné. Proto při vytvoření diff vrstvy přiřazujeme jedinečné ID verze transakčního objektu a zahrnujeme jej do výjimky vyvolané pro nesebrané diff vrstvy. Když problémovou transakci replikujeme v testu, diff vrstva opakovaně získá stejné ID verze a můžeme přesně vystopovat okamžik a místo jejího vzniku pomocí podmíněného breakpointu ve třídě generátoru ID verzí.

##### Testování

Integrita datových struktur je pro databázi zásadní. Kromě standardních jednotkových testů je vždy jeden "generační" test využívající přístup [property based testing](https://en.wikipedia.org/wiki/Property_testing). Tyto testy používají dvě datové struktury: naši testovanou STM implementaci a [test double](https://en.wikipedia.org/wiki/Test_double) reprezentovanou dobře prověřenou externí implementací. Například v generačním testu datové struktury <SourceClass>evita_engine/src/main/java/io/evitadb/index/map/TransactionalMap.java</SourceClass> používáme jako test double implementaci JDK HashMap.

Testovací sekvence je vždy podobná.

1. na začátku testu jsou vytvořeny instance testované i test double struktury
2. obě jsou naplněny stejnými počátečními náhodnými daty
3. v iteraci s náhodným počtem opakování:
   - je vybrána náhodná operace a provedena s náhodnou hodnotou na obou instancích (např. "vložit hodnotu X" nebo "odstranit hodnotu Y")
   - test ověří, že změny jsou ihned viditelné na testované instanci
   - transakce je commitnuta
4. po commitu jsou obsahy obou datových struktur porovnány a musí být shodné
5. nové instance datových struktur jsou vytvořeny s počátečními daty převzatými z výsledku commitu
6. kroky 3-5 se opakují, dokud nevyprší časový limit; každý běh používá nové náhodné semínko, které je reportováno, aby bylo možné selhání přesně reprodukovat

Jakmile tento generační test běží několik minut bez problémů, můžeme si být jisti, že STM datová struktura je správně implementována. Vždy však existuje malá šance, že samotný test je chybný. [Quis custodiet ipsos custodes?](https://en.wikipedia.org/wiki/Quis_custodiet_ipsos_custodes%3F)

## Transakční datové struktury

Naše indexy jsou složeny z malého počtu transakčních datových struktur. Protože původní instance musí zůstat nezměněná pro ostatní čtenáře, náklady commitu závisí na tom, kolik struktury je třeba zkopírovat. Struktury, které drží velká nebo často měněná data — B+ stromy, persistentní hash mapy a bitmapy — proto sdílí vše, co se nezměnilo, s předchozí verzí a kopírují pouze části dotčené transakcí, takže náklady commitu jsou úměrné velikosti změny, nikoli velikosti indexu. Stejná granularita se promítá i na disk: velký index založený na stromu je uložen jako samostatné listové stránky a commit přepisuje pouze stránky, které změnil.

### Transakční pole (seřazené)

<SourceClass>evita_engine/src/main/java/io/evitadb/index/array/TransactionalIntArray.java</SourceClass> napodobuje chování obyčejného pole primitivních čísel `int`. Pole je přirozeně seřazené a neumožňuje duplicitní hodnoty. Proto při jakémkoli vkládání/odstraňování pole ví, které indexy budou interně ovlivněny. Není možné nastavit hodnotu na index předaný z vnější logiky. Databáze jej používá pro malé množiny ID záznamů, například potomky uzlu v hierarchickém indexu.

V transakčním režimu jdou všechny aktualizace do transakční vrstvy, která zachytává:

- vkládání na určité indexy do interního pole vložených hodnot
- mazání na určité indexy do interního pole odstraněných indexů.

S využitím těchto informací může STM pole sestavit nové pole kombinující původní hodnoty se všemi změnami. Aby se zabránilo vytváření nového pole (a alokacím paměti) při každé operaci, existují optimalizované metody, které pracují přímo na diffu:

* `contains`
* `getLength`
* `isEmpty`

### Transakční neuspořádané pole

Tato verze transakčního pole se liší od [předchozí](#transakční-pole-seřazené) tím, že není seřazená a umožňuje klientovi ovládat pozici, na kterou jsou nové hodnoty vkládány nebo stávající odebírány. Hodnoty zůstávají unikátní. Databáze používá jedinou implementaci této struktury: <SourceClass>evita_engine/src/main/java/io/evitadb/index/array/TransactionalUnorderedIntArray.java</SourceClass>, která uchovává pořadí záznamů v sort a chain indexech.

Pole nemá vlastní diff vrstvu. Je to fasáda nad dvěma koordinovanými [B+ stromy](#b-strom): *strom pozic*, který uchovává hodnoty v jejich logickém pořadí a odpovídá na poziční dotazy počítáním přes své uzly, a *index hodnot*, který mapuje každou hodnotu na její místo ve stromu pozic. Oba stromy izolují transakční změny stejným způsobem jako každý B+ strom, takže vkládání, odebírání a vyhledávání pozice hodnoty (`indexOf`) trvá O(log N), bez realokace celého pole.

### Transakční mapa

Třída <SourceClass>evita_engine/src/main/java/io/evitadb/index/map/TransactionalMap.java</SourceClass> napodobuje chování rozhraní Java `java.util.Map`, což umožňuje obsahovat libovolné páry klíč/hodnota. V tomto případě je implementace přímočará: diff vrstva obsahuje množinu všech klíčů odstraněných z původní mapy a také mapu všech klíč/hodnota párů, které byly aktualizovány nebo vloženy do mapy.

Když logika zkouší získat hodnotu z mapy, nejprve se konzultuje diff vrstva, aby se zjistilo, zda klíč existuje v původní mapě bez příkazu k odstranění v diff vrstvě, nebo zda byl přidán do vrstvy. Iterátor položek/klíčů/hodnot nejprve iteruje přes všechny existující, neodstraněné položky a poté přes položky přidané do diff vrstvy.

Obyčejná transakční mapa při commitu znovu sestaví celou svou podkladovou mapu. Mapy, které jsou velké nebo se často mění, používají místo toho persistentní variantu postavenou na [CHAMP](https://michael.steindorfer.name/publications/oopsla15.pdf) hash trie: během transakce připraví stejný diff, ale při commitu jej aplikuje na neměnný snapshot tím, že kopíruje pouze cesty ke změněným klíčům a zbytek sdílí, takže náklady commitu jsou úměrné počtu změněných klíčů, nikoli velikosti mapy.

### Transakční množina

Třída <SourceClass>evita_engine/src/main/java/io/evitadb/index/set/TransactionalSet.java</SourceClass> napodobuje chování rozhraní Java `java.util.Set`. V tomto případě je implementace přímočará: diff vrstva obsahuje množinu všech klíčů odstraněných z původní množiny a také množinu přidaných klíčů.

### Transakční bitmapa

Bitmapa je množina unikátních celých čísel v rostoucím pořadí. Tato datová struktura je podobná [transakčnímu poli](#transakční-pole-seřazené), ale je omezena pouze na celá čísla a umožňuje mnohem rychlejší operace s množinou čísel. Je postavena na [RoaringBitmap](https://github.com/RoaringBitmap/RoaringBitmap). Důvody pro použití této datové struktury jsou uvedeny v [kapitole o vyhodnocování dotazů](https://evitadb.io/research/in-memory/thesis#boolean-algebra). evitaDB používá vlastní fork této knihovny, synchronizovaný s upstream projektem, a skrývá jej za rozhraním <SourceClass>evita_engine/src/main/java/io/evitadb/index/bitmap/Bitmap.java</SourceClass>, takže zbytek kódu nikdy nepracuje přímo s implementací bitmapy.

<SourceClass>evita_engine/src/main/java/io/evitadb/index/bitmap/TransactionalBitmap.java</SourceClass> zachytává vkládání a mazání v diff vrstvě místo jejich aplikace na původní bitmapu. Když je bitmapa potřeba číst, aktuální obsah se spočítá za běhu aplikací vkládání pomocí booleovského OR a mazání pomocí booleovského AND NOT; výsledek je cachován pro následná čtení až do dalšího zápisu.

RoaringBitmap interně rozděluje číselný rozsah do samostatných kontejnerů. Náš fork toho využívá: výsledek takové operace i klon sdílí každý kontejner, který zůstává nezměněn, se svým zdrojem a kopíruje kontejner pouze v okamžiku, kdy má být změněn. Vytvoření nové verze bitmapy tak stojí paměť úměrnou počtu kontejnerů, kterých se transakce dotkla, nikoli velikosti celé bitmapy.

### B+ strom

Jedná se o standardní implementaci B+ stromu s transakční diff vrstvou. Každý změněný uzel stromu — měněný list a řetězec jeho rodičů až ke kořeni — získá svou vlastní transakční kopii, která odkazuje na původní, nezměněné uzly všude jinde. Nový strom je materializován v okamžiku commitu. Celý proces připomíná copy-on-write datové struktury, ale kopírované bloky jsou poměrně malé ve srovnání s celým stromem.

evitaDB používá rodinu B+ stromů, které se liší typy svých klíčů a hodnot, takže primitivní klíče a hodnoty nejsou nikdy boxovány. Uchovávají hodnoty filtrů, unikátních, rozsahových a sort indexů a cenové záznamy — všude, kde je potřeba seřazené pořadí klíčů. Strom, který přesahuje jeden list, je také perzistentní po jednotlivých listech, takže commit zapisuje pouze listové stránky, které změnil.

### Sekvence

evitaDB používá několik sekvencí pro přiřazování unikátních, monotónně rostoucích identifikátorů různým objektům. Tyto sekvence nejsou součástí transakčního procesu a jejich průběh není vracen zpět. Všechny sekvence jsou interně implementovány buď jako `AtomicLong` nebo `AtomicInteger`, což umožňuje získávat inkrementované hodnoty thread-safe způsobem.

Nepředpokládáme podporu režimu více zapisovačů v [distribuovaném nasazení](#horizontální-škálování), což znamená, že můžeme bezpečně používat interní atomické typy Javy pro správu sekvencí, protože nová čísla bude vždy vydávat pouze jeden leader uzel (JVM).

Sekvence spravované evitaDB jsou:

* sekvence typů entit: přiřazuje nové ID každé kolekci entit, což umožňuje adresovat kolekci malým číslem místo duplikace a zvětšování velikosti řetězce
* sekvence primárních klíčů entit: přiřazuje nové ID každé vytvořené entitě, pokud schéma entity vyžaduje automatické přiřazení primárního klíče
* sekvence primárních klíčů indexů: přiřazuje nové ID každému vytvořenému internímu indexu
* sekvence ID cen: přiřazuje nové interní ID každé vytvořené ceně

Transakce nejsou číslovány sekvencí; každá transakce je identifikována náhodným UUID.