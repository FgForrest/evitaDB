---
title: Vytvoření první databáze
perex: Tento článek vás provede základy práce s evitaDB API pro vytváření, aktualizaci, dotazování a mazání entit v katalogu.
date: '17.1.2023'
author: Ing. Jan Novotný
proofreading: done
preferredLang: java
translated: 'true'
commit: '4c8e30c17df75524da54fca556c6f170e32409b2'
---
<LS to="j">

Předpokládáme, že již máte následující úryvek kódu z [předchozí kapitoly](run-evitadb.md):

<SourceCodeTabs local>

[Příklad spuštění serveru evitaDB](/documentation/user/en/get-started/example/complete-startup.java)

</SourceCodeTabs>

Instance evitaDB teď běží a přijímá požadavky.

</LS>

<LS to="g,r,c">

Předpokládáme, že už máte spuštěný kontejner z Docker image uvedeného v [předchozí kapitole](run-evitadb.md):

```shell
# Linux variant: run on foreground, destroy container after exit, use host ports without NAT
docker run --name evitadb -i --rm --net=host \       
       index.docker.io/evitadb/evitadb:latest

# Windows / MacOS: there is open issue https://github.com/docker/roadmap/issues/238
# and you need to open ports manually
docker run --name evitadb -i --rm -p 5555:5555 \       
       index.docker.io/evitadb/evitadb:latest
```

Server webového API teď běží a přijímá požadavky.

</LS>

<LS to="j,c">

## Definujte nový katalog se schématem

Nyní můžete použít <LS to="j"><SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaContract.java</SourceClass></LS>
<LS to="c"><SourceClass>EvitaDB.Client/EvitaClient.cs</SourceClass></LS>
k vytvoření nového katalogu a předdefinovaných schémat pro kolekce `Brand`, `Category` a `Product`.
Každá kolekce má lokalizované nebo nelokalizované atributy. Kategorie tvoří hierarchický strom a produkty
mohou mít ceny.

<SourceCodeTabs setup="/documentation/user/en/get-started/example/complete-startup.java" langSpecificTabOnly local>

[Příklad definice katalogu a schémat kolekcí](/documentation/user/en/get-started/example/define-catalog-with-schema.java)
</SourceCodeTabs>

</LS>

<LS to="g">

## Definujte nový katalog se schématem

