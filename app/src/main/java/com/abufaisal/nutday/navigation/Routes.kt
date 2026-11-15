package com.abufaisal.nutday.navigation

import kotlinx.serialization.Serializable

@Serializable
data object HomeRoute

@Serializable
data object CaptureRoute

@Serializable
data class EditorRoute(val projectId: Long)

@Serializable
data class ExportRoute(val projectId: Long)

@Serializable
data class ResultRoute(val projectId: Long)

@Serializable
data object SettingsRoute

@Serializable
data object AboutRoute

@Serializable
data object LicensesRoute
