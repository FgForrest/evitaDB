---
title: Vydání 2026.3 snižuje paměťovou náročnost a usnadňuje provoz evitaDB
perex: |
  evitaDB 2026.3 je posledním vydáním letošního roku a jeho hlavním tématem je paměť. Měření celých produkčních katalogů nám ukázalo, že některé režie jednotlivých indexů, které na malých datových sadách vypadají zanedbatelně, v produkci narostou o dva řády, a tak jsme je odstraňovali jednu po druhé: pole v B+ stromech, která rostou podle svého obsahu, oddíly s jediným vlastníkem uložené jako kompaktní řádky a řadu menších úspor. Vydání dále přináší bitmapové operace zrychlené pomocí SIMD na Javě 21, index pro rychlé vyhledávání podřetězců, obnovení katalogu do dřívější verze, zálohy a správu enginu přes REST a GraphQL a statistiky, které ukážou, kolik který index stojí a jestli ho vůbec někdo používá.
date: '14.12.2026'
author: 'Ing. Jan Novotný'
motive: ../en/assets/images/27-memory-focused-release.png
proofreading: 'needed'
---

`2026.3` je posledním vydáním evitaDB v tomto roce. V článku o verzi `2026.2` jsme psali, že se těšíme na konkrétní čísla z produkčních nasazení. Dorazila během podzimu a změnila to, na čem jsme pracovali.

Většinu optimalizací jsme vyvíjeli a ověřovali na našem demo datasetu, který se načte za pár sekund a dobře se na něm iteruje. Když jsme ale začali měřit celé produkční katalogy, obrázek se změnil. Jedna změna, kterou jsme málem vrátili, protože na demo datech ušetřila pouhých 1,7 MB, ušetřila na produkčním e-commerce katalogu 143 MB. Důvodem je, že evitaDB drží mnoho malých indexů: kromě indexu celé kolekce udržuje oddíl (partition) pro každou referencovanou entitu — každou kategorii, značku nebo hodnotu parametru —, aby dotaz zúžený na jednu z nich nikdy nemusel sahat na zbytek kolekce. Pevná režie několika kilobajtů na index je neviditelná, dokud jich je pár tisíc. Náš demo dataset drží asi čtyři tisíce cenových indexů; produkční katalog s přibližně 430 000 entitami jich drží přes 280 000 a celkem přes 560 000 indexů entit. Každý bajt režie takového indexu se tolikrát znásobí.

Přestali jsme proto řadit optimalizace podle demo dat, udělali jsme soupis, kam paměť produkčního katalogu skutečně odchází, a seznam jsme procházeli shora. Takhle vypadá celé vydání, když stejné produkční katalogy načte poslední `2026.2` a `2026.3`:

| | `2026.2.22` | `2026.3` | změna |
|---|--:|--:|--:|
| halda po plném GC, katalog A (e-commerce, 18 kolekcí, ~500 000 entit) | 12 978 MB | 5 669 MB | −56 % |
| halda po plném GC, katalog B (e-commerce, 21 kolekcí, ~136 000 entit) | 1 434 MB | 642 MB | −55 % |
| halda po plném GC, katalog C (e-commerce, 16 kolekcí, ~88 000 entit) | 943 MB | 517 MB | −45 % |
| doba načtení katalogu, A | 32,8 s | 28,1 s | −14 % |
| přehrání 132 848 zaznamenaných produkčních dotazů, A: celkový čas dotazů | 140,2 s | 103,6 s | −26 % |
| … 99. percentil doby dotazu | 16,7 ms | 11,2 ms | −33 % |
| … 99,9. percentil doby dotazu | 76,6 ms | 23,5 ms | −69 % |
| doba plné reindexace, A | 29 min 6 s | 24 min 11 s | −17 % |
| … přepnutí reindexovaného katalogu do provozu | 49,9 s | 33,5 s | −33 % |
| velikost čerstvě reindexovaného katalogu na disku, A | 1 776 MB | 1 674 MB | −6 % |

Halda je paměť, kterou server každé verze drží poté, co načetl katalog a proběhly dva plné běhy garbage collectoru, se stejným nastavením JVM (Java 21, G1, limit haldy 24 GB). Absolutní čísla na tomto nastavení závisejí; na jiná nastavení se přenášejí poměry. Doba načtení a řádky s dotazy byly měřeny na embedded enginu, ukazují tedy samotný engine bez vrstev HTTP a GraphQL, jejichž vylepšení popisujeme dále. Dotazy pocházejí ze záznamu produkčního provozu na katalogu A — 132 848 dotazů ze 116 854 session. Každá verze přehrála záznam v čerstvých JVM, vždy třikrát, přičemž první průchod se jako zahřívací nezapočítal. Pro každý jednotlivý dotaz vrátily obě verze stejné entity ve stejném pořadí a se stejným celkovým počtem a celkové počty odpovídaly tomu, co vrátila produkce v době nahrávání provozu.