Nový prázdný katalog můžete vytvořit přes
[systémové API](/documentation/user/en/use/connectors/graphql.md#graphql-api-instances)
na adrese `https://your-server:5555/gql/system`.

<SourceCodeTabs setup="/documentation/user/en/get-started/example/complete-startup.java" langSpecificTabOnly local>

[Příklad vytvoření prázdného katalogu](/documentation/user/en/get-started/example/define-catalog.graphql)
</SourceCodeTabs>

Pak přes [API pro schéma katalogu](/documentation/user/en/use/connectors/graphql.md#graphql-api-instances)
na adrese `https://your-server:5555/gql/evita/schema` upravte schéma katalogu a přidejte do něj předdefinovaná
schémata kolekcí `Brand`, `Category` a `Product`. Každá kolekce má lokalizované nebo nelokalizované atributy.
Kategorie tvoří hierarchický strom a produkty mohou mít ceny.

<SourceCodeTabs setup="/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java" langSpecificTabOnly local>

[Příklad definice schématu katalogu](/documentation/user/en/get-started/example/define-schema-for-catalog.graphql)
</SourceCodeTabs>

</LS>

<LS to="r">

## Definujte nový katalog se schématem

Nový prázdný katalog můžete vytvořit přes
[systémové API](/documentation/user/en/use/connectors/rest.md#rest-api-instances)
na adrese `https://your-server:5555/rest/system/catalogs`.

<SourceCodeTabs setup="/documentation/user/en/get-started/example/complete-startup.java" langSpecificTabOnly local>

[Příklad vytvoření prázdného katalogu](/documentation/user/en/get-started/example/define-catalog.rest)
</SourceCodeTabs>

Pak přes [API pro schéma katalogu](/documentation/user/en/use/connectors/rest.md#rest-api-instances)
na adrese `https://your-server:5555/rest/evita/schema` upravte schéma katalogu a přidejte do něj předdefinovaná
schémata kolekcí `Brand`, `Category` a `Product`. Každá kolekce má lokalizované nebo nelokalizované atributy.
Kategorie tvoří hierarchický strom a produkty mohou mít ceny.

<SourceCodeTabs setup="/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java" langSpecificTabOnly local>

[Příklad definice schématu katalogu](/documentation/user/en/get-started/example/define-schema-for-catalog.rest)
</SourceCodeTabs>

</LS>

<LS to="j,c">

## Otevřete relaci ke katalogu a vložte svou první entitu

Jakmile vytvoříte katalog a znáte jeho schéma, můžete do něj vložit první entitu.

<SourceCodeTabs setup="/documentation/user/en/get-started/example/define-catalog-with-schema.java" langSpecificTabOnly local>

[Příklad vložení entity](/documentation/user/en/get-started/example/create-first-entity.java)
</SourceCodeTabs>

evitaDB otevře relaci automaticky na dobu volání metody <LS to="j">`updateCatalog`. Obdobná metoda `queryCatalog`
na rozhraní evitaDB</LS><LS to="c">`UpdateCatalog`. Obdobná metoda `QueryCatalog`
na třídě evitaDB</LS> otevírá relaci pouze pro čtení, ve které katalog nemůžete měnit. Rozlišení relací pro čtení
a zápis umožňuje evitaDB optimalizovat zpracování dotazů a rozložit zátěž v clusteru.

Právě vytvořenou entitu můžete načíst v jiné relaci pouze pro čtení.

<SourceCodeTabs setup="/documentation/user/en/get-started/example/create-first-entity.java" langSpecificTabOnly local>

[Příklad načtení entity podle primárního klíče](/documentation/user/en/get-started/example/read-entity-by-pk.java)
</SourceCodeTabs>

</LS>
<LS to="g">

## Otevřete relaci ke katalogu a vložte svou první entitu

Jakmile vytvoříte katalog a znáte jeho schéma, můžete do něj vložit první entitu přes
[API pro data katalogu](/documentation/user/en/use/connectors/graphql.md#graphql-api-instances)
na adrese `https://your-server:5555/gql/evita`.

<SourceCodeTabs setup="/documentation/user/en/get-started/example/define-catalog-with-schema.java" langSpecificTabOnly local>

[Příklad vložení entity](/documentation/user/en/get-started/example/create-first-entity.graphql)
</SourceCodeTabs>

evitaDB automaticky otevře relaci na dobu zpracování jednoho požadavku GraphQL a po jeho zpracování ji zavře.
Podle těla požadavku otevře relaci buď pouze pro čtení (u dotazů), nebo pro čtení i zápis (u mutací).
Rozlišení těchto relací umožňuje evitaDB optimalizovat zpracování dotazů a rozložit zátěž v clusteru.

Právě vytvořenou entitu můžete načíst přes stejné API pro data katalogu v jiné relaci pouze pro čtení.

<SourceCodeTabs setup="/documentation/user/en/get-started/example/create-first-entity.java" langSpecificTabOnly local>

[Příklad načtení entity podle primárního klíče](/documentation/user/en/get-started/example/read-entity-by-pk.graphql)
</SourceCodeTabs>

</LS>
<LS to="r">

## Otevřete relaci ke katalogu a vložte svou první entitu

Jakmile vytvoříte katalog a znáte jeho schéma, můžete do něj vložit první entitu přes
[API pro data katalogu](/documentation/user/en/use/connectors/rest.md#rest-api-instances)
na adrese `https://your-server:5555/rest/evita/brand`.

<SourceCodeTabs setup="/documentation/user/en/get-started/example/define-catalog-with-schema.java" langSpecificTabOnly local>

[Příklad vložení entity](/documentation/user/en/get-started/example/create-first-entity.rest)
</SourceCodeTabs>

evitaDB automaticky otevře relaci na dobu zpracování jednoho požadavku REST a po jeho zpracování ji zavře.
Podle typu požadavku otevře relaci buď pouze pro čtení (u dotazů), nebo pro čtení i zápis (u mutací).
Rozlišení těchto relací umožňuje evitaDB optimalizovat zpracování dotazů a rozložit zátěž v clusteru.

Právě vytvořenou entitu můžete načíst přes stejné API pro data katalogu v jiné relaci pouze pro čtení.

<SourceCodeTabs setup="/documentation/user/en/get-started/example/create-first-entity.java" langSpecificTabOnly local>

[Příklad načtení entity podle primárního klíče](/documentation/user/en/get-started/example/read-entity-by-pk.rest)
</SourceCodeTabs>

</LS>

<LS to="j,g,r,c">

## Vytvořte malou datovou sadu

Jakmile zvládnete základy, můžete si vytvořit malou datovou sadu pro další práci.

<SourceCodeTabs setup="/documentation/user/en/get-started/example/define-catalog-with-schema.java" langSpecificTabOnly local>

[Příklad vytvoření malé datové sady](/documentation/user/en/get-started/example/create-small-dataset.java)
</SourceCodeTabs>

Ukázka je dlouhá. V praxi byste nejspíš napsali funkci, která převede data z primárního modelu ve vaší relační
databázi. Příklad ukazuje, jak definovat atributy, asociovaná data, reference a ceny.

</LS>

<LS to="j,g,r,c">

## Vypsání existujících entit

Přehled o datech získáte výpisem entit z databáze.

<SourceCodeTabs setup="/documentation/user/en/get-started/example/create-small-dataset.java" langSpecificTabOnly local>

[Příklad vypsání entit](/documentation/user/en/get-started/example/list-entities.java)
</SourceCodeTabs>

Data můžete také filtrovat a řadit:

<SourceCodeTabs setup="/documentation/user/en/get-started/example/create-small-dataset.java" langSpecificTabOnly local>

[Příklad filtrování a řazení entit](/documentation/user/en/get-started/example/filter-order-entities.java)
</SourceCodeTabs>

Můžete také vybrat všechny produkty dražší než 300 € a seřadit je od nejlevnějších.

<SourceCodeTabs setup="/documentation/user/en/get-started/example/create-small-dataset.java" langSpecificTabOnly local>

[Příklad filtrování a řazení produktů podle ceny](/documentation/user/en/get-started/example/filter-order-products-by-price.java)
</SourceCodeTabs>

</LS>

<LS to="j,c">

## Aktualizujte libovolnou existující entitu

Postup při aktualizaci entity se podobá postupu při vytváření.

<SourceCodeTabs setup="/documentation/user/en/get-started/example/create-small-dataset.java" langSpecificTabOnly local>

[Příklad aktualizace entity](/documentation/user/en/get-started/example/update-entity.java)
</SourceCodeTabs>

Při aktualizaci nejprve ze serveru evitaDB načtete entitu se všemi daty, která chcete změnit. Načtená entita
je neměnná, proto ji před úpravami otevřete pro zápis. Tím vznikne builder, který obalí původní neměnný objekt
a zaznamená změny. Ty pak metodou <LS to="j">`upsertVia`</LS><LS to="c">`UpsertVia`</LS> předáte serveru.

Podrobnosti najdete v [popisu API pro zápis](../use/api/write-data.md#upsert).

</LS>

<LS to="g">

## Aktualizujte libovolnou existující entitu

Postup při aktualizaci entity se podobá postupu při vytváření.

<SourceCodeTabs setup="/documentation/user/en/get-started/example/create-small-dataset.java" langSpecificTabOnly local>

[Příklad aktualizace entity](/documentation/user/en/get-started/example/update-entity.graphql)
</SourceCodeTabs>

Při aktualizaci musíte předat primární klíč entity, kterou chcete upravit, a uvést jen mutace, které mění
existující data.

Podrobnosti najdete v [popisu API pro zápis](../use/api/write-data.md#upsert).

</LS>
<LS to="r">

## Aktualizujte libovolnou existující entitu

Postup při aktualizaci entity se podobá postupu při vytváření.

<SourceCodeTabs setup="/documentation/user/en/get-started/example/create-small-dataset.java" langSpecificTabOnly local>

[Příklad aktualizace entity](/documentation/user/en/get-started/example/update-entity.rest)
</SourceCodeTabs>

Při aktualizaci musíte předat primární klíč entity, kterou chcete upravit, a uvést jen mutace, které mění
existující data.

Podrobnosti najdete v [popisu API pro zápis](../use/api/write-data.md#upsert).

</LS>

<LS to="j">

## Smazání libovolné existující entity

Entitu můžete smazat podle jejího primárního klíče:

<LS to="j">
<SourceCodeTabs setup="/documentation/user/en/get-started/example/create-small-dataset.java" langSpecificTabOnly local>

[Příklad smazání entity podle primárního klíče](/documentation/user/en/get-started/example/delete-entity-by-pk.java)
</SourceCodeTabs>
</LS>
<LS to="c">
<SourceCodeTabs setup="/documentation/user/en/get-started/example/create-small-dataset.java" langSpecificTabOnly local>

[Příklad smazání entity podle primárního klíče](/documentation/user/en/get-started/example/delete-entity-by-pk.cs)
</SourceCodeTabs>
</LS>

Dotazem můžete smazat všechny entity, které mu vyhovují.

<LS to="j">
<SourceCodeTabs setup="/documentation/user/en/get-started/example/create-small-dataset.java" langSpecificTabOnly local>

[Příklad smazání entity pomocí dotazu](/documentation/user/en/get-started/example/delete-entity-by-query.java)
</SourceCodeTabs>
</LS>
<LS to="c">
<SourceCodeTabs setup="/documentation/user/en/get-started/example/create-small-dataset.java" langSpecificTabOnly local>

[Příklad smazání entity pomocí dotazu](/documentation/user/en/get-started/example/delete-entity-by-query.cs)
</SourceCodeTabs>
</LS>

Při mazání hierarchické entity si můžete zvolit, zda s ní chcete smazat i všechny podřízené entity.

<LS to="j">
<SourceCodeTabs setup="/documentation/user/en/get-started/example/create-small-dataset.java" local>

[Příklad smazání hierarchické entity](/documentation/user/en/get-started/example/delete-hierarchical-entity.java)
</SourceCodeTabs>
</LS>
<LS to="c">
<SourceCodeTabs setup="/documentation/user/en/get-started/example/create-small-dataset.java" local>

[Příklad smazání hierarchické entity](/documentation/user/en/get-started/example/delete-hierarchical-entity.cs)
</SourceCodeTabs>
</LS>

Složitější příklady a vysvětlení najdete v [kapitole o API pro zápis](../use/api/write-data.md#odstraňování).

</LS>

<LS to="g">

## Smazání libovolné existující entity

Přes stejné API pro data katalogu, které používáte ke vkládání, aktualizaci nebo načítání entit, můžete dotazem
smazat všechny entity, které mu vyhovují.

<SourceCodeTabs setup="/documentation/user/en/get-started/example/create-small-dataset.java" langSpecificTabOnly local>

[Příklad smazání entity pomocí dotazu](/documentation/user/en/get-started/example/delete-entity-by-query.graphql)
</SourceCodeTabs>

Složitější příklady a vysvětlení najdete v [kapitole o API pro zápis](../use/api/write-data.md#odstraňování).

</LS>
<LS to="r">

## Smazání libovolné existující entity

Entitu můžete smazat podle jejího primárního klíče:

<SourceCodeTabs setup="/documentation/user/en/get-started/example/create-small-dataset.java" langSpecificTabOnly local>

[Příklad smazání entity podle primárního klíče](/documentation/user/en/get-started/example/delete-entity-by-pk.rest)
</SourceCodeTabs>

Přes stejné API pro data katalogu, které používáte ke vkládání, aktualizaci nebo načítání entit, můžete dotazem
smazat všechny entity, které mu vyhovují.

<SourceCodeTabs setup="/documentation/user/en/get-started/example/create-small-dataset.java" langSpecificTabOnly local>

[Příklad smazání entity pomocí dotazu](/documentation/user/en/get-started/example/delete-entity-by-query.rest)
</SourceCodeTabs>

Složitější příklady a vysvětlení najdete v [kapitole o API pro zápis](../use/api/write-data.md#odstraňování).

</LS>

<LS to="e">

Možnost vytvářet katalogy prostřednictvím dalších API se připravuje. Zatím je tato možnost dostupná přes Java API,
GraphQL a REST.

</LS>

## Co dál?

Pokud nechcete experimentovat s vlastními daty, [můžete si vyzkoušet naši datovou sadu](query-our-dataset.md).
V dalších kapitolách najdete podrobnosti o [dotazovacím API](../use/api/query-data.md),
[API pro zápis](../use/api/write-data.md) a [API pro schéma](../use/schema.md).
Můžete se také seznámit se [strukturou dat entity](../use/data-model.md) a dalšími částmi databáze.