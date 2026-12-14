```json
[
  {
    "level" : 1,
    "operation" : "OVERALL",
    "start" : "0",
    "arguments" : [ ],
    "spentTime" : "906084",
    "formattedSpentTime" : "0.906084ms",
    "selfTime" : "45335",
    "formattedSelfTime" : "0.045335ms",
    "stepsCount" : 2,
    "startedAt" : "2026-12-02T15:33:50.628745556Z",
    "metrics" : {
      "estimatedCardinality" : "39",
      "actualCardinality" : "39",
      "estimatedCost" : "585",
      "actualCost" : "546",
      "recordsReturned" : "20",
      "ioFetchCount" : "0",
      "ioFetchedSizeBytes" : "0",
      "prefetched" : false
    }
  },
  {
    "level" : 2,
    "operation" : "PLANNING",
    "start" : "32792",
    "arguments" : [ ],
    "spentTime" : "515833",
    "formattedSpentTime" : "0.515833ms",
    "selfTime" : "67084",
    "formattedSelfTime" : "0.067084ms",
    "stepsCount" : 4,
    "startedAt" : null,
    "metrics" : null
  },
  {
    "level" : 3,
    "operation" : "PLANNING_INDEX_USAGE",
    "start" : "41667",
    "arguments" : [ ],
    "spentTime" : "47875",
    "formattedSpentTime" : "0.047875ms",
    "selfTime" : "47875",
    "formattedSelfTime" : "0.047875ms",
    "stepsCount" : 0,
    "startedAt" : null,
    "metrics" : null
  },
  {
    "level" : 3,
    "operation" : "PLANNING_FILTER",
    "start" : "91792",
    "arguments" : [
      "Selected index: Index type: Live index: GLOBAL, estimated costs 585"
    ],
    "spentTime" : "326583",
    "formattedSpentTime" : "0.326583ms",
    "selfTime" : "5000",
    "formattedSelfTime" : "0.005000ms",
    "stepsCount" : 1,
    "startedAt" : null,
    "metrics" : null
  },
  {
    "level" : 4,
    "operation" : "PLANNING_FILTER_ALTERNATIVE",
    "start" : "92417",
    "arguments" : [
      "Index type: Live index: GLOBAL, estimated costs 585"
    ],
    "spentTime" : "321583",
    "formattedSpentTime" : "0.321583ms",
    "selfTime" : "321583",
    "formattedSelfTime" : "0.321583ms",
    "stepsCount" : 0,
    "startedAt" : null,
    "metrics" : null
  },
  {
    "level" : 3,
    "operation" : "PLANNING_SORT",
    "start" : "421584",
    "arguments" : [ ],
    "spentTime" : "62708",
    "formattedSpentTime" : "0.062708ms",
    "selfTime" : "62708",
    "formattedSelfTime" : "0.062708ms",
    "stepsCount" : 0,
    "startedAt" : null,
    "metrics" : null
  },
  {
    "level" : 3,
    "operation" : "PLANNING_EXTRA_RESULT_FABRICATION",
    "start" : "507792",
    "arguments" : [ ],
    "spentTime" : "11583",
    "formattedSpentTime" : "0.011583ms",
    "selfTime" : "11583",
    "formattedSelfTime" : "0.011583ms",
    "stepsCount" : 0,
    "startedAt" : null,
    "metrics" : null
  },
  {
    "level" : 2,
    "operation" : "EXECUTION",
    "start" : "560959",
    "arguments" : [ ],
    "spentTime" : "344916",
    "formattedSpentTime" : "0.344916ms",
    "selfTime" : "63583",
    "formattedSelfTime" : "0.063583ms",
    "stepsCount" : 2,
    "startedAt" : null,
    "metrics" : null
  },
  {
    "level" : 3,
    "operation" : "EXECUTION_FILTER",
    "start" : "562459",
    "arguments" : [ ],
    "spentTime" : "143916",
    "formattedSpentTime" : "0.143916ms",
    "selfTime" : "143916",
    "formattedSelfTime" : "0.143916ms",
    "stepsCount" : 0,
    "startedAt" : null,
    "metrics" : null
  },
  {
    "level" : 3,
    "operation" : "EXECUTION_SORT_AND_SLICE",
    "start" : "706875",
    "arguments" : [
      "sortResolution=TREE_SPARSE_PROBEx1"
    ],
    "spentTime" : "137417",
    "formattedSpentTime" : "0.137417ms",
    "selfTime" : "137417",
    "formattedSelfTime" : "0.137417ms",
    "stepsCount" : 0,
    "startedAt" : null,
    "metrics" : null
  }
]
```