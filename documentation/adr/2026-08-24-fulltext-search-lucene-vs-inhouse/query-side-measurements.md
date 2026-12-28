# Fulltext query-side measurements

This note retains aggregate observations from production-derived data and click logs. The query strings, records
and catalog identifiers have been removed. See the [decision record](README.md) for the implemented policy.

## Product-family ranking, 14 Nov 2026

The replay compared the parent of `dc232a6a4a` with that weighted-place commit, first on entity keys. The live
storefront ranked separate variants and then grouped them into parents for display. An entity-key comparison
treated related candidates as unrelated. The apparent cross-place regression on raw keys was confounded by the
clicked parent lacking description text that its variants carried.

| Replay and arm | Result-page MRR | Autocomplete MRR |
| --- | ---: | ---: |
| Raw entity keys, before weighted places | 0.2978 | 0.3612 |
| Raw entity keys, weighted places and bonus 0.3 | 0.2503 | 0.3363 |
| Raw entity keys, weighted places and bonus 0 | 0.3085 | 0.3740 |
| Grouped into families, before weighted places | 0.3284 | 0.4023 |
| Grouped into families, weighted places and bonus 0.3 | 0.3487 | 0.4241 |
| Grouped into families, weighted places and bonus 0 | 0.3396 | 0.4156 |
| Filter to parents only | 0.3029 | 0.4072 |
| Parents composing variant text, bonus 0.3 | 0.3633 | 0.4318 |
| Parents composing variant text, bonus 0 | 0.3404 | 0.4154 |

On the raw entity-key replay, result-page hit rate at five fell from 45.1% to 36.2%. Adjacent-pair agreement
moved from 55.4% to 56.4% on the result page and from 62.3% to 57.3% in autocomplete. The ablation did not exercise
multi-value fields, multiple search sources, query weights or reference places. The comparison by family is
the basis for keeping 0.3 (internal, §6–§10).

To reproduce the composition scenario, create a master/variant relation, declare its inverse searchable
through composition, search the master entities, then compare against grouping the flat results by family.
A status filter on masters filters master entities. It does not filter the text contributed by variants
through the composing reference.

## Content blocks composed into product search, 10–11 Nov 2026

Four locale catalogs were rebuilt at `0574f6638c`. Production exports supplied content blocks and their owner
assignments. Catalog reference pointers and exported keys did not agree, so the replay used the exported
owner-to-block links. Live product coverage under those links was 80% in Czech, 71% in Slovak, 74% in Polish
and 67% in Romanian. The independent footprint estimate using products holding block text was 79%, 71%, 73%
and 66%. Owners per block had p50 1 and maximum 10 (internal, §2–§4).

The untreated baseline and an ordinary reference without a composition declaration matched byte for byte
across seven cohorts. Declaring composition at weight 0.5 changed Czech result-page mean reciprocal rank
(MRR) from 0.231 to 0.250, any-match recall from 0.706 to 0.852 and recall at 100 from 0.684 to 0.796.
Slovak result-page MRR moved from 0.251 to 0.275. Czech autocomplete moved from 0.361 to 0.371. At weight 1.0,
Czech result-page MRR was 0.256, with more autocomplete clicks pushed beyond the top 100. Weight 0.25 trailed
0.5 slightly. Polish and Romanian cohorts were too small to rank the weights.

These MRRs average distinct replay rows. Weighting Czech result-page rows by clicks gave 0.499 for the
production order, 0.250 for the baseline and 0.265 with blocks. The lifted exact-term bound was about
16,242 owner postings for one block place and 32,500 for a word in both title and content, under 1% of
the allowance on this catalog (internal, §3–§5).

## Comparison with production ordering

A separate click replay reconciled 50,069 clicks. The candidate listing placed 77.7% in the top 100,
3.8% below it and 18.5% outside the match set. On an identical adjacent-pair measure, the candidate
ordering led in five of six submitted-search cohorts. For retrieval-conditioned per-click rank, it was
worse on 48.6% and better on 26.4%. Production led the autocomplete pair comparison by 3–9 percentage
points, but the menu showed about five choices, so production hit rate at five is 100% by construction.
Logged click positions disagreed with the saved shown lists on 6–78% of clicks, and on 70–78% of
the submitted-search clicks in one cohort. Use the actual shown position and group by family before
attributing any rank gain to the scorer (internal, §1–§4).

## Planner-path cost refit, 30 Oct 2026

