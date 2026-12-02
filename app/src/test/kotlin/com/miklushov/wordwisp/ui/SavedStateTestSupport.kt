package com.miklushov.wordwisp.ui

import android.os.Bundle
import android.os.Parcel
import androidx.activity.ComponentActivity
import com.miklushov.wordwisp.MainActivity
import org.robolectric.Robolectric

internal fun restoreActivityWithSeededRoute() = Robolectric.buildActivity(MainActivity::class.java).setup(
    savedStateWithoutComposeRoute(),
)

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
