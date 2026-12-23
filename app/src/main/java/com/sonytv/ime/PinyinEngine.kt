package com.sonytv.ime

import android.content.Context
import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * 离线中文拼音引擎（v1.1.0）：
 * 1. 支持多字连续全拼精确匹配（如 huangyan -> 谎言）
 * 2. 支持首字母简拼高频词联想（如 hy -> 谎言/欢迎/海洋, wm -> 我们/完美/外卖）
 * 3. 支持动态最大正向拼音切分：即使词库未收录的长词/长句，也能逐音节连续选字、自动保留剩余未消费拼音！
 */
class PinyinEngine(context: Context) {

    data class Candidate(
        val text: String,
        val consumedLen: Int
    )

    private val exactMap = HashMap<String, MutableList<String>>(4096)
    private val initialsMap = HashMap<String, MutableList<String>>(2048)
    private val singleSyllables = HashSet<String>(512)
    private val allKeys = ArrayList<String>(4096)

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

                        val fullKey = key.replace("'", "")
                        val list = exactMap.getOrPut(fullKey) {
                            allKeys.add(fullKey)
                            ArrayList()
                        }
                        for (w in words) {
                            if (w !in list) list.add(w)
                        }

                        if ("'" in key) {
                            val syllables = key.split("'").filter { it.isNotEmpty() }
                            val initials = syllables.map { it[0] }.joinToString("")
                            if (initials.length >= 2) {
                                val ilist = initialsMap.getOrPut(initials) { ArrayList() }
                                for (w in words) {
                                    if (w !in ilist) ilist.add(w)
                                }
                            }
                        } else {
                            // 单音节词表记录为合法音节，供动态切分使用
                            singleSyllables.add(fullKey)
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    /** 最大正向匹配将连续拼音切分为合法音节列表（如 huangyan -> [huang, yan]） */
    fun segment(pinyin: String): List<String> {
        val result = ArrayList<String>()
        var i = 0
        val n = pinyin.length
        while (i < n) {
            var matched: String? = null
            val maxLen = minOf(6, n - i)
            for (len in maxLen downTo 1) {
                val sub = pinyin.substring(i, i + len)
                if (sub in singleSyllables) {
                    matched = sub
                    break
                }
            }
            if (matched != null) {
                result.add(matched)
                i += matched.length
            } else {
                // 无法切分时按单字符消费，防止死循环
                result.add(pinyin.substring(i, i + 1))
                i += 1
            }
        }
        return result
    }

    /** 格式化顶部显示的切分拼音（如 huang'yan） */
    fun formatComposing(pinyin: String): String {
        if (pinyin.length <= 1) return pinyin
        if (pinyin in singleSyllables) return pinyin
        val segs = segment(pinyin)
        return if (segs.size > 1) segs.joinToString("'") else pinyin
    }

    /** 根据当前连续拼音返回候选词列表（携带消费长度，支持连续批量选字） */
    fun query(pinyin: String, limit: Int = 28): List<Candidate> {
        val q = pinyin.lowercase().trim()
        if (q.isEmpty()) return emptyList()

        val result = ArrayList<Candidate>(limit)
        val seen = HashSet<String>()

        fun addCandidate(word: String, consumed: Int) {
            if (result.size >= limit) return
            if (seen.add(word)) {
                result.add(Candidate(word, consumed))
            }
        }

        // 1. 整串精确匹配（全拼词组或单音节）
        exactMap[q]?.forEach { addCandidate(it, q.length) }

        // 2. 整串首字母简拼匹配（如 hy -> 谎言/欢迎, wm -> 我们/完美）
        if (q.length >= 2) {
            initialsMap[q]?.forEach { addCandidate(it, q.length) }
        }

        // 3. 动态音节切分：支持任意多字连续全拼批量输入（如 huangyan -> huang + yan）
        val segs = segment(q)
        if (segs.size >= 2) {
            // 3a. 若切分后的所有音节都能找到首字，自动组合一个整句候选放前面
            val combined = StringBuilder()
            var allValid = true
            for (s in segs) {
                val ch = exactMap[s]?.firstOrNull()
                if (ch != null) {
                    combined.append(ch)
                } else {
                    allValid = false
                    break
                }
            }
            if (allValid && combined.length >= 2) {
                addCandidate(combined.toString(), q.length)
            }

            // 3b. 检查前 k 个音节组成的前缀词（如 zhanlang2 或 huangyan...）
            for (k in segs.size - 1 downTo 2) {
                val prefixPy = segs.subList(0, k).joinToString("")
                exactMap[prefixPy]?.forEach { addCandidate(it, prefixPy.length) }
            }

            // 3c. 首音节单字候选（选中后只消费第一个音节，保留后续拼音继续选下一个字！）
            val firstSyl = segs[0]
            exactMap[firstSyl]?.forEach { addCandidate(it, firstSyl.length) }
        }

        // 4. 全拼/简拼前缀联想（输入前几个字母提前联想词组）
        if (result.size < limit) {
            for (k in allKeys) {
                if (k.length > q.length && k.startsWith(q)) {
                    exactMap[k]?.forEach { addCandidate(it, q.length) }
                }
                if (result.size >= limit) break
            }
        }

        // 5. 末尾附原始字母，方便直接上屏英文/首字母
        addCandidate(q, q.length)
        return result
    }
}
