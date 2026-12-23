---
title: Odstraňování problémů
perex: Problémy se stávají. A když nastanou, je dobré být připraven. Tato kapitola vám má poskytnout znalosti a techniky pro diagnostiku problémů, když nastanou. Očekávejte, že tento článek bude rozšiřován, jakmile získáme více zkušeností s tím, co se již stalo.
date: '17.1.2023'
author: Ing. Jan Novotný
proofreading: done
preferredLang: java
translated: 'true'
commit: ccb0d5d50900bc53b89db18c46df73ddf40e95db
---
**Kapitolu ještě dopracováváme**

## Funkční problémy

### Dotaz vrací neplatný výsledek

### Webové API neodpovídá

## Výkonnostní problémy

### Dotaz je pomalý

### Zobrazování stránky je pomalé

### Databáze je celkově pomalá

Nejprve se podívejte na [nástroje pro pozorovatelnost](../../operate/observe.md) a ověřte:

- kolik dotazů databáze zpracuje za sekundu
- které úlohy běží na pozadí a jak dlouho
- kolik položek databáze načítá z disku
- jak vytížené jsou thread pooly
- které dotazy jsou nejpomalejší a která část zpracování dotazu zabírá nejvíce času

## Problémy se zdroji

### Datový adresář příliš narůstá

evitaDB používá [úložiště, do kterého data jen připisuje](https://en.wikipedia.org/wiki/Append-only). Databázové
soubory proto rostou a postupně se v nich hromadí historická i smazaná data. Aby se disk nezaplnil, databázový stroj
při vakuování asynchronně odstraňuje data, která už nikdy nebude potřebovat nebo která jsou mimo rozsah historie,
již chce vlastník uchovávat.

Pokud je adresář výrazně větší, než by odpovídalo očekávané velikosti pracovní datové sady, zkontrolujte následující:

1. **Jaké je [nastavení](../../operate/configure.md) vakuování.** Pokud si evitaDB ponechává příliš mnoho nepotřebných
   dat nebo uchovává historii záznamů příliš dlouho, soubor může narůst víc, než čekáte.
2. **Zda vakuování [běží pravidelně](../../operate/observe.md).** Při vysokém zatížení nebo velkém počtu zápisů
   nemusí vakuování stíhat.

Množství starých a nepotřebných dat i statistiky vakuování najdete na [panelu monitoringu](../../operate/observe.md).

<Note type="warning">
Vakuování zatím není implementované. Vývoj můžete sledovat v [úloze č. 41](https://github.com/FgForrest/evitaDB/issues/41).
Jakmile vakuování dokončíme, doplníme do této kapitoly konkrétní možnosti nastavení a dostupné metriky.
</Note>

### Hlášení o nedostatku paměti

### Operační systém ukončuje proces evitaDB