Řádky s reindexací ukazují hromadné načtení přes server. Klient přečetl 468 831 živých entit katalogu A a po jedné je přes gRPC zapsal do nového katalogu na serveru každé verze (halda 23 GB, zapnutá komprese úložiště), který se pak přepnul do provozu. Časy jsou průměrem tří běhů na verzi na jinak nevytíženém stroji, přičemž se verze střídaly. Server `2026.2.22` během načítání potřeboval dva až čtyři plné běhy garbage collectoru, `2026.3` žádný. Velikost na disku je velikost čerstvě načteného katalogu v každé verzi, takže ji neovlivňuje, co upgrade nechá ve starých souborech.

# Paměť

## Pole velká podle toho, co skutečně obsahují

Předchozí vydání nahradilo velká seřazená pole a bitmapy B+ stromy, díky čemuž byly zápisy levné bez ohledu na to, jak velký index naroste. List stromu však alokoval svá pole rovnou na plnou kapacitu. U velkého indexu, jehož listy se zaplní, je to správná volba. U indexu s hrstkou hodnot ne, a v katalogu se stovkami tisíc oddílů je většina indexů právě takto malá. List stromu za rozsahovými atributy si rezervoval místo pro 512 položek — 6 176 bajtů — bez ohledu na obsah, přitom průměrný rozsahový index na demo datasetu drží čtyři body. List byl zaplněný z méně než jednoho procenta.

V `2026.3` si list drží svou logickou kapacitu v samostatné proměnné a jeho fyzická pole rostou s obsahem. Stejné úpravy se dočkaly stromy hodnot uvnitř atributových indexů, kde se index s jediným klíčem zmenšil z 3 472 na 408 bajtů. O tom, co přijde dál, pak rozhodl soupis produkčního katalogu. Tři ze čtyř největších položek na něm jsme vůbec neměli na seznamu, protože je demo dataset neukazoval, a každá další optimalizace musela na produkčních datech přinést aspoň 50 MB.

Během vývoje jsme na starším snapshotu produkčního e-commerce katalogu (18 kolekcí, asi 430 000 entit) změřili obsazenou haldu po dvou plných bězích garbage collectoru. Vydání `2026.2.6` potřebovalo 11 683 MB, vývojová verze s touto prací 6 154 MB — o 47 % méně. Podle tříd klesla pole typu `long` z 2 442 MB na 423 MB a pole typu `int` z 1 592 MB na 238 MB. Plná reindexace stejného katalogu trvala se změnou i bez ní stejně dlouho, takže se úspora neplatí na straně zápisu.

## Oddíly s jediným vlastníkem

Oddíly pro jednotlivé referencované entity jsou to, co dělá dotazy jako `referenceHaving` nebo výpočty facet rychlými. Některé reference jsou ale tvarované tak, že téměř každý oddíl má právě jednoho vlastníka. Typickým příkladem jsou obrázky produktu: obrázek obvykle patří jednomu produktu a v jednom produkčním katalogu mělo 99,9 % oddílů obrázků jediného vlastníka. Každý z nich byl přesto kompletním objektem indexu a zapamatování primárního klíče jednoho produktu stálo asi 3,7 KB. V celém katalogu zabíralo 317 446 takových oddílů 1,19 GB paměti, z čehož jen 63 MB připadalo na primární klíče, kvůli kterým oddíly existovaly.

`2026.3` ukládá oddíl s jediným vlastníkem jako řádek v kompaktním registru, zhruba po 25 bajtech na položku, a plný objekt indexu vytvoří až ve chvíli, kdy se objeví druhý vlastník. Na produkčním retailovém katalogu s přibližně 440 000 entitami to odstranilo 317 446 objektů indexu a 1 344 MB (19,5 %) obsazené haldy, měřeno nad prací popsanou výše. Katalog se načítá rychleji (26,2 s místo 29,8 s), zabírá na disku o 4 % méně místa a `referenceHaving` nad atributy obrázků, které nezužuje žádné další omezení, odpovídá zhruba 48krát rychleji (za 2,6–4,5 ms místo 157–227 ms). Existující katalogy převede automatická migrace dat při prvním startu `2026.3`; na výše uvedeném katalogu trval převod 24 sekund.

