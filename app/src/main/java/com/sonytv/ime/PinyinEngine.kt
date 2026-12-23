package com.sonytv.ime

import android.content.Context
import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * 离线轻量中文拼音引擎。
 * 词库格式（assets/pinyin_dict.txt）：每行 `pinyin 词1 词2 词3`
 * 支持全拼精确匹配、全拼前缀匹配以及简拼首字母匹配。
 */
class PinyinEngine(context: Context) {

    private val exactMap = HashMap<String, MutableList<String>>(2048)
    private val initialsMap = HashMap<String, MutableList<String>>(1024)
    private val allKeys = ArrayList<String>(2048)

    init {
        loadDict(context)
    }

    private fun loadDict(context: Context) {
        try {
            context.assets.open("pinyin_dict.txt").use { stream ->
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).useLines { lines ->
                    for (raw in lines) {
                        val line = raw.trim()
                        if (line.isEmpty() || line.startsWith("#")) continue
                        val parts = line.split(" ").filter { it.isNotEmpty() }
                        if (parts.size < 2) continue
                        val key = parts[0].lowercase()
                        val words = parts.subList(1, parts.size)

                        // 支持多音节词用 ' 分隔（如 zhan'lang -> 完整键 zhanlang，首字母 zl）
                        val fullKey = key.replace("'", "")
                        val list = exactMap.getOrPut(fullKey) {
                            allKeys.add(fullKey)
                            ArrayList()
                        }
                        for (w in words) {
                            if (w !in list) list.add(w)
                        }

                        if ("'" in key) {
                            val initials = key.split("'").mapNotNull { it.firstOrNull() }.joinToString("")
                            if (initials.length >= 2) {
                                val ilist = initialsMap.getOrPut(initials) { ArrayList() }
                                for (w in words) {
                                    if (w !in ilist) ilist.add(w)
                                }
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    /** 根据当前输入的拼音返回候选词列表（最多返回 limit 个） */
    fun query(pinyin: String, limit: Int = 24): List<String> {
        val q = pinyin.lowercase().trim()
        if (q.isEmpty()) return emptyList()

        val result = LinkedHashSet<String>()

        // 1. 精确全拼匹配
        exactMap[q]?.let { result.addAll(it) }

        // 2. 简拼首字母匹配（如 zl -> 战狼, dy -> 电影）
        if (q.length >= 2) {
            initialsMap[q]?.let { result.addAll(it) }
        }

        // 3. 前缀匹配（如输入 zhan 时提前联想 zhanlang）
        if (result.size < limit) {
            for (k in allKeys) {
                if (k.length > q.length && k.startsWith(q)) {
                    exactMap[k]?.let {
                        for (w in it) {
                            result.add(w)
                            if (result.size >= limit) break
                        }
                    }
                }
                if (result.size >= limit) break
            }
        }

        // 4. 始终把原始字母附在末尾，方便直接输入英文/混合词
        result.add(q)
        return result.take(limit)
    }
}
