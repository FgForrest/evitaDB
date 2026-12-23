---
title: Nastavení TLS
perex: Všechny API evitaDB podporují zabezpečenou vrstvu (HTTPS). gRPC je zcela založeno na protokolu HTTP/2, který je binární a vyžaduje šifrování. Z tohoto důvodu všechny externí API evitaDB ve výchozím nastavení fungují na zabezpečeném protokolu, aby byla zajištěna jednotná úroveň bezpečnosti.
date: '1.3.2023'
author: Bc. Tomáš Pozler
proofreading: done
translated: 'true'
commit: '5b3889243f9c6cc88c5bc7360875a72804d1126e'
---
<UsedTerms>
    <h4>Použité pojmy</h4>
   <dl>
      <dt>certificate authority</dt>
      <dd>
         certifikační autorita je entita, která uchovává, podepisuje a vydává digitální certifikáty. Digitální certifikát
         potvrzuje vlastnictví veřejného klíče jmenovaným subjektem certifikátu. To umožňuje ostatním (důvěřujícím stranám)
         spoléhat se na podpisy nebo na tvrzení týkající se soukromého klíče, který odpovídá certifikovanému veřejnému klíči.
         CA funguje jako důvěryhodná třetí strana—důvěryhodná jak pro subjekt (vlastníka) certifikátu, tak pro stranu,
         která se na certifikát spoléhá. [zdroj](https://en.wikipedia.org/wiki/Certificate_authority)
      </dd>
      <dt>certificate</dt>
      <dd>
         certifikát je elektronický dokument používaný k prokázání platnosti veřejného klíče a obsahuje veřejný klíč
         spolu s mnoha dalšími informacemi [zdroj](https://en.wikipedia.org/wiki/Public_key_certificate)
      </dd>
      <dt>private key</dt>
      <dd>
         soukromý klíč je utajovaná část páru veřejný/soukromý klíč – nikdy nesmí opustit zabezpečený perimetr.
         Entita, která se prokazuje soukromým klíčem, je považována za autentickou – soukromý klíč je podobný občanskému průkazu
         [více zde](https://en.wikipedia.org/wiki/Public-key_cryptography)
      </dd>
      <dt>public key</dt>
      <dd>
         veřejný klíč je druhou částí páru veřejný/soukromý klíč – může být volně distribuován a jeho vlastnictví
         nezakládá žádný nárok, slouží pouze k ověření pravosti soukromého klíče
         [více zde](https://en.wikipedia.org/wiki/Public-key_cryptography)
      </dd>
   </dl>
</UsedTerms>

<Note type="question">

<NoteTitle toggles="true">

##### Jak je možné, že jsem nemusel konfigurovat žádný certifikát a vše „prostě“ funguje hned po spuštění?
</NoteTitle>

Nechceme zbytečně komplikovat situaci vývojářům a nováčkům, ale to neznamená, že výchozí chování je bezpečné, protože být nemůže.
Server evitaDB automaticky generuje samopodepsaný <Term name="certificate">serverový certifikát</Term>.
Tento certifikát nebude klienty považován za důvěryhodný, pokud je k tomu nedonutíte. Obvykle stačí jen přepnout několik přepínačů
a pro vývojové účely to stačí. Pro produkční prostředí důrazně doporučujeme vydat vlastní <Term>certifikát</Term>
pomocí autority [Let's Encrypt](https://letsencrypt.org), což lze automatizovat a je to dnes součástí všech důvěryhodných řetězců certifikátů.

</Note>

Pokud se v práci s certifikáty vyznáte, můžete přeskočit celou kapitolu [vytvoření certifikátu](#vytvoření-certifikátu)
a přejít na [konfiguraci](configure.md#konfigurace-tls) nebo si přečíst o podpoře [mTLS](#vzájemné-tls) pro
protokol gRPC.

## Vytvoření certifikátu

Potřebujete <Term>certifikát</Term> k prokázání své identity, ať už jste server nebo klient.

Certifikáty lze rozdělit do dvou skupin podle podpisu certifikátu:

- Certifikáty podepsané veřejně důvěryhodnou kořenovou certifikační autoritou
- Certifikáty podepsané soukromou certifikační autoritou

### Veřejně důvěryhodná certifikační autorita

<Term>Certifikát</Term> si můžete koupit od komerčních <Term name="certificate authority">certifikačních autorit</Term>,
nebo si jej můžete zdarma vygenerovat pomocí [Let's Encrypt](https://letsencrypt.org). O tomto procesu najdete na webu
spoustu informací, takže jej zde nebudeme duplikovat. Pro vygenerování bezplatného serverového certifikátu postupujte
podle instrukcí na [stránkách Certbot](https://certbot.eff.org/).

### Samopodepsaná certifikační autorita

V tomto průvodci se zaměříme na druhou skupinu: samopodepsané certifikáty. Při použití [mTLS](#vzájemné-tls) je
nutné, aby měl server přístup k <Term>certifikační autoritě</Term>, která mu důvěřuje, a aby klienti, kteří
prokazují svou identitu <Term>certifikátem</Term> vydaným touto autoritou, umožnili komunikaci.

Pro vygenerování certifikátu použijeme nástroj [OpenSSL](https://www.openssl.org/). Je předinstalován na mnoha
distribucích Linuxu, stejně jako na novějších verzích systému MacOS. Na operačních systémech Windows je potřeba
nástroj stáhnout a nainstalovat.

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

Pro vytvoření <Term>certifikační autority</Term> spusťte následující příkaz:

```shell
openssl req -x509 \
        -newkey rsa:2048 \
        -keyout rootCA.key \
        -out rootCA.crt \
        -days 365
```

Vygeneruje se <Term>certifikát</Term> `rootCA.crt` a <Term>soukromý klíč</Term> `rootCA.key` pro
<Term>certifikační autoritu</Term> (po potvrzení budete muset zadat heslo).

<Note type="warning">
Po spuštění příkazů v krocích 1 a 2 musíte zadat heslo – pokud chcete nešifrovaný certifikát bez hesla,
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
            <Td>vytvoří x509 certifikát – dle standardu, který definuje formát digitálních
                certifikátů používaných v SSL/TLS spojeních</Td>
        </Tr>
        <Tr>
            <Td>`-newkey cipher:bits`</Td>
            <Td>
                určuje použitý [šifrovací algoritmus](https://en.wikipedia.org/wiki/RSA_(cryptosystem)) a jeho složitost,
                všechny podporované šifry lze vypsat příkazem `openssl ciphers`
            </Td>
        </Tr>
        <Tr>
            <Td>`-days`</Td>
            <Td>
                určuje počet dní, po které je certifikát platný; po uplynutí této doby je certifikát
                považován za neplatný a server i klient s ním odmítnou pracovat
            </Td>
        </Tr>
        <Tr>
            <Td>`-keyout`</Td>
            <Td>
                název souboru, kam se uloží <Term>soukromý klíč</Term>
            </Td>
        </Tr>
        <Tr>
            <Td>`-out`</Td>
            <Td>
                název souboru, kam se uloží <Term>certifikát</Term> s veřejným klíčem
            </Td>
        </Tr>
    </Tbody>
</Table>
</Note>

#### Žádost o podepsání certifikátu

Nyní je třeba vytvořit textový soubor s názvem `domain.ext` s následujícím obsahem. V sekci DNS nahraďte `[domain]`
názvem domény (nebo [více doménami](https://easyengine.io/wordpress-nginx/tutorials/ssl/multidomain-ssl-subject-alternative-names/)),
na kterých budete provozovat server evitaDB:

```plain
authorityKeyIdentifier=keyid,issuer
basicConstraints=CA:FALSE
subjectAltName = @alt_names
[alt_names]
DNS.1 = [domain]
```

Poté je nutné vytvořit žádost o podepsání certifikátu `domain.csr` pomocí následujícího příkazu:

```shell
openssl req -newkey rsa:2048 \
        -keyout domain.key \
        -out domain.csr
```

Vygeneruje se <Term>soukromý klíč</Term> `domain.key` pro klienta a žádost `domain.csr` k podepsání
<Term>certifikační autoritou</Term> (po potvrzení budete muset zadat heslo)

Nyní jste připraveni na poslední krok.

#### Vydání podepsaného certifikátu

Nakonec jste připraveni vygenerovat podepsaný certifikát, který můžete použít pro server evitaDB nebo pro některého z klientů,
pokud je povolen [mTLS](#vzájemné-tls).

Vygenerujte nový <Term>certifikát</Term> podepsaný [certifikační autoritou](#vytvoření-certifikační-autority)
reprezentovanou `rootCA.crt` a jejím <Term>soukromým klíčem</Term> `rootCA.key` pomocí následujícího příkazu:

```shell
openssl x509 -req -CA rootCA.crt -CAkey rootCA.key \
        -in domain.csr -out domain.crt -days 365 \
        -extfile domain.ext
```

Tento příkaz můžete opakovat vícekrát pro vygenerování různých certifikátů jak pro server, tak pro každého z klientů.

<Note type="warning">
Nepoužívejte stejný podepsaný certifikát pro server i klienta! Nepoužívejte stejný certifikát pro různé klienty!
Každá entita v komunikaci musí být reprezentována (identifikována) jiným certifikátem.

Pokud se budete řídit těmito doporučeními, budete moci odmítnutí každého klienta řídit zvlášť. Pokud vydáte certifikát
pro klienta třetí strany a vaše smlouva s ním skončí, můžete jednoduše jeho certifikát odstranit ze seznamu povolených
klientských certifikátů a efektivně tak zastavit komunikaci s jeho klientskou aplikací.
</Note>

<Note type="info">
Jak server, tak klient mohou být vybaveni:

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
            <Td>identifikuje veřejnou část <Term>certifikační autority</Term></Td>
        </Tr>
        <Tr>
            <Td>`-CAkey`</Td>
            <Td>identifikuje <Term>soukromý klíč</Term> <Term>certifikační autority</Term></Td>
        </Tr>
        <Tr>
            <Td>`-in`</Td>
            <Td>identifikuje [žádost o podepsání](#preparing-certificate-signing-request), která řídí operaci</Td>
        </Tr>
        <Tr>
            <Td>`-days`</Td>
            <Td>
                určuje počet dní, po které je certifikát platný; po uplynutí této doby je certifikát
                považován za neplatný a server i klient s ním odmítnou pracovat
            </Td>
        </Tr>
        <Tr>
            <Td>`-extfile`</Td>
            <Td>identifikuje soubor s popisem domény</Td>
        </Tr>
        <Tr>
            <Td>`-out`</Td>
            <Td>
                název souboru, kam se uloží vygenerovaný <Term>certifikát</Term> s veřejným klíčem
            </Td>
        </Tr>
    </Tbody>
</Table>
</Note>

## Vzájemné TLS

Všechny API – včetně gRPC, a tedy i <SourceClass>evita_external_api/evita_external_api_grpc/client/src/main/java/io/evitadb/driver/EvitaClient.java</SourceClass>,
nabízí také možnost autentizace pomocí [vzájemného TLS](https://en.wikipedia.org/wiki/Mutual_authentication), při kterém
si klient a server ověřují svou identitu výměnou certifikátů.

mTLS lze ovládat v konfiguračním souboru <SourceClass>evita_server/src/main/resources/evita-configuration.yaml</SourceClass>
v sekci `api.endpointDefaults.mTLS` (nebo v konkrétní sekci pro každý protokol zvlášť). Na stejném místě lze
nastavit seznam klientských certifikátů, které mají povolenou komunikaci s gRPC serverem.
Klient, který se neprokáže akceptovaným certifikátem, bude serverem odmítnut.

Klient musí v [konfiguraci](../use/connectors/java.md) nastavit cestu ke svému <Term>certifikátu</Term>,
<Term>soukromému klíči</Term> a případně heslu k soukromému klíči.

Doporučujeme používat `mTLS`, pokud je komunikace povolena z veřejné domény, alespoň do doby, než bude v evitaDB
implementována plnohodnotná autentizace a autorizace (viz issue [#25](https://github.com/FgForrest/evitaDB/issues/25)).
mTLS zabraňuje velkému množství útoků a tím zvyšuje bezpečnost komunikace.

Příklady útoků, kterým mTLS brání:

- [on-path attack](https://www.wallarm.com/what/what-is-an-on-path-attacker)
- [man in the middle](https://en.wikipedia.org/wiki/Man-in-the-middle_attack)
- [spoofing](https://en.wikipedia.org/wiki/Spoofing_attack)
- [credential stuffing](https://en.wikipedia.org/wiki/Credential_stuffing)
- [brute force attack](https://en.wikipedia.org/wiki/Brute-force_attack)
- [phishing](https://www.cloudflare.com/learning/access-management/phishing-attack/)

### Výchozí chování mTLS (nebezpečné)

mTLS není ve výchozím stavu povoleno. Pokud jej povolíte, potřebné certifikáty budou vygenerovány automaticky, ale stále
to **není bezpečné** a mělo by být použito pouze při vývoji. Když je evitaDB spuštěna a `generateAndUseSelfSigned` je
nastaveno na `true` (výchozí), vygenerují se dva páry veřejného/soukromého klíče:

1. serverový <Term>certifikát</Term> v souboru `server.crt` a jeho <Term>soukromý klíč</Term> v souboru `server.key`
2. klientský <Term>certifikát</Term> v souboru `client.crt` a jeho <Term>soukromý klíč</Term> v souboru `client.key`

Kdykoli alespoň jeden endpoint vyžaduje TLS, veřejný serverový certifikát je dostupný na `/system/server.crt` a
jeho URL je vypsána při startu. To platí jak pro generované certifikáty, tak pro vlastní certifikát nastavený
pomocí `certificate.custom.certificate`, když je `generateAndUseSelfSigned` nastaveno na `false`.

`client.crt` je automaticky přidán do seznamu důvěryhodných klientských certifikátů. Pouze v generovaném režimu jsou
`client.crt` a `client.key` dostupné ke stažení pomocí endpointu `system`. Jejich URL jsou vypsány při povolení mTLS.
Uvidíte je při startu serveru evitaDB:

```plain
API `system` listening on               http://your-domain:5555/system/
   - server name served at:             http://your-domain:5555/system/server-name
   - server certificate served at:      http://your-domain:5555/system/server.crt
   - client certificate served at:      http://your-domain:5555/system/client.crt
   - client private key served at:      http://your-domain:5555/system/client.key
```

Když klient gRPC startuje a má následující nastavení:

- `useGeneratedCertificate`: `true` (výchozí)
- `mtlsEnabled`: `true` (výchozí je `false`)

Automaticky stáhne výchozí klientský certifikát spolu se soukromým klíčem a použije jej pro komunikaci. Jsme si vědomi,
že toto **není bezpečné** a popírá logiku `mTLS`, ale umožňuje nám to otestovat celý proces a předejít problémům
v testovacím/produkčním prostředí. Pro lokální vývojové prostředí je to však dostačující a umožňuje testovat funkčnost mTLS.

<Note type="warning">

<NoteTitle toggles="true">

##### Jak můžeme ověřit integritu komunikace?
</NoteTitle>

Pokud potřebujete ověřit, že klient komunikuje se serverem přímo bez jakéhokoli
[man-in-the-middle](https://en.wikipedia.org/wiki/Man-in-the-middle_attack), můžete zkontrolovat otisky
serverového <Term>certifikátu</Term> jak na straně serveru, tak na straně klienta.
Pokud klient stahuje serverový certifikát přes prostý HTTP, musí ověřit stažený certifikát proti
otisku vypsanému serverem při startu, než mu začne důvěřovat.

**Otisk na straně serveru**

Otisk je vypsán do konzole při startu serveru – vypadá takto:

```plain
Server certificate fingerprint: 84:F0:29:87:D8:F5:F6:92:B4:7B:AA:AE:F3:5A:29:A1:C1:86:C4:B2:4D:44:63:6B:2D:F2:AD:75:B7:C6:F2:7E
```

**Otisk na straně klienta**

Klient vypíše otisk pomocí [nastavené knihovny pro logování](run.md#řízení-logování) na úrovni `INFO` v tomto tvaru:

```plain
16:11:18.712 INFO  i.e.d.EvitaClient - Server's certificate fingerprint: 04:B0:9C:00:FB:32:D8:8A:7A:C9:34:19:5D:90:48:8A:BF:BF:E8:22:32:53:4C:4F:14:E1:EC:FA:C2:99:C3:DD
```
</Note>

### Doporučené použití mTLS (bezpečné)

Pro každého klienta gRPC vygenerujte vlastní <Term>certifikát</Term> pomocí důvěryhodné <Term>certifikační autority</Term>
(například [Let's Encrypt](https://letsencrypt.org)), nebo vlastní [samopodepsané autority](#vytvoření-certifikační-autority).
Vypněte `generateAndUseSelfSigned` a nastavte serverový certifikát i každý z klientských certifikátů v
[konfiguraci](configure.md#konfigurace-tls). Veřejný serverový certifikát je poskytován a inzerován na
`/system/server.crt`; název vlastního certifikátu nevytváří další URL ke stažení. Klientské certifikáty
a soukromé klíče se v tomto režimu nerozšiřují a musí být nastaveny na každém klientovi zvlášť.

<Note type="question">

<NoteTitle toggles="true">

##### Lze serverový certifikát a povolené klientské certifikáty změnit bez restartu serveru?
</NoteTitle>

Ano, můžete změnit serverový certifikát i platné klientské certifikáty bez restartu serveru. Server
pravidelně kontroluje časové značky posledních změn serverového certifikátu a seznamu cest nastavených pro
klientské certifikáty. Pokud se některý z těchto souborů změní, server automaticky načte novou konfiguraci.
To vám umožní měnit serverový i klientské certifikáty bez nutnosti server zastavovat.

</Note>