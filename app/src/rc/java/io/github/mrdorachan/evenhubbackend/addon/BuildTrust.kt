package io.github.mrdorachan.evenhubbackend.addon

import io.github.mrdorachan.evenhubbackend.addon.format.TrustedRoot

/**
 * 公開の前の検証用（rc）：release と同じく公式の鍵だけを信頼し、試験用の鍵は信頼しない。
 * 公式の一覧だけを、エミュレーターから見た PC（http://10.0.2.2:8000/）から読む（scripts/release/build-release.sh が作る rc-catalog を PC で配る）。
 */
object BuildTrust {
    val roots: List<TrustedRoot> = emptyList()

    /** 公式の一覧（PC で配る検証用の一覧） */
    const val catalogUrl = "http://10.0.2.2:8000/"

    /** エミュレーターから見た PC（10.0.2.2）への http を許す */
    const val allowTestCatalog = true
}
