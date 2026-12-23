package app.lawnchair.arcstep

fun main() {
    val gate = WheelCloseGate()
    val queue = ArrayDeque<() -> Unit>()
    val calls = mutableListOf<String>()
    var dispatching = true
    var attached = true

    fun request(action: String) {
        gate.request(
            enqueue = { queue.addLast(it) },
            remove = {
                check(!dispatching) { "Removal during touch dispatch" }
                check(attached) { "Already detached" }
                calls.add("remove")
                // ViewGroup can dispatch CANCEL during removeView, before parent clears.
                request("cancel")
                attached = false
                true
            },
            afterClose = {
                check(!attached) { "Action ran before removal" }
                calls.add(action)
            },
        )
    }

    request("launch")
    check(gate.isClosing && attached && calls.isEmpty())
    request("duplicate dismiss")
    check(queue.size == 1)
    dispatching = false
    val finish = queue.removeFirst()
    finish()
    finish()
    request("late cancel")
    check(queue.isEmpty())
    check(calls == listOf("remove", "launch"))

    val orphan = WheelCloseGate()
    orphan.request(
        enqueue = { queue.addLast(it) },
        remove = { false }, // the parent already removed the wheel
        afterClose = { error("Ran an action on a detached wheel") },
    )
    queue.removeFirst()()
    check(orphan.isClosing && queue.isEmpty())
    println("OK: deferred removal, reentrant cancel, duplicate close, and detached wheel")
}
