package com.homeremote.app.net

sealed interface ConnectionState {
    data object Disconnected : ConnectionState
    data object Connecting : ConnectionState
    /** LG only: the TV is showing a "allow this device?" prompt. */
    data object WaitingForPairing : ConnectionState
    data object Connected : ConnectionState
    data class Error(val message: String) : ConnectionState
}
