---
title: Štítek
date: '12.12.2024'
perex: Štítky umožňují označit dotaz pro pozdější identifikaci.
author: Ing. Jan Novotný
proofreading: done
preferredLang: evitaql
translated: 'true'
commit: d2563bebc949a2dee1199cdfee4716e7ae0a3c68
---
## Label

```evitaql-syntax
label(
    argument:string!,
    argument:any!
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        povinný řetězcový argument s názvem štítku
    </dd>
    <dt>argument:any!</dt>
    <dd>
        povinný argument s hodnotou štítku,
        lze použít jakýkoli [podporovaný typ](../../use/data-types.md#jednoduché-datové-typy)
    </dd>
</dl>

Omezení `label` přidá do hlavičky dotazu jeden štítek s názvem a hodnotou. Štítek se přenese i do stopy dotazu.
Dotazu můžete přiřadit více štítků.

Štítky se spolu s dotazem ukládají do [záznamu provozu](../../operate/observe.md#záznam-provozu). Podle štítku
můžete dotaz dohledat při prohlížení nebo přehrávání provozu. Štítky najdete také v událostech JFR souvisejících
s dotazem.

Každý štítek je dvojice klíče a hodnoty v hlavičce dotazu, jak ukazuje následující příklad:

<SourceCodeTabs requires="/evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Přiřazení štítků k dotazu](/documentation/user/en/query/header/examples/labels.evitaql)

</SourceCodeTabs>

<Note type="info">

Štítky můžete zadat i v hlavičkách HTTP ve formátu `X-EvitaDB-Label: <label-name>=<label-value>`.
V jednom požadavku můžete poslat více hlaviček `X-EvitaDB-Label`, a tím nastavit více štítků.

Některé štítky přidává k dotazu automaticky systém, například:

- `ip-address`: IP adresa klienta, který odeslal dotaz (skutečnou IP adresu klienta lze předat v hlavičce
  [X-Forwarded-For](https://developer.mozilla.org/en-US/docs/Web/HTTP/Headers/X-Forwarded-For))
- `uri`: URI klienta, který odeslal dotaz, pokud požadavek obsahuje hlavičku [X-Forwarded-Uri](https://developer.mozilla.org/en-US/docs/Web/HTTP/Headers/X-Forwarded-Uri)
- `client-id`: identifikátor klienta – viz [clientId](../../use/connectors/java.md#konfigurace)
- `trace-id`: identifikátor aktuální stopy, pokud je zapnuté [trasování](../../operate/observe.md#trasování)

<LS to="g">Pokud používáte API GraphQL a dotaz má název, systém z něj odvodí štítek `graphql-operation-name`.</LS>

</Note>

### Kardinalita štítků a export do Promethea

Štítky slouží k pozdějšímu dohledání dotazu ve stopách a záznamech provozu. Počet různých hodnot tu může být
neomezený, protože každá stopa i každý zaznamenaný dotaz se ukládají samostatně.
To však **neplatí** pro [metriky Promethea](../../operate/observe.md#metriky). Každá kombinace hodnot štítků tvoří
samostatnou časovou řadu. Hodnoty z neomezené množiny nebo specifické pro každý požadavek (ID uživatele či relace,
časové razítko, celá URL, volný text) by stále vytvářely nové řady a mohly přetížit Prometheus i jeho přehledy.

Proto se ve výchozím nastavení do Promethea neexportuje žádný štítek. Správce může povolit export jednotlivých
štítků podle názvu v nastavení `exportedQueryLabels` v API pro monitoring (viz
[Konfigurace observability](../../operate/configure.md#konfigurace-observability)). Názvy si správce volí sám
a odpovídá za to, že počet jejich různých hodnot zůstane omezený. Dokud název nepovolí, hodnoty štítku najde jen
ve stopách, záznamech provozu a událostech JFR.

Automatické štítky s vysokou kardinalitou `trace-id`, `client-id`, `ip-address` a `uri` jsou rezervované.
Do Promethea je nelze exportovat bez ohledu na konfiguraci. Při výběru štítků k exportu i při rozhodování,
zda hodnotu vůbec připojit k dotazu, volte hodnoty z omezeného výčtu, například identifikátor dávkové úlohy,
název endpointu REST nebo metody kontroleru. Vyhněte se hodnotám odvozeným z uživatelského vstupu,
identifikátorů požadavků nebo časových razítek.