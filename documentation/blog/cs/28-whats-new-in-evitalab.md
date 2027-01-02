---
title: Co je nového v evitaLab
perex: |
  Na začátku roku jsme v evitaLab představili audit log. Od té doby jsme přidali konzoli pro REST API, vizualizaci telemetrie dotazů a přehled katalogu, ze kterého můžete katalog vrátit k dřívější verzi. Symboly teď můžete vyhledávat v celé aplikaci a katalogy i schémata se automaticky aktualizují podle změn na serveru. V článku projdeme všechny novinky včetně drobností, které usnadňují každodenní práci s evitaDB.
category: evitalab
date: '18.12.2026'
author: 'Lukáš Hornych'
motive: ../en/assets/images/28-whats-new-in-evitalab.png
proofreading: 'needed'
---

V [minulém článku o evitaLab](https://evitadb.io/blog/22-auditing-in-evitalab) jsme představili historii mutací, ve které najdete všechny změny svých dat. Od té doby jsme do evitaLab přidali spoustu novinek. Některé využívají nové funkce samotné evitaDB, jiné řeší drobnosti, které nás při ladění vlastních e-commerce aplikací opakovaně zdržovaly. Projdeme je podle toho, kde je v evitaLab najdete.

<Note type="info">

Všechny popsané funkce najdete v nejnovější verzi evitaLab, která je součástí evitaDB a do [evitaLab Desktop](https://github.com/FgForrest/evitalab-desktop) přichází jako automatická aktualizace. Některé z nich, například přehled katalogu nebo vizualizace telemetrie dotazů, využívají nová serverová API a vyžadují evitaDB 2026.3 nebo novější.

</Note>

## Navigace a pracovní prostor

### Vyhledávání symbolů

V katalogu s desítkami kolekcí a stovkami atributů jste se dřív při hledání definic museli proklikávat panelem připojení a prohlížečem schémat. Teď stačí stisknout **Ctrl+K** (na macOS **Cmd+K**) nebo kliknout na lupu v záhlaví panelu připojení a začít psát. Hledat můžete napříč všemi svými katalogy. Ve výsledcích najdete katalogy, kolekce entit, atributy, složené atributy pro řazení, asociovaná data i reference. Z každého výsledku můžete rovnou otevřít příslušnou záložku s tabulkou entit, detailem schématu nebo některou z konzolí. evitaLab hledá v už načtených schématech, takže výsledky dostanete okamžitě. Změny schémat se do vyhledávání promítají automaticky.

![Vyhledávání symbolů](../en/assets/images/28-symbol-search.png "Vyhledávání symbolů")

### Průběžné aktualizace

Když dřív někdo na serveru vytvořil katalog, přidal kolekci nebo změnil schéma, v otevřeném evitaLab jste změnu viděli až po opětovném načtení. Teď evitaLab odebírá změny ze serveru přes jediný stream [Change Data Capture](https://evitadb.io/documentation/operate/observe#change-data-capture). Jakmile server ohlásí změnu, evitaLab aktualizuje katalogy a schémata. Nový indikátor vpravo dole na stavovém řádku ukazuje, jestli je stream připojený a kdy dorazila poslední změna. Na snímku se katalog `newsroom` po vytvoření přes GraphQL API objevil v panelu připojení sám.

V panelu připojení teď také na první pohled poznáte, jestli katalogu chybí soubory (`MISSING`), má zastaralý formát úložiště (`OUT_OF_DATE`) nebo právě prochází upgradem (`BEING_UPGRADED`).

![Automatická aktualizace katalogů a indikátor odběru změn](../en/assets/images/28-live-catalog-refresh.png "Automatická aktualizace katalogů a indikátor odběru změn")

### Režim offline a obnovení pracovního prostoru

Seznam katalogů a schémata si evitaLab nově ukládá do trvalé mezipaměti prohlížeče. Při spuštění rovnou zobrazí uložená data a na pozadí je porovná se serverem, takže se otevře rychleji. Když při práci v evitaLab nebo evitaLab Desktop ztratíte spojení se serverem, třeba při jeho restartu nebo po výpadku VPN, dál uvidíte data z mezipaměti a v panelu připojení se zobrazí stav offline. Dřív v takové situaci evitaLab skončil chybou. Jakmile je server zase dostupný, evitaLab se sám znovu připojí a vše ověří. Záložky, které se nepodařilo načíst, už nezůstávají prázdné a najdete v nich tlačítko *Try again*. Po restartu vám evitaLab otevře záložku, se kterou jste naposledy pracovali.

![Stav offline v panelu připojení](../en/assets/images/28-offline-cache.png "Stav offline v panelu připojení")

### Sdílení záložek pomocí hashe

Do odkazu na sdílenou záložku ukládáme celý její obsah včetně dotazu. U dlouhých dotazů tak může vzniknout odkaz, který už prohlížeč nezvládne otevřít. Do dialogu pro sdílení jsme proto přidali volbu **Copy hash**. Stačí poslat samotný hash. Příjemce si záložku otevře ve svém spuštěném evitaLab přes *Open shared tab* v nabídce **+** na liště záložek. Délka hashe není omezená a nezáleží na tom, kterou instanci evitaLab příjemce používá.

![Dialog pro sdílení s volbou Copy hash](../en/assets/images/28-share-tab-hash.png "Dialog pro sdílení s volbou Copy hash")

## Procházení dat

### Reference v tabulce entit

Dřív jsme v tabulce entit vypisovali reference jako pole primárních klíčů a reprezentativních atributů. U entit s mnoha referencemi z toho byly dlouhé, nepřehledné výpisy. V buňce teď uvidíte jen souhrn, třeba *11 parameterValues references*. Kliknutím na něj otevřete boční panel se všemi referencemi. U každé najdete primární klíč a reprezentativní atributy referencované entity i atributy samotné reference. Podle reprezentativních atributů můžete seznam filtrovat a vyfiltrované reference jedním kliknutím otevřít v nové záložce s tabulkou entit. Stejný postup možná znáte z detailu cen.

![Detail referencí v tabulce entit](../en/assets/images/28-references-detail.png "Detail referencí v tabulce entit")

### Kontextová nabídka buňky a historie

V článku o audit logu jsme slíbili, že se k historii změn dostanete i bez skrytých klávesových zkratek. Teď stačí v tabulce entit kliknout pravým tlačítkem na libovolnou buňku. V kontextové nabídce můžete zkopírovat hodnotu nebo otevřít historii celé entity či konkrétního atributu, ceny, reference nebo asociovaných dat. Tlačítko pro otevření historie přibylo i v záhlaví panelu s detailem buňky.

![Kontextová nabídka buňky tabulky entit](../en/assets/images/28-entity-grid-cell-menu.png "Kontextová nabídka buňky tabulky entit")

V nové záložce s historií uvidíte všechny mutace, které se týkaly dané entity nebo vlastnosti, od nejnovější po nejstarší.

![Historie jedné entity](../en/assets/images/28-entity-history.png "Historie jedné entity")

### Schéma entity přímo z tabulky

Při procházení dat v tabulce entit často potřebujete ověřit, jak je některá vlastnost definovaná. Na lištu nástrojů tabulky jsme proto přidali tlačítko, kterým rovnou otevřete schéma právě prohlížené kolekce. V panelu připojení ho tak už nemusíte hledat.

![Tlačítko pro otevření schématu entity z tabulky entit](../en/assets/images/28-open-entity-schema.png "Tlačítko pro otevření schématu entity z tabulky entit")

### Ruční zadání data a času

Do polí pro datum a čas můžete hodnotu rovnou napsat nebo vložit ze schránky. Platí to třeba pro filtry období v historii mutací a v záznamu provozu, kde jste dřív museli datum vybírat v kalendáři. evitaLab přijímá formáty ISO 8601 a RFC 2822, zápis ve stylu SQL (`2026-12-11 07:21:00`) i formáty podle jazykového a regionálního nastavení, včetně toho, ve kterém sám zobrazuje časové údaje. Čas z transakce tedy stačí zkopírovat a vložit do filtru. Pokud v zadané hodnotě chybí posun vůči UTC, evitaLab vás požádá, abyste ho vybrali.

![Datum zadané do filtru historie mutací](../en/assets/images/28-manual-date-time.png "Datum zadané do filtru historie mutací")

## Konzole

### Konzole pro REST API

Ke konzolím pro evitaQL a GraphQL jsme přidali konzoli pro [REST API](https://evitadb.io/documentation/use/connectors/rest) katalogů i systému. Endpoint si vyberete ze seznamu, který evitaLab sestavuje podle specifikace OpenAPI serveru. V seznamu můžete vyhledávat a filtrovat ho podle kolekce, operace, cesty nebo metody HTTP. URL požadavku tak nemusíte psát ručně.

![Výběr endpointu v konzoli pro REST API](../en/assets/images/28-rest-console-endpoints.png "Výběr endpointu v konzoli pro REST API")

Pro každý parametr endpointu připraví evitaLab vstupní pole. Logické hodnoty, výčty, seznamy i datum a čas mají vlastní ovládací prvky. Tělo požadavku píšete v editoru s doplňováním kódu. Nad parametry vidíte sestavený požadavek a u odpovědi její stavový kód, dobu trvání a velikost. Stejně jako v ostatních konzolích můžete odpověď zobrazit ve vizualizaci výsledků a požadavek spustit s telemetrií dotazu. Konzoli pro REST API otevřete i přímo z vyhledávání symbolů.

![Konzole pro REST API](../en/assets/images/28-rest-console.png "Konzole pro REST API")

K doplňování kódu a validaci podle specifikace OpenAPI používáme v editoru těla požadavku [knihovnu Tomáše Růžičky](https://github.com/ruzito/oas-aware-rest-lang-support). Tomáš ji napsal jako součást své [diplomové práce](https://dspace.cvut.cz/handle/10467/121082) na ČVUT. Díky, Tomáši!

### Vizualizace telemetrie dotazů

Z [telemetrie dotazu](https://evitadb.io/documentation/query/requirements/telemetry) zjistíte, které kroky zpracování dotazu zabraly nejvíc času. Surový výstup v JSON se ale špatně čte, proto jsme do konzolí pro evitaQL, GraphQL a REST přidali grafický přehled. U tlačítka **Run** najdete variantu *Run with telemetry* a ve vizualizaci výsledků nový pohled *Query telemetry*. V přehledu uvidíte celkovou dobu zpracování i to, kolik z ní zabralo plánování, vyhodnocení dotazu a načtení dat. Přehled obsahuje také flame graph všech fází a metriky dotazu, například odhadovanou a skutečnou kardinalitu, náklady a objem dat načtených z disku.

![Přehled telemetrie dotazu](../en/assets/images/28-query-telemetry.png "Přehled telemetrie dotazu")

Každou fázi si můžete otevřít v samostatné záložce s [plánem vzorců](https://evitadb.io/documentation/query/requirements/telemetry#the-formula-plan). V plánu uvidíte, jak evitaDB dotaz skutečně vyhodnotila, a u každého vzorce jeho skutečné náklady a počet řádků. Každou skupinu podobných vzorců uvidíte jako jednu kartu. Kliknutím na ni otevřete celou skupinu v samostatné záložce. Vzorce, které se nepočítaly, můžete skrýt. Plán se hodí, když hledáte příčinu nečekaně pomalého dotazu.

![Plán vzorců dotazu](../en/assets/images/28-query-telemetry-plan.png "Plán vzorců dotazu")

### Formátování dotazů a víc místa v konzoli

Dotazy zkopírované z aplikačních logů bývají na jednom řádku. V konzolích teď najdete dvě tlačítka. Jedním dotaz naformátujete, druhým ho převedete zpět na jeden řádek. Naformátovaný víceřádkový dotaz teď můžete vložit i do polí pro filtrování a řazení v tabulce entit. Panely s dotazem, proměnnými a výsledkem můžete v konzolích skrýt (na snímku s telemetrií výše je takto skrytý panel s dotazem). Po otevření konzole máte na psaní celou šířku, protože panel s výsledkem se zobrazí až po spuštění dotazu.

![Naformátovaný dotaz v evitaQL](../en/assets/images/28-prettify-query.png "Naformátovaný dotaz v evitaQL")

### Opětovné načtení schématu GraphQL

U velkých katalogů trvalo otevření konzole pro GraphQL dlouho, protože si konzole pokaždé stahovala schéma GraphQL. Teď si evitaLab schéma ukládá do mezipaměti, odkud ho používají všechny konzole pro GraphQL. Jakmile se změní schéma katalogu, otevřené konzole si ho samy načtou znovu. Ruční načtení spustíte tlačítkem *Reload GraphQL schema* na liště nástrojů. Pokud načtení selže, uvidíte chybovou hlášku a můžete to zkusit znovu. Dřív v takovém případě zůstalo na obrazovce jen točící se kolečko.

![Tlačítko Reload GraphQL schema](../en/assets/images/28-graphql-schema-reload.png "Tlačítko Reload GraphQL schema")

## Prohlížeč schémat

### Částečné fasetování a histogramové indexy

evitaDB teď umí do indexu faset zařadit jen část referencí daného typu a nad referencemi může udržovat také [histogramové indexy](https://evitadb.io/documentation/use/schema#reference-histograms). Do indexu faset tak můžete zařadit třeba parametry se zaškrtávacími políčky a do histogramového indexu intervalové parametry. V prohlížeči schémat u každého scope vidíte, zda se reference indexují pro fasety či histogramy a jestli to platí jen pro část z nich. Po najetí myší se zobrazí výraz, podle kterého se reference vybírají. V nové sekci *Histogram indexes* najdete histogramové indexy reference včetně výrazů pro výpočet jejich hodnot.

![Schéma reference s částečným fasetováním a histogramovými indexy](../en/assets/images/28-reference-schema.png "Schéma reference s částečným fasetováním a histogramovými indexy")

V konzolích teď vizualizace výsledků zobrazuje i [souhrn referencí](https://evitadb.io/documentation/query/requirements/reference#reference-summary), který v evitaDB 2026.2 nahradil souhrn faset. Souhrn uvádí reference, jejich skupiny a volby i počty výsledků pro jednotlivé volby. Vizualizace také vykreslí histogramy, které dotaz požaduje pomocí [`histogramStatistics`](https://evitadb.io/documentation/query/requirements/reference#histogram-statistics).

![Souhrn referencí ve vizualizaci výsledků](../en/assets/images/28-reference-summary.png "Souhrn referencí ve vizualizaci výsledků")

### Politika řešení konfliktů

Od verze evitaDB 2026.2 můžete podrobněji nastavit, [jak se zjišťují konflikty mezi souběžnými transakcemi](https://evitadb.io/documentation/operate/configure#conflict-policies). U schématu katalogu, entity, atributu, asociovaných dat nebo reference teď v prohlížeči schémat vidíte, jaká politika řešení konfliktů se skutečně uplatní. Uvidíte i její původ: buď je nastavená přímo na dané úrovni, přebírá se z katalogu, nebo vychází z výchozího nastavení databázového stroje. Poznáte také, které položky politiku přepisují vlastním nastavením. Pokud takové nastavení nemá účinek, protože se konflikty u entity kontrolují na obecnější úrovni, zobrazí se varování. Přímo v prohlížeči schémat tak zjistíte, co se na konflikty skutečně kontroluje, bez dohledávání v definici schématu a v konfiguraci serveru.

![Politika řešení konfliktů ve schématu entity](../en/assets/images/28-conflict-resolution-entity.png "Politika řešení konfliktů ve schématu entity")

## Provoz

### Přehled katalogu

V nabídce katalogu v panelu připojení přibyla položka *Catalog preview*. Otevře záložku, ve které máte na šesti stránkách všechno, co server o katalogu ví. Na stránce *Overview* najdete seznam kolekcí a u každé její velikost, počet indexů a počty živých a archivovaných záznamů.

![Stránka Overview v přehledu katalogu](../en/assets/images/28-catalog-preview-overview.png "Stránka Overview v přehledu katalogu")

Na stránce *Storage* zjistíte, kolik místa data zabírají, z čeho se skládají a jak moc jsou soubory fragmentované. Na stránkách *Indexes* a *Memory* se dostanete až k jednotlivým indexům a můžete změřit, kolik paměti každý z nich zabírá. Na stránce *Activity* vidíte commit pipeline i počítadla dotazů a aktualizací. Podle těchto údajů můžete dohledat, proč katalog zabírá víc místa na disku nebo v paměti, než byste čekali.

![Využití úložiště katalogu](../en/assets/images/28-catalog-preview-storage.png "Využití úložiště katalogu")

Na stránce *History* uvidíte, jestli je na serveru zapnutý time travel. U každé verze katalogu tu najdete čas jejího vzniku, počet mutací a velikost write-ahead logu. Každou verzi, ke které se dá vrátit, můžete [obnovit](https://evitadb.io/documentation/operate/backup-restore#restoring-a-catalog-to-a-past-version) akcí *Restore to this version*. Obnovenou verzí můžete nahradit původní katalog nebo některý jiný. Můžete ji také zpřístupnit pod novým názvem a prohlédnout si data ve stavu před nepovedeným importem, aniž byste sáhli na živý katalog. Server provede celou obnovu jako jedinou úlohu a nahrazovaný katalog přitom dál obsluhuje požadavky až do chvíle, kdy ho vystřídá obnovená kopie.

![Historie verzí katalogu](../en/assets/images/28-catalog-preview-history.png "Historie verzí katalogu")

### Export provozu z bufferu

V prohlížeči [záznamu provozu](https://evitadb.io/documentation/operate/observe#traffic-recording) přibyla akce *Export traffic buffer*. Stáhne provoz, který server právě drží v kruhovém bufferu, a nahrávání kvůli tomu nemusíte předem spouštět. Když se něco právě stalo, zachytíte tak i provoz, který tomu předcházel, dřív než ho v bufferu přepíšou novější záznamy.

![Akce Export traffic buffer](../en/assets/images/28-export-traffic-buffer.png "Akce Export traffic buffer")

## Drobnější vylepšení

- Šířku panelu připojení změníte tažením za jeho okraj.
- Při stahování větších souborů ze serveru, například záloh nebo exportů, vidíte ukazatel průběhu. Velké soubory se už stáhnou bez chyby.
- V prohlížeči záloh najdete i zálohy, které server vytvořil automaticky podle plánu.
- Odkazy na sdílené záložky fungují, i když jejich obsah není komprimovaný.
- Když je na serveru vypnutý time travel (`storage.timeTravelEnabled`), je v dialogu pro zálohování volba zálohy k určitému okamžiku nedostupná a dialog vysvětlí proč. Dřív šla vybrat a záloha pak selhala.

## Závěr

Většina těchto novinek vzešla z naší každodenní práce s evitaDB. Doufáme, že ušetří čas i vám. Pokud vám v evitaLab něco chybí nebo narazíte na chybu, dejte nám vědět na [GitHubu](https://github.com/FgForrest/evitalab/issues) nebo na [Discordu](https://discord.gg/VsNBWxgmSw).