## Drobné úspory, které se sčítají

Dvě velké změny doplňuje několik menších:

- **Výstupní buffery se půjčují jen na dobu, kdy jsou potřeba.** Každý otevřený datový soubor, každá transakce a každá kompakce dříve vlastnily po celou dobu své existence buffer o nakonfigurované velikosti `outputBufferSize`, přestože buffer drží data jen ve chvíli, kdy se skládá jeden rámec záznamu. Buffery této velikosti jsou pro garbage collector G1 „humongous“ objekty a zabírají celé regiony haldy. Nově se půjčují ze sdíleného poolu, když rámec začne, a vracejí se hned po jeho zapsání. V naší sadě funkčních testů, která drží stovky otevřených katalogů v jednom JVM, klesla průměrná halda po garbage collection ze 7,1 GB na 2,0 GB a celkový čas pauz GC ze 143 s na 17 s.
- **Stromy cen a identifikátorů záznamů se při načítání katalogu stavějí hromadně** místo vkládání po jednom záznamu. Hromadně postavené stromy mají plnější listy, což na každém ze dvou produkčních katalogů ušetřilo asi 100 MB haldy a zrychlilo jejich načítání o 2,6–4,7 %.
- **Unikátní indexy si už nedrží zvláštní množinu záznamů, které pokrývají.** Četly ji jen statistiky a mohla dávat nižší počty; statistiky nyní záznamy počítají přímo z unikátních hodnot.
- **Off-heap paměť transakcí** se alokuje až při prvním použití a uvolní se při zavření enginu, místo aby se rezervovala předem.

# Výkon

## Java 21 a SIMD v bitmapových operacích

