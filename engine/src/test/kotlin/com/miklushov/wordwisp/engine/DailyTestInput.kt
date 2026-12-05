package com.miklushov.wordwisp.engine

internal fun dailyEngine(language: String) =
    Engine(d1Asset(language, "lexicon.bin"), d1Asset(language, "certified.bin"))

internal fun dailyAt(engine: Engine, tier: Tier, day: Int) = engine.daily(tier, day)
