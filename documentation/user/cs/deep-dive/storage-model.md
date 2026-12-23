---
title: Model ukládání dat
perex: Pokud vás zajímá interní model ukládání dat systému, je tento článek určen právě vám. Z pohledu uživatele není znalost tohoto modelu nutná, ale může vám pomoci pochopit určité aspekty systému a jeho chování. Na rozdíl od mnoha jiných systémů používá evitaDB vlastní model ukládání dat postavený na principu key-value úložiště s proměnnou délkou hodnoty. Zároveň je ukládání dat striktně pouze přírůstkové, což znamená, že jednou zapsaná data se již nikdy nemění.
date: '5.4.2024'
author: Ing. Jan Novotný
translated: 'true'
commit: '5d2897bb2aa2a86057444c13cf3ffc671ffa4927'
---
## Základní typy souborů a jejich vztahy

evitaDB ukládá data do souborů na disku ve složce s daty, která je určena v konfiguraci. Nejvyšší úroveň této složky obsahuje vlastní zaváděcí soubor enginu (`evitaDB.boot`) a write-ahead log (`evitaDB_{index}.wal`), které zaznamenávají změny na úrovni enginu, jako je vytvoření, přejmenování nebo odstranění katalogu, a podsložku pro každý katalog. evitaDB pojmenovává složku katalogu jako `{catalogName}_{generation}` při jejím vytvoření a stav enginu zaznamenává, ve které složce se každý katalog nachází, takže složka si ponechává své jméno i při přejmenování katalogu. Každá složka katalogu obsahuje všechna data svého katalogu (k načtení katalogu není potřeba žádný datový soubor mimo tuto složku). Soubory v ní sdílejí společný *storage prefix*, obvykle název katalogu, který se při pozdějším přejmenování také nemění. Složka obsahuje:

