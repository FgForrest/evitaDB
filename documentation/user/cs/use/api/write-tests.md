---
title: Psaní testů
perex: Testy píše každý – i vy. Máme pravdu, že ano?! Psaní testů by mělo být potěšením, a proto se vám snažíme poskytnout podporu, abyste mohli s evitaDB snadno psát rychlé testy. Vaše integrační testy by neměly trvat minuty, ale sekundy.
date: '17.1.2023'
author: Ing. Jan Novotný
proofreading: done
preferredLang: java
translated: 'true'
commit: '22adbd8855fabad88d8f3819feace232a034a427'
---
<LS to="e">
Tento článek neobsahuje ukázky v evitaQL.
</LS>

<LS to="c">
Pro klienta v C# zatím podporu nenabízíme. Chcete
[přispět](https://github.com/FgForrest/evitaDB)?
</LS>

<LS to="j,g,r">

<UsedTerms>
    <h4>Použité pojmy v tomto dokumentu</h4>
	<dl>
		<dt>autowiring</dt>
		<dd>
        Autowiring znamená, že *framework* automaticky předá instanci beanu jako argument metody. Jde o
        [vkládání závislostí](https://en.wikipedia.org/wiki/Dependency_injection). Framework najde
        správnou instanci podle názvu a typu argumentu a předá ji aplikačnímu kódu.
        Aplikační logiku tak můžete oddělit od integrační a výrazně ji zjednodušit.
        </dd>
	</dl>
</UsedTerms>

Pokud chcete využít podporu pro testování aplikací s evitaDB, nejprve do projektu přidejte artefakt
`evita_test_support`:

<CodeTabs>
<CodeTabsBlock>
```Maven
<dependency>
    <groupId>io.evitadb</groupId>
    <artifactId>evita_test_support</artifactId>
    <version>2026.3.0</version>
    <scope>test</scope>
</dependency>
```
</CodeTabsBlock>
<CodeTabsBlock>
```Gradle
implementation 'io.evitadb:evita_test_support:2026.3.0'
```
</CodeTabsBlock>
</CodeTabs>

Podpora pro testování vyžaduje framework [JUnit 5](https://junit.org/junit5/docs/current/user-guide/), pro který jsme ji napsali.

## Testovací třída v JUnit

Nejprve se podívejme, jak může vypadat běžný automatizovaný test, který používá data z evitaDB:

<SourceCodeTabs local>
[Příklad testu v JUnit 5](/documentation/user/en/use/api/example/test-with-empty-dataset-example.java)
</SourceCodeTabs>

To je poměrně dost práce. Inicializaci serveru evitaDB vám usnadní
<SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/extension/EvitaParameterResolver.java</SourceClass>,
který v testu zapojíte pomocí anotace JUnit 5 `@ExtendWith(EvitaParameterResolver.class)`:

<SourceCodeTabs local>
[Alternativní příklad testu](/documentation/user/en/use/api/example/test-with-empty-dataset-alternative.java)
</SourceCodeTabs>

Ukázková třída vytvoří *anonymní instanci* prázdného vestavěného serveru evitaDB a hned po skončení testu ji odstraní.
Pokud chcete instanci serveru evitaDB pojmenovat a používat ji ve více testech, případně ji předem naplnit daty,
definujte v testu inicializační metodu a použijte dvě další anotace
<SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/annotation/DataSet.java</SourceClass>
a <SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/annotation/UseDataSet.java</SourceClass>:

<SourceCodeTabs local>
[Příklad testu s pojmenovanou a naplněnou datovou sadou](/documentation/user/en/use/api/example/test-with-prefilled-dataset.java)
</SourceCodeTabs>

Metoda `setUpData` v příkladu deklaruje inicializaci datové sady
`dataSetWithAFewData` a vytvoří kolekci `Brand` s jedinou entitou, která má atribut `name` s hodnotou `Siemens`.
<SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/extension/EvitaParameterResolver.java</SourceClass>
do metody <Term name="autowiring">automaticky vloží</Term>
objekt <SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaSessionContract.java</SourceClass>,
přes který můžete komunikovat s instancí evitaDB. Další možnosti anotace `@DataSet` popisuje
[přehled anotací](#reference-anotací).

Testovací metoda `exampleTestCaseWithAssertions` si anotací `@UseDataSet` vyžádá datovou sadu
`dataSetWithAFewData`. Stejný
<SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/extension/EvitaParameterResolver.java</SourceClass>
<Term name="autowiring">automaticky vloží</Term> odkaz na další relaci evitaDB, přes kterou se test dotazuje
na data v databázi a ověřuje výsledky.

### Testování webových API

</LS>

<LS to="j">

Podobně můžete testovat s klientem evitaDB pro Javu přes gRPC API. Při nastavení datové sady stačí určit,
že se má spustit webový server gRPC a zpřístupnit požadovaná webová API:

<SourceCodeTabs local>
[Příklad testu webového API](/documentation/user/en/use/api/example/test-with-prefilled-dataset-and-grpc-web-api.java)
</SourceCodeTabs>

Příklad se od předchozího liší hlavně tím, že místo přímého volání metod vestavěného serveru evitaDB používá
<SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/EvitaClient.java</SourceClass>,
který se stejným vestavěným serverem komunikuje přes gRPC po místní síti pomocí HTTP/2. Server
otevře volný port a vygeneruje certifikát <Term location="/documentation/user/en/operate/tls.md" name="certificate authority">certifikační autority</Term>
podepsaný vlastním klíčem. <SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/extension/EvitaParameterResolver.java</SourceClass>
vytvoří instanci
<SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/EvitaClient.java</SourceClass>,
nakonfigurovanou pro komunikaci s tímto gRPC API. Klient si stáhne certifikát
<Term location="/documentation/user/en/operate/tls.md" name="certificate authority">certifikační autority</Term> podepsaný vlastním klíčem
a obecný klientský certifikát, aby prošel [ověřením mTLS](../../operate/tls.md#mtls-s-výchozími-certifikáty-pro-vývoj).
Potom komunikuje s *vestavěnou evitaDB* po síti.

</LS>

<LS to="g">

Podobně můžete testovat přes GraphQL API evitaDB. Při nastavení datové sady stačí určit, že se má spustit
webový server GraphQL a zpřístupnit požadované webové API:

<SourceCodeTabs local>
[Příklad testu webového API](/documentation/user/en/use/api/example/test-with-prefilled-dataset-and-graphql-web-api.java)
</SourceCodeTabs>

Příklad se od předchozího liší hlavně tím, že místo přímého volání metod vestavěného serveru evitaDB používá
zpřístupněné GraphQL API. Komunikace se stejným vestavěným serverem probíhá přes HTTP po místní síti.
Server otevře volný port a vygeneruje certifikát <Term location="/documentation/user/en/operate/tls.md" name="certificate authority">certifikační autority</Term>
podepsaný vlastním klíčem. <SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/extension/EvitaParameterResolver.java</SourceClass>
vytvoří instanci
<SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/tester/GraphQLTester.java</SourceClass>,
nakonfigurovanou pro toto GraphQL API. Tester komunikuje s *vestavěnou evitaDB* po síti.
<SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/tester/GraphQLTester.java</SourceClass>
obaluje knihovnu [REST-assured](https://rest-assured.io/) a nabízí přednastavený tester s nástrojem pro sestavování
požadavků pro naše GraphQL API. Voláním metody `.executeAndThen()` požadavek odešlete a výsledek můžete ověřit
přímo metodami z knihovny [REST-assured](https://github.com/rest-assured/rest-assured/wiki/Usage#verifying-response-data).

</LS>

<LS to="r">

Podobně můžete testovat přes REST API evitaDB. Při nastavení datové sady stačí určit, že se má spustit
webový server pro REST a zpřístupnit požadované webové API:

<SourceCodeTabs local>
[Příklad testu webového API](/documentation/user/en/use/api/example/test-with-prefilled-dataset-and-rest-web-api.java)
</SourceCodeTabs>

Příklad se od předchozího liší hlavně tím, že místo přímého volání metod vestavěného serveru evitaDB používá
zpřístupněné REST API. Komunikace se stejným vestavěným serverem probíhá přes HTTP po místní síti.
Server otevře volný port a vygeneruje certifikát <Term location="/documentation/user/en/operate/tls.md" name="certificate authority">certifikační autority</Term>
podepsaný vlastním klíčem. <SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/extension/EvitaParameterResolver.java</SourceClass>
vytvoří instanci
<SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/tester/RestTester.java</SourceClass>,
nakonfigurovanou pro toto REST API. Tester komunikuje s *vestavěnou evitaDB* po síti.
<SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/tester/RestTester.java</SourceClass>
obaluje knihovnu [REST-assured](https://rest-assured.io/) a nabízí přednastavený tester s nástrojem pro sestavování
požadavků pro naše REST API. Voláním metody `.executeAndThen()` požadavek odešlete a výsledek můžete ověřit
přímo metodami z knihovny [REST-assured](https://github.com/rest-assured/rest-assured/wiki/Usage#verifying-response-data).

</LS>

<LS to="j,g,r">

### Inicializace sdílených datových objektů

V inicializační metodě s anotací `@DataSet` můžete vytvořit další objekty a přidružit je k pojmenované datové sadě.
Tyto objekty pak můžete v libovolném testu <Term name="autowiring">automaticky vkládat</Term> spolu s dalšími objekty evitaDB:

<SourceCodeTabs local>
[Inicializace objektů společnosti](/documentation/user/en/use/api/example/test-company-objects.java)
</SourceCodeTabs>

Inicializační metoda vrací objekt
<SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/extension/DataCarrier.java</SourceClass>.
Jde o obal nad [Map](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Map.html), který uchovává
*název* a *hodnotu* každého sdíleného objektu. Všechny objekty, které metoda vrátí v
<SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/extension/DataCarrier.java</SourceClass>,
lze <Term name="autowiring">automaticky vložit</Term> jako argumenty testovací metody. Framework <Term
name="autowiring">vybírá</Term> objekty nejprve podle názvu a odpovídajícího typu, potom podle kompatibility typů.
Pokud potřebujete předat jen jeden sdílený objekt, můžete ho vrátit z inicializační metody přímo, bez obalu
<SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/extension/DataCarrier.java</SourceClass>.

Testovací metoda přijímá argumenty `SealedEntity brand` a `String expectedBrandName`, které přesně odpovídají
pojmenovaným hodnotám vráceným inicializační metodou.

### Izolace testů

Podpora datových sad umožňuje spouštět více zcela oddělených instancí evitaDB najednou.
Integrační testy tak můžete spouštět paralelně. Podrobnosti najdete v našem
blogovém příspěvku [o bleskově rychlých integračních testech](../../../../blog/en/04-blazing-fast-integration-tests.md).

Každá datová sada má v dočasné složce operačního systému vlastní složku s náhodným názvem.
Při zpřístupnění webového API se server poradí s <SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/PortManager.java</SourceClass>.
Ten webovému serveru evitaDB sdělí, které volné porty může použít pro webová API dané datové sady.
Při odstranění datové sady se porty zavřou a vrátí do
<SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/PortManager.java</SourceClass>.

Po prvním naplnění přepneme všechny datové sady do režimu pouze pro čtení. Testy tak nemohou data omylem
změnit a ovlivnit jiné souběžně běžící testy ani testy, které tutéž sadu použijí později.

Datovou sadu můžete přepnout do režimu pro čtení i zápis. V takovém případě ji doporučujeme označit k odstranění
po skončení testovací metody nebo celé testovací třídy. Všechny relace, které podpora pro testování vytvoří a
<Term name="autowiring">automaticky vloží</Term> do argumentů testovací metody, umožňují čtení i zápis a mají nastavený
[příznak dry-run](write-data.md#relace-pro-suchý-běh-dry-run). Změny v nich tedy neovlivní data mimo danou relaci.
Tento vzor se nazývá
[transaction rollback teardown pattern](http://xunitpatterns.com/Transaction%20Rollback%20Teardown.html)
a už dlouho se používá v
[Spring Framework Tests](https://relentlesscoding.com/posts/automatic-rollback-of-transactions-in-spring-tests/).

## Reference anotací

Ve všech metodách s testovacími anotacemi evitaDB můžete deklarovat následující argumenty. Podpora pro testování
do nich <Term name="autowiring">automaticky vloží</Term> příslušné objekty:

<dl>
    <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaContract.java</SourceClass></dt>
    <dd>Odkaz na aktivní instanci vestavěné evitaDB.</dd>
    <dt>`String` catalogName</dt>
    <dd>Název počátečního katalogu uvnitř instance evitaDB.</dd>
    <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaSessionContract.java</SourceClass></dt>
    <dd>
        Odkaz na otevřenou relaci evitaDB pro čtení i zápis. V testovací metodě s anotací `@UseDataSet`
        má relace příznak [dry-run](write-data.md#relace-pro-suchý-běh-dry-run).
        Do metod pro inicializaci nebo úklid framework <Term name="autowiring">vkládá</Term> běžné relace pro čtení i zápis.
    </dd>
    <dt><SourceClass>evita_server/src/main/java/io/evitadb/server/EvitaServer.java</SourceClass></dt>
    <dd>Odkaz na aktivní instanci „webového“ serveru evitaDB.</dd>
</dl>

V metodách s anotací `@UseDataSet` nebo `@OnDataSetTearDown` (mimo inicializační metodu) můžete také použít
kterýkoli ze [sdílených objektů](#inicializace-sdílených-datových-objektů), které vytvoří a vrátí
metoda s anotací `@DataSet`.

### @DataSet

Anotaci použijte na pomocné metodě, která pro testy připravuje novou instanci evitaDB s ukázkovou datovou sadou.
Je obdobou anotace `@BeforeEach` v JUnit.

<dl>
    <dt>`value`</dt>
    <dd>Definuje název datové sady.</dd>
    <dt>`catalogName`</dt>
    <dd>
        <p>**Výchozí:** `testCatalog`</p>
        <p>Určuje název prvního katalogu v nové instanci evitaDB.</p>
    </dd>
    <dt>`expectedCatalogState`</dt>
    <dd>
        <p>**Výchozí:** `ALIVE`</p>
        <p>Určuje stav počátečního katalogu. Ve výchozím nastavení se katalog po přípravě datové sady
        přepne do transakčního režimu. Můžete v něm pak otevřít více relací a přistupovat k jeho obsahu
        souběžně z více testů.</p>
    </dd>
    <dt>`openWebApi`</dt>
    <dd>
        <p>**Výchozí:** `none`</p>
        <p>Určuje sadu webových API, která se mají pro tuto datovou sadu otevřít. Platné hodnoty jsou:</p>
        <ul>
            <li>`gRPC` (`GrpcProvider.CODE`) – pro gRPC webové API (vyžaduje systémové API)</li>
            <li>`system` (`SystemProvider.CODE`) – systémové API poskytující přístup k certifikátům</li>
            <li>`rest` (`RestProvider.CODE`) – pro REST webové API</li>
            <li>`graphQL` (`GraphQLProvider.CODE`) – pro GraphQL webové API</li>
        </ul>
    </dd>
    <dt>`readOnly`</dt>
    <dd>
        <p>**Výchozí:** `true`</p>
        <p>Po dokončení inicializační metody přepne datovou sadu do režimu pouze pro čtení a chrání ji tak
        před zápisem. Pokud do datové sady potřebujete zapisovat z jednotkových testů, nejspíš ji budete chtít
        vyhradit jednomu testu nebo ji sdílet jen s vybranými testy (obvykle ve stejné testovací třídě).</p>
	    <p>Pokud ochranu readOnly vypnete, pravděpodobně budete chtít nastavit atribut
        `destroyAfterClass` nebo `destroyAfterTest` na `true`.</p>
	    <p>Proto je `readOnly` ve výchozím nastavení `true`. Než tuto ochranu vypnete, zvažte,
        které testy datovou sadu sdílejí.</p>
    </dd>
    <dt>`destroyAfterClass`</dt>
    <dd>
        <p>**Výchozí:** `false`</p>
        <p>Při hodnotě true se instance serveru evitaDB zavře a smaže po dokončení všech testovacích metod
        ve třídě, ve které je deklarovaná anotace `@DataSet`.</p>
        <p>Ve výchozím nastavení zůstává datová sada aktivní, aby ji mohly znovu použít jiné testovací třídy.
        Pro jednu datovou sadu proto nepoužívejte různé inicializační metody. Doporučujeme jednu abstraktní třídu
        s jedinou inicializační metodou. Testy pak mohou z této třídy dědit a používat stejnou datovou sadu.</p>
        <p>Pokud máte různé implementace inicializační metody pro tutéž datovou sadu, nelze zaručit, kterou
        framework zavolá jako první a kterou přeskočí, protože už sada existuje.</p>
    </dd>
</dl>

### @UseDataSet

Anotaci použijte na metodě s anotací `@Test` nebo na jejím parametru. Přiřazuje k metodě nebo parametru datovou sadu,
kterou inicializovala metoda s anotací [`@DataSet`](#dataset).

<dl>
    <dt>`value`</dt>
    <dd>Definuje název datové sady, která se má použít.</dd>
    <dt>`destroyAfterTest`</dt>
    <dd>
        <p>**Výchozí:** `false`</p>
        <p>Při hodnotě true se instance serveru evitaDB zavře a smaže po dokončení této testovací metody.</p>
        <p>Obvykle je lepší sdílet datovou sadu mezi více testovacími metodami. Pokud ji však test zápisem
        výrazně změní, nechte ji odstranit a systém připraví novou.</p>
    </dd>
</dl>

</LS>

<LS to="j">

Vedle běžných [automaticky vkládaných argumentů](#reference-anotací) můžete nechat vložit také
<SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/EvitaClient.java</SourceClass>
do kteréhokoli z deklarovaných argumentů. Klient naváže spojení přes gRPC s webovým API serveru
<SourceClass>evita_server/src/main/java/io/evitadb/server/EvitaServer.java</SourceClass> a můžete začít komunikovat
se serverem po síti, i když běží místně jako vestavěná databáze.

</LS>

<LS to="g">

Vedle běžných [automaticky vkládaných argumentů](#reference-anotací) můžete nechat vložit také
<SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/tester/GraphQLTester.java</SourceClass>
do kteréhokoli z deklarovaných argumentů. Tester se připojí ke GraphQL API serveru
<SourceClass>evita_server/src/main/java/io/evitadb/server/EvitaServer.java</SourceClass> a můžete začít komunikovat
se serverem po síti, i když běží místně jako vestavěná databáze.

</LS>

<LS to="r">

Vedle běžných [automaticky vkládaných argumentů](#reference-anotací) můžete nechat vložit také
<SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/tester/RestTester.java</SourceClass>
do kteréhokoli z deklarovaných argumentů. Tester se připojí k REST API serveru
<SourceClass>evita_server/src/main/java/io/evitadb/server/EvitaServer.java</SourceClass> a můžete začít komunikovat
se serverem po síti, i když běží místně jako vestavěná databáze.

</LS>

<LS to="j,g,r">

### @OnDataSetTearDown

Anotaci použijte na pomocné metodě. Framework ji zavolá těsně před uzavřením a odstraněním pojmenované datové sady.
Je obdobou anotace `@AfterEach` v JUnit. Obvykle ji nepotřebujete, protože prostředky evitaDB uvolňujeme
automaticky. Voláme také metodu `close` u všech [sdílených objektů](#inicializace-sdílených-datových-objektů),
které implementují rozhraní Javy `AutoCloseable`. Tuto anotaci využijete, pokud sdílené objekty vyžadují
vlastní postup úklidu.

<dl>
    <dt>`value`</dt>
    <dd>Definuje název příslušné datové sady.</dd>
</dl>

</LS>