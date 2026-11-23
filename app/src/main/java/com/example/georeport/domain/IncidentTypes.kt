package com.example.georeport.domain

/** Catálogo ampliado; conserva las etiquetas históricas sin alterar su significado. */
object IncidentTypes {
    val names = listOf(
        "Baches y daños en la calzada",
        "Aceras dañadas",
        "Alumbrado público averiado",
        "Basura acumulada",
        "Contenedores dañados o desbordados",
        "Fugas de agua",
        "Alcantarillas obstruidas o sin tapa",
        "Inundaciones",
        "Deslizamientos o derrumbes",
        "Árboles caídos o ramas peligrosas",
        "Cables caídos o postes dañados",
        "Señalización vial dañada",
        "Semáforos averiados",
        "Obstáculos en vías o aceras",
        "Daños en parques o mobiliario público",
        "Vertidos o contaminación",
        "Otros"
    )
    private val symbols = listOf("▰", "▤", "☀", "▥", "▣", "≈", "⊗", "≋", "▲", "♣", "ϟ", "⚑", "●", "⚠", "▦", "◉", "…")
    val legacy = listOf("Bache / Vía en mal estado", "Falla de alumbrado público", "Basura / Escombros acumulados", "Fuga de agua / Alcantarillado", "Árbol / Rama con riesgo de caída", "Semáforo o señalización averiada", "Cableado / Poste con riesgo eléctrico", "Otro tipo de incidencia urbana")
    /** Valida etiquetas actuales e históricas sin eliminar reportes existentes. */
    fun accepts(value: String) = value in names || value in legacy
    /** Devuelve un pictograma estable por tipo; las categorías antiguas mantienen compatibilidad. */
    fun icon(value: String): String {
        val index = names.indexOf(value)
        if (index >= 0) return symbols[index]
        val old = legacy.indexOf(value)
        return if (old >= 0) symbols[listOf(0, 2, 3, 5, 9, 11, 10, 16)[old]] else "…"
    }
}
