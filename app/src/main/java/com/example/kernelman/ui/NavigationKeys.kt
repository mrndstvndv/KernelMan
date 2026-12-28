package com.example.kernelman.ui

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable data object Main : NavKey

@Serializable data object Settings : NavKey

@Serializable data object Battery : NavKey

@Serializable data object Thermal : NavKey

@Serializable data object BypassCharging : NavKey

@Serializable data class ConfigureProfile(val profileId: String? = null) : NavKey

@Serializable data object SystemDoctor : NavKey

