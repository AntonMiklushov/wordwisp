package com.miklushov.wordwisp.ui

import android.content.Context
import android.content.SharedPreferences
import android.os.Bundle
import android.os.Parcel
import androidx.activity.ComponentActivity
import com.miklushov.wordwisp.MainActivity
import com.miklushov.wordwisp.PROGRESS_PREFS
import com.miklushov.wordwisp.engine.GEN_VERSION
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment

/** The host is simulating a current install that has already completed its first start. */
internal fun SharedPreferences.Editor.currentTestInstall(): SharedPreferences.Editor =
    putInt("generator", GEN_VERSION)

internal fun restoreActivityWithSeededRoute() =
    Robolectric.buildActivity(MainActivity::class.java).let { activity ->
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences(PROGRESS_PREFS, Context.MODE_PRIVATE)
        check(prefs.edit().currentTestInstall().commit())
        activity.setup(currentSavedStateWithoutComposeRoute())
    }

internal fun currentSavedStateWithoutComposeRoute(): Bundle =
    savedStateWithoutComposeRoute().apply { putInt("generator", GEN_VERSION) }

internal fun savedStateWithoutComposeRoute(): Bundle {
    // Save Android state without a Compose screen overriding the route seeded in preferences.
    val state = Bundle()
    Robolectric.buildActivity(ComponentActivity::class.java).setup()
        .pause().stop().saveInstanceState(state).destroy()
    check(!state.isEmpty)
    val parcel = Parcel.obtain()
    return try {
        parcel.writeBundle(state)
        parcel.setDataPosition(0)
        requireNotNull(parcel.readBundle(MainActivity::class.java.classLoader))
    } finally {
        parcel.recycle()
    }
}
