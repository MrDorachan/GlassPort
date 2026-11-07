"""本体の TrustStore.OFFICIAL（公式のルートの公開鍵）を、addon-public-keys.txt の 2 つに書き換える。
   python3 scripts/release/set-official-keys.py <addon-public-keys.txt> <root-1 の SHA-256> <root-2 の SHA-256>
"""
import re
import sys

keys_file, fp1, fp2 = sys.argv[1:4]
keys = dict(line.split(None, 1) for line in open(keys_file, encoding="utf-8").read().splitlines() if line.strip())
p = "app/src/main/java/io/github/mrdorachan/evenhubbackend/addon/TrustStore.kt"
t = open(p, encoding="utf-8").read()
new = (
    "    /**\n"
    "     * 公式のルートの公開鍵（id と、公開鍵の 1 行の文字）。\n"
    "     * 公開鍵の SHA-256：\n"
    f"     * - root-1 {fp1}\n"
    f"     * - root-2 {fp2}\n"
    "     */\n"
    "    private val OFFICIAL: List<Pair<String, String>> = listOf(\n"
    f'        "root-1" to "{keys["root-1"].strip()}",\n'
    f'        "root-2" to "{keys["root-2"].strip()}",\n'
    "    )"
)
t2, n = re.subn(r"    /\*\*\n     \* 公式のルートの公開鍵.*?\n    \)", new, t, count=1, flags=re.S)
if n != 1:
    sys.exit("TrustStore.kt の OFFICIAL が見つかりません")
open(p, "w", encoding="utf-8").write(t2)
print("OK root-1", fp1)
print("OK root-2", fp2)
