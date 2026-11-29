package uz.droidxscript.scripts

/**
 * Metadata record for a script managed in [ScriptRepository].
 */
data class ScriptMetadata(
    val id: String,
    val name: String,
    val fileName: String,
    val isDefault: Boolean,
    val createdAtMs: Long,
    val updatedAtMs: Long,
)
