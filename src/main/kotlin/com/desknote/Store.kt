package com.desknote

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonParser
import com.google.gson.TypeAdapter
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.SecureRandom
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle

/** 一份备份文件的信息：时间取自文件名，大小取自文件系统 */
data class BackupInfo(
    val file: File,
    val time: LocalDateTime,
    val sizeBytes: Long,
    /** 同一秒内的序号：1 = notes-时间.json，2 = notes-时间-2.json … */
    val sequence: Int = 1
)

/**
 * 便签数据保存在 %APPDATA%\DeskNote\notes.json（可用 dataDir 注入临时目录做测试），纯本地，不依赖云。
 * 备份保存在 backups/ 下的 notes-yyyyMMdd-HHmmss.json，最多保留 10 份。
 */
class Store(
    val dataDir: File = defaultDataDir(),
    private val clock: () -> LocalDateTime = { LocalDateTime.now() }
) {
    private val colorAdapter = object : TypeAdapter<NoteColor>() {
        override fun write(out: JsonWriter, value: NoteColor) {
            out.value(value.name)
        }

        override fun read(input: JsonReader): NoteColor {
            if (input.peek() == JsonToken.NULL) {
                input.nextNull()
                return NoteColor.TODO
            }
            return NoteColor.fromRaw(input.nextString())
        }
    }

    private val gson = GsonBuilder()
        .registerTypeAdapter(NoteColor::class.java, colorAdapter)
        .setPrettyPrinting()
        .create()

    private val file = File(dataDir, "notes.json")
    private val backupDir = File(dataDir, "backups")

    /**
     * 读取 notes.json。兼容旧版本文件：没有 archived 字段按空归档处理，便签/归档里没有 archivedAt 读出 0。
     * Gson 用反射直接给字段赋值、不会走 Kotlin 默认值，所以这里先把归档区逐条解析出来，
     * 再以空归档解析主体并补回；某条归档数据损坏只丢这一条，不影响活跃便签。
     */
    fun load(): AppState = runCatching {
        if (!file.exists()) return@runCatching AppState()
        val root = JsonParser.parseString(file.readText(Charsets.UTF_8))
        if (!root.isJsonObject) return@runCatching AppState()
        val obj = root.asJsonObject

        val archivedNotes = obj.get("archived")
            ?.takeIf { it.isJsonArray }
            ?.asJsonArray
            ?.mapNotNull { element ->
                if (!element.isJsonObject) null else runCatching { gson.fromJson(element, NoteState::class.java) }.getOrNull()
            }
            .orEmpty()

        val notesEl = obj.get("notes")
        if (notesEl == null || !notesEl.isJsonArray) {
            obj.add("notes", JsonArray())
        } else {
            // 非对象元素丢弃，避免一张坏数据拖垮整份便签文件
            val cleaned = JsonArray()
            notesEl.asJsonArray.forEach { item -> if (item.isJsonObject) cleaned.add(item) }
            obj.add("notes", cleaned)
        }
        obj.add("archived", JsonArray())

        val state = gson.fromJson(obj, AppState::class.java) ?: AppState()
        state.copy(archived = archivedNotes)
    }.getOrElse { AppState() }

    fun save(state: AppState) {
        runCatching {
            dataDir.mkdirs()
            val tmp = File(dataDir, "notes.json.tmp")
            tmp.writeText(gson.toJson(state), Charsets.UTF_8)
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    /** 局域网接口的访问令牌：首次生成后持久化，重启不变 */
    fun apiToken(): String {
        val tokenFile = File(dataDir, "api-token.txt")
        val saved = runCatching { tokenFile.readText(Charsets.UTF_8).trim() }.getOrNull().orEmpty()
        if (saved.length >= 16) return saved
        val token = SecureRandom().let { random ->
            val bytes = ByteArray(16)
            random.nextBytes(bytes)
            bytes.joinToString("") { "%02x".format(it) }
        }
        runCatching {
            dataDir.mkdirs()
            tokenFile.writeText(token, Charsets.UTF_8)
        }
        return token
    }

    /** 每次启动留一份快照，最多保留 10 份，误删/写坏时可从这里找回；失败不影响启动 */
    fun backup() {
        runCatching { backupNow() }
    }

    /**
     * 立即把当前 notes.json 复制一份到 backups/ 并返回新备份信息。
     * 同一秒内重复备份自动追加 -2、-3… 不会互相覆盖；总数只保留最近 MAX_BACKUPS 份（从最旧的删起）。
     * 没有可备份的数据或读写失败时抛 [BackupException]（中文原因）。
     */
    fun backupNow(): BackupInfo {
        if (!file.isFile) throw BackupException("还没有可备份的便签数据")
        if (!backupDir.isDirectory && !backupDir.mkdirs() && !backupDir.isDirectory) {
            throw BackupException("无法创建备份目录：${backupDir.absolutePath}")
        }
        val bytes = try {
            file.readBytes()
        } catch (e: Exception) {
            throw BackupException("无法读取便签数据：${e.message ?: "未知错误"}", e)
        }
        val now = clock()
        val stampTime = now.withNano(0)
        val stamp = stampTime.format(TIME_FORMAT)
        // 同一秒内序号只增不复用：清理旧备份腾出的序号不能回头再用，否则新备份会被当成最旧的一份删掉
        var sequence = (allBackups().filter { it.time == stampTime }.maxOfOrNull { it.sequence } ?: 0) + 1
        while (true) {
            if (sequence > MAX_SEQUENCE) throw BackupException("同一秒内备份次数过多，请稍后重试")
            val target = File(backupDir, backupName(stamp, sequence))
            val created = try {
                // 先原子占位：已存在就换下一个序号，保证同一秒内的备份互不覆盖
                target.createNewFile()
            } catch (e: Exception) {
                throw BackupException("无法写入备份文件：${target.absolutePath}（${e.message ?: "未知错误"}）", e)
            }
            if (!created) {
                sequence++
                continue
            }
            try {
                target.writeBytes(bytes)
            } catch (e: Exception) {
                target.delete()
                throw BackupException("写入备份文件失败：${target.absolutePath}（${e.message ?: "未知错误"}）", e)
            }
            pruneBackups()
            return BackupInfo(
                file = target,
                time = stampTime,
                sizeBytes = bytes.size.toLong(),
                sequence = sequence
            )
        }
    }

    /** 最近备份列表：时间倒序（同一秒内序号大的在前），含文件大小 */
    fun listBackups(): List<BackupInfo> =
        allBackups().sortedWith(compareByDescending<BackupInfo> { it.time }.thenByDescending { it.sequence })

    /**
     * 读取并校验备份文件：先把内容解析到临时对象并逐项校验，合法才返回解析结果；
     * 文件缺失、为空、JSON 损坏、缺字段、颜色/层级无法识别时抛 [BackupException]，不修改任何现有数据。
     */
    fun loadBackup(backup: BackupInfo): AppState {
        if (!backup.file.isFile) throw BackupException("备份文件不存在：${backup.file.name}")
        val text = try {
            backup.file.readText(Charsets.UTF_8)
        } catch (e: Exception) {
            throw BackupException("无法读取备份文件：${backup.file.name}（${e.message ?: "未知错误"}）", e)
        }
        return BackupValidator.parse(text)
    }

    /** 备份目录里由本应用生成、文件名合法的备份（其它文件不参与列出与清理） */
    private fun allBackups(): List<BackupInfo> {
        val files = backupDir.listFiles { f -> f.isFile && parseBackupName(f.name) != null } ?: return emptyList()
        return files.mapNotNull { backupFile ->
            val key = parseBackupName(backupFile.name) ?: return@mapNotNull null
            BackupInfo(
                file = backupFile,
                time = key.time,
                sizeBytes = backupFile.length(),
                sequence = key.sequence
            )
        }
    }

    /** 从最旧的删起，只保留最近 MAX_BACKUPS 份 */
    private fun pruneBackups() {
        val oldestFirst = allBackups().sortedWith(compareBy<BackupInfo> { it.time }.thenBy { it.sequence })
        oldestFirst.dropLast(MAX_BACKUPS).forEach { runCatching { it.file.delete() } }
    }

    private data class BackupKey(val time: LocalDateTime, val sequence: Int)

    private fun parseBackupName(name: String): BackupKey? {
        val match = BACKUP_NAME_PATTERN.matchEntire(name) ?: return null
        val time = try {
            LocalDateTime.parse(match.groupValues[1], TIME_FORMAT)
        } catch (_: DateTimeParseException) {
            return null
        }
        val sequenceText = match.groupValues[2]
        val sequence = if (sequenceText.isEmpty()) 1 else sequenceText.toIntOrNull() ?: return null
        if (sequence < 1) return null
        return BackupKey(time, sequence)
    }

    private fun backupName(stamp: String, sequence: Int): String =
        if (sequence == 1) "notes-$stamp.json" else "notes-$stamp-$sequence.json"

    companion object {
        private const val MAX_BACKUPS = 10
        private const val MAX_SEQUENCE = 99

        private val TIME_FORMAT: DateTimeFormatter =
            DateTimeFormatter.ofPattern("uuuuMMdd-HHmmss").withResolverStyle(ResolverStyle.STRICT)
        private val BACKUP_NAME_PATTERN = Regex("""^notes-(\d{8}-\d{6})(?:-(\d+))?\.json$""")

        /** 默认数据目录：%APPDATA%\DeskNote */
        fun defaultDataDir(): File =
            File(System.getenv("APPDATA") ?: System.getProperty("user.home"), "DeskNote")
    }
}
