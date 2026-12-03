```json
{
  "arguments" : [ ],
  "formattedSelfTime" : "0.064541ms",
  "formattedSpentTime" : "1.235333ms",
  "metrics" : {
    "actualCardinality" : 39,
    "actualCost" : 546,
    "estimatedCardinality" : 39,
    "estimatedCost" : 585,
    "ioFetchCount" : 0,
    "ioFetchedSizeBytes" : 0,
    "prefetched" : false,
    "recordsReturned" : 20
  },
  "operation" : "OVERALL",
  "plan" : null,
  "selfTime" : 64541,
  "spentTime" : 1235333,
  "start" : 0,
  "startedAt" : "2026-12-02T15:33:50.589024515Z",
  "steps" : [
    {
      "arguments" : [ ],
      "formattedSelfTime" : "0.068251ms",
      "formattedSpentTime" : "0.860292ms",
      "metrics" : null,
      "operation" : "PLANNING",
      "plan" : null,
      "selfTime" : 68251,
      "spentTime" : 860292,
      "start" : 51458,
      "startedAt" : null,
      "steps" : [
        {
          "arguments" : [ ],
          "formattedSelfTime" : "0.059166ms",
          "formattedSpentTime" : "0.059166ms",
          "metrics" : null,
          "operation" : "PLANNING_INDEX_USAGE",
          "plan" : null,
          "selfTime" : 59166,
          "spentTime" : 59166,
          "start" : 61542,
          "startedAt" : null,
          "steps" : [ ]
        },
        {
          "arguments" : [
            "Selected index: Index type: Live index: GLOBAL, estimated costs 585"
          ],
          "formattedSelfTime" : "0.019000ms",
          "formattedSpentTime" : "0.600667ms",
          "metrics" : null,
          "operation" : "PLANNING_FILTER",
          "plan" : null,
          "selfTime" : 19000,
          "spentTime" : 600667,
          "start" : 123458,
          "startedAt" : null,
          "steps" : [
            {
              "arguments" : [
                "Index type: Live index: GLOBAL, estimated costs 585"
              ],
              "formattedSelfTime" : "0.581667ms",
              "formattedSpentTime" : "0.581667ms",
              "metrics" : null,
              "operation" : "PLANNING_FILTER_ALTERNATIVE",
              "plan" : null,
              "selfTime" : 581667,
              "spentTime" : 581667,
              "start" : 124208,
              "startedAt" : null,
              "steps" : [ ]
            }
          ]
        },
        {
          "arguments" : [ ],
          "formattedSelfTime" : "0.103958ms",
          "formattedSpentTime" : "0.103958ms",
          "metrics" : null,
          "operation" : "PLANNING_SORT",
          "plan" : null,
          "selfTime" : 103958,
          "spentTime" : 103958,
          "start" : 737000,
          "startedAt" : null,
          "steps" : [ ]
        },
        {
          "arguments" : [ ],
          "formattedSelfTime" : "0.028250ms",
          "formattedSpentTime" : "0.028250ms",
          "metrics" : null,
          "operation" : "PLANNING_EXTRA_RESULT_FABRICATION",
          "plan" : null,
          "selfTime" : 28250,
          "spentTime" : 28250,
          "start" : 850625,
          "startedAt" : null,
          "steps" : [ ]
        }
      ]
    },
    {
      "arguments" : [ ],
      "formattedSelfTime" : "0.046417ms",
      "formattedSpentTime" : "0.310500ms",
      "metrics" : null,
      "operation" : "EXECUTION",
      "plan" : null,
      "selfTime" : 46417,
      "spentTime" : 310500,
      "start" : 924625,
      "startedAt" : null,
      "steps" : [
        {
          "arguments" : [ ],
          "formattedSelfTime" : "0.043250ms",
          "formattedSpentTime" : "0.043250ms",
          "metrics" : null,
          "operation" : "EXECUTION_FILTER",
          "plan" : null,
          "selfTime" : 43250,
          "spentTime" : 43250,
          "start" : 926000,
          "startedAt" : null,
          "steps" : [ ]
        },
        {
          "arguments" : [
            "sortResolution=TREE_SPARSE_PROBEx1"
          ],
          "formattedSelfTime" : "0.220833ms",
          "formattedSpentTime" : "0.220833ms",
          "metrics" : null,
          "operation" : "EXECUTION_SORT_AND_SLICE",
          "plan" : null,
          "selfTime" : 220833,
          "spentTime" : 220833,
          "start" : 969875,
          "startedAt" : null,
          "steps" : [ ]
        }
      ]
    }
  ]
}
```