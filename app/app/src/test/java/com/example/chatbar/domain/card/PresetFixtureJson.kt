package com.example.chatbar.domain.card

internal fun presetFixtureJson(name: String): String = when (name) {
    "blank-card.json" -> """
        {
          "schemaVersion": 10,
          "card": {
            "name": "Synthetic preset",
            "greeting": "Synthetic greeting"
          },
          "worldBooks": [
            {
              "id": "legacy-1",
              "name": "Legacy 1",
              "sourcePresetKey": "  ",
              "entries": [
                {
                  "id": "legacy-entry-1",
                  "content": "legacy content 1",
                  "constant": true
                }
              ]
            },
            {
              "id": "legacy-2",
              "name": "Legacy 2",
              "sourcePresetKey": "  ",
              "entries": [
                {
                  "id": "legacy-entry-2",
                  "content": "legacy content 2",
                  "constant": true
                }
              ]
            }
          ]
        }
    """.trimIndent()
    "card.json" -> """
        {
          "schemaVersion": 10,
          "card": {
            "name": "Synthetic preset",
            "greeting": "Synthetic greeting"
          }
        }
    """.trimIndent()
    "collision-card.json" -> """
        {
          "schemaVersion": 10,
          "card": {
            "name": "Synthetic preset",
            "greeting": "Synthetic greeting"
          },
          "worldBooks": [
            {
              "id": "source",
              "name": "Legacy local dependency",
              "entries": [
                {
                  "id": "legacy-entry",
                  "content": "legacy namespace content",
                  "constant": true
                }
              ]
            }
          ]
        }
    """.trimIndent()
    "other.json" -> """
        {
          "schemaVersion": 1,
          "book": {
            "id": "other-world",
            "name": "Other",
            "entries": [
              {
                "id": "other-entry",
                "content": "different synthetic content",
                "constant": true
              }
            ]
          }
        }
    """.trimIndent()
    "same-id-other.json" -> """
        {
          "schemaVersion": 1,
          "book": {
            "id": "world",
            "name": "Other",
            "entries": [
              {
                "id": "other-entry",
                "content": "different synthetic content",
                "constant": true
              }
            ]
          }
        }
    """.trimIndent()
    "same-name-other.json" -> """
        {
          "schemaVersion": 1,
          "book": {
            "id": "other-world",
            "name": "World",
            "entries": [
              {
                "id": "other-entry",
                "content": "different synthetic content",
                "constant": true
              }
            ]
          }
        }
    """.trimIndent()
    "swapped.json" -> """
        {
          "schemaVersion": 10,
          "card": {
            "name": "Synthetic preset",
            "greeting": "Synthetic greeting"
          },
          "worldBooks": [
            {
              "id": "explicit-1",
              "name": "Same book",
              "sourcePresetKey": "source",
              "sourcePresetVersion": 2,
              "entries": [
                {
                  "id": "entry-1",
                  "content": "explicit one",
                  "constant": true
                }
              ]
            },
            {
              "id": "explicit-2",
              "name": "Same book",
              "sourcePresetKey": "source",
              "sourcePresetVersion": 2,
              "entries": [
                {
                  "id": "entry-2",
                  "content": "explicit two",
                  "constant": true
                }
              ]
            }
          ]
        }
    """.trimIndent()
    "twins.json" -> """
        {
          "schemaVersion": 10,
          "card": {
            "name": "Synthetic preset",
            "greeting": "Synthetic greeting"
          },
          "worldBooks": [
            {
              "id": "explicit-2",
              "name": "Same book",
              "sourcePresetKey": "source",
              "sourcePresetVersion": 2,
              "entries": [
                {
                  "id": "entry-2",
                  "content": "explicit two",
                  "constant": true
                }
              ]
            },
            {
              "id": "explicit-1",
              "name": "Same book",
              "sourcePresetKey": "source",
              "sourcePresetVersion": 2,
              "entries": [
                {
                  "id": "entry-1",
                  "content": "explicit one",
                  "constant": true
                }
              ]
            }
          ]
        }
    """.trimIndent()
    "versions-card.json" -> """
        {
          "schemaVersion": 10,
          "card": {
            "name": "Synthetic preset",
            "greeting": "Synthetic greeting"
          },
          "worldBooks": [
            {
              "id": "explicit-2",
              "name": "Book 2",
              "sourcePresetKey": "source",
              "sourcePresetVersion": 2,
              "entries": [
                {
                  "id": "entry-2",
                  "content": "explicit two",
                  "constant": true
                }
              ]
            },
            {
              "id": "explicit-1",
              "name": "Book 1",
              "sourcePresetKey": "source",
              "sourcePresetVersion": 1,
              "entries": [
                {
                  "id": "entry-1",
                  "content": "explicit one",
                  "constant": true
                }
              ]
            }
          ]
        }
    """.trimIndent()
    "world.json" -> """
        {
          "schemaVersion": 1,
          "book": {
            "id": "world",
            "name": "World",
            "createdAt": 1,
            "updatedAt": 1,
            "entries": [
              {
                "id": "entry",
                "content": "same synthetic content",
                "constant": true
              }
            ]
          }
        }
    """.trimIndent()
    else -> error("Unknown fixture: $name")
}
