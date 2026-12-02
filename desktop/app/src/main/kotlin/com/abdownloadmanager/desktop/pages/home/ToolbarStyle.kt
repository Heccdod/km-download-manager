package com.abdownloadmanager.desktop.pages.home

import androidx.compose.ui.graphics.Color
import ir.amirab.util.compose.action.MenuItem

enum class ToolbarActionId(val defaultAccentColor: Color) {
    NEW_DOWNLOAD(Color(0xFF0EA5E9)),
    RESUME(Color(0xFF10B981)),
    PAUSE(Color(0xFFF59E0B)),
    START_QUEUE(Color(0xFF3B82F6)),
    STOP_QUEUE(Color(0xFFF97316)),
    QUEUES(Color(0xFF8B5CF6)),
    SCHEDULER(Color(0xFF6366F1)),
    STOP_ALL(Color(0xFFEF4444)),
    DELETE(Color(0xFFEC4899)),
    SETTINGS(Color(0xFF06B6D4)),
}

sealed interface ToolbarEntry {
    data object Separator : ToolbarEntry
    data class Action(
        val id: ToolbarActionId,
        val item: MenuItem,
    ) : ToolbarEntry
}
