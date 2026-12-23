---
title: Psaní testů
perex: Testy píše každý – i vy. Máme pravdu, že ano?! Psaní testů by mělo být potěšením, a proto se vám snažíme poskytnout podporu, abyste mohli s evitaDB snadno psát rychlé testy. Vaše integrační testy by neměly trvat minuty, ale sekundy.
date: '17.1.2023'
author: Ing. Jan Novotný
proofreading: done
preferredLang: java
translated: 'true'
commit: '9fce2ef90e45132cf96c17ec225a1ae3361ed266'
---
<LS to="e">
Výběr jazyka evitaQL pro tento článek nedává smysl.
</LS>

<LS to="c">
Bohužel zatím nemáme podporu napsanou pro C# klienta. Chcete
[přispět](https://github.com/FgForrest/evitaDB)?
</LS>

<LS to="j,g,r">

<UsedTerms>
    <h4>Použité pojmy v tomto dokumentu</h4>
	<dl>
		<dt>autowiring</dt>
		<dd>
        Autowiring je proces vložení instance beanu do zadaného argumentu metody. Tento
        mechanismus je známý jako [dependency injection pattern](https://en.wikipedia.org/wiki/Dependency_injection)
        a umožňuje *frameworku* vyřešit správnou instanci pro argument daného jména a typu a
        automaticky ji poskytnout aplikačnímu kódu. Tento proces umožňuje oddělit aplikační logiku
        od integrační logiky a výrazně ji zjednodušuje.
        </dd>
	</dl>
</UsedTerms>

Abyste mohli využít naši podporu pro testování aplikací s evitaDB, musíte nejprve importovat artefakt
`evita_test_support` do svého projektu:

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

Naše podpora pro testování vyžaduje a je napsána pro testovací framework [JUnit 5](https://junit.org/junit5/docs/current/user-guide/).

## JUnit testovací třída

Nejprve se podívejme, jak by mohl vypadat běžně psaný automatizovaný test, který používá data v evitaDB:

<SourceCodeTabs local>
[Příklad JUnit5 testu](/documentation/user/en/use/api/example/test-with-empty-dataset-example.java)
</SourceCodeTabs>

To je poměrně dost práce. Proto poskytujeme lepší podporu pro inicializaci serveru evitaDB pomocí
<SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/extension/EvitaParameterResolver.java</SourceClass>,
který lze integrovat do vašeho testu pomocí JUnit 5 anotace `@ExtendWith(EvitaParameterResolver.class)`:

<SourceCodeTabs local>
[Alternativní příklad testu](/documentation/user/en/use/api/example/test-with-empty-dataset-alternative.java)
</SourceCodeTabs>

Tato ukázková třída vytvoří *anonymní instanci* prázdného embedded evitaDB serveru a ihned ji zničí po dokončení testu.
Pokud chcete instanci serveru evitaDB pojmenovat a použít ji ve více testech (a případně s nějakým počátečním datovým
fixturou), musíte ve svém testu definovat novou inicializační funkci a použít dvě nové anotace
<SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/annotation/DataSet.java</SourceClass>
a <SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/annotation/UseDataSet.java</SourceClass>:

<SourceCodeTabs local>
[Příklad testu s pojmenovanou a naplněnou datovou sadou](/documentation/user/en/use/api/example/test-with-prefilled-dataset.java)
</SourceCodeTabs>

Jak můžete vidět v příkladu, metoda `setUpData` deklaruje, že inicializuje datovou sadu pojmenovanou
`dataSetWithAFewData`, vytvoří novou kolekci `Brand` s jedinou entitou obsahující atribut `name` s hodnotou `Siemens`.
<SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/extension/EvitaParameterResolver.java</SourceClass>
automaticky <Term name="autowiring">autowireuje</Term>
objekt <SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaSessionContract.java</SourceClass>,
který umožňuje komunikaci s instancí evitaDB (viz [reference](#reference-anotací) pro další možnosti
anotace `@DataSet`).

Navíc zde existuje testovací metoda `exampleTestCaseWithAssertions`, která deklaruje, že používá datovou sadu
pojmenovanou `dataSetWithAFewData` pomocí anotace `@UseDataSet`. Stejný
<SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/extension/EvitaParameterResolver.java</SourceClass>
automaticky <Term name="autowiring">autowireuje</Term> odkaz na další objekt session evitaDB, který je použit v
implementaci testovací metody pro dotazování a ověřování výsledků dat v databázi.

### Testování webových API

</LS>

<LS to="j">

Podobný přístup je možný s Java klientem evitaDB přes gRPC API. Při nastavování vaší datové sady stačí deklarovat, že
chcete také inicializovat gRPC web server a otevřít požadovanou sadu webových API:

<SourceCodeTabs local>
[Příklad testu webového API](/documentation/user/en/use/api/example/test-with-prefilled-dataset-and-grpc-web-api.java)
</SourceCodeTabs>

Příklad je totožný s předchozím, s jediným významným rozdílem – místo komunikace s embedded evitaDB serverem pomocí
přímých volání metod používá
<SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/EvitaClient.java</SourceClass>,
který komunikuje se stejným embedded evitaDB serverem pomocí gRPC protokolu přes HTTP/2 a lokální síť. Server
otevře volný port, vygeneruje self-signed <Term location="/documentation/user/en/operate/tls.md">certifikační autoritu</Term>
certifikát. <SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/extension/EvitaParameterResolver.java</SourceClass>
vytvoří instanci
<SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/EvitaClient.java</SourceClass>,
která je správně nakonfigurována pro komunikaci s tímto gRPC API, klient stáhne self-signed
<Term location="/documentation/user/en/operate/tls.md">certifikační autoritu</Term> certifikát a obecný klientský
certifikát pro splnění [mTLS ověření](../../operate/tls.md#výchozí-chování-mtls-nebezpečné) a
komunikuje s *embedded evitaDB* po síti.

</LS>

<LS to="g">

Podobný přístup je možný s GraphQL API evitaDB. Při nastavování vaší datové sady stačí deklarovat, že
chcete také inicializovat GraphQL web server a otevřít požadované webové API:

<SourceCodeTabs local>
[Příklad testu webového API](/documentation/user/en/use/api/example/test-with-prefilled-dataset-and-graphql-web-api.java)
</SourceCodeTabs>

Příklad je podobný předchozímu, s jediným významným rozdílem – místo komunikace s embedded evitaDB serverem pomocí
přímých volání metod používá vystavené GraphQL API,
které komunikuje se stejným embedded evitaDB serverem pomocí GraphQL protokolu přes HTTP a lokální síť. Server
otevře volný port a vygeneruje self-signed <Term location="/documentation/user/en/operate/tls.md">certifikační autoritu</Term>
certifikát. <SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/extension/EvitaParameterResolver.java</SourceClass>
vytvoří instanci
<SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/tester/GraphQLTester.java</SourceClass>,
která je správně nakonfigurována pro komunikaci s tímto GraphQL API a
komunikuje s *embedded evitaDB* po síti.
<SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/tester/GraphQLTester.java</SourceClass> je v podstatě
jen wrapper kolem knihovny [REST-assured](https://rest-assured.io/), který poskytuje přednastavený tester se stavitelem
požadavků specifickým pro naše GraphQL API. Po zavolání metody `.executeAndThen()` je požadavek odeslán
a můžete použít asserční metody přímo z knihovny [REST-assured](https://github.com/rest-assured/rest-assured/wiki/Usage#verifying-response-data).

</LS>

<LS to="r">

Podobný přístup je možný s REST API evitaDB. Při nastavování vaší datové sady stačí deklarovat, že
chcete také inicializovat REST web server a otevřít požadované webové API:

<SourceCodeTabs local>
[Příklad testu webového API](/documentation/user/en/use/api/example/test-with-prefilled-dataset-and-rest-web-api.java)
</SourceCodeTabs>

Příklad je podobný předchozímu, s jediným významným rozdílem – místo komunikace s embedded evitaDB serverem pomocí
přímých volání metod používá vystavené REST API,
které komunikuje se stejným embedded evitaDB serverem pomocí REST protokolu přes HTTP a lokální síť. Server
otevře volný port a vygeneruje self-signed <Term location="/documentation/user/en/operate/tls.md">certifikační autoritu</Term>
certifikát. <SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/extension/EvitaParameterResolver.java</SourceClass>
vytvoří instanci
<SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/tester/RestTester.java</SourceClass>,
která je správně nakonfigurována pro komunikaci s tímto REST API a
komunikuje s *embedded evitaDB* po síti.
<SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/tester/RestTester.java</SourceClass> je v podstatě
jen wrapper kolem knihovny [REST-assured](https://rest-assured.io/), který poskytuje přednastavený tester se stavitelem
požadavků specifickým pro naše REST API. Po zavolání metody `.executeAndThen()` je požadavek odeslán
a můžete použít asserční metody přímo z knihovny [REST-assured](https://github.com/rest-assured/rest-assured/wiki/Usage#verifying-response-data).

</LS>

<LS to="j,g,r">

### Inicializace sdílených datových objektů

V inicializační metodě označené anotací `@DataSet` můžete vytvořit sadu dalších objektů, které budou
spojeny s testovací datovou sadou daného jména a budou dostupné pro <Term>automatické zapojování</Term> v jakémkoli vašem
testu spolu s dalšími objekty souvisejícími s evitaDB. Podívejme se na následující příklad:

<SourceCodeTabs local>
[Inicializace objektů společnosti](/documentation/user/en/use/api/example/test-company-objects.java)
</SourceCodeTabs>

V počáteční metodě vracíme speciální
<SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/extension/DataCarrier.java</SourceClass>. Jedná se
o wrapper kolem [Map](https://docs.oracle.com/en/java/javase/17/docs/api/java.base/java/util/Map.html), který nese
sdílený objekt *jméno* a *hodnotu*. Všechny takové objekty, které jsou vráceny v
<SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/extension/DataCarrier.java</SourceClass>, budou
dostupné pro <Term>automatické zapojování</Term> v vstupních argumentech testovací metody. Argumenty jsou <Term
name="autowiring">autowireovány</Term> primárně podle jména (a odpovídajícího typu), sekundárně podle kompatibility typu.
Pokud potřebujete propagovat pouze jeden sdílený objekt, může být vrácen přímo jako návratová hodnota
inicializační metody bez zabalení do
<SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/extension/DataCarrier.java</SourceClass>.

Můžete vidět, že v testovací metodě přijímáme argumenty `SealedEntity brand` a `String expectedBrandName`, které
přesně odpovídají pojmenovaným hodnotám poskytnutým v datovém nosiči inicializační metody.

### Izolace testů

Podpora datových sad umožňuje spouštět více izolovaných instancí evitaDB najednou – zcela izolovaných od sebe navzájem.
Tato skutečnost vám umožňuje spouštět integrační testy paralelně. O této technice si můžete přečíst více v našem
blogovém příspěvku [o bleskově rychlých integračních testech](../../../../blog/en/04-blazing-fast-integration-tests.md).

Každá datová sada je uložena ve složce s náhodně vygenerovaným názvem v dočasné složce OS. Když datová sada otevře webové API,
otevřené porty jsou konzultovány s <SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/PortManager.java</SourceClass>.
Ten poskytuje webovému serveru evitaDB informace o volných portech, které lze použít pro webová API této datové sady.
Když je datová sada zničena, porty jsou uzavřeny a vráceny zpět do
<SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/PortManager.java</SourceClass>.

Všechny datové sady jsou po počátečním naplnění přepnuty do režimu pouze pro čtení, takže data nemohou být
nechtěně změněna v implementacích testů a způsobit problémy v různých testech běžících současně
nebo při opětovném použití stejné datové sady později.

Datovou sadu můžete přepnout do režimu pro čtení i zápis, ale doporučujeme si být této skutečnosti vědomi a označit datovou sadu,
aby byla zničena po dokončení testovací metody nebo celé testovací třídy. Všechny objekty session evita, které jsou vytvořeny a
<Term>autowirovány</Term> v argumentech testovací metody, jsou vytvořeny jako sessiony pro čtení i zápis s
[příznakem dry-run](write-data.md#relace-pro-suchý-běh-dry-run). To znamená, že nikdy neovlivní data v datové sadě
mimo rozsah této konkrétní session. Tento vzor se nazývá
[transaction rollback teardown pattern](http://xunitpatterns.com/Transaction%20Rollback%20Teardown.html)
a je úspěšně používán již dlouhou dobu v
[Spring Framework Tests](https://relentlesscoding.com/posts/automatic-rollback-of-transactions-in-spring-tests/).

## Reference anotací

Všechny metody anotované testovacími anotacemi evitaDB mohou deklarovat následující argumenty, které budou
naší testovací podporou <Term>autowirovány</Term>:

<dl>
    <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaContract.java</SourceClass></dt>
    <dd>Odkaz na aktivní instanci embedded evitaDB.</dd>
    <dt>`String` catalogName</dt>
    <dd>Název počátečního katalogu uvnitř instance evitaDB.</dd>
    <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaSessionContract.java</SourceClass></dt>
    <dd>
        Odkaz na otevřenou evitaDB session pro čtení i zápis. Session je označena jako
        [dry-run](write-data.md#relace-pro-suchý-běh-dry-run), pokud je použita v testovací metodě anotované anotací `@UseDataSet`.
        Sessiony <Term name="autowiring">autowirované</Term> do init nebo teardown metod jsou čistě pro čtení i zápis.
    </dd>
    <dt><SourceClass>evita_server/src/main/java/io/evitadb/server/EvitaServer.java</SourceClass></dt>
    <dd>Odkaz na aktivní instanci "webového" serveru evitaDB.</dd>
</dl>

V metodách anotovaných `@UseDataSet` nebo `@OnDataSetTearDown` (jiných než inicializační metoda) můžete také použít
libovolné z [sdílených objektů](#inicializace-sdílených-datových-objektů) inicializovaných a vrácených metodou anotovanou
anotací `@DataSet`.

### @DataSet

Anotace se očekává na netestovací metodě, která připravuje novou instanci evitaDB se vzorovou datovou sadou
pro použití v testech. Je analogická metodě JUnit `@BeforeEach`.

<dl>
    <dt>`value`</dt>
    <dd>Definuje název datové sady.</dd>
    <dt>`catalogName`</dt>
    <dd>
        <p>**Výchozí:** `testCatalog`</p>
        <p>Definuje název katalogu pro počáteční katalog vytvořený v nové instanci evitaDB.</p>
    </dd>
    <dt>`expectedCatalogState`</dt>
    <dd>
        <p>**Výchozí:** `ALIVE`</p>
        <p>Definuje stav počátečního katalogu. Ve výchozím nastavení je po nastavení počáteční datové sady katalog
        přepnut do transakčního režimu, aby bylo možné otevřít více session v tomto katalogu (více testů může
        přistupovat k obsahu tohoto katalogu paralelně).</p>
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
        <p>Označuje záznam jako pouze pro čtení po dokončení inicializační metody. Jde o bezpečnostní zámek. Pokud
        potřebujete zapisovat do datové sady z unit testovacích metod, pravděpodobně ji nechcete sdílet s jinými testy,
        nebo pouze s kontrolovanou podmnožinou (obvykle ve stejné testovací třídě).</p>
	    <p>Pokud deaktivujete bezpečnostní zámek readOnly, měli byste pravděpodobně nastavit atributy
        `destroyAfterClass` nebo `destroyAfterTest` na `true`.</p>
	    <p>Proto je `readOnly` ve výchozím nastavení `true`, chceme, abyste o tom přemýšleli, než tento
        bezpečnostní zámek vypnete.</p>
    </dd>
    <dt>`destroyAfterClass`</dt>
    <dd>
        <p>**Výchozí:** `false`</p>
        <p>Pokud je nastaveno na true, instance serveru evitaDB bude uzavřena a smazána po dokončení všech testovacích
        metod testovací třídy, ve které je deklarována anotace `@DataSet`.</p>
        <p>Ve výchozím nastavení zůstává datová sada aktivní, aby ji mohly znovu použít jiné testovací třídy. Ujistěte
        se prosím, že neexistuje více (odlišných) verzí inicializačních metod datové sady, které by ji inicializovaly
        různě. Doporučený přístup je mít jednu abstraktní třídu s jednou implementací setup metody a více testů,
        které z ní dědí a používají stejnou datovou sadu.</p>
        <p>Pokud máte různé implementace inicializační metody záznamu, není zaručeno, která verze bude zavolána jako
        první a která bude přeskočena (kvůli existenci již inicializovaného záznamu).</p>
    </dd>
</dl>

### @UseDataSet

Anotace se očekává na metodě `@Test` nebo na argumentu této metody. Spojuje argument/metodu s datovou sadou
inicializovanou metodou [`@DataSet`](#dataset).

<dl>
    <dt>`value`</dt>
    <dd>Definuje název datové sady, která se má použít.</dd>
    <dt>`destroyAfterTest`</dt>
    <dd>
        <p>**Výchozí:** `false`</p>
        <p>Pokud je nastaveno na true, instance serveru evitaDB bude uzavřena a smazána po dokončení této testovací metody.</p>
        <p>Je lepší sdílet jednu datovou sadu mezi více testovacími metodami, ale pokud víte, že zápis do ní
        v rámci testovací metody ji výrazně poškodí, je lepší ji úplně zahodit a nechat systém připravit novou.</p>
    </dd>
</dl>

</LS>

<LS to="j">

Kromě standardních [autowirovaných argumentů](#reference-anotací) můžete také injektovat
<SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/EvitaClient.java</SourceClass>
do libovolného z definovaných argumentů. Klient otevře gRPC spojení na webové API
<SourceClass>evita_server/src/main/java/io/evitadb/server/EvitaServer.java</SourceClass> a můžete začít komunikovat
se serverem po síti, i když server běží lokálně jako embedded databáze.

</LS>

<LS to="g">

Kromě standardních [autowirovaných argumentů](#reference-anotací) můžete také injektovat
<SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/tester/GraphQLTester.java</SourceClass>
do libovolného z definovaných argumentů. Tester otevře GraphQL spojení na webové API
<SourceClass>evita_server/src/main/java/io/evitadb/server/EvitaServer.java</SourceClass> a můžete začít komunikovat
se serverem po síti, i když server běží lokálně jako embedded databáze.

</LS>

<LS to="r">

Kromě standardních [autowirovaných argumentů](#reference-anotací) můžete také injektovat
<SourceClass>evita_test/evita_test_support/src/main/java/io/evitadb/test/tester/RestTester.java</SourceClass>
do libovolného z definovaných argumentů. Tester otevře REST spojení na webové API
<SourceClass>evita_server/src/main/java/io/evitadb/server/EvitaServer.java</SourceClass> a můžete začít komunikovat
se serverem po síti, i když server běží lokálně jako embedded databáze.

</LS>

<LS to="j,g,r">

### @OnDataSetTearDown

Anotace se očekává na netestovací metodě. Metoda je volána frameworkem těsně před tím, než je datová sada
daného jména uzavřena a zničena. Je analogická metodě JUnit `@AfterEach`. Obvykle není potřeba nic dělat, protože se
staráme o správné uzavření všech věcí souvisejících s evitaDB. Také voláme metodu `close`
na všech [sdílených objektech](#inicializace-sdílených-datových-objektů), které implementují Java rozhraní `AutoCloseable`. Někdy však
můžete potřebovat speciální úklidový postup pro vaše sdílené objekty a v takovém případě tuto destroy callback podporu oceníte.

<dl>
    <dt>`value`</dt>
    <dd>Definuje název příslušné datové sady.</dd>
</dl>

</LS>