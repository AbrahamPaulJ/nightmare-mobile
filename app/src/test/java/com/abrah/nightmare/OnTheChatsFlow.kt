package com.abrah.nightmare

import org.junit.rules.TestRule
import org.junit.runners.model.Statement

/** ⭐ The whole test works on the Chat's own flow, as its tools do ([HarnessViewModel.on]). [vm] is asked for after [start]. */
internal fun onTheChatsFlow(start: () -> Unit = {}, end: () -> Unit = {}, vm: () -> HarnessViewModel) = TestRule { base, _ ->
    object : Statement() {
        override fun evaluate() {
            try {
                start()
                vm().let { it.on(it.chatDesk) { base.evaluate() } }
            } finally {
                end()
            }
        }
    }
}
