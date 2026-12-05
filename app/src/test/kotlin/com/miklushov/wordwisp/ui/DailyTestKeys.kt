package com.miklushov.wordwisp.ui

import com.miklushov.wordwisp.dailyId
import com.miklushov.wordwisp.engine.Tier

internal fun dailyKey(day: Int, tier: Tier) = "daily:${dailyId(day, tier)}"
