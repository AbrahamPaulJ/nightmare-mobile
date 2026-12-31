package com.abrah.nightmare

import org.robolectric.pluginapi.TestEnvironmentLifecyclePlugin
import java.lang.reflect.Modifier
import javax.annotation.Priority

/**
 * ⭐ Every Robolectric test starts with the models of a first start: none installed, none imported, the first one selected
 * (`META-INF/services` names this class; Robolectric calls it before it sets a test up).
 *
 * ⚠⚠ Why it exists (2026-12-31): these objects outlive a test, their settings file does not. Three tests of SnapRefTest read MOSS's flow in place
 * of Anima's in a full run, because a class before them in the same JVM had left a MOSS selected; which class that is changes with every
 * `lanes.txt`. ⚠ Not in an Application of the suite's own: Robolectric makes it only for a test that asks for it, and those three do not.
 */
@Priority(1)
class FreshModels : TestEnvironmentLifecyclePlugin {
    override fun onSetupApplicationState() = first.forEach { (field, value) -> field.set(null, value) }

    private companion object {
        /** The objects' own first values, read once per sandbox, before any test. ⚠ A cache in a `val` is only emptied by a new selection. */
        val first = listOf(SelectedModel::class.java, ModelCatalog::class.java, CustomModels::class.java).flatMap { c ->
            c.declaredFields.filter { Modifier.isStatic(it.modifiers) && !Modifier.isFinal(it.modifiers) && !it.isSynthetic && !it.name.startsWith("$") }
                .map { it.isAccessible = true; it to it.get(null) }
        }
    }
}
