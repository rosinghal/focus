package app.focus.core

data class ChangeSection(val title: String, val items: List<String>)

data class ChangeEntry(val version: String, val date: String, val sections: List<ChangeSection>)

private val ENTRY = Regex("""^## \[([^\]]+)]\s*(?:-\s*(.+))?$""")

/** Reads a Keep a Changelog file into versions, newest first as written, with plain text instead of markdown marks. */
fun parseChangelog(text: String): List<ChangeEntry> {
    val entries = mutableListOf<ChangeEntry>()
    var version = ""
    var date = ""
    var sections = mutableListOf<ChangeSection>()
    var title = ""
    var items = mutableListOf<String>()

    fun closeSection() {
        if (title.isNotEmpty() && items.isNotEmpty()) sections.add(ChangeSection(title, items.toList()))
        items = mutableListOf()
    }

    fun closeEntry() {
        closeSection()
        if (version.isNotEmpty()) entries.add(ChangeEntry(version, date, sections.toList()))
        sections = mutableListOf()
        title = ""
    }

    text.lineSequence().forEach { raw ->
        val line = raw.trimEnd()
        val entry = ENTRY.find(line)
        when {
            entry != null -> {
                closeEntry()
                version = entry.groupValues[1]
                date = entry.groupValues[2].trim()
            }
            version.isEmpty() -> Unit
            line.startsWith("### ") -> {
                closeSection()
                title = line.removePrefix("### ").trim()
            }
            line.startsWith("- ") -> items.add(plainText(line.removePrefix("- ")))
            line.startsWith("  ") && line.isNotBlank() && items.isNotEmpty() -> items[items.lastIndex] = items.last() + " " + plainText(line.trim())
        }
    }
    closeEntry()
    return entries
}

private fun plainText(markdown: String): String = markdown.replace("**", "").replace("`", "").replace(Regex("""\[([^\]]+)]\([^)]*\)"""), "$1")
