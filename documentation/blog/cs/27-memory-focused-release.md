---
title: Vydání 2026.3 snižuje spotřebu paměti a usnadňuje provoz evitaDB
perex: |
  evitaDB 2026.3 je posledním letošním vydáním a jeho hlavním tématem je paměť. Měření celých produkčních katalogů nám ukázalo, že malá pevná režie na každý index, která je na malých datových sadách zanedbatelná, v produkci dohromady zabere o dva řády víc paměti. Největší z těchto nákladů jsme odstraňovali jeden po druhém: pole v listech B+ stromů nyní rostou s obsahem, oddíly s jediným vlastníkem ukládáme jako kompaktní řádky a paměť šetří i několik menších změn. Vydání dále zrychluje bitmapové operace pomocí instrukcí SIMD na Javě 21, přidává index pro rychlé vyhledávání podřetězců a umožňuje vrátit katalog k dřívější verzi. Zálohy a správa databázového stroje jsou nově dostupné přes REST a GraphQL a nové statistiky ukazují, kolik který index stojí a jak často ho dotazy používají.
category: release
date: '14.12.2026'
author: 'Ing. Jan Novotný'
motive: ../en/assets/images/27-memory-focused-release.png
proofreading: 'needed'
---

`2026.3` je posledním letošním vydáním evitaDB. V článku o verzi `2026.2` jsme psali, že se těšíme na konkrétní čísla z produkčních nasazení. Dočkali jsme se jich během podzimu a podle nich jsme změnili pořadí, v jakém jsme se do optimalizací pouštěli.

Jednu změnu jsme málem vrátili, protože na našich ukázkových datech ušetřila jen 1,7 MB. Na produkčním katalogu e-shopu přitom ušetřila 143 MB. Než jsme začali měřit produkční katalogy, vyvíjeli a ověřovali jsme většinu optimalizací na ukázkových datech. Načtou se za pár sekund, takže jsme každou změnu mohli hned vyzkoušet.

Rozdíl způsobuje počet indexů. Kromě indexu celé kolekce udržuje evitaDB oddíl (partition) pro každou referencovanou entitu, například pro kategorii, značku nebo hodnotu parametru. Dotaz zúžený na jednu z nich pak nikdy nemusí sahat na zbytek kolekce. Při několika tisících indexů se pevná režie několika kilobajtů na index snadno přehlédne. Naše ukázková data obsahují asi čtyři tisíce cenových indexů, zatímco produkční katalog s přibližně 430 000 entitami jich má přes 280 000 a indexů entit v něm je celkem přes 560 000. Každý bajt režie na index se tam platí statisíckrát.

Optimalizace jsme proto přestali řadit podle toho, co přinesly na ukázkových datech. Změřili jsme, co v produkčním katalogu zabírá paměť, a postupovali jsme od největších položek. Tabulka porovnává poslední vydání řady `2026.2`, tedy `2026.2.22`, s verzí `2026.3` na stejných produkčních katalozích:

| | `2026.2.22` | `2026.3` | změna |
|---|--:|--:|--:|
| využití haldy po plném GC, katalog A (e-shop, 18 kolekcí, ~500 000 entit) | 12 978 MB | 5 669 MB | −56 % |
| využití haldy po plném GC, katalog B (e-shop, 21 kolekcí, ~136 000 entit) | 1 434 MB | 642 MB | −55 % |
| využití haldy po plném GC, katalog C (e-shop, 16 kolekcí, ~88 000 entit) | 943 MB | 517 MB | −45 % |
| doba načtení katalogu A | 32,8 s | 28,1 s | −14 % |
| přehrání 132 848 zaznamenaných produkčních dotazů na katalogu A: součet časů dotazů | 140,2 s | 103,6 s | −26 % |
| … 99. percentil doby dotazu | 16,7 ms | 11,2 ms | −33 % |
| … 99,9. percentil doby dotazu | 76,6 ms | 23,5 ms | −69 % |
| doba úplné reindexace katalogu A včetně přepnutí nového katalogu do provozu | 29 min 6 s | 24 min 11 s | −17 % |
| … z toho přepnutí nového katalogu do provozu | 49,9 s | 33,5 s | −33 % |
| velikost čerstvě reindexovaného katalogu A na disku | 1 776 MB | 1 674 MB | −6 % |

