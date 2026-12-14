```json
{
  "arguments" : [ ],
  "formattedSelfTime" : "0.064541ms",
  "formattedSpentTime" : "1.235333ms",
  "metrics" : {
    "actualCardinality" : "39",
    "actualCost" : "546",
    "estimatedCardinality" : "39",
    "estimatedCost" : "585",
    "ioFetchCount" : "0",
    "ioFetchedSizeBytes" : "0",
    "prefetched" : false,
    "recordsReturned" : "20"
  },
  "operation" : "OVERALL",
  "selfTime" : "64541",
  "spentTime" : "1235333",
  "start" : "0",
  "startedAt" : "2026-12-02T15:33:50.589024515Z",
  "steps" : [
    {
      "arguments" : [ ],
      "formattedSelfTime" : "0.068251ms",
      "formattedSpentTime" : "0.860292ms",
      "operation" : "PLANNING",
      "selfTime" : "68251",
      "spentTime" : "860292",
      "start" : "51458",
      "steps" : [
        {
          "arguments" : [ ],
          "formattedSelfTime" : "0.059166ms",
          "formattedSpentTime" : "0.059166ms",
          "operation" : "PLANNING_INDEX_USAGE",
          "selfTime" : "59166",
          "spentTime" : "59166",
          "start" : "61542",
          "steps" : [ ]
        },
        {
          "arguments" : [
            "Selected index: Index type: Live index: GLOBAL, estimated costs 585"
          ],
          "formattedSelfTime" : "0.019000ms",
          "formattedSpentTime" : "0.600667ms",
          "operation" : "PLANNING_FILTER",
          "selfTime" : "19000",
          "spentTime" : "600667",
          "start" : "123458",
          "steps" : [
            {
              "arguments" : [
                "Index type: Live index: GLOBAL, estimated costs 585"
              ],
              "formattedSelfTime" : "0.581667ms",
              "formattedSpentTime" : "0.581667ms",
              "operation" : "PLANNING_FILTER_ALTERNATIVE",
              "selfTime" : "581667",
              "spentTime" : "581667",
              "start" : "124208",
              "steps" : [ ]
            }
          ]
        },
        {
          "arguments" : [ ],
          "formattedSelfTime" : "0.103958ms",
          "formattedSpentTime" : "0.103958ms",
          "operation" : "PLANNING_SORT",
          "selfTime" : "103958",
          "spentTime" : "103958",
          "start" : "737000",
          "steps" : [ ]
        },
        {
          "arguments" : [ ],
          "formattedSelfTime" : "0.028250ms",
          "formattedSpentTime" : "0.028250ms",
          "operation" : "PLANNING_EXTRA_RESULT_FABRICATION",
          "selfTime" : "28250",
          "spentTime" : "28250",
          "start" : "850625",
          "steps" : [ ]
        }
      ]
    },
    {
      "arguments" : [ ],
      "formattedSelfTime" : "0.046417ms",
      "formattedSpentTime" : "0.310500ms",
      "operation" : "EXECUTION",
      "selfTime" : "46417",
      "spentTime" : "310500",
      "start" : "924625",
      "steps" : [
        {
          "arguments" : [ ],
          "formattedSelfTime" : "0.043250ms",
          "formattedSpentTime" : "0.043250ms",
          "operation" : "EXECUTION_FILTER",
          "selfTime" : "43250",
          "spentTime" : "43250",
          "start" : "926000",
          "steps" : [ ]
        },
        {
          "arguments" : [
            "sortResolution=TREE_SPARSE_PROBEx1"
          ],
          "formattedSelfTime" : "0.220833ms",
          "formattedSpentTime" : "0.220833ms",
          "operation" : "EXECUTION_SORT_AND_SLICE",
          "selfTime" : "220833",
          "spentTime" : "220833",
          "start" : "969875",
          "steps" : [ ]
        }
      ]
    }
  ]
}
```