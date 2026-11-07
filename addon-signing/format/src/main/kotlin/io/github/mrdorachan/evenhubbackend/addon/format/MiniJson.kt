package io.github.mrdorachan.evenhubbackend.addon.format

/**
 * 証明書・マニフェスト・失効の一覧を読むだけの小さな JSON の読み書き。
 *
 * 外のライブラリを使わないために自前で持つ（Android の org.json は JVM に無く、
 * PC の道具と本体で同じコードを使いたいため）。署名は「ファイルのバイト列」に対して行うので、
 * ここで書いた JSON の並びや空白が署名の結果を左右することはない。
 *
 * 値は Kotlin の型で表す：オブジェクト＝Map（並び順を保つ）、配列＝List、文字列＝String、
 * 数＝Long か Double、真偽＝Boolean、null＝null。
 */
object MiniJson {

    class ParseException(message: String) : Exception(message)

    fun parse(text: String): Any? {
        val p = Parser(text)
        p.skipWs()
        val v = p.value(0)
        p.skipWs()
        if (!p.atEnd()) throw ParseException("JSON の後ろに余分な文字があります（${p.pos} 文字目）")
        return v
    }

    fun parseObject(text: String): Map<String, Any?> =
        parse(text) as? Map<String, Any?> ?: throw ParseException("JSON のオブジェクトではありません")

    /** 読みやすい形（2 文字の字下げ）で書く */
    fun write(value: Any?): String = StringBuilder().also { write(it, value, 0) }.append('\n').toString()

    private fun write(sb: StringBuilder, v: Any?, indent: Int) {
        when (v) {
            null -> sb.append("null")
            is String -> quote(sb, v)
            is Boolean -> sb.append(v)
            is Int, is Long -> sb.append(v)
            is Number -> sb.append(v.toDouble())
            is Map<*, *> -> {
                if (v.isEmpty()) { sb.append("{}"); return }
                sb.append("{\n")
                v.entries.forEachIndexed { i, (k, x) ->
                    pad(sb, indent + 1); quote(sb, k.toString()); sb.append(": "); write(sb, x, indent + 1)
                    sb.append(if (i < v.size - 1) ",\n" else "\n")
                }
                pad(sb, indent); sb.append('}')
            }
            is List<*> -> {
                if (v.isEmpty()) { sb.append("[]"); return }
                // 文字列だけの短い配列は 1 行にする
                if (v.all { it is String } && v.sumOf { (it as String).length + 4 } < 80) {
                    sb.append('[')
                    v.forEachIndexed { i, x -> if (i > 0) sb.append(", "); quote(sb, x as String) }
                    sb.append(']')
                    return
                }
                sb.append("[\n")
                v.forEachIndexed { i, x ->
                    pad(sb, indent + 1); write(sb, x, indent + 1)
                    sb.append(if (i < v.size - 1) ",\n" else "\n")
                }
                pad(sb, indent); sb.append(']')
            }
            else -> throw IllegalArgumentException("JSON にできない値です：${v::class.java.name}")
        }
    }

    private fun pad(sb: StringBuilder, n: Int) { repeat(n) { sb.append("  ") } }

    private fun quote(sb: StringBuilder, s: String) {
        sb.append('"')
        for (c in s) {
            when {
                c == '"' -> sb.append("\\\"")
                c == '\\' -> sb.append("\\\\")
                c == '\n' -> sb.append("\\n")
                c == '\r' -> sb.append("\\r")
                c == '\t' -> sb.append("\\t")
                c < ' ' -> sb.append("\\u").append(String.format("%04x", c.code))
                else -> sb.append(c)
            }
        }
        sb.append('"')
    }

    private class Parser(val s: String) {
        var pos = 0

        fun atEnd() = pos >= s.length

        fun skipWs() {
            while (pos < s.length && (s[pos] == ' ' || s[pos] == '\n' || s[pos] == '\r' || s[pos] == '\t')) pos++
        }

        fun fail(msg: String): Nothing = throw ParseException("$msg（${pos} 文字目）")

        fun value(depth: Int): Any? {
            if (depth > 32) fail("入れ子が深すぎます")
            if (atEnd()) fail("JSON が途中で終わっています")
            return when (s[pos]) {
                '{' -> obj(depth)
                '[' -> arr(depth)
                '"' -> str()
                't' -> lit("true", true)
                'f' -> lit("false", false)
                'n' -> lit("null", null)
                else -> num()
            }
        }

        fun lit(word: String, v: Any?): Any? {
            if (!s.startsWith(word, pos)) fail("読めない値です")
            pos += word.length
            return v
        }

        fun obj(depth: Int): Map<String, Any?> {
            pos++ // {
            val m = LinkedHashMap<String, Any?>()
            skipWs()
            if (!atEnd() && s[pos] == '}') { pos++; return m }
            while (true) {
                skipWs()
                if (atEnd() || s[pos] != '"') fail("キーが必要です")
                val k = str()
                if (m.containsKey(k)) fail("キー \"$k\" が 2 回あります")
                skipWs()
                if (atEnd() || s[pos] != ':') fail(": が必要です")
                pos++
                skipWs()
                m[k] = value(depth + 1)
                skipWs()
                if (atEnd()) fail("} が必要です")
                when (s[pos]) {
                    ',' -> pos++
                    '}' -> { pos++; return m }
                    else -> fail(", か } が必要です")
                }
            }
        }

        fun arr(depth: Int): List<Any?> {
            pos++ // [
            val l = ArrayList<Any?>()
            skipWs()
            if (!atEnd() && s[pos] == ']') { pos++; return l }
            while (true) {
                skipWs()
                l.add(value(depth + 1))
                skipWs()
                if (atEnd()) fail("] が必要です")
                when (s[pos]) {
                    ',' -> pos++
                    ']' -> { pos++; return l }
                    else -> fail(", か ] が必要です")
                }
            }
        }

        fun str(): String {
            pos++ // "
            val sb = StringBuilder()
            while (true) {
                if (atEnd()) fail("文字列が閉じていません")
                val c = s[pos++]
                when {
                    c == '"' -> return sb.toString()
                    c == '\\' -> {
                        if (atEnd()) fail("文字列が閉じていません")
                        when (val e = s[pos++]) {
                            '"' -> sb.append('"'); '\\' -> sb.append('\\'); '/' -> sb.append('/')
                            'b' -> sb.append('\b'); 'f' -> sb.append('\u000c')
                            'n' -> sb.append('\n'); 'r' -> sb.append('\r'); 't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > s.length) fail("\\u の後ろが足りません")
                                val hex = s.substring(pos, pos + 4)
                                sb.append(hex.toIntOrNull(16)?.toChar() ?: fail("\\u の後ろが 16 進数ではありません"))
                                pos += 4
                            }
                            else -> fail("読めないエスケープです：\\$e")
                        }
                    }
                    c < ' ' -> fail("文字列の中に制御文字があります")
                    else -> sb.append(c)
                }
            }
        }

        fun num(): Any {
            val start = pos
            if (s[pos] == '-') pos++
            while (pos < s.length && (s[pos].isDigit() || s[pos] in ".eE+-")) pos++
            val t = s.substring(start, pos)
            if (t.isEmpty() || t == "-") fail("読めない値です")
            return t.toLongOrNull() ?: t.toDoubleOrNull() ?: fail("読めない数です：$t")
        }
    }
}
