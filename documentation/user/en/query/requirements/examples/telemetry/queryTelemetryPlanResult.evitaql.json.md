```json
{
  "operation" : "OVERALL",
  "plan" : {
    "actualCost" : 79066,
    "children" : [
      {
        "description" : "4161 primary keys",
        "estimatedCost" : 4161,
        "hash" : 315514666705223814,
        "id" : 1,
        "resultCount" : 4161
      },
      {
        "description" : "3 primary keys",
        "estimatedCost" : 3,
        "hash" : -8215145950126514893,
        "id" : 2,
        "resultCount" : 3
      },
      {
        "actualCost" : 4159,
        "children" : [
          {
            "description" : "4159 primary keys",
            "estimatedCost" : 4159,
            "hash" : -3914219878353587432,
            "id" : 4,
            "resultCount" : 4159
          }
        ],
        "description" : "ATTRIBUTE FILTER `status`",
        "estimatedCost" : 8318,
        "hash" : -2856356740763830594,
        "id" : 3,
        "resultCount" : 4159
      }
    ],
    "description" : "AND",
    "estimatedCost" : 12509,
    "hash" : -6762344902855217310,
    "resultCount" : 1
  },
  "spentTime" : 887209,
  "startedAt" : "2026-12-02T15:33:50.690494556Z",
  "steps" : [
    {
      "operation" : "PLANNING",
      "spentTime" : 450125,
      "start" : 43875,
      "steps" : [
        {
          "operation" : "PLANNING_INDEX_USAGE",
          "spentTime" : 56833,
          "start" : 55209
        },
        {
          "arguments" : [
            "Selected index: Index type: Live index: GLOBAL, estimated costs 12509"
          ],
          "operation" : "PLANNING_FILTER",
          "spentTime" : 285084,
          "start" : 116250,
          "steps" : [
            {
              "arguments" : [
                "Index type: Live index: GLOBAL, estimated costs 12509"
              ],
              "operation" : "PLANNING_FILTER_ALTERNATIVE",
              "plan" : {
                "children" : [
                  {
                    "description" : "4161 primary keys",
                    "estimatedCost" : 4161,
                    "hash" : 315514666705223814,
                    "id" : 1
                  },
                  {
                    "description" : "3 primary keys",
                    "estimatedCost" : 3,
                    "hash" : -8215145950126514893,
                    "id" : 2
                  },
                  {
                    "children" : [
                      {
                        "description" : "4159 primary keys",
                        "estimatedCost" : 4159,
                        "hash" : -3914219878353587432,
                        "id" : 4
                      }
                    ],
                    "description" : "ATTRIBUTE FILTER `status`",
                    "estimatedCost" : 8318,
                    "hash" : -2856356740763830594,
                    "id" : 3
                  }
                ],
                "description" : "AND",
                "estimatedCost" : 12509,
                "hash" : -6762344902855217310
              },
              "spentTime" : 280000,
              "start" : 117167
            }
          ]
        },
        {
          "operation" : "PLANNING_SORT",
          "spentTime" : 14833,
          "start" : 407084
        },
        {
          "operation" : "PLANNING_EXTRA_RESULT_FABRICATION",
          "spentTime" : 34667,
          "start" : 427542
        }
      ]
    },
    {
      "operation" : "EXECUTION",
      "spentTime" : 380417,
      "start" : 506625,
      "steps" : [
        {
          "operation" : "EXECUTION_FILTER",
          "spentTime" : 32041,
          "start" : 507834
        },
        {
          "operation" : "EXECUTION_SORT_AND_SLICE",
          "spentTime" : 12041,
          "start" : 540209
        },
        {
          "operation" : "FETCHING",
          "spentTime" : 303583,
          "start" : 559542
        }
      ]
    }
  ]
}
```