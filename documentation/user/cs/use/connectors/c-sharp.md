---
title: 'C#'
perex: 'Hlavním cílem C# driveru pro evitaDB bylo vytvořit co nejpodobnější API tomu v Javě, a to kvůli konzistenci a usnadnění přechodu vývojářů mezi jazyky. Nicméně mezi těmito dvěma jazyky existují drobné rozdíly, takže C# API není na 100 % totožné s tím v Javě. Mnohé z uvedených rozdílů jsou převážně sémantické a vycházejí z jazykových konvencí.'
date: '10.11.2023'
author: Ing. Tomáš Pozler
preferredLang: cs
translated: 'true'
commit: '803a30365d88bac8cf4357b0716a76ea5505693c'
---
<LS to="e,j,g,r">
Tato kapitola popisuje C# driver pro evitaDB a nedává smysl pro jiné jazyky. Pokud vás zajímají detaily implementace v C#, změňte prosím preferovaný jazyk v pravém horním rohu.
</LS>
<LS to="c">
Tato unifikace API byla možná díky společnému [gRPC](grpc.md) protokolu a datovému formátu protobuf, které používají oba klienti.
Je postavena na stejných rozhraních (zejména <SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaContract.java</SourceClass>
a <SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaSessionContract.java</SourceClass>) pro klienta i samotnou databázi,
kde na straně C# došlo pouze k adaptaci bez nutnosti těchto specifických rozhraní – byly použity třídy.

**Podporované verze .NET**

Protože se jedná o poměrně nový projekt, který v implementaci využívá mnoho novějších jazykových vlastností, nebude C# driver
zpětně kompatibilní se staršími verzemi .NET než .NET 8.

**Jak nainstalovat**

