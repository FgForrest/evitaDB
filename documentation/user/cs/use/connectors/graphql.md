---
title: GraphQL
perex: GraphQL je open-source jazyk pro dotazování a manipulaci s daty pro API, který poskytuje silnou alternativu k REST tím, že umožňuje klientům přesně specifikovat, jaká data potřebují, čímž snižuje nadměrné nebo nedostatečné načítání dat. Vyvinutý společností Facebook v roce 2012 a open-sourcovaný v roce 2015 umožňuje deklarativní načítání dat, kdy si klient může vyžádat přesně to, co potřebuje, a dostane právě to.
date: '21.3.2023'
author: Lukáš Hornych
preferredLang: graphql
translated: 'true'
commit: ba616bb27bec73466eba3bf073aef71c3f5c5f38
---
<LS to="e,j,c,r">
Tato kapitola popisuje GraphQL protokol pro evitaDB a nedává smysl pro jiné jazyky. Pokud vás zajímají
detaily implementace GraphQL, změňte prosím preferovaný jazyk v pravém horním rohu.
</LS>
<LS to="g">
[GraphQL](https://graphql.org/) API bylo vyvinuto tak, aby uživatelům umožnilo snadno dotazovat doménově specifická data z
evitaDB s vysokou mírou přizpůsobení dotazů a se samo-dokumentačními vlastnostmi, které GraphQL API poskytují.

Hlavní myšlenkou naší implementace GraphQL API je, že schéma API je dynamicky generováno na základě
[interních schémat](/documentation/user/en/use/schema.md) evitaDB. To znamená, že uživatelé vidí pouze data, která
mohou skutečně získat. Nevidí žádné obecné řetězce názvů. Například pokud jste v evitaDB definovali
entitu `Product` s atributy `code` a `name`, GraphQL API vám umožní dotazovat pouze tyto dva atributy
následujícím způsobem:

```graphql
getProduct {
    attributes {
        code
        name
    }
}
```

a navíc budou mít datové typy, které odpovídají těm, které jsou specifikovány v evitaDB, a ne nějaké obecné
typy.

## Instance GraphQL API

<UsedTerms>
    <h4>Použité pojmy</h4>
    <dl>
        <dt>catalog data API</dt>
        <dd>
			Instance GraphQL API, která poskytuje způsoby, jak dotazovat a aktualizovat skutečná data (typicky entity a související data)
            jednoho katalogu.

	        Vzor URL: `/gql/{catalog-name}`
        </dd>
        <dt>catalog schema API</dt>
        <dd>
            Instance GraphQL API, která poskytuje způsoby, jak získat a upravit vnitřní strukturu jednoho katalogu.

	        Vzor URL: `/gql/{catalog-name}/schema`
        </dd>
        <dt>system API</dt>
        <dd>
            Instance GraphQL API, která poskytuje způsoby, jak spravovat samotnou evitaDB.

            Vzor URL: `/gql/system`
        </dd>
    </dl>
</UsedTerms>

Neexistuje jedna jediná instance GraphQL API pro celou instanci evitaDB. Místo toho má každý [katalog](/documentation/user/en/use/data-model.md#catalog)
evitaDB své vlastní GraphQL API (ve skutečnosti má každý katalog dvě instance GraphQL
API, ale o tom později) na své vlastní URL pouze s daty z daného katalogu.
Navíc existuje další instance GraphQL API, která je vyhrazena pro administraci evitaDB
(např. vytváření nových katalogů, odstraňování existujících katalogů), která se nazývá <Term>systémové API</Term>.

Každá URL instance GraphQL API začíná `/gql`, následovanou URL-formátovaným názvem katalogu pro konkrétní
katalogová API, nebo rezervovaným klíčovým slovem `system` pro výše zmíněné <Term>systémové API</Term>. Pro každý katalog existuje
<Term>rozhraní API katalogových dat</Term> umístěné na základní URL `/gql/{catalog name}` a <Term>catalog schema API</Term> umístěné na
URL `/gql/{catalog name}/schema`. <Term>rozhraní API katalogových dat</Term> slouží k získávání a aktualizaci skutečných dat daného katalogu.
<Term>catalog schema API</Term> je spíše "introspekční" API, protože umožňuje uživatelům zobrazit a upravit interní schémata evitaDB,
což následně ovlivňuje schéma GraphQL API.

Každá instance GraphQL API podporuje pouze HTTP metodu `POST` pro provádění dotazů a mutací.

### Získání GraphQL schématu

Každá instance GraphQL API podporuje standardní [introspekční schopnosti](https://graphql.org/learn/introspection/) pro rekonstrukci schématu GraphQL.
Kromě toho každá instance podporuje získání rekonstruovaného GraphQL schématu ve formátu DSL pomocí
HTTP požadavku `GET` na URL instance. Například pro získání GraphQL schématu katalogu `fashion` můžete provést
následující HTTP požadavek:
```http request
GET /gql/fashion
```

<Note type="info">

<NoteTitle toggles="true">

##### Význam metody `GET` ve specifikaci GraphQL
</NoteTitle>

Jsme si vědomi, že tato implementace není správným způsobem použití metody `GET` podle specifikace GraphQL.
Nicméně jsme se rozhodli pro tuto implementaci, protože stejný přístup používáme pro získávání OpenAPI specifikací REST API.
Také neplánujeme podporovat provádění dotazů a mutací pomocí metody `GET`, protože to zahrnuje zbytečné
escapování dotazovacího řetězce a podobně.

</Note>

<Note type="example">

<NoteTitle toggles="true">

##### Jaké URL budou vystaveny pro sadu definovaných katalogů?
</NoteTitle>

Představte si, že máte katalogy `fashion` a `electronics`. evitaDB by vystavila následující instance GraphQL API, každou
s vlastním relevantním GraphQL schématem:

- `/gql/fashion` - <Term>API katalogových dat</Term> pro dotazování nebo aktualizaci skutečných dat katalogu `fashion`
- `/gql/fashion/schema` - <Term>catalog schema API</Term> pro zobrazení a úpravu vnitřní struktury katalogu `fashion`
- `/gql/electronics` - <Term>rozhraní API katalogových dat</Term> pro dotazování nebo aktualizaci skutečných dat katalogu `electronics`
- `/gql/electronics/schema` - <Term>catalog schema API</Term> pro zobrazení a úpravu vnitřní struktury katalogu `electronics`
- `/gql/system` - <Term>systémové API</Term> pro správu samotné evitaDB

</Note>

## Struktura API

### Struktura katalogových datových API

Jedno <Term>rozhraní API katalogových dat</Term> pro jeden katalog obsahuje jen několik typů dotazů a mutací, ale většina z nich je "duplikována" pro
každou [kolekci](/documentation/user/en/use/data-model.md#collection) v rámci daného katalogu.
Každý dotaz nebo mutace pak přijímá argumenty a vrací data specifická pro danou kolekci a [její schéma](/documentation/user/en/use/schema.md#entity).

Kromě uživatelsky definovaných kolekcí existuje v GraphQL API pro každý katalog "virtuální" zjednodušená kolekce s názvem `entity`,
která umožňuje uživatelům získávat entity podle globálních atributů bez znalosti cílové kolekce. Kolekce `entity`
má však pouze omezenou sadu dostupných dotazů.

#### Model

Schéma se skládá především z:

- dynamických objektových typů entit
  - samostatné objektové typy pro každou kolekci na základě interního schématu evitaDB
- vstupních typů pro dotazovací omezení
  - kontejnery pro dotazování entit na základě definic omezení evitaDB a interního schématu evitaDB
- společných pomocných typů
  - enumy, mutace, atd.

##### Znovupoužitelnost

I když je většina typů generována na základě uživatelsky definovaného schématu bez vzájemných vazeb, existují některé
oblasti, kde můžeme automaticky vypočítat znovupoužitelné rozhraní (interface) typy. To může výrazně pomoci klientskému kódu
vytvářet znovupoužitelné komponenty.

Znovupoužitelné interface typy lze nalézt v:

**Datové bloky**. Existují dvě základní implementace: stránkované seznamy
a strip seznamy. Obvykle entity a reference implementují své vlastní rozšíření těchto rozhraní.

**Reference na entity** jsou rozděleny do několika úrovní rozhraní a objektových typů na základě rozsahu zobecnění:

- obecná reference na libovolnou entitu
  - lze přistupovat z jakékoliv entity reference
- reference na konkrétní entitu (např. `Category`)
  - lze přistupovat z jakékoliv entity reference, která cílí na daný typ entity
- reference na konkrétní entitu se sadou atributů a skupinou
  - lze přistupovat z jakékoliv entity reference, která cílí na takovou sadu dat
- konkrétní reference mezi konkrétní zdrojovou entitou a cílovou entitou (např. `Product` -> `ParameterValues`)
  - lze přistupovat pouze z konkrétní zdrojové entity

<Note type="info">

<NoteTitle toggles="true">

##### Příklad hierarchie rozhraní referencí na entity
</NoteTitle>

Následující diagram ukazuje hierarchii rozhraní referencí na entity pro entitu `ParameterValues`, na kterou odkazuje entita `Product`.

```mermaid
classDiagram
  class Reference {
    <<interface>>
    int referencePrimaryKey
  }
  class ParameterValuesReference {
    <<interface>>
    ParameterValue referencedEntity
  }
  class ParameterValuesXYZReferenceAttributes {
    <<interface>>
    String a
    String b
  }
  class ParameterValuesXYZReference {
    <<interface>>
    Parameter groupEntity
    ParameterValuesXYZReferenceAttributes attributes
  }
  class ProductParameterValuesReferenceAttributes {
  }
  class ProductParameterValuesReference {
    ProductParameterValuesAttributes attributes
  }
  ProductParameterValuesReference : Attributes field is overridden with entity specific extension

  Reference <|-- ParameterValuesReference

  ParameterValuesReference <|-- ParameterValuesXYZReference

  ParameterValuesXYZReferenceAttributes <|-- ProductParameterValuesReferenceAttributes
  ParameterValuesXYZReference <|-- ProductParameterValuesReference

  class PaginatedList {
    <<interface>>
  }

  class ReferencePage {
    <<interface>>
    Reference[] data
  }
  PaginatedList <|-- ReferencePage

  class ParameterValuesReferencePage {
    <<interface>>
    ParameterValuesReference[] data
  }
  ReferencePage <|-- ParameterValuesReferencePage

  class ParameterValuesXYZReferencePage {
    <<interface>>
    ParameterValuesXYZReference[] data
  }
  ParameterValuesReferencePage <|-- ParameterValuesXYZReferencePage

  class StripList {
    <<interface>>
  }

  class ReferenceStrip {
    <<interface>>
    Reference[] data
  }
  StripList <|-- ReferenceStrip

  class ParameterValuesReferenceStrip {
    <<interface>>
    ParameterValuesReference[] data
  }
  ReferenceStrip <|-- ParameterValuesReferenceStrip

  class ParameterValuesXYZReferenceStrip {
    <<interface>>
    ParameterValuesXYZReference[] data
  }
  ParameterValuesReferenceStrip <|-- ParameterValuesXYZReferenceStrip

  class ProductParameterValuesReferencePage {
    ProductParameterValuesReference[] data
  }
  ParameterValuesXYZReferencePage <|-- ProductParameterValuesReferencePage

  class ProductParameterValuesReferenceStrip {
    ProductParameterValuesReference[] data
  }
  ParameterValuesXYZReferenceStrip <|-- ProductParameterValuesReferenceStrip
```
</Note>

Aby bylo možné znovu použít i inline filtrování a řazení referencí, je pro každou kombinaci názvu reference, typu referencované entity, sady atributů a skupiny generováno rozhraní `With*Reference`. Každá zdrojová entita pak
implementuje takové rozhraní, které odpovídá její definici reference.

<Note type="info">

<NoteTitle toggles="true">

##### Příklad hierarchie rozhraní `With*Reference`
</NoteTitle>

Následující diagram ukazuje hierarchii rozhraní `With*Reference` pro entitu `ParameterValues` dostupnou na entitě `Product`.

```mermaid
classDiagram

    class WithParameterValuesXYZ1Reference {
        <<interface>>
        ParameterValuesXYZReference[] parameterValues
        ParameterValuesXYZReferencePage parameterValuesPage
        ParameterValuesXYZReferenceStrip parameterValuesStrip
    }

    class Product {
        ProductParameterValuesReference[] parameterValues
        ProductParameterValuesReferencePage parameterValuesPage
        ProductParameterValuesReferenceStrip parameterValuesStrip
    }

    WithParameterValuesXYZ1Reference <|-- Product
```

</Note>

<Note type="info">

Zkoumáme další místa, kde bychom mohli generovat znovupoužitelné interface typy na základě reálných případů použití.
Nechceme schéma API zbytečně komplikovat jen kvůli této možnosti.

</Note>

#### Stabilita hashovaných názvů typů

Některé sdílené typy referencí nesou v názvu hash (například `WithImage<hash>Reference`). Hash je odvozen
z *šablony* – první reference s danou definicí, nalezené procházením kolekcí v pořadí jejich vytvoření a v rámci kolekce referencí v pořadí jejich názvů. Tyto názvy:

- jsou stabilní napříč restarty, změnami schématu a nahrazením katalogu,
- změní se pouze tehdy, když se jiná reference stane první výskytem definice – první je odstraněna,
  přejmenována nebo se její definice odchýlí od ostatních, nebo je do stejné kolekce přidána reference s nižším názvem a stejnou definicí,
- jsou stejné ve dvou katalozích se stejným schématem pouze tehdy, pokud byly jejich kolekce vytvořeny ve stejném pořadí.

V klientském kódu preferujte názvy bez hashe (`ProductImageReference`, `ImageReference`, `Reference`).
  
### Struktura katalogových schémat API

Jedno <Term>catalog schema API</Term> pro jeden katalog obsahuje pouze základní dotazy a mutace pro každou
[kolekci](/documentation/user/en/use/data-model.md#collection) a nadřazený [katalog](/documentation/user/en/use/data-model.md#catalog)
pro získání nebo změnu jeho schématu.

#### Model

Schéma se skládá především z dynamicky generovaných objektových typů reprezentujících různé komponenty schématu.

### Struktura system API

Na <Term>systémové API</Term> není nic zvláštního, pouze sada základních dotazů a mutací.

## Dotazovací jazyk

evitaDB je dodávána s vlastním [dotazovacím jazykem](/documentation/user/en/query/basics.md), pro který má naše GraphQL API vlastní fasádu.
Hlavní rozdíl mezi těmito dvěma je, že původní jazyk evitaDB má obecnou sadu omezení a nezajímá se o konkrétní
strukturu dat [kolekce](/documentation/user/en/use/data-model.md#collection), zatímco
GraphQL verze má stejná omezení, ale přizpůsobená na základě struktury dat [kolekce](/documentation/user/en/use/data-model.md#collection),
aby poskytla konkrétně dostupná omezení pro definovanou datovou strukturu.

Tato vlastní verze dotazovacího jazyka je možná proto, že v našem GraphQL API je schéma dotazovacího jazyka dynamicky generováno
na základě [interních schémat kolekcí](/documentation/user/en/use/schema.md#entity), aby zobrazovalo pouze omezení, která
lze skutečně použít pro dotazování dat (což se také mění podle kontextu vnořených omezení). To také poskytuje argumenty omezení s datovými typy, které odpovídají
interním datům. To pomáhá se samo-dokumentací, protože nemusíte nutně znát
doménový model, jelikož většina GraphQL IDE automaticky doplňuje dostupná omezení ze schématu GraphQL API.

### Syntaxe dotazu a omezení

<MDInclude>[Syntaxe dotazu a omezení](/documentation/user/en/use/connectors/assets/dynamic-api-query-language-syntax.md)</MDInclude>

## Doporučené použití

Naše GraphQL API odpovídají oficiální specifikaci, takže je lze používat jako jakékoliv jiné běžné GraphQL API, tj. se
standardními nástroji. Níže však uvádíme naše doporučení na nástroje atd., které používáme v evitaDB.

### Doporučená IDE

Vyvinuli jsme vlastní GUI nástroj s názvem [evitaLab](https://evitadb.io/blog/09-our-new-web-client-evitalab), který podporuje GraphQL s užitečnými nástroji (např. vizualizace dat).
Obsahuje také další užitečné nástroje pro prozkoumávání instancí evitaDB, nejen pro použití GraphQL API.
Proto je to naše doporučená volba IDE pro naše API.

Pokud však chcete použít obecný GraphQL nástroj, máme doporučení i pro to.
Během vývoje jsme narazili a vyzkoušeli několik nástrojů pro konzumaci GraphQL API, ale jen několik z nich můžeme doporučit.

Pro desktopové IDE pro testování a prozkoumávání GraphQL API se ukázal jako skvělý klient [Altair](https://altairgraphql.dev/). Je to
fantastický desktopový klient pro GraphQL API s vynikajícím doplňováním kódu a pěkným průzkumníkem schématu API.
Můžete také použít obecnější desktopový HTTP klient jako [Insomnia](https://insomnia.rest/), který také obsahuje GraphQL
nástroje s průzkumníkem schématu API, i když omezeným. Lze použít i [Postman](https://www.postman.com/).
Obvykle můžete dokonce použít GraphQL pluginy ve svém kódovacím IDE, např. [IntelliJ IDEA](https://www.jetbrains.com/idea/)
nabízí [GraphQL plugin](https://plugins.jetbrains.com/plugin/8097-graphql), který se pěkně integruje do vašeho workflow,
i když bez dokumentace API jako nabízejí jiné samostatné IDE.

Pokud hledáte webového klienta, kterého můžete integrovat do své aplikace, existuje oficiální lehký
[GraphiQL](https://github.com/graphql/graphiql), který poskytuje všechny základní nástroje, které můžete potřebovat.

Základní myšlenka použití IDE je nejprve získat schéma GraphQL API z jedné z výše zmíněných URL, které
evitaDB vystavuje. Poté prozkoumat schéma API pomocí dokumentace/průzkumníka schématu IDE a začít psát dotaz nebo mutaci, kterou odešlete na server.
V případě např. [Altair](https://altairgraphql.dev/) nemusíte ani ručně prozkoumávat schéma API, protože
Altair, stejně jako mnoho dalších, má doplňování kódu v editoru na základě získaného schématu API.

### Doporučené klientské knihovny

Všechny dostupné knihovny najdete na [oficiálních stránkách GraphQL](https://graphql.org/code/#language-support), kde si můžete
vybrat pro svůj vlastní klientský jazyk. Některé dokonce umí generovat třídy/typy na základě schématu API, které pak můžete použít ve svém kódu.
</LS>