Pro řádky s haldou načetl server každé verze katalog a provedl dva plné běhy garbage collectoru. Potom jsme zjistili, kolik haldy zůstalo obsazené. Obě verze běžely se stejným nastavením JVM (Java 21, G1, limit haldy 24 GB). Absolutní čísla na tomto nastavení závisejí, pro jiné konfigurace proto lépe vypovídají poměry mezi verzemi. Dobu načtení i časy dotazů jsme měřili na vestavěném databázovém stroji, takže ukazují samotný databázový stroj bez vrstev HTTP a GraphQL, jejichž vylepšení popisujeme dále. Dotazy pocházejí ze záznamu produkčního provozu na katalogu A: 132 848 dotazů ze 116 854 sezení. Záznam jsme pro každou verzi přehráli v nově spuštěných JVM, v každé třikrát, a první průchod v každé JVM jsme jako zahřívací vynechali. Pro každý dotaz jsme ze zbylých průchodů vzali medián jeho časů a součet i percentily v tabulce jsme spočítali z těchto mediánů. U každého jednotlivého dotazu vrátily obě verze stejné entity ve stejném pořadí i se stejným celkovým počtem. Celkový počet u každého dotazu navíc odpovídal tomu, co vrátila produkce, když jsme provoz zaznamenávali.

Řádky s reindexací měří hromadné plnění katalogu přes server. Klient přečetl 468 831 živých entit katalogu A a přes gRPC je po jedné zapsal do nového katalogu na serveru každé verze. Nový katalog jsme pak přepnuli do provozu. Oba servery běžely s haldou 23 GB a se zapnutou kompresí úložiště. Časy jsou průměrem tří běhů každé verze na jinak nevytíženém stroji, přičemž jsme verze střídali. Během hromadného plnění potřeboval server `2026.2.22` dva až čtyři plné běhy garbage collectoru, kdežto `2026.3` ani jeden. Velikost na disku jsme měřili u katalogu, který každá verze nově zapsala, takže ji neovlivňují data, která upgrade nechává ve starých souborech.

# Paměť

## Velikost polí podle skutečného obsahu

V předchozím vydání jsme velká seřazená pole a bitmapy nahradili B+ stromy, díky čemuž je zápis levný bez ohledu na to, do jaké velikosti index naroste. List stromu ale svá pole alokoval rovnou na plnou kapacitu. To vyhovuje velkému indexu, jehož listy se zaplní, ale v katalogu se stovkami tisíc oddílů obsahuje většina indexů jen hrstku hodnot. List stromu, který obsluhuje rozsahové atributy, si bez ohledu na obsah rezervoval místo pro 512 položek, tedy 6 176 bajtů. Rozsahový index v ukázkových datech přitom obsahuje v průměru čtyři hraniční body, takže jeho list využíval méně než jedno procento své kapacity.

Ve verzi `2026.3` si list drží logickou kapacitu v samostatné proměnné a jeho fyzická pole rostou s obsahem. Stejnou změnu jsme udělali u stromů hodnot uvnitř atributových indexů, kde se index s jediným klíčem zmenšil z 3 472 na 408 bajtů.

