package com.shadow.assistant.codegen

import com.shadow.assistant.data.ApiClient
import com.shadow.assistant.data.ChatOptions
import com.shadow.assistant.data.ChatTurn
import com.shadow.assistant.data.ModelTarget

data class ProjectFile(val path: String, val content: String)

data class CodeProject(
    val id: Long,
    val name: String,
    val request: String,
    val files: List<ProjectFile>
)

/** Dedicated flow for "build me an app / website / script": asks the model for a multi-file project and parses it. */
object CodeBuilder {

    private val SYSTEM = """
You are SHADOW's Project Builder. Produce a COMPLETE, runnable project for the user's request.
Output rules (strict):
1. First line: PROJECT: <short-kebab-case-name>
2. Then every file in exactly this format, with no other text between files:
=== FILE: relative/path/file.ext ===
<full file content>
=== END ===
3. No markdown fences, no commentary outside files. Paths are relative, never absolute and never contain "..".
4. Websites: plain index.html + style.css + script.js (no build step, no CDN, no external assets); link files by relative path.
5. Android apps: a compile-ready Gradle project (Kotlin + Jetpack Compose): settings.gradle.kts, build.gradle.kts, app/build.gradle.kts, app/src/main/AndroidManifest.xml and the Kotlin sources, arm64-v8a friendly.
6. Scripts / other: the minimal set of files plus a README.md with run instructions.
7. Reply language for README/comments: the user's language. Keep the project small but fully working.
""".trim()

    suspend fun build(targets: List<ModelTarget>, request: String, id: Long): CodeProject {
        val reply = ApiClient.chat(
            targets,
            listOf(ChatTurn(true, request)),
            ChatOptions(longForm = true, systemOverride = SYSTEM)
        )
        val files = parseFiles(reply.text)
        if (files.isEmpty()) {
            throw java.io.IOException(
                "মডেল প্রজেক্ট ফরম্যাটে উত্তর দেয়নি। আবার চেষ্টা করুন বা অনুরোধটা আরও পরিষ্কার করে বলুন।"
            )
        }
        val name = Regex("""(?m)^PROJECT:\s*(.+)$""").find(reply.text)?.groupValues?.get(1)?.trim()
            ?.let { slug(it) }?.takeIf { it.isNotBlank() } ?: slug(request).ifBlank { "shadow-project" }
        return CodeProject(id, name, request, files)
    }

    fun parseFiles(text: String): List<ProjectFile> {
        val out = mutableListOf<ProjectFile>()
        val re = Regex("""(?s)=== FILE:\s*(.+?)\s*===\r?\n(.*?)\r?\n=== END ===""")
        for (m in re.findAll(text)) {
            val path = safePath(m.groupValues[1]) ?: continue
            out += ProjectFile(path, stripFence(m.groupValues[2]))
        }
        if (out.isNotEmpty()) return out.distinctBy { it.path }

        // Fallback: fenced code blocks (```html ... ```) become files.
        val fence = Regex("""(?s)```([a-zA-Z0-9+#-]*)\r?\n(.*?)```""")
        var n = 0
        for (m in fence.findAll(text)) {
            val lang = m.groupValues[1].lowercase()
            val name = when (lang) {
                "html" -> "index.html"
                "css" -> "style.css"
                "js", "javascript" -> "script.js"
                "kotlin", "kt" -> "Main.kt"
                "python", "py" -> "main.py"
                "json" -> "data.json"
                "sh", "bash" -> "run.sh"
                else -> "file${++n}.txt"
            }
            out += ProjectFile(name, m.groupValues[2].trimEnd())
        }
        return out.distinctBy { it.path }
    }

    private fun stripFence(s: String): String {
        val t = s.trim('\r', '\n')
        val m = Regex("""(?s)^```[a-zA-Z0-9+#-]*\r?\n(.*?)\r?\n```\s*$""").find(t)
        return m?.groupValues?.get(1) ?: t
    }

    private fun safePath(raw: String): String? {
        val p = raw.trim().replace('\\', '/').trimStart('/')
        if (p.isEmpty() || p.split('/').any { it == ".." || it.isEmpty() }) return null
        if (p.length > 120 || !Regex("""[\w@.\-/ ]+""").matches(p)) return null
        return p
    }

    private fun slug(s: String): String =
        s.lowercase().replace(Regex("""[^a-z0-9]+"""), "-").trim('-').take(40)

    /** Inlines style.css / script.js references so a single-page preview works inside a WebView. */
    fun bundleHtml(project: CodeProject, htmlPath: String): String {
        val html = project.files.firstOrNull { it.path == htmlPath }?.content ?: return ""
        fun file(href: String): String? =
            project.files.firstOrNull { it.path == href.removePrefix("./") || it.path.endsWith("/" + href.removePrefix("./")) }?.content
        var out = Regex("""<link[^>]*href=["']([^"']+\.css)["'][^>]*>""", RegexOption.IGNORE_CASE).replace(html) { m ->
            file(m.groupValues[1])?.let { "<style>\n$it\n</style>" } ?: m.value
        }
        out = Regex("""<script[^>]*src=["']([^"']+\.js)["'][^>]*>\s*</script>""", RegexOption.IGNORE_CASE).replace(out) { m ->
            file(m.groupValues[1])?.let { "<script>\n$it\n</script>" } ?: m.value
        }
        return out
    }
}