`TextMatchesQueryBenchmark` at `54d63943cc` ran 288 queries per method on each corpus (1, 2 and 3 words,
3 frequency bands, 32 queries per cell). Each of the 3 JMH forks reported all queries. Use the median
of per-fork query medians. The log retained summed postings and match counts, so the early model used the
conservative bound `min(S/k, N)` for the match count, with total postings `S`, word count `k` and corpus
size `N`. The shipped budget can use each word's own posting count.

| Observation | CMS corpus | E-commerce corpus |
| --- | ---: | ---: |
| Collection and locale size | 972,611 | 133,879 |
| Summed postings | 1–1,042,776 | 2–115,018 |
| Maximum match set | 235,986 | 29,714 |
| Plain per-query median range | 9–584 µs | 9–272 µs |
| Ranked per-query median range | 10–3,469 µs | 10–528 µs |
| Old P1 model over measured time, median for high frequency | 7.2× | 4.9× |
| Ranked per-fork spread, median / p90 / max | 1.7% / 43% / 75% | 5.6% / 10% / 17% |

The robust ranked CMS fit measured 13.10 µs fixed, 3.76 µs per extra word, 4.03 ns per summed posting
and 13.06 ns per match, with median absolute relative error 22%. The plain fit's error was 38%.
The CMS ranked model transferred to the e-commerce corpus with median predicted/measured ratio 0.90.
The density-split ranked fit priced sparse/dense postings at 6.40/3.00 ns on CMS and 7.90/4.15 ns on
e-commerce. The workload had median ranked overhead of 2.0 µs in the rare cells.

The pooled sparse fit used 12.09 µs fixed, 4.46 µs per extra word, 6.97 ns per posting and 13.53 ns per
match. The conservative posting coefficient was 12.5 ns. Under the historical `25 ns × N` envelope and
the conservative match bound, these fits predicted the following posting caps for 1, 2 and 3 words.

| Fit | 1,000,000 documents | 133,879 documents |
| --- | --- | --- |
| Sparse median | 1.64 / 1.82 / 2.18 million | 0.22 / 0.24 / 0.29 million |
| Sparse pessimistic | 0.96 / 1.30 / 1.47 million | 0.13 / 0.17 / 0.20 million |

A 1.04-million-posting dense query took 1.824 ms, 7.5% of its 24.3 ms allowance and 73% of the
pessimistic posting cap. The fit extrapolated sparse cases about 10× beyond observed postings
(177,000 on CMS and 25,000 on e-commerce). Its results explain the design, while the shipped rule uses
its own fixed floor, coefficients and expansion charges (internal, §1–§6).

## Dictionary cap and signed-key scoring, 2–3 Dec 2026

The CMS dictionary comparison ran 35 clean forks out of 36. The e-commerce scorer comparison ran 79 clean
forks out of 80, maximum measured host busy time 27%. The cut-free and lower-cap variants changed which
entities or order the engine returned. Compare these numbers as corpus-specific differences, without assuming
that every uncapped match was relevant.

| Compared with cap 100 | Fragments, filter / ranked time | Wide, filter / ranked time |
| --- | --- | --- |
| Cap 50 | 0.842× / 0.889× | 0.998× / 0.994× |
| Uncapped | 5.02× / 2.87× | 1.15× / 1.13× |

At cap 50, 102/128 fragment and 41/128 wide queries differed from cap 100. Uncapped, 94/128 fragment
and 23/128 wide queries differed. The uncapped plain fragment ratio was 1.27× at p50 and 14.7× at p99,
with the slowest query at 1.15 s versus 0.10 s, and 2.4× bytes per operation. The cap-50 fragment time
ratios have 90% intervals of 0.803–0.894 for filtering and 0.882–0.914 for ranking. The uncapped filtering
ratio has interval 4.76–5.19.

The scorer was compared before and after the signed-key fix, using 64 fixed queries per set.

| Query set | Filter fix/base | Ranked fix/base |
| --- | ---: | ---: |
| Single words | 1.032 | 1.023 |
| Vocabulary | 0.991 | 0.983 |
| Names | 1.008 | 1.009 |
| Wide | 0.994 | 1.020 |
| Fragments | 1.004 | 0.999 |

Every set returned identical results and used the same bytes per operation. Every 90% interval included 1.0.
The single-word filter shift was 3.2% with interval 0.992–1.036, and the round-paired ranked ratio was 0.996.
Long corpus-derived queries were left unmeasured because the old sampler sent whole values and hit the query's
word limit. The benchmark did not price reference fan-out (internal, §2–§4).
