---
title: Mezipaměť
perex: Mezipaměť výsledků vzorců umožňuje opakovaně využít vhodné mezivýsledky v dalších dotazech. Má stanovený paměťový rozpočet a uložené výsledky ověřuje na vzorku.
date: '14.11.2026'
author: Ing. Jan Novotný
translated: 'true'
commit: fc76bda5cefe5473b07716bdf354487484e4d093
---
Mezipaměť výsledků vzorců uchovává mezivýsledky, které lze využít v dalších dotazech. Ve výchozím nastavení je **vypnutá**. Zapnout ji můžete v [konfiguraci mezipaměti](../operate/configure.md#konfigurace-cache). V každé instanci databázového stroje pak všechny její katalogy sdílejí jednu mezipaměť výsledků vzorců.

## Co se ukládá do mezipaměti

Databázový stroj vyhodnocuje dotazy jako grafy vzorců. Vzorec vypočítá množinu identifikátorů záznamů, kterou interně reprezentuje bitmapa. Vzorce, které splní podmínky, mohou bitmapu uložit do mezipaměti. Výpočty cen uchovávají i vybrané cenové záznamy, které potřebují navazující operace, včetně cen jednotlivých vnitřních záznamů, pokud je vyžaduje histogram. Výpočty atributových a cenových histogramů mohou uložit i výsledný histogram.

Mezipaměť neuchovává těla entit, kompletní odpovědi na dotazy ani plány dotazů. Když databázový stroj najde položku v mezipaměti, doplní z ní výsledek a cenové výstupy existujícího vzorce. Vzorec i jeho potomci zůstávají v plánu.

Každý výpočet deklaruje svou **identitu**, kterou tvoří operace, relevantní parametry, datové zdroje a podřízené výpočty v daném pořadí. Datové zdroje určují verzované identifikátory jejich producentů nebo kopie jejich obsahu s omezenou velikostí. Například režim ceny a požadovaný rozsah mohou být důležité, i když dva výpočty vybírají stejné záznamy. Mohou se totiž lišit vrácené ceny nebo anotace histogramu. K opětovnému použití se musí shodovat celá identita. Samotná shoda hashe nestačí.

Potvrzená změna operandu mění jeho identitu. Položky pro nezměněné operandy lze dál používat napříč verzemi katalogu, i v relaci, která čte starší verzi. Commit nevyprázdní celou mezipaměť. Klíče a výsledky zůstávají v běžícím procesu. Databázový stroj je neukládá trvale ani nesdílí mezi servery.

V rámci plánu může deduplikace sloučit vzorce se stejnou identitou do jedné instance. Každá instance si pamatuje vlastní výsledek. Dotaz nemá samostatnou tabulku, přes kterou by nezávisle sestavené odvozené stromy sdílely výsledky. Mezipaměť napříč dotazy a memoizace na úrovni instance jsou odlišné mechanismy.

## Kdy může dotaz použít mezipaměť

Kořenový kontext plánování může použít mezipaměť, jen pokud platí všechny následující podmínky:

- konfigurace povoluje mezipaměť a v této instanci databázového stroje je aktivní;
- relace je pouze pro čtení;
- katalog, ke kterému je relace připnutá, je v provozu (`ALIVE`);
- požadavek cílí na typ entity;
- k vláknu, které dotaz provádí, není vázaná žádná transakce, ani transakce vnějšího volání relace.

Vnořené kontexty plánování přebírají rozhodnutí nadřazeného kontextu. Při načítání těla entity může vzniknout samostatný kořenový kontext plánování, který podmínky ověřuje pro svůj požadavek. Dotaz uvnitř transakce jiné relace tedy nemůže využít mezipaměť, ani když běží v relaci pouze pro čtení.

Při okamžitém vyhodnocení vzorce už během sestavování plánu databázový stroj z mezipaměti nečte ani do ní nezapisuje. Totéž platí pro výpočty nad předem načtenými entitami, protože jejich množina se může lišit od úplné množiny entit v indexu. Zkušební provedení plánu v kontextu dotazu může mezipaměť využít podle stejných pravidel jako běžné provedení.

Splnění podmínek ještě nezaručuje, že se položka v mezipaměti najde. V úvahu připadají jen podporované výpočty vzorců a histogramů, jejichž odhadovaná náročnost dosáhne nastaveného minima. Identita s nepodporovaným vstupem, například s libovolnou funkcí, zůstává vázaná na svou instanci a nelze ji využít v jiném dotazu. Totéž platí pro příliš velké identity a pro identity nadřazených výpočtů, které na nich závisejí.

## Paměťový rozpočet a ukládání položek

`cacheSizeInBytes` určuje cílovou hodnotu pro odhadovanou velikost uložených položek. Rozpočet `0` mezipaměť vypíná. Do velikosti položky se počítá výsledek, klíč a režie. U cenových dat se počítají pole i případné mapy cenových složek, u histogramů jejich buckety a hodnoty. Pokud mezipaměť danou reprezentaci výsledku nepodporuje, odmítne ji, místo aby jí přiřadila odhadem malou velikost.

Mezipaměť odmítne položku, jejíž započítaná velikost přesahuje jedno procento nastaveného rozpočtu nebo podporovaný rozsah celočíselné váhy. Odmítne i klíče nad 4 096 váhových jednotek. Tyto limity jsou nezávislé na `minimalComplexityThreshold`, jehož jednotkou je odhadovaná výpočetní náročnost.

Mezipaměť při souběžném provozu ukládá a vyřazuje položky podle jejich váhy a nastaveného rozpočtu. Rozpočet je cílová hodnota a při souběžném ukládání ji lze dočasně překročit. Neomezuje paměť právě běžících dotazů. Pokud několik dotazů současně nenajde stejný klíč, mohou výsledek vypočítat nezávisle. Mezipaměť zpřístupní jen jeden výsledek a duplicitní práci započítá.

`dropEntriesAfterSecondsOfInactivity` určuje dobu do expirace od posledního přístupu a interval pravidelné údržby. Mezipaměť uvolňuje položky podle možností, i když je nečinná. Hodnota `0` vypíná expiraci při nečinnosti a její časovač. Vyřazování podle rozpočtu funguje dál. Položky, které po změně dat už žádný dotaz nemůže použít, zůstávají v mezipaměti, dokud je neodstraní vyřazení, expirace nebo vypnutí databázového stroje.

## Ověření a zpracování neshod

`verifyOneHitIn` určuje pravděpodobnost přepočtu při každém zásahu do mezipaměti. Standardně se přepočítá v průměru jeden zásah z 1 000. Hodnota `1` ověřuje každý zásah a `0` vypíná vzorkování. Během přepočtu se z mezipaměti nečte ani do ní nezapisuje v žádném z kontextů, které dotaz při provádění použije, včetně samostatných kořenových kontextů načítání. Vzorec si přepočítaný výsledek uchová.

Ověření porovnává celé n-tice výsledků: velikost bitmapy a záznamy, které obsahuje, úplné cenové záznamy s mapami cenových složek a obsah histogramu. Pořadí záznamů pro prodejní cenu se kontroluje tam, kde na něm závisejí navazující operace. Rozdíly v pořadí uvnitř entity připouští jen histogramový výstup s cenami jednotlivých vnitřních záznamů.

Při potvrzené neshodě dotaz, který ji odhalil, skončí interní chybou. Databázový stroj pořídí diagnostický záznam omezeného rozsahu, první neshodu zapíše do logu, pro každou potvrzenou neshodu vydá událost a vypne mezipaměť výsledků vzorců až do ukončení instance. Uložené položky zahodí. Opakovaný požadavek poběží s vypnutou mezipamětí. Ostatních instancí se změna nedotkne. V téže instanci se mezipaměť automaticky znovu nezapne.

Vzorkování pomáhá odhalit neshody, správnost každého vráceného výsledku ale nezaručuje. Přepočet může využít výsledky, které si vzorce už zapamatovaly v rámci téhož dotazu. Výsledky, které už převzaly jiné běžící dotazy, v nich zůstanou i po vypnutí mezipaměti.

## Povolení a sledování

Následující konfigurace serveru v YAML zapíná mezipaměť s výchozím prahem náročnosti, rozpočtem, expirací a četností ověření:

```yaml
cache:
  enabled: true
  reflection: CACHE
  minimalComplexityThreshold: 10K
  cacheSizeInBytes: null
  dropEntriesAfterSecondsOfInactivity: 600
  verifyOneHitIn: 1000
```

V [konfiguraci mezipaměti](../operate/configure.md#konfigurace-cache) najdete všechny volby, jejich jednotky a chování při nulové hodnotě. Ukládání metadat reflexe do mezipaměti řídí samostatná volba `reflection`.

[Referenční dokumentace událostí JFR](../operate/reference/jfr-events.md#cache-výsledků-vzorců) uvádí `FormulaCacheStatisticsEvent` a `FormulaCacheMismatchEvent` v sekci **Cache výsledků vzorců**. Obě patří do skupiny záznamu `io.evitadb.cache`. Nastavení záznamu popisuje kapitola o [pozorovatelnosti](../operate/observe.md#výpis-skupin-událostí-pro-záznam). Událost se statistikami standardně vychází jednou za minutu a čítače v ní uvádějí přírůstky od předchozí události. První událost zahrnuje práci od vytvoření mezipaměti. Metriky typu gauge ukazují aktuální hodnoty. Pokud konfigurace mezipaměť vypíná, databázový stroj nezaregistruje mechanismus sběru jejích statistik ani nevydá žádnou z obou událostí.

[Referenční dokumentace metrik](../operate/reference/metrics.md#cache-vzorců) popisuje odpovídající čítače a metriky typu gauge. Sledujte zásahy a nenalezené položky, jedinečná i duplicitní vložení, odmítnutí kvůli velikosti, přeskočení mezipaměti při práci s předem načtenými entitami a v transakcích, vyřazování, práci při ověřování a neshody. Sledujte také počet uložených položek, jejich celkovou váhu, rozpočet a příznak aktivity mezipaměti. Statistiky jsou při souběžném provozu slabě konzistentní. Události neshody exportují název katalogu, typ entity a třídu vzorce jako štítky. `EngineSettings.queryCacheEnabled` udává, zda je mezipaměť skutečně povolená a aktivní.

[Telemetrie dotazu](../query/requirements/telemetry.md#plán-vzorců) ukazuje existující graf vzorců. Pokud zásah do mezipaměti nevybere vzorkování k ověření, telemetrie u uzlu obnoveného z mezipaměti vykáže nulovou výpočetní náročnost. Jeho potomky může databázový stroj vyhodnotit později, pokud jejich výstup potřebuje jiná část výpočtu. Při ověřovaném zásahu telemetrie vykáže běžnou výpočetní náročnost. Ani jedna z těchto hodnot neměří latenci vyhledávání v mezipaměti.

Přínos mezipaměti závisí na zátěži, opakování výpočtů, zápisech a paměťovém rozpočtu. Pro tuto implementaci zatím nemáme měření výkonu, takže po zapnutí nelze slíbit konkrétní latenci ani propustnost.