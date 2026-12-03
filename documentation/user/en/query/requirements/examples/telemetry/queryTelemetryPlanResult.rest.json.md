```json
{
  "arguments" : [ ],
  "formattedSelfTime" : "0.063876ms",
  "formattedSpentTime" : "0.602584ms",
  "metrics" : {
    "actualCardinality" : 1,
    "actualCost" : 79066,
    "estimatedCardinality" : 3,
    "estimatedCost" : 12509,
    "ioFetchCount" : 0,
    "ioFetchedSizeBytes" : 0,
    "prefetched" : false,
    "recordsReturned" : 1
  },
  "operation" : "OVERALL",
  "plan" : {
    "actualCost" : 79066,
    "children" : [
      {
        "actualCost" : 0,
        "children" : [ ],
        "description" : "4161 primary keys",
        "estimatedCost" : 4161,
        "hash" : 315514666705223814,
        "id" : 1,
        "refTo" : null,
        "resultCount" : 4161
      },
      {
        "actualCost" : 0,
        "children" : [ ],
        "description" : "3 primary keys",
        "estimatedCost" : 3,
        "hash" : -8215145950126514893,
        "id" : 2,
        "refTo" : null,
        "resultCount" : 3
      },
      {
        "actualCost" : 4159,
        "children" : [
          {
            "actualCost" : 0,
            "children" : [ ],
            "description" : "4159 primary keys",
            "estimatedCost" : 4159,
            "hash" : -3914219878353587432,
            "id" : 4,
            "refTo" : null,
            "resultCount" : 4159
          }
        ],
        "description" : "ATTRIBUTE FILTER `status`",
        "estimatedCost" : 8318,
        "hash" : -2856356740763830594,
        "id" : 3,
        "refTo" : null,
        "resultCount" : 4159
      }
    ],
    "description" : "AND",
    "estimatedCost" : 12509,
    "hash" : -6762344902855217310,
    "id" : 0,
    "refTo" : null,
    "resultCount" : 1
  },
  "selfTime" : 63876,
  "spentTime" : 602584,
  "start" : 0,
  "startedAt" : "2026-12-02T15:33:50.556990598Z",
  "steps" : [
    {
      "arguments" : [ ],
      "formattedSelfTime" : "0.083249ms",
      "formattedSpentTime" : "0.430792ms",
      "metrics" : null,
      "operation" : "PLANNING",
      "plan" : null,
      "selfTime" : 83249,
      "spentTime" : 430792,
      "start" : 51000,
      "startedAt" : null,
      "steps" : [
        {
          "arguments" : [ ],
          "formattedSelfTime" : "0.054292ms",
          "formattedSpentTime" : "0.054292ms",
          "metrics" : null,
          "operation" : "PLANNING_INDEX_USAGE",
          "plan" : null,
          "selfTime" : 54292,
          "spentTime" : 54292,
          "start" : 59917,
          "startedAt" : null,
          "steps" : [ ]
        },
        {
          "arguments" : [
            "Selected index: Index type: Live index: GLOBAL, estimated costs 12509"
          ],
          "formattedSelfTime" : "0.004709ms",
          "formattedSpentTime" : "0.269334ms",
          "metrics" : null,
          "operation" : "PLANNING_FILTER",
          "plan" : null,
          "selfTime" : 4709,
          "spentTime" : 269334,
          "start" : 117625,
          "startedAt" : null,
          "steps" : [
            {
              "arguments" : [
                "Index type: Live index: GLOBAL, estimated costs 12509"
              ],
              "formattedSelfTime" : "0.264625ms",
              "formattedSpentTime" : "0.264625ms",
              "metrics" : null,
              "operation" : "PLANNING_FILTER_ALTERNATIVE",
              "plan" : {
                "actualCost" : null,
                "children" : [
                  {
                    "actualCost" : null,
                    "children" : [ ],
                    "description" : "4161 primary keys",
                    "estimatedCost" : 4161,
                    "hash" : 315514666705223814,
                    "id" : 1,
                    "refTo" : null,
                    "resultCount" : null
                  },
                  {
                    "actualCost" : null,
                    "children" : [ ],
                    "description" : "3 primary keys",
                    "estimatedCost" : 3,
                    "hash" : -8215145950126514893,
                    "id" : 2,
                    "refTo" : null,
                    "resultCount" : null
                  },
                  {
                    "actualCost" : null,
                    "children" : [
                      {
                        "actualCost" : null,
                        "children" : [ ],
                        "description" : "4159 primary keys",
                        "estimatedCost" : 4159,
                        "hash" : -3914219878353587432,
                        "id" : 4,
                        "refTo" : null,
                        "resultCount" : null
                      }
                    ],
                    "description" : "ATTRIBUTE FILTER `status`",
                    "estimatedCost" : 8318,
                    "hash" : -2856356740763830594,
                    "id" : 3,
                    "refTo" : null,
                    "resultCount" : null
                  }
                ],
                "description" : "AND",
                "estimatedCost" : 12509,
                "hash" : -6762344902855217310,
                "id" : 0,
                "refTo" : null,
                "resultCount" : null
              },
              "selfTime" : 264625,
              "spentTime" : 264625,
              "start" : 118209,
              "startedAt" : null,
              "steps" : [ ]
            }
          ]
        },
        {
          "arguments" : [ ],
          "formattedSelfTime" : "0.014625ms",
          "formattedSpentTime" : "0.014625ms",
          "metrics" : null,
          "operation" : "PLANNING_SORT",
          "plan" : null,
          "selfTime" : 14625,
          "spentTime" : 14625,
          "start" : 391084,
          "startedAt" : null,
          "steps" : [ ]
        },
        {
          "arguments" : [ ],
          "formattedSelfTime" : "0.009292ms",
          "formattedSpentTime" : "0.009292ms",
          "metrics" : null,
          "operation" : "PLANNING_EXTRA_RESULT_FABRICATION",
          "plan" : null,
          "selfTime" : 9292,
          "spentTime" : 9292,
          "start" : 432417,
          "startedAt" : null,
          "steps" : [ ]
        }
      ]
    },
    {
      "arguments" : [ ],
      "formattedSelfTime" : "0.045916ms",
      "formattedSpentTime" : "0.107916ms",
      "metrics" : null,
      "operation" : "EXECUTION",
      "plan" : null,
      "selfTime" : 45916,
      "spentTime" : 107916,
      "start" : 494459,
      "startedAt" : null,
      "steps" : [
        {
          "arguments" : [ ],
          "formattedSelfTime" : "0.048542ms",
          "formattedSpentTime" : "0.048542ms",
          "metrics" : null,
          "operation" : "EXECUTION_FILTER",
          "plan" : null,
          "selfTime" : 48542,
          "spentTime" : 48542,
          "start" : 495375,
          "startedAt" : null,
          "steps" : [ ]
        },
        {
          "arguments" : [ ],
          "formattedSelfTime" : "0.013458ms",
          "formattedSpentTime" : "0.013458ms",
          "metrics" : null,
          "operation" : "EXECUTION_SORT_AND_SLICE",
          "plan" : null,
          "selfTime" : 13458,
          "spentTime" : 13458,
          "start" : 544334,
          "startedAt" : null,
          "steps" : [ ]
        }
      ]
    }
  ]
}
```