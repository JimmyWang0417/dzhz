package com.xjtu.toolbox.agent

import com.xjtu.toolbox.bus.BusAgentTools
import com.xjtu.toolbox.bus.BusSource
import com.xjtu.toolbox.campusmap.CampusMapAgentTools
import com.xjtu.toolbox.degree.DegreeAgentTools
import com.xjtu.toolbox.degree.DegreeConfirmations
import com.xjtu.toolbox.degree.DegreeSource

/** Feature tools are registered once. Each mobile host supplies its session-bound data sources. */
fun mobileAgentModules(
    bus: BusSource,
    degree: DegreeSource?,
    accountId: String,
    current: () -> Boolean,
    locate: (suspend () -> Pair<Double, Double>?)? = null,
): List<AgentTools> = buildList {
    add(BusAgentTools(bus))
    // Without an explicit location provider the catalog requires a named origin and omits my_location.
    add(CampusMapAgentTools(locate))
    if (degree != null) {
        add(DegreeAgentTools(degree, current) { DegreeConfirmations.loadForAccount(accountId) })
    }
}
