/*
 * Copyright 2026 Arcstep contributors
 * Licensed under the Apache License, Version 2.0.
 */
package app.lawnchair.arcstep

/** One close per wheel, even if removing it synchronously delivers a cancel event. */
internal class WheelCloseGate {
    private enum class State { OPEN, QUEUED, CLOSED }

    private var state = State.OPEN
    val isClosing get() = state != State.OPEN

    fun request(
        enqueue: (() -> Unit) -> Unit,
        remove: () -> Boolean,
        afterClose: () -> Unit,
    ) {
        if (isClosing) return
        state = State.QUEUED
        enqueue {
            if (state == State.QUEUED) {
                state = State.CLOSED
                if (remove()) afterClose()
            }
        }
    }
}
