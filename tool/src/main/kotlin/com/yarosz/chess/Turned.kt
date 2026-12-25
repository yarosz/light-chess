package com.yarosz.chess

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import com.yarosz.chess.games.InPersonState

/**
 * The whole screen turned 180 degrees when [turned] (PV99's Slide it across). At a screen's root it takes
 * Light's bars with it, and touches map through it. Light's plugin refuses `requestedOrientation`.
 */
fun Modifier.turned(turned: Boolean): Modifier = graphicsLayer { rotationZ = if (turned) 180f else 0f }

/** This page is drawn turned: only the In-person Game's own pages ever are, and they turn with its board. */
fun MenuPage.turned(state: InPersonState?): Boolean = ofInPersonGame && state?.view?.turned == true
