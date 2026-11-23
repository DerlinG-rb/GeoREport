package com.example.georeport.ui.common

import com.example.georeport.R
import com.example.georeport.domain.IncidentTypes

/** Resuelve iconos vectoriales uniformes para categorías actuales e históricas. */
fun incidentIcon(category: String): Int {
    val icons = listOf(R.drawable.ic_type_0, R.drawable.ic_type_1, R.drawable.ic_type_2, R.drawable.ic_type_3, R.drawable.ic_type_4, R.drawable.ic_type_5, R.drawable.ic_type_6, R.drawable.ic_type_7, R.drawable.ic_type_8, R.drawable.ic_type_9, R.drawable.ic_type_10, R.drawable.ic_type_11, R.drawable.ic_type_12, R.drawable.ic_type_13, R.drawable.ic_type_14, R.drawable.ic_type_15, R.drawable.ic_type_16)
    val current = IncidentTypes.names.indexOf(category)
    if(current >= 0) return icons[current]
    val legacy = IncidentTypes.legacy.indexOf(category)
    return icons[if(legacy >= 0) listOf(0, 2, 3, 5, 9, 11, 10, 16)[legacy] else 16]
}
