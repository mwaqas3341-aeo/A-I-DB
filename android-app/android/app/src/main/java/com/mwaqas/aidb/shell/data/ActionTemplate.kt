package com.mwaqas.aidb.shell.data

/**
 * The tiny template language of the actions manifest (app-update/actions.json): `{field.reason}`, `{row.personal_no}`,
 * `{user.name}`, `{today}`, `{now}`. No Android classes are used, so it is tested on a computer.
 */
object ActionTemplate {
    private val PLACEHOLDER = Regex("\\{([A-Za-z0-9_.]+)\\}")

    /** Replaces every placeholder; unknown names become empty text. */
    fun render(template: String, lookup: (String) -> String?): String =
        PLACEHOLDER.replace(template) { m -> lookup(m.groupValues[1]) ?: "" }

    /** The placeholder name when the whole text is exactly one placeholder (so its type can be kept), else null. */
    fun single(template: String): String? = PLACEHOLDER.matchEntire(template.trim())?.groupValues?.get(1)

    fun placeholders(template: String): List<String> = PLACEHOLDER.findAll(template).map { it.groupValues[1] }.toList()
}
