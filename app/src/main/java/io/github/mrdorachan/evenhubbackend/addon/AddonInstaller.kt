package io.github.mrdorachan.evenhubbackend.addon

import android.content.Context
import android.util.Log
import io.github.mrdorachan.evenhubbackend.addon.format.AddonPackage
import io.github.mrdorachan.evenhubbackend.addon.format.Crypto
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 目録のアドオンを取得して入れる（インストールとアップデートは同じ流れ）。
 *
 * 1. `.addon` を取る（https。debug 版は同梱の試験用の目録か、PC の http も）
 * 2. SHA-256 を目録と比べる
 * 3. 署名を確かめて保存する（[AddonStore.install]。7 つの確かめ）
 * 4. 読み込み直す
 *
 * どれか 1 つでも合わなければ入れない。前の版は、新しい版を書き終えるまで残る。
 */
object AddonInstaller {

    enum class Step { DOWNLOAD, VERIFY }

    sealed class Result {
        class Ok(val id: String) : Result()

        /** [kind]：画面の文言を選ぶため。[detail] はログ用 */
        class Failed(val kind: Kind, val detail: String) : Result()
    }

    enum class Kind {
        /** 取得できない（ネットワーク・HTTP の失敗） */
        NETWORK,
        /** 取得したファイルが目録の SHA-256 と違う */
        HASH,
        /** 署名が合わない（書き換えられた・別の鍵・期限切れ・失効など） */
        SIGNATURE,
        /** 古い版には戻せない */
        DOWNGRADE,
        /** この本体の版では使えない */
        BACKEND_TOO_OLD,
        /** 入っている版と、提供元か開発者が違う（アップデートとして受けない） */
        SIGNER_CHANGED,
        /** キャンセルした */
        CANCELLED,
        OTHER,
    }

    fun install(
        ctx: Context,
        a: CatalogAddon,
        cancel: AtomicBoolean,
        onStep: (Step, Int) -> Unit,
    ): Result {
        onStep(Step.DOWNLOAD, 0)
        val bytes = try {
            CatalogClient.get(ctx, a.url, AddonPackage.MAX_TOTAL_BYTES, cancel) { onStep(Step.DOWNLOAD, it) }
        } catch (e: InterruptedException) {
            return Result.Failed(Kind.CANCELLED, "cancelled")
        } catch (e: Exception) {
            Log.w("AddonInstaller", "download failed: ${a.url}", e)
            return Result.Failed(Kind.NETWORK, e.message ?: e.javaClass.simpleName)
        }
        if (cancel.get()) return Result.Failed(Kind.CANCELLED, "cancelled")
        onStep(Step.VERIFY, 0)
        val sha = Crypto.hex(Crypto.sha256(bytes))
        if (sha != a.sha256) return Result.Failed(Kind.HASH, "SHA-256 が目録と違います（$sha）")
        return when (val r = AddonStore.install(ctx, bytes, expectedId = a.id)) {
            is AddonStore.Result.Rejected -> Result.Failed(
                when (r.reason) {
                    "DOWNGRADE" -> Kind.DOWNGRADE
                    "BACKEND_TOO_OLD" -> Kind.BACKEND_TOO_OLD
                    AddonStore.SIGNER_CHANGED -> Kind.SIGNER_CHANGED
                    "IO" -> Kind.OTHER
                    else -> Kind.SIGNATURE
                },
                "${r.reason}：${r.detail}",
            )
            is AddonStore.Result.Ok -> {
                AddonRegistry.reload(ctx)
                onStep(Step.VERIFY, 100)
                Result.Ok(r.manifest.id)
            }
        }
    }
}
