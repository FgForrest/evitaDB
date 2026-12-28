---
title: Model ukládání dat
perex: Pokud vás zajímá interní model ukládání dat systému, je tento článek určen právě vám. Z pohledu uživatele není znalost tohoto modelu nutná, ale může vám pomoci pochopit určité aspekty systému a jeho chování. Na rozdíl od mnoha jiných systémů používá evitaDB vlastní model ukládání dat postavený na principu úložiště typu klíč–hodnota s proměnnou délkou hodnoty. Zároveň je ukládání dat výhradně přírůstkové, což znamená, že jednou zapsaná data se již nikdy nemění.
date: '5.4.2024'
author: Ing. Jan Novotný
translated: 'true'
commit: '5d2897bb2aa2a86057444c13cf3ffc671ffa4927'
---
## Základní typy souborů a jejich vztahy

evitaDB ukládá data na disk do adresáře určeného v konfiguraci. Přímo v něm leží zaváděcí soubor databázového stroje (`evitaDB.boot`), jeho write-ahead log (`evitaDB_{index}.wal`) a podadresář pro každý katalog. Zaváděcí soubor a log zaznamenávají změny na úrovni databázového stroje, například vytvoření, přejmenování nebo odstranění katalogu. Při vytvoření katalogu pojmenuje evitaDB jeho podadresář `{catalogName}_{generation}` a uloží tuto vazbu do stavu databázového stroje. Podadresář si tak ponechá jméno i po přejmenování katalogu. Obsahuje všechna data potřebná k načtení katalogu. Názvy souborů v něm mají společný *storage prefix*, obvykle původní název katalogu. Ani ten se při přejmenování nemění. V adresáři najdete:

