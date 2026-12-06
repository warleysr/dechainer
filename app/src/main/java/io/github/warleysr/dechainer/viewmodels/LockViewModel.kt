package io.github.warleysr.dechainer.viewmodels

import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.ViewModel

/**
 * Whether [io.github.warleysr.dechainer.activities.MainActivity] has been unlocked. Kept here so it
 * survives the Activity being recreated (e.g. on rotation) but not the process being killed.
 */
class LockViewModel : ViewModel() {
    val authenticated = mutableStateOf(false)
}
