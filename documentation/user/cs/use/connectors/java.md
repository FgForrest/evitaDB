---
title: Java
perex: Java API je nativní rozhraní pro komunikaci s evitaDB. Umožňuje spouštět evitaDB jako vestavěnou databázi nebo se připojit k vzdálenému databázovému serveru. Je navrženo tak, aby sdílelo společná rozhraní pro oba scénáře, což vám umožňuje přepínat mezi vestavěným a vzdáleným režimem bez nutnosti měnit váš kód. To je obzvláště užitečné během vývoje nebo jednotkového testování, kdy můžete použít vestavěnou databázi a v produkci přejít na vzdálenou databázi.
date: '26.10.2023'
author: Ing. Jan Novotný
preferredLang: java
translated: 'true'
commit: '3b6de27811ac4cc0aa31d8a684c1674888a7efdd'
---
<LS to="e,c,g,r">
Tato kapitola se věnuje ovladači evitaDB pro Javu. Podrobnosti o jeho implementaci zobrazíte volbou Javy v pravém horním rohu.
</LS>
<LS to="j">
Jak pracovat s vestavěnou databází, popisuje kapitola [Spuštění evitaDB](../../get-started/run-evitadb.md?lang=java).
Přístup ke vzdálené instanci popisuje kapitola [Připojení ke vzdálené databázi](../../get-started/query-our-dataset.md?lang=java).
Podrobnosti o práci s daty najdete v kapitolách o [API pro dotazy](../api/query-data.md?lang=java)
a [API pro zápis](../api/write-data.md?lang=java).

## Klient pro připojení ke vzdálené databázi

Pro připojení ke vzdálené databázi přidejte do projektu následující závislost:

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
Ovladač je zkompilovaný pro Javu 17 a běží na Javě 17 nebo novější. Server evitaDB vyžaduje Javu 21,
ale klientská aplikace nemusí běžet na stejné verzi Javy jako server.
</Note>

Klient pro Javu používá [gRPC API](grpc.md). <SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/EvitaClient.java</SourceClass>
můžete bezpečně používat z více vláken. V aplikaci se obvykle používá jediná instance. Klient spravuje
pool gRPC spojení pro paralelní komunikaci se serverem.

