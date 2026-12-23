---
title: Zápis dat
perex: Tento článek obsahuje hlavní principy pro vytváření dat v evitaDB, popis datového API týkajícího se vkládání, aktualizace a mazání entit a související doporučení.
date: '31.10.2023'
author: Ing. Jan Novotný
proofreading: done
preferredLang: java
translated: 'true'
commit: 'ad00e64ae5b203bcf5c3a31344a69471da94f734'
---

<LS to="e">

Pomocí EvitaQL zatím data zapisovat nelze. V nejbližší době tuto možnost přidat neplánujeme, protože zápis už podporují Java, GraphQL, REST API, gRPC a C#.

</LS>

<LS to="j,g,r,c">

## Indexační režimy

evitaDB je navržená jako doplněk k primárnímu úložišti. Protože jde o poměrně novou databázi, doporučujeme primární data uchovávat v osvědčené technologii, například v relační databázi. evitaDB pak slouží jako sekundární index pro rychlé čtení. Data z primárního úložiště do něj můžete kopírovat nebo je při přenosu upravit a využít funkce optimalizované pro e-commerce s krátkou odezvou. Rádi bychom jednou sloužili i jako vaše primární úložiště, ale zatím na to nejsme připraveni.

Proto evitaDB nabízí dva způsoby načítání [dat entity](../data-model.md). Každému odpovídá jeden stav katalogu:

- [hromadné indexování](#hromadné-indexování), stav: <LS to="j,g,r">`WARMUP`</LS><LS to="c">`Warmup`</LS>
- [inkrementální indexování](#inkrementální-indexování), stav: <LS to="j,g,r">`ALIVE`</LS><LS to="c">`Alive`</LS>

### Hromadné indexování

Hromadné indexování slouží k rychlému načtení velkého množství zdrojových dat při prvním plnění katalogu z externího (primárního) úložiště. Transakce v této fázi nejsou potřeba a klient může otevřít jen jednu relaci (v jednom vlákně). Katalog je ve stavu <LS to="j,g,r">`WARMUP`</LS><LS to="c">`Warmup`</LS>
(<LS to="j,g,r"><SourceClass>evita_api/src/main/java/io/evitadb/api/CatalogState.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Session/CatalogState.cs</SourceClass></LS>).
Klient může zapisovat data i nad nimi spouštět dotazy. Další relaci evitaDB neotevře, protože by v ní nemohla zaručit konzistenci dat. Cílem je indexovat stovky až tisíce entit za sekundu.

Pokud databáze při počátečním hromadném indexování havaruje nebo dojde k chybě, jejíž změny v této fázi nedokáže vrátit, katalog se vrátí do posledního zveřejněného stavu, tedy do nejnovějšího stavu uloženého na disku. Všechny zápisy provedené od té doby musíte zopakovat. Katalog v této fázi používá jediný klient, který do něj zapisuje, takže je tento způsob obnovy možný. Kterých chyb se to týká, co se stane s katalogem a proč se obnova provádí v takovém rozsahu, popisuje oddíl [Failures that cannot be reverted](../../deep-dive/bulk-vs-incremental-indexing.md#selhání-která-vyžadují-obnovu-katalogu).

Každá jednotlivá operace `upsertEntity` / `deleteEntity` je i při hromadném indexování **atomická**. Pokud *jednotlivý* zápis selže v průběhu operace, evitaDB vrátí všechny jeho změny a v indexech po něm nezůstanou žádné částečné změny. Relaci můžete dál používat. Entitu přeskočte nebo zápis zopakujte a pokračujte v importu. Podrobnosti najdete v oddílu [Atomicita jednotlivých zápisů](../../deep-dive/bulk-vs-incremental-indexing.md#atomicita-jednotlivých-zápisů).

</LS>

<LS to="j,c">

Nový katalog začíná ve stavu <LS to="j">`WARMUP`</LS><LS to="c">`Warmup`</LS>. Do *transakčního* režimu ho přepnete ručně následujícím voláním:

<SourceCodeTabs setup="/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java" langSpecificTabOnly local>

[Ukončení režimu zahřívání](/documentation/user/en/use/api/example/finalization-of-warmup-mode.java)

</SourceCodeTabs>

Metoda <LS to="j">`goLiveAndClose`</LS><LS to="c">`GoLiveAndClose`</LS> nastaví katalog do stavu <LS to="j">`ALIVE`</LS><LS to="c">`Alive`</LS> (transakčního) a uzavře aktuální relaci. Od té chvíle může více klientů souběžně otevírat relace pro čtení i pro zápis do téhož katalogu.

</LS>
<LS to="g,r">

Nový katalog začíná ve stavu `WARMUP`. Do *transakčního* režimu ho přepnete ručně přes
<LS to="g">[system API](/documentation/user/en/use/connectors/graphql.md#graphql-api-instances)</LS>
<LS to="r">[system API](/documentation/user/en/use/connectors/rest.md#rest-api-instances)</LS>
následujícím voláním:

<SourceCodeTabs setup="/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java" langSpecificTabOnly local>

[Ukončení režimu zahřívání](/documentation/user/en/use/api/example/finalization-of-warmup-mode.graphql)

</SourceCodeTabs>

<LS to="g">Mutace `makeCatalogAlive`</LS><LS to="r">Volání endpointu `/catalogs/{catalog-name}` metodou `PATCH`, při kterém nastavíte `state` na `ALIVE`,</LS>
přepne katalog do transakčního stavu `ALIVE`. Od té chvíle může více klientů posílat do téhož katalogu dotazy i mutace souběžně.

</LS>

<LS to="j,g,r,c">

### Inkrementální indexování

Inkrementální indexování udržuje index v souladu s primárním úložištěm po celou dobu jeho provozu. Předpokládáme, že v primárním úložišti funguje nějaký mechanismus [zachycení změn dat](https://en.wikipedia.org/wiki/Change_data_capture). K zajímavým nástrojům v této oblasti patří [projekt Debezium](https://debezium.io/), který usnadňuje průběžný přenos změn z primárních úložišť do sekundárních indexů.

Ve stavu <LS to="j">`ALIVE`</LS><LS to="c">`Alive`</LS> může ze stejného katalogu číst a do něj zapisovat více klientů. Každá aktualizace katalogu probíhá v *transakci*, která zaručuje [úroveň izolace snapshot](https://en.wikipedia.org/wiki/Snapshot_isolation). Více informací o práci s transakcemi najdete v [samostatné kapitole](../../deep-dive/transactions.md).

V této fázi je navíc každý běžný zápis entity **sám o sobě atomický**. Pokud operace `upsertEntity` / `deleteEntity` selže v průběhu zápisu (například kvůli porušení omezení jedinečnosti), evitaDB vrátí pouze změny dané entity. Zbytek transakce zůstane platný, takže klient může chybu zachytit a pokračovat v zápisu až do commitu. Zápis entity může také automaticky vytvořit kolekci nebo implicitně upravit její schéma. Pokud tato změna selže, transakci už nemusí být možné potvrdit. Když `isRollbackOnly()` vrátí `true`, při zavření relace evitaDB vrátí všechny změny transakce a vyvolá výjimku `RollbackException` s původní chybou jako příčinou. Klient pak musí celou transakci zopakovat v nové relaci.
Editor, který jste už uložili v transakci, jež nedospěla ke commitu, nelze znovu uložit. Podrobnosti najdete v oddílu [Atomicita jednotlivých mutací entity](../../deep-dive/transactions.md#atomicita-jednotlivých-mutací-entit).

## Charakteristiky modelu

Při práci s modelem můžete využít následující vlastnosti.

### Neměnnost

Všechny třídy modelu jsou **neměnné**. Tím se model zjednodušuje a entity můžete ukládat do cache i při souběžném přístupu bez rizika chyb při souběhu. Snadno také ověříte, zda jsou dva objekty stejného typu totožné. Stačí porovnat jejich primární klíč a verzi.

</LS>

<LS to="j,c">

Všechny třídy modelu popisují rozhraní. S třídami ani jejich konstruktory proto obvykle nemusíte pracovat přímo. Rozhraní mají tuto strukturu:

<dl>
    <dt>ModelNameContract</dt>
    <dd>obsahuje všechny metody pro čtení, představuje základní kontrakt pro model</dd>
    <dt>ModelNameEditor</dt>
    <dd>obsahuje všechny metody pro úpravy</dd>
    <dt>ModelNameBuilder</dt>
    <dd>kombinuje rozhraní **Contract** a **Editor** a slouží k vytvoření instance</dd>
</dl>

Při vytváření entity přes API evitaDB získáte builder. V něm můžete rovnou nastavit data entity a pak ji uložit do databáze:

<SourceCodeTabs setup="/documentation/user/en/use/api/example/finalization-of-warmup-mode.java,/documentation/user/en/use/api/example/open-session-manually.java" langSpecificTabOnly local>

[Vytvoření nové entity vrací builder](/documentation/user/en/use/api/example/create-new-entity-shortened.java)

</SourceCodeTabs>

Při načtení existující entity z katalogu získáte objekt typu <LS to="java>"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/SealedEntity.java</SourceClass></LS><LS to="csharp>"><SourceClass>EvitaDB.Client/Models/Data/ISealedEntity.cs</SourceClass></LS> určený pouze ke čtení. Jeho rozhraní nabízí i metody, kterými získáte builder pro úpravu dat:

<LS to="j,c">
<SourceCodeTabs setup="/documentation/user/en/use/api/example/finalization-of-warmup-mode.java,/documentation/user/en/get-started/example/create-small-dataset.java,/documentation/user/en/use/api/example/open-session-manually.java" langSpecificTabOnly local>

[Získání existující entity vrací sealed entity](/documentation/user/en/use/api/example/update-existing-entity-shortened.java)

</SourceCodeTabs>
</LS>

</LS>

<LS to="g,r">

V <LS to="g">GraphQL</LS><LS to="r">REST</LS> API vyplývá neměnnost z jeho návrhu. Objekty vrácené serverem můžete v klientské aplikaci upravit, ale tyto změny se na serveru neprojeví. Doporučujeme proto používat neměnný model i v klientovi, podobně jako v Java API. Data na serveru upravíte přes <LS to="g">[catalog data API](/documentation/user/en/use/connectors/graphql.md#graphql-api-instances)</LS><LS to="r">[catalog API](/documentation/user/en/use/connectors/rest.md#rest-api-instances)</LS> ručním odesláním mutací s jednotlivými změnami. Použijte <LS to="g">mutaci GraphQL `updateCollectionName`</LS><LS to="r">endpoint REST pro úpravu dat</LS> vybrané [entity kolekce](/documentation/user/en/use/data-model.md#collection).

</LS>

<LS to="j,g,r,c">

### Verzování

Všechny třídy modelu mají verzi. Při úpravě vznikne nová instance s číslem verze o jedna vyšším.

</LS>

<LS to="j,c">

Informace o verzi jsou dostupné nejen na úrovni <LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/EntityContract.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Data/IEntity.cs</SourceClass></LS>, ale také u jednotlivých částí entity (například <LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/AttributesContract.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Data/IAttributes.cs</SourceClass></LS>, <LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/ReferenceContract.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Data/IReference.cs</SourceClass></LS> nebo <LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/AssociatedDataContract.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Data/IAssociatedData.cs</SourceClass></LS>). Všechny modelové třídy, které podporují verzování, implementují rozhraní <LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/Versioned.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Data/IVersioned.cs</SourceClass></LS>.

</LS>

<LS to="g,r">

Informace o verzi jsou dostupné na úrovni entity.

</LS>

<LS to="j,g,r,c">

Informace o verzi slouží dvěma účelům:

1. **rychlé hashování a porovnání rovnosti**. Z primárního klíče a verze poznáte, zda jsou dvě instance stejné, i když jste z trvalého úložiště načetli jen [část entity](query-data.md#líné-načítání-obohacení)
2. **optimistické zamykání**. Pokud více klientů upravuje stejnou entitu souběžně, evitaDB může konflikt vyřešit automaticky, pokud se změny nepřekrývají.

</LS>

<LS to="j,c">

<Note type="info">
Protože je entita *neměnná* a *verzovaná*, výchozí implementace metod `hashCode` a `equals` bere v úvahu tyto tři komponenty:

1. typ entity
2. primární klíč
3. verze

Pokud potřebujete porovnat všechna data modelu, použijte metodu <LS to="j">`differsFrom`</LS><LS to="c">`DiffersFrom`</LS> definovanou v rozhraní <LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/ContentComparator.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Data/IContentComparator.cs</SourceClass></LS> a dostupnou přes <LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/EntityContract.java</SourceClass></LS><LS to="c"><SourceClass><SourceClass>EvitaDB.Client/Models/Data/IEntity.cs</SourceClass></SourceClass></LS>.

</Note>

</LS>

<LS to="j,g,r,c">

## Relace & transakce

</LS>

<LS to="j,c">

Komunikace s instancí evitaDB vždy probíhá prostřednictvím rozhraní <LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaSessionContract.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/EvitaClientSession.cs</SourceClass></LS>. Relace je jednovláknový komunikační kanál identifikovaný unikátním [náhodným UUID](https://en.wikipedia.org/wiki/Universally_unique_identifier).

Ve webové aplikaci doporučujeme jednu relaci na požadavek. Při dávkovém zpracování použijte jednu relaci na celou dávku.

<Note type="warning">
Pro úsporu prostředků server automaticky uzavírá relace po určité době nečinnosti. Výchozí interval je `60 seconds` a [lze jej změnit](https://evitadb.io/documentation/operate/configure#server-configuration). Za nečinnou server považuje relaci, na jejímž rozhraní <LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaSessionContract.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/EvitaClientSession.cs</SourceClass></LS> nezaznamená žádnou aktivitu. Pokud chcete relaci udržet aktivní, pravidelně na ní volejte metodu bez vedlejších účinků.

<dl>
    <dt>`isActive`</dt>
    <dd>Pro evitaDB vestavěnou do aplikace.</dd>
    <dt>`getEntityCollectionSize`</dt>
    <dd>
    Při připojení ke vzdálenému serveru evitaDB potřebujete metodu, která se serverem skutečně komunikuje. Řada metod rozhraní <LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaSessionContract.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/EvitaClientSession.cs</SourceClass></LS> vrací výsledky z místní cache, aby se vyhnula zbytečným a nákladným síťovým voláním.
    </dd>
</dl>
</Note>

<LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/TransactionContract.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/EvitaClientTransaction.cs</SourceClass></LS> sdružuje operace, které v evitaDB tvoří jeden celek. Transakce běží v rámci relace a pro čtení zaručuje [úroveň izolace snapshot](https://en.wikipedia.org/wiki/Snapshot_isolation). Ostatní transakce uvidí její změny až po commitu. Pokud má transakce příznak *pouze pro rollback*, evitaDB při jejím uzavření zahodí všechny změny. Sdílený stav databáze se tím nezmění. V relaci může běžet jen jedna transakce najednou, ale postupně jich můžete spustit víc.

</LS>

<LS to="g,r">

Při komunikaci s evitaDB přes <LS to="g">GraphQL</LS><LS to="r">REST</LS> API se vždy používá relace. <LS to="g">GraphQL</LS><LS to="r">REST</LS> API ji spravuje na pozadí a každý požadavek má vlastní relaci.

Transakce sdružuje operace, které v evitaDB tvoří jeden celek. V <LS to="g">GraphQL</LS><LS to="r">REST</LS> API trvá stejně dlouho jako relace, tedy po dobu jednoho požadavku na <LS to="g">GraphQL</LS><LS to="r">REST</LS> API. Pro čtení zaručuje [úroveň izolace snapshot](https://en.wikipedia.org/wiki/Snapshot_isolation). Ostatní transakce uvidí její změny až po commitu, tedy po úspěšném zpracování požadavku na <LS to="g">GraphQL</LS><LS to="r">REST</LS> API. Pokud požadavek na <LS to="g">GraphQL</LS><LS to="r">REST</LS> API skončí chybou, evitaDB transakci automaticky vrátí zpět.
<LS to="g">Tím se vrátí všechny mutace v požadavku, včetně těch, které před chybou proběhly úspěšně.</LS>

</LS>

<LS to="j,g,r,c">

### Relace pouze pro čtení vs. relace pro čtení a zápis

evitaDB rozlišuje dva typy relací:

</LS>

<LS to="j,c">

<dl>
    <dt>pouze pro čtení (výchozí)</dt>
	<dd>Relaci pouze pro čtení otevřete metodou <LS to="j">`queryCatalog`</LS><LS to="c">`QueryCatalog`</LS>. V takové relaci nelze zapisovat, takže evitaDB může práci s databází optimalizovat.</dd>
    <dt>pro čtení a zápis</dt>
    <dd>Relaci pro čtení a zápis otevřete metodou <LS to="j">`updateCatalog`</LS><LS to="c">`UpdateCatalog`</LS></dd>
</dl>

</LS>
<LS to="g">

<dl>
    <dt>pouze pro čtení</dt>
    <dd>Relaci pouze pro čtení otevřete dotazem GraphQL, například `getCollectionName`, `listCollectionName`, nebo `queryCollectionName`. V takové relaci nelze zapisovat, takže evitaDB může práci s databází optimalizovat.</dd>
    <dt>pro čtení a zápis</dt>
    <dd>Relaci pro čtení a zápis otevřete mutací GraphQL, například `upsertCollectionName` nebo `deleteCollectionName`.</dd>
</dl>

</LS>
<LS to="r">

<dl>
    <dt>pouze pro čtení</dt>
    <dd>Relaci pouze pro čtení otevřete voláním endpointu, který jen vrací data. Jeho cesta typicky končí na `/get`, `/list` nebo `/query`. V takové relaci nelze zapisovat, takže evitaDB může práci s databází optimalizovat.</dd>
    <dt>pro čtení a zápis</dt>
    <dd>Relaci pro čtení a zápis otevřete voláním endpointu, který mění data.</dd>
</dl>

</LS>

<LS to="j,g,r,c">

Do budoucna bude možné rozložit relace pouze pro čtení mezi více uzlů. Relace pro čtení a zápis budou dál komunikovat s hlavním uzlem.

</LS>

<LS to="j,c">

#### Nebezpečný životní cyklus relace

Doporučujeme otevírat relace metodami <LS to="j">`queryCatalog` / `updateCatalog`</LS>
<LS to="c">`QueryCatalog` / `UpdateCatalog`</LS>, kterým předáte aplikační logiku jako lambda výraz. evitaDB pak může bezpečně spravovat životní cyklus *relací* a *transakcí*. Metoda `updateCatalog` automaticky otevře transakci na začátku relace a zavře ji po skončení lambda výrazu. Pokud z něj unikne nezachycená výjimka, evitaDB transakci automaticky vrátí zpět. Po úspěšném dokončení lambda výrazu ji automaticky potvrdí.

Někdy se tento postup použít nedá. Pokud například aplikaci integrujete do existujícího frameworku, který poskytuje jen callbacky životního cyklu, veškerou aplikační logiku do jednoho lambda výrazu nedostanete.

V takovém případě můžete životní cyklus relací a transakcí řídit ručně, což je méně bezpečné:

<SourceCodeTabs setup="/documentation/user/en/use/api/example/finalization-of-warmup-mode.java" langSpecificTabOnly local>

[Ručně řízená relace a transakce](/documentation/user/en/use/api/example/manual-transaction-management.java)

</SourceCodeTabs>

<Note type="warning">
Pokud *relace* spravujete ručně, musíte je vždy také zavřít, i když aplikační logika vyvolá výjimku.
</Note>

Typy <LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaSessionContract.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/EvitaClientSession.cs</SourceClass></LS> a <LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/TransactionContract.java</SourceClass> implementují rozhraní `Autocloseable` v Javě</LS><LS to="c"><SourceClass>EvitaDB.Client/EvitaClientTransaction.cs</SourceClass> implementují rozhraní `IDisposable` v C#</LS>. Můžete je tedy použít takto:

<SourceCodeTabs setup="/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java" langSpecificTabOnly local>

[Využití chování Autocloseable](/documentation/user/en/use/api/example/autocloseable-transaction-management.java)

</SourceCodeTabs>

Tento přístup je bezpečný, ale má stejnou nevýhodu jako použití metod <LS to="j">`queryCatalog` / `updateCatalog`</LS><LS to="c">`QueryCatalog` / `UpdateCatalog`</LS> – veškerou aplikační logiku musíte spustit v jednom bloku.

#### Relace pro suchý běh (dry-run)

Pro testování můžete při otevírání relace nastavit příznak **dry run**:

<SourceCodeTabs setup="/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java" langSpecificTabOnly local>

[Otevření relace pro suchý běh](/documentation/user/en/use/api/example/dry-run-session.java)

</SourceCodeTabs>

Každá transakce v takové relaci dostane příznak *rollback* hned při otevření. Tím se výrazně zjednoduší [pattern rollback transakce při ukončení testu](http://xunitpatterns.com/Transaction%20Rollback%20Teardown.html). Příznak se hodí i tehdy, když chcete u celé relace zabránit potvrzení změn a nemáte snadný přístup k místům, kde se transakce otevírají.

</LS>

<LS to="j,g,r,c">

### Upsert

</LS>

<LS to="j,c">

Instance entit obvykle vytváříte pomocí služeb evitaDB, například přes <LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaSessionContract.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/EvitaClientSession.cs</SourceClass></LS>. Máte také [možnost jejich přímého vytvoření](#vytváření-entit-v-odděleném-režimu).

Obvykle bude vytvoření entity vypadat takto:

<SourceCodeTabs setup="/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-catalog-with-schema.java" langSpecificTabOnly local>

[Příklad vytvoření nové entity](/documentation/user/en/use/api/example/create-new-entity.java)

</SourceCodeTabs>

Při tomto postupu můžete novou entitu rovnou ověřit vůči schématu. Příklad je zapsaný zkráceně. Když ho rozdělíte do několika kroků, uvidíte, kde se používá builder.

Pokud potřebujete upravit existující entitu, nejprve ji načtete ze serveru, otevřete ji pro zápis (což ji převede na builder), upravíte ji a nakonec shromáždíte změny a odešlete je na server.

<SourceCodeTabs setup="/documentation/user/en/use/api/example/finalization-of-warmup-mode.java,/documentation/user/en/get-started/example/create-small-dataset.java" langSpecificTabOnly local>

[Příklad aktualizace existující entity](/documentation/user/en/use/api/example/update-existing-entity.java)

</SourceCodeTabs>

<Note type="info">

Metoda <LS to="j">`upsertVia`</LS><LS to="c">`UpsertVia`</LS> je zkratka pro volání <LS to="j">`session.upsertEntity(builder.buildChangeSet())`</LS><LS to="c">`session.UpsertEntity(builder.BuildChangeSet())`</LS>. Pokud se podíváte na <LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/BuilderContract.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Data/IBuilder.cs</SourceClass></LS>, uvidíte, že na něm můžete volat buď:

<LS to="j">

<dl>
    <dt>`buildChangeSet`</dt>
    <dd>Vytvoří proud *mutací* odpovídajících úpravám neměnného objektu.</dd>
    <dt>`toInstance`</dt>
    <dd>Vytvoří novou verzi neměnné entity se všemi úpravami. Tato nová instance vznikne lokálně a změny se na server neodešlou. Když entitu načtete ze serveru znovu, dostanete ji v původním stavu.</dd>
</dl>

</LS>
<LS to="c">

<dl>
	<dt>`BuildChangeSet`</dt>
	<dd>Vytvoří proud *mutací* odpovídajících úpravám neměnného objektu.</dd>
	<dt>`ToInstance`</dt>
	<dd>Vytvoří novou verzi neměnné entity se všemi úpravami. Tato nová instance vznikne lokálně a změny se na server neodešlou. Když entitu načtete ze serveru znovu, dostanete ji v původním stavu.</dd>
</dl>

</LS>

</Note>

<LS to="j">

<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/mutation/EntityMutation.java</SourceClass> nebo <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/BuilderContract.java</SourceClass> lze předat metodě `upsert` rozhraní <SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaSessionContract.java</SourceClass>, která vrací <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/structure/EntityReference.java</SourceClass> obsahující pouze typ entity a (případně přidělený) primární klíč. Můžete také použít metodu `upsertAndFetchEntity`, která entitu vytvoří nebo aktualizuje a vrátí její tělo v podobě a rozsahu podle argumentu `require`.

</LS>
<LS to="c">
<SourceClass>EvitaDB.Client/Models/Data/Mutations/IEntityMutation.cs</SourceClass> nebo <SourceClass>EvitaDB.Client/Models/Data/IBuilder.cs</SourceClass> lze předat metodě `Upsert` rozhraní <SourceClass>EvitaDB.Client/EvitaClientSession.cs</SourceClass>, která vrací <SourceClass>EvitaDB.Client/Models/Data/Structure/EntityReference.cs</SourceClass> obsahující pouze typ entity a (případně přidělený) primární klíč. Můžete také použít metodu `UpsertAndFetchEntity`, která entitu vytvoří nebo aktualizuje a vrátí její tělo v podobě a rozsahu podle argumentu `Require`.
</LS>

</LS>

<LS to="j,c">

#### Vytváření entit v odděleném režimu

Instance entit lze vytvářet i v případě, že není k dispozici žádná instance evitaDB:

<SourceCodeTabs langSpecificTabOnly>
[Příklad oddělené (detached) instance](/documentation/user/en/use/api/example/detached-instantiation.java)
</SourceCodeTabs>

Tento postup nejspíš využijete hlavně při psaní testů. I bez spuštěné evitaDB tak můžete sestavit proud mutací a odeslat ho ke zpracování, jakmile bude server k dispozici.

Podobný builder můžete vytvořit z existující entity. Builder pak zaznamenává její změny.

<SourceCodeTabs setup="/documentation/user/en/use/api/example/detached-existing-entity-preparation.java" langSpecificTabOnly>

[Příklad oddělené existující entity](/documentation/user/en/use/api/example/detached-existing-entity-instantiation.java)

</SourceCodeTabs>

</LS>

<LS to="g,r">

Přes <LS to="g">GraphQL</LS><LS to="r">REST</LS> API uložíte entitu pomocí sady mutací. Ty přidávají, mění nebo odebírají jednotlivé údaje nové nebo existující entity. Stejným způsobem se v <LS to="g">GraphQL</LS><LS to="r">REST</LS> API definuje schéma.

<Note type="question">

<NoteTitle toggles="true">

##### Proč používáme přístup s mutacemi pro definici entity?
</NoteTitle>

Víme, že práce s mutacemi vyžaduje od klienta více úsilí. Mutace ale nabízejí jednoduchý a univerzální způsob, jak sestavovat entity programově a v rámci transakcí. Stejně pracuje i samotná evitaDB, takže server předává sadu mutací přímo databázovému stroji. Předpokládáme, že vývojáři používající <LS to="g">GraphQL</LS><LS to="r">REST</LS> API si vytvoří například knihovnu s buildery entit, které potřebné mutace vygenerují. Jako inspirace může posloužit Java API.

</Note>

<LS to="g">

Novou entitu můžete vytvořit nebo aktualizovat existující pomocí [catalog data API](/documentation/user/en/use/connectors/graphql.md#graphql-api-instances) na adrese `https://your-server:5555/gql/evita`. Toto API obsahuje GraphQL mutace `upsertCollectionName` pro každou [kolekci entit](/documentation/user/en/use/data-model.md#collection), přizpůsobené jejímu schématu ([schemas](/documentation/user/en/use/schema.md#entity)). Mutaci GraphQL předáte sadu mutací evitaDB, které určují změny entity. Pokud určíte, která data má API vrátit, můžete v témže požadavku získat i upravenou entitu.

</LS>
<LS to="r">

Novou entitu můžete vytvořit nebo aktualizovat existující pomocí [catalog API](/documentation/user/en/use/connectors/rest.md#rest-api-instances) na endpointu kolekce, například `https://your-server:5555/test/evita/product` s HTTP metodou `PUT`. Endpoint odpovídá schématu dané kolekce ([schemas](/documentation/user/en/use/schema.md#entity)). Předáte mu sadu mutací evitaDB, které určují změny entity. Pokud přidáte požadavky na vrácená data, můžete v témže volání získat i upravenou entitu.

</LS>

<SourceCodeTabs setup="/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-catalog-with-schema.java" langSpecificTabOnly local>

[Příklad vytvoření nové entity](/documentation/user/en/use/api/example/create-new-entity.graphql)

</SourceCodeTabs>

Protože tyto <LS to="g">GraphQL mutace</LS><LS to="r">endpointy</LS> slouží také k aktualizaci existujících entit, evitaDB automaticky buď vytvoří novou entitu se zadanými mutacemi (a případně primárním klíčem), nebo aktualizuje existující, pokud je zadán primární klíč existující entity. Chování mutace můžete dále přizpůsobit pomocí argumentu `entityExistence`.

<SourceCodeTabs setup="/documentation/user/en/use/api/example/finalization-of-warmup-mode.java,/documentation/user/en/get-started/example/create-small-dataset.java" langSpecificTabOnly local>

[Příklad aktualizace existující entity](/documentation/user/en/use/api/example/update-existing-entity.graphql)

</SourceCodeTabs>

</LS>

<LS to="j,c">

#### Přímá manipulace s entitou pomocí mutací

Kromě použití builderů můžete také ručně vytvořit seznam mutací a odeslat je na server:

<SourceCodeTabs setup="/documentation/user/en/use/api/example/finalization-of-warmup-mode.java,/documentation/user/en/get-started/example/create-small-dataset.java" langSpecificTabOnly local>

[Ručně řízené mutace](/documentation/user/en/use/api/example/manual-mutation-handling.java)

</SourceCodeTabs>

Ze seznamu mutací můžete také inicializovat builder entity:

<SourceCodeTabs setup="/documentation/user/en/use/api/example/detached-existing-entity-preparation.java" langSpecificTabOnly local>

[Ručně řízené mutace](/documentation/user/en/use/api/example/builder-bootstrap-using-mutations.java)

</SourceCodeTabs>

</LS>

<LS to="j,g,r,c">

### Odstraňování

</LS>

<LS to="j,r,c">

Entitu nejsnáze odstraníte podle *primárního klíče*. Chcete-li odstranit více entit najednou, použijte dotaz, který je všechny vybere:

</LS>
<LS to="g">

Jednu nebo více entit odstraníte pomocí dotazu, který je vybere:

</LS>

<LS to="j,g,r,c">

<SourceCodeTabs setup="/documentation/user/en/use/api/example/finalization-of-warmup-mode.java,/documentation/user/en/get-started/example/create-small-dataset.java" langSpecificTabOnly local>

[Odstranění všech entit, jejichž název začíná na `A`](/documentation/user/en/use/api/example/delete-entities-by-query.java)

</SourceCodeTabs>

</LS>

<LS to="j,c">

Metoda <LS to="j">`deleteEntities`</LS><LS to="c">`DeleteEntities`</LS> vrací počet odstraněných entit. Pokud chcete vrátit těla odstraněných entit, můžete použít alternativní metodu <LS to="j">`deleteEntitiesAndReturnBodies`</LS><LS to="c">`DeleteEntitiesAndReturnBodies`</LS>.

</LS>

<LS to="g,r">

<LS to="g">Mutace pro odstranění</LS><LS to="r">Oba endpointy pro mazání</LS> mohou vrátit těla entit. Strukturu výsledku určíte stejně jako při běžném načítání entit.

</LS>

<LS to="j,r,g,c">

<Note type="warning">

evitaDB nemusí odstranit všechny entity, které odpovídají filtru dotazu. Počet odstraněných entit omezují <LS to="j,r">podmínky `require` [`page` nebo `strip`](../../query/requirements/paging.md)</LS><LS to="c">podmínky `Require` [`Page` nebo `Strip`](../../query/requirements/paging.md)</LS><LS to="g">argumenty stránkování [`offset` a `limit`](../../query/requirements/paging.md)</LS>. Pokud je vynecháte, použije se výchozí stránkování <LS to="j,r">(`page(1, 20)`)</LS><LS to="c">(`Page(1, 20)`)</LS><LS to="g">(`offset: 1, limit: 20`)</LS>. Pokud počet odstraněných entit dosáhne nastavené velikosti stránky, příkaz zopakujte.

Hromadné odstraňování entit je lepší provádět v několika transakčních kolech než v jedné velké transakci<LS to="g,r">, tj. v několika požadavcích</LS>. Velké a dlouhé transakce zvyšují riziko konfliktů, kvůli kterým může evitaDB vrátit změny jiných transakcí.

</Note>

</LS>

<LS to="j,c">

Pokud potřebujete odstranit hierarchickou entitu s celým jejím podstromem, použijte metodu <LS to="j">`deleteEntityAndItsHierarchy`</LS><LS to="c">`DeleteEntityAndItsHierarchy`</LS>. Ve výchozím nastavení metoda vrací počet odstraněných entit, ale alternativně může vrátit tělo odstraněné kořenové entity v rozsahu a podobě podle argumentu <LS to="j">`require`</LS><LS to="c">`Require`</LS>. Pokud odstraníte pouze kořenový uzel, jeho potomci se stanou [sirotky](../schema.md#osiřelé-uzly-hierarchie) a budete je muset znovu připojit k jinému existujícímu rodiči.

</LS>

<LS to="j,g,r,c">

<Note type="question">

<NoteTitle toggles="true">

##### Jak evitaDB interně zpracovává odstraňování?
</NoteTitle>

evitaDB zapsaná data fyzicky nemaže. Když odstraníte například referenci nebo atribut, evitaDB danou položku ponechá v entitě a označí ji jako `dropped`. Viz implementace rozhraní <LS to="j,g,r"><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/Droppable.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Models/Data/IDroppable.cs</SourceClass></LS>.

Tento způsob ukládání má několik důvodů.

1. Poslední známá verze dat umožňuje při problémech obnovit předchozí stav.
2. Při ladění můžeme sledovat změny entity během celého jejího životního cyklu.
3. Do úložiště typu *append-only* data pouze připisujeme, takže při odstranění entity nebo jiného objektu zapisujeme značky odstranění ([tombstones](https://en.wikipedia.org/wiki/Tombstone_(data_store))).

</Note>

</LS>

<LS to="j">

## Vlastní kontrakty

Podobně jako při [dotazování na data pomocí vlastních kontraktů](query-data.md#vlastní-kontrakty) můžete vlastní kontrakty použít i při vytváření a úpravách entit. Můžete tak pracovat přímo se svým doménovým modelem bez interního modelu evitaDB. Při návrhu kontraktů pro čtení a zápis doporučujeme držet se [principu sealed/open](../connectors/java.md#doporučení-pro-modelování-dat).

Kontrakt pro zápis obvykle rozšiřuje kontrakt pro čtení pomocí anotací popsaných v dokumentaci schématu ([schema API](schema-api.md#anotace-pro-definici-schématu)) a čtení dat ([query data API](query-data.md#vlastní-kontrakty)). Pokud dodržíte konvenci pojmenování JavaBeans, zápisové metody anotovat nemusíte. Chcete-li použít jiné názvy nebo kontrakt upřesnit, přidejte k nim [anotace query data](query-data.md#vlastní-kontrakty). V některých případech se hodí také následující anotace:

<dl>
    <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/CreateWhenMissing.java</SourceClass></dt>
    <dd>
        Tuto anotaci můžete použít na metodách, které přijímají [Consumer](/https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/function/Consumer.html)
        nebo přijímají či vracejí vlastní kontrakt. Po zavolání metody pro vás evitaDB vytvoří novou instanci tohoto kontraktu a uloží ji spolu s entitou, která ji vytvořila (podrobnosti najdete níže).
    </dd>
    <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/RemoveWhenExists.java</SourceClass></dt>
    <dd>
        Touto anotací můžete označit metodu, která odebere konkrétní údaj entity, například atribut, asociovaná data, referenci na rodiče či jinou entitu nebo cenu. Odebrání reference se týká jen entity, která ji obsahuje. Do databáze se odebrání promítne až při uložení entity.
    </dd>
</dl>

Zápisové metody podporují následující návratové typy. Další možnosti najdete u konkrétních metod.

- `void` – metoda provede úpravu a nevrací žádnou hodnotu
- `selfType` – metoda provede úpravu a vrací referenci na samotný kontrakt, takže můžete řetězit volání zápisových metod ([builder pattern](https://blogs.oracle.com/javamagazine/post/exploring-joshua-blochs-builder-design-pattern-in-java))

Následující příklady ukazují, jak se chovají metody, které evitaDB implementuje automaticky.

<Note type="info">

Příklady používají jen rozhraní a třídy, protože záznamy v Javě (records) slouží pouze ke čtení. Pro jednoduchost příklady spojují kontrakty pro čtení a zápis do jedné třídy, což přináší rizika při souběžném přístupu k datům. Pokud chcete dodržet doporučený [princip sealed/open](../connectors/java.md#doporučení-pro-modelování-dat), měli byste deklarovat `extends SealedEntity<MyEntity, MyEntityEditor>` v kontraktu pro čtení a `extends InstanceEditor<MyEntity>` v kontraktu pro zápis.

</Note>

<Note type="warning">

Nové entity vytvořené metodami s anotací `@CreateWhenMissing` zůstávají v lokální paměti, dokud entitu, která je vytvořila, neuložíte metodou `upsertDeeply`. Když tuto metodu nezavoláte nebo použijete jen metodu `upsert`, nově vytvořené entity a reference na ně se ztratí. Můžete je také uložit samostatně nebo dřív než entitu, která je vytvořila. V takovém případě na nich zavolejte přímo metodu `upsert`.

API umožňuje vytvářet libovolně dlouhé řetězce závislých entit. Metody `upsertDeeply` / `upsert` fungují na všech úrovních. Pokud entita `A` odkazuje na entitu `B` a ta odkazuje na entitu `C`, volání `upsertDeeply` na entitě `A` uloží všechny tři entity ve správném pořadí (`C`, `B`, `A`). Pokud zavoláte `upsertDeeply` na entitě `B`, uloží jen tuto entitu a její závislé entity ve správném pořadí (`C`, `B`). Metodu `upsert` můžete také zavolat ručně nejdřív na entitě `C`, potom na `B` a nakonec na `A`. Pokud ale uložíte entitu `A` dřív než entity `B` a `C`, zahodí se reference mezi `A` a `B`. Metodu `upsertDeeply` stále můžete zavolat na entitě `B` a zachovat tak referenci mezi `B` a `C`. Tato metoda při ukládání řetězce odmítne cyklické reference.

</Note>

### Primární klíč

Primární klíč může přidělit evitaDB nebo ho můžete zadat sami. Pro vlastní klíč deklarujte setter, který přijímá `int`, `Integer`, `long` nebo `Long`, a označte ho anotací `@PrimaryKey` nebo `@PrimaryKeyRef`. U kontraktů definovaných třídou můžete anotací označit i pole. Konečný klíč nastavte dřív, než entitu uložíte nebo ji propojíte s jiným editorem. Metoda může vracet `void` nebo samotný editor:

<SourceAlternativeTabs requires="documentation/user/en/use/api/example/primary-key-read-interface.java" variants="interface|class">

[Příklad rozhraní s modifikátorem primárního klíče](/documentation/user/en/use/api/example/primary-key-write-interface.java)

</SourceAlternativeTabs>

### Atributy

Pro nastavení atributu entity nebo reference použijte odpovídající datový typ a setter označte anotací
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/Attribute.java</SourceClass>
nebo <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/AttributeRef.java</SourceClass>. Stejnou anotaci může mít místo setteru odpovídající getter nebo pole v téže třídě.

Pokud má atribut více hodnot, můžete je předat jako [Collection](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Collection.html)
(nebo její specializaci [List](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/List.html)
nebo [Set](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Set.html)) nebo jako pole. Stejné pravidlo platí pro atributy entit i referencí:

<SourceAlternativeTabs requires="documentation/user/en/use/api/example/attribute-read-interface.java" variants="interface|class">

[Příklad rozhraní s modifikátorem atributu](/documentation/user/en/use/api/example/attribute-write-interface.java)

</SourceAlternativeTabs>

<Note type="info">

Výčtové typy Javy převádí evitaDB automaticky na řetězce metodou `name()` a zpět metodou `valueOf()`.

</Note>

### Asociovaná data

Pro nastavení asociovaných dat entity použijte odpovídající datový typ a setter označte anotací
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/AssociatedData.java</SourceClass>
nebo <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/AssociatedDataRef.java</SourceClass>. Stejnou anotaci může mít místo setteru odpovídající getter nebo pole v téže třídě.

Pokud mají asociovaná data více hodnot, můžete je předat jako [Collection](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Collection.html)
(nebo její specializaci [List](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/List.html)
nebo [Set](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Set.html)) nebo jako pole.

<SourceAlternativeTabs requires="documentation/user/en/use/api/example/associated-data-read-interface.java" variants="interface|class">

[Příklad rozhraní s modifikátorem asociovaných dat](/documentation/user/en/use/api/example/associated-data-write-interface.java)

</SourceAlternativeTabs>

Pokud metoda přijímá ["nepodporovaný datový typ"](../data-types.md#jednoduché-datové-typy), evitaDB automaticky převádí data na ["komplexní datový typ"](../data-types.md#komplexní-datové-typy) pomocí [zdokumentovaných pravidel deserializace](../data-types.md#deserializace).

### Ceny

Při nastavování cen entity můžete použít typ
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/PriceContract.java</SourceClass>
nebo předat všechny potřebné údaje v parametrech metody, kterou označíte anotací
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/Price.java</SourceClass>.
Jednotlivou cenu můžete vytvořit nebo upravit podle jejího obchodního klíče. Ten tvoří tyto údaje.

- **`priceId`** – číselný datový typ s externím identifikátorem ceny
- **`currency`** – [Currency](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Currency.html) nebo [string](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/String.html) s třípísmenným kódem měny podle ISO
- **`priceList`** – [String](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/String.html) datový typ s názvem ceníku

Všechny ceny entity také můžete nastavit najednou. Metoda je přijímá jako pole, [Collection](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Collection.html), [List](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/List.html) nebo
[Set](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Set.html).

<SourceAlternativeTabs requires="documentation/user/en/use/api/example/price-read-interface.java" variants="interface|class">

[Příklad rozhraní s modifikátorem ceny](/documentation/user/en/use/api/example/price-write-interface.java)

</SourceAlternativeTabs>

### Hierarchie

Rodiče entity v hierarchii můžete nastavit číselnou hodnotou, vlastním typem rozhraní nebo typem <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/SealedEntity.java</SourceClass>
nebo <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/structure/EntityReference.java</SourceClass>.
Setter označte anotací <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/ParentEntity.java</SourceClass>
nebo stejnou anotací označte odpovídající getter či pole v téže třídě.

<SourceAlternativeTabs requires="documentation/user/en/use/api/example/parent-read-interface.java" variants="interface|class">

[Příklad rozhraní s modifikátorem rodiče](/documentation/user/en/use/api/example/parent-write-interface.java)

</SourceAlternativeTabs>

Pokud nastavíte hodnotu na `NULL`, entita se stane kořenovou entitou.

### Reference

Referenci na entitu nastavíte pomocí číselného primárního klíče, vlastního typu rozhraní nebo
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/EntityReferenceContract.java</SourceClass>.
Anotací <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/Reference.java</SourceClass>
nebo <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/ReferenceRef.java</SourceClass>
označte setter, případně odpovídající getter nebo pole v téže třídě.

Pokud má reference kardinalitu `ZERO_OR_MORE` nebo `ONE_OR_MORE`, můžete všechny její hodnoty nahradit najednou. Předejte je jako [Collection](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Collection.html)
(nebo její specializaci [List](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/List.html)
či [Set](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Set.html)) nebo jako pole. Reference na klíče, které v nové sadě zůstanou, si ponechají své atributy a skupiny. Prázdné pole nebo prázdná kolekce odstraní všechny reference daného názvu. Před nahrazením referencí u uložené entity načtěte úplnou kolekci těchto referencí. Pokud má reference kardinalitu `ZERO_OR_ONE` a předáte hodnotu `NULL`, evitaDB referenci automaticky odstraní.

<SourceAlternativeTabs requires="documentation/user/en/use/api/example/reference-read-interface.java" variants="interface|class">

[Příklad rozhraní s modifikátorem reference](/documentation/user/en/use/api/example/reference-write-interface.java)

</SourceAlternativeTabs>

</LS>