Server i embedded evitaDB nyní vyžadují Javu 21 (Java driver dál běží i na Javě 17). Spolu s přechodem na novou verzi Javy jsme začali používat [Vector API](https://openjdk.org/jeps/448), které Java kódu umožňuje explicitně využívat SIMD instrukce moderních procesorů. Použili jsme ho ve vlastní verzi RoaringBitmap, kterou jsme představili v předchozím vydání a která leží pod prakticky každým dotazem, který evitaDB počítá.

Klíčovou změnou je sloučení operací, které dříve procházely data několikrát, do jediného průchodu. `AND` dvou bitmapových kontejnerů zapisovaný do existujícího cíle dříve potřeboval dva průchody; v jednom průchodu s vektorovými instrukcemi je 1,6–1,8krát rychlejší. Počítání hodnot v rozsahu kontejneru je 1,4krát rychlejší. Ne každý nápad vyšel: SIMD průnik dvou polových kontejnerů i test členství založený na instrukcích typu gather jsme změřili, na reálných operandech nepřekonaly stávající skalární kód, a proto jsme je nevydali.

Vector API je v Javě 21 stále inkubačním modulem, takže je ho potřeba explicitně zapnout. Docker image a spouštěcí skripty serveru to udělají za vás (`--add-modules jdk.incubator.vector`); embedded aplikace se rozhoduje sama. Vektorové rutiny při startu ověří CPU a spustí autotest, když vektorové instrukce nejsou k dispozici, přejdou na skalární kód a v jediném řádku logu ohlásí, která varianta je aktivní. Podrobnosti najdete v [kapitole o Java konektoru](https://evitadb.io/documentation/use/connectors/java).

## Rozsahové dotazy v jediném průchodu

Filtrování podle rozsahových atributů obsluhuje rozsahový index, který drží bitmapu záznamů pro každý hraniční bod, kde interval začíná nebo končí. Dosud odpověď skládaly dvě formule — jedna sloučila všechny relevantní bitmapy do pole plného duplicit, druhá tyto duplicity v dalším sloučení zase vyrušila, přestože bylo vždy potřeba jen počítadlo pro každý záznam. `2026.3` počítá počty přímo v jednom průchodu a výslednou bitmapu vydává slovo po slově. V našem benchmarku je to 2,2–5,5krát rychlejší podle toho, kolika hraničních bitmap se dotaz dotkne, a 2,2krát rychlejší v podobě, kterou jsme pozorovali v produkci, kde se jediný dotaz dotkne více než 7 000 z nich.

## Rychlé vyhledávání podřetězců

Omezení `attributeContains` a `attributeEndsWith` měla jedno slabé místo: odpovídala testováním každé odlišné hodnoty atributu. Pro pár tisíc hodnot to stačí, ale se stovkami tisíc kódů nebo identifikátorů se z toho stane nejpomalejší část dotazu. Atributu lze nyní přidělit [akcelerátor filtrování `SUBSTRING_SEARCH`](https://evitadb.io/documentation/use/schema#substring-search) — index tříznakových sekvencí (trigramů), který vede přímo k hodnotám, jež mohou hledaný vzor obsahovat. Dotazovací jazyk se vůbec nemění; plánovač dotazů index použije, pokud existuje, a výsledky jsou přesně stejné jako bez něj.

Na produkčním e-commerce katalogu se třemi atributy charakteru identifikátorů s 86 000 až 119 000 odlišnými hodnotami jsme otestovali 171 vyhledávacích vzorů převzatých přímo z hodnot atributů. Medián dotazu byl 989krát rychlejší než procházení všech hodnot a nenašel se vzor, u kterého by procházení vyhrálo. Akcelerátor ale není zadarmo: stojí paměť, vzory kratší než tři znaky se vracejí k procházení a musí být deklarován dříve, než se do kolekce vloží první entita. Kompromisy popisuje [dokumentace schématu](https://evitadb.io/documentation/use/schema#filter-accelerators).

## Menší zrychlení

- **Čtení entity už nematerializuje názvy a hodnoty atributů** referencí, o které klient nežádal.
- **GraphQL dokumenty se parsují a validují jen jednou** a ukládají se do cache; opakovaný dotaz oba kroky přeskočí. V našem benchmarku to ubralo 21–32 % z doby zpracování typického dotazu na detail produktu a pětinu až čtvrtinu jeho alokací.
- **HTTP routing pro REST, GraphQL a systémové API** běží na vlastním malém routeru, který se při změně katalogů postaví znovu jako kopie. Samotný krok routování je 3,5–4,5krát rychlejší a alokuje zhruba třetinu toho, co dříve.
- **Hromadné načítání** ověřuje jen reference, kterých se mutace skutečně dotkla, místo opakované kontroly všech referencí existující entity. Tato kontrola zabírala pětinu CPU zapisovatele; plná reindexace produkčního katalogu s asi 430 000 entitami se zrychlila o 15 %. Schema builder se také už nezpomaluje superlineárně, když se schéma definuje mnoha mutacemi.

# Provoz evitaDB

## Obnovení katalogu do dřívější verze

Když je zapnutý time travel, lze katalog v provozu jedinou operací vrátit do stavu, který měl v dřívější verzi — nebo v daném okamžiku. evitaDB v pozadí vytvoří snapshot požadované verze, obnoví ho do dočasného katalogu vedle běžícího, postaví jeho indexy a nakonec ho vymění za původní. Klienti vidí jen poslední krok a ten je výměnou ukazatele, která trvá stejně zanedbatelnou dobu bez ohledu na velikost katalogu; do té doby původní katalog dál odpovídá na dotazy a přijímá zápisy. Operace se sleduje jako úloha na pozadí a evitaLab ji nabízí jako akci *Restore to this version*.

Jde ale o destruktivní operaci: nahrazený katalog zmizí i se svou historií a se všemi zápisy potvrzenými po zvolené verzi. Podrobnosti a doporučená opatření najdete v [kapitole o zálohování a obnově](https://evitadb.io/documentation/operate/backup-restore#restoring-a-catalog-to-a-past-version).

S tím souvisí, že time travel má nově výslovný limit na disku. Historii, kterou si katalog pro time travel drží, omezuje `timeTravelSizeLimitBytes`, ve výchozím stavu 1 GB na katalog, takže zapnutí time travel už neznamená vzdát se kontroly nad využitím disku. Pokud provozujete time travel a potřebujete se vracet dál do minulosti, zvyšte limit při upgradu — dosud nebyla historie omezená vůbec.

## Zálohy a správa enginu přes REST a GraphQL

Zálohy a obnovy byly dosud dostupné jen přes gRPC / Java API a evitaLab. V `2026.3` je lze spustit i přes [systémové API REST a GraphQL](https://evitadb.io/documentation/operate/backup-restore#backup-and-restore-through-the-rest-and-graphql-apis), takže je jde automatizovat jen pomocí `curl`: volání vrátí úlohu, jejíž stav můžete sledovat, a hotová záloha se stáhne jako soubor. Záloha, která se nevejde do úložiště exportů, se nyní na limitu zastaví a skončí chybou, která jmenuje nastavení, jež je potřeba zvýšit.

Správa katalogů ve stejných systémových API — vytváření, duplikace, přejmenování, nahrazení, přepnutí jejich stavu nebo měnitelnosti — nyní používá stejné [engine mutace](https://evitadb.io/documentation/use/api/control-engine) jako gRPC API, takže všechna tři API nabízejí stejné operace se stejnou sémantikou. Některé operace GraphQL a REST se přitom přejmenovaly; viz poznámky k upgradu.

## Kolik který index stojí a používá ho vůbec někdo?

Každý příznak ve schématu — `filterable`, `sortable`, `unique`, facetování reference — má svou cenu v paměti a na cestě zápisu. Dosud bylo těžké poznat, které z těchto cen se vyplatí platit. Management API v `2026.3` poskytuje statistiky na dvou úrovních. Na úrovni katalogu a kolekce se můžete zeptat na velikost na disku, fragmentaci datových souborů nebo velikost uchovávané historie, každou jako samostatnou složku, takže monitorovací nástroj, který se ptá na jedno levné číslo, neplatí za ta drahá. U jednotlivého indexu zjistíte jeho přesnou velikost na haldě.

Vedle nákladů evitaDB nyní počítá, jak často dotazy jednotlivé indexy a schopnosti schématu skutečně využívají. Atribut označený jako řaditelný, podle kterého už týdny nikdo neřadil, je kandidátem na odebrání příznaku — a s ním i paměti a práce při zápisu, které stojí. Sledování využití je ve výchozím stavu zapnuté a lze ho vypnout přes `usageStatisticsTracking`; když je vypnuté, statistiky hlásí, že hodnota nebyla měřena, místo zavádějící nuly.

Produkční katalog může mít stovky tisíc indexů a jejich statistiky se ze surové odpovědi API čtou špatně. evitaLab je proto zobrazuje přímo.

## Telemetrie dotazů, se kterou se dá pracovat

Telemetrie dotazů bývala sadou časovačů fází. Nyní je profilem dotazu: kromě časování každé fáze ukazuje kořenové metriky a na požádání plán formulí, který engine sestavil, včetně alternativ, které zvažoval, a důvodu, proč zvolil právě tu, kterou použil. Plán se vykreslí bez opětovného výpočtu, takže si o něj můžete říct, aniž byste změnili to, co se měří. Části profilu se vyžadují jako vnořená omezení, například `queryTelemetry(plan())`, takže je později půjde rozšířit bez rozbití existujících dotazů. Viz [kapitolu o telemetrii](https://evitadb.io/documentation/query/requirements/telemetry).

evitaLab zobrazuje i profil, takže se do pomalého dotazu můžete podívat bez čtení surového výstupu telemetrie.

## Drobnosti, které se hodí

- V GraphQL API se reference a rodiče nyní načítají pro entity ze všech dotazovaných scope a vnořený filtr nebo řazení referencí, které čtou index jen jednoho scope, lze zabalit do `inScope`.
- Connect timeout Java driveru je konfigurovatelný a jeho výchozí hodnota se zvýšila ze 3,2 na 10 sekund. Pokrývá i TLS handshake, který na vytíženém klientském stroji mohl trvat déle než původní limit.
- Atomičnost na úrovni entity, kterou jsme v předchozím vydání opravili pro transakce, nyní platí i během úvodního hromadného načtení (`WARM_UP`): neúspěšný upsert entity se vrátí celý a načítání může pokračovat.
- evitaDB publikuje [BOM](https://evitadb.io/documentation/use/connectors/java#align-versions-with-the-bom), který ve vašem buildu sjednotí verze všech artefaktů evitaDB, a sada artefaktů publikovaných do Maven Central je menší.

# Opravy chyb

Milník 2026.3 má 277 uzavřených issues a většina z nich jsou opravy chyb. Znovu vyrostla i naše testovací sada: z 22 555 testů ve verzi `2026.2` na 44 053 ve verzi `2026.3` a podíl řádků kódu pokrytých testy stoupl ze 77,2 % na 83,0 %. Místo výčtu všech oprav uvádíme oblasti, do kterých šlo nejvíc práce:

- **Scope.** Kombinace živých a archivovaných entit v jednom dotazu (`scope(LIVE, ARCHIVED)`) s `inScope` uvnitř filtrů, řazení a požadavků se ukázala mít mnoho okrajových případů — `inScope` pod `not` nebo `or`, uvnitř `referenceHaving` nebo `entityHaving`, ve vnořených načteních nebo v histogramech počítaných přes více scope. Nyní se chovají konzistentně.
- **Reflektované reference.** Velká skupina oprav se týká reflektovaných referencí, které zrcadlí referenci jiné entity: změny scope a reference v jednom upsertu, zděděné atributy, duplicitní reference a reference na sebe sama se nyní propagují správně.
- **Ceny.** Prodejní cena se nyní v enginu i v načtené entitě vybírá podle stejných pravidel a respektuje cenový režim dotazu. Řazení podle ceny už neselže ani nezopakuje produkt, když filtr odpovídá několika jeho cenám, a řazení podle slevy porovnává správné referenční ceny.
- **Histogramy a vývoj schématu.** Referenční histogramy nyní zůstávají správné, když v jednom upsertu přijde několik změn jedné reference, jazyka nebo scope. Přejmenování atributu už ve schématu nenechává původní atribut a definice nezměněného schématu z anotovaných tříd už nevytváří prázdné mutace, které kolidovaly se souběžnými zapisovateli.
- **Trvanlivost dat.** Uzavřeli jsme řadu úzkých oken, ve kterých nešťastný pád nebo souběžná operace — přejmenování nebo nahrazení katalogu, kompakce, rotace write-ahead logu nebo ukončení katalogu, který se ještě zahřívá — mohly zanechat katalog, který se po restartu nenačetl.
- **Change data capture.** Odběratelé se už potichu nezastaví, když jejich pozice vypadne z uchovávané historie nebo když se katalog nahradí, zachycené změny se z paměti správně uvolňují a filtr podle názvu kontejneru už neodpovídá podle podřetězce.
- **Pozorovatelnost.** Požadavek zrušený klientem nebo časovým limitem se už nezapisuje do logu ani nepočítá jako interní chyba, metrika doby trvání požadavků externích API je vyplněná a řádky logu nesou dobu trvání požadavku a kontext klienta.

# Upgrade

`2026.3` přináší několik změn, které před upgradem vyžadují vaši pozornost:

- **Nejprve si zálohujte data — upgrade je jednosměrný.** První start převede katalogy zapsané verzí `2026.1` nebo `2026.2` do nového formátu úložiště, který starší verze neotevřou.
- **Před upgradem zkontrolujte výrazy ve svých schématech.** Podmínky facetování a histogramů a výrazy hodnot histogramů smějí nyní číst jen data, u kterých evitaDB dokáže udržet index aktuální, a kontrolují se při načítání katalogu. Katalog, jehož uložené schéma obsahuje výraz, který tato pravidla odmítnou, se nenačte ([podrobnosti](https://github.com/FgForrest/evitaDB/issues/1922)). Nezávisle na tom se operátory se stejnou prioritou v evitaEL nyní vyhodnocují zleva doprava, jak dokumentace vždy uváděla: `10 - 2 + 3` dává `11` (dříve dávalo `5`), takže uložený výraz, který takové operátory kombinuje bez závorek, se vyhodnotí jinak.
- **Po upgradu doporučujeme plnou reindexaci** jako preventivní opatření, například do nového katalogu, který pak vyměníte pomocí `replaceCatalog`. Starší vydání indexovala několik méně obvyklých druhů dat nesprávně; `2026.3` je indexuje správně, ale položky uložené před upgradem zůstanou, jak byly, dokud se data znovu nezapíšou. Většina katalogů žádná taková data neobsahuje.
- **Katalog, který `2026.3` nedokáže načíst, se hlásí jako `CORRUPTED` a server dál běží.** Smažte ho a postavte znovu, nebo se vraťte ke své záloze.
- **Java 21** je vyžadována serverem i embedded evitaDB. Docker image ji obsahuje.

Z API změn jsou nejviditelnější tyto: prodejní cena se řídí cenovým režimem dotazu (dotazy `WITHOUT_TAX` vybírají podle ceny bez daně), argumenty `null` v omezeních dotazu se řídí jednou sadou pravidel napříč Javou, evitaQL a REST, známá HTTP cesta volaná nepodporovanou metodou odpovídá `405` místo `404`, některé katalogové operace systémových API GraphQL a REST se přejmenovaly, dokumenty OpenAPI deklarují verzi 3.1, embedded servery vytvořené bez explicitního režimu TLS nyní vyžadují TLS, binární session byly odstraněny a all-in-one Java driver se už do Maven Central nepublikuje. Úplný seznam s poznámkou k upgradu pro každou zpětně nekompatibilní změnu najdete v [release notes](https://github.com/FgForrest/evitaDB/releases/tag/v2026.3.0).
