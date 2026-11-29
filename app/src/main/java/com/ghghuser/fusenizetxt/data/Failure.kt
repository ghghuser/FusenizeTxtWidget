package com.ghghuser.fusenizetxt.data

import java.io.FileNotFoundException
import java.io.IOException

/**
 * 失敗の理由を短い文言にして、画面（トースト）に添えるための仕組み。
 * 失敗した処理が [record] で理由を残し、画面側が [suffix] で取り出して表示する。
 * 理由は直近15秒以内の1件のみ保持し、取り出すと消える（古い理由を別の失敗に付けないため）。
 */
object Failure {
    private const val KEEP_MS = 15_000L

    @Volatile private var reason: String = ""
    @Volatile private var at: Long = 0L

    fun record(e: Throwable) = record(of(e))

    fun record(text: String) {
        reason = text
        at = System.currentTimeMillis()
    }

    /** 直近の理由を「（理由）」の形で返し、消す。なければ空文字 */
    fun suffix(): String {
        val r = reason
        val fresh = r.isNotEmpty() && System.currentTimeMillis() - at <= KEEP_MS
        reason = ""
        return if (fresh) "（$r）" else ""
    }

    /** 例外を、利用者向けの短い理由にする（クラス名は出さない） */
    fun of(e: Throwable): String {
        val m = e.message.orEmpty()
        return when {
            e is SecurityException -> "権限なし"
            m.contains("ENOSPC") || m.contains("No space", ignoreCase = true) -> "空き容量なし"
            m.contains("EACCES") || m.contains("EPERM") || m.contains("Permission denied", ignoreCase = true) -> "権限なし"
            m.contains("EROFS") || m.contains("Read-only", ignoreCase = true) -> "読み取り専用"
            m.contains("ENOENT") || m.contains("No such file", ignoreCase = true) || e is FileNotFoundException -> "保存先やファイルが見つからない"
            e is IllegalArgumentException || e is IllegalStateException -> "保存先の状態が不正（変更・削除の可能性）"
            e is IOException -> "入出力エラー"
            else -> "不明（${e.javaClass.simpleName}）"
        }
    }
}
