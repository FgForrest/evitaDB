---
title: Java
perex: Java API je nativní rozhraní pro komunikaci s evitaDB. Umožňuje spouštět evitaDB jako embedded databázi nebo se připojit k vzdálenému databázovému serveru. Je navrženo tak, aby sdílelo společná rozhraní pro oba scénáře, což vám umožňuje přepínat mezi embedded a vzdáleným režimem bez nutnosti měnit váš kód. To je obzvláště užitečné během vývoje nebo jednotkového testování, kdy můžete použít embedded databázi a v produkci přejít na vzdálenou databázi.
date: '26.10.2023'
author: Ing. Jan Novotný
preferredLang: java
translated: 'true'
commit: '3b6de27811ac4cc0aa31d8a684c1674888a7efdd'
---
<LS to="e,c,g,r">
Tato kapitola popisuje Java driver pro evitaDB a nedává smysl pro jiné jazyky. Pokud vás zajímají detaily implementace Java driveru, změňte prosím preferovaný jazyk v pravém horním rohu.
</LS>
<LS to="j">
Spuštění evitaDB v embedded režimu je podrobně popsáno v kapitole [Spuštění evitaDB](../../get-started/run-evitadb.md?lang=java).
Připojení ke vzdálené instanci databáze je popsáno v kapitole [Připojení ke vzdálené databázi](../../get-started/query-our-dataset.md?lang=java).
Totéž platí pro [query API](../api/query-data.md?lang=java) a [write API](../api/write-data.md?lang=java).
Žádné z těchto témat tedy zde nebudou pokryta.

## Java remote client

Pro použití Java remote clienta stačí přidat následující závislost do vašeho projektu:

<CodeTabs>
<CodeTabsBlock>
```Maven
<dependency>
    <groupId>io.evitadb</groupId>
    <artifactId>evita_java_driver</artifactId>
    <version>2026.3.0</version>
</dependency>
```
</CodeTabsBlock>
<CodeTabsBlock>
```Gradle
implementation 'io.evitadb:evita_java_driver:2026.3.0'
```
</CodeTabsBlock>
</CodeTabs>

<Note type="info">
Driver je zkompilován pro Java 17 a běží na Java 17 nebo novější. Server evitaDB vyžaduje Java 21,
ale klientská aplikace nemusí běžet na stejné verzi Javy jako server.
</Note>

Java remote client je postaven nad [gRPC API](grpc.md). <SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/EvitaClient.java</SourceClass>
je thread-safe a v aplikaci se očekává použití pouze jedné instance. Klient interně spravuje
pool gRPC spojení pro paralelní komunikaci se serverem.

