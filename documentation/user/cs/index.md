---
title: Úvod
date: '11.5.2026'
author: Ing. Jan Novotný
proofreading: done
translated: 'true'
commit: '4f4bf94120e5667bded014a2e6e81839c94d4a17'
---
evitaDB pomáhá vývojářům vytvářet rychlé aplikace pro produktové katalogy. Ty jsou srdcem každého e-shopu.
Katalogy pracují s hierarchiemi a lokalizací a potřebují fasetové a fulltextové vyhledávání i vyhledávání podle ceny
či rozsahu. Všechny tyto požadavky lze řešit univerzálními databázemi, ať už relačními, jako jsou
[PostgreSQL](https://www.postgresql.org/) a [MySQL](https://www.mysql.com/), nebo databázemi NoSQL, jako jsou
[Elasticsearch](https://www.elastic.co/) a [MongoDB](https://www.mongodb.com/). V praxi jsou ale tyto úlohy ve všech
těchto databázích poměrně složité a vývojářům aplikací dávají dost práce. Způsobů řešení je víc, ale první, často
naivní implementace s rostoucím objemem dat ztrácejí výkon nebo se rychle začnou špatně udržovat a rozšiřovat.

Jako vývojáři evitaDB jsme několik let stavěli e-shopy na různých databázových platformách. Máme zkušenosti
s vícestránkovými SQL dotazy, timeouty při čekání na zámky, denormalizací dat a dalšími vedlejšími dopady tradičních
relačních řešení. S distribuovanými databázemi NoSQL jsme také psali vícestránkové dotazy a narazili jsme na omezenou
podporu transakcí, potíže s eventual consistency i složitou definici schématu a dotazování. Za přijatelnou latenci
jsme vždy platili velkou složitostí. Chceme proto vytvořit systém, který bude u většiny běžných úloh v e-commerce
jednoduchý a výkonný. Stačí ho zapojit a funguje.

Proto jsme požádali o [výzkumný grant EU](https://evitadb.io/project-info), který nám dal čas zkusit vytvořit
alternativu k univerzálním databázím, jež by vyhovovala našim potřebám. [Průběh a výsledky výzkumu](https://evitadb.io/research/introduction)
z let 2019 až 2022 popisujeme v samostatné části tohoto webu.

<Note type="warning">

<NoteTitle toggles="false">

##### Používejte na vlastní riziko a odpovědnost
</NoteTitle>

V létě 2024 jsme začali pravidelně vydávat betaverze evitaDB a nasazovat je u svých zákazníků, abychom získali
zkušenosti z provozu z první ruky. evitaDB už běží v produkci spolehlivě a její výkon i stabilita odpovídají našim
očekáváním.

evitaDB je ale stále v betaverzi a intenzivně ji vyvíjíme. Verzi se všemi plánovanými funkcemi chceme dokončit v roce
2026. Do té doby se může kdykoli změnit formát úložiště a možná budete muset všechna existující data smazat a znovu
je indexovat z primárního úložiště. Děláme vše pro to, abychom vám poskytli nástroje pro automatickou migraci dat.
Snad se tak smazání a opětovnému indexování vyhnete, zatím to ale nemůžeme zaručit.

**Z těchto důvodů prosím nepoužívejte evitaDB k ukládání primárních dat.**

</Note>

## Začínáme

1. [Spusťte evitaDB](get-started/run-evitadb.md)
   1. [Spusťte evitaDB přímo v aplikaci](use/connectors/java.md)
   2. [Spusťte evitaDB jako službu v Dockeru](operate/run.md)
2. [Vytvořte svou první databázi](get-started/create-first-database.md)
3. [Vyzkoušejte dotazy nad ukázkovými daty](get-started/query-our-dataset.md)

## Použití

1. [Datový model](use/data-model.md)
   1. [Datové typy](use/data-types.md)
   2. [Schéma](use/schema.md)
2. **Konektory**
   1. [GraphQL](use/connectors/graphql.md)
   2. [REST](use/connectors/rest.md)
   3. [gRPC](use/connectors/grpc.md)
   4. [Java](use/connectors/java.md)
   5. [C#](use/connectors/c-sharp.md)
3. **API**
   1. [Definujte schéma](use/api/schema-api.md)
   2. [Upsert dat](use/api/write-data.md)
   3. [Dotazování na data](use/api/query-data.md)
   4. [Psaní testů](use/api/write-tests.md)
   5. [Řešení problémů](use/api/troubleshoot.md)
   7. [Ovládání databázového stroje](use/api/control-engine.md)
   6. [Zachycení změn](use/api/capture-changes.md)

## Dotazování

1. [Základy](query/basics.md)
2. **Filtrování**
   1. [Behaviorální](query/filtering/behavioral.md)
   2. [Porovnávání hodnot](query/filtering/comparable.md)
   3. [Konstantní](query/filtering/constant.md)
   4. [Hierarchie](query/filtering/hierarchy.md)
   5. [Jazyková lokalizace](query/filtering/locale.md)
   6. [Logické](query/filtering/logical.md)
   7. [Cena](query/filtering/price.md)
   8. [Rozsah](query/filtering/range.md)
   9. [Reference](query/filtering/references.md)
   10. [Řetězec](query/filtering/string.md)
3. **Řazení**
   1. [Behaviorální](query/ordering/behavioral.md)
   2. [Porovnatelné](query/ordering/comparable.md)
   3. [Konstantní](query/ordering/constant.md)
   4. [Cena](query/ordering/price.md)
   5. [Náhodné řazení](query/ordering/random.md)
   6. [Reference](query/ordering/reference.md)
   7. [Segmentace](query/ordering/segment.md)
4. **Požadavky**
   1. [Behaviorální](query/requirements/behavioral.md)
   2. [Reference](query/requirements/reference.md)
   3. [Načítání](query/requirements/fetching.md)
   4. [Hierarchie](query/requirements/hierarchy.md)
   5. [Histogram](query/requirements/histogram.md)
   6. [Stránkování](query/requirements/paging.md)
   7. [Cena](query/requirements/price.md)
   8. [Telemetrie](query/requirements/telemetry.md)
## Provoz

1. [Konfigurace](operate/configure.md)
   1. [Nastavení TLS](operate/tls.md) 
2. [Spuštění](operate/run.md)
3. [Zálohování a obnova](operate/backup-restore.md)
4. [Monitoring](operate/observe.md)

## Do hloubky

1. [Model úložiště](deep-dive/storage-model.md)
2. [Hromadné vs. inkrementální indexování](deep-dive/bulk-vs-incremental-indexing.md)
3. [Transakce](deep-dive/transactions.md)
4. [Výpočet ceny pro prodej](deep-dive/price-for-sale-calculation.md)
5. [Cache](deep-dive/cache.md)
6. [Zachycení změn](deep-dive/cc.md)

## Řešení

1. [Směrování](solve/routing.md)
2. [Vykreslení menu kategorií](solve/render-category-menu.md)
   1. [Mega-menu](solve/render-category-menu.md#mega-menu)
   2. [Dynamické rozbalovací menu](solve/render-category-menu.md#dynamické-rozbalovací-menu)
   3. [Výpis podkategorií](solve/render-category-menu.md#výpis-podkategorií)
   4. [Hybridní menu](solve/render-category-menu.md#hybridní-menu)
   5. [Skrytí částí menu kategorií](solve/render-category-menu.md#skrývání-částí-stromu-kategorií)
3. [Filtrování produktů v kategorii](solve/render-products-in-category.md)
   1. [S fasetovým vyhledáváním](solve/render-products-in-category.md#fasetové-filtrování)
   2. [S cenovým filtrem](solve/render-products-in-category.md#cenový-filtr)
4. [Vykreslení referencované značky](solve/render-products-in-brand.md)
   1. [S výpisem produktů](solve/render-products-in-brand.md#výpis-produktů)
   2. [S výpisem souvisejících kategorií](solve/render-products-in-brand.md#výpis-kategorií)
5. [Práce s obrázky a binárními soubory](solve/handling-images-binaries.md)
6. [Modelování cenových pravidel](solve/model-price-policies.md)