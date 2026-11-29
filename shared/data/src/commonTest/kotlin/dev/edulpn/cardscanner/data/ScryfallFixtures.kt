package dev.edulpn.cardscanner.data

/** One Scryfall card object per line, shaped like default_cards. Ids are invented. */
object ScryfallFixtures {
    const val SOL_RING_ID = "0afa0e33-4804-4b00-b625-c2d6b61090fc"
    const val SOL_RING_ORACLE = "6ad8011d-3471-4369-9d68-b264cc027487"
    const val DELVER_ID = "11bf83bb-c95b-4b4f-9a56-ce7a1816307a"
    const val DELVER_ORACLE = "53f6d1c5-1f6b-4f3d-9d7c-5d4b6d0f8a11"
    const val REVERSIBLE_ORACLE = "7a1c2b3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d"

    val SOL_RING = """{"object":"card","id":"$SOL_RING_ID","oracle_id":"$SOL_RING_ORACLE","name":"Sol Ring","lang":"en","released_at":"2021-04-23","layout":"normal","image_uris":{"small":"https://cards.scryfall.io/small/front/0/a/sol.jpg","normal":"https://cards.scryfall.io/normal/front/0/a/sol.jpg","large":"https://cards.scryfall.io/large/front/0/a/sol.jpg","art_crop":"https://cards.scryfall.io/art_crop/front/0/a/sol.jpg"},"mana_cost":"{1}","cmc":1.0,"type_line":"Artifact","color_identity":[],"legalities":{"commander":"legal","vintage":"restricted","pauper":"not_legal"},"games":["paper"],"finishes":["nonfoil"],"digital":false,"rarity":"uncommon","artist":"Mike Bierek","illustration_id":"9cfd2ff0-b90e-4f7e-8d71-d9a7a3a6a6b1","set":"c21","set_name":"Commander 2021","collector_number":"263","frame":"2015","promo":false,"prices":{"usd":"1.49","usd_foil":null,"eur":"1.20","tix":"0.03"}}"""

    val DELVER = """{"object":"card","id":"$DELVER_ID","oracle_id":"$DELVER_ORACLE","name":"Delver of Secrets // Insectile Aberration","lang":"en","released_at":"2011-09-30","layout":"transform","cmc":1.0,"type_line":"Creature — Human Wizard // Creature — Human Insect","color_identity":["U"],"legalities":{"pauper":"legal"},"finishes":["nonfoil","foil"],"digital":false,"rarity":"common","set":"isd","set_name":"Innistrad","collector_number":"51","frame":"2003","promo":false,"card_faces":[{"object":"card_face","name":"Delver of Secrets","mana_cost":"{U}","type_line":"Creature — Human Wizard","artist":"Matt Stewart","illustration_id":"2c4c2d1b-4c53-4f0c-8f1e-1d3a5b6c7d8e","image_uris":{"small":"https://cards.scryfall.io/small/front/1/1/delver.jpg","normal":"https://cards.scryfall.io/normal/front/1/1/delver.jpg"}},{"object":"card_face","name":"Insectile Aberration","mana_cost":"","type_line":"Creature — Human Insect","artist":"Matt Stewart","illustration_id":"3d5d3e2c-5d64-4a1d-9a2f-2e4b6c7d8e9f","image_uris":{"small":"https://cards.scryfall.io/small/back/1/1/delver.jpg"}}],"prices":{"usd":"0.25","usd_foil":"2.00"}}"""

    val DIGITAL_ONLY = """{"object":"card","id":"4b2c3d4e-5f60-4a71-8b82-9c93a4b5c6d7","oracle_id":"5c3d4e5f-6071-4b82-8c93-a4b5c6d7e8f9","name":"Arena Only Card","lang":"en","released_at":"2022-01-01","layout":"normal","type_line":"Instant","color_identity":["R"],"legalities":{},"finishes":["nonfoil"],"digital":true,"rarity":"rare","set":"ymid","set_name":"Alchemy: Innistrad","collector_number":"1","promo":false,"prices":{}}"""

    val REVERSIBLE = """{"object":"card","id":"6d4e5f60-7182-4c93-8da4-b5c6d7e8f9a0","name":"Island // Island","lang":"en","released_at":"2023-06-01","layout":"reversible_card","color_identity":[],"legalities":{"commander":"legal"},"finishes":["foil"],"digital":false,"rarity":"common","set":"sld","set_name":"Secret Lair Drop","collector_number":"1501","promo":false,"card_faces":[{"object":"card_face","name":"Island","type_line":"Basic Land — Island","oracle_id":"$REVERSIBLE_ORACLE","artist":"Test Artist","illustration_id":"7e5f6071-8293-4da4-9eb5-c6d7e8f9a0b1","image_uris":{"small":"https://cards.scryfall.io/small/front/6/d/island.jpg"}},{"object":"card_face","name":"Island","type_line":"Basic Land — Island","oracle_id":"$REVERSIBLE_ORACLE","artist":"Test Artist","illustration_id":"8f607182-93a4-4eb5-8fc6-d7e8f9a0b1c2"}],"prices":{"usd_foil":"3.10"}}"""

    val ALL_LINES = listOf(SOL_RING, DELVER, DIGITAL_ONLY, REVERSIBLE)
}
