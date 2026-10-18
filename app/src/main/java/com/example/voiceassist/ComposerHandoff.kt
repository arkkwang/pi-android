package com.example.voiceassist

import com.example.voiceassist.data.ConnectionConfig
import java.util.UUID

/** A one-time in-process handoff, never a persistent draft or a send authorization. */
internal object ComposerHandoff {
    data class Content(val connection: ConnectionConfig, val cwd: String, val text: String)
    private var pending: Pair<String, Content>? = null
    @Synchronized fun offer(connection: ConnectionConfig, cwd: String, text: String): String {
        require(cwd.isNotBlank() && text.isNotBlank() && text.length <= 100000)
        return UUID.randomUUID().toString().also { pending = it to Content(connection, cwd, text) }
    }
    @Synchronized fun take(token: String, connection: ConnectionConfig): Content? {
        val entry = pending ?: return null
        if (entry.first != token) return null
        pending = null
        return entry.second.takeIf { it.connection == connection }
    }
}