1. **[Zaváděcí soubor](#zaváděcí-soubor)** – soubor pojmenovaný `{storagePrefix}.boot`, který obsahuje kritické ukazatele na ostatní soubory
2. **[Write-ahead log (WAL)](#write-ahead-log-wal)** – soubory pojmenované `{storagePrefix}_{index}.wal`, kde `index` je vzestupné číslo začínající od nuly; soubory obsahují posloupnost změn katalogu v čase. První WAL soubor je vytvořen při zápisu první transakce do katalogu, takže katalog v režimu *warm-up* jej ještě nemá.
3. **[Datový soubor katalogu](#datové-soubory)** – soubor pojmenovaný `{storagePrefix}_{index}.catalog`, kde `index` je vzestupné číslo začínající od nuly; soubor obsahuje data spojená s katalogem, jako je schéma katalogu a globální indexy
4. **[Datové soubory kolekcí entit](#datové-soubory)** – soubory pojmenované `{EntityType}-{entityTypePrimaryKey}_{index}.collection`, kde `EntityType` je název typu entity v camel case, `entityTypePrimaryKey` je číslo, které katalog přiřadil kolekci, a `index` je vzestupné číslo začínající od nuly; tyto soubory obsahují všechna data spojená s danou kolekcí entit—její schéma, indexy a data entit

Kromě těchto může složka katalogu obsahovat malé značkovací soubory, například `.catalogname`, který obsahuje název katalogu, ke kterému složka patří.

Soubory obsahují vzájemné odkazy ve formě ukazatelů na klíčové pozice v rámci souboru. Zaváděcí soubor obsahuje ukazatel na umístění [offset indexu](#offset-index) v datovém souboru katalogu. Datový soubor katalogu obsahuje hlavičku katalogu, která obsahuje odkaz na WAL (WAL soubor a poslední transakci již promítnutou do datových souborů) a ukazatele na offset indexy jednotlivých datových souborů kolekcí entit. Princip ukazatelů je znázorněn na následujícím diagramu:

```mermaid
flowchart TD
A["Bootstrap File\n(catalog.boot)"] -->|"Pointer to offset index\nin the catalog"| C["Catalog data file\n(catalog_{index}.catalog)"]
C -->|"Catalog header\n(contains reference to WAL)"| B["WAL file\n(catalog_{index}.wal)"]

    subgraph S["Entity collection data files"]
        D1["Entity collection data file\n(Entity1-1_{index}.collection)"]
        D2["Entity collection data file\n(Entity2-2_{index}.collection)"]
        Dn["Entity collection data file\n(EntityN-N_{index}.collection)"]
    end

    C -->|"Catalog header\n(contains pointer to offset index)"| D1
    C -->|"Catalog header\n(contains pointer to offset index)"| D2
    C -->|"Catalog header\n(contains pointer to offset index)"| Dn
```

Obsah jednotlivých typů souborů je podrobněji popsán v následujících sekcích.

### Struktura záznamů ve storage

Všechny záznamy v zaváděcím souboru, WAL a všech datových souborech jsou uloženy v binárním formátu založeném na knihovně [Kryo](https://github.com/EsotericSoftware/kryo) a mají následující strukturu:

| Informace                | Datový typ | Délka v bajtech |
|-------------------------|------------|-----------------|
| Délka záznamu v bajtech | int32      | 4B              |
| Řídicí bajt             | byte       | 1B              |
| Generation Id           | int64      | 8B              |
| Payload                 | byte[]     | *               |
| Kontrolní součet – CRC32C | int64    | 8B              |

Níže je vysvětlení jednotlivých položek:

<dl>
    <dt>Délka záznamu v bajtech</dt>
    <dd>Délka záznamu v bajtech, včetně této hlavičky a kontrolního součtu. Záznam, jehož payload pokračuje v následujících záznamech (viz řídicí bit č. 2), je adresován jediným ukazatelem na záznam, jehož délka pokrývá všechny, a při čtení se ověřuje, že délky navazujících záznamů dávají dohromady tuto hodnotu; jinak byla narušena integrita dat.</dd>
    <dt>Řídicí bajt</dt>
    <dd>Jeden bajt, jehož jednotlivé bity jsou příznaky s klíčovými informacemi o povaze záznamu. Bity jsou číslovány od nejméně významného, začínají na nule; bit č. 0 se nepoužívá:<br/><Table><Thead><Tr><Th>Bit č.</Th><Th>Maska</Th><Th>Význam</Th></Tr></Thead><Tbody><Tr><Td>1</Td><Td>`0x02`</Td><Td>záznam uzavírá generaci – v datových souborech ukončuje blok záznamů zapsaných pod jedním generation id a generation id se může změnit až po takovém záznamu</Td></Tr><Tr><Td>2</Td><Td>`0x04`</Td><Td>navazující záznam, jehož payload pokračuje v bezprostředně následujícím záznamu</Td></Tr><Tr><Td>3</Td><Td>`0x08`</Td><Td>pro záznam je k dispozici vypočítaný kontrolní součet</Td></Tr><Tr><Td>4</Td><Td>`0x10`</Td><Td>záznam je komprimovaný</Td></Tr></Tbody></Table></dd>
    <dt>Generation Id</dt>
    <dd>Číslo generace přiřazené každému záznamu: verze katalogu, pod kterou byl záznam zapsán. Kompakce označí kopírované záznamy verzí katalogu, pod kterou běží. Záznamy se tímto číslem nikdy nevyhledávají—jsou lokalizovány pomocí <a href="#offset-index">offset indexu</a>—ale při načítání offset indexu se ověřuje, že generation id jeho fragmentů se nikdy nezvyšují směrem ke starším fragmentům, a číslo lze použít pro případnou rekonstrukci dat.</dd>
    <dt>Payload</dt>
    <dd>Vlastní data záznamu. Tato sekce může mít proměnnou délku a obsahuje konkrétní informace odpovídající typu záznamu. Velikost výstupního bufferu (viz <a href="/documentation/operate/configure?lang=evitaql#storage-configuration" target="_blank">outputBufferSize</a>) omezuje payload jednoho záznamu (jednoho rámce) a jakékoli jednotlivé řetězcové nebo binární hodnoty v něm. Větší payload pokračuje v bezprostředně následujících záznamech (řídicí bit č. 2), takže velikost uložených dat jako celku není bufferem omezena.</dd>
    <dt>Kontrolní součet - CRC32C</dt>
    <dd>Kontrolní součet používaný k ověření integrity dat v rámci záznamu. Používá se k detekci chyb při čtení dat v sekci payload. Pokrývá payload tak, jak je uložen na disku (komprimovaný, pokud je záznam komprimovaný) a řídicí bajt, ale ne délku záznamu ani generation id. Samotná hodnota CRC32C má 32 bitů a je uložena v 8bajtovém poli. Pokud jsou kontrolní součty vypnuty, pole obsahuje `0xFFFFFFFFFFFFFFFF` a řídicí bit č. 3 není nastaven.</dd>
</dl>

#### Důvod omezení maximální velikosti záznamu

Velikost jednoho záznamu je omezena tím, že data jsou na disk zapisována výhradně přírůstkově (append-only). První informace v záznamu je jeho velikost, která není známa, dokud není záznam kompletně vytvořen. Prakticky to znamená, že záznam je sestaven v paměťovém bufferu, konečná velikost je poté zapsána na první pozici záznamu a teprve poté je záznam zapsán na disk.

#### Rozdělení payload do více záznamů

Kdykoli serializovaná data nevejdou do výstupního bufferu, payload je při serializaci rozdělen do více záznamů, které jsou uloženy za sebou. Každý z těchto záznamů je komprimován samostatně a má svůj vlastní kontrolní součet. Propojení mezi záznamy je zajištěno nastavením řídicího bitu č. 2 u každého záznamu kromě posledního, což deserializačnímu mechanismu říká, že musí načíst další záznam, aby mohl pokračovat ve čtení payload. Pouze jeden řetězec nebo binární hodnota nemůže být tímto způsobem rozdělena—musí se vejít do jednoho záznamu.

#### Náklady na kontrolní součty a kompresi

Pro výpočet kontrolních součtů je použita optimalizovaná varianta CRC32 (konkrétně <a href="https://www.ietf.org/rfc/rfc3720.txt" target="_blank">CRC32C</a>) obsažená v JDK. Režie výpočtu a ověřování kontrolních součtů je minimální, proto doporučujeme je vždy ponechat zapnuté (což je výchozí nastavení). Přesto je lze vypnout pomocí nastavení `computeCRC32C` v <a href="/documentation/operate/configure?lang=evitaql#storage-configuration" target="_blank">konfigurace úložiště</a>. Pokud jsou vypnuty, existující kontrolní součty v záznamech se při čtení ignorují a nové se při zápisu nepočítají.

Zapnutí komprese zvyšuje paměťové nároky, protože při kompresi záznamu je potřeba druhý buffer o velikosti výstupního bufferu—jeden obsahuje nekomprimovaná data, druhý komprimovanou verzi. Pokud jsou data špatně komprimovatelná, může se stát, že komprimovaná data budou stejně velká nebo dokonce větší než původní. V takovém případě se uloží původní nekomprimovaná data, i když režie pokusu o kompresi zůstává. Při čtení se toto určuje kontrolou řídicího bitu č. 4—je tedy předem jasné, zda je nutné záznam před deserializací dekomprimovat. Kromě nákladů na CPU při dekompresi nevzniká při čtení žádná další režie. Stručně řečeno, většina nákladů spojených s kompresí vzniká při zápisu dat. Kompresi dat lze zapnout pomocí nastavení `compress` v <a href="/documentation/operate/configure?lang=evitaql#storage-configuration" target="_blank">konfigurace úložiště</a>. Ve výchozím nastavení je komprese vypnuta. Pokud se pokusíte číst komprimovaná data, zatímco je komprese vypnutá, dojde k chybě při čtení.

### Zaváděcí soubor

Zaváděcí soubor je vytvořen při inicializaci katalogu. Je to jediný soubor s pevnou velikostí záznamu, kde jsou jeho záznamy (řádky) uloženy za sebou. Každý záznam je zapsán, když je publikován nový stav katalogu—zápis je jediný akt, který způsobí, že se tento stav načte po restartu—takže soubor obsahuje jeden záznam na publikaci, ne na transakci.

Na rozdíl od datových souborů není zaváděcí soubor striktně pouze přírůstkový. Pokud je katalog v režimu *warm-up*, každý nový záznam nahradí celý soubor, takže soubor obsahuje pouze nejnovější záznam. A když je opuštěna uchovávaná historie (viz <a href="#how-far-back-you-can-travel">jak daleko zpět lze cestovat</a>), záznamy starší než nový horizont jsou z něj odstraněny. V obou případech je nový obsah zapsán do dočasného souboru, který je pak přejmenován přes původní v jediném atomickém kroku.

Tyto záznamy jsou vždy nekomprimované (jinak by nebylo možné udržet pevnou velikost), jsou zapsány pomocí <a href="#record-structure-in-the-storage">sjednoceného formátu</a>, obsahují kontrolní součet a jsou uloženy v pořadí, v jakém byly vytvořeny. Datová část každého záznamu obsahuje následující:

| Informace                              | Datový typ | Délka v bajtech |
|----------------------------------------|------------|-----------------|
| Verze storage protokolu                | int32      | 4B              |
| Verze katalogu                         | int64      | 8B              |
| Index datového souboru katalogu        | int32      | 4B              |
| Časové razítko                         | int64      | 8B              |
| Ukazatel offset indexu: počáteční pozice | int64    | 8B              |
| Ukazatel offset indexu: délka          | int32      | 4B              |

Níže je vysvětlení jednotlivých položek:

<dl>
    <dt>Verze storage protokolu</dt>
    <dd>Verze datového formátu, ve kterém jsou data katalogu uložena. Tato verze se mění pouze v případě zásadních úprav pojmenování nebo struktury datových souborů, nebo změn obecné struktury záznamů ve storage. Tato informace umožňuje detekovat, kdy běžící instance evitaDB očekává data v novějším formátu, než jaký je skutečně na disku. Pokud taková situace nastane, evitaDB obsahuje konverzní mechanismus pro migraci dat ze starého formátu na aktuální.<br/>Aktuálně je verze datového formátu `9`.</dd>
    <dt>Verze katalogu</dt>
    <dd>Verze katalogu se zvyšuje po dokončení každé potvrzené transakce, která posune katalog na další verzi. Není nutně jeden bootstrap záznam na transakci. Pokud systém zvládne zpracovat více transakcí v určitém časovém rámci, skoky mezi po sobě jdoucími verzemi katalogu v zaváděcím souboru mohou být větší než 1.<br/>Pokud je katalog v režimu *warm-up*, jeho verze katalogu je `0` a soubor obsahuje pouze nejnovější záznam.</dd>
    <dt>Index datového souboru katalogu</dt>
    <dd>Obsahuje index datového souboru katalogu. Pomocí této informace lze sestavit název souboru odpovídající datovému souboru katalogu ve formátu *storagePrefix_&lbrace;index&rbrace;.catalog*. Více datových souborů pro stejný katalog může koexistovat ve složce s různými indexy—starší zůstává na disku po <a href="#cleaning-up-the-clutter">kompakci</a>, dokud jej ještě něco potřebuje, například funkce <a href="#time-travel">cestování časem</a>.</dd>
    <dt>Časové razítko</dt>
    <dd>Časové razítko nastavené na čas vytvoření bootstrap záznamu, měřené v milisekundách od `1970-01-01 00:00:00 UTC`. Používá se k nalezení správného bootstrap záznamu při provádění <a href="#time-travel">cestování časem</a>.</dd>
    <dt>Ukazatel offset indexu: počáteční pozice</dt>
    <dd>Ukazatel na první bajt zahajovacího záznamu <a href="#offset-index">offset indexu</a> v datovém souboru katalogu.</dd>
    <dt>Ukazatel offset indexu: délka</dt>
    <dd>Délka v bajtech zahajovacího záznamu offset indexu v datovém souboru katalogu. To je zásadní pro správné načtení offset indexu z datového souboru katalogu.</dd>
</dl>

### Datové soubory

Všechny datové soubory mají záznamy proměnné délky a postrádají jakoukoli vnitřní organizaci. Data jsou zapisována sekvenčně jako jednotlivé <a href="#data-records">datové záznamy</a> ve <a href="#record-structure-in-the-storage">definované struktuře</a>. Pro pozdější přístup k těmto záznamům je udržován tzv. <a href="#offset-index">index posunu</a>, který obsahuje informace o pozici každého záznamu v datovém souboru. Tento index je zapisován přírůstkově v předem určených časech, připojen za samotné datové záznamy. Ukazatel na zahajovací (poslední) záznam offset indexu musí být uložen na nějakém externím místě—pro datové soubory kolekcí entit je tímto místem hlavička katalogu; pro datový soubor katalogu (včetně zmíněné hlavičky) je to zaváděcí soubor.

#### Offset index

<SourceClass>evita_store/evita_store_key_value/src/main/java/io/evitadb/store/offsetIndex/OffsetIndex.java</SourceClass> je jednoduchá datová struktura zapsaná jako řetězec fragmentů. Každý fragment je záznam ve <a href="#record-structure-in-the-storage">standardizovaném formátu</a>, jehož payload začíná touto hlavičkou:

| Informace                                  | Datový typ | Délka v bajtech |
|--------------------------------------------|------------|-----------------|
| Ukazatel předchozího fragmentu: pozice     | int64      | 8B              |
| Ukazatel předchozího fragmentu: délka      | int32      | 4B              |
| Počet položek                              | int32      | 4B              |

Následuje jednoduchá kolekce položek:

| Informace                     | Datový typ | Délka v bajtech |
|------------------------------|------------|-----------------|
| Primární klíč                | int64      | 8B              |
| Typ záznamu                  | byte       | 1B              |
| Ukazatel záznamu: pozice     | int64      | 8B              |
| Ukazatel záznamu: délka      | int32      | 4B              |

*Ukazatel předchozího fragmentu* označuje pozici předchozího fragmentu offset indexu zapsaného v datovém souboru; úplně první fragment nese v obou polích hodnotu `-1`. Všechny fragmenty offset indexu jsou vždy umístěny ve stejném souboru. *Počet položek* udává, kolik položek načíst z payload—pokud je záznam komprimovaný, velikost záznamu na disku nelze použít k jeho odvození.

Konkrétní položky offset indexu mají následující význam:

<dl>
    <dt>Primární klíč</dt>
    <dd>Primární klíč záznamu. evitaDB obvykle reprezentuje primární klíče jako `int32`, ale pro některé klíče jsou potřeba dva takové identifikátory. V těchto případech jsou dvě hodnoty `int32` sloučeny do jednoho `int64`.</dd>
    <dt>Typ záznamu</dt>
    <dd>Typ záznamu. Používá se interně k rozlišení typu záznamu—konkrétně ukládá typ <SourceClass>evita_engine/src/main/java/io/evitadb/spi/store/catalog/persistence/storageParts/StoragePart.java</SourceClass>. Protože číselné mapování používá pouze kladná čísla začínající od 1, záporná hodnota těchto typů označuje „odstraněnou hodnotu“. Princip načítání a zpracování odstraněných položek je vysvětlen později.</dd>
    <dt>Ukazatel záznamu: pozice</dt>
    <dd>Ukazatel na první bajt datového záznamu v aktuálním datovém souboru.</dd>
    <dt>Ukazatel záznamu: délka</dt>
    <dd>Délka datového záznamu v bajtech (všech jeho navazujících záznamů dohromady, pokud je záznam rozdělen).</dd>
</dl>

Načtení všech dostupných informací o záznamech v datovém souboru probíhá následovně:

1. Načte se zahajovací fragment offset indexu (typicky ten nejnovější v souboru). Tento fragment musí mít nastaven řídicí bit č. 1, tj. musí uzavírat generaci.
2. Přečtou se všechny informace o ukazatelích na záznamy v tomto fragmentu:
    - pokud je typ záznamu záporný, znamená to odstraněný záznam—tento fakt se zaznamená do hash tabulky odstraněných záznamů.
3. Načte se předchozí fragment offset indexu pomocí jeho ukazatele a zpracuje se obdobně:
    - pokud položka fragmentu odkazuje na záznam, který je v hash tabulce odstraněných záznamů, nebo na záznam, na který již novější fragment poskytl ukazatel, informace o tomto záznamu se při načítání ignorují.
4. Toto se opakuje, dokud se nedojde k úplně prvnímu fragmentu offset indexu, který již neobsahuje ukazatel na předchozí fragment.

Fragmenty offset indexu jsou obvykle zapisovány na konci zpracování transakce (nebo sady po sobě jdoucích transakcí, pokud jsou zpracovány v dedikovaném časovém okně). Ve fragmentu jsou uloženy pouze nové/upravené/odstraněné záznamy z této sady transakcí. Pokud se tyto položky nevejdou do jednoho záznamu, je zapsáno několik po sobě jdoucích fragmentů a pouze poslední z nich uzavírá generaci (řídicí bit č. 1).

#### Datové záznamy

Datové záznamy obsahují skutečný datový payload pro každý typ záznamu a slouží k ukládání schémat, entit a všech ostatních infrastrukturních datových struktur, jako jsou vyhledávací indexy atd. Samotný záznam neoznačuje, zda je platný či nikoli—tato informace je dostupná pouze na úrovni offset indexu.

### Write-Ahead Log (WAL)

Write-ahead log je samostatná datová struktura, do které jsou všechny transakční změny zapisovány ve formě serializovaných „mutací“ při potvrzení transakce. Jednotlivé mutace jsou zapisovány pomocí <a href="#record-structure-in-the-storage">standardní struktury</a>, jedna za druhou, v pořadí, v jakém byly v transakci provedeny. Transakce jsou odděleny hlavičkou, která obsahuje celkovou délku transakce v bajtech (`int32`). Na začátku každé transakce je také zapsán záznam <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/mutation/infrastructure/TransactionMutation.java</SourceClass>, který obsahuje základní informace o samotné transakci pro snadnější orientaci. Poté následuje seznam jednotlivých mutací. Hlavička délky transakce umožňuje rychlou navigaci mezi transakcemi v souboru WAL bez deserializace každé mutace.

Za každou transakcí ve WAL následuje kumulativní kontrolní součet CRC32C (8 bajtů jako `int64`). Tento kontrolní součet je vypočítán přes všechny bajty zapsané do souboru WAL od začátku až po (ale ne včetně) samotný kontrolní součet. To zahrnuje hlavičky délek transakcí, záznamy TransactionMutation a všechny payloady mutací. Pokud je při ověření nejnovějšího WAL souboru při startu zjištěna neshoda kontrolního součtu, databáze WAL zkrátí na místo poškození a obnoví pouze platné předchozí transakce.

<Note type="info">

<NoteTitle toggles="true">

##### Co kumulativní kontrolní součet detekuje a nedetekuje

</NoteTitle>

Název *kumulativní* může působit, že každý kontrolní součet ručí za celý soubor až do daného bodu. Ve skutečnosti každý ručí za svou vlastní transakci. Rozdíl je důležitý, pokud zvažujete, před čím vás WAL chrání, takže stojí za odstavec.

Kontrolní součet za transakcí je vypočítán ze všech bajtů před ním a tyto bajty zahrnují i kontrolní součty předchozích transakcí. A právě to je ten háček. CRC kontrolní součty mají dobře známou vlastnost: pokud do výpočtu zadáte nějaká data a pak i jejich vlastní kontrolní součet, vždy skončíte na stejné pevné hodnotě, ať byla data jakákoli. Je to trik, který používají síťové protokoly pro kontrolu paketů jedním průchodem. Zde to znamená, že výpočet se fakticky na každém kontrolním součtu resetuje, takže každý nakonec popisuje jen transakci, která mu předchází.

Vaše data jsou tedy stále chráněna, jen dvěma mechanismy místo jednoho:

- **Napůl zapsaná nebo poškozená transakce je odhalena kontrolním součtem.** To je selhání, které skutečně nastává—server ztratí napájení uprostřed commitu, nebo disk vrátí špatné bajty. Poškozená transakce neprojde kontrolou a vše zapsané před ní zůstává platné. Je to také důvod, proč vypnutí `computeCRC32C` zápisy zpomaluje: bez kontrolního součtu musí evitaDB poškození předcházet jinak, například flushováním každého zápisu na zařízení v pořadí (viz <a href="/documentation/operate/configure?lang=evitaql#storage-configuration" target="_blank">konfigurace úložiště</a>).
- **Transakce, které jsou přeskládané, opakované nebo chybí, jsou odhaleny verzí katalogu.** Každá transakce je označena verzí katalogu, kterou vytváří, a tato čísla rostou přesně o jedna. Když evitaDB přehrává log, trvá na tom, aby je viděla v tomto pořadí bez vynechání, takže log, jehož transakce byly přeuspořádány, duplikovány nebo zkopírovány odjinud, je odmítnut dříve, než se cokoli z něj použije.

Ani jeden mechanismus není určen k ochraně před úmyslnou editací WAL a chytřejší kontrolní součet by na tom nic nezměnil—kdokoli, kdo může data změnit, může i přepočítat kontrolní součty. Kontrolní součty zachytí nehody, ne sabotáž.

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Co se stane, když se na disku přepíše bit

</NoteTitle>

Úložiště někdy vrátí něco jiného, než co do něj bylo zapsáno—bit přepsaný vadnou buňkou, chyba firmwaru řadiče, problém s kabelem. Žádná databáze tomu nemůže zabránit. Co evitaDB zaručuje, je, že takový výsledek *neaplikuje potichu*: poškozené transakce jsou rozpoznány jako poškozené a nejsou aplikovány, jako by byly skutečnými změnami vašich dat.

Přepsaný bit kdekoli uvnitř transakce změní bajty, ze kterých byl kontrolní součet vypočítán, takže hodnota na disku už neodpovídá tomu, co se znovu vypočítá při načítání. To platí, ať už se změna týká payloadu mutace, hlaviček záznamů, prefixu délky transakce nebo dokonce samotného uloženého kontrolního součtu. Každý z těchto případů způsobí neshodu.

CRC32C je zvolen proto, že jeho detekční záruky jsou v nejdůležitějších případech přesné, nikoli pravděpodobnostní:

- jediný přepsaný bit je **vždy** detekován;
- sekvence poškozených bitů až do délky 32 bitů—typický tvar hardwarové chyby čtení—je **vždy** detekována;
- u širšího nebo rozptýlenějšího poškození je šance, že poškození projde, asi jedna ku čtyřem miliardám.

Transakce také prochází druhou, nezávislou kontrolou. Každý záznam v ní nese svůj vlastní CRC32C jako součást <a href="#record-structure-in-the-storage">standardní struktury záznamu</a>, který je ověřen při deserializaci záznamu během přehrávání. Poškození tedy musí projít dvěma nezávislými kontrolními součty, aby se dostalo k vašim datům.

Při startu evitaDB ověřuje každou transakci v nejnovějším WAL souboru—tom, do kterého se zapisovalo, když byl server zastaven. Pokud je zde nalezena neshoda, evitaDB uloží původní soubor jako `_damaged_wal.bck` před tím, než WAL zkrátí na poslední transakci, která prošla ověřením, takže nezkrácené bajty zůstávají k dispozici k inspekci. Identické zálohy jsou znovu použity a různé kopie mají číslovaná jména jako `_damaged_wal_1.bck`. Všimněte si, že tímto se odstraní poškozená transakce *a vše zaznamenané po ní*—log je sekvence a není možné bezpečně aplikovat pozdější změny přes vzniklou mezeru. Vše před poškozenou transakcí je zachováno a přehráno jako obvykle.

S kontrolními součty zapnutými start ověřuje trailery starších WAL souborů, které byly uzavřeny při přechodu logu na další soubor. Pokud trailer neprojde ověřením, evitaDB soubor prohledá a opraví trailer pouze pokud transakce projdou ověřením. Když délka traileru a rozsah verzí odpovídají ověřeným transakcím, evitaDB aktualizuje kontrolní součet traileru. Špatná délka traileru nebo rozsah verzí vyžaduje uložení zálohy původního souboru před přestavbou traileru. Pokud selžou obě kontroly, evitaDB ponechá soubor nezměněný a přestane log otevírat, protože nemůže určit rozsah verzí. Pokud je trailer platný, poškození uvnitř staršího WAL souboru je detekováno při čtení příslušné transakce, například během přehrávání, a čtení skončí chybou.

Jedna důležitá poznámka pro plánování: **vše toto závisí na tom, že `computeCRC32C` je zapnuté** (což je výchozí stav). Pokud jej vypnete, obě vrstvy kontroly se stanou no-op, které vždy odpoví „odpovídá“, takže poškozená data budou přehrána, jako by byla skutečná. Transakce zapsané při vypnuté volbě nenesou kontrolní součet, takže poškození v nich zůstane neodhaleno i poté, co jej znovu zapnete. Režim zápisu, který jej nahrazuje, chrání pouze před pádem během zápisu transakce; neřeší disk, který vrací špatné bajty. Kontrolní součty ponechte zapnuté, pokud výslovně nechcete vyšší propustnost zápisu a jste ochotni kvůli tomu přijít o detekci tiché korupce.

</Note>

Write-ahead log má maximální velikost souboru nastavenou pomocí <a href="/documentation/operate/configure?lang=evitaql#transaction-configuration" target="_blank">walFileSizeBytes</a>. Jakmile je tento limit dosažen, soubor je uzavřen a je vytvořen nový s dalším indexem v názvu. Transakce není nikdy rozdělena do dvou souborů, takže transakce větší než tento limit je odmítnuta. Maximální počet WAL souborů je určen pomocí <a href="/documentation/operate/configure?lang=evitaql#transaction-configuration" target="_blank">walFileCountKept</a>. Pokud je tento maximální počet překročen, nejstarší soubor je odstraněn—ale pouze tehdy, když každá transakce v něm je pokryta publikovaným bootstrap záznamem, protože do té doby je WAL jedinou trvalou kopií těchto změn, takže počet souborů může dočasně limit překročit. Tento mechanismus zajišťuje, že WAL soubory nikdy nepřerostou do nadměrné velikosti a nehromadí se na disku donekonečna.

Každý WAL soubor začíná a končí kumulativním kontrolním součtem CRC32C. Ten na začátku je kopií závěrečného kontrolního součtu předchozího WAL souboru (nebo nulou pro úplně první soubor), takže každý soubor zaznamenává, který mu předcházel. Jak je vysvětleno výše, ve skutečnosti pořadí při startu databáze ověřují verze katalogu, nikoli tato hodnota.

Na konci každého WAL souboru kromě aktuálního, do kterého se stále zapisuje, je dvojice hodnot `int64` reprezentující první a poslední verzi katalogu zaznamenanou v tomto WAL souboru, následovaná třetí hodnotou `int64` obsahující závěrečný kumulativní kontrolní součet CRC32C, vypočítaný přes vše před ním včetně těchto dvou verzí. Tato dvojice verzí umožňuje evitaDB přímo najít správný soubor, když potřebuje transakci, která posunula katalog na konkrétní verzi, místo aby je všechny otevírala.

#### Formát WAL transakce

Celkově má WAL soubor následující strukturu:

| Informace                  | Datový typ | Délka v bajtech |
|---------------------------|------------|-----------------|
| Počáteční kumulativní CRC32C | int64   | 8B              |
| Transakce 1                | proměnná  | proměnná        |
| Transakce 2                | proměnná  | proměnná        |
| ...                        | ...       | ...             |
| Transakce N                | proměnná  | proměnná        |
| První verze katalogu       | int64     | 8B              |
| Poslední verze katalogu    | int64     | 8B              |
| Závěrečný kumulativní CRC32C | int64  | 8B              |

Každá transakce v WAL souboru má následující strukturu:

| Informace             | Datový typ | Délka v bajtech |
|----------------------|------------|-----------------|
| Délka transakce      | int32      | 4B              |
| TransactionMutation  | záznam     | proměnná        |
| Payloady mutací      | záznam[]   | proměnná        |
| Kumulativní CRC32C   | int64      | 8B              |

Kumulativní CRC32C je počítán při zápisu bajtů do WAL souboru a znovu ověřován při čtení transakcí zpět. Transakce v nejnovějším WAL souboru, která při startu neprojde kontrolou, nezastaví databázi. evitaDB WAL zkrátí na poslední transakci, která prošla ověřením, ponechá nezkrácený soubor vedle něj jako `_damaged_wal.bck`, takže nic nezmizí potichu, a zapíše varování do logu. Obnovení dat až do místa, kde jsou data v pořádku, je záměrné—alternativou by byla databáze, která by odmítla startovat, protože její poslední commit byl přerušen. `WriteAheadLogCorruptedException` (pro WAL katalogu i WAL enginu) je vyvolána pro poškození, které tímto způsobem nelze řešit, například když požadovaný WAL soubor zcela chybí nebo je poškozená transakce ve starším WAL souboru.

Pokud nejnovější WAL soubor končí částečně zapsaným záznamem nebo transakcí (tj. jeho velikost neodpovídá velikosti uvedené v hlavičce transakce nebo v mutaci transakce), při startu se uloží záloha a soubor se zkrátí na poslední platný WAL záznam.

## Mechanika dat

Zápisy dat v evitaDB jsou striktně pouze přidávací (append-only), což znamená, že jednou zapsaná data nejsou nikdy přepsána. To má jak pozitivní, tak negativní důsledky.

Na pozitivní straně nemusíte řešit zamykání souborů při souběžném čtení a zápisu, ani spravovat informace o volném místě nebo optimalizovat rozložení dat kvůli defragmentaci. Záznamy mohou mít proměnlivou délku, což poskytuje flexibilitu v ukládaných datech (například můžeme povolit kompresi). Skutečnost, že starší (přepsané) verze logických záznamů zůstávají v souboru, také umožňuje <a href="#time-travel">cestování v čase</a> a obnovení ze zálohy k určitému bodu v čase (<a href="#backup-and-restore">zálohování a obnovení</a>).

Na negativní straně dochází k postupnému hromadění „zastaralých“ dat v souborech. Tato data je nutné pravidelně čistit, aby nezpomalovala start databáze (nepoužívané záznamy se stále objevují v <a href="#offset-index">offset indexu</a>) a nezabírala místo v cache souborového systému, které by jinak mohlo být využito pro relevantní data. Toto čištění zajišťuje proces <a href="#cleaning-up-the-clutter">čištění nepořádku</a>, který spočívá v kopírování aktuálních záznamů do nového souboru (stále pouze přidávacího). Dále je nutné udržovat <a href="#offset-index">index posunu</a> obsahující poziční informace pro každý záznam, protože proměnlivá délka záznamů znemožňuje jednoduchý výpočet jejich pozic.

Pro kompresi dat v sekci payload se používá Deflate komprese (součást JDK). Výstupní buffer stále omezuje nekomprimovaný payload každého záznamu v řetězci, nikoli uložená data jako celek—komprese probíhá pouze tehdy, když je buffer zaplněn nebo když je payload kompletně zapsán. Pokud je komprimovaný payload stejně velký nebo větší, použije se místo něj nekomprimovaná verze.

### Čištění nepořádku

Čištění nepořádku je proces, který brání nadměrnému hromadění „zastaralých“ dat v datových souborech. Velké množství zastaralých dat zpomaluje start databáze (protože je musí projít a ignorovat) a také zabírá místo v cache operačního systému, čímž snižuje pravděpodobnost, že budou v cache skutečně potřebná data. Proto evitaDB obsahuje automatický proces *kompaktace*, který pravidelně čistí tato data podle nastavených <a href="/documentation/operate/configure?lang=evitaql#storage-configuration" target="_blank">prahových hodnot</a>: datový soubor je zkompaktován, když je větší než `fileSizeCompactionThresholdBytes` a podíl aktivních záznamů v něm klesne pod `minimalActiveRecordShare`. Aby se zabránilo opakovanému přepisování téhož souboru, je znovu zkompaktován nejdříve po uplynutí `minCompactionIntervalMilliseconds` od předchozí kompaktace—pokud však podíl aktivních záznamů klesne pod `maxWasteActiveShare`, je zkompaktován okamžitě.

Tento proces probíhá při flushnutí datového souboru po zpracování transakce (nebo během hromadného načítání v režimu *warm-up*), pokud jsou v daný okamžik splněny podmínky. Na jedné straně to brání hromadění a přerůstání dat v souboru. Na druhé straně to znamená, že zpracování může trvat déle než obvykle, protože zahrnuje i práci s kompaktací.

Samotná kompaktace je poměrně rychlá. Vytvoří se nový datový soubor s o jedno vyšším indexem a všechny aktuální záznamy, na které odkazuje in-memory <a href="#offset-index">index posunu</a> pro aktuální verzi, jsou do něj zkopírovány. Nakonec je celý offset index připojen do nového souboru jako sekvence po sobě jdoucích fragmentů. Poté je do nadřazeného souboru zapsán nový ukazatel na nový soubor—nová hlavička entity kolekce do katalogového datového souboru, nebo nový záznam do bootstrap souboru pro samotný katalogový datový soubor. Protože kopírování probíhá na úrovni bloků, obsah záznamů není třeba deserializovat a znovu serializovat, což celý proces urychluje. Pokud jsou v konfiguraci povoleny kontrolní součty, ověřují se v této fázi také kontrolní součty.

Původní datový soubor není ihned odstraněn. Dokud není zveřejněn bootstrap záznam ukazující na nový soubor, předchozí bootstrap záznam stále odkazuje na původní soubor a čtenáři s ním mohou stále pracovat. Soubor je tedy smazán až poté, co je nový bootstrap záznam zveřejněn a žádný čtenář jej již nepoužívá—pokud ovšem není povoleno <a href="#time-travel">cestování v čase</a>, v takovém případě zůstává na disku jako historie v rámci níže popsaných limitů.

### Cestování v čase

Protože jsou data ukládána pouze přidávacím způsobem, je možné přistupovat k datům, která byla v aktuální verzi změněna nebo dokonce odstraněna, pokud původní datový soubor stále existuje. Celý princip cestování v čase je založen na nalezení odpovídajícího záznamu v bootstrap souboru, načtení příslušného offset indexu v relevantním datovém souboru (ať už aktivně používaném nebo ponechaném na disku po <a href="#cleaning-up-the-clutter">kompaktaci</a>), nalezení příslušného záznamu v offset indexu a nakonec načtení datového záznamu z datového souboru.

Datové soubory, které zůstanou po kompaktaci, jsou uchovávány pouze tehdy, když je v <a href="/documentation/operate/configure?lang=evitaql#storage-configuration" target="_blank">konfiguraci úložiště</a> zapnuta volba `timeTravelEnabled`—ve výchozím nastavení je vypnuta. Bez ní sahá historie pouze k poslední kompaktaci libovolného datového souboru katalogu.

Tento proces není výrazně optimalizován na rychlost—spíše pouze využívá přidávací povahu dat pro vyhledávání historických záznamů (tato funkce sama o sobě z evitaDB nedělá plně temporální databázi specializovanou na časové dotazy). Umožňuje však zpětně sledovat historii záznamu (nebo sady záznamů) a také provádět zálohy databáze k určitému bodu v čase.

#### Jak daleko do minulosti lze cestovat

Bootstrap záznam lze přečíst pouze tehdy, když platí *všechny tři* podmínky: záznam je stále přítomen v bootstrap souboru, katalogový datový soubor, na který ukazuje, je stále na disku a každá kolekce entit, která v dané verzi existovala, má svůj kolekční datový soubor také na disku. Tuto trojici nazýváme **generace**—právě generace, nikoli jednotlivý bootstrap záznam, je tím, co retention skutečně uchovává nebo uvolňuje, protože po sobě jdoucí záznamy běžně sdílejí jednu generaci.

Každý index souboru, který záznam fixuje, se pouze zvyšuje, takže historie má přesně jeden *horizont*: smazání souboru s nejnižším indexem u libovolné komponenty odstraní prefix záznamů a to, co zůstane dosažitelné, je vždy sufix. Kompaktace jednotlivých kolekcí v různých okamžicích tedy nikdy nezanechá „zubatou“ hranici—znamená to pouze, že posun horizontu uvolní různý objem dat podle komponenty, někdy žádný.

Dva nezávislé limity posouvají tento horizont a vítězí ten vyšší:

- **Retence write-ahead logu** (`transaction.walFileSizeBytes` × `transaction.walFileCountKept`) omezuje, jak daleko sahá historie mutací.
- **[`storage.timeTravelSizeLimitBytes`](../operate/configure.md#konfigurace-úložiště)** omezuje, kolik místa na disku mohou uchovávané generace zabírat nad rámec aktivní datové sady. Záporná hodnota tento limit vypíná, takže retention je omezena pouze write-ahead logem—ten však omezuje bajty WAL, nikoli bajty na disku, takže historické datové soubory pak mohou růst bez omezení.

Ani jeden z těchto limitů nemůže odstranit data pod aktivní relací, která je stále čte: oba jsou omezeny nejstarší verzí katalogu, na kterou stále odkazuje otevřená relace nebo zapisovač.

### Zálohování a obnovení

Práce se soubory umožňuje i naivní způsob zálohování—prostým kopírováním souborů v tomto pořadí:

1. Bootstrap soubor
2. Katalogové datové soubory
3. Datové soubory kolekcí entit
4. WAL soubory

I když databáze běží, kopírování dat na disku tímto způsobem zachytí aktuální stav konzistentně, pokud během kopírování nedojde ke smazání žádného souboru. Je to proto, že pokud je bootstrap soubor zkopírován jako první, nutně obsahuje správný ukazatel na plně zapsaná data na příslušném místě, na které odkazuje. Databáze zapisuje bootstrap záznam jako poslední—tedy až poté, co jsou všechna data, na která odkazuje, kompletně zapsána. Pokud existují další data, na která nic neukazuje, databázi to při dalším startu nevadí. Navíc pokud jsou WAL soubory kopírovány jako poslední, zachytíte i nejnovější změny. Při obnově se je evitaDB pokusí přehrát. Při startu uloží zálohu nejnovějšího WAL souboru před tím, než zahodí částečně zapsanou transakci na jeho konci, takže přerušený zápis nebrání spuštění databáze z těchto zkopírovaných datových souborů.

Podmínka ohledně smazaných souborů je důležitá kvůli <a href="#cleaning-up-the-clutter">kompaktaci</a>: jakmile je zveřejněn bootstrap záznam ukazující na zkompaktovaný soubor, může být nahrazený soubor smazán—a kopie, která pořídila bootstrap soubor před tímto okamžikem, potřebuje právě tento soubor. Vlastní úplná záloha evitaDB drží katalogový adresář proti smazání během kopírování; prosté kopírování souborů běžící databáze takovou ochranu nemá.

Existují dva způsoby, jak zálohy řešit:

1. **Úplná záloha** – záloha všech datových souborů a WAL souborů, včetně historických.
2. **Aktivní záloha** – záloha pouze aktuálně používaných datových souborů a WAL souborů.

Úplná záloha využívá výše popsaný naivní přístup, ale může být poměrně velká, pokud existuje významné množství historických dat. Na druhou stranu ji lze provádět za běhu databáze, protože jde čistě o kopírování souborů, během kterého není žádný katalogový soubor smazán.

Aktivní záloha se více podobá <a href="#cleaning-up-the-clutter">čištění nepořádku</a>. Pro každý datový soubor je vytvořen nový soubor, který obsahuje pouze sadu záznamů jedné verze <a href="#offset-index">offset indexu</a>—nejnovější, nebo starší, pokud je záloha požadována pro minulý okamžik nebo katalogovou verzi, která je stále <a href="#how-far-back-you-can-travel">dosažitelná</a>. Nejprve se to provede pro soubory kolekcí entit, poté pro katalogový datový soubor a nakonec je vytvořen nový bootstrap soubor obsahující pouze jeden záznam. Systém během zálohování běží normálně (transakce se stále zpracovávají). Díky neměnnosti záloha reprezentuje data k dané verzi a ignoruje jakékoli pozdější změny. Pokud je to požadováno, jsou zahrnuty také WAL soubory—všechny WAL soubory přítomné v katalogovém adresáři při zahájení zálohy, zkopírované po katalogovém datovém souboru. Při obnově jsou transakce, které obsahují data nad rámec zálohované verze, přehrány, takže taková záloha zachytí i změny zapsané do těchto souborů až do okamžiku jejich zkopírování.