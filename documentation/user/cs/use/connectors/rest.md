---
title: REST
perex: Protokol Representational State Transfer (REST) je standardizovaný přístup k vytváření webových služeb, které využívají HTTP metody pro vytváření, čtení, aktualizaci a mazání dat. Protokol je navržen kolem zdrojů, což jsou jakékoliv objekty, data nebo služby, ke kterým může klient přistupovat. Díky své jednoduchosti, škálovatelnosti a výkonu je REST nejpopulárnějším protokolem pro API a je široce využíván v cloudových službách, mobilních aplikacích a sociálních sítích.
date: '24.3.2023'
author: Lukáš Hornych
preferredLang: rest
translated: 'true'
commit: '1caae07d834ffb048038dae546f90e8a1bb42f2b'
---
<LS to="e,j,c,g">
Tato kapitola se týká pouze rozhraní REST v evitaDB. Pokud vás zajímají podrobnosti implementace REST,
změňte preferovaný jazyk v pravém horním rohu.
</LS>
<LS to="r">
Přes [REST](https://restfulapi.net/) API se [schématem OpenAPI](https://swagger.io/specification/v3/) se můžete snadno
dotazovat na data z konkrétní domény v evitaDB pomocí obecného a dobře známého standardu.

REST API dynamicky sestavuje [schéma OpenAPI](https://swagger.io/specification/v3/) podle
[interních schémat](/documentation/user/en/use/schema.md) evitaDB. Vidíte tak jen ta data, která můžete skutečně
získat. Pokud například v evitaDB definujete entitu `product` s atributy `code` a
`name`, bude model entity `Product` ve schématu OpenAPI obsahovat jen tyto dva atributy s konkrétními datovými typy
odpovídajícími definici v evitaDB.

## Instance REST API

<UsedTerms>
    <h4>Použité pojmy</h4>
	<dl>
		<dt>katalogové API</dt>
		<dd>
			Instance REST API, přes kterou můžete číst a měnit data jednoho katalogu (obvykle entity
			a související data) i jeho vnitřní strukturu.

			Vzor URL: `/rest/{catalog-name}`
		</dd>
		<dt>systémové API</dt>
		<dd>
			Instance REST API pro správu samotné evitaDB.

			Vzor URL: `/rest/system`
		</dd>
	</dl>
</UsedTerms>

Každý [katalog](/documentation/user/en/use/data-model.md#catalog) v evitaDB má vlastní REST API na samostatné URL.
Toto API zpřístupňuje pouze data daného katalogu. Pro správu evitaDB slouží samostatná instance REST API,
<Term>systémové API</Term>, přes které můžete například vytvářet a mazat katalogy.

Základní URL každé instance REST API začíná `/rest`. Za ním následuje název katalogu ve formátu vhodném pro URL,
případně vyhrazené slovo `system` pro <Term>systémové API</Term>.
[Schéma OpenAPI](https://swagger.io/specification/v3/) se seznamem všech dostupných endpointů dané instance
stáhnete požadavkem HTTP `GET` na její základní URL.

Za základní URL následuje cesta ke konkrétnímu zdroji. U <Term>systémového API</Term> jsou těmito zdroji
obvykle katalogy. <Term>Katalogové API</Term> má zdroje pro jednotlivé
[kolekce](/documentation/user/en/use/data-model.md#collection) a operace nad nimi.

<Note type="example">

<NoteTitle toggles="true">

##### Jaké URL zpřístupní evitaDB pro jednotlivé katalogy?
</NoteTitle>

Představte si, že máte katalogy `fashion` a `electronics`. evitaDB zpřístupní následující instance REST API,
každou s vlastním [schématem OpenAPI](https://swagger.io/specification/v3/):

- `/rest/fashion` – <Term>katalogové API</Term> pro čtení a změny dat katalogu `fashion` i jeho struktury
- `/rest/electronics` – <Term>katalogové API</Term> pro čtení a změny dat katalogu `electronics` i jeho struktury
- `/rest/system` – <Term>systémové API</Term> pro správu samotné evitaDB

</Note>

## Struktura API

### Struktura katalogového API

<Term>Katalogové API</Term> má jen několik typů endpointů pro čtení a změny dat nebo jejich vnitřního schématu.
Většina z nich se opakuje pro každou [kolekci](/documentation/user/en/use/data-model.md#collection) v katalogu.
Další sada endpointů slouží ke čtení a změnám schématu nadřazeného [katalogu](/documentation/user/en/use/data-model.md#catalog).
Endpointy pro kolekce přijímají argumenty a vracejí data podle dané kolekce a [jejího schématu](/documentation/user/en/use/schema.md#entity).

Kromě kolekcí, které si definujete sami, má REST API každého katalogu také zjednodušenou virtuální kolekci `entity`.
Přes ni můžete načítat entity podle globálních atributů, i když neznáte cílovou kolekci.
Kolekce `entity` má k dispozici jen omezenou sadu endpointů.

#### Model

Schéma se skládá především z:

- dynamických typů objektů entit
    - samostatné typy objektů pro každou kolekci na základě interního schématu evitaDB
- dynamických typů objektů schémat
- typů vstupů pro dotazovací omezení
    - kontejnery pro dotazy na entity podle definic omezení a interního schématu evitaDB
- společných pomocných typů
    - výčty, mutace atd.

##### Opakovaně použitelná rozhraní

Většinu typů generujeme ze schématu definovaného uživatelem bez vzájemných vazeb. V některých případech
ale můžeme automaticky odvodit společná rozhraní, která usnadňují opakované použití komponent v klientském kódu.

Taková rozhraní najdete u datových bloků.

**Datové bloky** mají dvě základní implementace, stránkované seznamy a úseky seznamů (strip).
Entity a reference obvykle implementují vlastní rozšíření těchto rozhraní.

<Note type="info">

Další místa pro generování společných rozhraní hledáme podle toho, jak lidé API používají v praxi.
Schéma API nechceme zbytečně komplikovat.

</Note>

### Struktura systémového API

<Term>Systémové API</Term> obsahuje jen sadu základních endpointů.

## Dotazovací jazyk

API vynechá pole omezení s hodnotou null. V seznamech hodnot API položky null přeskočí. Pokud seznam obsahuje jen
takové položky, považuje ho za prázdný. Filtr s prázdným seznamem hodnot nic nenajde. V seznamech názvů a hodnot
výčtu API odmítne položky null s chybou HTTP 400. V seznamech názvů odmítne i prázdné názvy. Prázdné hodnoty
v seznamu ceníků přeskočí stejně jako položky null.
Pokud jako hodnotu pole, například `accompanyingPriceName`, `outputName` nebo `histogramName`, zadáte prázdný
název, API vrátí chybu HTTP 400. Pokud název nezadáte, použije výchozí hodnotu uvedenou v dokumentaci. Pokud
po vynechání všech potomků kontejner zůstane prázdný, API vynechá i kontejner.
Příklady najdete v části o [zpracování hodnot null](../../../en/use/connectors/assets/dynamic-api-query-language-syntax.md#handling-null-values).

evitaDB má vlastní [dotazovací jazyk](/documentation/user/en/query/basics.md), který REST API zpřístupňuje
ve vlastní podobě. Původní jazyk používá obecnou sadu omezení bez ohledu na datovou strukturu
[kolekce](/documentation/user/en/use/data-model.md#collection). Verze pro REST vychází ze stejných omezení,
ale přizpůsobuje je struktuře konkrétní [kolekce](/documentation/user/en/use/data-model.md#collection)
a nabízí jen omezení dostupná pro tuto strukturu.

REST API dynamicky sestavuje dotazovací jazyk podle
[interních schémat kolekcí](/documentation/user/en/use/schema.md#entity). Nabízí jen omezení, která skutečně
můžete použít, a zohledňuje přitom i kontext vnořených omezení. Datové typy argumentů odpovídají interním datům.
Schéma [OpenAPI](https://swagger.io/specification/v3/) tak můžete využít k automatickému doplňování dostupných omezení,
i když doménový model neznáte.

### Syntaxe dotazu a omezení

<MDInclude>[Syntaxe dotazu a omezení](/documentation/user/en/use/connectors/assets/dynamic-api-query-language-syntax.md)</MDInclude>

## Doporučené použití

Při návrhu REST API se řídíme [doporučenými postupy pro REST](https://restfulapi.net/). U obecné databáze se jich
nelze vždy plně držet, takže se od nich některé endpointy odchylují. S API přesto můžete pracovat pomocí
běžných nástrojů pro REST. Níže najdete ty, které používáme i my.

### Doporučené IDE

Pro zkoušení a procházení REST API můžete použít desktopové nástroje [Insomnia](https://insomnia.rest/) nebo [Postman](https://www.postman.com/).
Ke generování dokumentace ze [schématu OpenAPI](https://swagger.io/specification/v3/) doporučujeme nástroj
[Redocly](https://redocly.com/docs/cli/commands/preview-docs/) nebo oficiální [Swagger Editor](https://github.com/swagger-api/swagger-editor),
který umí také vygenerovat klienta pro váš programovací jazyk.

### Doporučené klientské knihovny

Můžete použít jakéhokoli běžného klienta HTTP, kterého váš programovací jazyk podporuje. Ze schémat OpenAPI evitaDB
si také můžete nechat vygenerovat celého typovaného klienta ve zvoleném jazyce.
Oficiálním nástrojem pro tento postup je [Swagger Codegen](https://swagger.io/tools/swagger-codegen/).
</LS>