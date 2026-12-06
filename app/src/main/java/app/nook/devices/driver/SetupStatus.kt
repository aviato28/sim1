package app.nook.devices.driver

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * One short status line per brand, shown under "Devices & accounts" in Settings. Brand agents
 * call [set] (e.g. "Bulb found at …", "Signed in as …"); the default is [NOT_SET_UP].
 */
class SetupStatus {
    private val flows = Brand.entries.associateWith { MutableStateFlow(NOT_SET_UP) }

    fun of(brand: Brand): StateFlow<String> = flows.getValue(brand).asStateFlow()

    fun set(brand: Brand, text: String) {
        flows.getValue(brand).value = text
    }

    companion object {
        const val NOT_SET_UP = "Not set up"
    }
}
