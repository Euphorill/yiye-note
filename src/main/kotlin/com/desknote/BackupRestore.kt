package com.desknote

import com.desknote.platform.CURRENT_BOUNDS_VERSION
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/** 备份/恢复相关的错误，message 是可以直接展示给用户的中文说明 */
class BackupException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * 备份文件校验（纯函数，不读文件、不依赖桌面，可单独单元测试）。
 *
 * 先把整份 JSON 解析成临时对象树，逐项校验结构和关键字段，全部合法才返回 AppState；
 * 任何一处不合法都抛 [BackupException]，不会返回半成品，也不会改动任何现有数据。
 * 只读取便签相关内容（notes / archived / onboardingDone / boundsVersion），apiEnabled、autostart
 * 即使出现在备份里也会被忽略，由恢复时的合并逻辑保留当前值。
 * archived（归档区）是可选的：旧备份没有该字段时按空归档处理；有的话必须是数组，
 * 每个元素与便签结构一致（含 archivedAt 数字等），id 不能与活跃便签或归档区自身重复。
 */
object BackupValidator {

    fun parse(json: String): AppState {
        if (json.isBlank()) throw BackupException("备份文件是空的")
        val root: JsonElement = try {
            JsonParser.parseString(json)
        } catch (e: Exception) {
            // 不把底层解析器的英文异常直接展示给用户，只给一句能看懂的原因
            throw BackupException("备份文件不是合法的 JSON，可能已损坏", e)
        }
        if (root.isJsonNull) throw BackupException("备份文件是空的")
        if (!root.isJsonObject) throw BackupException("备份文件格式不对：最外层应该是一个对象")
        val obj = root.asJsonObject

        val notesElement = obj.get("notes")
        if (notesElement == null || notesElement.isJsonNull || !notesElement.isJsonArray) {
            throw BackupException("备份文件缺少便签列表（notes）")
        }
        val notes = ArrayList<NoteState>()
        val ids = HashSet<String>()
        notesElement.asJsonArray.forEachIndexed { index, element ->
            val note = parseNote(index, element, "便签")
            if (!ids.add(note.id)) throw BackupException("备份里有重复的便签 id：${note.id}")
            notes.add(note)
        }

        // 归档区可选：旧备份没有 archived 字段时按空归档处理；出现就必须是合法数组
        val archived = ArrayList<NoteState>()
        val archivedElement = obj.get("archived")
        if (archivedElement != null && !archivedElement.isJsonNull) {
            if (!archivedElement.isJsonArray) {
                throw BackupException("备份里的归档便签（archived）格式不对：应该是数组")
            }
            archivedElement.asJsonArray.forEachIndexed { index, element ->
                val note = parseNote(index, element, "归档便签")
                if (!ids.add(note.id)) throw BackupException("备份里有重复的便签 id：${note.id}")
                archived.add(note)
            }
        }

        return AppState(
            notes = notes,
            archived = archived,
            onboardingDone = boolOr(obj, "onboardingDone", false, "onboardingDone"),
            boundsVersion = intOr(obj, "boundsVersion", 0, "boundsVersion")
        )
    }

    /** 解析单张便签；[noun] 用于错误信息里的称呼（便签 / 归档便签） */
    private fun parseNote(index: Int, element: JsonElement, noun: String): NoteState {
        val label = "第 ${index + 1} 张$noun"
        if (!element.isJsonObject) throw BackupException("$label 格式不对：不是对象")
        val obj = element.asJsonObject

        val id = optString(obj, "id", "$label 的 id")
        if (id.isNullOrBlank()) throw BackupException("$label 缺少 id")
        val title = optString(obj, "title", "$label 的标题") ?: ""
        val text = optString(obj, "text", "$label 的正文")
            ?: throw BackupException("$label 缺少正文（text）")
        val archivedAt = longOr(obj, "archivedAt", 0L, "$label 的归档时间")
        if (archivedAt < 0L) throw BackupException("$label 的归档时间不能是负数")

        return NoteState(
            id = id,
            title = title,
            text = text,
            tags = parseTags(obj, label),
            x = intOr(obj, "x", 420, "$label 的横坐标"),
            y = intOr(obj, "y", 240, "$label 的纵坐标"),
            width = intOr(obj, "width", 280, "$label 的宽度"),
            height = intOr(obj, "height", 240, "$label 的高度"),
            level = parseLevel(obj, label),
            color = parseColor(obj, label),
            visible = boolOr(obj, "visible", true, "$label 的 visible"),
            collapsed = boolOr(obj, "collapsed", false, "$label 的 collapsed"),
            locked = boolOr(obj, "locked", false, "$label 的 locked"),
            createdAt = longOr(obj, "createdAt", 0L, "$label 的创建时间"),
            updatedAt = longOr(obj, "updatedAt", 0L, "$label 的更新时间"),
            archivedAt = archivedAt
        )
    }

