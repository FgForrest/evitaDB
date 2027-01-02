```json
[
  {
    "level" : 1,
    "operation" : "OVERALL",
    "start" : "0",
    "arguments" : [ ],
    "spentTime" : "688417",
    "formattedSpentTime" : "0.688417ms",
    "selfTime" : "76667",
    "formattedSelfTime" : "0.076667ms",
    "stepsCount" : 2,
    "startedAt" : "2026-12-02T15:33:50.61743939Z",
    "metrics" : {
      "estimatedCardinality" : "3",
      "actualCardinality" : "1",
      "estimatedCost" : "12509",
      "actualCost" : "79066",
      "recordsReturned" : "1",
      "ioFetchCount" : "0",
      "ioFetchedSizeBytes" : "0",
      "prefetched" : false
    },
    "plan" : [
      {
        "level" : 1,
        "id" : 0,
        "refTo" : null,
        "hash" : "-6762344902855217310",
        "description" : "AND",
        "estimatedCost" : "12509",
        "actualCost" : "79066",
        "resultCount" : 1,
        "childrenCount" : 3
      },
      {
        "level" : 2,
        "id" : 1,
        "refTo" : null,
        "hash" : "315514666705223814",
        "description" : "4161 primary keys",
        "estimatedCost" : "4161",
        "actualCost" : "0",
        "resultCount" : 4161,
        "childrenCount" : 0
      },
      {
        "level" : 2,
        "id" : 2,
        "refTo" : null,
        "hash" : "-8215145950126514893",
        "description" : "3 primary keys",
        "estimatedCost" : "3",
        "actualCost" : "0",
        "resultCount" : 3,
        "childrenCount" : 0
      },
      {
        "level" : 2,
        "id" : 3,
        "refTo" : null,
        "hash" : "-2856356740763830594",
        "description" : "ATTRIBUTE FILTER `status`",
        "estimatedCost" : "8318",
        "actualCost" : "4159",
        "resultCount" : 4159,
        "childrenCount" : 1
      },
      {
        "level" : 3,
        "id" : 4,
        "refTo" : null,
        "hash" : "-3914219878353587432",
        "description" : "4159 primary keys",
        "estimatedCost" : "4159",
        "actualCost" : "0",
        "resultCount" : 4159,
        "childrenCount" : 0
      }
    ]
  },
  {
    "level" : 2,
    "operation" : "PLANNING",
    "start" : "58292",
    "arguments" : [ ],
    "spentTime" : "428791",
    "formattedSpentTime" : "0.428791ms",
    "selfTime" : "78541",
    "formattedSelfTime" : "0.078541ms",
    "stepsCount" : 4,
    "startedAt" : null,
    "metrics" : null,
    "plan" : null
  },
  {
    "level" : 3,
    "operation" : "PLANNING_INDEX_USAGE",
    "start" : "67958",
    "arguments" : [ ],
    "spentTime" : "49875",
    "formattedSpentTime" : "0.049875ms",
    "selfTime" : "49875",
    "formattedSelfTime" : "0.049875ms",
    "stepsCount" : 0,
    "startedAt" : null,
    "metrics" : null,
    "plan" : null
  },
  {
    "level" : 3,
    "operation" : "PLANNING_FILTER",
    "start" : "131125",
    "arguments" : [
      "Selected index: Index type: Live index: GLOBAL, estimated costs 12509"
    ],
    "spentTime" : "274000",
    "formattedSpentTime" : "0.274000ms",
    "selfTime" : "4583",
    "formattedSelfTime" : "0.004583ms",
    "stepsCount" : 1,
    "startedAt" : null,
    "metrics" : null,
    "plan" : null
  },
  {
    "level" : 4,
    "operation" : "PLANNING_FILTER_ALTERNATIVE",
    "start" : "132000",
    "arguments" : [
      "Index type: Live index: GLOBAL, estimated costs 12509"
    ],
    "spentTime" : "269417",
    "formattedSpentTime" : "0.269417ms",
    "selfTime" : "269417",
    "formattedSelfTime" : "0.269417ms",
    "stepsCount" : 0,
    "startedAt" : null,
    "metrics" : null,
    "plan" : [
      {
        "level" : 1,
        "id" : 0,
        "refTo" : null,
        "hash" : "-6762344902855217310",
        "description" : "AND",
        "estimatedCost" : "12509",
        "actualCost" : null,
        "resultCount" : null,
        "childrenCount" : 3
      },
      {
        "level" : 2,
        "id" : 1,
        "refTo" : null,
        "hash" : "315514666705223814",
        "description" : "4161 primary keys",
        "estimatedCost" : "4161",
        "actualCost" : null,
        "resultCount" : null,
        "childrenCount" : 0
      },
      {
        "level" : 2,
        "id" : 2,
        "refTo" : null,
        "hash" : "-8215145950126514893",
        "description" : "3 primary keys",
        "estimatedCost" : "3",
        "actualCost" : null,
        "resultCount" : null,
        "childrenCount" : 0
      },
      {
        "level" : 2,
        "id" : 3,
        "refTo" : null,
        "hash" : "-2856356740763830594",
        "description" : "ATTRIBUTE FILTER `status`",
        "estimatedCost" : "8318",
        "actualCost" : null,
        "resultCount" : null,
        "childrenCount" : 1
      },
      {
        "level" : 3,
        "id" : 4,
        "refTo" : null,
        "hash" : "-3914219878353587432",
        "description" : "4159 primary keys",
        "estimatedCost" : "4159",
        "actualCost" : null,
        "resultCount" : null,
        "childrenCount" : 0
      }
    ]
  },
  {
    "level" : 3,
    "operation" : "PLANNING_SORT",
    "start" : "409208",
    "arguments" : [ ],
    "spentTime" : "17125",
    "formattedSpentTime" : "0.017125ms",
    "selfTime" : "17125",
    "formattedSelfTime" : "0.017125ms",
    "stepsCount" : 0,
    "startedAt" : null,
    "metrics" : null,
    "plan" : null
  },
  {
    "level" : 3,
    "operation" : "PLANNING_EXTRA_RESULT_FABRICATION",
    "start" : "433542",
    "arguments" : [ ],
    "spentTime" : "9250",
    "formattedSpentTime" : "0.009250ms",
    "selfTime" : "9250",
    "formattedSelfTime" : "0.009250ms",
    "stepsCount" : 0,
    "startedAt" : null,
    "metrics" : null,
    "plan" : null
  },
  {
    "level" : 2,
    "operation" : "EXECUTION",
    "start" : "505208",
    "arguments" : [ ],
    "spentTime" : "182959",
    "formattedSpentTime" : "0.182959ms",
    "selfTime" : "82251",
    "formattedSelfTime" : "0.082251ms",
    "stepsCount" : 2,
    "startedAt" : null,
    "metrics" : null,
    "plan" : null
  },
  {
    "level" : 3,
    "operation" : "EXECUTION_FILTER",
    "start" : "509625",
    "arguments" : [ ],
    "spentTime" : "74625",
    "formattedSpentTime" : "0.074625ms",
    "selfTime" : "74625",
    "formattedSelfTime" : "0.074625ms",
    "stepsCount" : 0,
    "startedAt" : null,
    "metrics" : null,
    "plan" : null
  },
  {
    "level" : 3,
    "operation" : "EXECUTION_SORT_AND_SLICE",
    "start" : "585000",
    "arguments" : [ ],
    "spentTime" : "26083",
    "formattedSpentTime" : "0.026083ms",
    "selfTime" : "26083",
    "formattedSelfTime" : "0.026083ms",
    "stepsCount" : 0,
    "startedAt" : null,
    "metrics" : null,
    "plan" : null
  }
]
```