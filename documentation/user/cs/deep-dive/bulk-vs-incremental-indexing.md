---
title: Hromadné vs. inkrementální indexování
perex: 'evitaDB je navržena jako rychlá, transakční databáze optimalizovaná pro čtení, která odlehčuje práci primárnímu datovému úložišti, jímž bývá obvykle nějaká relační databáze. Očekává se proto, že bude fungovat ve dvou odlišných fázích: počáteční indexace velkého datasetu a následná údržba indexu po celou dobu jeho životnosti. Tyto dvě fáze mají odlišné požadavky a proto jsou řešeny zvláštním způsobem.'
date: '24.8.2025'
author: Ing. Jan Novotný
translated: 'true'
commit: '696dfab673529394c2516e29dd8c9ad5d249e2cc'
---
## Hromadné indexování (FÁZE WARM-UP)

Hromadné indexování se používá pro rychlé indexování velkých objemů zdrojových dat z externího datového úložiště. V této počáteční fázi životního cyklu katalogu nepotřebujeme podporu transakcí ani souběžnost. Jediným cílem je indexovat co nejvíce dat v co nejkratším čase. Tato fáze má následující charakteristiky:

1. Najednou může být otevřen pouze jeden klient (jedna relace).
2. Neexistují žádné transakce – skupinu zápisů nelze potvrdit ani zahodit jako celek. *Jednotlivý* zápis entity je však stále atomický, takže v případě chyby v průběhu zápisu nezůstane nic nedokončeného (viz [Atomicita jednotlivých zápisů](#atomicita-jednotlivých-zápisů)).
3. Všechny změny indexů jsou uchovávány v paměti a zapsány při uzavření relace; v případě havárie databáze se vše, co bylo zapsáno od posledního uzavření relace, ztratí.
4. Selhání, které nelze vrátit zpět, vrátí katalog do posledního publikovaného stavu a učiní jej neaktivním (viz [Selhání, která nelze vrátit zpět](#selhání-která-nelze-vrátit-zpět)).

<Note type="info">

Kolik dat zapíšete mezi jednotlivými uzavřeními relace, je vědomý kompromis. Uzavření relace je jediný okamžik, kdy se změny indexů dostanou na disk, takže časté uzavírání slouží jako kontrolní body – dosud dokončená práce je trvalá a havárie vás stojí maximálně blok, který je právě zpracováván. Za to ale platíte propustností: každé uzavření musí sesbírat a uložit změněné části každého indexu, kterého se blok dotkl, a čím více dat katalog již obsahuje, tím více to stojí – tuto cenu platíte opakovaně a roste s postupem importu. Zapsání celé datové sady v jediné relaci se téměř všem těmto nákladům vyhne a poskytne nejrychlejší možný import, ale drží celý výsledek v paměti: nic není trvalé až do konce, paměť zabraná čekajícími změnami indexů roste po celou dobu a jakákoli ztráta relace – havárie, nedostatek paměti – vás vrátí na začátek. Jediný odmítnutý zápis entity není takovým selháním: je vrácen zpět samostatně a import jednoduše pokračuje (viz [Atomicita jednotlivých zápisů](#atomicita-jednotlivých-zápisů)). Pro krátké importy, které lze snadno opakovat, preferujte jeden velký blok, pro dlouhé importy, kde by ztráta veškeré práce bolela, používejte periodická uzavření.

</Note>

Jakmile je počáteční indexování dokončeno, očekává se, že klient ukončí fázi warm-up uzavřením relace a provedením mutace `MakeCatalogAlive`, která přepne katalog do fáze ALIVE (viz následující kapitola). <LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaContract.java</SourceClass> poskytuje pro tento účel metodu `goLiveAndClose`. Tuto změnu můžete také provést pomocí metody `makeCatalogAlive` v <SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaContract.java</SourceClass>.</LS>

## Inkrementální indexování (FÁZE ALIVE)

Inkrementální indexování je fáze, ve které průběžně synchronizujeme změny z primárního datového úložiště do evitaDB. Může být otevřeno více klientů (relací) současně, některé pouze čtou a jiné zapisují. Každá čtecí-zápisová relace definuje hranici transakce a změny lze atomicky potvrdit nebo vrátit zpět (podrobnosti o ACID viz [kapitola o transakcích](transactions.md)). Výkon zápisu je výrazně nižší než ve fázi hromadného indexování, protože je nutné udržovat transakční integritu, souběžnost a trvalost. Výkon čtení není ovlivněn a zůstává velmi vysoký.

## Atomicita jednotlivých zápisů

Jeden zápis — volání [`upsertEntity`](../use/api/write-data.md#upsert) nebo [`deleteEntity`](../use/api/write-data.md#odstraňování) spolu se všemi změnami indexů, které to znamená (atributy, reference, facety, ceny, umístění v hierarchii, odražené reference) — je považován za jednu jednotku práce. Tato jednotka je atomická a chová se stejně v **obou** fázích.

Pokud aplikace mutace entity selže v průběhu — například proto, že poruší unikátní omezení nebo jiná pravidla konzistence poté, co už některé její indexové záznamy byly zapsány — engine přesně tyto částečné změny entity vrátí zpět. Již zapsané indexové záznamy jsou odstraněny, jakákoli rezervovaná unikátní hodnota je opět k dispozici a uložené tělo entity se vrátí do stavu před voláním. Nezůstane nic napůl aplikovaného, například osiřelý facet nebo fiktivní cena.

Chybové volání vyhodí výjimku a relace zůstává použitelná. Můžete ji zachytit, přeskočit nebo opakovat zápis problematické entity a pokračovat v zápisu zbytku dat. Kvůli jednomu odmítnutému zápisu entity není třeba kompenzovat na straně klienta ani znovu budovat katalog.

Ve fázi ALIVE se okolní transakce selháním nedotkne: každá entita zapsaná před selháním zůstává platná a můžete ji následně potvrdit — commit zveřejní přesně ty entity, které uspěly. Vrácení zpět stále zahodí vše jako obvykle.

Jedna věc se záměrně nevrací zpět: primární klíč přidělený selhané entitě se nevrací do zásoby. Sekvence primárních klíčů zaručují jedinečnost, ne souvislost, takže vrácený zápis zanechá v číslování neškodnou mezeru.

## Selhání, která nelze vrátit zpět

[Jednotlivý selhaný zápis](#atomicita-jednotlivých-zápisů) je vrácen zpět samostatně a nestojí vás nic kromě této jedné entity. Některá selhání zasáhnou více než jednu entitu a fáze hromadného indexování na ně odpovídá vždy stejně – vrácením katalogu do posledního publikovaného stavu.

Čtyři selhání se chovají tímto způsobem:

- **Změna schématu odmítnutá validací.** Schéma katalogu je validováno jako celek při uzavření relace, protože schéma se běžně sestavuje v několika krocích, jejichž mezistavy nemusí být validní – například odražená reference může být deklarována dříve než reference, kterou odráží. V době, kdy je odmítnutí známo, byla změna již aplikována na všechny kolekce entit, kterých se týká.
- **Indexační výraz, který nelze zkompilovat.** Na konci každé změny schématu evitaDB kompiluje výrazy `facetedPartially`, `bucketedPartially`, `assignedWhen` a hodnotové histogramy každého typu entity, kterého se změna týkala, do triggerů, které udržují indexy aktuální. Některé definice jsou odmítnuty až zde – například histogramová hodnota čte atribut, který referencovaný typ entity nemá, číselná výchozí hodnota se nevejde do typu atributu, nebo podmínka nelze přeložit do filtru. V té chvíli už byla změna aplikována na všechny kolekce entit, kterých se týká.
- **Selhání při zápisu sesbíraných změn** při uzavření relace.
- **Selhání při vracení zpět zápisu jedné entity**, kdy samotné vrácení vyhodí výjimku.

Ve všech těchto případech katalog přestane přijímat zápisy a přestane publikovat. Toto odmítnutí chrání data na disku a platí od okamžiku, kdy je selhání zjištěno. Engine pak přesune katalog do *neaktivního* stavu (viz [Control Engine](../use/api/control-engine.md)). <LS to="j">Opětovná aktivace pomocí metody `activateCatalog` v <SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaContract.java</SourceClass> načte</LS><LS to="e,r,g,c">Opětovná aktivace načte</LS> poslední publikovaný stav z disku — nejnovější stav, který se dostal na disk, což zapisuje uzavření relace a operace na úrovni kolekce může zapsat znovu i během relace. Jeho schéma a indexy jsou navzájem konzistentní, protože nic není publikováno, dokud schéma neprojde validací. Vše, co bylo zapsáno po něm, je třeba znovu přehrát.

Přesun katalogu do neaktivního stavu je sám o sobě operací na úrovni engine a taková operace je odmítnuta, pokud už jiná pro stejný katalog probíhá. Pokud engine nemůže přesun dokončit, katalog zůstane odmítat všechny zápisy i publikace a po restartu engine se načte stejný publikovaný stav, jaký by načetla aktivace. Serverový log uvádí, která z těchto dvou situací nastala.

### Proč je obnova takto hrubá

Fáze hromadného indexování získává svou rychlost tím, že vynechává mechanismy, které by užší obnova vyžadovala.

Ve warm-upu není žádná transakce, kterou by bylo možné vrátit zpět. Aktualizace schématu entity dokončí své podřízené mutace, složené a
jmenné kontroly, vazby referencí a kontroly kolekcí před jejich aplikací. Přejmenování nebo nahrazení kolekce
také dokončí kontroly schématu a vazeb před aplikací změn. Triggery výrazů se kompilují později, na
konci dávky katalogu. Odmítnutí zde zvedne bariéru publikace ve warm-upu a vrátí transakci zpět
v živém katalogu. Když `ADDING_ENTITY_TYPES` implicitně vytvoří kolekci pro aktualizaci schématu entity,
tato samostatná operace mohla již publikovat prázdnou kolekci před tím, než byla aktualizace schématu odmítnuta.
Katalog je validován jako celek až po těchto aktualizacích a jejich strukturálních změnách. Odeslání
nápravné změny schématu poté opakuje tuto práci nad tím, co již proběhlo, místo aby ji vracelo zpět, a nic
nezaručuje, že výsledek odpovídá tomu, co by vzniklo čistou cestou. Načtení posledního publikovaného stavu je jediná
obnova, která je konzistentní konstrukčně.

Také to stojí méně, než by se mohlo zdát. Nic, co bylo zapsáno od posledního uzavření relace, nebylo trvalé, takže to, co se při načtení zahodí, je přesně práce, kterou jste ještě nezálohovali. Jak velká tato práce je, je kompromis popsaný na začátku této kapitoly: časté uzavírání relací dělá každé selhání levným a import pomalejším, zatímco jedna dlouhá relace dělá import co nejrychlejší a každé selhání drahým.

## Plné přeindexování živého katalogu

Existují situace, kdy je potřeba přeindexovat celý katalog z primárního datového úložiště a přitom stále obsluhovat živý provoz z aktuálních dat. Doporučeným postupem je vytvořit nový dočasný katalog a naplnit jej počáteční sadou dat pomocí hromadného indexování. Jakmile je nový katalog plně indexován, můžete svou aplikaci přepnout na nový katalog pomocí operace nahrazení katalogu. <LS to="j">Pro tento účel je v rozhraní <SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaContract.java</SourceClass> metoda `replaceCatalog`.</LS> Nahrazení katalogu je velmi rychlá operace, která nevyžaduje kopírování žádných dat – pouze aktualizuje název katalogu ve schématu a hlavičce. Přestože je operace rychlá, relace používající starý katalog budou během procesu uzavřeny a pokusy o otevření nových relací budou čekat, dokud operace neskončí. Operace také čeká na právě probíhající commity: pokud neskončí během několika sekund, operace je odmítnuta, oba katalogy si ponechají svá jména i data a můžete ji zopakovat. Přepnutí tedy není zcela bez dopadu, ale dopad je velmi krátkodobý. Starý katalog je během procesu smazán; pokud si jej chcete ponechat, zálohujte jej před provedením operace nahrazení.