Pole přizpůsobená obsahu vycházejí v evitaDB levně, protože živý katalog nikdy nemění už potvrzený strom. Běžný B+ strom mění své uzly na místě. Nový klíč zapíše do volného místa v uzlu, takže uzel musí mít volná místa připravená předem, a zápis se musí pomocí zámků koordinovat s vlákny, která tentýž uzel právě čtou ([Lehman a Yao](https://doi.org/10.1145/319628.319663)). Takový strom zaručuje jen to, že každý uzel kromě kořene je zaplněný aspoň z poloviny, přičemž malý index tvoří jen samotný kořen. Při náhodném vkládání jsou jeho uzly zaplněné v průměru asi na 69 % ([Yao](https://doi.org/10.1007/BF00289075)). V evitaDB čtou dotazy potvrzený strom bez zámků. Transakce, která do stromu zapisuje, si měněný list i cestu od něj ke kořeni zkopíruje do vlastní [diff vrstvy](https://evitadb.io/documentation/deep-dive/transactions#software-transactional-memory). Volná místa v potvrzeném listu by tedy byla k ničemu, protože první zápis list stejně zkopíruje. Kopie zdvojnásobí každé své pole, jakmile se zaplní. Při commitu vytvoří evitaDB pro změněnou část stromu nové potvrzené uzly a ta jejich pole, která zůstala aspoň ze tří čtvrtin prázdná, přitom zmenší. List načtený z disku dostane pole přesně tak velká, jak velký je jeho obsah.

Pořadí zbývající práce pak určilo měření produkčního katalogu. Tři ze čtyř největších položek v tomto měření jsme předtím na seznamu vůbec neměli, protože se na ukázkových datech neprojevily. Od té doby musela každá optimalizace ušetřit na produkčních datech aspoň 50 MB.

Během vývoje jsme provedli samostatné měření na starším snapshotu produkčního katalogu e-shopu (18 kolekcí, asi 430 000 entit). Po dvou plných bězích garbage collectoru obsadilo vydání `2026.2.6` 11 683 MB haldy a vývojové sestavení s těmito úpravami 6 154 MB, tedy o 47 % méně. Paměť obsazená poli typu `long` klesla z 2 442 MB na 423 MB a u polí typu `int` z 1 592 MB na 238 MB. Úplná reindexace téhož katalogu trvala se změnou stejně dlouho jako bez ní, takže úspora hromadné plnění nezpomaluje.

## Oddíly s jediným vlastníkem

Oddíly pro jednotlivé referencované entity zrychlují dotazy s omezením `referenceHaving` i výpočet faset. Oddíl referencované entity obsahuje entity, které na ni odkazují, a těm říkáme její vlastníci. U některých referencí má téměř každý oddíl právě jednoho vlastníka. Typickým příkladem jsou obrázky produktu: obrázek obvykle patří jednomu produktu a v jednom produkčním katalogu mělo jediného vlastníka 99,9 % oddílů obrázků. Každý z nich byl přesto úplným objektem indexu, takže zapamatovat si primární klíč jednoho produktu stálo asi 3,7 KB. V celém katalogu zabíralo 317 446 takových oddílů 1,19 GB paměti a jen 63 MB z toho připadalo na primární klíče, kvůli kterým oddíly existovaly.

Ve verzi `2026.3` ukládáme oddíl s jediným vlastníkem jako řádek v kompaktním registru, zhruba za 25 bajtů na položku, a úplný objekt indexu vytvoříme, až když se objeví druhý vlastník. Změnu jsme měřili na produkčním katalogu maloobchodního prodejce s přibližně 440 000 entitami. Srovnávali jsme ji se stejným sestavením, které ukládá každý oddíl jako objekt indexu, takže obě strany už obsahovaly úpravy popsané výše. Díky změně zmizelo 317 446 objektů indexu a ubylo dalších 1 344 MB (19,5 %) obsazené haldy. Katalog se načítá rychleji (26,2 s místo 29,8 s) a na disku zabírá o 4 % méně místa. Dotaz, ve kterém `referenceHaving` filtruje podle atributů obrázků a žádné další omezení ho nezužuje, vyhodnotí evitaDB zhruba 48krát rychleji: za 2,6–4,5 ms místo 157–227 ms. Existující katalogy převede automatická migrace dat při prvním startu `2026.3`. Na zmíněném katalogu trval převod 24 sekund.

## Drobné úspory, které se sčítají

Dvě velké změny doplňuje několik menších:

- **Výstupní buffer si půjčujeme vždy jen na jeden rámec.** Každý otevřený datový soubor, každá transakce i každá kompakce si dříve po celou dobu své existence držely vlastní buffer o nakonfigurované velikosti `outputBufferSize`, přestože data v něm jsou jen během skládání jednoho rámce záznamu. Buffery takové velikosti jsou pro garbage collector G1 „humongous“ objekty a zabírají celé regiony haldy. Nově si buffer půjčíme ze sdíleného poolu, když začneme rámec skládat, a vrátíme ho hned po jeho zapsání. V naší sadě funkčních testů, která má v jedné JVM otevřené stovky katalogů, kleslo průměrné využití haldy po garbage collection ze 7,1 GB na 2,0 GB a celková doba pauz GC ze 143 s na 17 s.
- **Stromy cen a identifikátorů záznamů sestavujeme při načítání katalogu najednou**, místo abychom do nich vkládali záznamy po jednom. Takto sestavené stromy mají plnější listy. Na každém ze dvou produkčních katalogů jsme tím ušetřili asi 100 MB haldy a jejich načítání se zrychlilo o 2,6–4,7 %.
- **Unikátní indexy si už nedrží zvláštní množinu záznamů, které pokrývají.** Četl ji jen výpočet statistik a počet z ní mohl vyjít nižší, než byl skutečný. Výpočet statistik teď počítá záznamy přímo z unikátních hodnot.
- **Paměť transakcí mimo haldu (off-heap)** alokujeme až při prvním použití a uvolníme ji při zavření databázového stroje, místo abychom ji rezervovali předem.

# Výkon

## Java 21 a SIMD v bitmapových operacích

Server i evitaDB vestavěná do aplikace nyní vyžadují Javu 21 (Java klient dál běží i na Javě 17). S přechodem na Javu 21 jsme začali používat [Vector API](https://openjdk.org/jeps/448), přes které může kód v Javě explicitně využívat instrukce SIMD moderních procesorů. Používáme ho ve vlastní verzi knihovny RoaringBitmap, kterou jsme představili v předchozím vydání. Touto knihovnou prochází prakticky každý dotaz, na který evitaDB odpovídá.

Hlavní změna spočívá v tom, že operace, které dříve procházely data několikrát, teď zvládneme v jediném průchodu. Výpočet `AND` dvou bitmapových kontejnerů do existujícího cílového kontejneru dříve vyžadoval dva průchody. Jediný průchod s vektorovými instrukcemi je 1,6–1,8krát rychlejší. Počítání hodnot v rozsahu kontejneru je 1,4krát rychlejší. Změřili jsme také průnik dvou kontejnerů typu pole pomocí SIMD a test členství postavený na instrukci gather. Ani jeden z nich na reálných operandech nepřekonal stávající skalární kód, a proto jsme je do vydání nezařadili.

Vector API je v Javě 21 stále inkubačním modulem, takže ho JVM načte, jen když ji spustíte s `--add-modules jdk.incubator.vector`. Docker image a spouštěcí skripty serveru to udělají za vás. Pokud evitaDB vestavujete do vlastní aplikace a chcete vektorové rutiny využít, přidejte přepínač sami. Vektorové rutiny při startu ověří schopnosti procesoru a spustí autotest. Když modul nebo vhodné vektorové instrukce nejsou k dispozici, přejdou na skalární kód. Která varianta je aktivní, ohlásí jediný řádek v logu. Podrobnosti najdete v [kapitole o Java konektoru](https://evitadb.io/documentation/use/connectors/java).

## Rozsahové dotazy v jediném průchodu

Filtry na rozsahové atributy vyhodnocuje rozsahový index. Pro každý hraniční bod, ve kterém nějaký interval začíná nebo končí, si drží bitmapu záznamů. Dosud odpověď skládaly dva vzorce: první sloučil všechny relevantní bitmapy do pole plného duplicit a druhý tyto duplicity dalším slučováním zase vyrušil. Dotaz přitom potřeboval jen počet pro každý záznam. Ve verzi `2026.3` ho zjistíme přímo v jednom průchodu a výslednou bitmapu skládáme po celých strojových slovech. V našem benchmarku je to 2,2–5,5krát rychlejší podle toho, kolik hraničních bitmap dotaz čte. S parametry, jaké jsme pozorovali v produkci (jediný dotaz tam čte přes 7 000 těchto bitmap), je výpočet 2,2krát rychlejší.

## Rychlé vyhledávání podřetězců

Bez indexu vyhodnocuje evitaDB omezení `attributeContains` a `attributeEndsWith` tak, že otestuje každou z různých hodnot atributu. Pro pár tisíc hodnot to stačí, ale u stovek tisíc kódů nebo identifikátorů se z toho stane nejpomalejší část dotazu. Atributu teď můžete nastavit [akcelerátor filtrování `SUBSTRING_SEARCH`](https://evitadb.io/documentation/use/schema#substring-search). Je to index tříznakových sekvencí (trigramů), který vede přímo k hodnotám, jež mohou hledaný vzor obsahovat. Dotazovací jazyk se nijak nemění. Plánovač dotazů použije index vždy, když je to levnější než testovat jednotlivé hodnoty, a výsledky jsou přesně stejné jako bez něj.

Na produkčním katalogu e-shopu jsme otestovali tři atributy, jejichž hodnoty připomínají identifikátory. Každý z nich má 86 000 až 119 000 různých hodnot. Vyhledávacích vzorů bylo 171 a vzali jsme je přímo z hodnot těchto atributů. U každého vzoru jsme porovnali hledání přes index s procházením všech hodnot. V mediánu byl index 989krát rychlejší a u žádného vzoru nebylo procházení rychlejší než index. Index zabírá paměť navíc a musíte ho deklarovat dříve, než do kolekce vložíte první entitu. U vzorů kratších než tři znaky evitaDB dál testuje každou z různých hodnot. Výhody a nevýhody popisuje [dokumentace schématu](https://evitadb.io/documentation/use/schema#filter-accelerators).

## Menší zrychlení

- **Při čtení entity už nesestavujeme názvy a hodnoty atributů** referencí, o které klient nepožádal.
- **Dokumenty GraphQL po parsování a validaci ukládáme do cache**, takže opakovaný dotaz oba kroky přeskočí. V našem benchmarku, který běží v jednom procesu a nezahrnuje HTTP ani JSON, to zkrátilo dobu zpracování typického dotazu na detail produktu o 21–32 % a paměť, kterou dotaz alokuje, o pětinu až čtvrtinu.
- **Směrování HTTP požadavků pro REST, GraphQL a systémové API** obstarává náš vlastní malý router. Při změně katalogů sestavíme jeho novou kopii. Samotné směrování je 3,5–4,5krát rychlejší a alokuje zhruba třetinu paměti oproti dřívějšku.
- **Při hromadném plnění** ověřujeme jen reference, kterých se mutace skutečně dotkla. Dříve jsme u existující entity znovu kontrolovali všechny reference, což zabíralo pětinu procesorového času zapisovatele. Úplná reindexace produkčního katalogu s asi 430 000 entitami se tím zrychlila o 15 %. Výrazně rychlejší je také schema builder v případě, že definice nahrazuje mnoho svých vlastních dřívějších mutací.

# Provoz evitaDB

## Návrat katalogu k dřívější verzi

Když je zapnutý time travel, můžete nyní katalog v provozu jedinou operací vrátit do stavu, který měl v dřívější verzi nebo v zadaném okamžiku. evitaDB na pozadí vytvoří snapshot katalogu v požadované verzi, obnoví ho do dočasného katalogu vedle běžícího, postaví jeho indexy a nakonec jím původní katalog nahradí. Původní katalog po celou dobu obnovy dál odpovídá na dotazy a přijímá zápisy. Klienti zaznamenají jen poslední krok: výměnu ukazatele, která trvá stejně zanedbatelnou dobu bez ohledu na velikost katalogu. Operace se sleduje jako úloha na pozadí a evitaLab ji nabízí jako akci *Restore to this version*.

Operace je destruktivní. Při výměně evitaDB zahodí původní katalog i s jeho historií a se všemi zápisy potvrzenými po zvolené verzi, včetně zápisů potvrzených během obnovy. Podrobnosti a doporučená opatření najdete v [kapitole o zálohování a obnově](https://evitadb.io/documentation/operate/backup-restore#restoring-a-catalog-to-a-past-version).

S tím souvisí, že historie, kterou si katalog uchovává pro time travel, má nově limit na disku. Dosud nebyla omezená vůbec. Nové nastavení `timeTravelSizeLimitBytes` určuje, kolik místa na disku smí uchovávaná historie zabrat nad rámec aktivní datové sady. Ve výchozím stavu je to 1 GB na katalog. Když historie limit překročí, evitaDB její nejstarší část zahodí. Pokud máte time travel zapnutý a potřebujete se vracet dál do minulosti, zvyšte limit při upgradu.

## Zálohy a správa databázového stroje přes REST a GraphQL

Zálohy a obnovy byly dosud dostupné jen přes gRPC / Java API a evitaLab. Ve verzi `2026.3` je můžete spustit i přes [systémové API REST a GraphQL](https://evitadb.io/documentation/operate/backup-restore#backup-and-restore-through-the-rest-and-graphql-apis), takže k jejich automatizaci stačí `curl`. Každé volání vrátí úlohu, jejíž stav můžete průběžně zjišťovat, a hotovou zálohu si stáhnete jako soubor. Když se záloha nevejde do úložiště exportů, evitaDB ji nyní na limitu zastaví a v chybové hlášce uvede nastavení, které máte zvýšit.

Správu katalogů jsme v těchto systémových API postavili na stejných [mutacích databázového stroje](https://evitadb.io/documentation/use/api/control-engine) jako v gRPC API. Katalogy přes ně můžete vytvářet, duplikovat, přejmenovávat a nahrazovat, přepínat jejich stav a určovat, zda se do nich smí zapisovat. Všechna tři API tak nabízejí stejné operace se stejnou sémantikou. Některé operace GraphQL a REST jsme přitom přejmenovali, podrobnosti najdete v poznámkách k upgradu.

## Cena a využití jednotlivých indexů

Každý příznak indexu ve schématu (`filterable`, `sortable`, `unique` nebo fasetování reference) zabírá paměť a přidává práci při zápisu. Dosud bylo těžké zjistit, které z těchto příznaků katalog skutečně potřebuje. API pro správu ve verzi `2026.3` poskytuje statistiky na dvou úrovních. U katalogu nebo kolekce se můžete zeptat na velikost na disku, fragmentaci datových souborů nebo velikost uchovávané historie. Na každý z těchto údajů se ptáte zvlášť, takže monitorovací nástroj, který potřebuje jednu levnou hodnotu, nespouští drahé výpočty. U jednotlivého indexu zjistíte jeho přesnou velikost na haldě.

Vedle nákladů evitaDB nově počítá, jak často dotazy využívají jednotlivé indexy a schopnosti schématu. Pokud podle řaditelného atributu žádný dotaz už týdny neřadil, můžete zvážit odebrání jeho příznaku `sortable` a ušetřit paměť i práci při zápisu, které s ním souvisejí. Sledování využití je ve výchozím stavu zapnuté a vypnout ho lze nastavením `usageStatisticsTracking`. Když je vypnuté, statistiky hlásí využití jako neměřené, takže index nevypadá nepoužívaný jen proto, že se nic nepočítalo.

Produkční katalog může mít stovky tisíc indexů a jejich statistiky se ze surové odpovědi API čtou špatně. evitaLab je proto zobrazuje přímo. V evitaLab je mnohem víc novinek, než se sem vejde, a proto je popisujeme v [samostatném článku](https://evitadb.io/blog/28-whats-new-in-evitalab).

## Hledání příčin pomalých dotazů

Telemetrie dotazu dříve ukazovala jen to, jak dlouho trvaly jednotlivé fáze. Nyní je to profil dotazu. Kromě časů fází nese jeho kořenový krok metriky celého dotazu, například odhadovaný a skutečný počet vyhovujících záznamů. Na požádání obsahuje profil také plán vzorců, který databázový stroj sestavil, spolu s alternativními indexy, jejichž cenu plánovač spočítal a které zamítl. Vykreslení plánu nepočítá žádný vzorec, takže když si o plán řeknete, nikdy se nespustí části dotazu, které se databázový stroj rozhodl přeskočit. Vykreslení ale do profilu přidá vlastní čas, a proto běh s plánem nelze přímo srovnávat s během bez něj. O jednotlivé části profilu si říkáte vnořenými omezeními, například `queryTelemetry(plan())`, takže později půjde přidávat další části, aniž by se rozbily existující dotazy. Podrobnosti najdete v [kapitole o telemetrii](https://evitadb.io/documentation/query/requirements/telemetry).

Profil zobrazuje i evitaLab, takže se do pomalého dotazu můžete podívat bez čtení surového výstupu telemetrie. Jak to vypadá, ukazuje [článek o evitaLab](https://evitadb.io/blog/28-whats-new-in-evitalab).

## Drobnosti, které se hodí

- GraphQL API nyní načítá reference a rodiče u entit ze všech scope, na které se dotaz ptá. Pokud vnořený filtr nebo řazení referencí čte index, který existuje jen v jednom scope, můžete takové omezení zabalit do `inScope`.
- Časový limit pro navázání spojení v Java klientu lze nastavit a jeho výchozí hodnotu jsme zvýšili ze 3,2 na 10 sekund. Zahrnuje i TLS handshake, který na vytíženém klientském stroji mohl trvat déle než dosavadní limit.
- Atomičnost na úrovni entity, kterou jsme v předchozím vydání opravili pro transakce, nyní platí i během úvodního hromadného plnění (`WARM_UP`): neúspěšný upsert entity evitaDB celý vrátí zpět a plnění může pokračovat.
- evitaDB publikuje [BOM](https://evitadb.io/documentation/use/connectors/java#align-versions-with-the-bom), který ve vašem buildu sjednotí verze všech artefaktů evitaDB. Do Maven Central zároveň publikujeme menší sadu artefaktů.

# Opravy chyb

V milníku 2026.3 jsme uzavřeli 277 issues a většinou šlo o opravy chyb. Počet testů v naší testovací sadě vzrostl z 22 555 ve verzi `2026.2` na 44 053 ve verzi `2026.3` a podíl řádků kódu pokrytých testy stoupl ze 77,2 % na 83,0 %. Nejvíc oprav se týkalo těchto oblastí:

- **Scope.** U dotazů, které kombinují živé a archivované entity (`scope(LIVE, ARCHIVED)`) a používají `inScope` ve filtrech, řazení nebo požadavcích, jsme narazili na mnoho okrajových případů: `inScope` pod `not` nebo `or`, uvnitř `referenceHaving` nebo `entityHaving`, ve vnořeném načítání a v histogramech počítaných přes více scope. Ve všech těchto případech se teď `inScope` chová konzistentně.
- **Reflektované reference.** Velkou skupinu oprav jsme věnovali reflektovaným referencím, které zrcadlí referenci jiné entity. Správně se do nich teď přenášejí změny scope a reference v jednom upsertu, zděděné atributy, duplicitní reference i reference entity na sebe samu.
- **Ceny.** Databázový stroj i načtená entita teď vybírají prodejní cenu podle stejných pravidel a respektují cenový režim dotazu. Když filtru vyhovuje několik cen produktu, řazení podle ceny už neselže a produkt se ve výsledku neobjeví vícekrát. Řazení podle slevy porovnává správné referenční ceny.
- **Histogramy a změny schématu.** Histogramy nad referencemi zůstávají správné, i když v jednom upsertu přijde několik změn téže reference, jazykové varianty nebo scope. Po přejmenování atributu už ve schématu nezůstává původní atribut. Když aplikace při startu definuje z anotovaných tříd nezměněné schéma, schema builder nyní neodešle žádné mutace, takže start aplikace už nekoliduje se souběžnými zápisy.
- **Trvalost dat.** Odstranili jsme řadu situací, kdy v úzkém časovém okně mohl pád nebo souběžná operace zanechat katalog, který se po restartu nenačetl. Šlo o přejmenování nebo nahrazení katalogu, kompakci, rotaci transakčního logu (write-ahead log) a ukončení katalogu během úvodního hromadného plnění (`WARM_UP`).
- **Change Data Capture.** Odběratelé se už bez upozornění nezastaví, když se jejich pozice dostane mimo uchovávanou historii nebo po nahrazení katalogu. Zachycené změny evitaDB z paměti správně uvolňuje. Filtr podle názvu kontejneru už nepropustí kontejner jen proto, že jeho název obsahuje hledaný řetězec.
- **Metriky a logy.** Požadavek, který zrušil klient nebo u kterého vypršel časový limit, se už v logu ani v počítadlech chyb neobjeví jako interní chyba. Dobu trvání požadavků na externí API teď zaznamenáváme do příslušné metriky a do řádků logu zapisujeme dobu trvání požadavku i kontext klienta.

# Upgrade

Verze `2026.3` přináší několik změn, kterým před upgradem věnujte pozornost:

- **Nejdřív si zálohujte data. Upgrade nejde vzít zpět.** Při prvním startu převede evitaDB katalogy zapsané verzí `2026.1` nebo `2026.2` do nového formátu úložiště, který starší verze neotevřou.
- **Před upgradem zkontrolujte výrazy ve svých schématech.** Při načítání katalogu teď evitaDB kontroluje podmínky pro fasetování, podmínky pro histogramy a výrazy, které určují hodnoty histogramů. Takový výraz smí číst hodnotu jen tehdy, když evitaDB dokáže při změně této hodnoty aktualizovat index. Pokud uložené schéma katalogu obsahuje výraz, který těmto pravidlům neodpovídá, katalog se nenačte ([podrobnosti](https://github.com/FgForrest/evitaDB/issues/1922)). Nezávisle na tom evitaEL nyní vyhodnocuje operátory se stejnou prioritou zleva doprava, jak dokumentace vždy uváděla: `10 - 2 + 3` dává `11` (dříve dávalo `5`). Uložený výraz, který takové operátory kombinuje bez závorek, proto může dát jiný výsledek.
- **Po upgradu doporučujeme úplnou reindexaci** jako preventivní opatření. Starší vydání indexovala několik méně obvyklých druhů dat chybně. Verze `2026.3` je indexuje správně, ale položky uložené v indexech před upgradem zůstanou, jak byly, dokud se data znovu nezapíšou. Většina katalogů taková data neobsahuje. Můžete například zapsat všechna data do nového katalogu a tím pak pomocí `replaceCatalog` nahradit původní katalog.
- **Pokud `2026.3` některý katalog nedokáže načíst, označí ho jako `CORRUPTED` a server běží dál.** Katalog smažte a postavte znovu, nebo se vraťte ke své záloze.
- **Javu 21** vyžaduje server i vestavěná evitaDB. Docker image ji už obsahuje.

Ze změn v API uvádíme ty nejviditelnější.

Prodejní cena se řídí cenovým režimem dotazu, takže dotazy s `WITHOUT_TAX` ji vybírají podle ceny bez daně. Pro argumenty `null` v omezeních dotazu platí jednotná pravidla v Javě, evitaQL i REST.

Když na známou HTTP cestu přijde požadavek s nepodporovanou metodou, server odpoví `405` místo `404`. Některé operace s katalogy v systémových API GraphQL a REST jsme přejmenovali. Dokumenty OpenAPI deklarují verzi 3.1.

Vestavěné servery vytvořené bez výslovně zadaného režimu TLS nyní TLS vyžadují. Binární sezení jsme odstranili a all-in-one variantu Java klienta už do Maven Central nepublikujeme.

Úplný seznam s poznámkou k upgradu u každé zpětně nekompatibilní změny najdete v [poznámkách k vydání](https://github.com/FgForrest/evitaDB/releases/tag/v2026.3.0).
