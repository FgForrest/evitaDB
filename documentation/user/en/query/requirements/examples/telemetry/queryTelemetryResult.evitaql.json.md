```json
{
  "operation" : "OVERALL",
  "spentTime" : 1998041,
  "startedAt" : "2026-12-02T15:33:50.793712223Z",
  "steps" : [
    {
      "operation" : "PLANNING",
      "spentTime" : 547375,
      "start" : 34333,
      "steps" : [
        {
          "operation" : "PLANNING_INDEX_USAGE",
          "spentTime" : 45584,
          "start" : 44416
        },
        {
          "arguments" : [
            "Selected index: Index type: Live index: GLOBAL, estimated costs 585"
          ],
          "operation" : "PLANNING_FILTER",
          "spentTime" : 386875,
          "start" : 92708,
          "steps" : [
            {
              "arguments" : [
                "Index type: Live index: GLOBAL, estimated costs 585"
              ],
              "operation" : "PLANNING_FILTER_ALTERNATIVE",
              "spentTime" : 380458,
              "start" : 94625
            }
          ]
        },
        {
          "operation" : "PLANNING_SORT",
          "spentTime" : 56292,
          "start" : 482958
        },
        {
          "operation" : "PLANNING_EXTRA_RESULT_FABRICATION",
          "spentTime" : 16667,
          "start" : 544583
        }
      ]
    },
    {
      "operation" : "EXECUTION",
      "spentTime" : 1405333,
      "start" : 592500,
      "steps" : [
        {
          "operation" : "EXECUTION_FILTER",
          "spentTime" : 39583,
          "start" : 593500
        },
        {
          "arguments" : [
            "sortResolution=TREE_SPARSE_PROBEx1"
          ],
          "operation" : "EXECUTION_SORT_AND_SLICE",
          "spentTime" : 110625,
          "start" : 633541
        },
        {
          "operation" : "FETCHING",
          "spentTime" : 1234958,
          "start" : 751708
        }
      ]
    }
  ]
}
```