1. **[Zaváděcí soubor](#zaváděcí-soubor)** – soubor `{storagePrefix}.boot` s klíčovými ukazateli na ostatní soubory.
2. **[Write-ahead log (WAL)](#write-ahead-log-wal)** – soubory `{storagePrefix}_{index}.wal`, kde `index` roste od nuly. Zaznamenávají posloupnost změn katalogu. První soubor WAL vznikne při zápisu první transakce, takže v režimu *warm-up* katalog ještě žádný nemá.
3. **[Datový soubor katalogu](#datové-soubory)** – soubor `{storagePrefix}_{index}.catalog`, kde `index` roste od nuly. Obsahuje data katalogu, například jeho schéma a globální indexy.
4. **[Datové soubory kolekcí entit](#datové-soubory)** – soubory `{EntityType}-{entityTypePrimaryKey}_{index}.collection`, kde `EntityType` je název typu entity v camel case, `entityTypePrimaryKey` je číslo přiřazené kolekci a `index` roste od nuly. Obsahují všechna data příslušné kolekce včetně schématu, indexů a dat entit.

V adresáři katalogu mohou být i malé značkovací soubory. Například `.catalogname` uvádí, kterému katalogu adresář patří.

Soubory na sebe odkazují ukazateli na konkrétní pozice. Zaváděcí soubor ukazuje na [offset index](#offset-index) v datovém souboru katalogu. V něm je mimo jiné hlavička katalogu s odkazem na WAL (soubor WAL a poslední transakci, která se už promítla do datových souborů) a s ukazateli na offset indexy datových souborů jednotlivých kolekcí. Vztahy ukazuje následující diagram:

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

### Struktura záznamů v úložišti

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
    <dd>Délka záznamu v bajtech včetně této hlavičky a kontrolního součtu. Pokud payload pokračuje v dalších záznamech (viz řídicí bit č. 2), ukazatel na záznam obsahuje jejich celkovou délku. Při čtení se součet délek jednotlivých záznamů porovná s touto hodnotou. Neshoda znamená porušení integrity dat.</dd>
    <dt>Řídicí bajt</dt>
    <dd>Jeden bajt, jehož jednotlivé bity jsou příznaky s klíčovými informacemi o povaze záznamu. Bity jsou číslovány od nejméně významného, začínají na nule; bit č. 0 se nepoužívá:<br/><Table><Thead><Tr><Th>Bit č.</Th><Th>Maska</Th><Th>Význam</Th></Tr></Thead><Tbody><Tr><Td>1</Td><Td>`0x02`</Td><Td>záznam uzavírá generaci – v datových souborech ukončuje blok záznamů zapsaných pod jedním generation id a generation id se může změnit až po takovém záznamu</Td></Tr><Tr><Td>2</Td><Td>`0x04`</Td><Td>navazující záznam, jehož payload pokračuje v bezprostředně následujícím záznamu</Td></Tr><Tr><Td>3</Td><Td>`0x08`</Td><Td>pro záznam je k dispozici vypočítaný kontrolní součet</Td></Tr><Tr><Td>4</Td><Td>`0x10`</Td><Td>záznam je komprimovaný</Td></Tr></Tbody></Table></dd>
    <dt>Generation Id</dt>
    <dd>Číslo generace označuje verzi katalogu při zápisu záznamu. Kompakce označuje kopírované záznamy verzí katalogu, nad kterou běží. Záznamy se vyhledávají pomocí <a href="#offset-index">offset indexu</a>. Při jeho načítání se ověřuje, že čísla generací směrem ke starším fragmentům nikdy nerostou. Číslo lze využít také při případné rekonstrukci dat.</dd>
    <dt>Payload</dt>
    <dd>Vlastní data záznamu. Tato sekce může mít proměnnou délku a obsahuje konkrétní informace odpovídající typu záznamu. Velikost výstupního bufferu (viz <a href="/documentation/operate/configure?lang=evitaql#storage-configuration" target="_blank">outputBufferSize</a>) omezuje payload jednoho záznamu (jednoho rámce) a jakékoli jednotlivé řetězcové nebo binární hodnoty v něm. Větší payload pokračuje v bezprostředně následujících záznamech (řídicí bit č. 2), takže velikost uložených dat jako celku není bufferem omezena.</dd>
    <dt>Kontrolní součet - CRC32C</dt>
    <dd>Kontrolní součet používaný k ověření integrity dat v rámci záznamu. Používá se k detekci chyb při čtení dat v sekci payload. Pokrývá payload tak, jak je uložen na disku (komprimovaný, pokud je záznam komprimovaný) a řídicí bajt, ale ne délku záznamu ani generation id. Samotná hodnota CRC32C má 32 bitů a je uložena v 8bajtovém poli. Pokud jsou kontrolní součty vypnuty, pole obsahuje `0xFFFFFFFFFFFFFFFF` a řídicí bit č. 3 není nastaven.</dd>
</dl>

#### Důvod omezení maximální velikosti záznamu

evitaDB při zápisu na disk data pouze připojuje (append-only). Na začátku každého záznamu je přitom jeho délka, kterou databáze zná až po sestavení celého záznamu. Proto záznam nejdřív sestaví v paměťovém bufferu, na jeho začátek doplní výslednou délku a teprve pak ho zapíše na disk.

#### Rozdělení payloadu do více záznamů

Pokud se serializovaná data nevejdou do výstupního bufferu, evitaDB payload rozdělí do několika po sobě jdoucích záznamů. Každý se komprimuje samostatně a má vlastní kontrolní součet. Řídicí bit č. 2 je nastavený u všech záznamů kromě posledního. Při deserializaci signalizuje, že payload pokračuje v dalším záznamu. Jednotlivý řetězec nebo binární hodnotu takto rozdělit nelze. Musí se vejít do jednoho záznamu.

#### Náklady na kontrolní součty a kompresi

Kontrolní součty počítá optimalizovaná varianta CRC32 z JDK, konkrétně <a href="https://www.ietf.org/rfc/rfc3720.txt" target="_blank">CRC32C</a>. Výpočet i ověřování mají minimální režii, takže doporučujeme ponechat kontrolní součty zapnuté, jak je tomu ve výchozím nastavení. Vypnout je můžete volbou `computeCRC32C` v <a href="/documentation/operate/configure?lang=evitaql#storage-configuration" target="_blank">konfiguraci úložiště</a>. Pak evitaDB při čtení existující součty ignoruje a při zápisu nové nepočítá.

Komprese zvyšuje nároky na paměť, protože při ní databáze potřebuje dva stejně velké buffery. Ve výstupním bufferu jsou nekomprimovaná data, ve druhém jejich komprimovaná podoba. Pokud se data kompresí nezmenší, databáze uloží původní verzi, i když pokus o kompresi už něco stál. Při čtení určuje řídicí bit č. 4, zda je před deserializací potřeba dekomprese. Kromě procesorového času na dekompresi čtení žádnou další režii nemá. Většina nákladů na kompresi tedy vzniká při zápisu. Kompresi zapnete volbou `compress` v <a href="/documentation/operate/configure?lang=evitaql#storage-configuration" target="_blank">konfiguraci úložiště</a>. Ve výchozím nastavení je vypnutá. Pokud se při vypnuté kompresi pokusíte načíst komprimovaná data, čtení selže.

### Zaváděcí soubor

Zaváděcí soubor vzniká při inicializaci katalogu. Jako jediný má záznamy pevné délky, uložené jeden za druhým. Při zveřejnění nového stavu katalogu zapíše evitaDB jeden záznam. Právě jeho zápis rozhoduje, který stav katalog načte po restartu. Záznam tedy odpovídá zveřejnění stavu, nikoli jednotlivé transakci.

Zaváděcí soubor se na rozdíl od datových souborů může přepsat. V režimu *warm-up* každý nový záznam nahradí celý soubor, takže v něm zůstane jen nejnovější záznam. Při zkrácení historie (viz <a href="#jak-daleko-do-minulosti-lze-cestovat">jak daleko do minulosti lze cestovat</a>) z něj evitaDB odstraní záznamy starší než nová hranice. V obou případech zapíše nový obsah do dočasného souboru a přejmenováním jím v jediném atomickém kroku nahradí původní soubor.

Tyto záznamy jsou vždy nekomprimované (jinak by nebylo možné udržet pevnou velikost), jsou zapsány pomocí <a href="#struktura-záznamů-v-úložišti">sjednoceného formátu</a>, obsahují kontrolní součet a jsou uloženy v pořadí, v jakém byly vytvořeny. Datová část každého záznamu obsahuje následující:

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
    <dd>Každá dokončená potvrzená transakce posune katalog na další verzi. Jeden zaváděcí záznam přitom může pokrývat několik transakcí. Pokud je systém zpracuje v jednom časovém okně, mohou se verze mezi dvěma po sobě jdoucími záznamy v zaváděcím souboru lišit o více než jedna.<br/>V režimu *warm-up* má katalog verzi `0` a soubor obsahuje jen nejnovější záznam.</dd>
    <dt>Index datového souboru katalogu</dt>
    <dd>Obsahuje index datového souboru katalogu. Pomocí této informace lze sestavit název souboru odpovídající datovému souboru katalogu ve formátu *storagePrefix_&lbrace;index&rbrace;.catalog*. Více datových souborů pro stejný katalog může koexistovat ve složce s různými indexy—starší zůstává na disku po <a href="#kompakce-datových-souborů">kompakci</a>, dokud jej ještě něco potřebuje, například funkce <a href="#cestování-v-čase">cestování časem</a>.</dd>
    <dt>Časové razítko</dt>
    <dd>Čas vytvoření zaváděcího záznamu v milisekundách od `1970-01-01 00:00:00 UTC`. Při <a href="#cestování-v-čase">cestování v čase</a> podle něj evitaDB najde správný zaváděcí záznam.</dd>
    <dt>Ukazatel offset indexu: počáteční pozice</dt>
    <dd>Ukazatel na první bajt zahajovacího záznamu <a href="#offset-index">offset indexu</a> v datovém souboru katalogu.</dd>
    <dt>Ukazatel offset indexu: délka</dt>
    <dd>Délka v bajtech zahajovacího záznamu offset indexu v datovém souboru katalogu. To je zásadní pro správné načtení offset indexu z datového souboru katalogu.</dd>
</dl>

### Datové soubory

Datové soubory obsahují záznamy proměnné délky bez další vnitřní organizace. Jednotlivé <a href="#datové-záznamy">datové záznamy</a> přibývají za sebou v <a href="#struktura-záznamů-v-úložišti">předepsaném formátu</a>. Pozici každého záznamu v souboru eviduje <a href="#offset-index">offset index</a>. Jeho přírůstky evitaDB zapisuje ve stanovených okamžicích za datové záznamy. Ukazatel na výchozí záznam offset indexu (poslední zapsaný) musí ležet mimo datový soubor. U kolekcí entit je v hlavičce katalogu, u datového souboru katalogu je v zaváděcím souboru.

#### Offset index

<SourceClass>evita_store/evita_store_key_value/src/main/java/io/evitadb/store/offsetIndex/OffsetIndex.java</SourceClass> je jednoduchá datová struktura zapsaná jako řetězec fragmentů. Každý fragment je záznam ve <a href="#struktura-záznamů-v-úložišti">standardizovaném formátu</a>, jehož payload začíná touto hlavičkou:

| Informace                                  | Datový typ | Délka v bajtech |
|--------------------------------------------|------------|-----------------|
| Ukazatel předchozího fragmentu: pozice     | int64      | 8B              |
| Ukazatel předchozího fragmentu: délka      | int32      | 4B              |
| Počet položek                              | int32      | 4B              |

Za hlavičkou následují položky:

| Informace                     | Datový typ | Délka v bajtech |
|------------------------------|------------|-----------------|
| Primární klíč                | int64      | 8B              |
| Typ záznamu                  | byte       | 1B              |
| Ukazatel záznamu: pozice     | int64      | 8B              |
| Ukazatel záznamu: délka      | int32      | 4B              |

*Ukazatel předchozího fragmentu* určuje pozici předchozího fragmentu offset indexu v datovém souboru. Úplně první fragment má v obou polích hodnotu `-1`. Všechny fragmenty offset indexu leží v témže souboru. *Počet položek* udává, kolik položek se má načíst z payloadu. U komprimovaného záznamu to z jeho velikosti na disku určit nelze.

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

evitaDB obvykle zapisuje fragmenty offset indexu na konci zpracování transakce nebo několika po sobě jdoucích transakcí z jednoho časového okna. Fragment obsahuje pouze nové, změněné nebo odstraněné záznamy z těchto transakcí. Pokud se položky nevejdou do jednoho záznamu, zapíše evitaDB několik fragmentů za sebou. Generaci uzavírá jen poslední z nich (řídicí bit č. 1).

#### Datové záznamy

Datové záznamy obsahují vlastní data, například schémata, entity a podpůrné struktury, jako jsou vyhledávací indexy. Zda je záznam platný, poznáte pouze z offset indexu.

### Write-Ahead Log (WAL)

Write-ahead log je samostatná datová struktura, do které evitaDB při přijetí commitu zapisuje všechny změny transakce jako serializované mutace. Používá <a href="#struktura-záznamů-v-úložišti">standardní strukturu záznamu</a> a zapisuje mutace v pořadí, v jakém v transakci proběhly. Každá transakce začíná hlavičkou s celkovou délkou v bajtech (`int32`). Za ní následuje záznam <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/mutation/infrastructure/TransactionMutation.java</SourceClass> se základními údaji o transakci a poté jednotlivé mutace. Podle délky v hlavičce můžete rychle přeskočit na další transakci v souboru WAL bez deserializace jednotlivých mutací.

Za každou transakcí ve WAL následuje kumulativní kontrolní součet CRC32C (8 bajtů jako `int64`). Tento kontrolní součet je vypočítán přes všechny bajty zapsané do souboru WAL od začátku až po (ale ne včetně) samotný kontrolní součet. To zahrnuje hlavičky délek transakcí, záznamy TransactionMutation a všechny payloady mutací. Pokud je při ověření nejnovějšího WAL souboru při startu zjištěna neshoda kontrolního součtu, databáze WAL zkrátí na místo poškození a obnoví pouze platné předchozí transakce.

<Note type="info">

<NoteTitle toggles="true">

##### Co kumulativní kontrolní součet detekuje a nedetekuje

</NoteTitle>

Název *kumulativní* může působit, že každý kontrolní součet ručí za celý soubor až do daného bodu. Ve skutečnosti každý ručí za svou vlastní transakci. Rozdíl je důležitý, pokud zvažujete, před čím vás WAL chrání, takže stojí za odstavec.

Kontrolní součet za transakcí je vypočítán ze všech bajtů před ním a tyto bajty zahrnují i kontrolní součty předchozích transakcí. A právě to je ten háček. CRC kontrolní součty mají dobře známou vlastnost: pokud do výpočtu zadáte nějaká data a pak i jejich vlastní kontrolní součet, vždy skončíte na stejné pevné hodnotě, ať byla data jakákoli. Je to trik, který používají síťové protokoly pro kontrolu paketů jedním průchodem. Zde to znamená, že výpočet se fakticky na každém kontrolním součtu resetuje, takže každý nakonec popisuje jen transakci, která mu předchází.

Vaše data jsou tedy stále chráněna, jen dvěma mechanismy místo jednoho:

- **Kontrolní součet odhalí neúplně zapsanou nebo poškozenou transakci.** K tomu může dojít například při výpadku napájení uprostřed commitu nebo když disk vrátí nesprávné bajty. Poškozená transakce kontrolou neprojde a vše zapsané před ní zůstane platné. Proto také vypnutí `computeCRC32C` zpomaluje zápis. Bez kontrolních součtů musí evitaDB poškození předcházet tím, že každý zápis v daném pořadí dokončí přímo na zařízení (viz <a href="/documentation/operate/configure?lang=evitaql#storage-configuration" target="_blank">konfigurace úložiště</a>).
- **Transakce, které jsou přeskládané, opakované nebo chybí, jsou odhaleny verzí katalogu.** Každá transakce je označena verzí katalogu, kterou vytváří, a tato čísla rostou přesně o jedna. Když evitaDB přehrává log, trvá na tom, aby je viděla v tomto pořadí bez vynechání, takže log, jehož transakce byly přeuspořádány, duplikovány nebo zkopírovány odjinud, je odmítnut dříve, než se cokoli z něj použije.

Oba mechanismy slouží k odhalení neúmyslného poškození. Proti úmyslným změnám WAL nepomůže ani jiný kontrolní součet, protože ten, kdo může změnit data, může změnit i jejich kontrolní součty.

</Note>

<Note type="info">

<NoteTitle toggles="true">

##### Co se stane, když se na disku změní hodnota bitu

</NoteTitle>

Úložiště někdy vrátí jiná data, než jaká na ně databáze zapsala. Příčinou může být vadná paměťová buňka, chyba ve firmwaru řadiče nebo problém s kabelem. Tomu žádná databáze nezabrání. evitaDB ale poškozenou transakci rozpozná a při přehrávání ji neuplatní jako platnou změnu dat.

Přepsaný bit kdekoli uvnitř transakce změní bajty, ze kterých byl kontrolní součet vypočítán, takže hodnota na disku už neodpovídá tomu, co se znovu vypočítá při načítání. To platí, ať už se změna týká payloadu mutace, hlaviček záznamů, prefixu délky transakce nebo dokonce samotného uloženého kontrolního součtu. Každý z těchto případů způsobí neshodu.

CRC32C je zvolen proto, že jeho detekční záruky jsou v nejdůležitějších případech přesné, nikoli pravděpodobnostní:

- jediný přepsaný bit je **vždy** detekován;
- sekvence poškozených bitů až do délky 32 bitů—typický tvar hardwarové chyby čtení—je **vždy** detekována;
- u širšího nebo rozptýlenějšího poškození je šance, že poškození projde, asi jedna ku čtyřem miliardám.

Transakce prochází ještě druhou kontrolou. Každý její záznam má vlastní kontrolní součet CRC32C jako součást <a href="#struktura-záznamů-v-úložišti">standardní struktury záznamu</a>. Při přehrávání ho evitaDB ověřuje při deserializaci. Aby se poškození promítlo do dat, musí uniknout oběma kontrolám.

Při startu evitaDB ověřuje každou transakci v nejnovějším WAL souboru—tom, do kterého se zapisovalo, když byl server zastaven. Pokud je zde nalezena neshoda, evitaDB uloží původní soubor jako `_damaged_wal.bck` před tím, než WAL zkrátí na poslední transakci, která prošla ověřením, takže nezkrácené bajty zůstávají k dispozici k inspekci. Identické zálohy jsou znovu použity a různé kopie mají číslovaná jména jako `_damaged_wal_1.bck`. Všimněte si, že tímto se odstraní poškozená transakce *a vše zaznamenané po ní*—log je sekvence a není možné bezpečně aplikovat pozdější změny přes vzniklou mezeru. Vše před poškozenou transakcí je zachováno a přehráno jako obvykle.

S kontrolními součty zapnutými start ověřuje trailery starších WAL souborů, které byly uzavřeny při přechodu logu na další soubor. Pokud trailer neprojde ověřením, evitaDB soubor prohledá a opraví trailer pouze pokud transakce projdou ověřením. Když délka traileru a rozsah verzí odpovídají ověřeným transakcím, evitaDB aktualizuje kontrolní součet traileru. Špatná délka traileru nebo rozsah verzí vyžaduje uložení zálohy původního souboru před přestavbou traileru. Pokud selžou obě kontroly, evitaDB ponechá soubor nezměněný a přestane log otevírat, protože nemůže určit rozsah verzí. Pokud je trailer platný, poškození uvnitř staršího WAL souboru je detekováno při čtení příslušné transakce, například během přehrávání, a čtení skončí chybou.

**Obě kontroly vyžadují zapnutou volbu `computeCRC32C`**, která je ve výchozím nastavení aktivní. Když ji vypnete, kontroly vždy ohlásí shodu a evitaDB může přehrát i poškozená data. Transakce zapsané s vypnutou volbou nemají kontrolní součet, takže případné poškození neodhalíte ani po jejím opětovném zapnutí. Náhradní režim se spoléhá na pořadí zápisů. Chrání před neúplným zápisem transakce při pádu, ale neodhalí nesprávné bajty vrácené diskem. Kontrolní součty vypínejte jen tehdy, když cíleně upřednostňujete propustnost zápisu a počítáte se ztrátou detekce skrytého poškození dat.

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

## Zápis a správa dat

evitaDB data výhradně připojuje (append-only). Jakmile je jednou zapíše, už je nepřepisuje. Tento přístup má výhody i nevýhody.

Na pozitivní straně nemusíte řešit zamykání souborů při souběžném čtení a zápisu, ani spravovat informace o volném místě nebo optimalizovat rozložení dat kvůli defragmentaci. Záznamy mohou mít proměnlivou délku, což poskytuje flexibilitu v ukládaných datech (například můžeme povolit kompresi). Skutečnost, že starší (přepsané) verze logických záznamů zůstávají v souboru, také umožňuje <a href="#cestování-v-čase">cestování v čase</a> a obnovení ze zálohy k určitému bodu v čase (<a href="#zálohování-a-obnovení">zálohování a obnovení</a>).

V souborech se postupně hromadí zastaralá data. Je třeba je pravidelně odstraňovat, aby nezpomalovala start databáze (nepoužívané záznamy stále figurují v <a href="#offset-index">offset indexu</a>) a nezabírala v cache souborového systému místo pro potřebná data. Při <a href="#kompakce-datových-souborů">kompakci</a> databáze kopíruje aktuální záznamy do nového souboru, opět výhradně přidáváním. Protože jsou záznamy různě dlouhé a jejich pozice nelze jednoduše vypočítat, databáze je eviduje v <a href="#offset-index">offset indexu</a>.

Ke kompresi payloadu používá evitaDB algoritmus Deflate z JDK. Výstupní buffer omezuje nekomprimovaný payload jednotlivých záznamů v řetězci. Komprese proběhne až po zaplnění bufferu nebo po zapsání celého payloadu. Pokud komprese payload nezmenší, uloží se nekomprimovaná verze.

### Kompakce datových souborů

Kompakce brání hromadění zastaralých dat v datových souborech. Taková data zpomalují start databáze, protože je musí při čtení projít a přeskočit, a zabírají místo v cache souborového systému, kde by jinak mohla být potřebná data. evitaDB je proto pravidelně odstraňuje podle nastavených <a href="/documentation/operate/configure?lang=evitaql#storage-configuration" target="_blank">prahových hodnot</a>. Kompakce proběhne, když je soubor větší než `fileSizeCompactionThresholdBytes` a podíl aktivních záznamů klesne pod `minimalActiveRecordShare`. Aby evitaDB tentýž soubor nepřepisovala příliš často, čeká od předchozí kompakce alespoň `minCompactionIntervalMilliseconds`. Pokud však podíl aktivních záznamů klesne pod `maxWasteActiveShare`, provede kompakci okamžitě.

Pokud jsou podmínky splněné, kompakce se spustí při dokončování zápisu datového souboru po zpracování transakce nebo při hromadném plnění v režimu *warm-up*. Soubor se tak zbytečně nezvětšuje, ale zpracování může kvůli kompakci trvat déle.

Kompakce je poměrně rychlá. evitaDB vytvoří nový datový soubor s indexem o jedna vyšším a zkopíruje do něj všechny záznamy, na které odkazuje <a href="#offset-index">offset index</a> aktuální verze v paměti. Na konec souboru připíše celý offset index jako řadu navazujících fragmentů. Pak do nadřazeného souboru zapíše ukazatel na nový soubor. U dat kolekce jde o novou hlavičku kolekce v datovém souboru katalogu, u dat katalogu o nový záznam v zaváděcím souboru. Kopírování probíhá po blocích, takže evitaDB záznamy nemusí deserializovat a znovu serializovat. Pokud jsou zapnuté kontrolní součty, zároveň je ověří.

Dokud evitaDB nezveřejní zaváděcí záznam s ukazatelem na nový soubor, platí předchozí zaváděcí záznam a čtenáři dál mohou pracovat s původním souborem. evitaDB ho může smazat až po zveřejnění nového záznamu, pokud ho už žádný čtenář nepoužívá. Při zapnutém <a href="#cestování-v-čase">cestování v čase</a> soubor zůstává na disku jako součást historie v mezích popsaných níže.

### Cestování v čase

Protože evitaDB data jen přidává, můžete se vrátit i k datům, která se v aktuální verzi změnila nebo už v ní nejsou. Původní datový soubor ovšem musí stále existovat. evitaDB vyhledá příslušný zaváděcí záznam a načte offset index z odpovídajícího datového souboru, ať jde o aktivní soubor, nebo o soubor ponechaný na disku po <a href="#kompakce-datových-souborů">kompakci</a>. Podle položky v indexu pak načte příslušný datový záznam.

evitaDB uchovává datové soubory po kompakci jen tehdy, když v <a href="/documentation/operate/configure?lang=evitaql#storage-configuration" target="_blank">konfiguraci úložiště</a> zapnete volbu `timeTravelEnabled`. Ve výchozím nastavení je vypnutá. Bez ní sahá historie jen k poslední kompakci kteréhokoli datového souboru katalogu.

Tento proces není výrazně optimalizován na rychlost—spíše pouze využívá přidávací povahu dat pro vyhledávání historických záznamů (tato funkce sama o sobě z evitaDB nedělá plně temporální databázi specializovanou na časové dotazy). Umožňuje však zpětně sledovat historii záznamu (nebo sady záznamů) a také provádět zálohy databáze k určitému bodu v čase.

#### Jak daleko do minulosti lze cestovat

Historickou verzi lze načíst, jen pokud platí *všechny tři* podmínky. Příslušný záznam musí stále existovat v zaváděcím souboru, datový soubor katalogu, na který ukazuje, musí být stále na disku a totéž platí pro datový soubor každé kolekce, která v dané verzi existovala. Této trojici říkáme **generace**. Limity uchovávání se uplatňují na celé generace, protože po sobě jdoucí zaváděcí záznamy běžně sdílejí jednu generaci.

Indexy souborů, na které zaváděcí záznamy odkazují, mohou jen růst. Historie má proto jedinou hranici. Smazáním souboru s nejnižším indexem u kterékoli součásti přijdete o souvislý úsek nejstarších záznamů a novější zůstanou dostupné. Ani kompakce kolekcí v různých časech nevytvoří v historii mezery. Posun hranice jen uvolní u každé součásti různé množství dat, někdy žádná.

Dostupnou historii vymezují dva nezávislé limity. Platí ten, který posouvá její hranici blíže k současnosti:

- **Retence write-ahead logu** (`transaction.walFileSizeBytes` × `transaction.walFileCountKept`) omezuje, jak daleko sahá historie mutací.
- **[`storage.timeTravelSizeLimitBytes`](../operate/configure.md#konfigurace-úložiště)** omezuje, kolik místa na disku mohou uchovávané generace zabírat nad rámec aktivních dat. Záporná hodnota tento limit vypne. Pak platí jen omezení podle write-ahead logu, které se týká velikosti WAL. Historické datové soubory tedy mohou růst bez omezení.

Ani jeden limit nemůže odstranit data, která ještě někdo čte. Hranice se může posunout nejvýš k nejstarší verzi katalogu, na kterou ještě odkazuje otevřená relace nebo zapisovač.

### Zálohování a obnovení

Katalog lze zálohovat prostým kopírováním souborů v tomto pořadí:

1. Zaváděcí soubor
2. Datové soubory katalogu
3. Datové soubory kolekcí entit
4. Soubory WAL

I když databáze běží, kopírování dat na disku tímto způsobem zachytí aktuální stav konzistentně, pokud během kopírování nedojde ke smazání žádného souboru. Je to proto, že pokud je bootstrap soubor zkopírován jako první, nutně obsahuje správný ukazatel na plně zapsaná data na příslušném místě, na které odkazuje. Databáze zapisuje bootstrap záznam jako poslední—tedy až poté, co jsou všechna data, na která odkazuje, kompletně zapsána. Pokud existují další data, na která nic neukazuje, databázi to při dalším startu nevadí. Navíc pokud jsou WAL soubory kopírovány jako poslední, zachytíte i nejnovější změny. Při obnově se je evitaDB pokusí přehrát. Při startu uloží zálohu nejnovějšího WAL souboru před tím, než zahodí částečně zapsanou transakci na jeho konci, takže přerušený zápis nebrání spuštění databáze z těchto zkopírovaných datových souborů.

Soubory může během kopírování odstranit <a href="#kompakce-datových-souborů">kompakce</a>. Jakmile evitaDB zveřejní zaváděcí záznam s ukazatelem na nový soubor, může původní datový soubor smazat. Pokud jste zaváděcí soubor zkopírovali před tímto okamžikem, potřebujete ještě původní datový soubor. Při vytváření úplné zálohy evitaDB po dobu kopírování chrání adresář katalogu před mazáním. Při samotném kopírování souborů běžící databáze tato ochrana chybí.

Existují dva způsoby, jak zálohy řešit:

1. **Úplná záloha** – záloha všech datových souborů a WAL souborů, včetně historických.
2. **Aktivní záloha** – záloha pouze aktuálně používaných datových souborů a WAL souborů.

Úplná záloha využívá výše popsaný naivní přístup, ale může být poměrně velká, pokud existuje významné množství historických dat. Na druhou stranu ji lze provádět za běhu databáze, protože jde čistě o kopírování souborů, během kterého není žádný katalogový soubor smazán.

Aktivní záloha se podobá <a href="#kompakce-datových-souborů">kompakci</a>. Pro každý datový soubor vytvoří evitaDB nový soubor jen se záznamy z jedné verze <a href="#offset-index">offset indexu</a>. Použije nejnovější verzi nebo starší, pokud zálohujete k minulému okamžiku nebo k verzi katalogu, která je stále <a href="#jak-daleko-do-minulosti-lze-cestovat">dostupná</a>. Nejdřív zálohuje soubory kolekcí, potom datový soubor katalogu a nakonec vytvoří nový zaváděcí soubor s jediným záznamem. Během zálohování dál zpracovává transakce. Protože už zapsané záznamy nemění, záloha odpovídá zvolené verzi i při pozdějších změnách. Na vyžádání přidá po datovém souboru katalogu také všechny soubory WAL, které byly v adresáři katalogu při zahájení zálohy. Při obnově přehraje transakce novější než zálohovaná verze. Taková záloha tedy zachytí i změny zapsané do těchto souborů do okamžiku jejich zkopírování.