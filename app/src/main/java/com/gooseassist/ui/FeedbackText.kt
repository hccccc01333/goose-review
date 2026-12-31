package com.gooseassist.ui

// Explicit allow-list. No game data, filenames, screenshots or log attachments.
internal fun feedbackText(version: String, description: String, device: String?): String = buildString {
    append("对局手记 · ").append(version)
    if (!device.isNullOrBlank()) append("\n设备 · ").append(device)
    append("\n").append(description.trim())
}
