---
title: Naslouchání tepu při zpracování transakcí
perex: |
  Jak dlouho musí klient čekat na potvrzení transakce? V evitaDB považujeme data zapsaná na disku za neměnná. Každou změnu proto připisujeme na konec datového souboru. Postupně se v něm ale hromadí zastaralé záznamy. Jakmile se jich nahromadí příliš mnoho, může databáze při zpracování transakce synchronně provést kompakci dat. Klient si tak na potvrzení transakce může počkat déle než obvykle. Ukážeme si, kdy si můžeme čekání zkrátit a jak z aplikace sledovat průběh transakce.
category: deep-dive
date: '16.05.2025'
author: 'Jan Novotný'
motive: ../en/assets/images/19-transaction-processing.png
proofreading: 'done'
commit: 5d364c31e78116ab2c31b2767329016e6aff8045
---

Začněme tím nejjednodušším způsobem, jak v evitaDB zapsat data v rámci transakce.

```java
final int appleBrandPk = evita.updateCatalog(
		"evita-tutorial",
		session -> {
			// create a new brand
			return session.createNewEntity(BrandEditor.class)
				.setName("Apple", Locale.ENGLISH)
				.upsertVia(session)
				.getPrimaryKey();
		}
	);
```

Z pohledu klienta vypadá těch pár řádků jednoduše, ale pod kapotou databázového serveru se děje [spousta věcí](https://evitadb.io/documentation/deep-dive/transactions#lifecycle-of-a-transaction). Na co vlastně klient čeká, když volá metodu `updateCatalog`? Odpověď nám napoví jediný argument navíc.

```java
final int appleBrandPk = evita.updateCatalog(
    "evita-tutorial",
    session -> {
        // create a new brand
        return session.createNewEntity(BrandEditor.class)
            .setName("Apple", Locale.ENGLISH)
            .upsertVia(session)
            .getPrimaryKey();
    },
    CommitBehavior.WAIT_FOR_CHANGES_VISIBLE
);
```

Druhý příklad se chová stejně jako první. Tentokrát ale výslovně říkáme, že při uzavírání relace chceme synchronně čekat, až se změny z naší transakce promítnou do sdíleného stavu databáze. Teprve pak je uvidí i ostatní klienti v nově otevřených relacích. Stejnou operaci můžeme provést i asynchronně.

```java
final CompletionStage<Integer> appleBrandPk = evita.updateCatalogAsync(
    "evita-tutorial",
    session -> {
        // create a new brand
        return session.createNewEntity(BrandEditor.class)
                .setName("Apple", Locale.ENGLISH)
                .upsertVia(session)
                .getPrimaryKey();
    },
    CommitBehavior.WAIT_FOR_CHANGES_VISIBLE
);
appleBrandPk.thenAccept(pk -> System.out.println("Brand created with pk: " + pk));
```

V tomto případě klient na dokončení transakce nečeká. Hned po provedení lambda výrazu dostane „příslib“ výsledku v podobě objektu `CompletionStage`. Pomocí `thenAccept` určíme, co se má stát, až transakce úspěšně skončí. V našem příkladu vypíšeme primární klíč, který databáze přidělila značce Apple. S tímto přístupem se často setkáte v reaktivním programování, kde se snažíme co nejméně blokovat vlákna čekáním na dokončení operací.

## Fáze zpracování transakce

Musíme vždy čekat, až budou změny viditelné? Výčtový typ `CommitBehavior` v rozhraní <SourceClass>evita_api/src/main/java/io/evitadb/api/TransactionContract.java</SourceClass> nám dává na výběr ze tří možností.

- **`WAIT_FOR_CONFLICT_RESOLUTION`** – Čekáme, až server potvrdí, že naše změny nejsou v konfliktu se změnami ze souběžných transakcí, které skončily dříve než ta naše.
- **`WAIT_FOR_WAL_PERSISTENCE`** – Čekáme, až server zapíše všechny změny z naší transakce do transakčního protokolu (WAL) na disku a dokončí operaci [fsync](https://en.wikipedia.org/wiki/Sync_(Unix)). V tu chvíli jsou změny bezpečně uložené, i když ještě nemusejí být viditelné pro ostatní klienty.
- **`WAIT_FOR_CHANGES_VISIBLE`** – Čekáme, až se všechny změny z naší transakce promítnou do sdíleného stavu databáze a budou viditelné v nově otevřených relacích.

Nejnáročnější částí zpracování transakce je právě zapracování změn do sdíleného stavu databáze. Na konci této fáze může navíc dojít ke [kompakci dat](https://evitadb.io/documentation/deep-dive/storage-model#cleaning-up-the-clutter), o které jsme se zmínili v úvodu. Ta vyžaduje velké množství diskových operací, a může tak citelně prodloužit čekání na dokončení zápisu.

Většina klientů ale nepotřebuje své změny vidět okamžitě. Obvykle jim stačí vědět, že databáze změny přijala a bezpečně uložila, takže zápis nebudou muset opakovat. Volbou `WAIT_FOR_WAL_PERSISTENCE` si proto mohou čekání na potvrzení transakce zkrátit.

## Co když vyprší časový limit volání gRPC?

Pokud evitaDB provozujeme jako samostatný server, klient s ním komunikuje pomocí [protokolu gRPC](https://grpc.io/docs/). Ten staví na HTTP/2 a umožňuje nastavit časový limit pro každé volání zvlášť. Když server v daném čase neodpoví, klient obdrží chybu.

Při uzavírání relace a potvrzování transakce používáme v gRPC unární volání. Klient odešle jeden požadavek a čeká na jednu odpověď. Co když ale čeká na zviditelnění změn a nastaví příliš krátký časový limit? Po jeho vypršení neví, jak transakce dopadla. Server ji už mohl přijmout a zapsat do WAL, jen se změny ještě nestihly promítnout do sdíleného stavu. Než se klient rozhodne transakci zopakovat, mohou být změny dávno viditelné. Zápis by tak zopakoval zbytečně.

<Note type="info">

Spojení může vypadnout i dřív, než klient obdrží potvrzení o dokončení fáze `WAIT_FOR_WAL_PERSISTENCE`. Pokud výpadek přeruší zpracování transakce ještě před jejím zápisem do WAL, je nutné transakci zopakovat. Jakmile ale server zápis do WAL úspěšně dokončí, pokračuje ve zpracování i po ztrátě spojení. Pokud už klient potvrzení dostal, ví, že zápis opakovat nemusí.

</Note>

Jak se tedy klient může dozvědět, kam až server se zpracováním transakce pokročil? Ukážeme si to na dalším příkladu volání `updateCatalogAsync`.

```java
final CommitProgress commitProgress = evita.updateCatalogAsync(
    "evita-tutorial",
    session -> {
        // create a new brand
        session.createNewEntity(BrandEditor.class)
                .setName("Apple", Locale.ENGLISH)
                .upsertVia(session);
    }
);
commitProgress.onConflictResolved()
    .thenAccept(
        commitVersions -> System.out.println(
            "Tx accepted, changes will be visible in version: " + commitVersions.catalogVersion() + "."
        )
    );
commitProgress.onWalAppended()
    .thenAccept(
        commitVersions -> System.out.println(
            "Tx written to WAL."
        )
    );
commitProgress.onChangesVisible()
    .thenAccept(
        commitVersions -> System.out.println(
            "Tx changes visible to all now."
        )
    );
```

Toto volání vrátí objekt <SourceClass>evita_api/src/main/java/io/evitadb/api/CommitProgress.java</SourceClass> se samostatným příslibem (`CompletionStage`) pro každou fázi zpracování transakce. Klient tak může na dokončení každé fáze reagovat zvlášť. V gRPC k tomu využíváme [streamování odpovědí ze serveru](https://grpc.io/docs/what-is-grpc/core-concepts/#server-streaming-rpc). Server může průběžně informovat klienta o postupu zpracování a pravidelnými zprávami (tzv. heartbeat) udržovat spojení i při delším čekání. Pokud používáte klienta pro Javu, o tyto podrobnosti se obvykle nemusíte starat.

Po spuštění příkladu uvidíme v konzoli následující zprávy.

```
Tx accepted, changes will be visible in version: 2.
Tx written to WAL.
Tx changes visible to all now.
```

## Závěr

O něco složitější příklad najdete v našem [tutoriálu](https://github.com/FgForrest/evitaDB-tutorial/blob/01.07-listening-to-transaction-processing/src/main/java/io/evitadb/tutorial/Main.java). Jednou z dalších výhod přístupu evitaDB je to, že po akceptaci transakce, dostáváte ihned informaci o tom, v jaké verzi se změny objeví v sdíleném stavu (v podobě `catalogVersion`). Všimli jste si první zprávy v konzoli? Hned po přijetí transakce, tedy už v první fázi, nám evitaDB sdělí, ve které verzi katalogu (`catalogVersion`) se změny projeví. Jak toho můžeme využít? Když otevřeme relaci pro čtení, můžeme zjistit, s jakou verzí katalogu pracuje, a porovnat ji s verzí, kterou nám server oznámil při přijetí transakce.

```java
final long currentCatalogVersion = evita.queryCatalog(
    "evita-tutorial",
    EvitaSessionContract::getCatalogVersion
);
```

Pokud je verze katalogu v relaci nižší než verze oznámená při přijetí transakce, naše změny v této relaci ještě neuvidíme. Můžeme se rozhodnout, zda budeme pracovat s dostupnými daty, nebo počkáme, až se změny projeví, a otevřeme novou relaci.

V řadě situací se nám takový přehled o průběhu transakce hodí. Při běžné práci s databází si ale většinou vystačíme se synchronním zápisem a nemusíme se zabývat tím, co se na serveru děje. Až to budeme potřebovat, můžeme v aplikaci sledovat jednotlivé fáze transakce a na každou zvlášť reagovat.
