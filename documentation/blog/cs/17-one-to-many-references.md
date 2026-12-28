---
title: Těžký život s vysokou kardinalitou
perex: |
  S referencemi typu „jeden k mnoha“ se v datových modelech setkáváme často. Práce s nimi ale přináší řadu problémů, které nejsou na první pohled patrné. Pokud databáze nenabízí dostatek nástrojů a výrazových prostředků k jejich řešení, musí si vývojář poradit v aplikaci. To mu obvykle přidělá spoustu práce a může se to projevit i na výkonu aplikace. Ve verzi `2025.2` přináší evitaDB nové možnosti práce s těmito referencemi, které nám usnadní řešení běžných úloh při vývoji e-shopů.
date: '25.03.2025'
author: 'Ing. Jan Novotný'
motive: ../en/assets/images/17-one-to-many-references.png
proofreading: 'done'
commit: 497d4a33390ad75f115c160a74469b8054886b0e
---

## Řazení podle referencí typu 1:N

Každý typ databáze se při práci s referencemi typu „jeden k mnoha“ potýká s trochu jinými obtížemi. Ukažme si je na jednoduchém příkladu. Máme databázi produktů, ve které může každý produkt patřit do jedné nebo více skupin. Reference mezi produktem (`Product`) a skupinou (`Group`) má atribut `order`, který určuje pořadí produktu ve skupině. Podle které skupiny se ale máme řídit, když produkt patří do několika z nich? Pro každý produkt vybereme skupinu, jejíž název je podle abecedy první. Produkty pak seřadíme vzestupně podle hodnoty atributu `order` na vazbě k vybrané skupině.

```mermaid
erDiagram
    Product {
        string id PK
        string name
        string description
    }

    Group {
        string id PK
        string name
    }

    ProductGroup {
        string productId FK
        string groupId FK
        int order
    }

    Product ||--o{ ProductGroup : has
    Group   ||--o{ ProductGroup : has
```

V relační databázi, například v PostgreSQL, bychom mohli použít následující dotaz.

```sql
SELECT
  p.id AS product_id,
  p.name AS product_name,
  pg_first.order AS sort_order,
  g_first.name AS first_group_name
FROM
  Product p
  -- Join all groups for aggregation
  JOIN ProductGroup pg ON p.id = pg.productId
  JOIN "Group" g ON pg.groupId = g.id
  -- LATERAL subquery to find first group (by name) for sorting
  JOIN LATERAL (
    SELECT pg2.order, g2.name, g2.id
    FROM ProductGroup pg2
    JOIN "Group" g2 ON g2.id = pg2.groupId
    WHERE pg2.productId = p.id
    ORDER BY g2.name
    LIMIT 1
  ) AS pg_first ON true
  JOIN "Group" g_first ON g_first.id = pg_first.id
GROUP BY
  p.id, p.name, pg_first.order, g_first.name
ORDER BY
  pg_first.order;
```

Už samotný dotaz je poměrně složitý, a to jsme zatím vyřešili jen řazení. Co když potřebujeme načíst i další vlastnosti produktu? Mohli bychom do databáze poslat další dotaz nebo ten původní vložit do vnějšího dotazu, který by nám potřebné údaje vrátil. Podrobnosti o všech skupinách, do kterých produkt patří, bychom pak načetli dalším dotazem a výsledky spojili v aplikaci.

