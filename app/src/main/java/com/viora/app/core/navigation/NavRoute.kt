package com.viora.app.core.navigation

/**
 * Every screen in the app and its navigation route string. A sealed class, so
 * `when (route)` is checked by the compiler and a typo'd route cannot compile.
 * The graph itself lives in VioraNavigation.
 */
sealed class NavRoute(val route: String) {
    object Home : NavRoute("home")
    object Scanner : NavRoute("scanner")
    object LinkMessage : NavRoute("link_message")
    object Result : NavRoute("result")
    object History : NavRoute("history")
}
