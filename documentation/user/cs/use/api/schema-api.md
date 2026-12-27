---
title: API pro práci se schématem
perex: 'V současné době můžete definovat schéma pomocí rozhraní API pro Javu, C#, REST a GraphQL. Tato kapitola popisuje všechny uvedené možnosti.'
date: '17.1.2023'
author: Ing. Jan Novotný
proofreading: done
preferredLang: java
translated: 'true'
commit: '1caae07d834ffb048038dae546f90e8a1bb42f2b'
---
<LS to="j">

## Imperativní definice schématu

Schéma lze programově definovat tímto způsobem:

<SourceCodeTabs setup="/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java" langSpecificTabOnly local>

[Imperativní definice schématu přes Java API](/documentation/user/en/use/api/example/imperative-schema-definition.java)
</SourceCodeTabs>

## Deklarativní definice schématu

evitaDB umožňuje definovat schéma typu entity i deklarativně. Strukturu entity, se kterou chcete pracovat, popište
v modelové třídě pomocí anotací evitaDB. Z modelu pak sestavíte schéma entity přes rozhraní
<SourceClass>evita_api/src/main/java/io/evitadb/api/EvitaSessionContract.java</SourceClass>:

<SourceCodeTabs setup="/documentation/user/en/use/api/example/declarative-model-example.java,/documentation/user/en/get-started/example/define-test-catalog.java" local>

[Deklarativní definice schématu přes Java API](/documentation/user/en/use/api/example/declarative-schema-definition.java)
</SourceCodeTabs>

Jako šablonu modelu můžete použít:

