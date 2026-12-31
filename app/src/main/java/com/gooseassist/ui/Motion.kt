package com.gooseassist.ui

import androidx.compose.animation.core.CubicBezierEasing

/** Material emphasized motion curves, matching the feel used by Seal-like Material 3 apps. */
internal val MotionEmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
internal val MotionEmphasizedAccelerate = CubicBezierEasing(0.3f, 0f, 1f, 1f)
internal val MotionStandard = CubicBezierEasing(0.2f, 0f, 0f, 1f)