<Note type="info">
Instance klienta je vytvořena bez ohledu na to, zda je server dostupný. Pro ověření, že je server dosažitelný, je potřeba zavolat na něm nějakou metodu. Obvyklý scénář je [otevření nové session](../../get-started/create-first-database.md?lang=java#otevřete-relaci-ke-katalogu-a-vložte-svou-první-entitu) do existujícího <Term location="/documentation/user/en/index.md">katalogu</Term>.
</Note>

<Note type="warning">
<SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/EvitaClient.java</SourceClass>
udržuje pool otevřených zdrojů a měl by být ukončen metodou `close()`, když jej přestanete používat.
</Note>

### Slaďte verze pomocí BOM

Importujte `evita_bom`, abyste udrželi všechny své závislosti na evitaDB v jedné verzi. BOM spravuje pouze artefakty evitaDB; vaše aplikace si volí verze knihoven třetích stran sama.

<CodeTabs>
<CodeTabsBlock>
```Maven
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>io.evitadb</groupId>
            <artifactId>evita_bom</artifactId>
            <version>2026.3.0</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>
<dependencies>
    <dependency>
        <groupId>io.evitadb</groupId>
        <artifactId>evita_java_driver</artifactId>
    </dependency>
</dependencies>
```
</CodeTabsBlock>
<CodeTabsBlock>
```Gradle
implementation platform('io.evitadb:evita_bom:2026.3.0')
implementation 'io.evitadb:evita_java_driver'
```
</CodeTabsBlock>
</CodeTabs>

### Shaded driver

Pokud má vaše aplikace konflikty závislostí s gRPC, Armeria, Netty, Jackson nebo Guava, sestavte
`evita_java_driver_all_in_one` jar podle
[receptu na shaded driver](https://github.com/FgForrest/evitaDB/tree/dev/recipes/evita_java_driver_all_in_one).
Jinak záviste přímo na `evita_java_driver`.

Zkopírujte adresář s receptem a spusťte v něm následující příkaz, kde `<evitaDB version>` nahraďte vydanou verzí `evita_java_driver`:

```shell
mvn -Drevision=<evitaDB version> install
```

Recept vyžaduje JDK 17 nebo novější pro build i běh. Pro nasazení jar souboru do vlastního repozitáře nastavte
repozitář v POM receptu a použijte místo `install` příkaz `deploy`.

### Konfigurace

Minimální konfigurace vyžaduje pouze host a port serveru:

```java
final EvitaClient evita = new EvitaClient(
	EvitaClientConfiguration.builder()
		.host("localhost")
		.port(5555)
		.build()
);
```

Pokročilejší příklad s TLS a nastavením timeoutů využívá ploché nastavení spojení v kombinaci se skupinovými volbami TLS a timeoutů:

```java
final EvitaClient evita = new EvitaClient(
	EvitaClientConfiguration.builder()
		.host("server.example.com")
		.port(5555)
		.tls(
			ClientTlsOptions.builder()
				.useGeneratedCertificate(false)
				.serverCertificatePath(Path.of("/certs/server.crt"))
				.build()
		)
		.timeouts(
			ClientTimeoutOptions.builder()
				.timeout(10, TimeUnit.SECONDS)
				.streamingTimeout(30, TimeUnit.MINUTES)
				.build()
		)
		.retry(true)
		.build()
);
```

Kompletní konfigurace je dostupná v
<SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/config/EvitaClientConfiguration.java</SourceClass>.
Následující sekce popisují všechny dostupné možnosti uspořádané podle skupin konfigurace.

#### Možnosti spojení

Nastavení spojení se konfiguruje přes
<SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/config/ClientConnectionOptions.java</SourceClass>:

<dl>
    <dt>clientId</dt>
    <dd>
        <p>**Výchozí: `gRPC client at hostname`**</p>
        <p>
          Tato vlastnost umožňuje odlišit požadavky tohoto konkrétního klienta od požadavků jiných klientů.
          Tato informace může být použita v logu nebo při [troubleshootingu](../api/troubleshoot.md).
        </p>
    </dd>
    <dt>host</dt>
    <dd>
        <p>**Výchozí: `localhost`**</p>
        <p>Identifikace serveru, na kterém běží evitaDB. Může to být název hostitele nebo IP adresa.</p>
    </dd>
    <dt>port</dt>
    <dd>
        <p>**Výchozí: `5555`**</p>
        <p>Identifikace portu serveru, na kterém běží evitaDB.</p>
    </dd>
    <dt>systemApiPort</dt>
    <dd>
        <p>**Výchozí: `5555`**</p>
        <p>Identifikace portu serveru, na kterém běží system API evitaDB. System API se používá pro
        automatické nastavení klientského certifikátu pro mTLS nebo stažení self-signed certifikátu serveru.
        Viz [Konfigurace a principy TLS](../../operate/tls.md). System API není potřeba, pokud server používá
        důvěryhodný certifikát a mTLS je vypnuté, nebo pokud je privátní/veřejný klíč serveru/klienta distribuován
        "ručně" s klientem.</p>
    </dd>
    <dt>pingIntervalMillis</dt>
    <dd>
        <p>**Výchozí: `30000` (30 s)**</p>
        <p>Interval keep-alive PING pro HTTP/2 v milisekundách. Pokud spojení nevidí žádný provoz po tuto dobu,
        klient odešle PING; pokud protistrana neodpoví ve stejném intervalu, spojení se uzavře. Interval je tedy
        *stall budget* — musí bezpečně převyšovat nejhorší tolerovatelnou GC / CPU pauzu, neslouží jako frekvence sondování,
        jinak může být pomalý, ale živý požadavek ukončen během přenosu; proto je interval 30 s a ne mnohem kratší.
        Nastavte `0` pro úplné vypnutí pingu (pak je spojení ukončeno pouze `idleTimeoutMillis`); jakákoli jiná hodnota musí
        být alespoň `1000` ms. Ping musí být také přísně menší než `idleTimeoutMillis`, jinak jej podkladový HTTP klient
        tiše vypne — výchozí dvojice (`30000` ping, `300000` idle) toto splňuje a klient loguje varování, pokud vlastní
        dvojice toto nedodrží. Dále musí být menší než *serverový* `idleTimeoutInMillis` (viz [API konfigurace](../../operate/configure.md#konfigurace-api), výchozí 60 s),
        jinak server spojení ukončí dříve, než naplánovaný ping stihne proběhnout — výchozí hodnota serveru je zvolena
        právě s ohledem na tento 30 s klientský výchozí interval.</p>
    </dd>
    <dt>idleTimeoutMillis</dt>
    <dd>
        <p>**Výchozí: `300000` (300 s)**</p>
        <p>Jak dlouho může spojení v poolu čekat bez aplikačního provozu, než bude uzavřeno. Toto je záměrně
        **odděleno od per-call `timeout`** (viz [Možnosti timeoutu](#možnosti-timeoutu)): krátký deadline požadavku
        nesmí nutit fyzické spojení k ukončení a opětovnému navázání mezi požadavky. Výchozí hodnota 300 s je bezpečně
        nad 30 s pingem, takže keep-alive watchdog zůstává aktivní a zdravá spojení zůstávají otevřená — potvrzené pingy
        se počítají jako aktivita, takže živé spojení nikdy nevyprší, zatímco mrtvá protistrana je detekována
        během jednoho ping intervalu. Nastavte `0` pro úplné vypnutí idle timeoutu (spojení pak žije, dokud jej
        neukončí protistrana, ping failure nebo pool spojení). Udržujte tuto hodnotu přísně nad `pingIntervalMillis`.</p>
    </dd>
    <dt>connectTimeoutMillis</dt>
    <dd>
        <p>**Výchozí: `10000` (10 s)**</p>
        <p>Jak dlouho může trvat navázání nového spojení se serverem. Limit pokrývá celé nastavení spojení:
        TCP connect, TLS handshake a HTTP/2 vyjednání. Požadavek, jehož spojení není včas navázáno, selže dříve,
        než dorazí na server. Zaneprázdněný klientský hostitel nebo pomalá síť prodlužují handshake, proto je výchozí
        hodnota výrazně nad 3,2 s, které by použil podkladový HTTP klient sám. Nastavení nemůže být neomezené:
        jakákoli hodnota `0` nebo méně přepne na výchozí hodnotu.</p>
    </dd>
</dl>

#### Možnosti TLS

Nastavení TLS a certifikátů se konfiguruje přes
<SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/config/ClientTlsOptions.java</SourceClass>:

<dl>
    <dt>tlsEnabled</dt>
    <dd>
        <p>**Výchozí: `true`**</p>
        <p>Pokud je nastaveno na `true`, klient použije pro komunikaci se serverem TLS šifrování. Pokud je nastaveno na `false`,
        klient použije HTTP/2 bez TLS šifrování. Odpovídající nastavení musí být nastaveno i na straně serveru.</p>
    </dd>
    <dt>mtlsEnabled</dt>
    <dd>
        <p>**Výchozí: `false`**</p>
        <p>Pokud je nastaveno na `true`, klient a server použijí vzájemnou TLS autentizaci. Klient se musí správně
        identifikovat pomocí páru veřejného/soukromého klíče, který je serverem znám a důvěryhodný, aby bylo možné
        navázat spojení. Viz [Konfigurace a principy TLS](../../operate/tls.md).</p>
    </dd>
    <dt>useGeneratedCertificate</dt>
    <dd>
        <p>**Výchozí: `true`**</p>
        <p>Pokud je nastaveno na `true`, klient automaticky stáhne certifikát serveru z endpointu `system`.
        Pokud je nastaveno na `false`, klient očekává, že certifikát serveru bude poskytnut ručně pomocí
        vlastnosti `serverCertificatePath`.</p>
    </dd>
    <dt>trustCertificate</dt>
    <dd>
        <p>**Výchozí: `false`**</p>
        <p>Pokud je nastaveno na `true`, certifikát získaný z endpointu `system` nebo ručně přes `serverCertificatePath`
        je automaticky přidán do lokálního trust store. Pokud je nastaveno na `false` a je poskytnut nedůvěryhodný
        (self-signed) certifikát, nebude klientem důvěryhodný a spojení se serverem selže. Použití hodnoty `true` v produkci
        pro toto nastavení obecně nedoporučujeme.</p>
    </dd>
    <dt>serverCertificatePath</dt>
    <dd>
        <p>**Výchozí: `null`**</p>
        <p>Relativní cesta k certifikátu serveru. Musí být zadána, pokud jsou vypnuty příznaky `useGeneratedCertificate`
        a `trustCertificate` a server používá nedůvěryhodný certifikát (například self-signed). Pokud je příznak
        `useGeneratedCertificate` vypnutý, je nutné nastavit cestu k ručně poskytnutému certifikátu, jinak ověřovací
        proces selže a spojení nebude navázáno.</p>
    </dd>
    <dt>certificateFolderPath</dt>
    <dd>
        <p>**Výchozí: `evita-client-certificates`**</p>
        <p>Relativní cesta ke složce, kde bude klientský certifikát a privátní klíč umístěn,
        nebo pokud zde ještě není, bude stažen. V druhém případě bude použita výchozí cesta v temp složce.</p>
    </dd>
    <dt>certificateFileName</dt>
    <dd>
        <p>**Výchozí: `null`**</p>
        <p>Relativní cesta z `certificateFolderPath` ke klientskému certifikátu. Musí být nastavena, pokud je mTLS
        povoleno a `useGeneratedCertificate` je nastaveno na `false`.</p>
    </dd>
    <dt>certificateKeyFileName</dt>
    <dd>
        <p>**Výchozí: `null`**</p>
        <p>Relativní cesta z `certificateFolderPath` k privátnímu klíči klienta. Musí být nastavena, pokud je mTLS
        povoleno a `useGeneratedCertificate` je nastaveno na `false`.</p>
    </dd>
    <dt>certificateKeyPassword</dt>
    <dd>
        <p>**Výchozí: `null`**</p>
        <p>Heslo pro privátní klíč klienta (pokud je nastaveno). Musí být nastaveno, pokud je mTLS povoleno a
        `useGeneratedCertificate` je nastaveno na `false`.</p>
    </dd>
    <dt>trustStorePassword</dt>
    <dd>
        <p>**Výchozí: `trustStorePassword`**</p>
        <p>Heslo pro trust store používaný k ukládání serverových certifikátů. Používá se, pokud je `trustCertificate`
        nastaveno na `true`.</p>
    </dd>
</dl>

<Note type="warning">
Pokud je na straně serveru povoleno `mTLS` a `useGeneratedCertificate` je nastaveno na `false`, musíte v nastavení
`certificateFileName` a `certificateKeyFileName` poskytnout ručně vygenerovaný certifikát, jinak ověřovací proces
selže a spojení nebude navázáno.
</Note>

#### Možnosti timeoutu

Nastavení timeoutů se konfiguruje přes
<SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/config/ClientTimeoutOptions.java</SourceClass>:

<dl>
    <dt>timeout</dt>
    <dd>
        <p>**Výchozí: `5`**</p>
        <p>Počet jednotek `timeoutUnit`, které má klient čekat na odpověď serveru před vyhozením výjimky
        nebo násilným uzavřením spojení.</p>
    </dd>
    <dt>timeoutUnit</dt>
    <dd>
        <p>**Výchozí: `TimeUnit.SECONDS`**</p>
        <p>Časová jednotka pro vlastnost `timeout`.</p>
    </dd>
    <dt>streamingTimeout</dt>
    <dd>
        <p>**Výchozí: `300`**</p>
        <p>Počet jednotek `streamingTimeoutUnit`, které má klient čekat, než server pošle další zprávu ve streamu,
        než klient stream zruší.</p>
    </dd>
    <dt>streamingTimeoutUnit</dt>
    <dd>
        <p>**Výchozí: `TimeUnit.SECONDS`**</p>
        <p>Časová jednotka pro vlastnost `streamingTimeout`.</p>
    </dd>
</dl>

#### Ostatní možnosti

Následující možnosti se konfigurují přímo na
<SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/config/EvitaClientConfiguration.java</SourceClass>:

<dl>
    <dt>threadPool</dt>
    <dd>
        <p>**Výchozí: `ThreadPoolOptions.clientThreadPoolBuilder().build()`**</p>
        <p>Definuje limity pro klientský thread pool používaný pro asynchronní operace jako je práce se session
        a background úkoly. Thread pool se konfiguruje pomocí
        <SourceClass>evita_api/src/main/java/io/evitadb/api/configuration/ThreadPoolOptions.java</SourceClass>
        s následujícími vlastnostmi:</p>
        <ul>
            <li>`minThreadCount` (výchozí: `0`) - minimální počet vláken držených v poolu</li>
            <li>`maxThreadCount` (výchozí: `availableProcessors * 4`, minimálně `4`) - maximální počet vláken</li>
            <li>`threadPriority` (výchozí: `5`) - priorita vlákna (1-10)</li>
            <li>`queueSize` (výchozí: `100`) - maximální počet úkolů čekajících ve frontě</li>
        </ul>
    </dd>
    <dt>reflectionLookupBehaviour</dt>
    <dd>
        <p>**Výchozí: `CACHE`**</p>
        <p>Chování třídy <SourceClass>evita_common/src/main/java/io/evitadb/utils/ReflectionLookup.java</SourceClass>
        při analýze tříd pro reflektivní informace. Určuje, zda se jednou analyzované informace mají cachovat,
        nebo pokaždé znovu (a nákladně) získávat.</p>
    </dd>
    <dt>openTelemetryInstance</dt>
    <dd>
        <p>**Výchozí: `null`**</p>
        <p>Instance OpenTelemetry, která má být použita pro tracing. Pokud je nastavena na `null`, tracing se neprovádí.</p>
    </dd>
    <dt>retry</dt>
    <dd>
        <p>**Výchozí: `false`**</p>
        <p>Zda je aktivní širší sada pravidel pro opakování požadavků, která může vést k duplikaci: timeouty, stavy
        `503`/`504`/`UNKNOWN` a back-off pro `429`. Tyto situace mohou odpovídat požadavku, který server už zpracoval
        (např. mutace, jejíž odpověď se ztratila kvůli přerušení přenosu), proto zůstávají volitelné. Nezávisle na tomto
        příznaku je požadavek, u kterého Armeria prokáže, že nikdy nedorazil na server (odmítnuté spojení nebo GOAWAY
        přijatý před akceptací streamu požadavku), vždy automaticky opakován s backoffem, omezený timeoutem na volání,
        protože jeho opakování nikdy nemůže duplikovat již provedenou mutaci.</p>
    </dd>
    <dt>trackedTaskLimit</dt>
    <dd>
        <p>**Výchozí: `100`**</p>
        <p>Maximální počet serverových úkolů, které může klient sledovat. Pokud je limit dosažen,
         klient přestane sledovat nejstarší úkoly.</p>
    </dd>
    <dt>changeCaptureQueueSize</dt>
    <dd>
        <p>**Výchozí: `Flow.defaultBufferSize()`**</p>
        <p>Maximální počet událostí change capture, které mohou být bufferovány pro každého odběratele.
        Pokud je tento limit dosažen, je odběrateli nahlášena chyba.</p>
    </dd>
</dl>

### Caching schémat

Schémata katalogu i entit jsou používána velmi často – každá načtená entita má odkaz na své schéma. Zároveň je schéma
poměrně složité a často se nemění. Klient proto cachuje schémata, která si stáhl, a sdílí je mezi session, které vidí
stejná schémata. Cache je spravována třídou
<SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/EvitaEntitySchemaCache.java</SourceClass>.

Session vidí schémata tak, jak vypadala při jejím otevření. Pokud session změní schéma, vidí změnu okamžitě. Ostatní
session změnu uvidí, pokud jsou otevřeny po commitu, bez ohledu na to, který klient ji provedl. Totéž platí pro schéma,
které se automaticky vyvíjí při uložení nové entity.

Schémata, která nebyla použita 4 hodiny, jsou z cache odstraněna.

<Note type="info">

Výše uvedený interval není momentálně konfigurovatelný, protože věříme, že je optimální pro většinu případů použití.
Pokud jej potřebujete změnit, kontaktujte nás prosím s vaším konkrétním případem a zvážíme přidání konfigurační volby.

</Note>

## SIMD bitmapové jádra

Když evitaDB běží embedded, jeho bitmapové indexy počítají population-count a booleovské jádra za každou
průnik, sjednocení a rozdíl dvou hustých bitmap pomocí SIMD instrukcí, pokud je možné nalézt inkubující
[Vector API](https://openjdk.org/jeps/448) JDK. Ve výchozím nastavení se nikdy nenačítá, takže embedded aplikace,
která chce tato jádra, spustí JVM s:

```shell
--add-modules jdk.incubator.vector
```

JVM odpoví jediným řádkem `WARNING: Using incubator modules: jdk.incubator.vector`, kterým oznamuje
jakýkoli inkubující modul.

Modul je volitelný. Pokud chybí, pokud CPU nabízí vektorové registry užší než 256 bitů, nebo pokud
JVM běží bez optimalizujícího JIT kompilátoru, stejné aritmetické operace jsou počítány skalárním kódem,
který produkuje identické výsledky. evitaDB vypíše při startu jeden řádek s názvem použité implementace a důvodem:

```
roaring vector kernels: bitmap=vector(512-bit) array=scalar (bitmap: jdk.incubator.vector present, JIT compiler available, self-test passed; array: no usable vector implementation)
```

Nastavení `-Devita.roaring.vector=false` zvolí skalární jádra bez ohledu na to, co runtime nabízí, což je užitečné
pro porovnání obou variant.

## Vlastní kontrakty

Java API obsahuje pouze dvě formy rozhraní datového modelu:

1. <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/EntityReferenceContract.java</SourceClass>
   které představuje lehkou formu entity obsahující pouze primární klíč a typ entity
2. <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/SealedEntity.java</SourceClass>
   které představuje částečnou nebo úplnou formu entity s jejími daty

Obě jsou platné a snadno použitelné datové struktury, ale ani jedna nemluví jazykem vašeho business domény. Vývojáři
obvykle preferují práci s vlastními doménovými objekty, což chápeme. Jejich aplikace by obvykle obalila
třídy modelu evitaDB do svých doménových objektů, což by vyžadovalo zdlouhavou ruční práci.

Abychom tento proces usnadnili, vytvořili jsme API pro vlastní kontrakty, které vám umožní definovat vlastní doménové
objekty a mapovat je na entity evitaDB. Modelové objekty lze použít jak pro definici schémat entit, tak pro čtení a zápis
entit z/do databáze. Vlastní kontrakty používají knihovny [ByteBuddy](https://bytebuddy.net/#/) a [Proxycian](https://github.com/FgForrest/Proxycian)
pro vytváření dynamických proxy vašich doménových objektů. S tím je spojen malý výkonový overhead, ale je zanedbatelný
v porovnání s časem stráveným komunikací s databází. API je volitelné a lze jej používat paralelně se standardním API.

### Požadavky za běhu

API pro vlastní kontrakty používá pod kapotou Java proxy, což vyžaduje přítomnost knihovny [Proxycian](https://github.com/FgForrest/Proxycian)
na classpath za běhu. Protože je API volitelné, nechtěli jsme zvětšovat JAR evitaDB o knihovnu Proxycian. Pokud však
vývojář chce použít API pro vlastní kontrakty, je potřeba přidat Proxycian jako závislost:

```xml
<dependency>
  <groupId>one.edee.oss</groupId>
  <artifactId>proxycian_bytebuddy</artifactId>
  <version>1.4.0</version>
</dependency>
```

a také, pokud aplikace používá [Java Moduly](https://www.oracle.com/corporate/features/understanding-java-9-modules.html),
je potřeba použít parametr `--add-modules`

```shell
--add-modules proxycian.bytebuddy
```

### Definice schématu

Definice schématu se provádí anotací doménového objektu pomocí anotací z balíčku <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation</SourceClass> a je
podrobně popsána v [kapitole o schema API](../api/schema-api.md#deklarativní-definice-schématu).

### Načítání entit

Entitu ve formě vlastního kontraktu lze načíst z databáze pomocí dedikovaných metod na
rozhraní <SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaSessionContract.java</SourceClass>:

<SourceCodeTabs requires="/documentation/user/en/use/connectors/examples/selective-imports.java,/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java,/documentation/user/en/use/connectors/examples/brand-collection-setup.java,documentation/user/en/use/api/example/declarative-schema-definition.java" langSpecificTabOnly local>

[Načtení entity pomocí vlastního rozhraní](/documentation/user/en/use/connectors/examples/custom-contract-reading.java)

</SourceCodeTabs>

<Note type="info">

Příklad pracuje se stejnou definicí produktu jako [příklad v kapitole o schema API](../api/schema-api.md#deklarativní-definice-schématu)
<SourceClass>/documentation/user/en/use/api/example/declarative-model-example.java</SourceClass>.

</Note>

Načítání entit pouze pro čtení je podrobně popsáno v [kapitole o read API](../api/query-data.md#vlastní-kontrakty).

### Zápis entit

Entitu ve formě vlastního kontraktu lze zapsat do databáze pomocí dedikovaných metod na
rozhraní <SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaSessionContract.java</SourceClass>:

<SourceCodeTabs requires="/documentation/user/en/use/connectors/examples/selective-imports.java,/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java,/documentation/user/en/use/connectors/examples/brand-collection-setup.java,documentation/user/en/use/api/example/declarative-schema-definition.java" langSpecificTabOnly local>

[Zápis entity pomocí vlastního rozhraní](/documentation/user/en/use/connectors/examples/custom-contract-writing.java)

</SourceCodeTabs>

Zápis dat pomocí vlastních kontraktů je podrobně popsán v [kapitole o write API](../api/write-data.md#vlastní-kontrakty).

### Doporučení pro modelování dat

Můžete definovat jedno rozhraní jak pro čtení, tak zápis dat v evitaDB. Nicméně doporučujeme oddělit rozhraní pro čtení a zápis a používat pro tyto účely různé instance datových objektů. Jinými slovy, řídit se podobnými principy, na kterých je postavena i samotná evitaDB. Ačkoliv se to může na začátku zdát složitější,
v dlouhodobém horizontu se to vyplatí. Důvody pro toto doporučení jsou:

1. instance pro čtení zůstávají neměnné a lze je bezpečně sdílet mezi vlákny a cachovat ve sdílené paměti
2. rozhraní pro čtení není zaneseno metodami, které nejsou potřeba pro čtení dat, a zůstává čisté a jednoduché.

Tento princip nazýváme "sealed/open" a funguje následovně:

#### 1. definujte rozhraní pouze pro čtení

Definujete rozhraní nebo třídu s final poli, která jsou inicializována v konstruktoru:

<SourceCodeTabs requires="/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java" langSpecificTabOnly local>

[Sealed instance ve vlastním rozhraní](/documentation/user/en/use/connectors/examples/sealed-instance-example.java)

</SourceCodeTabs>

Jak vidíte, rozhraní vypadá přesně jako [příklad v kapitole o Schema API](../api/schema-api.md#deklarativní-definice-schématu)
s jediným rozdílem, že tato verze rozšiřuje rozhraní <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/SealedInstance.java</SourceClass>.
Deklarace signalizuje, že `<READ_INTERFACE>` je rozhraní `Product` a `<WRITE_INTERFACE>` je rozhraní
`ProductEditor`.

<Note type="info">

Očekáváme, že rozhraní pro čtení bude použito jak pro čtení vašich dat, tak pro definici struktury schématu. Je dobrým
zvykem držet definici schématu a rozhraní pro přístup k datům na jednom místě.

</Note>

#### 2. definujte rozhraní pro zápis

Poté definujte samostatné rozhraní pro úpravu dat:

<SourceCodeTabs requires="/documentation/user/en/use/connectors/examples/sealed-instance-example.java" langSpecificTabOnly local>

[Editor instance ve vlastním rozhraní](/documentation/user/en/use/connectors/examples/instance-editor-example.java)

</SourceCodeTabs>

Všimněte si, že toto rozhraní rozšiřuje rozhraní `Product` a přidává metody pro úpravu dat. Také rozšiřuje
rozhraní <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/InstanceEditor.java</SourceClass>
a specifikuje, že `<READ_INTERFACE>` je rozhraní `Product`.

#### 3. využijte princip sealed/open

Nyní můžeme výše popsaná rozhraní použít následujícím způsobem:

<SourceCodeTabs requires="/documentation/user/en/use/connectors/examples/custom-contract-writing.java" langSpecificTabOnly local>

[Otevření sealed rozhraní](/documentation/user/en/use/connectors/examples/sealed-open-lifecycle-example.java)

</SourceCodeTabs>

Princip sealed/open je trochu složitější než naivní přístup s jedním rozhraním pro čtení i zápis dat, ale jasně odděluje scénáře čtení a zápisu a umožňuje vám udržet kontrolu nad mutacemi a jejich viditelností v multithreadovém prostředí.
</LS>