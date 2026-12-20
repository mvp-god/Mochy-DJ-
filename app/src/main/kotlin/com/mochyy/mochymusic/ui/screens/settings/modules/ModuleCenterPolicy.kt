// UI-only predicates. They never change the registry or the resolver's order.
package com.mochyy.mochymusic.ui.screens.settings.modules

internal object ModuleCenterPolicy {
    fun matches(name: String, enabled: Boolean, query: String, enabledFilter: Boolean?): Boolean =
        (enabledFilter == null || enabled == enabledFilter) &&
            (query.isBlank() || name.contains(query.trim(), ignoreCase = true))

    // Dragging a filtered subset could move hidden modules in the global order.
    fun canReorder(yours: Boolean, subcategoryFiltered: Boolean, query: String, enabledFilter: Boolean?): Boolean =
        yours && !subcategoryFiltered && query.isBlank() && enabledFilter == null
}
