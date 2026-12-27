---
title: Modelování cenových politik
perex: Cenové politiky v B2B prostředí jsou často složité a vyžadují velkou dávku kreativity, aby byly přesně namodelovány a zároveň byly výpočty efektivní a rychlé. Tento článek obsahuje různé přístupy, které jsme v minulosti použili a které by vám mohly být užitečné. Očekává se, že tento článek bude postupně rozšiřován, jak budeme objevovat nové přístupy.
date: '25.2.2023'
author: Ing. Jan Novotný
proofreading: done
translated: 'true'
commit: '734e5a570edecd6d7697813622fe09fc1de1cd83'
---
## Základní model ceníků

Ve většině případů máte jeden hlavní ceník s prodejními cenami všech produktů. Obvykle mu říkáme *základní*. Velmi často se používá také *referenční* ceník, který obsahuje referenční tržní ceny nebo nejnižší ceny za poslední období. Ceny v referenčním ceníku označujeme jako neprodejní. Slouží ke srovnání se skutečnou prodejní cenou a k výpočtu slevy.

Další ceníky obvykle obsahují ceny jen pro část produktů a mají přednost před základním ceníkem. Používají se například pro vybrané zákazníky, produkty nebo regiony.

Po ověření totožnosti uživatele systém vybere ceníky, které pro něj platí, a seřadí je podle priority. Seznam uloží do relace nebo do [tokenu JWT](https://en.wikipedia.org/wiki/JSON_Web_Token) a použije ho při každém výpočtu ceny.

## Vyhněte se unikátnímu ceníku pro každého zákazníka

V některých případech je lákavé vytvořit unikátní ceník pro každého zákazníka. Doporučujeme se tomu co nejdéle vyhýbat, protože se tento přístup špatně škáluje. S počtem zákazníků a produktů roste počet ceníků a databáze se rychle zvětšuje. Prodejce málokdy stanovuje cenu každého produktu pro každého zákazníka zvlášť, protože by se taková databáze těžko udržovala. Když se podíváte, jak prodejce ceny stanovuje, většinou najdete pravidla, podle kterých můžete počet ceníků snížit.

### Sleva pro jednotlivé zákazníky

V B2B systémech se ceny někdy počítají tak, že se od ceny ze základního ceníku odečte sleva. Prodejce se vás může snažit přesvědčit, že každý zákazník má unikátní slevu. Podívejte se, jak jsou slevy rozložené. Možná zjistíte, že nejvyšší sleva je 15 % a že se všechny slevy zaokrouhlují na celá procenta. Takový případ snadno namodelujete. Místo ukládání slevy pro každého zákazníka vytvoříte pro každou výši slevy jeden ceník. Těch bude jen 15 a z nich pak vyberete podle slevy zákazníka.