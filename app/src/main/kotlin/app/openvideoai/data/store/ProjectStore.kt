package app.openvideoai.data.store

import app.openvideoai.data.api.ApiJson
import app.openvideoai.domain.Project
import kotlinx.serialization.encodeToString
import java.io.File
import java.io.InputStream
import java.util.UUID

/** File-based project persistence under app-private storage: <root>/<projectId>/project.json + assets/. Writes are atomic. */
class ProjectStore(private val root: File) {
    init { root.mkdirs() }

    fun dir(id: String): File { require(id.matches(ID_RE)) { "invalid project id" }; return File(root, id) }
    fun assetsDir(id: String) = File(dir(id), "assets").also { it.mkdirs() }
    fun exportsDir(id: String) = File(dir(id), "exports").also { it.mkdirs() }

    /** Resolves a project-relative path and refuses anything that escapes the project directory. */
    fun resolve(id: String, rel: String): File {
        val base = dir(id).canonicalFile
        val f = File(base, rel).canonicalFile
        require(f.path.startsWith(base.path + File.separator)) { "path escapes project" }
        return f
    }

    fun create(name: String, now: Long = System.currentTimeMillis()): Project {
        val p = Project(id = UUID.randomUUID().toString().replace("-", "").take(12), name = name.ifBlank { "Untitled video" }, createdAt = now, updatedAt = now)
        save(p); return p
    }

    fun save(p: Project) {
        val d = dir(p.id); d.mkdirs()
        val tmp = File(d, "project.json.tmp")
        tmp.writeText(ApiJson.encodeToString(p.copy(updatedAt = System.currentTimeMillis())))
        if (!tmp.renameTo(File(d, "project.json"))) { File(d, "project.json").delete(); check(tmp.renameTo(File(d, "project.json"))) { "could not save project" } }
    }

    fun load(id: String): Project? = runCatching { ApiJson.decodeFromString<Project>(File(dir(id), "project.json").readText()) }.getOrNull()

    fun list(): List<Project> = (root.listFiles { f -> f.isDirectory && f.name.matches(ID_RE) } ?: emptyArray()).mapNotNull { load(it.name) }.sortedByDescending { it.updatedAt }

    fun delete(id: String): Boolean = dir(id).deleteRecursively()

    /** Copies [input] into the project's assets folder and returns the project-relative path. */
    fun importAsset(id: String, input: InputStream, fileName: String): String {
        val safe = fileName.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "asset" }
        var f = File(assetsDir(id), safe); var n = 1
        while (f.exists()) { f = File(assetsDir(id), "${safe.substringBeforeLast('.')}_${n++}.${safe.substringAfterLast('.', "bin")}") }
        input.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
        return "assets/${f.name}"
    }

    fun usedBytes(id: String): Long = dir(id).walkTopDown().filter { it.isFile }.sumOf { it.length() }

    companion object { val ID_RE = Regex("[A-Za-z0-9]{6,32}") }
}