V řadě NoSQL databází je řešení ještě složitější. Některé z nich, například Elasticsearch, neumožňují snadno propojovat data z různých kolekcí a spoléhají na denormalizaci. Ta s sebou ovšem nese další problémy. V jiných databázích lze takové vztahy modelovat přímo, ale bývá to dost složité. Podívejte se, [jak by se dala tato úloha vyřešit v MongoDB](https://github.com/FgForrest/evitaDB/blob/2b97c42d72b44294e112fab3ce931848eede108c/documentation/blog/en/examples/17-one-to-many/mongodb-one-to-many.md).

Při vývoji webových aplikací na podobné úlohy narážíme často, a proto se snažíme vývojářům práci usnadnit. V evitaDB nám stačí následující dotaz.

<SourceCodeTabs local>

[Výpis produktů podle pořadí ve skupinách](/documentation/blog/en/examples/17-one-to-many/product-groups.evitaql)

</SourceCodeTabs>

Z referencí `groups` vybereme pro každý produkt tu, která odkazuje na abecedně první skupinu podle atributu `name`. Produkty seřadíme podle atributu `order` na vybrané referenci. Jediným dotazem tak získáme správně seřazené produkty včetně všech údajů, které potřebujeme pro další zpracování v aplikaci. Stačí dotaz trochu upravit a získáme i podrobnosti o všech skupinách, do kterých produkt patří, nebo jen o některých z nich.

### Reference na entity ve stromové struktuře

Skupiny v našem příkladu zatím netvořily žádnou hierarchii. Nahraďme je teď kategoriemi produktů, které často uspořádáváme do stromu. Pak už dává větší smysl vypisovat produkty v pořadí, v jakém procházíme strom kategorií. Teprve v rámci jednotlivých kategorií seřadíme produkty podle atributu `order`. Takto by mohl vypadat náš datový model.

```mermaid
erDiagram
    Product {
        int id PK
        string name
    }

    ProductCategory {
        int productId FK
        int categoryId FK
        int order
    }

    Category {
        int id PK
        int parentCategoryId FK
        string name
    }

    Product ||--o{ ProductCategory : "contains"
    Category ||--o{ ProductCategory : "classified in"
    Category ||--o{ Category : "parent of"
```

K rekurzivnímu procházení stromu můžeme v SQL použít tzv. [common table expressions (CTE)](https://www.postgresql.org/docs/current/queries-with.html) s klauzulí `WITH RECURSIVE`. Zkusme tímto způsobem sestavit dotaz na výpis produktů.

```sql
WITH RECURSIVE category_tree AS (
    -- Base case: Get all top-level categories (where parentCategoryId is NULL)
    SELECT
        id,
        parentCategoryId,
        name,
        1 AS depth
    FROM
        Category
    WHERE
        parentCategoryId IS NULL
    UNION ALL
    -- Recursive case: Get child categories and increment depth
    SELECT
        c.id,
        c.parentCategoryId,
        c.name,
        ct.depth + 1 AS depth
    FROM
        Category c
    JOIN category_tree ct ON c.parentCategoryId = ct.id
)
SELECT DISTINCT
    p.id AS product_id,
    p.name AS product_name,
    c.id AS category_id,
    c.name AS category_name,
    ct.depth,
    pc.order
FROM
    category_tree ct
-- Join the categories with the products through ProductCategory table
JOIN ProductCategory pc ON pc.categoryId = ct.id
JOIN Product p ON p.id = pc.productId
-- Sort categories by name and products by order
ORDER BY
    ct.depth,      -- Order by depth (for depth-first traversal)
    ct.name ASC,   -- Order categories by name
    pc.order;      -- Order products by 'order' in ProductCategory
```

Ani v tomto dotazu není snadné se vyznat. V mnoha NoSQL databázích pochodíme ještě hůř. Pokud databáze rekurzivní procházení nepodporuje, musíme si s ním poradit v aplikaci.

V evitaDB se držíme deklarativního přístupu. Jako vývojáři jednoduše popíšeme, jaký výsledek chceme získat. Jak k němu dospět, to už je přece úkolem databáze. Pro výpis produktů podle hierarchie kategorií nám stačí následující dotaz.

<SourceCodeTabs local>

[Výpis produktů podle pořadí v kategoriích](/documentation/blog/en/examples/17-one-to-many/product-categories.evitaql)

</SourceCodeTabs>

Prvním argumentem `traverseByEntityProperty` určujeme, zda strom procházíme [do hloubky](https://en.wikipedia.org/wiki/Depth-first_search) (`DEPTH_FIRST`), nebo [do šířky](https://en.wikipedia.org/wiki/Breadth-first_search) (`BREADTH_FIRST`). Dalším argumentem určujeme pořadí kategorií na jednotlivých úrovních stromu.

### Jak spolu souvisí procházení entit a řazení podle vybrané reference?

Oba postupy, `pickFirstByEntityProperty` i `traverseByEntityProperty`, můžeme použít jak u hierarchicky uspořádaných entit, tak u entit bez hierarchie. Použijeme-li `pickFirstByEntityProperty` na strom kategorií, dostaneme „zploštělý“ výpis. Produkty se jednoduše seřadí podle atributu na vazbě k vybrané kategorii. Co se naopak stane, když použijeme `traverseByEntityProperty` na skupiny, které žádný strom netvoří? Produkty se ve výpisu seskupí podle příslušnosti ke skupině. Pořadí skupin určíme v `traverseByEntityProperty` a teprve uvnitř každé skupiny se produkty seřadí podle atributu `order` na referenci `groups`.

Obě varianty se nám v praxi mohou hodit.

### Řazení do hloubky

Zatím jsme řadili jen produkty, tedy hlavní entity ve výpisu. Stejný postup ale můžeme použít i uvnitř `pickFirstByEntityProperty` nebo `traverseByEntityProperty` a řazení tak vnořovat do libovolné hloubky. V praxi toho asi nevyužijeme často, ale je dobré o této možnosti vědět.

Abychom nezůstali jen u teorie, rozšiřme náš příklad o další entitu – štítek (`Tag`). Každé kategorii můžeme přiřadit více štítků, takže i zde máme vazbu typu „jeden k mnoha“. Chceme opět vypsat produkty podle hierarchie kategorií. Na každé úrovni stromu tentokrát seřadíme kategorie podle štítku s nejvyšší prioritou v každé z nich.

<SourceCodeTabs local>

[Výpis produktů v kategoriích seřazených podle štítku s nejvyšší prioritou](/documentation/blog/en/examples/17-one-to-many/product-categories-tags.evitaql)

</SourceCodeTabs>

<Note type="info">

Pro zajímavost se podívejte, [jak by mohl vypadat odpovídající dotaz v SQL](https://github.com/FgForrest/evitaDB/blob/5d13e61df6368fefd37ddcd7f8fae20a9d498e2a/documentation/blog/en/examples/17-one-to-many/postgresql-product-categories-tags.md).

</Note>

## Omezení počtu vypisovaných referencí typu 1:N

U referencí s vysokou kardinalitou narazíme na další problém, jakmile je chceme vypsat spolu s hlavní entitou. Vezměme si třeba detail produktu. Potřebujeme na něm zobrazit všechny skupiny, do kterých produkt patří, jeho štítky a parametry, související produkty, obrázky, technickou dokumentaci a mnoho dalšího. Všechno to jsou příklady vazeb s potenciálně vysokou kardinalitou. Některé údaje nám stačí uložit ve formátu JSON. I tak ale zbývá řada vazeb, které má smysl modelovat pomocí referencí.

Chceme-li v relační databázi získat všechny tyto údaje v jediném řádku pro každý produkt, můžeme záznamy každého typu sloučit do jednoho sloupce a výsledek pak zpracovat v aplikaci. Nejjednodušší je oddělit jednotlivé hodnoty čárkami.

```sql
SELECT p.product_id, p.product_name,
    STRING_AGG(DISTINCT g.group_name, ', ') AS groups,
    STRING_AGG(DISTINCT t.tag_name, ', ') AS tags,
    STRING_AGG(DISTINCT CONCAT(par.parameter_name, ': ', par.parameter_value), ', ') AS parameters
FROM Product p
         LEFT JOIN Product_Group pg ON p.product_id = pg.product_id
         LEFT JOIN "Group" g ON pg.group_id = g.group_id
         LEFT JOIN Product_Tag pt ON p.product_id = pt.product_id
         LEFT JOIN Tag t ON pt.tag_id = t.tag_id
         LEFT JOIN Product_Parameter pp ON p.product_id = pp.product_id
         LEFT JOIN Parameter par ON pp.parameter_id = par.parameter_id
WHERE p.product_id = 1
GROUP BY p.product_id;
```

Pokud chceme najednou předat více údajů a zachovat jejich strukturu, můžeme je sloučit do podoby JSON.

```sql
SELECT p.product_id,
       p.product_name,
       -- Skupiny
       JSON_AGG(
           JSON_BUILD_OBJECT(
               'group_id', g.group_id,
               'group_name', g.group_name
           )
       ) AS groups,
       -- Štítky
       JSON_AGG(
           JSON_BUILD_OBJECT(
               'tag_id', t.tag_id,
               'tag_name', t.tag_name
           )
       ) AS tags,
       -- Parametry
       JSON_AGG(
           JSON_BUILD_OBJECT(
               'parameter_id', par.parameter_id,
               'parameter_name', par.parameter_name,
               'parameter_value', par.parameter_value
           )
       ) AS parameters
FROM Product p
LEFT JOIN Product_Group pg ON p.product_id = pg.product_id
LEFT JOIN "Group" g ON pg.group_id = g.group_id
LEFT JOIN Product_Tag pt ON p.product_id = pt.product_id
LEFT JOIN Tag t ON pt.tag_id = t.tag_id
LEFT JOIN Product_Parameter pp ON p.product_id = pp.product_id
LEFT JOIN Parameter par ON pp.parameter_id = par.parameter_id
GROUP BY p.product_id;
```

V aplikaci pak musíme údaje převést zpět do podoby, se kterou dokážeme pracovat. Převody zabírají čas jak v databázi, tak v aplikaci. Řádková struktura výsledků relačních databází nám tu bohužel nedává příliš na výběr. NoSQL databáze mají v tomto ohledu určitou výhodu.

V evitaDB nám takové převody odpadají. Databáze umí vrátit strukturovaná data včetně navázaných entit do libovolné hloubky. Co když má ale jediný produkt tisíce referencí? Tolik údajů bychom uživateli najednou ani nedokázali zobrazit. Zbytečně bychom navíc zatížili databázi a přenos velkého objemu dat po síti by prodloužil čekání na výsledek dotazu. V takových případech se vyplatí počet načítaných referencí omezit.

<SourceCodeTabs local>

[Výpis deseti nejdůležitějších parametrů produktu](/documentation/blog/en/examples/17-one-to-many/product-parameters-top10.evitaql)

</SourceCodeTabs>

Výsledkem je stránka nebo výsek dat vymezený parametry `offset` a `limit`. Z výsledku zjistíme třeba celkový počet záznamů, u stránkovaného výpisu i počet stránek a to, zda existuje předchozí nebo další stránka. Snadno tak sestavíme navazující dotaz, kterým načteme další část výpisu.

Často ani nepotřebujeme načíst samotné reference. Stačí nám vědět, kolik jich je nebo zda existuje alespoň jedna, která splňuje zadané podmínky. Například nás může zajímat, zda máme v některém skladu více než jeden kus daného produktu. Zvlášť dobře je to vidět ve variantě dotazu pro GraphQL.

<SourceCodeTabs local>

[Ověření, zda je v některém skladu více než jeden kus produktu](/documentation/blog/en/examples/17-one-to-many/product-stock-existence.evitaql)

</SourceCodeTabs>

### Kolik místa nechat na reklamu?

V seznamech článků či produktů dnes běžně vídáme reklamní bannery, odkazy na další články a jiné prvky, které s vypisovanými položkami přímo nesouvisejí. Podobný požadavek se může týkat i výpisu referencí. Představme si, že pod článkem zobrazujeme stránkovaný seznam podobných článků. Na každé druhé stránce chceme místo jednoho článku zobrazit reklamní banner.

K tomu nám ve výpisu referencí poslouží `spacing`. V našem příkladu pomocí `gap` určíme, že na každé sudé stránce má zůstat jedno místo volné.

<SourceCodeTabs local>

[Výpis podobných článků s místem pro reklamu](/documentation/blog/en/examples/17-one-to-many/article-spacing.evitaql)

</SourceCodeTabs>

Přestože na každé druhé stránce zůstane volné místo pro banner, dostaneme správný počet stránek i celkový počet nalezených článků. Spočítat to v aplikaci bychom sice dokázali, ale bylo by to podstatně složitější.

## Shrnutí

Na několika příkladech jsme si ukázali, co umí právě vydaná verze evitaDB `2025.2` a jak v evitaDB přistupujeme k problémům, se kterými se při vývoji webových i jiných aplikací setkáváme den co den. Dotazovací jazyk evitaDB je deklarativní a snažíme se, aby i složité dotazy zůstaly čitelné. Zaměřujeme se na běžné úlohy, jejichž řešení v univerzálních databázích bývá překvapivě složité. Část práce pak musíme odvést v aplikaci a kód, který kvůli tomu napíšeme, také udržovat.

Pokud vás článek zaujal nebo máte tip, jak některou z popsaných úloh vyřešit lépe, dejte nám vědět [na našem Discordu](https://discord.gg/VsNBWxgmSw).

<Note type="info">

**Poznámka**

Příklady pro PostgreSQL a MongoDB jsme vygenerovali pomocí velkého jazykového modelu (LLM) a mohou obsahovat chyby. Ilustrují ale postupy, které by vývojář při řešení podobných úloh pravděpodobně zvažoval.

</Note>