    /** 字符串字段：缺失或 null 返回 null（走默认值），类型不对直接报错 */
    private fun optString(obj: JsonObject, name: String, label: String): String? {
        val el = obj.get(name) ?: return null
        if (el.isJsonNull) return null
        if (!el.isJsonPrimitive || !el.asJsonPrimitive.isString) {
            throw BackupException("$label 格式不对：应该是文本")
        }
        return el.asString
    }

    private fun parseTags(obj: JsonObject, label: String): List<String> {
        val el = obj.get("tags") ?: return emptyList()
        if (el.isJsonNull) return emptyList()
        if (!el.isJsonArray) throw BackupException("$label 的标签格式不对：应该是文本列表")
        return el.asJsonArray.map { item ->
            if (item.isJsonNull || !item.isJsonPrimitive || !item.asJsonPrimitive.isString) {
                throw BackupException("$label 的标签格式不对：每一项都应该是文本")
            }
            item.asString
        }
    }

    private fun parseColor(obj: JsonObject, label: String): NoteColor {
        val raw = optString(obj, "color", "$label 的颜色") ?: return NoteColor.TODO
        if (raw.isBlank()) return NoteColor.TODO
        return NoteColor.fromRawOrNull(raw) ?: throw BackupException("$label 的颜色无法识别：$raw")
    }

    private fun parseLevel(obj: JsonObject, label: String): WindowLevel {
        val raw = optString(obj, "level", "$label 的层级") ?: return WindowLevel.NORMAL
        if (raw.isBlank()) return WindowLevel.NORMAL
        return WindowLevel.entries.firstOrNull { it.name == raw }
            ?: throw BackupException("$label 的层级无法识别：$raw")
    }

    private fun intOr(obj: JsonObject, name: String, default: Int, label: String): Int {
        val el = obj.get(name) ?: return default
        if (el.isJsonNull) return default
        if (!el.isJsonPrimitive || !el.asJsonPrimitive.isNumber) {
            throw BackupException("$label 格式不对：应该是数字")
        }
        val value = el.asDouble
        if (value.isNaN() || value.isInfinite() || value < Int.MIN_VALUE || value > Int.MAX_VALUE) {
            throw BackupException("$label 超出范围")
        }
        return value.toInt()
    }

    private fun longOr(obj: JsonObject, name: String, default: Long, label: String): Long {
        val el = obj.get(name) ?: return default
        if (el.isJsonNull) return default
        if (!el.isJsonPrimitive || !el.asJsonPrimitive.isNumber) {
            throw BackupException("$label 格式不对：应该是数字")
        }
        val value = el.asDouble
        if (value.isNaN() || value.isInfinite() || value < Long.MIN_VALUE.toDouble() || value > Long.MAX_VALUE.toDouble()) {
            throw BackupException("$label 超出范围")
        }
        return value.toLong()
    }

    private fun boolOr(obj: JsonObject, name: String, default: Boolean, label: String): Boolean {
        val el = obj.get(name) ?: return default
        if (el.isJsonNull) return default
        if (!el.isJsonPrimitive || !el.asJsonPrimitive.isBoolean) {
            throw BackupException("$label 格式不对：应该是 true 或 false")
        }
        return el.asBoolean
    }
}

/**
 * 恢复合并（纯函数）：只把备份里的便签（活跃 notes + 归档 archived）和 onboardingDone 带回当前状态；
 * apiEnabled（局域网接口）与 autostart（开机自启）始终保留当前值，不被备份覆盖。
 * 传进来的 backup 坐标已迁移到当前版本，合并结果的 boundsVersion 统一记为 CURRENT_BOUNDS_VERSION。
 */
fun mergeRestoredState(current: AppState, backup: AppState): AppState = current.copy(
    notes = backup.notes,
    archived = backup.archived,
    onboardingDone = current.onboardingDone || backup.onboardingDone,
    boundsVersion = CURRENT_BOUNDS_VERSION
)