- [rozhraní](https://www.baeldung.com/java-interfaces)
- [třída](https://www.baeldung.com/java-pojo-class)
- [record](https://www.baeldung.com/java-record-keyword)

### Anotace pro definici schématu

K popisu modelu slouží následující anotace:

<dl>
    <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/Entity.java</SourceClass></dt>
    <dd>
        Anotace označuje typ entity. Patří pouze na typ v Javě (rozhraní, třídu nebo record).
    </dd>
    <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/PrimaryKey.java</SourceClass></dt>
    <dd>
        Anotace označuje [primární klíč](../schema.md#generování-primárního-klíče) entity. Patří na pole, getter
        nebo komponentu recordu typu [int](https://docs.oracle.com/javase/tutorial/java/nutsandbolts/datatypes.html).
    </dd>
    <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/Attribute.java</SourceClass></dt>
    <dd>
        Anotace na poli, getteru nebo komponentě recordu označuje [atribut](../schema.md#atributy) entity.
        U rozhraní můžete výchozí hodnotu zadat ve výchozí implementaci metody (viz příklad níže).
    </dd>
    <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/SortableAttributeCompound.java</SourceClass></dt>
    <dd>
        Anotace na třídě nebo recordu označuje [složený atribut pro řazení](../schema.md#složené-atributy-pro-řazení)
        entity. Spojuje několik atributů třídy do jednoho složeného atributu. Ten lze použít k řazení v dotazu,
        přímo k němu však přistupovat nelze.
    </dd>
    <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/SortableAttributeCompounds.java</SourceClass></dt>
    <dd>
        Anotace na třídě nebo recordu sdružuje více anotací `@SortableAttributeCompound`.
    </dd>
    <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/AssociatedData.java</SourceClass></dt>
    <dd>
        Anotace na poli, getteru nebo komponentě recordu označuje
        [asociovaná data](../schema.md#asociovaná-data) entity.
    </dd>
    <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/ParentEntity.java</SourceClass></dt>
    <dd>
        Anotace na poli, getteru nebo komponentě recordu označuje referenci na rodičovskou entitu v hierarchii.
        Modelová třída by měla být stejná jako třída entity
        (viz anotace `@Entity`).
    </dd>
    <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/Price.java</SourceClass></dt>
    <dd>
        Anotace patří na pole, getter nebo komponentu recordu, které zpřístupňují všechny ceny entity jako kolekci
        či pole prvků typu <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/PriceContract.java</SourceClass>.
        Touto anotací v modelové třídě entity povolíte
        [ceny](../schema.md#ceny) ve schématu entity.
    </dd>
    <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/PriceForSale.java</SourceClass></dt>
    <dd>
        Anotace patří na pole, getter nebo komponentu recordu typu
        <SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/PriceContract.java</SourceClass>,
        které zpřístupňují prodejní cenu entity. Touto anotací v modelové třídě entity povolíte
        [ceny](../schema.md#ceny) ve schématu entity.
    </dd>
    <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/Reference.java</SourceClass></dt>
    <dd>
        <p>Anotace na poli, getteru nebo komponentě recordu označuje [referenci](../schema.md#reference) na jinou entitu.
        Může odkazovat na jiný model (rozhraní, třídu nebo record) s vlastnostmi anotovanými pomocí
        `@ReferencedEntity` a `@ReferencedEntityGroup` a s atributy reference.</p>
        <p>Kromě základní konfigurace reference (`indexed`, `faceted`) anotace podporuje
        [podmíněné indexování faset](../schema.md#podmíněné-indexování-pomocí-výrazů) pomocí `facetedPartially`
        a [podmíněné histogramové indexování](../schema.md#histogramy-referencí) pomocí `bucketed`
        a `bucketedPartially`. Nastavení jednotlivých rozsahů můžete přepsat vnořenými anotacemi `@ScopeReferenceSettings`.</p>
    </dd>
    <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/ReflectedReference.java</SourceClass></dt>
    <dd>
        <p>Anotace na poli, getteru nebo komponentě recordu označuje [reflektovanou referenci](../schema.md#reference)
        na jinou entitu. Může odkazovat na jiný model (rozhraní, třídu nebo record) s vlastnostmi anotovanými pomocí
        `@ReferencedEntity` a `@ReferencedEntityGroup` a s atributy reference.</p>
        <p>Původní reference ještě nemusí ve schématu existovat. Musíte ji však definovat před potvrzením transakce
        nebo uzavřením relace (ve fázi zahřívání).</p>
    </dd>
    <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/ReferencedEntity.java</SourceClass></dt>
    <dd>
        Anotace na poli, getteru nebo komponentě recordu označuje odkaz na referencovanou entitu.
        Modelová třída by měla odpovídat modelu této entity
        (viz anotace `@Entity`).
    </dd>
    <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/ReferencedEntityGroup.java</SourceClass></dt>
    <dd>
        Anotace na poli, getteru nebo komponentě recordu označuje odkaz na entitu představující skupinu referencí.
        Modelová třída by měla odpovídat modelu této entity
        (viz anotace `@Entity`).
    </dd>
    <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/Expression.java</SourceClass></dt>
    <dd>
        <p>Anotace představuje hodnotu [výrazu v EvitaEL](../../query/expression-language.md). V anotacích
        `@Reference` a `@ScopeReferenceSettings` určuje vypočítané hodnoty nebo logické podmínky.</p>
        <p>Například `@Expression("$reference.referencedEntity.attributes['status'] == 'ACTIVE'")` definuje podmínku
        pro [podmíněné indexování faset](../schema.md#podmíněné-indexování-pomocí-výrazů) a
        `@Expression("$reference.referencedEntity.attributes['basicUnitValue'] ?? 0.0")` definuje hodnotu
        pro [histogramové indexování](../schema.md#histogramy-referencí). Výchozí prázdný řetězec znamená,
        že výraz chybí.</p>
    </dd>
    <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/Histogram.java</SourceClass></dt>
    <dd>
        <p>Nastavuje [histogramové indexování](../schema.md#histogramy-referencí) reference.
        V anotaci `@Reference` nebo `@ScopeReferenceSettings` definuje pojmenovaný histogramový index s volitelným
        výrazem, který pro každou referencovanou entitu vypočítá hodnotu pro zařazení do bucketu.</p>
        <p>Atribut `nameOfTheIndex` určuje název histogramu. Jedna reference může mít více pojmenovaných histogramů.
        Atribut `value` přijímá `@Expression`, který se vyhodnotí jako číselný atribut, například
        `@Histogram(nameOfTheIndex = "priceHistogram", value = @Expression("$reference.referencedEntity.attributes['price']"))`.</p>
        <p>Výraz `value` může vrátit skalární číselný atribut **nebo** číselný atribut typu `NumberRange`
        (`ByteNumberRange` až `BigDecimalNumberRange`). Pokud vrací interval, každá instance se započítá
        do všech bucketů, s nimiž se její interval překrývá, a výraz nesmí používat výchozí hodnotu přes `??`
        (viz [histogramy referencí](../schema.md#histogramy-referencí)). Volitelný prvek `assignedWhen` přijímá
        `@Expression`, který určuje, které instance budou do daného histogramu přispívat. Z instancí, které vyhoví
        `bucketedPartially`, se započítají jen ty, u nichž se `assignedWhen` vyhodnotí jako `true`.</p>
    </dd>
    <dt><SourceClass>evita_api/src/main/java/io/evitadb/api/requestResponse/data/annotation/ScopeReferenceSettings.java</SourceClass></dt>
    <dd>
        <p>V anotaci `@Reference` nebo `@ReflectedReference` přepisuje nastavení indexování referencí pro jednotlivé
        rozsahy. Každá instance platí pro jeden rozsah (např. `LIVE` nebo `ARCHIVED`) a může nezávisle přepsat
        `indexed`, `faceted`, `facetedPartially`, `bucketed` a `bucketedPartially` oproti výchozím hodnotám.</p>
        <p>Pokud nastavíte rozsah `LIVE` samostatně, obecné nastavení v `@Reference` se vůbec nepoužije.</p>
    </dd>
</dl>

Při definici schématu se metody, pole a komponenty recordu bez anotací vynechají. Následující příklad ukazuje,
jak může vypadat rozhraní entity produktu.

<SourceCodeTabs setup="/documentation/user/en/get-started/example/complete-startup.java" local>

[Příklad rozhraní modelu](/documentation/user/en/use/api/example/declarative-model-example.java)

</SourceCodeTabs>

<Note type="info">

Model použitý k definici schématu můžete v [dotazovacím API](query-data.md) zadat jako očekávaný typ výsledku.
evitaDB automaticky vygeneruje proxy třídu, která podkladovou obecnou datovou strukturu mapuje na váš kontrakt.
Podrobnosti najdete v [kapitole o konektoru pro Javu](../connectors/java.md#vlastní-kontrakty).

</Note>

</LS>

<LS to="g">

Na rozdíl od API pro Javu podporuje GraphQL API pouze imperativní definici schématu. K definici slouží atomické
mutace. Každá přidává, mění nebo odebírá malou část schématu. Při definici celého schématu obvykle předáváte
více mutací najednou.

<Note type="question">

<NoteTitle toggles="true">

##### Proč schéma definujeme pomocí mutací?
</NoteTitle>

Víme, že tento přístup není příliš uživatelsky přívětivý. Je to však jednoduchý a univerzální způsob, jak schéma
definovat programově. evitaDB s mutacemi pracuje i interně, takže jejich kolekci předává přímo databázovému stroji
na serveru. Počítáme s tím, že si vývojář používající GraphQL API vytvoří například knihovnu s buildery schémat entit,
které potřebné mutace vygenerují.

</Note>

Schéma katalogu můžete vytvořit nebo aktualizovat přes
[API pro schéma katalogu](/documentation/user/en/use/connectors/graphql.md#graphql-api-instances)
na adrese `https://your-server:5555/gql/evita/schema`:

<SourceCodeTabs setup="/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java" langSpecificTabOnly local>

[Imperativní definice schématu katalogu přes GraphQL API](/documentation/user/en/use/api/example/imperative-catalog-schema-definition.graphql)
</SourceCodeTabs>

Na stejné adrese můžete také aktualizovat schéma konkrétní kolekce entit pomocí příslušné mutace GraphQL:

<SourceCodeTabs setup="/documentation/user/en/use/api/example/imperative-schema-definition.java" langSpecificTabOnly local>

[Imperativní definice schématu kolekce přes GraphQL API](/documentation/user/en/use/api/example/imperative-collection-schema-definition.graphql)
</SourceCodeTabs>

</LS>

<LS to="r">

Na rozdíl od API pro Javu podporuje REST API pouze imperativní definici schématu. K definici slouží atomické
mutace. Každá přidává, mění nebo odebírá malou část schématu. Při definici celého schématu obvykle předáváte
více mutací najednou.

<Note type="question">

<NoteTitle toggles="true">

##### Proč schéma definujeme pomocí mutací?
</NoteTitle>

Víme, že tento přístup není příliš uživatelsky přívětivý. Je to však jednoduchý a univerzální způsob, jak schéma
definovat programově s ohledem na transakce. evitaDB s mutacemi pracuje i interně, takže jejich kolekci předává přímo
databázovému stroji na serveru. Počítáme s tím, že si vývojář používající REST API vytvoří například knihovnu
s buildery schémat entit, které potřebné mutace vygenerují.

</Note>

Schéma katalogu můžete vytvořit nebo aktualizovat přes
[API katalogu](/documentation/user/en/use/connectors/rest.md#rest-api-instances)
na adrese `https://your-server:5555/rest/evita/schema`:

<SourceCodeTabs setup="/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java" langSpecificTabOnly local>

[Imperativní definice schématu katalogu přes REST API](/documentation/user/en/use/api/example/imperative-catalog-schema-definition.rest)
</SourceCodeTabs>

Schéma konkrétní kolekce entit můžete aktualizovat mutací přes REST API. Pro kolekci `Product` použijte například
adresu `https://your-server:5555/rest/evita/product/schema`:

<SourceCodeTabs setup="/documentation/user/en/use/api/example/imperative-schema-definition.java" langSpecificTabOnly local>

[Imperativní definice schématu kolekce přes REST API](/documentation/user/en/use/api/example/imperative-collection-schema-definition.rest)
</SourceCodeTabs>

V odpovědích se schématem REST API vynechává nevyplněná volitelná pole, jako jsou popisy, upozornění na zastaralost,
výchozí hodnoty atributů, typy skupin referencí a varianty jejich názvů nebo histogramové výrazy. Chybějící
`conflictResolution` znamená, že katalog nebo kolekce politiku řešení konfliktů dědí.

</LS>

<LS to="c">

Na rozdíl od klienta pro Javu podporuje klient pro C# pouze imperativní definici schématu. Schéma sestavujete
pomocí builderu s rozhraním <SourceClass>EvitaDB.Client/Models/Schemas/IEntitySchemaBuilder.cs</SourceClass>.
Klient pak builder převede na kolekci mutací a odešle je na server.

## Imperativní definice schématu

Schéma lze programově definovat tímto způsobem:

<SourceCodeTabs setup="/documentation/user/en/get-started/example/complete-startup.java,/documentation/user/en/get-started/example/define-test-catalog.java" langSpecificTabOnly local>

[Imperativní definice schématu přes API klienta pro C#](/documentation/user/en/use/api/example/imperative-schema-definition.cs)
</SourceCodeTabs>

</LS>

<LS to="e">
Schéma v současnosti nelze definovat pomocí EvitaQL. Tuto možnost v nejbližší době neplánujeme, protože pro definici
schématu podle nás stačí stávající možnosti (Java, GraphQL, REST API).
</LS>