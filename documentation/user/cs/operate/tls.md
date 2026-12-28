---
title: Nastavení TLS
perex: Všechna API evitaDB podporují zabezpečenou vrstvu (HTTPS). gRPC je zcela založeno na protokolu HTTP/2, který je binární a vyžaduje šifrování. Z tohoto důvodu všechna externí API evitaDB ve výchozím nastavení fungují na zabezpečeném protokolu, aby byla zajištěna jednotná úroveň bezpečnosti.
date: '1.3.2023'
author: Bc. Tomáš Pozler
proofreading: done
translated: 'true'
commit: '1caae07d834ffb048038dae546f90e8a1bb42f2b'
---
<UsedTerms>
    <h4>Použité pojmy</h4>
   <dl>
      <dt>certificate authority</dt>
      <dd>
         certifikační autorita uchovává, podepisuje a vydává digitální certifikáty. Digitální certifikát potvrzuje, že
         veřejný klíč patří subjektu uvedenému v certifikátu. Ostatní strany se díky tomu mohou spolehnout na podpisy
         nebo na tvrzení o soukromém klíči, který odpovídá certifikovanému veřejnému klíči. Certifikační autorita je
         důvěryhodná třetí strana, které důvěřuje jak držitel certifikátu, tak strana, která se na certifikát spoléhá.
         [zdroj](https://en.wikipedia.org/wiki/Certificate_authority)
      </dd>
      <dt>certificate</dt>
      <dd>
         certifikát je elektronický dokument, který prokazuje platnost veřejného klíče. Obsahuje veřejný klíč
         a další údaje. [zdroj](https://en.wikipedia.org/wiki/Public_key_certificate)
      </dd>
      <dt>private key</dt>
      <dd>
         soukromý klíč je tajná část páru klíčů a musí zůstat v zabezpečeném prostředí.
         Kdo prokáže, že má soukromý klíč, prokazuje tím svou totožnost podobně jako občanským průkazem.
         [více zde](https://en.wikipedia.org/wiki/Public-key_cryptography)
      </dd>
      <dt>public key</dt>
      <dd>
         veřejný klíč je druhou částí páru klíčů a můžete ho volně šířit. Sám o sobě nedává držiteli žádná
         oprávnění a slouží k ověření, že protistrana má odpovídající soukromý klíč.
         [více zde](https://en.wikipedia.org/wiki/Public-key_cryptography)
      </dd>
   </dl>
</UsedTerms>

<Note type="question">

<NoteTitle toggles="true">

##### Jak je možné, že jsem nemusel konfigurovat žádný certifikát a vše „prostě“ funguje hned po spuštění?
</NoteTitle>

Výchozí nastavení má vývojářům a novým uživatelům usnadnit začátky a hodí se jen pro vývoj.
Server evitaDB automaticky generuje samopodepsaný <Term name="certificate">serverový certifikát</Term>.
Klienti tomuto certifikátu důvěřují, jen když je k tomu výslovně nastavíte. Pro vývoj obvykle stačí změnit
několik voleb. V produkci důrazně doporučujeme nechat si vystavit vlastní <Term name="certificate">certifikát</Term>
u autority [Let's Encrypt](https://letsencrypt.org). Vystavení lze automatizovat a certifikát má důvěryhodný řetězec.

</Note>

Pokud se v certifikátech vyznáte, můžete přeskočit [vytvoření certifikátu](#vytvoření-certifikátu)
a přejít rovnou na [konfiguraci](configure.md#konfigurace-tls) nebo na popis podpory [mTLS](#vzájemné-tls)
v protokolu gRPC.

## Vytvoření certifikátu

Server i klient potřebují k prokázání své identity <Term name="certificate">certifikát</Term>.

Certifikáty lze rozdělit do dvou skupin podle toho, kdo je podepsal:

- Certifikáty podepsané veřejně důvěryhodnou kořenovou certifikační autoritou
- Certifikáty podepsané soukromou certifikační autoritou

### Veřejně důvěryhodná certifikační autorita

<Term name="certificate">Certifikát</Term> si můžete koupit od komerčních <Term name="certificate authority">certifikačních autorit</Term>
nebo si ho nechat zdarma vystavit od [Let's Encrypt](https://letsencrypt.org). Podrobné návody už jsou dostupné
na webu. Bezplatný serverový certifikát získáte podle postupu na [stránkách Certbotu](https://certbot.eff.org/).

### Samopodepsaná certifikační autorita

V tomto průvodci se zaměříme na certifikáty podepsané vlastní autoritou. Při použití [mTLS](#vzájemné-tls)
server potřebuje přístup k <Term name="certificate authority">certifikační autoritě</Term>, které důvěřuje, aby mohl přijmout klienty,
kteří svou identitu prokážou <Term name="certificate">certifikátem</Term> vydaným touto autoritou.

Certifikát vytvoříme nástrojem [OpenSSL](https://www.openssl.org/). Najdete ho předinstalovaný v mnoha
distribucích Linuxu i v novějších verzích macOS. Ve Windows ho musíte stáhnout a nainstalovat.

<LS to="jscript">

<Note type="info">
Pokud se potřebujete připojit na server, který poskytuje samopodepsaný certifikát z Node.js aplikace, je třeba nastavit
proměnnou `NODE_TLS_REJECT_UNAUTHORIZED` na hodnotu `0`. Toto nastavení však způsobí, že Node.JS vypíše varovnou hlášku:

```plain
Setting the NODE_TLS_REJECT_UNAUTHORIZED environment variable to '0' makes TLS connections and HTTPS requests insecure
by disabling certificate verification.
```

</Note>

</LS>

#### Vytvoření certifikační autority

Pro vytvoření <Term name="certificate authority">certifikační autority</Term> spusťte následující příkaz:

```shell
openssl req -x509 \
        -newkey rsa:2048 \
        -keyout rootCA.key \
        -out rootCA.crt \
        -days 365
```

Příkaz vytvoří <Term name="certificate">certifikát</Term> `rootCA.crt` a <Term name="private key">soukromý klíč</Term> `rootCA.key` pro
<Term name="certificate authority">certifikační autoritu</Term>. Po potvrzení budete muset zadat heslo.

<Note type="warning">
Po spuštění příkazů v krocích 1 a 2 musíte zadat heslo. Pokud chcete uložit soukromý klíč bez šifrování,
uveďte v příkazu parametr `-nodes`.
</Note>

<Note type="question">

<NoteTitle toggles="true">

##### Co znamenají argumenty příkazu?
</NoteTitle>

<Table>
    <Thead>
        <Tr>
            <Th>Argument</Th>
            <Th>Popis</Th>
        </Tr>
    </Thead>
    <Tbody>
        <Tr>
            <Td>`-x509`</Td>
            <Td>vytvoří certifikát X.509, tedy podle standardu pro formát digitálních
                certifikátů používaných v připojeních přes SSL/TLS</Td>
        </Tr>
        <Tr>
            <Td>`-newkey cipher:bits`</Td>
            <Td>
                určuje [algoritmus](https://en.wikipedia.org/wiki/RSA_(cryptosystem)) a délku klíče v bitech.
                Podporované šifry vypíšete příkazem `openssl ciphers`.
            </Td>
        </Tr>
        <Tr>
            <Td>`-days`</Td>
            <Td>
                určuje počet dní platnosti certifikátu. Po uplynutí této doby certifikát vyprší a server
                ani klient ho nepřijmou.
            </Td>
        </Tr>
        <Tr>
            <Td>`-keyout`</Td>
            <Td>
                název souboru, kam se uloží <Term name="private key">soukromý klíč</Term>
            </Td>
        </Tr>
        <Tr>
            <Td>`-out`</Td>
            <Td>
                název souboru, kam se uloží <Term name="certificate">certifikát</Term> s veřejným klíčem
            </Td>
        </Tr>
    </Tbody>
</Table>
</Note>

#### Žádost o podepsání certifikátu

Vytvořte textový soubor `domain.ext` s následujícím obsahem. V části DNS nahraďte `[domain]` doménou,
na které poběží server evitaDB. Můžete uvést také [více domén](https://easyengine.io/wordpress-nginx/tutorials/ssl/multidomain-ssl-subject-alternative-names/):

```plain
authorityKeyIdentifier=keyid,issuer
basicConstraints=CA:FALSE
subjectAltName = @alt_names
[alt_names]
DNS.1 = [domain]
```

Pak následujícím příkazem vytvořte žádost o podepsání certifikátu `domain.csr`:

```shell
openssl req -newkey rsa:2048 \
        -keyout domain.key \
        -out domain.csr
```

Příkaz vytvoří klientský <Term name="private key">soukromý klíč</Term> `domain.key` a žádost `domain.csr`, kterou podepíše
<Term name="certificate authority">certifikační autorita</Term>. Po potvrzení budete muset zadat heslo.

Zbývá certifikát podepsat.

#### Vydání podepsaného certifikátu

Podepsaný certifikát můžete použít pro server evitaDB nebo při zapnutém [mTLS](#vzájemné-tls) pro klienta.

Následující příkaz vytvoří nový <Term name="certificate">certifikát</Term> podepsaný [certifikační autoritou](#vytvoření-certifikační-autority),
jejíž certifikát je v souboru `rootCA.crt` a <Term name="private key">soukromý klíč</Term> v souboru `rootCA.key`:

```shell
openssl x509 -req -CA rootCA.crt -CAkey rootCA.key \
        -in domain.csr -out domain.crt -days 365 \
        -extfile domain.ext
```

Příkaz můžete spustit opakovaně a vystavit samostatný certifikát pro server i pro každého klienta.

<Note type="warning">
Nepoužívejte stejný podepsaný certifikát pro server i klienta! Nepoužívejte stejný certifikát pro různé klienty!
Každý účastník komunikace se musí prokazovat vlastním certifikátem.

Přístup pak můžete zakázat každému klientovi zvlášť. Když například vystavíte certifikát pro klienta třetí
strany a smlouva s touto stranou skončí, odeberte její certifikát ze seznamu povolených klientských certifikátů.
Server pak spojení s její klientskou aplikací nepřijme.
</Note>

<Note type="info">
Server i klient mohou používat:

- certifikátem ve formátu `.crt`, `.cer` nebo `.pem`
- soukromým klíčem ve formátu `.key` nebo `.pem`
</Note>

<Note type="question">

<NoteTitle toggles="true">

##### Co znamenají argumenty příkazu?
</NoteTitle>

<Table>
    <Thead>
        <Tr>
            <Th>Argument</Th>
            <Th>Popis</Th>
        </Tr>
    </Thead>
    <Tbody>
        <Tr>
            <Td>`-CA`</Td>
            <Td>určuje soubor s certifikátem <Term name="certificate authority">certifikační autority</Term></Td>
        </Tr>
        <Tr>
            <Td>`-CAkey`</Td>
            <Td>určuje soubor se <Term name="private key">soukromým klíčem</Term> <Term name="certificate authority">certifikační autority</Term></Td>
        </Tr>
        <Tr>
            <Td>`-in`</Td>
            <Td>určuje soubor se [žádostí o podepsání](#žádost-o-podepsání-certifikátu)</Td>
        </Tr>
        <Tr>
            <Td>`-days`</Td>
            <Td>
                určuje počet dní platnosti certifikátu. Po uplynutí této doby certifikát vyprší a server
                ani klient ho nepřijmou.
            </Td>
        </Tr>
        <Tr>
            <Td>`-extfile`</Td>
            <Td>určuje soubor s popisem domény</Td>
        </Tr>
        <Tr>
            <Td>`-out`</Td>
            <Td>
                název souboru, kam se uloží vygenerovaný <Term name="certificate">certifikát</Term> s veřejným klíčem
            </Td>
        </Tr>
    </Tbody>
</Table>
</Note>

## Vzájemné TLS

Všechna API včetně gRPC (a tedy i <SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/EvitaClient.java</SourceClass>)
podporují autentizaci pomocí [vzájemného TLS](https://en.wikipedia.org/wiki/Mutual_authentication).
Klient a server si při něm vymění certifikáty a navzájem si ověří identitu.

mTLS nastavíte v konfiguračním souboru <SourceClass>evita_server/src/main/resources/evita-configuration.yaml</SourceClass>
v sekci `api.endpointDefaults.mTLS` nebo v sekci pro konkrétní protokol. Na stejném místě můžete uvést
seznam klientských certifikátů, které server gRPC přijímá. Pokud se klient neprokáže některým z těchto
certifikátů, server jeho spojení odmítne.

V [konfiguraci klienta](../use/connectors/java.md) nastavte cesty k <Term name="certificate">certifikátu</Term> a
<Term name="private key">soukromému klíči</Term>, případně i heslo k soukromému klíči.

Pokud server přijímá spojení z veřejné sítě, doporučujeme používat `mTLS` alespoň do doby, než evitaDB
získá plnohodnotnou autentizaci a autorizaci (viz [#25](https://github.com/FgForrest/evitaDB/issues/25)).
mTLS zvyšuje bezpečnost komunikace ochranou proti řadě útoků.

Příklady útoků, kterým mTLS brání:

- [útok na komunikační trase (on-path attack)](https://www.wallarm.com/what/what-is-an-on-path-attacker)
- [útok prostředníka (man-in-the-middle)](https://en.wikipedia.org/wiki/Man-in-the-middle_attack)
- [podvržení identity (spoofing)](https://en.wikipedia.org/wiki/Spoofing_attack)
- [credential stuffing](https://en.wikipedia.org/wiki/Credential_stuffing)
- [útok hrubou silou](https://en.wikipedia.org/wiki/Brute-force_attack)
- [phishing](https://www.cloudflare.com/learning/access-management/phishing-attack/)

### mTLS s výchozími certifikáty pro vývoj

mTLS je ve výchozím nastavení vypnuté. Pokud ho zapnete, server potřebné certifikáty ve výchozím nastavení
vygeneruje automaticky. Tato varianta je **vhodná pouze pro vývoj**. Pokud je `generateAndUseSelfSigned`
nastavené na `true` (výchozí hodnota), evitaDB při spuštění vygeneruje dva páry klíčů:

1. serverový <Term name="certificate">certifikát</Term> v souboru `server.crt` a jeho <Term name="private key">soukromý klíč</Term> v souboru `server.key`
2. klientský <Term name="certificate">certifikát</Term> v souboru `client.crt` a jeho <Term name="private key">soukromý klíč</Term> v souboru `client.key`

Pokud alespoň jeden endpoint vyžaduje TLS, server zpřístupní veřejný serverový certifikát na `/system/server.crt`
a při startu vypíše jeho URL. Platí to pro vygenerovaný certifikát i pro vlastní certifikát zadaný v nastavení
`certificate.custom.certificate`, když je `generateAndUseSelfSigned` nastavené na `false`.

Server automaticky přidá `client.crt` do seznamu důvěryhodných klientských certifikátů. Pokud používá
automaticky generované certifikáty, jsou `client.crt` a `client.key` dostupné přes endpoint `system`.
Pokud je zapnuté mTLS, server při startu vypíše jejich URL:

```plain
API `system` listening on               http://your-domain:5555/system/
   - server name served at:             http://your-domain:5555/system/server-name
   - server certificate served at:      http://your-domain:5555/system/server.crt
   - client certificate served at:      http://your-domain:5555/system/client.crt
   - client private key served at:      http://your-domain:5555/system/client.key
```

Při spuštění klienta gRPC rozhodují tato nastavení:

- `useGeneratedCertificate`: `true` (výchozí)
- `mtlsEnabled`: `true` (výchozí je `false`)

Při tomto nastavení klient automaticky stáhne výchozí klientský certifikát i soukromý klíč a použije je
ke komunikaci. Tím se ztrácí bezpečnostní přínos `mTLS`. Automatické nastavení slouží k tomu, abyste mohli
celý proces vyzkoušet při lokálním vývoji a odhalit problémy dřív, než se projeví v testovacím nebo produkčním prostředí.

<Note type="warning">

<NoteTitle toggles="true">

##### Jak ověřit identitu serveru?
</NoteTitle>

Porovnáním otisku serverového <Term name="certificate">certifikátu</Term> na serveru a na klientovi ověříte, zda klient
komunikuje se správným serverem a zda jeho certifikát nepodvrhl
[prostředník](https://en.wikipedia.org/wiki/Man-in-the-middle_attack).
Pokud klient stáhne certifikát přes nešifrované HTTP, musí jeho otisk porovnat s otiskem z výpisu při startu
serveru, než začne staženému certifikátu důvěřovat.

**Otisk na straně serveru**

Server při startu vypíše otisk do konzole:

```plain
Server certificate fingerprint: 84:F0:29:87:D8:F5:F6:92:B4:7B:AA:AE:F3:5A:29:A1:C1:86:C4:B2:4D:44:63:6B:2D:F2:AD:75:B7:C6:F2:7E
```

**Otisk na straně klienta**

Klient zapíše otisk přes [nastavenou knihovnu pro logování](run.md#řízení-logování) na úrovni `INFO`:

```plain
16:11:18.712 INFO  i.e.d.EvitaClient - Server's certificate fingerprint: 04:B0:9C:00:FB:32:D8:8A:7A:C9:34:19:5D:90:48:8A:BF:BF:E8:22:32:53:4C:4F:14:E1:EC:FA:C2:99:C3:DD
```
</Note>

### Doporučené nastavení mTLS

Pro každého klienta gRPC nechte vystavit samostatný <Term name="certificate">certifikát</Term> od důvěryhodné <Term name="certificate authority">certifikační autority</Term>
(například [Let's Encrypt](https://letsencrypt.org)) nebo ho vystavte vlastní [samopodepsanou autoritou](#vytvoření-certifikační-autority).
Vypněte `generateAndUseSelfSigned` a v [konfiguraci](configure.md#konfigurace-tls) nastavte serverový
certifikát i jednotlivé klientské certifikáty. Server zpřístupní veřejný serverový certifikát na
`/system/server.crt` a tuto adresu vypíše při startu. Název souboru s vlastním certifikátem adresu nemění.
V tomto režimu server klientské certifikáty ani soukromé klíče neposkytuje. Nastavte je u každého klienta zvlášť.

<Note type="question">

<NoteTitle toggles="true">

##### Lze serverový certifikát a povolené klientské certifikáty změnit bez restartu serveru?
</NoteTitle>

Ano. Server pravidelně kontroluje čas poslední změny souboru se serverovým certifikátem a souborů na cestách
nastavených pro klientské certifikáty. Pokud se některý ze souborů změní, server automaticky načte novou
konfiguraci. Serverový i povolené klientské certifikáty tak můžete měnit za provozu.

</Note>