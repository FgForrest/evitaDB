---
title: Mezipaměť
perex: Mezipaměť výsledků vzorců opětovně využívá vhodné mezivýpočty mezi dotazy, s rozpočtováním paměti a ověřováním na základě vzorkování.
date: '14.11.2026'
author: Ing. Jan Novotný
translated: 'true'
commit: fc76bda5cefe5473b07716bdf354487484e4d093
---
Mezipaměť výsledků vzorců uchovává v paměti mezivýsledky dotazů pro opětovné použití v pozdějších dotazech. Je **ve výchozím nastavení vypnuta** a lze ji povolit prostřednictvím [konfigurace cache](../operate/configure.md#konfigurace-cache). Pokud je povolena, každá instance engine vlastní jednu mezipaměť výsledků vzorců sdílenou svými katalogy.

## Co se ukládá do mezipaměti

Dotazy jsou vyhodnocovány jako grafy vzorců. Vzorec vypočítá sadu identifikátorů záznamů, které jsou interně reprezentovány jako bitmapa. Oprávněné vzorce mohou tuto bitmapu ukládat do mezipaměti. Výpočty cen také uchovávají vyřešené cenové záznamy, které jejich spotřebitelé potřebují, včetně cen pro jednotlivé vnitřní záznamy, pokud jsou požadovány pro histogram. Výpočty atributových a cenových histogramů mohou uchovávat své výsledky histogramu.

Mezipaměť neuchovává těla entit, kompletní odpovědi na dotazy ani plány dotazů. Zásah do mezipaměti naplní existující výstupy výsledků a cen daného vzorce; vzorec a jeho potomci zůstávají v plánu.

Každý výpočet deklaruje svou **identitu**: svou operaci, relevantní parametry, datové zdroje a seřazené podřízené výpočty. Datové zdroje jsou identifikovány verzovanými identifikátory producentů nebo omezenými kopiemi jejich obsahu. Například režim ceny a požadovaný rozsah mohou být důležité i tehdy, když dva výpočty vybírají stejné záznamy, protože jejich výstupy cen nebo anotace histogramu se mohou lišit. Opětovné použití vyžaduje rovnost celé identity; samotný shodný hash nestačí.

Potvrzená změna operandu mění jeho identitu. Položky pro nezměněné operandy lze stále znovu použít mezi verzemi katalogu, včetně relace čtoucí starší verzi. Při každém potvrzení nedochází k plošnému vyprázdnění mezipaměti. Klíče a výsledky zůstávají v běžícím procesu a nikdy nejsou perzistentní ani sdílené mezi servery.

V rámci plánu může deduplikace sloučit vzorce se stejnými identitami do jedné instance. Každá instance si pamatuje svůj vlastní výsledek. Neexistuje samostatná tabulka v rozsahu dotazu, která by sdílela vypočtené výsledky mezi nezávisle sestavenými odvozenými stromy. Mezipaměť napříč dotazy a memoizace na úrovni instance jsou odlišné mechanismy.

## Kdy může dotaz použít mezipaměť

Kořen plánování může použít mezipaměť pouze tehdy, když jsou splněny všechny tyto podmínky:

- mezipaměť je povolena a mezipaměť tohoto engine je aktivní;
- relace je pouze pro čtení;
- katalog připnutý touto relací je aktivní (`ALIVE`);
- požadavek cílí na typ entity;
- k prováděcímu vláknu není vázána žádná transakce, včetně transakce patřící k obalujícímu volání relace.

Vnořené kontexty plánování dědí rozhodnutí svého rodiče. Načítání těla entity může vytvořit nezávislý kořen plánování, který kontroluje oprávněnost pro svůj vlastní požadavek. Samotná relace pouze pro čtení tedy nestačí k tomu, aby byl dotaz oprávněný, pokud je volán uvnitř transakce jiné relace.

Dychtivé vyhodnocení vzorce při sestavování plánu obchází jak vyhledávání v mezipaměti, tak její přijetí. Provádění nad přednačtenými entitami také obchází obojí: jejich sada dostupných entit se může lišit od úplného indexového vesmíru. Ověřovací testovací běhy plánů v kontextu vlastního dotazu jsou provedení a mohou použít mezipaměť podle stejných pravidel.

Oprávněnost nezaručuje zásah do mezipaměti. Pouze podporované výpočty vzorců a histogramů, které splňují nastavenou minimální odhadovanou složitost, jsou kandidáty. Identita s nepodporovanými vstupy, jako je libovolná funkce, je vázána na svou instanci a nelze ji znovu použít mezi dotazy. Příliš velké identity a jejich předci na nich závislí také zůstávají mimo mezipaměť napříč dotazy.

## Paměťový rozpočet a přijetí

`cacheSizeInBytes` nastavuje cílovou hodnotu pro odhadovanou velikost uchovávaných položek. Rozpočet `0` mezipaměť vypíná. Poplatek zahrnuje výsledek, klíč a režii položky. Cenové payloady zahrnují jak pole, tak případné komponentní mapy; payloady histogramu zahrnují své koše a hodnoty. Nepodporované reprezentace pro uchování jsou odmítnuty, místo aby jim byla přiřazena odhadovaná malá velikost.

Položka je odmítnuta, pokud její poplatek přesáhne jedno procento nastaveného rozpočtu nebo podporovaný rozsah celočíselné váhy. Klíče nad 4 096 váhových jednotek nejsou způsobilé. Tyto limity jsou implementační limity, nezávislé na `minimalComplexityThreshold`, která je vyjádřena v jednotkách odhadované výpočetní náročnosti.

Současná mezipaměť spravuje přijetí a vyřazování v rámci tohoto váženého rozpočtu. Rozpočet je konečný cíl: současná přijetí jej mohou dočasně překročit. Neomezuje paměť dotazů, které právě probíhají. Současné chybějící zásahy pro jeden klíč mohou vypočítat stejný výsledek nezávisle; pouze jeden výsledek je publikován a duplicitní práce je započítána.

`dropEntriesAfterSecondsOfInactivity` řídí expiraci po posledním přístupu a periodický interval údržby. Uvolňování je provedeno podle možností, včetně případů, kdy je mezipaměť nečinná. Hodnota `0` vypíná expirační dobu nečinnosti a její časovač; vyřazování na základě rozpočtu stále platí. Položky, které po změně dat již žádný dotaz nemůže použít, zůstávají do vyřazení, expirace nebo do ukončení engine.

## Ověření a zpracování neshod

`verifyOneHitIn` dává každému zásahu náhodnou šanci na přepočet. Výchozí je jeden z 1 000 zásahů; `1` ověřuje každý zásah a `0` vypíná vzorkování. Během přepočtu jsou vyhledávání v mezipaměti a její přijetí pozastaveny ve všech dosažených kontextech provádění dotazu, včetně nezávislých kořenů načítání. Vzorec si uchová svůj přepočítaný výsledek.

Ověření porovnává kompletní n-tice výsledků: velikost a členství bitmapy, celé cenové záznamy a komponentní mapy a obsah histogramu. Pořadí záznamů pro prodejní cenu je kontrolováno tam, kde na něm spotřebitelé závisí; pouze výstup histogramu pro jednotlivé vnitřní záznamy umožňuje rozdíly v pořadí v rámci entity.

Potvrzená neshoda způsobí selhání detekujícího dotazu s interní chybou. Engine zaznamená omezenou diagnostiku, zaloguje první neshodu, vygeneruje událost neshody pro každou potvrzenou detekci a vypne mezipaměť výsledků vzorců po zbytek životnosti této instance engine. Uchovávané položky jsou zahozeny. Opakovaný požadavek běží s touto mezipamětí vypnutou; ostatní instance engine nejsou ovlivněny. V rámci jedné instance nedochází k automatickému opětovnému zapnutí.

Vzorkování je detektor, nikoli důkaz, že každý podaný výsledek je správný. Přepočet může znovu použít výsledky již uložené v této relaci. Výsledky vložené do jiných právě probíhajících dotazů nejsou po vypnutí mezipaměti staženy zpět.

## Povolení a sledování

Následující serverový YAML povoluje mezipaměť s výchozí minimální složitostí, rozpočtem, expirací a mírou ověřování:

```yaml
cache:
  enabled: true
  reflection: CACHE
  minimalComplexityThreshold: 10K
  cacheSizeInBytes: null
  dropEntriesAfterSecondsOfInactivity: 600
  verifyOneHitIn: 1000
```

Viz [konfigurace cache](../operate/configure.md#konfigurace-cache) pro všechny možnosti, jejich jednotky a chování při nulové hodnotě. Ukládání metadat pro reflection je řízeno nezávisle pomocí `reflection`.

[Referenční dokumentace JFR událostí](../operate/reference/jfr-events.md#formula-cache) uvádí `FormulaCacheStatisticsEvent` a `FormulaCacheMismatchEvent` pod **Formula cache**. Jejich záznamová skupina je `io.evitadb.cache`; viz [pozorovatelnost](../operate/observe.md#výpis-skupin-událostí-pro-záznam) pro nastavení záznamu. Událost se statistikami má výchozí periodu jednu minutu. Její čítače jsou delty od předchozího vysílání; první vysílání zahrnuje práci od vytvoření mezipaměti. Gauge ukazují aktuální pozorování. Pokud je mezipaměť vypnuta, engine neregistruje žádný háček statistik mezipaměti a nevysílá žádnou událost mezipaměti.

[Referenční dokumentace metrik](../operate/reference/metrics.md#externalapi--rest--request) popisuje odpovídající čítače a gauge. Sledujte zásahy a chyby, unikátní a duplicitní přijetí, odmítnutí kvůli velikosti, obcházení při přednačtení a transakcích, vyřazení, ověřovací práci a neshody, spolu s uchovávanými položkami, uchovávanou váhou, rozpočtem a aktivní vlajkou. Statistiky jsou při souběžné práci slabě konzistentní. Události neshody exportují název katalogu, typ entity a třídu vzorce jako štítky. `EngineSettings.queryCacheEnabled` hlásí efektivní stav povolení a aktivity.

[Telemetrie dotazu](../query/requirements/telemetry.md#plán-vzorce) ukazuje existující graf vzorců. Nevzorkovaný zásah zaznamená nulové náklady na výpočet na obnoveném uzlu. Jeho potomci mohou být stále vyhodnoceni později, pokud jiný čtenář potřebuje jejich výstupy. Vzorkovaný zásah si ponechává běžné náklady na výpočet. Ani jeden z těchto nákladů není měřením latence vyhledávání v mezipaměti.

Užitečnost mezipaměti závisí na zátěži, opakovaných výpočtech, zápisech a paměťovém rozpočtu. Pro tuto implementaci nejsou k dispozici žádná měření výkonu, takže její povolení nenese žádný příslib latence ani propustnosti.