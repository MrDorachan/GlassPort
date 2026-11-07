package io.github.mrdorachan.evenhubbackend.addon

import io.github.mrdorachan.evenhubbackend.addon.format.TrustedRoot

/** 公開する版（release）：試験用の鍵を信頼せず、目録は公開リポジトリのものだけを読む */
object BuildTrust {
    val roots: List<TrustedRoot> = emptyList()

    /** 公式の目録（公開リポジトリの main の catalog/） */
    const val catalogUrl = "https://raw.githubusercontent.com/MrDorachan/GlassPort/main/catalog/"

    /** 試験用の目録（同梱のもの・PC の http）を使えるか */
    const val allowTestCatalog = false
}
