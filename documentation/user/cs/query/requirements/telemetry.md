---
title: Telemetrie
date: '7.12.2023'
perex: Když provozujete komplexní databázový systém, často potřebujete vědět, co se děje „pod kapotou“ databázového stroje, abyste mohli optimalizovat své dotazy a podobně. Telemetrie je sada nástrojů, která vám pomáhá pochopit, jak jsou vaše akce plánovány a prováděny.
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
		Volitelné části profilu můžete uvést v libovolném pořadí, každou nejvýše jednou.
		Samotné `queryTelemetry()` vrací doby trvání jednotlivých fází a metriky kořenového kroku.
		`plan()` přidá plán vzorců, který databázový stroj sestavil pro dotaz. Podrobnosti najdete níže v části
		o <LS to="j,e,r">[plánu vzorců](#plán-vzorců)</LS><LS to="c">plánu vzorců</LS>. Jde o samostatná
		omezení, aby je bylo možné kombinovat a aby nové části mohly přijímat vlastní parametry.
	</dd>
</dl>

</LS>
<LS to="g">

Telemetrii si vyžádáte výběrem pole `queryTelemetry` v doplňkových výsledcích dotazu. Pole přijímá
volitelný argument:

<dl>
	<dt>requirements</dt>
	<dd>
		Volitelné části profilu zadáte jako objekt, jehož klíče jsou názvy částí. Pokud argument vynecháte
		nebo předáte prázdný objekt, profil obsahuje doby trvání fází a metriky kořenového kroku.
		`requirements: { plan: true }` přidá plán vzorců, který databázový stroj sestavil pro dotaz.
		Objekt má stejnou strukturu jako hodnota `queryTelemetry` v ostatních API, takže v něm budou
		dostupné i nové části, které přijímají parametry.
	</dd>
</dl>

Co databázový stroj vypočítá, určuje argument. Pokud pole `plan` jen přidáte do výběrové množiny a nevyžádáte
si ho v `requirements`, v každém kroku dostanete `null`. Pole můžete vybrat několikrát pod různými aliasy,
ale ve všech výskytech musíte vyžádat stejné části. Pro jeden dotaz vzniká jediný profil.

</LS>

<LS to="j,e,r">Požadavek <SourceClass>evita_query/src/main/java/io/evitadb/api/query/require/QueryTelemetry.java</SourceClass></LS>
<LS to="c">Požadavek <SourceClass>EvitaDB.Client/Queries/Requires/QueryTelemetry.cs</SourceClass></LS>
<LS to="g">Pole `queryTelemetry` v doplňkových výsledcích</LS>
vrací telemetrii aktuálního dotazu. Z ní zjistíte, jak dlouho dotaz trval a z jakých operací
se jeho zpracování skládalo.

Objekt telemetrie popisuje jednu provedenou operaci, která může obsahovat další vnořené operace.
Obsahuje následující údaje:

<dl>
	<dt>operation</dt>
	<dd>
		Fáze provádění dotazu.
		Možné hodnoty lze nalézt ve třídě <LS to="j,e,r,g"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/extraResult/QueryTelemetry.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/ExtraResults/QueryTelemetry.cs</SourceClass></LS>.
	</dd>
	<dt>start</dt>
	<dd>
		Začátek kroku v nanosekundách. Hodnota <strong>neudává</strong> absolutní čas a nikdy ji nezobrazujte
		jako datum.
		V Javě s vestavěným databázovým strojem je to hodnota monotónního čítače, srovnatelná jen v rámci téže JVM.
		V REST, GraphQL a gRPC jde o počet nanosekund od začátku kořenového kroku,
		který má tedy posun nula.
	</dd>
	<dt>startedAt</dt>
	<dd>
		Absolutní čas zahájení dotazu. Uvádí ho jen <strong>kořenový</strong> krok. Podle něj můžete
		profil časově přiřadit k záznamům v logu, trasám nebo jinému dotazu.
		<LS to="j,e,c,g">Každý další uzel hlásí <code>null</code>.</LS>
		<LS to="r">REST toto pole u ostatních uzlů vynechává.</LS>
		Absolutní čas potomka získáte přičtením jeho posunu v nanosekundách k hodnotě <code>startedAt</code> kořene.
		V Javě s vestavěným databázovým strojem je posun <code>child.start - root.start</code>. V REST, GraphQL
		a gRPC tento posun přímo obsahuje <code>start</code> potomka.
		<LS to="r">Před sčítáním převeďte řetězec <code>start</code> potomka na 64bitové celé číslo.</LS>
	</dd>
	<LS to="j,e,c,r">
	<dt>steps</dt>
	<dd>
		Dílčí kroky operace. Mají stejnou strukturu jako nadřazený objekt telemetrie.
	</dd>
	</LS>
	<LS to="g">
	<dt>level</dt>
	<dd>
		Hloubka kroku v profilu. Kořen má vždy úroveň <code>1</code>. GraphQL vrací profil jako
		<strong>plochý seznam</strong>, ze kterého pomocí tohoto pole sestavíte strom (viz poznámka níže).
		Seznam odpovídá průchodu stromem od kořene v pořadí pre-order. Rodičem kroku je nejbližší předchozí
		krok s nižší hodnotou <code>level</code>.
	</dd>
	<dt>stepsCount</dt>
	<dd>
		Počet přímých podkroků. Díky němu poznáte list, aniž byste museli číst další položky seznamu.
		Hodnota <code>0</code> může být i u kořene, pokud plánování dotazu skončilo předčasně.
	</dd>
	</LS>
	<dt>arguments</dt>
	<dd>
		Argumenty fáze zpracování, například vybraný index a jeho odhadované náklady.
	</dd>
	<dt>spentTime</dt>
	<dd>
		Doba trvání v nanosekundách, zahrnující tento krok a vše vnořené pod ním.
	</dd>
	<LS to="g,r">
	<dt>selfTime</dt>
	<dd>
		Doba, kterou krok strávil vlastní prací, v nanosekundách. Databázový stroj ji spočítá tak, že od hodnoty
		<code>spentTime</code> odečte časy přímých potomků. Hodnota <code>spentTime</code> rodiče se může lišit
		od součtu dob jeho potomků.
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
		Struktura vzorce, který databázový stroj sestavil pro tuto fázi. Podrobnosti najdete níže v části
		o <LS to="j,e,r">[plánu vzorců](#plán-vzorců)</LS><LS to="g">plánu vzorců</LS>. Pole se objeví jen na vyžádání
		a pouze u fází, které mají vlastní vzorec.
	</dd>
	<dt>metrics</dt>
	<dd>
		Číselné metriky s určenými datovými typy, které databázový stroj spočítal při zpracování dotazu. Doby trvání
		ukazují, <em>kde</em> se čas strávil, metriky vysvětlují <em>proč</em>. Platí jen pro <strong>kořenový</strong>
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

Nejdřív porovnejte `estimatedCardinality` a `actualCardinality`. Odhad, který se řádově liší od skutečnosti,
může vysvětlit, *proč* plánovač vybral právě tento index a proč plán vypadá neočekávaně. Ze samotných dob
trvání to nezjistíte. Podobně můžete porovnat `estimatedCost` a `actualCost`. Používají bezrozměrnou škálu
plánovače, takže mají význam jen při porovnávání plánů téhož dotazu.

<Note type="warning">

Všechny metriky jsou volitelné. **Chybějící hodnota znamená, že měření v dané fázi neproběhlo.**
Naměřená nula je naopak skutečný výsledek. Pokud například databázový stroj vyřídí dotaz jen z indexů,
může `ioFetchCount` obsahovat nulu, protože se z úložiště nic nečetlo. Pokud by se místo chybějící hodnoty
uváděla nula, znamenalo by to, že měření proběhlo.

</Note>

</LS>

<LS to="g">

<Note type="info">

**GraphQL vrací profil jako plochý seznam.** Ostatní API vracejí podkroky vnořené do nadřazeného kroku.
V GraphQL jsou kroky v jediném seznamu v pořadí pre-order, každý s hodnotou `level`. Hloubku výběru v GraphQL
určuje *klient*. U vnořeného pole `steps` byste museli výběrovou množinu rozšířit na největší očekávanou
hloubku profilu a další úrovně by se bez upozornění ořízly. Plochý seznam žádný takový limit nemá a flame chart
jej umí použít přímo. Ze stejného důvodu má tento tvar i doplňkový výsledek `hierarchy`.

Strom zrekonstruujete tak, že projdete seznam a každý krok připojíte k nejbližšímu předchozímu kroku s nižším `level`.
Plán vzorců každého kroku má stejný formát. Uzly jsou v pořadí pre-order a rodičem uzlu je nejbližší
předchozí uzel s nižším `level`.

Doby trvání v nanosekundách dostanete jako **řetězce**. Vlastní skalární typ `Long` v tomto API umožňuje
přenést beze ztráty přesnosti i hodnoty mimo bezpečný rozsah celých čísel v JavaScriptu.

</Note>

</LS>

<LS to="r">

<Note type="info">

REST zapisuje každé 64bitové celé číslo v JSON jako řetězec s číslem v desítkové soustavě. V telemetrii to platí pro
`start`, `spentTime`, `selfTime`, `hash` plánu, `estimatedCost`, `actualCost` a všechny číselné metriky.
Před výpočty tyto řetězce převeďte na celočíselný typ, který zachová všech 64 bitů. 32bitové `id`, `refTo` a
`resultCount` plánu jsou JSON čísla.

**Zápis požadavku.** Pro `queryTelemetry` můžete zadat buď logickou hodnotu bez parametrů, nebo
objekt, jehož klíče jsou názvy dalších částí profilu:

```json
"queryTelemetry": true              // pouze časování
"queryTelemetry": { "plan": true }  // časování plus plán vzorce
```

Pro `queryTelemetry` můžete jako dřív použít `true`. Hodnota `false` požadavek vynechá.
Prázdný objekt `{}` je totéž jako `true`.

</Note>

</LS>

<LS to="j,e,g,r">

## Plán vzorců

Doby trvání ukazují, *kde* se dotaz zdržel, a plán ukazuje, *co* v té chvíli dělal. Vyžádejte si ho částí `plan`
v profilu pomocí <LS to="j,e">`queryTelemetry(plan())`</LS><LS to="r">`"queryTelemetry": { "plan": true }`</LS>
<LS to="g">`queryTelemetry(requirements: { plan: true })`</LS>. U kroků, které mají vlastní vzorec,
pak uvidíte i jeho strukturu:

- u každé **alternativy při výběru indexu** uvidíte kandidátní plán s odhadnutými náklady, *včetně zamítnutých variant*
- v **kořeni** uvidíte plán, který se skutečně provedl

Každý databázový stroj vám ukáže, co provedl. Málokterý ale ukáže, jaké varianty zvažoval a zamítl
a jaké náklady u nich odhadl. Právě z toho můžete poznat, proč plán vypadá neočekávaně.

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

`hash` pochází z `FormulaKey.getHash64()`. Při deduplikaci vzorců i při přístupu do cache výsledků napříč dotazy
se porovnávají celé klíče. Shoda hashů sama o sobě shodu výpočtů nezaručuje. Pokud vstup nemá identitu danou
svou hodnotou, klíč se váže na konkrétní instanci vzorce. Hash slouží jen jako identifikátor v rámci jednoho
běhu procesu databázového stroje.

Při zásahu do [cache vzorců](../../deep-dive/cache.md) bez vzorkování dostane existující uzel uložený výsledek,
případné uložené cenové výstupy a hodnotu `actualCost` nula. Potomky může později vyhodnotit ten, kdo jejich
výsledek potřebuje. Při zásahu se vzorkováním se výsledek přepočítá a náklady výpočtu se zaznamenají běžným způsobem.
Tyto náklady popisují práci vzorců a nevyjadřují skutečný čas hledání v cache ani ověřování.

<Note type="info">

**Zpětný odkaz `refTo`.** Plán je orientovaný acyklický graf. Výsledek se ukládá u konkrétní
*instance* vzorce, takže podvzorec dosažitelný více cestami se počítá jen **jednou**.
Bez zpětného odkazu byste viděli stejný drahý podstrom dvakrát a oprávněně byste usoudili, že stál dvakrát tolik.
Opakovaný výskyt má hodnoty pro `id`, `hash` a `estimatedCost`. Jeho `description`, `actualCost` a
`resultCount` jsou bez hodnoty a uzel nemá potomky. Odkaz `refTo` vede k prvnímu výskytu s daným `id`.

</Note>

<Note type="warning">

**Chybějící `actualCost` znamená, že náklady ještě nejsou uložené.** Vyhodnocený uzel může mít `resultCount`,
i když jeho náklady ještě nikdo nespočítal. Při vykreslení plánu se obě hodnoty jen přečtou. Plánovač odhadne
náklady všech kandidátů, ale provede jen vítězný plán. Zamítnuté varianty ani přeskočené větve vítězného plánu
proto nemají skutečné náklady ani počet výsledků.

Pokud plánovač zjistí, že je levnější načíst těla několika entit a filtrovat přímo podle nich,
uzel s popisem `APPLY PREDICATE ON PREFETCHED ENTITIES IF POSSIBLE` odpoví na dotaz z načtených dat
a **indexovou větev pod sebou vůbec nevyhodnotí**. V celém tomto podstromu tak chybějí
`actualCost` i `resultCount`, přestože se plán skutečně provedl. Pokud v plánu vidíte velkou nevyhodnocenou
větev, zkontrolujte nejdřív metriku `prefetched`. Z ní poznáte, zda filtrování proběhlo nad přednačtenými
entitami.

Při vykreslování plánu **se záměrně nespouštějí žádné výpočty vzorců**. Kdyby vykreslování chybějící údaje
doplňovalo voláním `compute()`, požadavek na profil by spustil plány, které se databázový stroj rozhodl
přeskočit. Telemetrie by tak měnila chování dotazu.

Požadavek na plán **mění naměřené hodnoty profilu**, protože doba měřeného dotazu zahrnuje i vykreslení plánu.
Měření s plánem proto nelze přímo srovnávat s měřením bez něj. Pokud potřebujete podrobnosti,
spusťte dotaz znovu s plánem.

</Note>

Následující dotaz žádá o plán jednoduchého filtru nad několika primárními klíči a jedním atributem, takže celý plán
se vejde na obrazovku:

<SourceCodeTabs requires="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad dotazu pro výpočet telemetrie dotazu s plánem vzorce](/documentation/user/en/query/requirements/examples/telemetry/queryTelemetryPlan.evitaql)
</SourceCodeTabs>

<Note type="info">

<NoteTitle toggles="true">

##### Výsledná telemetrie dotazu s plánem vzorců

</NoteTitle>

Výsledek obsahuje telemetrii dotazu s plánem vzorců u kořenového kroku i u jedné z alternativ výběru indexu.
Součástí výsledku jsou také produkty, které jsme pro stručnost vynechali:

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

Sada fází se **může lišit**. Pokud výběr indexu skončí předčasně nebo dotaz běží nanečisto, může profil
obsahovat jen kořenový krok bez potomků. Klienti proto musí počítat s různými tvary stromu.

Se zapnutou telemetrií **naměříte i režii měření** jednotlivých fází. Údaje z profilu proto neodpovídají běžným
produkčním latencím. Z profilu zjišťujte, jakou část celkové doby jednotlivé fáze zabírají,
bez vyvozování absolutních hodnot latence v produkci.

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