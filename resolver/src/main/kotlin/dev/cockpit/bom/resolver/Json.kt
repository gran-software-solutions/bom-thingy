package dev.cockpit.bom.resolver

/**
 * Minimal hand-rolled JSON serialization for the report (no deps).
 */
object Json {

    fun write(report: Report): String {
        val sb = StringBuilder(1 shl 20)
        sb.append("{\n")
        str(sb, "project", report.project).append(",\n")
        sb.append("  \"generatedAt\": \"").append(report.generatedAt).append("\",\n")
        sb.append("  \"summary\": {\n")
        with(report.summary) {
            sb.append("    \"userClasses\": ").append(userClasses).append(",\n")
            sb.append("    \"resolvedRefs\": ").append(resolvedRefs).append(",\n")
            sb.append("    \"jdkRefs\": ").append(jdkRefs).append(",\n")
            sb.append("    \"unresolvedRefs\": ").append(unresolvedRefs).append(",\n")
            sb.append("    \"jars\": ").append(jars).append(",\n")
            sb.append("    \"conflictingClasses\": ").append(conflictingClasses).append("\n")
        }
        sb.append("  },\n")

        // artifacts
        sb.append("  \"artifacts\": [\n")
        report.artifacts.forEachIndexed { i, a ->
            sb.append("    {\"gav\": ").append(str(a.gav)).append(", \"file\": ").append(str(a.file))
                .append(", \"classCount\": ").append(a.classCount).append("}")
            sb.append(if (i == report.artifacts.lastIndex) "\n" else ",\n")
        }
        sb.append("  ],\n")

        // conflicts
        sb.append("  \"conflicts\": [\n")
        report.conflicts.forEachIndexed { i, c ->
            sb.append("    {\"fqn\": ").append(str(c.fqn)).append(", \"owners\": ").append(arr(c.owners)).append("}")
            sb.append(if (i == report.conflicts.lastIndex) "\n" else ",\n")
        }
        sb.append("  ],\n")

        // unresolved
        sb.append("  \"unresolved\": ").append(arr(report.unresolved)).append(",\n")

        // classes
        sb.append("  \"classes\": [\n")
        report.classes.forEachIndexed { i, c ->
            sb.append("    {\n      \"name\": ").append(str(c.name)).append(",\n      \"references\": [\n")
            c.references.forEachIndexed { j, r ->
                sb.append("        {\"fqn\": ").append(str(r.fqn))
                    .append(", \"status\": ").append(str(r.status.name.lowercase()))
                    .append(", \"owners\": ").append(arr(r.owners)).append("}")
                sb.append(if (j == c.references.lastIndex) "\n" else ",\n")
            }
            sb.append("      ]\n    }")
            sb.append(if (i == report.classes.lastIndex) "\n" else ",\n")
        }
        sb.append("  ]\n}\n")
        return sb.toString()
    }

    private fun arr(values: List<String>): String =
        values.joinToString(prefix = "[", postfix = "]") { str(it) }

    private fun str(value: String): String {
        val sb = StringBuilder(value.length + 2)
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch < ' ') sb.append("\\u%04x".format(ch.code)) else sb.append(ch)
            }
        }
        sb.append('"')
        return sb.toString()
    }

    private fun str(sb: StringBuilder, key: String, value: String): StringBuilder =
        sb.append("  ").append(str(key)).append(": ").append(str(value))
}
