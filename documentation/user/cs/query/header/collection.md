---
title: Kolekce
date: '12.12.2024'
perex: Pouze několik omezení lze použít v hlavičce dotazu. Kolekce určuje cílovou entitní kolekci pro dotaz.
author: Ing. Jan Novotný
proofreading: done
preferredLang: evitaql
translated: 'true'
commit: cef96d8320d36c91c100c5dfc9c45020b5a7ad0d
---
## Kolekce

```evitaql-syntax
collection(
    argument:string!
)
```

<dl>
    <dt>argument:string!</dt>
    <dd>
        povinný řetězcový argument s názvem kolekce entit, ve které má dotaz hledat
    </dd>
</dl>

<LS to="e,j,c">Toto omezení určuje, ve které kolekci entit dotaz hledá.</LS>
<LS to="g,r">Kolekci entit určuje <LS to="g">název dotazu GraphQL</LS><LS to="r">URL koncového bodu</LS>.</LS>
Kolekci nemusíte uvádět<LS to="g,r"> při použití obecného <LS to="g">dotazu GraphQL</LS><LS to="r">koncového bodu</LS></LS>,
pokud [filterBy](../basics.md#filtrování) obsahuje omezení na globálně unikátní atribut.
To se hodí v jednom z nejdůležitějších scénářů v e-commerce, kdy požadované URI musí odpovídat jedné
z existujících entit (podrobný návod najdete v kapitole o [směrování](../../solve/routing.md)).