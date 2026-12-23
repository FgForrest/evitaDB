---
title: Dotazování na data
perex: Tento článek obsahuje hlavní principy dotazování na data v evitaDB, popis datového API týkajícího se získávání entit a související doporučení.
date: '17.1.2023'
author: Ing. Jan Novotný
proofreading: done
preferredLang: java
translated: 'true'
commit: '1caae07d834ffb048038dae546f90e8a1bb42f2b'
---

[Dotaz v evitaDB](../../query/basics.md) má podobu stromu vnořených omezení a dělí se na čtyři <LS to="g">_logické_</LS> části.

<dl>
    <dt>`collection`</dt>
    <dd>identifikuje kolekci, nad kterou se dotaz provádí</dd>
    <dt>`filterBy`</dt>
    <dd>vybírá výsledky, které splňují zadané podmínky</dd>
    <dt>`orderBy`</dt>
    <dd>určuje pořadí výsledků</dd>
    <dt>`require`</dt>
    <dd>určuje, jaká data mají vrácené entity obsahovat, kolik entit má dotaz vrátit
    a jaké další výpočty má nad nimi provést</dd>
</dl>

<LS to="e,j,c">

Vstupním bodem *evitaQL* (evitaDB Query Language) je třída
<LS to="e,j"><SourceClass>evita_query/src/main/java/io/evitadb/api/query/Query.java</SourceClass></LS><LS to="c"><SourceClass>EvitaDB.Client/Queries/Query.cs</SourceClass></LS>.
Syntaxe evitaQL připomíná [Lispovský jazyk](https://cs.wikipedia.org/wiki/Lisp_(programovac%C3%AD_jazyk)). Dotaz začíná
názvem omezení, za kterým následují argumenty v závorkách. Jako argumenty můžete použít i další funkce.
Takový dotaz může vypadat třeba takto:

</LS>
<LS to="g,r">

Dotaz v jazyce *evitaQL* (evitaDB Query Language) zapisujete jako objekt JSON s vnořenými omezeními.
Název každé vlastnosti odpovídá názvu omezení a její hodnota obsahuje argumenty. Mezi argumenty můžete vnořit
i další omezení. Takový dotaz může vypadat třeba takto:

</LS>

<SourceCodeTabs setup="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Příklad EvitaQL](/documentation/user/en/use/api/example/evita-query-example.java)

</SourceCodeTabs>

> *Dotaz vrátí první stránku s 20 produkty z kategorie „lokální potraviny“ a jejích podkategorií. Vybere produkty*
> *s českou lokalizací a platnou cenou v CZK alespoň v jednom z ceníků „VIP“, „věrný zákazník“ nebo „běžné ceny“.*
> *Prodejní cena musí být mezi 600 a 1 600 Kč včetně DPH. Produkty zároveň musí mít oba parametry*
> *„bez lepku“ a „původní receptura“.*

> *Pro všechny odpovídající produkty dotaz spočítá cenový histogram s nejvýše 30 sloupci, aby se vešel do vyhrazeného prostoru.*
> *Vrátí také souhrn parametrických filtrů (faset) a ukáže, jak by se výsledky změnily, kdyby uživatel ke dvěma už vybraným*
> *parametrům přidal další.*

<LS to="e">

Dotaz v evitaQL předáváte jako řetězec
[String](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/String.html). Parser jej převede na
abstraktní syntaktický strom složený z omezení
(<SourceClass>evita_query/src/main/java/io/evitadb/api/query/Constraint.java</SourceClass>) a uloží ho do objektu
<SourceClass>evita_query/src/main/java/io/evitadb/api/query/Query.java</SourceClass>.
</LS>

Řetězcový zápis *evitaQL* jsme navrhli tak, aby se podobal dotazu zapsanému přímo v *Javě*. Podobný zápis
zachováváme také v REST, GraphQL a C#, kde se zároveň držíme možností a zvyklostí daného jazyka či API.

evitaQL používáme v protokolu gRPC. Volitelně ho můžete použít také v prostředí s integrovanou evitaDB v Javě
nebo v [evitaDB konzoli](/documentation/blog/en/09-our-new-web-client-evitalab.md). Webová API GraphQL a REST používají
obdobný formát přizpůsobený svým protokolům, aby mohla využít schéma OpenAPI nebo GraphQL.

<LS to="j">

## Definování dotazů v Java kódu

Pro vytvoření dotazu použijte statické metody `query` ve třídě
<SourceClass>evita_query/src/main/java/io/evitadb/api/query/Query.java</SourceClass>. Vnořená omezení sestavte pomocí statických metod ve třídě
<SourceClass>evita_query/src/main/java/io/evitadb/api/query/QueryConstraints.java</SourceClass>.

Pokud tuto třídu importujete staticky, zápis dotazu v Javě se podobá jeho řetězcovému zápisu.
Díky typové inferenci vám IDE pomůže s automatickým doplňováním omezení, která dávají v daném
kontextu smysl.

V následujícím příkladu sestavíte dotaz a zavoláte evitaDB. Příklad používá statický import dvou tříd.
<SourceClass>evita_query/src/main/java/io/evitadb/api/query/Query.java</SourceClass> a
<SourceClass>evita_query/src/main/java/io/evitadb/api/query/QueryConstraints.java</SourceClass>.

<SourceCodeTabs setup="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java">

[Příklad Java dotazu](/documentation/user/en/use/api/example/java-query-example.java)

</SourceCodeTabs>

### Automatické čištění dotazů

Dotaz může obsahovat omezení s hodnotou null nebo jiné nadbytečné části.

<SourceCodeTabs setup="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java">

[Příklad znečištěného Java dotazu](/documentation/user/en/use/api/example/java-dirty-query-example.java)

</SourceCodeTabs>

evitaDB dotaz před zpracováním automaticky vyčistí a odstraní z něj zbytečná omezení.

### Parsování dotazů

Třída <SourceClass>evita_query/src/main/java/io/evitadb/api/query/QueryParser.java</SourceClass> převede dotaz zapsaný jako
[String](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/lang/String.html) na abstraktní syntaktický strom v objektu třídy <SourceClass>evita_query/src/main/java/io/evitadb/api/query/Query.java</SourceClass>.
Řetězcovou notaci *evitaQL* lze kdykoliv vytvořit zavoláním metody `toString()` na objektu
<SourceClass>evita_query/src/main/java/io/evitadb/api/query/Query.java</SourceClass>.

Parser podporuje zástupné znaky pro hodnoty podobně jako JDBC
[prepared statement](https://docs.oracle.com/javase/tutorial/jdbc/basics/prepared.html).
Místo hodnot vložíte do dotazu znak `?` a parametry předáte jako pole v pořadí, v jakém se v dotazu vyskytují.

Podporuje také tzv.
[named queries](https://docs.spring.io/spring-framework/docs/current/javadoc-api/org/springframework/jdbc/core/namedparam/NamedParameterJdbcTemplate.html),
běžné ve [Spring frameworku](https://spring.io/projects/spring-data-jdbc). V dotazu použijete proměnné
ve formátu `@name` a hodnoty předáte v [mapě](https://docs.oracle.com/javase/8/docs/api/java/util/Map.html) podle jejich názvů.

V opačném směru nabízí metoda `toStringWithParameterExtraction` na objektu
<SourceClass>evita_query/src/main/java/io/evitadb/api/query/Query.java</SourceClass>, která vytvoří
řetězcový zápis *evitaQL* ve formě *prepared statement* a všechny parametry uloží do samostatného pole.

### Práce s dotazem

Existuje několik užitečných visitorů (další budou přibývat), které umožňují pracovat s dotazem. Najdete je v balíčku
<SourceClass>evita_query/src/main/java/io/evitadb/api/query/visitor/</SourceClass> a pro některé najdete pomocné metody
ve třídě <SourceClass>evita_query/src/main/java/io/evitadb/api/query/QueryUtils.java</SourceClass>.

Čitelný výpis dotazu získáte metodou `prettyPrint` z třídy
<SourceClass>evita_query/src/main/java/io/evitadb/api/query/Query.java</SourceClass>.

## Načítání dat

Ve výchozím nastavení dotaz vrací jen primární klíče entit. Každou entitu v takovém výsledku zastupuje rozhraní
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/EntityReferenceContract.java</SourceClass>.

<SourceCodeTabs setup="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java">

[Ukázka výchozího dotazu](/documentation/user/en/use/api/example/default-query-example.java)

</SourceCodeTabs>

Pokud klientská aplikace potřebuje těla entit, musí je výslovně vyžádat jedním nebo více omezeními pro načítání dat.

- [načtení entity](../../query/requirements/fetching.md#entity-fetch)
- [načtení atributů](../../query/requirements/fetching.md#obsah-atributů)
- [načtení asociovaných dat](../../query/requirements/fetching.md#obsah-asociovaných-dat)
- [načtení cen](../../query/requirements/fetching.md#obsah-cen)
- [načtení referencí](../../query/requirements/fetching.md#obsah-referencí)

S těmito omezeními načte evitaDB data *hned při prvním požadavku*. Odpověď pak obsahuje entity ve formě
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/SealedEntity.java</SourceClass>.

<SourceCodeTabs setup="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java">

[Ukázka načítání](/documentation/user/en/use/api/example/fetching-example.java)

</SourceCodeTabs>

Pro dotazování na entity nejčastěji použijete metodu `query`, která vrací objekt
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/EvitaResponse.java</SourceClass> obsahující:

- **<SourceClass>evita_common/src/main/java/io/evitadb/dataType/DataChunk.java</SourceClass>** s výslednými entitami ve
  formě <SourceClass>evita_common/src/main/java/io/evitadb/dataType/PaginatedList.java</SourceClass> nebo
  <SourceClass>evita_common/src/main/java/io/evitadb/dataType/StripList.java</SourceClass>
- [Mapu](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Map.html) dodatečných výsledků indexovaných podle jejich
  třídy (`<T extends EvitaResponseExtraResult> Map<Class<T>, T>`)

Následující příklad ukazuje, jak načíst druhé stránky produktů v kategorii a spočítat statistiky faset.

<SourceCodeTabs setup="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java">

[Ukázka načítání](/documentation/user/en/use/api/example/query-example.java)

</SourceCodeTabs>

Tyto metody už mají určený návratový typ entity, takže ho nemusíte předávat jako druhý argument metody `query`:

- `queryEntityReference` vracející <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/structure/EntityReference.java</SourceClass>
- `querySealedEntity` vracející <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/SealedEntity.java</SourceClass>

### Líné načítání (obohacení)

Atributy, asociovaná data, ceny a reference můžete načíst samostatně podle primárního klíče entity. Pokud jste
pomocí [entity fetch](../../query/requirements/fetching.md) načetli jen část entity, můžete chybějící data doplnit později.

Pokud chcete chybějící data načíst dodatečně, předejte existující entitu metodě `enrichEntity`
a uveďte další požadovaná omezení. Entity jsou neměnné, takže metoda vrátí novou instanci.

Metoda `getEntity`, metody pro obohacení a mutace, které vracejí změněnou entitu (`upsertAndFetchEntity` a dále
`deleteEntity`, `deleteEntityAndItsHierarchy`, `archiveEntity` a `restoreEntity` s požadavky na obsah),
ověřují požadovaný obsah podle schématu stejně jako dotaz, a to ještě před čtením nebo změnou entity. Odmítnou
neznámý název atributu, asociovaných dat nebo reference. Pokud jménem vyžádáte lokalizovaný atribut nebo
lokalizovaná asociovaná data a pro danou úroveň načítání chybí jazykové nastavení, vyvolají výjimku `EntityLocaleMissingException`.
Nastavení zadejte pomocí `dataInLocales` nebo je nechte převzít z nadřazené úrovně.
Výjimkou je lokalizovaný atribut, který je v požadovaném rozsahu unikátní. Bez jazykového nastavení vracejí
`attributeContentAll()` a `associatedDataContentAll()` jen nelokalizovaná data. Pokud vedle nich uvedete lokalizovaný
atribut jménem, jazykové nastavení je stále potřeba.

Pokud neuvedete `dataInLocales`, metody `enrichEntity` a `enrichOrLimitEntity` načtou data v lokalizacích, které vrací
metoda entity `getLocales()`. Pokud entita žádnou lokalizaci neuvádí, načtou data ve všech lokalizacích.

Při odmítnutí požadavku `upsertAndFetchEntity` nezapíše žádnou entitu. Pro kolekci, kterou metoda mezitím vytvořila,
nebo pro automatickou změnu schématu platí stejná pravidla jako pro ostatní zápisy v relaci. Pokud v transakčním katalogu
výjimka opustí nejvyšší úroveň volání v relaci, transakci už lze jen vrátit zpět. Při uzavření relace se všechny
tyto zápisy zahodí. Pokud výjimku zachytíte uvnitř `updateCatalog`, transakce může tyto změny potvrdit.
V katalogu v režimu zahřívání změny zůstanou, protože v tomto režimu žádná transakce neprobíhá.

<SourceCodeTabs setup="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java">

[Příklad líného načítání](/documentation/user/en/use/api/example/lazy-fetch-example.java)

</SourceCodeTabs>

U frontendu s architekturou MVC obvykle víte už před vykreslením stránky, jaká data potřebujete. V jiných architekturách
může být pro vývoj jednodušší načíst zprvu jen část entity a další data dočíst podle potřeby. Z hlediska výkonu sice
tento postup není ideální, ale vyhledat entitu podle primárního klíče a doplnit jen chybějící data je výrazně
efektivnější než znovu načíst celou entitu.

<Note type="warning">
Líné načítání zatím plně podporuje jen integrovaná evitaDB. Pokud používáte evitaDB vzdáleně přes
<SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/EvitaClient.java</SourceClass>,
můžete stále použít metodu `enrichEntity` na rozhraní
<SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaSessionContract.java</SourceClass>, klient ale znovu načte celou entitu. Toto chování plánujeme optimalizovat.
</Note>

## Vlastní kontrakty

Při načítání dat vrací evitaDB vlastní datové struktury s názvy ze své domény. Pokud ve své aplikaci používáte jiné
názvy a datové struktury, můžete si pro čtení i [zápis dat](write-data.md#vlastní-kontrakty) definovat vlastní kontrakty.
Tato kapitola ukazuje, jak definovat čtecí kontrakty. Základní požadavky a příklady použití najdete
v [kapitole Java konektoru](../connectors/java.md#vlastní-kontrakty).

Čtecí kontrakt je určen jak pro [definici schématu](schema-api.md#deklarativní-definice-schématu), tak pro získávání dat.
Můžete však mít více čtecích kontraktů s různým rozsahem, které reprezentují stejnou entitu.

Kromě [anotací pro řízení schématu](schema-api.md#anotace-pro-definici-schématu), které můžete použít k popisu čtecího kontraktu,
máte k dispozici i jednodušší anotace, u kterých nemusíte znovu popisovat celou strukturu entity.

<dl>
    <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/EntityRef.java</SourceClass></dt>
    <dd>
        Touto anotací označte metody, které vracejí tělo jiné entity.
    </dd>
    <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/PrimaryKeyRef.java</SourceClass></dt>
    <dd>
        Touto anotací označte metody, které vracejí primární klíč entity jako číselný datový typ
        (obvykle [int](https://docs.oracle.com/javase/tutorial/java/nutsandbolts/datatypes.html)).
    </dd>
    <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/AttributeRef.java</SourceClass></dt>
    <dd>
        Touto anotací označte metody, které vracejí [atribut](../schema.md#atributy) entity nebo reference.
    </dd>
    <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/AssociatedDataRef.java</SourceClass></dt>
    <dd>
        Touto anotací označte metody, které vracejí [asociovaná data](../schema.md#asociovaná-data) entity.
        Pokud jste vlastní typ z Javy uložili jako [komplexní datový typ](../data-types.md#komplexní-datové-typy),
        evitaDB ho při čtení automaticky převede zpět.
    </dd>
    <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/PriceForSaleRef.java</SourceClass></dt>
    <dd>
        Anotaci lze umístit na metodu vracející typ
        <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/PriceContract.java</SourceClass>
        pro přístup k prodejní ceně entity.
    </dd>
    <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/AccompanyingPrice.java</SourceClass></dt>
    <dd>
        Touto anotací označte metodu s návratovým typem
        <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/PriceContract.java</SourceClass>,
        která vrací doprovodnou cenu vypočtenou spolu s prodejní cenou entity. Těchto cen může být více. Rozlišuje je atribut `name`.
    </dd>
    <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/ReferenceRef.java</SourceClass></dt>
    <dd>
        Touto anotací označte metody, které vracejí [referenci nebo odraženou referenci](../schema.md#reference)
        na jinou entitu. Metoda může vracet modelový typ (rozhraní, třídu nebo record) s vlastnostmi označenými
        anotacemi `@ReferencedEntity` a `@ReferencedEntityGroup` a s atributy reference. Může také přímo vracet
        jiný čtecí kontrakt entity s anotací `@Entity` nebo `@EntityRef`.
    </dd>
</dl>

<Note type="warning">

Vlastní kontrakt zpřístupňuje ty části entity, které dotaz načetl. U nenačtených dat přístupová metoda vrátí podle
návratového typu `null`, prázdné `Optional` nebo prázdnou kolekci. Metoda s primitivním návratovým typem `boolean`
vrátí `false`. Pokud potřebujete rozlišit, zda dotaz data nenačetl, nebo zda hodnota neexistuje, deklarujte
u přístupové metody výjimku
<SourceClass>evita_api/src/main/java/io/evitadb/api/exception/ContextMissingException.java</SourceClass>.
Tato běhová výjimka signalizuje, že dotaz požadovaná data nenačetl.
Kolekce těl odkazovaných entit obsahuje pouze načtená těla.

Vlastní kontrakty zatím líné načítání nepodporují. Chybějící data plánujeme načítat automaticky, pokud metodu
zavoláte v rozsahu, ve kterém máte k dispozici relaci evitaDB.

</Note>

Všechny příklady v této kapitole mají tři varianty: rozhraní, record a třídu. Nejuniverzálnější je varianta s rozhraním,
kterou můžete použít i pro třídy. Když použijete record nebo třídu s poli final a data předáváte konstruktorem,
budete mít k dispozici méně možností.

- Nelze rozlišit, zda data nebyla načtena, nebo neexistují.
- Přístupová metoda nemůže měnit výsledek podle argumentů, které jí předáte (například `String getName(Locale locale)`).
  Její argumenty totiž nemáte jak předat konstruktoru.

Record nebo neměnná třída se hodí pro pomocné či zjednodušené datové struktury, které vracejí přístupové metody
referencí v případech, kdy nepotřebujete plnohodnotný čtecí kontrakt.

Každá anotace má vlastní pravidla pro signaturu metody.

### Primární klíč

Pro přístup k primárnímu klíči entity musí metoda vracet číselný datový typ (obvykle
[int](https://docs.oracle.com/javase/tutorial/java/nutsandbolts/datatypes.html)) a mít anotaci <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/PrimaryKey.java</SourceClass>
nebo <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/PrimaryKeyRef.java</SourceClass>:

<SourceAlternativeTabs variants="interface|record|class">

[Příklad rozhraní s přístupem k primárnímu klíči](/documentation/user/en/use/api/example/primary-key-read-interface.java)

</SourceAlternativeTabs>

### Atributy

Pro přístup k atributu entity nebo reference musí metoda vracet odpovídající datový typ a mít anotaci <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/Attribute.java</SourceClass>
nebo <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/AttributeRef.java</SourceClass>.
Datový typ může být zabalen v [Optional](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Optional.html)
(nebo jeho obdobách [OptionalInt](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/OptionalInt.html)
nebo [OptionalLong](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/OptionalLong.html)).

Pokud atribut obsahuje více hodnot (pole), může metoda vracet také [Collection](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Collection.html)
(nebo specializaci [List](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/List.html)
nebo [Set](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Set.html)). Stejná pravidla platí pro atributy entity i reference.

<SourceAlternativeTabs variants="interface|record|class">

[Příklad rozhraní s přístupem k atributům](/documentation/user/en/use/api/example/attribute-read-interface.java)

</SourceAlternativeTabs>

<Note type="info">

evitaDB automaticky převádí výčtové typy z Javy na řetězec metodou `name()` a zpět metodou `valueOf()`.

</Note>

<Note type="warning">

U přístupových metod, jejichž hodnoty může dotaz vynechat, použijte obalové typy nebo u metod s primitivním
návratovým typem deklarujte výjimku `ContextMissingException`. U primitivního typu `boolean` může nedostupnou
hodnotu zastoupit `false`.

</Note>

### Asociovaná data

Pro přístup k asociovaným datům entity nebo reference musí metoda vracet odpovídající datový typ a mít anotaci <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/AssociatedData.java</SourceClass>
nebo <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/AssociatedDataRef.java</SourceClass>.
Datový typ může být zabalen v [Optional](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Optional.html)
(nebo jeho obdobách [OptionalInt](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/OptionalInt.html)
nebo [OptionalLong](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/OptionalLong.html)).

Pokud asociovaná data obsahují více hodnot (pole), může metoda vracet také [Collection](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Collection.html)
(nebo specializaci [List](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/List.html)
nebo [Set](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Set.html)).

<SourceAlternativeTabs variants="interface|record|class">

[Příklad rozhraní s přístupem k asociovaným datům](/documentation/user/en/use/api/example/associated-data-read-interface.java)

</SourceAlternativeTabs>

Pokud metoda vrací ["nepodporovaný datový typ"](../data-types.md#jednoduché-datové-typy), evitaDB automaticky převádí data
z ["komplexního datového typu"](../data-types.md#komplexní-datové-typy) pomocí [zdokumentovaných pravidel deserializace](../data-types.md#deserializace).

### Ceny

Pro přístup k cenám entity musíte vždy pracovat s datovým typem
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/PriceContract.java</SourceClass>
a anotovat metody anotací <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/Price.java</SourceClass>,
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/PriceForSale.java</SourceClass>,
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/PriceForSaleRef.java</SourceClass> nebo
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/AccompanyingPrice.java</SourceClass>.
Datový typ může být zabalen v
[Optional](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Optional.html)
(nebo jeho obdobách [OptionalInt](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/OptionalInt.html)
nebo [OptionalLong](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/OptionalLong.html)).

Pokud metoda může vrátit více cen, musí jako návratový typ použít [Collection](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Collection.html)
(nebo specializaci [List](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/List.html) nebo [Set](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Set.html)).

<SourceAlternativeTabs variants="interface|record|class">

[Příklad rozhraní s cenami](/documentation/user/en/use/api/example/price-read-interface.java)

</SourceAlternativeTabs>

U kořenové entity může metoda vrátit null. Primitivním návratovým typům se proto raději vyhněte,
protože při volání metody můžete dostat výjimku `NullPointerException`.

### Hierarchie

Pro přístup k informacím o umístění entity v hierarchii (tj. jejímu rodiči) musíte použít buď číselný datový typ,
vlastní typ rozhraní, <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/SealedEntity.java</SourceClass>
nebo <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/structure/EntityReference.java</SourceClass>
a anotovat jej anotací <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/ParentEntity.java</SourceClass>.
Datový typ může být zabalen v
[Optional](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Optional.html)
(nebo jeho obdobách [OptionalInt](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/OptionalInt.html)
nebo [OptionalLong](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/OptionalLong.html)).

<SourceAlternativeTabs variants="interface|record|class">

[Příklad rozhraní s přístupem k rodiči](/documentation/user/en/use/api/example/parent-read-interface.java)

</SourceAlternativeTabs>

U kořenové entity může metoda vrátit null. Primitivním návratovým typům se proto raději vyhněte,
protože při volání metody můžete dostat výjimku `NullPointerException`.

### Reference

Pro přístup k referencím entity musíte použít buď číselný datový typ, vlastní typ rozhraní,
<SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/EntityReferenceContract.java</SourceClass>
nebo <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/ReferenceContract.java</SourceClass>
a anotovat jej anotací <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/Reference.java</SourceClass>
nebo <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/ReferenceRef.java</SourceClass>.
Datový typ může být zabalen v
[Optional](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Optional.html)
(nebo jeho obdobách [OptionalInt](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/OptionalInt.html)
nebo [OptionalLong](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/OptionalLong.html)).


Pokud metoda může vrátit více referencí, musí jako návratový typ použít [Collection](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Collection.html)
(nebo specializaci [List](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/List.html) nebo [Set](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Set.html)).

<SourceAlternativeTabs variants="interface|record|class">

[Příklad rozhraní s referencemi](/documentation/user/en/use/api/example/reference-read-interface.java)

</SourceAlternativeTabs>

Pokud metoda vrací vlastní rozhraní, můžete použít buď rozhraní odkazované entity
(tj. rozhraní anotované <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/Entity.java</SourceClass>
nebo <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/EntityRef.java</SourceClass>)
nebo rozhraní mapující referenci. Druhá možnost umožňuje přístup k atributům reference a může obsahovat i další metody pro přístup k referencované entitě.
Rozhraní samotné entity zpřístupňuje jen odkazovanou entitu.

Metody anotované touto anotací by měly respektovat kardinalitu reference. Pokud je kardinalita
`EXACTLY_ONE` nebo `ZERO_OR_ONE`, měla by metoda přímo vracet entitu nebo referenci na ni. Pokud je kardinalita
`ZERO_OR_MORE` nebo `ONE_OR_MORE`, měla by metoda vracet kolekci nebo pole entit či referencí na ně.

### Přístup k datovým strukturám evitaDB

Váš čtecí kontrakt může implementovat následující rozhraní pro přístup k podkladovým datovým strukturám evitaDB:

<dl>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/proxy/WithVersion.java</SourceClass></dt>
  <dd>umožňuje přístup k `version` entity přes metodu `version()`</dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/proxy/WithLocales.java</SourceClass></dt>
  <dd>umožňuje přístup k `locales`, ve kterých jste entitu načetli, a k `allLocales` se všemi možnými lokalizacemi entity</dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/proxy/WithEntitySchema.java</SourceClass></dt>
  <dd>umožňuje přístup ke schématu entity přes metodu `entitySchema()`</dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/proxy/WithEntityContract.java</SourceClass></dt>
  <dd>umožňuje přístup k podkladové entitě evitaDB přes metodu `entity()`</dd>
  <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/proxy/WithEntityBuilder.java</SourceClass></dt>
  <dd>umožňuje přístup k podkladovému builderu entity evitaDB přes metodu `entityBuilder()` (při prvním volání vytvoří nový) nebo metodu `entityBuilderIfPresent`.</dd>
</dl>

<Note type="info">

Všechny generované proxy automaticky implementují rozhraní <SourceClass>evita_api/src/main/java/io/evitadb/api/proxy/EvitaProxy.java</SourceClass>,
takže je můžete odlišit od ostatních tříd.

</Note>

<Note type="warning">

evitaDB nemůže automaticky implementovat tato rozhraní, pokud je váš čtecí kontrakt record nebo final/sealed třída.
V takovém případě musíte tato rozhraní implementovat ručně.

</Note>

## Poznámky k cachování

[Cache výsledků vzorců](../../deep-dive/cache.md) je ve výchozím nastavení vypnutá. Pokud ji
[zapnete](../../operate/configure.md#konfigurace-cache), uchovává mezivýsledky výpočtů, které splňují podmínky
pro uložení do cache, a histogramy atributů a cen. Řídí se přitom odhadovaným limitem paměti. Těla entit ani
celé odpovědi na dotazy neukládá, takže nenahrazuje aplikační cache načtených entit.

Pokud používáte
<SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/EvitaClient.java</SourceClass>,
lokální cache může omezit objem přenášených dat a zkrátit odezvu. Kvůli invalidaci cache však musíte nejprve
načíst reference na entity s informací o verzi a pak zvlášť dočíst entity, které v cache chybí. Potřebujete tak
dva síťové požadavky místo jednoho, takže přínos lokální cache může být omezený.

</LS>

<LS to="c">

## Definování dotazů v C# kódu

K sestavení dotazu a jeho vnořených omezení použijte statické metody v rozhraní
<SourceClass>EvitaDB.Client/Queries/IQueryConstraints.cs</SourceClass>.

Pokud toto rozhraní importujete staticky, zápis dotazu v C# se podobá jeho řetězcovému zápisu.
Díky typové inferenci vám IDE pomůže s automatickým doplňováním omezení, která dávají v daném kontextu smysl.

Následující příklad ukazuje, jak sestavit dotaz a zavolat evitaDB. Používá statický import rozhraní
<SourceClass>EvitaDB.Client/Queries/IQueryConstraints.cs</SourceClass>.

<SourceCodeTabs setup="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java">

[Příklad dotazu v C#](/documentation/user/en/use/api/example/csharp-query-example.cs)

</SourceCodeTabs>

### Automatické čištění dotazu

Dotaz může obsahovat omezení s hodnotou null nebo jiné nadbytečné části.

<SourceCodeTabs setup="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java">

[Příklad znečištěného dotazu v C#](/documentation/user/en/use/api/example/csharp-dirty-query-example.cs)

</SourceCodeTabs>

evitaDB dotaz před zpracováním automaticky vyčistí a odstraní z něj zbytečná omezení.

### Práce s dotazem

Existuje několik užitečných visitorů (další budou přibývat), které umožňují pracovat s dotazem. Najdete je ve jmenném prostoru
`EvitaDB.Client.Queries.Visitor` a pro některé najdete pomocné metody
ve třídě <SourceClass>EvitaDB.Client/Utils/QueryUtils.cs</SourceClass>.

Čitelný výpis dotazu získáte metodou `PrettyPrint` z třídy
<SourceClass>EvitaDB.Client/Queries/Query.cs</SourceClass>.

### Načítání dat

Ve výchozím nastavení dotaz vrací jen primární klíče entit. Každou entitu v takovém výsledku zastupuje rozhraní
<SourceClass>EvitaDB.Client/Models/Data/IEntityReference.cs</SourceClass>.

<SourceCodeTabs setup="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java">

[Příklad výchozího dotazu](/documentation/user/en/use/api/example/default-query-example.cs)

</SourceCodeTabs>

Pokud klientská aplikace potřebuje těla entit, musí je výslovně vyžádat jedním nebo více omezeními pro načítání dat.

- [načtení entity](../../query/requirements/fetching.md#entity-fetch)
- [načtení atributů](../../query/requirements/fetching.md#obsah-atributů)
- [načtení asociovaných dat](../../query/requirements/fetching.md#obsah-asociovaných-dat)
- [načtení cen](../../query/requirements/fetching.md#obsah-cen)
- [načtení referencí](../../query/requirements/fetching.md#obsah-referencí)

S těmito omezeními `require` načte evitaDB data *hned při prvním požadavku*. Odpověď pak obsahuje entity ve formě
<SourceClass>EvitaDB.Client/Models/Data/ISealedEntity.cs</SourceClass>.

<SourceCodeTabs setup="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java">

[Příklad načítání](/documentation/user/en/use/api/example/fetching-example.cs)

</SourceCodeTabs>

Pro dotazování na entity nejčastěji použijete metodu `Query`, která vrací objekt
<SourceClass>EvitaDB.Client/Models/EvitaResponse.cs</SourceClass> obsahující:

- **<SourceClass>EvitaDB.Client/DataTypes/IDataChunk.cs</SourceClass>** s výslednými entitami ve
  formě <SourceClass>EvitaDB.Client/DataTypes/PaginatedList.cs</SourceClass> nebo
  <SourceClass>EvitaDB.Client/DataTypes/StripList.cs</SourceClass>
- [Dictionary](https://learn.microsoft.com/cs-cz/dotnet/api/system.collections.idictionary) s doplňkovými výsledky indexovanými podle jejich
  typu (`IDictionary<Type,IEvitaResponseExtraResult>`)

Následující příklad ukazuje, jak načíst druhé stránky produktů v kategorii a spočítat statistiky faset.

<SourceCodeTabs setup="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java">

[Příklad načítání](/documentation/user/en/use/api/example/query-example.cs)

</SourceCodeTabs>

Tyto metody už mají určený návratový typ entity, takže ho nemusíte předávat jako druhý argument metody `Query`:

- `QueryEntityReference` vracející <SourceClass>EvitaDB.Client/Models/Data/Structure/EntityReference.cs</SourceClass>
- `QuerySealedEntity` vracející <SourceClass>EvitaDB.Client/Models/Data/ISealedEntity.cs</SourceClass>

#### Líné načítání (obohacení)

Atributy, asociovaná data, ceny a reference můžete načíst samostatně podle primárního klíče entity. Pokud jste
pomocí [entity fetch](../../query/requirements/fetching.md) načetli jen část entity, můžete chybějící data doplnit později.

Pokud chcete chybějící data načíst dodatečně, předejte existující entitu metodě `EnrichEntity`
a uveďte další požadovaná omezení. Entity jsou neměnné, takže metoda vrátí novou instanci.

<SourceCodeTabs setup="evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java">

[Příklad líného načítání](/documentation/user/en/use/api/example/lazy-fetch-example.cs)

</SourceCodeTabs>

U frontendu s architekturou MVC obvykle víte už před vykreslením stránky, jaká data potřebujete. V jiných architekturách
může být pro vývoj jednodušší načíst zprvu jen část entity a další data dočíst podle potřeby. Z hlediska výkonu sice
tento postup není ideální, ale vyhledat entitu podle primárního klíče a doplnit jen chybějící data je výrazně
efektivnější než znovu načíst celou entitu.

<Note type="warning">
Líné načítání zatím plně podporuje jen integrovaná evitaDB. Pokud používáte evitaDB vzdáleně přes
<SourceClass>EvitaDB.Client/EvitaClient.cs</SourceClass>, můžete stále použít metodu `EnrichEntity` na instanci
<SourceClass>EvitaDB.Client/EvitaClientSession.cs</SourceClass>, klient ale znovu načte celou entitu.
Toto chování plánujeme optimalizovat.
</Note>

### Poznámky k cachování

[Cache výsledků vzorců](../../deep-dive/cache.md) je ve výchozím nastavení vypnutá. Pokud ji
[zapnete](../../operate/configure.md#konfigurace-cache), uchovává mezivýsledky výpočtů, které splňují podmínky
pro uložení do cache, a histogramy atributů a cen. Řídí se přitom odhadovaným limitem paměti. Těla entit ani
celé odpovědi na dotazy neukládá, takže nenahrazuje aplikační cache načtených entit.

Pokud používáte <SourceClass>EvitaDB.Client/EvitaClient.cs</SourceClass>, lokální cache může omezit objem přenášených dat a zkrátit odezvu. Kvůli invalidaci cache však musíte nejprve
načíst reference na entity s informací o verzi a pak zvlášť dočíst entity, které v cache chybí. Potřebujete tak
dva síťové požadavky místo jednoho, takže přínos lokální cache může být omezený.

</LS>
<LS to="g">

## Definice dotazů v GraphQL API

Dotaz evitaDB se v GraphQL API zapisuje do dvou částí, které mají každá vlastní syntaxi.

- argumenty polí dotazu
  - určují hlavně filtrování a řazení
  - mohou také obsahovat požadavky, které mění způsob zpracování dotazu a přímo neovlivňují jeho výstup, například `facetGroupsConjunction`
- výstupní pole dotazu
  - určují strukturu odpovědi. GraphQL API z nich automaticky odvodí požadavky pro evitaDB, takže je nemusíte vypisovat ručně

Každý GraphQL dotaz používá některou z těchto forem zápisu. Každá [kolekce entit](/documentation/user/en/use/data-model.md#collection)
má k dispozici následující GraphQL dotazy:

- `getCollectionName`
- `listCollectionName`
- `queryCollectionName`

kde `CollectionName` je název konkrétní [kolekce entit](/documentation/user/en/use/data-model.md#collection), např. `queryProduct` nebo `queryCategory`.

### `get` dotazy

Dotazy `getCollectionName` mají omezené možnosti filtrování, ale můžete si v nich vyžádat podrobné údaje o entitě.
Vrátí jediný objekt entity. Hodí se hlavně při vývoji a seznamování s API, když potřebujete rychle najít entitu
podle unikátního klíče.

<SourceCodeTabs langSpecificTabOnly>

[Příklad GraphQL get dotazu](/documentation/user/en/use/api/example/graphql-get-query-example.graphql)

</SourceCodeTabs>

#### `getEntity` dotaz

Zvláštní varianta dotazu `get` má v názvu pevnou část `entity` a nazývá se `getEntity`. Použijte ji, když
znáte globálně unikátní identifikátor entity, ale nevíte, do které kolekce patří. Dotaz vrátí obecný objekt
s údaji společnými všem kolekcím entit.

<SourceCodeTabs langSpecificTabOnly>

[Příklad GraphQL get entity dotazu](/documentation/user/en/use/api/example/graphql-get-entity-query-example.graphql)

</SourceCodeTabs>

Přes pole `targetEntity` se dostanete ke konkrétnímu objektu entity z kolekce, kterou GraphQL podle identifikátoru najde.
Použijte [inline fragmenty](https://graphql.org/learn/queries/#inline-fragments) a určete, která pole chcete vrátit
pro každý typ entity, který má dotaz podporovat.

<SourceCodeTabs langSpecificTabOnly>

[Příklad GraphQL get entity s target entity](/documentation/user/en/use/api/example/graphql-get-entity-with-target-entity-query-example.graphql)

</SourceCodeTabs>

### `list` dotazy

Dotazy `listCollectionName` podporují v argumentech všechny možnosti filtrování a řazení evitaDB a umějí načíst
podrobné údaje o entitách. Vrátí jednoduchý seznam entit. Hodí se, pokud nepotřebujete doplňkové výsledky ani
pokročilejší stránkování, které nabízí dotaz `queryCollectionName`.

<SourceCodeTabs langSpecificTabOnly>

[Příklad GraphQL list dotazu](/documentation/user/en/use/api/example/graphql-list-query-example.graphql)

</SourceCodeTabs>

#### `listEntity` dotaz

Zvláštní varianta dotazu `list` má v názvu pevnou část `entity` a nazývá se `listEntity`. Oproti dotazu
[`getEntity`](#getentity-dotaz) přijímá více identifikátorů. Použijte ji, když znáte globálně unikátní identifikátory
jedné nebo více entit a nevíte, do kterých kolekcí patří. Dotaz `listEntity` může vrátit entity z různých kolekcí.
Výsledkem je seznam obecných objektů s údaji společnými všem kolekcím entit.

<SourceCodeTabs langSpecificTabOnly>

[Příklad GraphQL list entity dotazu](/documentation/user/en/use/api/example/graphql-list-entity-query-example.graphql)

</SourceCodeTabs>

Přes pole `targetEntity` se dostanete ke konkrétnímu objektu entity z kolekce, kterou GraphQL podle identifikátoru najde.
Použijte [inline fragmenty](https://graphql.org/learn/queries/#inline-fragments) a určete, která pole chcete vrátit
pro každý typ entity, který má dotaz podporovat.

<SourceCodeTabs langSpecificTabOnly>

[Příklad GraphQL list entity s target entity](/documentation/user/en/use/api/example/graphql-list-entity-with-target-entity-query-example.graphql)

</SourceCodeTabs>

### `query` dotazy

Pokud předem neznáte počet entit nebo potřebujete doplňkové výsledky, použijte dotaz `queryCollectionName`.
Podporuje všechny možnosti dotazování evitaDB a jeho odpověď má složitější strukturu než odpovědi ostatních
typů dotazů. V jediném dotazu můžete získat těla entit, metadata stránkování i doplňkové výsledky.

<SourceCodeTabs langSpecificTabOnly>

[Příklad plného GraphQL dotazu](/documentation/user/en/use/api/example/graphql-full-query-example.graphql)

</SourceCodeTabs>

</LS>
<LS to="r">

## Definice dotazů v REST API

REST API nabízí několik endpointů pro načítání entit, které přijímají dotazy evitaQL v různých podobách.
Jejich URL mají následující formát.

- `/rest/catalog-name/entity-collection/get`
- `/rest/catalog-name/entity-collection/list`
- `/rest/catalog-name/entity-collection/query`

kde `catalog-name` je název konkrétního [katalogu](/documentation/user/en/use/data-model.md#catalog) a
`entity-collection` je název konkrétní [kolekce entit](/documentation/user/en/use/data-model.md#collection),
například `/rest/evita/product/get` nebo `/rest/evita/category/query`.

### `get` dotazy

Endpoint `/get` umožňuje zadat základní filtry a požadavky na obsah pomocí parametrů URL. Vrací jediný objekt
entity. Hodí se hlavně při vývoji a seznamování s API, když potřebujete rychle najít entitu podle unikátního klíče.

<SourceCodeTabs langSpecificTabOnly>

[Příklad REST get dotazu](/documentation/user/en/use/api/example/rest-get-query-example.rest)

</SourceCodeTabs>

#### `/entity/get` dotaz

Zvláštní varianta dotazu `get` s pevnou částí `entity` v cestě je `/entity/get`. Použijte ji, když znáte
globálně unikátní identifikátor entity, ale nevíte, do které kolekce patří. Dotaz vrátí objekt, jehož struktura
odpovídá zjištěnému typu entity.

<SourceCodeTabs langSpecificTabOnly>

[Příklad REST get entity dotazu](/documentation/user/en/use/api/example/rest-get-entity-query-example.rest)

</SourceCodeTabs>

### `list` dotazy

Endpoint `/list` podporuje všechny možnosti filtrování a řazení evitaDB. Požadavky na obsah se omezují na těla
entit, takže dostanete jednoduchý seznam. Hodí se, pokud nepotřebujete doplňkové výsledky ani pokročilejší
stránkování, které nabízí endpoint `/query`.

<SourceCodeTabs langSpecificTabOnly>

[Příklad REST list dotazu](/documentation/user/en/use/api/example/rest-list-query-example.rest)

</SourceCodeTabs>

#### `/entity/list` dotaz

Zvláštní varianta dotazu `list` s pevnou částí `entity` v cestě je `/entity/list`. Oproti dotazu
[`/entity/get`](#entityget-dotaz) přijímá více identifikátorů. Použijte ji, když znáte globálně unikátní
identifikátory jedné nebo více entit a nevíte, do kterých kolekcí patří. Dotaz `/entity/list` může vrátit
entity z různých kolekcí. Struktura každého objektu odpovídá typu příslušné entity.

<SourceCodeTabs langSpecificTabOnly>

[Příklad REST list entity dotazu](/documentation/user/en/use/api/example/rest-list-entity-query-example.rest)

</SourceCodeTabs>

### `query` dotazy

Pokud předem neznáte počet entit nebo potřebujete doplňkové výsledky, použijte endpoint `/query`. Podporuje
všechny možnosti dotazování evitaDB a jeho odpověď má složitější strukturu než odpovědi ostatních endpointů.
V jednom dotazu můžete získat těla entit, metadata stránkování i doplňkové výsledky.

<SourceCodeTabs langSpecificTabOnly>

[Příklad plného REST dotazu](/documentation/user/en/use/api/example/rest-full-query-example.rest)

</SourceCodeTabs>

</LS>
