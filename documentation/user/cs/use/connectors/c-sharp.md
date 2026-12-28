---
title: 'C#'
perex: 'Hlavním cílem klienta evitaDB pro C# bylo vytvořit co nejpodobnější API tomu v Javě, a to kvůli konzistenci a usnadnění přechodu vývojářů mezi jazyky. Nicméně mezi těmito dvěma jazyky existují drobné rozdíly, takže C# API není na 100 % totožné s tím v Javě. Mnohé z uvedených rozdílů jsou převážně sémantické a vycházejí z jazykových konvencí.'
date: '10.11.2023'
author: Ing. Tomáš Pozler
preferredLang: cs
translated: 'true'
commit: '1caae07d834ffb048038dae546f90e8a1bb42f2b'
---
<LS to="e,j,g,r">
Tato kapitola se týká pouze klienta evitaDB pro C#. Pokud vás zajímají podrobnosti implementace v C#, změňte preferovaný jazyk v pravém horním rohu.
</LS>
<LS to="c">
API jsme mohli sjednotit, protože oba klienti používají protokol [gRPC](grpc.md) a datový formát protobuf.
Klient i samotná databáze v Javě vycházejí ze stejných rozhraní (zejména <SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaContract.java</SourceClass>
a <SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaSessionContract.java</SourceClass>).
V C# jsme API přizpůsobili a místo těchto rozhraní použili třídy.

**Podporované verze .NET**

Klient pro C# je poměrně nový projekt a využívá řadu novějších vlastností jazyka. Verze starší než .NET 8 proto nepodporuje.

**Instalace**

K použití klienta potřebujete alespoň .NET 8.
Klienta můžete nainstalovat správcem balíčků NuGet nebo přes dotnet CLI. Další možnosti instalace
najdete v [repozitáři NuGet](https://www.nuget.org/packages/EvitaDB.Client).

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

Instalační příkazy neuvádějí verzi. Klient má být zatím vždy kompatibilní s nejnovější verzí serveru
ve [větvi master](https://github.com/FgForrest/evitaDB/tree/master), které odpovídá nejnovější
[Docker image](https://hub.docker.com/r/evitadb/evitadb) evitaDB. To se může v budoucnu změnit.

*Doporučení k použití*
- při vytváření instancí tříd <SourceClass>EvitaDB.Client/EvitaClient.cs</SourceClass> a <SourceClass>EvitaDB.Client/EvitaClientSession.cs</SourceClass> většinou použijte `using`. Obě třídy implementují `IDisposable`, takže se prostředky uvolní automaticky
- při sestavování dotazů použijte statický import rozhraní `IQueryConstraints`, aby byly dotazy kratší a čitelnější

## Poznámky
Třída <SourceClass>EvitaDB.Client/EvitaClient.cs</SourceClass>
je bezpečná pro použití z více vláken. V aplikaci počítejte s jedinou instancí.

<Note type="info">
Instanci klienta můžete vytvořit i v době, kdy server není dostupný. Dostupnost serveru ověříte voláním některé
metody klienta. Obvykle stačí otevřít novou relaci
k existujícímu <Term location="/documentation/user/en/index.md">katalogu</Term>.
</Note>

<Note type="warning">
Třída <SourceClass>EvitaDB.Client/EvitaClient.cs</SourceClass>
udržuje pool otevřených prostředků. Až instanci přestanete používat, zavolejte metodu `Close()`.
</Note>

### Konfigurace TLS

Na straně klienta nastavte v konfiguraci
<SourceClass>EvitaDB.Client/Config/EvitaClientConfiguration.cs</SourceClass>
tyto položky:

- **`UseGeneratedCertificate`**: (`true` ve výchozím stavu) pokud je nastaveno na `true`, klient automaticky stáhne certifikát serveru
  (`server.crt`) z endpointu `system`. Pokud je zároveň `MtlsEnabled` nastaveno na `true`, stáhne také
  vygenerovaný klientský certifikát a jeho privátní klíč.
- **`UsingTrustedRootCaCertificate`**: (`false` ve výchozím stavu) pokud je nastaveno na `false`, klient přijímá pouze serverový
  certifikát, který je totožný se souborem `server.crt` v podsložce serveru v `CertificateFolderPath`. Pokud
  je `UseGeneratedCertificate` nastaveno na `false`, musíte soubor do této podsložky vložit sami.
  Jinak ověření selže a klient spojení nenaváže.

  Nastavte na `true`, pokud server používá certifikát vydaný certifikační autoritou, které váš operační systém
  důvěřuje. Klient pak použije standardní ověřování certifikátů v .NET.
- **`CertificateFolderPath`**: (výchozí je podsložka `evita-client-certificates` v systémové dočasné složce)
  určuje cestu ke složce s certifikáty. Každý server má vlastní podsložku pojmenovanou podle názvu,
  který vrací endpoint `system`.
- **`CertificateFileName`**: (`null` ve výchozím stavu) je relativní cesta ke klientskému certifikátu.
- **`CertificateKeyFileName`**: (`null` ve výchozím stavu) je relativní cesta k privátnímu klíči klienta
- **`CertificateKeyPassword`**: (`null` ve výchozím stavu) je heslo k privátnímu klíči klienta (pokud je nastaveno)

<Note type="warning">
Pokud je na straně serveru povoleno `mTLS` a `UseGeneratedCertificate` je nastaveno na `false`, musíte v nastaveních
`CertificateFileName` a `CertificateKeyFileName` zadat svůj ručně vygenerovaný certifikát, jinak
ověření selže a klient spojení nenaváže.
</Note>

### Ukládání schémat do cache

Schémata katalogů i entit se používají často. Každá načtená entita odkazuje na své schéma. Schémata jsou poměrně složitá a mění se zřídka, proto se vyplatí ukládat je do cache klienta a vyhnout se opakovanému načítání ze serveru.

Cache spravuje třída <SourceClass>EvitaDB.Client/EvitaEntitySchemaCache.cs</SourceClass>,
která umožňuje přístup ke schématu dvěma způsoby:

#### Přístup k posledním verzím schématu

Klient si pro každý katalog pamatuje poslední známé verze schématu. Tuto cache zneplatní, když sám změní schéma, když se kolekce přejmenuje nebo smaže nebo když načte entitu s novější verzí schématu, než jakou má pro danou entitu v cache jako poslední.

#### Přístup ke konkrétním verzím schématu

Klient si také ukládá konkrétní verze schématu. Každá entita, kterou server vrátí, obsahuje informaci o verzi svého schématu. Klient tuto verzi vyhledá v cache. Pokud ji tam nenajde, načte ji ze serveru a uloží do cache. Každou minutu cache zneplatní a odstraní z ní schémata, která čtyři hodiny nepoužil.

<Note type="info">

Tyto intervaly zatím nelze nastavit, protože podle nás vyhovují většině způsobů použití. Pokud je potřebujete změnit, ozvěte se nám a popište, proč je potřebujete upravit. Zvážíme, zda tuto možnost doplnit.

</Note>
</LS>