Jak již bylo zmíněno, pro použití tohoto klienta je nutné mít nainstalován alespoň .NET 8.
Pro instalaci klienta můžete použít správce balíčků NuGet nebo dotnet CLI. Pro alternativní způsoby instalace
se prosím podívejte do [nuget repository](https://www.nuget.org/packages/EvitaDB.Client).

<CodeTabs>
<CodeTabsBlock>
```.NET CLI
dotnet add package EvitaDB.Client
```
</CodeTabsBlock>
<CodeTabsBlock>
```Package Manager
Install-Package EvitaDB.Client
```
</CodeTabsBlock>
</CodeTabs>

Jak si můžete všimnout, instalační příkazy neobsahují specifikaci verze. Je to proto, že klient je aktuálně navržen tak, aby byl
vždy kompatibilní s nejnovější verzí serveru na [master branch](https://github.com/FgForrest/evitaDB/tree/master),
která odpovídá nejnovějšímu evitaDB [docker image](https://hub.docker.com/r/evitadb/evitadb). Toto se může v budoucnu změnit.

*Doporučení k použití*
- ve většině případů byste měli při inicializaci <SourceClass>EvitaDB.Client/EvitaClient.cs</SourceClass> a <SourceClass>EvitaDB.Client/EvitaClientSession.cs</SourceClass> specifikovat klíčové slovo `using`, abyste využili jejich implementaci `IDisposable` pro automatické uvolnění zdrojů
- při práci s dotazy byste měli staticky používat rozhraní `IQueryConstrains` pro kompaktnější a čitelnější dotazy

## Poznámky
Třída <SourceClass>EvitaDB.Client/EvitaClient.cs</SourceClass>
je thread-safe a v aplikaci se očekává použití pouze jedné instance.

<Note type="info">
Instance klienta je vytvořena bez ohledu na to, zda je server dostupný. Pro ověření, že je možné se k serveru
připojit, je potřeba na něm zavolat nějakou metodu. Obvyklý scénář je otevření nové session
k existujícímu <Term location="/documentation/user/en/index.md">katalogu</Term>.
</Note>

<Note type="warning">
Třída <SourceClass>EvitaDB.Client/EvitaClient.cs</SourceClass>
udržuje pool otevřených zdrojů a měla by být ukončena metodou `Close()`, když ji přestanete používat.
</Note>

### Konfigurace TLS

Následující nastavení je potřeba nakonfigurovat v
<SourceClass>EvitaDB.Client/Config/EvitaClientConfiguration.cs</SourceClass>
konfiguraci na straně klienta:

- **`UseGeneratedCertificate`**: (`true` ve výchozím stavu) pokud je nastaveno na `true`, klient automaticky stáhne certifikát serveru
  (`server.crt`) z endpointu `system`. Pokud je zároveň `MtlsEnabled` nastaveno na `true`, stáhne také
  vygenerovaný klientský certifikát a jeho privátní klíč.
- **`UsingTrustedRootCaCertificate`**: (`false` ve výchozím stavu) pokud je nastaveno na `false`, klient přijímá pouze serverový
  certifikát, který je totožný se souborem `server.crt` v podsložce serveru v `CertificateFolderPath`. Pokud
  je `UseGeneratedCertificate` nastaveno na `false`, musíte tento soubor umístit sami, jinak ověřovací
  proces selže a spojení nebude navázáno.

  Nastavte na `true`, pokud server používá certifikát vydaný certifikační autoritou, které váš operační systém
  důvěřuje; v takovém případě je použito standardní ověřování certifikátů v .NET.
- **`CertificateFolderPath`**: (výchozí je podsložka `evita-client-certificates` v systémové dočasné složce)
  představuje cestu ke složce, kde jsou certifikáty uloženy. Každý server má svou vlastní podsložku pojmenovanou
  podle názvu serveru, který endpoint `system` hlásí.
- **`CertificateFileName`**: (`null` ve výchozím stavu) je relativní cesta ke klientskému certifikátu.
- **`CertificateKeyFileName`**: (`null` ve výchozím stavu) je relativní cesta k privátnímu klíči klienta
- **`CertificateKeyPassword`**: (`null` ve výchozím stavu) je heslo k privátnímu klíči klienta (pokud je nastaveno)

<Note type="warning">
Pokud je na straně serveru povoleno `mTLS` a `UseGeneratedCertificate` je nastaveno na `false`, musíte v nastaveních
`CertificateFileName` a `CertificateKeyFileName` zadat svůj ručně vygenerovaný certifikát, jinak
ověřovací proces selže a spojení nebude navázáno.
</Note>

### Caching schématu

Jak katalogová, tak entitní schémata se používají poměrně často – každá načtená entita má referenci na své schéma. Zároveň je schéma poměrně komplexní a často se nemění. Je proto výhodné schéma na straně klienta cachovat a vyhnout se jeho stahování ze serveru při každé potřebě.

Cache je spravována třídou <SourceClass>EvitaDB.Client/EvitaEntitySchemaCache.cs</SourceClass>,
která zajišťuje dva scénáře přístupu ke schématu:

#### Přístup k posledním verzím schématu

Klient udržuje poslední známé verze schématu pro každý katalog. Tato cache je invalidována pokaždé, když daný klient změní schéma, kolekce je přejmenována nebo smazána, nebo když klient načte entitu, která používá novější verzi schématu, než je ta uložená jako poslední verze schématu entity.

#### Přístup ke konkrétním verzím schématu

Klient také udržuje cache konkrétních verzí schématu. Pokaždé, když klient načte entitu, entita vrácená ze serveru obsahuje informaci o verzi schématu, na kterou odkazuje. Klient se pokusí najít schéma této konkrétní verze ve své cache, a pokud jej nenajde, stáhne jej ze serveru a uloží do cache. Cache je čas od času invalidována (každou minutu) a stará schémata, která nebyla dlouho použita (4 hodiny), jsou odstraněna.

<Note type="info">

Výše uvedené intervaly aktuálně nelze konfigurovat, protože věříme, že jsou optimální pro většinu případů použití. Pokud je potřebujete změnit, kontaktujte nás prosím se svým konkrétním případem a zvážíme přidání konfigurační volby.

</Note>
</LS>