<Note type="info">
Instanci klienta můžete vytvořit i bez dostupného serveru. Dostupnost ověříte až voláním některé z metod klienta. Obvykle stačí [otevřít novou relaci](../../get-started/create-first-database.md?lang=java#otevřete-relaci-ke-katalogu-a-vložte-svou-první-entitu) nad existujícím <Term location="/documentation/user/en/index.md">katalogem</Term>.
</Note>

<Note type="warning">
<SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/EvitaClient.java</SourceClass>
spravuje pool otevřených prostředků. Až klienta přestanete používat, zavřete ho metodou `close()`.
</Note>

### Slaďte verze pomocí BOM

Importujte `evita_bom`, aby všechny závislosti na evitaDB měly stejnou verzi. BOM spravuje pouze artefakty evitaDB. Verze knihoven třetích stran určuje vaše aplikace.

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

### Ovladač s přibalenými závislostmi

Pokud v aplikaci narazíte na konflikt závislostí s knihovnami gRPC, Armeria, Netty, Jackson nebo Guava, sestavte
soubor JAR `evita_java_driver_all_in_one` podle
[návodu pro ovladač s přibalenými závislostmi](https://github.com/FgForrest/evitaDB/tree/dev/recipes/evita_java_driver_all_in_one).
Jinak použijte přímo závislost `evita_java_driver`.

Zkopírujte adresář s receptem a spusťte v něm následující příkaz, kde `<evitaDB version>` nahraďte vydanou verzí `evita_java_driver`:

```shell
mvn -Drevision=<evitaDB version> install
```

K sestavení i běhu potřebujete JDK 17 nebo novější. Chcete-li soubor JAR publikovat ve vlastním repozitáři, nastavte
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

V podrobnějším příkladu se parametry spojení nastavují přímo a volby TLS a časových limitů ve skupinách:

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

Parametry spojení nastavíte pomocí
<SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/config/ClientConnectionOptions.java</SourceClass>:

<dl>
    <dt>clientId</dt>
    <dd>
        <p>**Výchozí: `gRPC client at hostname`**</p>
        <p>
          Identifikátor umožňuje odlišit požadavky tohoto klienta od požadavků ostatních klientů.
          Využijete ho v logu nebo při [řešení problémů](../api/troubleshoot.md).
        </p>
    </dd>
    <dt>host</dt>
    <dd>
        <p>**Výchozí: `localhost`**</p>
        <p>Název hostitele nebo IP adresa serveru, na kterém běží evitaDB.</p>
    </dd>
    <dt>port</dt>
    <dd>
        <p>**Výchozí: `5555`**</p>
        <p>Port serveru, na kterém běží evitaDB.</p>
    </dd>
    <dt>systemApiPort</dt>
    <dd>
        <p>**Výchozí: `5555`**</p>
        <p>Port, na kterém běží systémové API evitaDB. Klient je používá k automatickému nastavení
        certifikátu pro mTLS nebo ke stažení certifikátu serveru podepsaného sebou samým.
        Viz [Konfigurace a principy TLS](../../operate/tls.md). Systémové API nepotřebujete, pokud server používá
        důvěryhodný certifikát a mTLS je vypnuté nebo pokud dvojici soukromého a veřejného klíče serveru či klienta
        distribuujete „ručně“ spolu s klientem.</p>
    </dd>
    <dt>pingIntervalMillis</dt>
    <dd>
        <p>**Výchozí: `30000` (30 s)**</p>
        <p>Interval keep-alive PING pro HTTP/2 v milisekundách. Pokud po tuto dobu na spojení neprobíhá provoz,
        klient odešle PING. Jestliže protistrana ve stejně dlouhém intervalu neodpoví, spojení se uzavře.
        Interval proto musí s rezervou pokrýt nejdelší tolerovanou pauzu kvůli garbage collectoru nebo nedostatku
        procesorového času. Příliš krátká hodnota může ukončit i pomalý požadavek, který ještě běží. Proto je výchozí interval 30 s.
        Hodnota `0` ping vypne a nečinné spojení pak ukončuje pouze `idleTimeoutMillis`. Jiná hodnota musí dosahovat
        alespoň `1000` ms a musí být menší než `idleTimeoutMillis`, jinak podkladový HTTP klient ping bez upozornění
        vypne. Výchozí dvojice (`30000` pro ping, `300000` pro nečinnost) vyhovuje. Při nevhodné kombinaci klient
        zapíše varování do logu. Interval musí být menší i než *serverový* `idleTimeoutInMillis` (viz [konfigurace API](../../operate/configure.md#konfigurace-api), výchozí hodnota 60 s),
        jinak server spojení ukončí ještě před plánovaným pingem. Výchozí hodnota serveru počítá
        s třicetisekundovým výchozím intervalem klienta.</p>
    </dd>
    <dt>idleTimeoutMillis</dt>
    <dd>
        <p>**Výchozí: `300000` (300 s)**</p>
        <p>Jak dlouho může být spojení v poolu bez aplikačního provozu, než ho klient uzavře. Tento limit je
        **nezávislý na limitu jednoho volání `timeout`** (viz [Časové limity](#časové-limity)). Krátký limit
        požadavku tak nenutí klienta mezi voláními spojení zavírat a znovu navazovat. Výchozí hodnota 300 s
        je s rezervou nad intervalem pingu 30 s. Potvrzené pingy se počítají jako aktivita, takže funkční spojení
        zůstane otevřené a výpadek protistrany klient zjistí během jednoho intervalu pingu. Hodnota `0` vypíná
        limit nečinnosti. Pak spojení ukončí jen protistrana, neúspěšný ping nebo pool spojení.
        Zapnutý limit nastavte výš než `pingIntervalMillis`.</p>
    </dd>
    <dt>connectTimeoutMillis</dt>
    <dd>
        <p>**Výchozí: `10000` (10 s)**</p>
        <p>Časový limit pro navázání nového spojení se serverem. Zahrnuje navázání TCP spojení,
        handshake TLS i vyjednání HTTP/2. Pokud se spojení nepodaří otevřít včas, požadavek selže ještě před
        doručením na server. Vytížený klientský počítač nebo pomalá síť prodlužují handshake, takže výchozí
        limit je s rezervou nad 3,2 s, které by použil samotný podkladový HTTP klient. Limit nelze vypnout.
        Hodnota `0` nebo nižší obnoví výchozí limit.</p>
    </dd>
</dl>

#### Možnosti TLS

TLS a certifikáty nastavíte pomocí
<SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/config/ClientTlsOptions.java</SourceClass>:

<dl>
    <dt>tlsEnabled</dt>
    <dd>
        <p>**Výchozí: `true`**</p>
        <p>Při hodnotě `true` klient používá pro komunikaci se serverem šifrování TLS. Při hodnotě `false`
        používá HTTP/2 bez TLS. Server musí mít odpovídající nastavení.</p>
    </dd>
    <dt>mtlsEnabled</dt>
    <dd>
        <p>**Výchozí: `false`**</p>
        <p>Při hodnotě `true` používají klient a server vzájemnou autentizaci TLS. Aby mohl klient navázat
        spojení, musí se prokázat dvojicí veřejného a soukromého klíče, kterou server zná a které důvěřuje.
        Viz [Konfigurace a principy TLS](../../operate/tls.md).</p>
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
        <p>Při hodnotě `true` klient automaticky přidá do místního trust store certifikát získaný z endpointu
        `system` nebo z cesty uvedené v `serverCertificatePath`. Při hodnotě `false` klient nedůvěryhodný
        certifikát (například self-signed) nepřijme a spojení selže. V produkci obecně nedoporučujeme
        nastavovat `true`.</p>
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
        <p>Relativní cesta k adresáři s klientským certifikátem a soukromým klíčem. Pokud tam nejsou,
        klient je stáhne do výchozího umístění v adresáři pro dočasné soubory.</p>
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

#### Časové limity

Časové limity nastavíte pomocí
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
        <p>Jak dlouho klient čeká na další zprávu ze serveru, než zruší stream. Hodnota je v jednotkách
        `streamingTimeoutUnit`.</p>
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
        <p>Limity klientského thread poolu pro asynchronní operace, například práci s relacemi
        a úlohy na pozadí. Thread pool nastavíte pomocí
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
        při získávání informací o třídách reflexí. Určuje, jestli se mají tyto informace ukládat do cache,
        nebo se při každém požadavku znovu a s vyššími náklady zjišťovat.</p>
    </dd>
    <dt>openTelemetryInstance</dt>
    <dd>
        <p>**Výchozí: `null`**</p>
        <p>Instance OpenTelemetry, která má být použita pro tracing. Pokud je nastavena na `null`, tracing se neprovádí.</p>
    </dd>
    <dt>retry</dt>
    <dd>
        <p>**Výchozí: `false`**</p>
        <p>Zapíná další pravidla pro opakování požadavků při vypršení časového limitu nebo při stavech
        `503`/`504`/`UNKNOWN` a opakování s prodlevou při `429`. Server už mohl požadavek zpracovat, například
        pokud se po mutaci přerušil přenos odpovědi. Tato pravidla jsou proto volitelná a mohou vést k duplicitám.
        Pokud Armeria prokazatelně zjistí, že požadavek na server nedorazil (odmítnuté spojení nebo zpráva GOAWAY
        před přijetím streamu požadavku), klient jej vždy automaticky zopakuje s prodlevou v rámci časového limitu
        volání. Opakováním takového požadavku už provedenou mutaci nezdvojí.</p>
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

### Ukládání schémat do cache

Schémata katalogu i entit klient potřebuje často. Každá načtená entita odkazuje na své schéma. Schémata jsou poměrně
složitá a mění se zřídka, proto je klient po stažení ukládá do cache a sdílí mezi relacemi, které vidí stejné verze.
Cache spravuje třída
<SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/EvitaEntitySchemaCache.java</SourceClass>.

Relace vidí schémata ve stavu, v jakém byla při jejím otevření. Pokud v ní schéma změníte, změna je v ní vidět hned.
Ostatní relace změnu uvidí, pokud je otevřete po commitu, bez ohledu na to, který klient ji provedl. Totéž platí pro schéma,
které se automaticky vyvíjí při uložení nové entity.

Pokud se schéma čtyři hodiny nepoužije, klient ho z cache odstraní.

<Note type="info">

Výše uvedený interval není momentálně konfigurovatelný, protože věříme, že je optimální pro většinu případů použití.
Pokud jej potřebujete změnit, kontaktujte nás prosím s vaším konkrétním případem a zvážíme přidání konfigurační volby.

</Note>

## Jádra bitmapových operací SIMD

Pokud je v JDK dostupné inkubační [Vector API](https://openjdk.org/jeps/448), vestavěná evitaDB používá
instrukce SIMD v bitmapových indexech k počítání nastavených bitů a k logickým operacím při průniku,
sjednocení a rozdílu dvou hustých bitmap. Modul se ve výchozím nastavení nenačítá. Pokud chcete v aplikaci
s vestavěnou evitaDB tato jádra využít, spusťte JVM s tímto přepínačem:

```shell
--add-modules jdk.incubator.vector
```

JVM ohlásí použití inkubačního modulu jediným řádkem
`WARNING: Using incubator modules: jdk.incubator.vector`.

Modul je volitelný. Pokud chybí, procesor nabízí vektorové registry užší než 256 bitů nebo JVM běží bez
optimalizujícího kompilátoru JIT, používá evitaDB skalární kód, který vrací stejné výsledky.
Při startu vypíše na jednom řádku, kterou implementaci použila a proč:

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

Obě datové struktury se používají snadno, ale nevyjadřují pojmy z vaší aplikační domény. Vývojáři proto obvykle
dávají přednost vlastním doménovým objektům. V aplikaci by do nich běžně museli obalit modelové třídy evitaDB,
což by vyžadovalo zdlouhavou ruční práci.

Díky API pro vlastní kontrakty můžete definovat doménové objekty a mapovat je na entity evitaDB.
Doménové objekty můžete použít k definici schémat entit i ke čtení a zápisu entit.
Vlastní kontrakty využívají knihovny [ByteBuddy](https://bytebuddy.net/#/) a [Proxycian](https://github.com/FgForrest/Proxycian)
k tvorbě dynamických proxy objektů. V porovnání s dobou komunikace s databází je jejich režie zanedbatelná.
API je volitelné a můžete je používat souběžně se standardním API.

### Požadavky za běhu

API pro vlastní kontrakty používá proxy objekty Javy a za běhu potřebuje knihovnu [Proxycian](https://github.com/FgForrest/Proxycian)
na classpath. Protože je API volitelné, nepřidáváme Proxycian do souboru JAR evitaDB. Pokud chcete vlastní kontrakty
používat, přidejte knihovnu jako závislost:

```xml
<dependency>
  <groupId>one.edee.oss</groupId>
  <artifactId>proxycian_bytebuddy</artifactId>
  <version>1.4.0</version>
</dependency>
```

Pokud aplikace používá [moduly Javy](https://www.oracle.com/corporate/features/understanding-java-9-modules.html),
přidejte také přepínač `--add-modules`:

```shell
--add-modules proxycian.bytebuddy
```

### Definice schématu

Schéma definujete pomocí anotací doménového objektu z balíčku <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation</SourceClass>.
Podrobnosti najdete v [kapitole o API pro správu schématu](../api/schema-api.md#deklarativní-definice-schématu).

### Načítání entit

Entitu ve formě vlastního kontraktu načtete z databáze k tomu určenými metodami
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

Entitu ve formě vlastního kontraktu zapíšete do databáze k tomu určenými metodami
rozhraní <SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaSessionContract.java</SourceClass>:

<SourceCodeTabs requires="/documentation/user/en/use/connectors/examples/selective-imports.java,/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java,/documentation/user/en/use/connectors/examples/brand-collection-setup.java,documentation/user/en/use/api/example/declarative-schema-definition.java" langSpecificTabOnly local>

[Zápis entity pomocí vlastního rozhraní](/documentation/user/en/use/connectors/examples/custom-contract-writing.java)

</SourceCodeTabs>

Zápis dat pomocí vlastních kontraktů je podrobně popsán v [kapitole o write API](../api/write-data.md#vlastní-kontrakty).

### Doporučení pro modelování dat

Pro čtení i zápis v evitaDB můžete použít jedno rozhraní. Doporučujeme ale rozhraní oddělit a pro každý účel použít jiné instance datových objektů, podobně jako to dělá samotná evitaDB. Zpočátku se to může zdát složitější,
časem ale oceníte dvě výhody:

1. instance pro čtení zůstávají neměnné a lze je bezpečně sdílet mezi vlákny a cachovat ve sdílené paměti
2. rozhraní pro čtení obsahuje pouze metody potřebné ke čtení dat a zůstává jednoduché.

Tomuto principu říkáme „sealed/open“:

#### 1. definujte rozhraní pouze pro čtení

Definujte rozhraní nebo třídu s poli final, která inicializujete v konstruktoru:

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

Princip sealed/open je o něco složitější než jedno rozhraní pro čtení i zápis. Odděluje však obě operace a umožňuje vám řídit, jak se mutace provádějí a kdy je vidí ostatní vlákna.
</LS>