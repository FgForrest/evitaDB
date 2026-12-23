---
title: GraphQL
perex: GraphQL je jazyk s otevřeným zdrojovým kódem pro dotazování a manipulaci s daty pro API, který poskytuje silnou alternativu k REST tím, že umožňuje klientům přesně specifikovat, jaká data potřebují, čímž snižuje nadměrné nebo nedostatečné načítání dat. GraphQL vyvinula společnost Facebook v roce 2012 a jeho zdrojový kód zveřejnila v roce 2015. GraphQL umožňuje deklarativní načítání dat, kdy si klient může vyžádat přesně to, co potřebuje, a dostane právě to.
date: '21.3.2023'
author: Lukáš Hornych
preferredLang: graphql
translated: 'true'
commit: ba616bb27bec73466eba3bf073aef71c3f5c5f38
---
<LS to="e,j,c,r">
Tato kapitola se věnuje protokolu GraphQL v evitaDB. Podrobnosti o jeho implementaci se zobrazí, když v pravém horním
rohu přepnete preferovaný jazyk na GraphQL.
</LS>
<LS to="g">
API [GraphQL](https://graphql.org/) umožňuje snadno získávat z evitaDB data podle konkrétního doménového modelu.
Dotazy si můžete přizpůsobit a přímo ze schématu API zjistíte, jaká data jsou dostupná.

evitaDB generuje schéma GraphQL API dynamicky ze svých [interních schémat](/documentation/user/en/use/schema.md).
Ve schématu API proto vidíte jen data, která můžete skutečně načíst, a přímo jejich názvy místo obecných
řetězcových parametrů. Pokud jste například v evitaDB definovali entitu `Product` s atributy `code` a `name`,
můžete se přes GraphQL API dotazovat pouze na tyto dva atributy:

```graphql
getProduct {
    attributes {
        code
        name
    }
}
```

Datové typy atributů navíc odpovídají typům, které jste definovali v evitaDB.

## Instance GraphQL API

<UsedTerms>
    <h4>Použité pojmy</h4>
    <dl>
        <dt>API pro data katalogu</dt>
        <dd>
			Instance GraphQL API, přes kterou můžete načítat a měnit data jednoho katalogu
            (typicky entity a související data).

	        Vzor URL: `/gql/{catalog-name}`
        </dd>
        <dt>API pro schéma katalogu</dt>
        <dd>
            Instance GraphQL API, přes kterou můžete načíst a upravit vnitřní strukturu jednoho katalogu.

	        Vzor URL: `/gql/{catalog-name}/schema`
        </dd>
        <dt>systémové API</dt>
        <dd>
            Instance GraphQL API pro správu samotné evitaDB.

            Vzor URL: `/gql/system`
        </dd>
    </dl>
</UsedTerms>

Každý [katalog](/documentation/user/en/use/data-model.md#catalog) má dvě vlastní instance GraphQL API na
samostatných URL, přes které jsou dostupná jen data daného katalogu. Pro správu celé evitaDB, například pro
vytváření a odstraňování katalogů, slouží samostatná instance zvaná <Term>systémové API</Term>.

URL každé instance GraphQL API začíná `/gql`. Pro API jednotlivých katalogů následuje název katalogu ve formátu
pro URL, pro <Term>systémové API</Term> vyhrazené slovo `system`. Každý katalog má
<Term>API pro data katalogu</Term> na základní URL `/gql/{catalog name}` a <Term>API pro schéma katalogu</Term>
na URL `/gql/{catalog name}/schema`. <Term>API pro data katalogu</Term> slouží ke čtení a aktualizaci dat
daného katalogu. Přes <Term>API pro schéma katalogu</Term> můžete zobrazit a změnit interní schémata evitaDB.
Jejich změny se pak promítnou do schématu GraphQL API.

Dotazy a mutace můžete v každé instanci GraphQL API provádět jen přes metodu HTTP `POST`.

### Získání schématu GraphQL

Schéma GraphQL můžete v každé instanci GraphQL API rekonstruovat pomocí standardní [introspekce](https://graphql.org/learn/introspection/).
Hotové schéma ve formátu DSL získáte také požadavkem HTTP `GET` na URL instance. Pro katalog `fashion` pošlete
například tento požadavek:
```http request
GET /gql/fashion
```

<Note type="info">

<NoteTitle toggles="true">

##### Význam metody `GET` ve specifikaci GraphQL
</NoteTitle>

Toto použití metody `GET` se odchyluje od specifikace GraphQL. Zvolili jsme ho, protože stejným způsobem se
získávají specifikace OpenAPI pro naše REST API. Provádění dotazů a mutací metodou `GET` neplánujeme podporovat,
protože by mimo jiné vyžadovalo zbytečné escapování textu dotazu.

</Note>

<Note type="example">

<NoteTitle toggles="true">

##### Na kterých URL budou dostupná API jednotlivých katalogů?
</NoteTitle>

Pokud máte katalogy `fashion` a `electronics`, evitaDB zpřístupní následující instance GraphQL API. Každá má
vlastní schéma GraphQL:

- `/gql/fashion` – <Term>API pro data katalogu</Term> pro čtení a úpravu dat katalogu `fashion`
- `/gql/fashion/schema` – <Term>API pro schéma katalogu</Term> pro zobrazení a úpravu vnitřní struktury katalogu `fashion`
- `/gql/electronics` – <Term>API pro data katalogu</Term> pro čtení a úpravu dat katalogu `electronics`
- `/gql/electronics/schema` – <Term>API pro schéma katalogu</Term> pro zobrazení a úpravu vnitřní struktury katalogu `electronics`
- `/gql/system` – <Term>systémové API</Term> pro správu samotné evitaDB

</Note>

## Struktura API

### Struktura API pro data katalogu

<Term>API pro data katalogu</Term> obsahuje jen několik typů dotazů a mutací. Většina z nich má vlastní variantu pro
každou [kolekci](/documentation/user/en/use/data-model.md#collection) v katalogu. Jednotlivé dotazy a mutace pak
přijímají argumenty a vracejí data podle dané kolekce a [jejího schématu](/documentation/user/en/use/schema.md#entity).

Vedle kolekcí definovaných uživatelem má každý katalog v GraphQL API i zjednodušenou virtuální kolekci `entity`.
Přes ni můžete načítat entity podle globálních atributů bez znalosti cílové kolekce. Kolekce `entity` ale podporuje
jen omezenou sadu dotazů.

#### Model

Schéma se skládá především z:

- dynamických objektových typů entit
  - samostatné objektové typy pro každou kolekci na základě interního schématu evitaDB
- vstupních typů pro omezení dotazu
  - kontejnery pro dotazy na entity podle definic omezení a interního schématu evitaDB
- společných pomocných typů
  - výčtové typy, mutace apod.

##### Opakované použití rozhraní

Většinu typů generujeme ze schématu definovaného uživatelem bez vzájemných vazeb. V některých případech můžeme
automaticky odvodit společná rozhraní. V klientském kódu pak snáze vytvoříte komponenty pro opakované použití.

Společná rozhraní najdete u datových bloků a referencí na entity.

**Datové bloky** mají dvě základní implementace, stránkované seznamy a seznamy s výřezem. Entity a reference
obvykle implementují vlastní rozšíření těchto rozhraní.

**Reference na entity** mají několik úrovní rozhraní a objektových typů podle míry zobecnění:

- obecná reference na libovolnou entitu
  - dostupná z každé reference na entitu
- reference na konkrétní entitu (např. `Category`)
  - dostupná z každé reference na daný typ entity
- reference na konkrétní entitu se sadou atributů a skupinou
  - dostupná z každé reference odpovídající této sadě dat
- konkrétní reference mezi zdrojovou a cílovou entitou (např. `Product` → `ParameterValues`)
  - dostupná jen z příslušné zdrojové entity

<Note type="info">

<NoteTitle toggles="true">

##### Příklad hierarchie rozhraní referencí na entity
</NoteTitle>

Diagram ukazuje hierarchii rozhraní reference z entity `Product` na entitu `ParameterValues`.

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

Filtrování a řazení přímo v referenci lze také používat opakovaně. Pro každou kombinaci názvu reference, typu
referencované entity, sady atributů a skupiny se generuje rozhraní `With*Reference`. Zdrojová entita pak
implementuje rozhraní odpovídající definici své reference.

<Note type="info">

<NoteTitle toggles="true">

##### Příklad hierarchie rozhraní `With*Reference`
</NoteTitle>

Diagram ukazuje hierarchii rozhraní `With*Reference` pro referenci na entitu `ParameterValues` dostupnou z entity `Product`.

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

Podle skutečného využití hledáme další místa, kde by společná rozhraní pomohla. Schéma API přitom nechceme zbytečně komplikovat.

</Note>

#### Stabilita názvů typů s hashem

Některé sdílené typy referencí mají v názvu hash (například `WithImage<hash>Reference`). Hash se odvozuje ze
*šablony*, tedy z první reference s danou definicí. Kolekce se procházejí v pořadí vzniku a uvnitř každé kolekce
se reference procházejí podle názvu. Názvy s hashem:

- zůstávají stejné po restartu, změně schématu i nahrazení katalogu,
- změní se jen tehdy, když se první referencí s danou definicí stane jiná reference. Stane se to, pokud původní první
  referenci odstraníte, přejmenujete, změníte její definici nebo do téže kolekce přidáte referenci se stejnou definicí
  a názvem, který se řadí před její název,
- jsou stejné ve dvou katalozích se stejným schématem pouze tehdy, pokud byly jejich kolekce vytvořeny ve stejném pořadí.

V klientském kódu preferujte názvy bez hashe (`ProductImageReference`, `ImageReference`, `Reference`).
  
### Struktura API pro schéma katalogu

<Term>API pro schéma katalogu</Term> obsahuje jen základní dotazy a mutace pro čtení a změny schématu jednotlivých
[kolekcí](/documentation/user/en/use/data-model.md#collection) i celého [katalogu](/documentation/user/en/use/data-model.md#catalog).

#### Model

Schéma se skládá především z dynamicky generovaných objektových typů reprezentujících různé komponenty schématu.

### Struktura systémového API

Rozhraní <Term>systémové API</Term> obsahuje jen základní dotazy a mutace.

## Dotazovací jazyk

evitaDB má vlastní [dotazovací jazyk](/documentation/user/en/query/basics.md) a GraphQL API pro něj poskytuje
vlastní rozhraní. Původní jazyk evitaDB má obecnou sadu omezení nezávislou na struktuře dat
[kolekce](/documentation/user/en/use/data-model.md#collection). GraphQL používá stejná omezení, ale přizpůsobuje
je struktuře konkrétní [kolekce](/documentation/user/en/use/data-model.md#collection) a nabízí jen ta, která v ní
lze použít.

Schéma dotazovacího jazyka vzniká dynamicky z [interních schémat kolekcí](/documentation/user/en/use/schema.md#entity).
Obsahuje jen omezení, která lze v daném kontextu použít, a to i uvnitř vnořených omezení. Typy argumentů přitom
odpovídají typům uložených dat. Při psaní dotazu tedy nemusíte znát celý doménový model. Většina IDE pro GraphQL
doplňuje dostupná omezení přímo ze schématu GraphQL API.

### Syntaxe dotazu a omezení

<MDInclude>[Syntaxe dotazu a omezení](/documentation/user/en/use/connectors/assets/dynamic-api-query-language-syntax.md)</MDInclude>

## Doporučené použití

Naše GraphQL API odpovídají oficiální specifikaci, takže s nimi můžete pracovat pomocí běžných nástrojů pro GraphQL.
Níže najdete ty, které v evitaDB používáme a doporučujeme.

### Doporučená IDE

Pro práci s našimi API doporučujeme vlastní grafický nástroj [evitaLab](https://evitadb.io/blog/09-our-new-web-client-evitalab).
Podporuje GraphQL včetně vizualizace dat a nabízí i další nástroje pro práci s instancemi evitaDB.

Pokud chcete použít univerzální nástroj pro GraphQL, můžete vybírat z těch, které se nám při vývoji osvědčily.

Pro testování a procházení GraphQL API se nám osvědčil desktopový klient [Altair](https://altairgraphql.dev/) s dobrým
doplňováním kódu a přehledným prohlížečem schématu API. Použít můžete i obecnějšího klienta HTTP
[Insomnia](https://insomnia.rest/), který má nástroje pro GraphQL a jednodušší prohlížeč schématu, nebo
[Postman](https://www.postman.com/). Pro GraphQL často najdete plugin i přímo ve svém IDE. Například
[IntelliJ IDEA](https://www.jetbrains.com/idea/) nabízí [plugin GraphQL](https://plugins.jetbrains.com/plugin/8097-graphql),
který dobře zapadá do běžné práce v editoru, ale dokumentaci API jako samostatná IDE nenabízí.

Pokud potřebujete webového klienta, kterého lze integrovat do aplikace, můžete použít oficiálního klienta
[GraphiQL](https://github.com/graphql/graphiql). Je nenáročný a nabízí všechny základní nástroje.

V IDE nejprve načtěte schéma GraphQL API z jedné z výše uvedených URL. Schéma si prohlédněte v dokumentaci nebo
v prohlížeči schémat přímo v IDE a pak napište dotaz nebo mutaci, kterou odešlete na server. Editory jako
[Altair](https://altairgraphql.dev/) doplňují kód podle načteného schématu, takže ho nemusíte procházet ručně.

### Doporučené klientské knihovny

Na [oficiálních stránkách GraphQL](https://graphql.org/code/#language-support) najdete dostupné knihovny podle
programovacího jazyka. Některé z nich dokážou ze schématu API vygenerovat třídy nebo typy, které můžete použít ve svém kódu.
</LS>