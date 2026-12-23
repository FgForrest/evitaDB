---
title: Telemetrie
date: '7.12.2023'
perex: Když provozujete komplexní databázový systém, často potřebujete vědět, co se děje „pod kapotou“ databázového enginu, abyste mohli optimalizovat své dotazy a podobně. Telemetrie je sada nástrojů, která vám pomáhá pochopit, jak jsou vaše akce plánovány a prováděny.
author: Bc. Lukáš Hornych
proofreading: done
preferredLang: evitaql
translated: 'true'
commit: '3c3c70085d844892e44b2636dc36eb1a05bdbefc'
---
## Telemetrie dotazu

<LS to="e,j,r,c">

```evitaql-syntax
queryTelemetry(
    requireConstraint:plan?
)
```

<dl>
	<dt>requireConstraint:plan?</dt>
	<dd>
		Volitelné další části profilu, v libovolném pořadí a každá nejvýše jednou. Bez jakékoli z nich
		profil obsahuje časování fází a základní metriky — to je to, co vrací samotné `queryTelemetry()`.
		`plan()` navíc vrací plán vzorce, který sestavil engine dotazu — viz
		<LS to="j,e,r">[plán vzorce](#plán-vzorce)</LS><LS to="c">plán vzorce</LS> níže. Části jsou samostatné
		omezení, aby pozdější části mohly nést parametry a části bylo možné kombinovat.
	</dd>
</dl>

</LS>
<LS to="g">

Telemetrie je vyžádána výběrem pole `queryTelemetry` v extra výsledcích dotazu. Pole přijímá
volitelný argument:

<dl>
	<dt>requirements</dt>
	<dd>
		Volitelné další části profilu, jako objekt s klíči podle názvu části. Bez argumentu —
		nebo s prázdným objektem — profil obsahuje časování fází a základní metriky.
		`requirements: { plan: true }` navíc vrací plán vzorce, který sestavil engine dotazu — viz plán
		vzorce níže. Objekt má stejnou strukturu jako hodnota `queryTelemetry` v ostatních API, takže pozdější části,
		které přijímají parametry, se v něm také objeví.
	</dd>
</dl>

O argumentu, nikoli o výběrové množině, rozhoduje engine, co vypočítá: výběr pole `plan` bez jeho vyžádání
v `requirements` vrací `null` v každém kroku. Pole může být vybráno několikrát pod různými aliasy, ale všechny jeho
výskyty v dotazu musí žádat o stejné části — dotaz vypočítá jediný profil.

</LS>

<LS to="j,e,r"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/QueryTelemetry.java</SourceClass> požadavek</LS>
<LS to="c"><SourceClass>EvitaDB.Client/Queries/Requires/QueryTelemetry.cs</SourceClass> požadavek</LS>
<LS to="g">pole extra výsledku `queryTelemetry`</LS>
vyžaduje vypočítanou telemetrii dotazu pro aktuální dotaz. Telemetrie obsahuje podrobné informace o čase zpracování dotazu
a jeho rozložení na jednotlivé operace.

Objekt telemetrie dotazu reprezentuje jednu provedenou operaci s případně vnořenými dalšími operacemi a obsahuje
následující data:

<dl>
	<dt>operation</dt>
	<dd>
		Fáze provádění dotazu.
		Možné hodnoty lze nalézt ve třídě <LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/extraResult/QueryTelemetry.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/ExtraResults/QueryTelemetry.cs</SourceClass></LS>.
	</dd>
	<dt>start</dt>
	<dd>
		Kdy tento krok začal, v nanosekundách. Toto <strong>není</strong> časová značka reálného času a nikdy by neměla být
		zobrazena jako datum.
		V embedded Java je to syrový monotónní čítač, který má smysl pouze ve vztahu k jinému čtení ze stejné JVM.
		Přes REST, GraphQL nebo gRPC je to počet nanosekund uplynulých od začátku kořenového kroku,
		takže offset kořene je nula.
	</dd>
	<dt>startedAt</dt>
	<dd>
		Okamžik reálného času, kdy dotaz začal. Nese pouze <strong>kořenový</strong> krok — to je to, co
		ukotvuje celý strom v čase, takže profil lze korelovat s logy, trasováním nebo jiným dotazem.
		<LS to="j,e,c,g">Každý další uzel hlásí <code>null</code>.</LS>
		<LS to="r">REST toto pole u ostatních uzlů vynechává.</LS>
		Pro zjištění pozice potomka v reálném čase přičtěte jeho nanosekundový offset ke kořenovému <code>startedAt</code>.
		V embedded Java je offset <code>child.start - root.start</code>. V REST, GraphQL a gRPC
		je <code>start</code> potomka již offset.
		<LS to="r">Před sčítáním analyzujte řetězec <code>start</code> potomka jako 64bitové celé číslo.</LS>
	</dd>
	<LS to="j,e,c,r">
	<dt>steps</dt>
	<dd>
		Vnitřní kroky tohoto kroku telemetrie (dekompozice operace). Stejná struktura jako nadřazený objekt telemetrie.
	</dd>
	</LS>
	<LS to="g">
	<dt>level</dt>
	<dd>
		Úroveň tohoto kroku v profilu, kořen je vždy <code>1</code>. GraphQL vrací profil jako
		<strong>plochý seznam</strong> místo vnořeného stromu — viz poznámka níže — a toto je vlastnost, která
		nese strukturu. Kroky přicházejí v pre-order pořadí, takže rodičem každého kroku je nejbližší předchozí
		krok s nižší <code>level</code>.
	</dd>
	<dt>stepsCount</dt>
	<dd>
		Počet přímých podkroků, na které se tento krok rozložil, takže list lze poznat bez pohledu dopředu v seznamu.
		Platně <code>0</code> i u kořene, pokud plánování dotazu bylo zkráceno.
	</dd>
	</LS>
	<dt>arguments</dt>
	<dd>
		Argumenty fáze zpracování — například, který index byl vybrán a za jakou odhadovanou cenu.
	</dd>
	<dt>spentTime</dt>
	<dd>
		Doba trvání v nanosekundách, zahrnující tento krok a vše vnořené pod ním.
	</dd>
	<LS to="g,r">
	<dt>selfTime</dt>
	<dd>
		Doba trvání v nanosekundách, kterou tento krok strávil vlastní prací. Engine odečítá čas započítaný
		jeho přímými potomky od jeho <code>strávený čas</code>. <code>strávený čas</code> rodiče se může lišit od
		součtu dob jeho potomků.
	</dd>
	<dt>formattedSpentTime, formattedSelfTime</dt>
	<dd>
		Stejné dvě doby trvání převedené do čitelné podoby (např. <code>16,6 ms</code>), takže klient je nemusí
		formátovat sám.
	</dd>
	</LS>
	<LS to="j,e,g,r">
	<dt>plan</dt>
	<dd>
		Struktura vzorce, který engine sestavil pro tuto fázi — viz
		<LS to="j,e,r">[plán vzorce](#plán-vzorce)</LS><LS to="g">plán vzorce</LS> níže. Přítomno
		pouze pokud o to dotaz požádal, a pak pouze ve fázích, které vlastní vzorec.
	</dd>
	<dt>metrics</dt>
	<dd>
		Typované číselné měření, které engine vypočítal při zodpovídání dotazu. Zatímco trvání výše říkají
		<em>kam</em> čas šel, tyto říkají <em>proč</em> — viz tabulka níže. Zaznamenáno pouze u <strong>kořenového</strong>
		kroku. <LS to="g">Ostatní uzly hlásí <code>null</code>.</LS>
		<LS to="r">REST toto pole u ostatních uzlů vynechává.</LS>
	</dd>
	</LS>
</dl>

<LS to="j,e,g,r">

Samotné metriky:

| Metrika | Význam |
|---|---|
| `estimatedCardinality` | Kolik záznamů **očekával** plánovač, že filtr odpovídá |
| `actualCardinality` | Kolik záznamů filtr **opravdu** odpovídal, před stránkováním |
| `estimatedCost` | Cena, kterou plánovač odhadl pro zvolený vzorec |
| `actualCost` | Cena, kterou vzorec skutečně způsobil při běhu |
| `recordsReturned` | Kolik záznamů bylo vráceno, tj. velikost požadované stránky |
| `ioFetchCount` | Kolikrát bylo čteno ze storage při sestavování odpovědi |
| `ioFetchedSizeBytes` | Kolik bajtů bylo přečteno ze storage |
| `prefetched` | Zda plánovač filtroval nad přednačtenými těly entit místo konzultace indexů — přečtěte před interpretací plánu, viz níže |

První dvojice, kterou stojí za to sledovat, je `estimatedCardinality` oproti `actualCardinality`. Odhad, který je
řádově mimo, je *důvod*, proč engine vybral právě tento index, a je to obvyklé vysvětlení pro plán, který
vypadá špatně — žádné množství časových údajů to neodhalí. `estimatedCost` a `actualCost` je stejná srovnávací dvojice
na bezrozměrné škále plánovače: srovnatelné mezi plány téhož dotazu, bez absolutního významu.

<Note type="warning">

Každá metrika je **volitelná a chybějící není nula**. Metrika je zaznamenána tam, kde engine zrovna
hodnotu vypočítá, takže její absence znamená "neměřeno v této fázi" — což je záměrně jiné než
naměřená nula. Dotaz zodpovězený pouze z indexů může mít naměřenou nulu v `ioFetchCount`, protože
neprovedl žádné čtení ze storage. Nastavení neměřeného počtu na nulu by hlásilo měření, které engine nikdy neprovedl.

</Note>

</LS>

<LS to="g">

<Note type="info">

**GraphQL vrací profil zploštělý.** Ostatní API vnořují podkroky každého kroku dovnitř něj; GraphQL vrací
jediný seznam kroků v pre-order pořadí, každý s vlastností `level`. Důvodem je, že v GraphQL rozhoduje *klient*,
jak hluboko vybírá, takže vnořené pole `steps` by vás nutilo psát výběrovou množinu tak hlubokou, jako je
nejhlubší dotaz, který kdy budete chtít profilovat — a tiše by ořízlo cokoli hlubšího. Plochý seznam nemá žádný
hloubkový limit a už má tvar, který konzumuje flame chart. Extra výsledek `hierarchy` dělá totéž ze stejného důvodu.

Strom zrekonstruujete tak, že projdete seznam a každý krok připojíte k nejbližšímu předchozímu kroku s nižším `level`.
Plán vzorce kroku je zploštělý stejně: je to seznam uzlů plánu v pre-order pořadí a rodičem uzlu je nejbližší
předchozí uzel s nižším `level`.

Všimněte si také, že nanosekundové doby trvání přicházejí jako **řetězce**, ne čísla: `Long` je v tomto API
vlastní skalár, aby hodnoty přesahující bezpečný rozsah celých čísel v JavaScriptu přežily beze změny.

</Note>

</LS>

<LS to="r">

<Note type="info">

REST kóduje každé 64bitové celé číslo jako desetinný JSON řetězec. V telemetrii to zahrnuje `start`, `spentTime`,
`selfTime`, `hash` plánu, `estimatedCost` a `actualCost` a všechny číselné metriky. Tyto řetězce analyzujte
jako celé číslo, které zachová všech 64 bitů, než provedete aritmetiku. 32bitové `id`, `refTo` a
`resultCount` plánu jsou JSON čísla.

**Tvar require.** `queryTelemetry` přijímá buď booleovskou podobu omezení bez parametrů, nebo
objekt s klíči podle dalších částí profilu:

```json
"queryTelemetry": true              // pouze časování
"queryTelemetry": { "plan": true }  // časování plus plán vzorce
```

`true` je forma, ve které bylo `queryTelemetry` vždy zapisováno a stále funguje; `false` požadavek vynechá,
přesně jako vždy. Prázdný objekt `{}` je totéž jako `true`.

</Note>

</LS>

<LS to="j,e,g,r">

## Plán vzorce

Časování říká, *kde* se dotaz zdržel; plán říká, *co dělal*. Vyžádejte si jej pomocí části `plan`
profilu — <LS to="j,e">`queryTelemetry(plan())`</LS><LS to="r">`"queryTelemetry": { "plan": true }`</LS>
<LS to="g">`queryTelemetry(requirements: { plan: true })`</LS> — a kroky, které vlastní vzorec,
navíc nesou strukturu tohoto vzorce:

- každá **alternativa výběru indexu** nese kandidáta, kterého plánovač ohodnotil, *včetně těch, které prohrály*
- **kořen** nese plán, který skutečně běžel

První bod je ten, který stojí za námahu. Každý engine vám řekne, co udělal; málokterý vám řekne, co
zvažoval a odmítl, a za jakou odhadovanou cenu. To je informace, která vysvětluje plán, který vypadá špatně.

Každý uzel plánu hlásí:

| Vlastnost | Význam |
|---|---|
| `id` | Identita **instance** vzorce, stabilní napříč jeho výskyty v plánu |
| `refTo` | Nastaveno pouze u opakovaného výskytu, odkazuje zpět na `id`, které jej popisuje |
| `hash` | Lokální 64bitový hash deklarované identity vzorce a seřazených klíčů potomků; diagnostická hodnota |
| `description` | Co vzorec je, v čitelné podobě |
| `estimatedCost` | Co plánovač očekával, že tato část bude stát |
| `actualCost` | Zaznamenaná cena výpočtu, nebo **chybí**, pokud nebyla cena zapamatována |
| `resultCount` | Kolik záznamů vyprodukoval, nebo **chybí**, pokud nikdy neběžel |

<LS to="g">

GraphQL vrací plán zploštělý, stejně jako kroky, takže každý uzel navíc hlásí:

| Vlastnost | Význam |
|---|---|
| `level` | Hloubka uzlu v plánu, kořen je vždy `1` |
| `childrenCount` | Počet přímých potomků uzlu, takže list lze poznat bez pohledu dopředu v seznamu |

</LS>

`hash` pochází z `FormulaKey.getHash64()`. Deduplication vzorců a cache výsledků napříč dotazy používají
úplný klíč s kontrolou rovnosti; stejné hashe samy o sobě nezaručují stejný výpočet. Vstupy bez identity hodnoty
vážou klíč k instanci vzorce. Hash není perzistentní identifikátor a neměl by být porovnáván
napříč procesy enginu nebo restartem.

Zásah [cache vzorců](../../deep-dive/cache.md) bez vzorkování naplní existující uzel zapamatovaným výsledkem a případnými
uloženými výstupy ceny a dává tomuto uzlu `actualCost` nula. Potomci mohou zůstat nevyhodnoceni, nebo je pozdější
čtenář vyhodnotí pro výstup, který potřebuje. Zásah se vzorkováním je přepočítán a ponechává si normální cenu výpočtu.
Tyto ceny popisují účetnictví vzorců, ne uplynulý čas strávený hledáním v cache nebo ověřováním.

<Note type="info">

**Proč `refTo` existuje.** Plán je orientovaný acyklický graf, ne strom: výsledek vzorce je zapamatován na
*instanci*, takže podvzorec dosažitelný dvěma cestami je vypočítán **jednou** a každý další výskyt je zdarma.
Bez zpětného odkazu byste viděli stejný drahý podstrom dvakrát a oprávněně byste usoudili, že stál dvakrát tolik.
Opakovaný výskyt má hodnoty pro `id`, `hash` a `estimatedCost`. Jeho `description`, `actualCost` a
`resultCount` nemají hodnotu a má nula potomků. Sledujte `refTo` k původnímu výskytu s tímto `id`.

</Note>

<Note type="warning">

**Chybějící `actualCost` znamená, že cena nebyla zapamatována.** Uzel může mít `resultCount`, protože běžel,
zatímco jeho cena nebyla ještě ohodnocena. Renderer čte obě hodnoty bez spuštění výpočtu. Plánovač hodnotí
každý kandidátní index, ale provede pouze vítěze, takže odmítnutá alternativa legitimně nehlásí žádnou skutečnou
cenu ani počet výsledků, stejně jako větev vítězného plánu, která byla zkrácena.

Další případ je snadné špatně pochopit: když plánovač rozhodne, že je levnější načíst malé
množství těl entit a filtrovat nad nimi, uzel popsaný jako `APPLY PREDICATE ON PREFETCHED ENTITIES IF POSSIBLE`
odpoví dotaz z načtených těl a **nikdy nevyhodnotí indexovou větev pod ním**. Celý tento podstrom je tedy
hlášen bez `actualCost` a bez `resultCount`, uvnitř plánu, který opravdu běžel. Metrika, která vám řekne,
že se to stalo, je `prefetched` — zkontrolujte ji, než usoudíte, že velká část vašeho plánu byla přeskočena
z jiného důvodu.

Toto je záměrné a je to důvod, proč je vykreslení plánu bezpečné: **renderer nikdy nic nepočítá.** Kdyby volal
`compute()` pro doplnění těchto polí, žádost o profil by provedla plány, které engine rozhodl přeskočit —
telemetrie by přestala dotaz sledovat a začala by jej měnit.

Všimněte si také, že požadavek na plán **mění samotná čísla profilu**, protože vykreslení probíhá uvnitř
měřeného dotazu. Běh s plánem tedy není přímo srovnatelný s během bez něj; opětovné spuštění dotazu pro hlubší
pohled je očekávaný postup.

</Note>

Následující dotaz žádá o plán jednoduchého filtru nad několika primárními klíči a jedním atributem, takže celý plán
se vejde na obrazovku:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad dotazu pro výpočet telemetrie dotazu s plánem vzorce](/documentation/user/en/query/requirements/examples/telemetry/queryTelemetryPlan.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledná telemetrie dotazu s plánem vzorce

</NoteTitle>

Výsledek obsahuje telemetrii dotazu s plánem vzorce na kořenovém kroku a na alternativě výběru indexu,
a některé produkty (které jsme zde pro stručnost vynechali):

<LS to="e,j">

<MDInclude sourceVariable="extraResults.QueryTelemetry">[Výsledná telemetrie dotazu s plánem vzorce](/documentation/user/en/query/requirements/examples/telemetry/queryTelemetryPlanResult.evitaql.json.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.queryTelemetry">[Výsledná telemetrie dotazu s plánem vzorce](/documentation/user/en/query/requirements/examples/telemetry/queryTelemetryPlanResult.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="extraResults.queryTelemetry">[Výsledná telemetrie dotazu s plánem vzorce](/documentation/user/en/query/requirements/examples/telemetry/queryTelemetryPlanResult.rest.json.md)</MDInclude>

</LS>

</Note>

</LS>

<Note type="warning">

Sada fází **není** zaručena. Dotaz, jehož výběr indexu je zkrácen, nebo suchý běh, legitimně
vrací pouze kořenový krok bez jakýchkoli potomků — klienti to musí tolerovat a ne předpokládat pevný tvar stromu.

Všimněte si také, že s povolenou telemetrií absolutní čísla **nejsou** produkční latence: instrumentace každé fáze
něco stojí a tato cena je zahrnuta v tom, co čtete. Použijte profil k nalezení, kam čas relativně k ostatku dotazu
odchází, ne k citaci absolutního čísla.

</Note>

Pro demonstraci informací, které telemetrie dotazu poskytuje, použijeme následující dotaz, který filtruje a řadí
entity:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad dotazu pro výpočet telemetrie dotazu pro složité filtrování a řazení](/documentation/user/en/query/requirements/examples/telemetry/queryTelemetry.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledná telemetrie dotazu pro filtrované a seřazené entity

</NoteTitle>

Výsledek obsahuje telemetrii dotazu a některé produkty (které jsme zde pro stručnost vynechali):

<LS to="e,j,c">

<MDInclude sourceVariable="extraResults.QueryTelemetry">[Výsledná telemetrie dotazu pro filtrované a seřazené entity](/documentation/user/en/query/requirements/examples/telemetry/queryTelemetryResult.evitaql.json.md)</MDInclude>

</LS>
<LS to="g">

<MDInclude sourceVariable="data.queryProduct.extraResults.queryTelemetry">[Výsledná telemetrie dotazu pro filtrované a seřazené entity](/documentation/user/en/query/requirements/examples/telemetry/queryTelemetryResult.graphql.json.md)</MDInclude>

</LS>
<LS to="r">

<MDInclude sourceVariable="extraResults.queryTelemetry">[Výsledná telemetrie dotazu pro filtrované a seřazené entity](/documentation/user/en/query/requirements/examples/telemetry/queryTelemetryResult.rest.json.md)</MDInclude>

</LS>

</Note>