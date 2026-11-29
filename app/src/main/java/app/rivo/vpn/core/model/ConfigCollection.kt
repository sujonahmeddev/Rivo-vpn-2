package app.rivo.vpn.core.model

import java.util.UUID

data class ConfigCollection(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val colorHex: String = "#7950E8",
    val createdAt: Long = System.currentTimeMillis(),
)
