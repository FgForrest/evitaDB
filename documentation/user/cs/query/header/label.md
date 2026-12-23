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
        povinný řetězcový argument představující název labelu
    </dd>
    <dt>argument:any!</dt>
    <dd>
        povinný argument libovolného typu představující hodnotu labelu,
        lze použít jakýkoli [podporovaný typ](../../use/data-types.md#jednoduché-datové-typy)
    </dd>
</dl>

Tato podmínka `label` umožňuje zadat v hlavičce dotazu jeden název labelu s přiřazenou hodnotou a
propagovat jej do trace generovaného pro daný dotaz. Dotaz může být označen více labely.

Labely jsou také zaznamenány spolu s dotazem v [záznamu provozu](../../operate/observe.md#záznam-provozu) a lze je
použít k vyhledání dotazu v inspekci nebo přehrávání provozu. Labely jsou také připojeny k JFR událostem souvisejícím
s dotazem.

Každý label je dvojice klíč-hodnota připojená k hlavičce dotazu, jak je ukázáno v následujícím příkladu:

<SourceCodeTabs requires="/evita_test/evita_documentation_tests/src/test/resources/META-INF/documentation/evitaql-init.java" langSpecificTabOnly>

[Přiřazení labelů k dotazu](/documentation/user/en/query/header/examples/labels.evitaql)

</SourceCodeTabs>

<Note type="info">

Labely můžete také zadat pomocí HTTP hlaviček ve formátu `X-EvitaDB-Label: <label-name>=<label-value>`.
Více labelů lze nastavit zadáním více hlaviček `X-EvitaDB-Label` v jednom požadavku.

Systém také automaticky přidává některé labely k dotazu, například:

- `ip-address`: IP adresa klienta, který odeslal dotaz (skutečná IP adresa klienta může být propagována pomocí
  hlavičky [X-Forwarded-For](https://developer.mozilla.org/en-US/docs/Web/HTTP/Headers/X-Forwarded-For))
- `uri`: URI klienta, který odeslal dotaz, přítomno pouze pokud je přítomna hlavička [X-Forwarded-Uri](https://developer.mozilla.org/en-US/docs/Web/HTTP/Headers/X-Forwarded-Uri)
- `client-id`: identifikace klienta – viz [clientId](../../use/connectors/java.md#konfigurace)
- `trace-id`: aktuální trace ID, pokud je povoleno [trasování](../../operate/observe.md#trasování)

<LS to="g">Pokud používáte GraphQL API, je zde také label `graphql-operation-name` odvozený z názvu dotazu (pokud je nějaký název definován).</LS>

</Note>

### Kardinalita labelů a export do Promethea

Labely jsou navrženy pro označení dotazu za účelem pozdější identifikace ve tracech a záznamech provozu, kde se očekává a nevadí neomezený
počet různých hodnot – každý trace nebo zaznamenaný dotaz je stejně uložen samostatně.
To však **neplatí** pro [Prometheus metriky](../../operate/observe.md#metriky): každá odlišná kombinace hodnot labelů se stává vlastní časovou řadou,
takže label s neomezenými nebo per-request hodnotami (uživatelské ID, ID relace, časové razítko, celá URL, volný text) by neustále vytvářel nové časové řady a mohl by přetížit Prometheus
a jakýkoli dashboard nad ním postavený.

Z tohoto důvodu se žádný label ve výchozím nastavení do Promethea neexportuje. Operátor může jednotlivé názvy labelů povolit prostřednictvím
nastavení `exportedQueryLabels` v observability API (viz
[Konfigurace observability](../../operate/configure.md#konfigurace-observability)) – názvy labelů jsou libovolné
a volí je operátor, který tím přebírá odpovědnost za udržení jejich hodnot v rozumných mezích. Dokud není název
nakonfigurován, jeho hodnoty jsou viditelné pouze v tracech, záznamech provozu a JFR událostech, nikdy v Prometheu.

Několik systémem automaticky připojovaných labelů s vysokou kardinalitou – `trace-id`, `client-id`, `ip-address`
a `uri` – je rezervováno a nikdy je nelze exportovat do Promethea bez ohledu na konfiguraci. Při výběru labelů k exportu
(nebo při rozhodování, zda je hodnota bezpečná k připojení k dotazu vůbec) udržujte jejich hodnoty omezené a
podobné výčtovým hodnotám – například identifikátor batch úlohy, název REST endpointu nebo metody kontroleru – a nikoli cokoli odvozeného od uživatelského vstupu, identifikátorů požadavků nebo časových razítek.