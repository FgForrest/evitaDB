---
title: Hromadné vs. inkrementální indexování
perex: 'evitaDB je navržena jako rychlá, transakční databáze optimalizovaná pro čtení, která odlehčuje práci primárnímu datovému úložišti, jímž bývá obvykle nějaká relační databáze. Očekává se proto, že bude fungovat ve dvou odlišných fázích: počáteční indexace velké datové sady a následná údržba indexu po celou dobu její životnosti. Tyto dvě fáze mají odlišné požadavky, a proto jsou řešeny zvláštním způsobem.'
date: '24.8.2025'
author: Ing. Jan Novotný
translated: 'true'
commit: '696dfab673529394c2516e29dd8c9ad5d249e2cc'
---
## Hromadné indexování (fáze WARM-UP)

Hromadné indexování slouží k rychlému zpracování velkého objemu zdrojových dat z externího úložiště. V této počáteční fázi katalog nepotřebuje podporu transakcí ani souběžný přístup. Jediným cílem je indexovat co nejvíce dat v co nejkratším čase. Pro tuto fázi platí:

1. Najednou může mít otevřenou relaci jen jeden klient.
2. Neexistují žádné transakce – skupinu zápisů nelze potvrdit ani zahodit jako celek. *Jednotlivý* zápis entity je však stále atomický, takže v případě chyby v průběhu zápisu nezůstane nic nedokončeného (viz [Atomicita jednotlivých zápisů](#atomicita-jednotlivých-zápisů)).
3. Databáze drží změny indexů v paměti a na disk je zapíše při uzavření relace. Pokud havaruje, ztratí se všechny zápisy od posledního uzavření relace.
4. Pokud změny po selhání nelze vrátit jednotlivě, databáze katalog deaktivuje. Při další aktivaci se katalog vrátí do posledního publikovaného stavu (viz [Selhání, která vyžadují obnovu katalogu](#selhání-která-vyžadují-obnovu-katalogu)).

<Note type="info">

Velikost bloku zapsaného v jedné relaci určuje kompromis mezi rychlostí importu a objemem dat, o která můžete přijít. Změny indexů se zapíšou na disk až při uzavření relace. Když relaci pravidelně uzavíráte, vytváříte kontrolní body: dokončené bloky zůstanou uložené a při havárii přijdete nanejvýš o rozpracovaný blok. Každé uzavření ale zpomaluje import, protože databáze musí shromáždit a uložit změněné části všech dotčených indexů. Čím víc dat už katalog obsahuje, tím víc práce tento krok stojí. Celou datovou sadu naimportujete nejrychleji v jediné relaci, protože většina této režie odpadne. Až do konce ale zůstávají všechny změny v paměti a postupně zabírají víc místa. Pokud kvůli havárii nebo nedostatku paměti o relaci přijdete, musíte začít znovu. Když databáze odmítne jen zápis jedné entity, vrátí zpět pouze tento zápis a import pokračuje (viz [Atomicita jednotlivých zápisů](#atomicita-jednotlivých-zápisů)). U krátkého importu, který snadno zopakujete, použijte jeden velký blok. U dlouhého importu relaci pravidelně uzavírejte, abyste při havárii nepřišli o všechnu práci.

</Note>

Po dokončení počátečního indexování klient ukončí fázi WARM-UP uzavřením relace a mutací `MakeCatalogAlive`, která přepne katalog do fáze ALIVE (viz následující kapitola). <LS to="j">Rozhraní <SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaContract.java</SourceClass> k tomu nabízí metodu `goLiveAndClose`. Do fáze ALIVE můžete přepnout i metodou `makeCatalogAlive` v rozhraní <SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaContract.java</SourceClass>.</LS>

## Inkrementální indexování (fáze ALIVE)

Ve fázi inkrementálního indexování průběžně promítáme změny z primárního datového úložiště do evitaDB. Více klientů může mít otevřené relace současně. Některé slouží jen ke čtení, jiné i k zápisu. Každá relace s povoleným zápisem vymezuje transakci, jejíž změny můžete atomicky potvrdit nebo vrátit zpět (podrobnosti o ACID viz [kapitola o transakcích](transactions.md)). Zápis je výrazně pomalejší než při hromadném indexování, protože databáze musí zajišťovat integritu transakcí, souběžný přístup a trvalost změn. Čtení zůstává stejně rychlé.

## Atomicita jednotlivých zápisů

Databáze zpracovává každý zápis jako jeden celek: volání [`upsertEntity`](../use/api/write-data.md#upsert) nebo [`deleteEntity`](../use/api/write-data.md#odstraňování) i všechny změny indexů, které z něj plynou (atributy, reference, fasety, ceny, umístění v hierarchii a reflektované reference). Zápis je atomický a chová se stejně v **obou** fázích.

Pokud se mutace entity nepodaří dokončit, databázový stroj vrátí zpět právě ty změny, které při ní stihl provést. K tomu může dojít například při porušení omezení jedinečnosti nebo jiného pravidla konzistence, když už databáze zapsala některé položky indexu. Databáze tyto položky odstraní, uvolní rezervované unikátní hodnoty a obnoví uložené tělo entity do stavu před voláním. Po nedokončeném zápisu tak nezůstane třeba osiřelá faseta nebo neexistující cena v indexu.

Neúspěšné volání vyhodí výjimku a relace zůstane použitelná. Výjimku můžete zachytit, zápis problematické entity přeskočit nebo zopakovat a pokračovat v zápisu zbytku dat. Kvůli jednomu odmítnutému zápisu entity nemusíte změny napravovat na straně klienta ani znovu sestavovat katalog.

Ve fázi ALIVE selhání neovlivní zbytek transakce. Dříve zapsané entity zůstanou platné a při potvrzení transakce se zveřejní právě ty entity, jejichž zápis uspěl. Pokud transakci vrátíte zpět, jako obvykle se zahodí všechny její změny.

Primární klíč přidělený při neúspěšném zápisu databáze záměrně znovu nepoužije. Sekvence primárních klíčů zaručují jedinečnost a připouštějí mezery. Po vrácení zápisu proto zůstane v číslování neškodná mezera.

## Selhání, která vyžadují obnovu katalogu

[Neúspěšný zápis jedné entity](#atomicita-jednotlivých-zápisů) vrátí databáze samostatně, takže přijdete jen o zápis této entity. Některá selhání mají širší dopad. Při hromadném indexování se po nich katalog vždy vrátí do posledního publikovaného stavu.

K obnově katalogu vedou čtyři případy:

- **Změna schématu neprojde validací.** Databáze ověřuje schéma katalogu jako celek při uzavření relace, protože se běžně sestavuje ve více krocích a průběžné stavy nemusí být platné. Například reflektovanou referenci můžete deklarovat ještě před referencí, kterou zrcadlí. Než databáze změnu odmítne, už ji promítla do všech dotčených kolekcí entit.
- **Indexační výraz nelze zkompilovat.** Na konci každé změny schématu evitaDB pro každý dotčený typ entity zkompiluje výrazy `facetedPartially`, `bucketedPartially`, `assignedWhen` a výrazy pro hodnoty histogramu do triggerů, které udržují indexy aktuální. Některé definice odmítne až v tomto kroku. Například když výraz pro hodnotu histogramu čte atribut, který referencovaný typ entity nemá, číselná výchozí hodnota se nevejde do typu atributu nebo podmínku nelze převést na filtr. V té chvíli už databáze promítla změnu do všech dotčených kolekcí entit.
- **Selhání při zápisu shromážděných změn** při uzavření relace.
- **Selhání při vracení zápisu jedné entity**, kdy operace vrácení vyhodí výjimku.

Ve všech těchto případech katalog přestane přijímat zápisy a publikovat změny. Tím chrání data na disku od chvíle, kdy databáze selhání zjistí. Databázový stroj pak katalog přepne do *neaktivního* stavu (viz [Správa databázového stroje](../use/api/control-engine.md)). <LS to="j">Opětovná aktivace metodou `activateCatalog` v rozhraní <SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaContract.java</SourceClass> načte</LS><LS to="e,r,g,c">Opětovná aktivace načte</LS> poslední publikovaný stav z disku. Je to stav, který databáze naposledy uložila při uzavření relace nebo už v jejím průběhu při změně schématu na úrovni kolekce. Schéma a indexy v tomto stavu jsou navzájem konzistentní, protože databáze publikuje změny, až když schéma projde validací. Všechny pozdější zápisy musíte zopakovat.

Deaktivace katalogu je sama o sobě operací na úrovni databázového stroje. Ten ji odmítne, pokud už pro stejný katalog probíhá jiná taková operace. Když deaktivaci nemůže dokončit, katalog dál odmítá všechny zápisy i publikování změn. Po restartu databázový stroj načte stejný publikovaný stav, jaký by načetl při aktivaci. V logu serveru uvidíte, která z těchto dvou situací nastala.

### Proč se obnovuje celý katalog

Hromadné indexování je rychlé právě proto, že vynechává mechanismy potřebné k tomu, aby šlo obnovit jen dotčenou část katalogu.

Ve fázi WARM-UP není žádná transakce, kterou by šlo vrátit zpět. Při aktualizaci schématu entity databáze nejprve
zpracuje podřízené mutace, ověří složené definice a jmenné prostory, naváže reference a zkontroluje kolekce.
Při přejmenování nebo nahrazení kolekce také nejprve ověří schéma a vazby. Triggery výrazů kompiluje později,
na konci dávky změn katalogu. Pokud v tomto kroku změnu odmítne, ve fázi WARM-UP zastaví publikování změn
a ve fázi ALIVE vrátí transakci zpět. Když `ADDING_ENTITY_TYPES` při aktualizaci schématu entity implicitně
vytvoří kolekci, může tato samostatná operace publikovat prázdnou kolekci ještě před odmítnutím aktualizace schématu.
Katalog ověří databáze jako celek až poté, co aplikuje tyto aktualizace a související strukturální změny.
Dodatečná oprava schématu by stejné kroky provedla znovu nad již změněným stavem. Předchozí změny by tím
nevrátila a výsledek by nemusel odpovídat stavu po bezchybné aktualizaci. Konzistentní obnovu proto zaručuje
pouze načtení posledního publikovaného stavu.

Při obnově přijdete jen o změny zapsané od posledního uzavření relace, které se ještě trvale neuložily. Platí tedy kompromis popsaný na začátku kapitoly: časté uzavírání relací zpomaluje import, ale při selhání musíte zopakovat méně práce. Jedna dlouhá relace import zrychlí, při selhání však musíte začít od začátku.

## Úplná reindexace živého katalogu

Někdy potřebujete znovu indexovat celý katalog z primárního datového úložiště a přitom dál obsluhovat provoz z aktuálních dat. Vytvořte nový dočasný katalog a naplňte ho počáteční datovou sadou pomocí hromadného indexování. Po dokončení indexování můžete aplikaci přepnout na nový katalog operací nahrazení katalogu. <LS to="j">K tomu slouží metoda `replaceCatalog` v rozhraní <SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaContract.java</SourceClass>.</LS> Nahrazení je rychlé, protože databáze mění jen název katalogu ve schématu a hlavičce. Data přitom nekopíruje. Během operace zavře relace pracující se starým katalogem a nové relace počkají, dokud operace neskončí. Databáze také čeká na probíhající commity. Pokud neskončí během několika sekund, nahrazení odmítne. Oba katalogy si ponechají názvy i data a operaci můžete zopakovat. Přepnutí tedy provoz ovlivní jen krátce. Při nahrazení databáze starý katalog smaže. Pokud si ho chcete ponechat, předem ho zálohujte.