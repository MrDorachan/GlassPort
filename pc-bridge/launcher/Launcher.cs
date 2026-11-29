// GlassPort PC Bridge.exe：窓を出さずに PC ブリッジを起動する小さな起動用のファイル。
// 同じフォルダの node\node.exe で app\pc-bridge.mjs start を動かし、渡された引数（--no-browser など）をそのまま渡す。
// 起動できなかったときだけ、理由を小さな知らせの窓で出す。
// ビルド：scripts/build-bridge-zip.sh（Windows に入っている .NET Framework の csc.exe、/target:winexe）。
using System;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Text;
using System.Windows.Forms;

static class Launcher
{
    static bool Ja { get { return CultureInfo.CurrentUICulture.TwoLetterISOLanguageName == "ja"; } }

    static string Quote(string a)
    {
        if (a.Length > 0 && a.IndexOfAny(new[] { ' ', '\t', '"' }) < 0) return a;
        // 最後の \ が閉じの " を消さないように重ねる（Windows のコマンドラインの決まり）
        string body = a.Replace("\"", "\\\"");
        if (body.EndsWith("\\")) body += "\\";
        return "\"" + body + "\"";
    }

    static void Tell(string text)
    {
        MessageBox.Show(text, "GlassPort PC Bridge", MessageBoxButtons.OK, MessageBoxIcon.Warning);
    }

    [STAThread]
    static int Main(string[] args)
    {
        string dir = AppDomain.CurrentDomain.BaseDirectory;
        string node = Path.Combine(dir, "node", "node.exe");
        string script = Path.Combine(dir, "app", "pc-bridge.mjs");
        if (!File.Exists(node) || !File.Exists(script))
        {
            Tell(Ja ? "必要なファイルが見つかりません。zip を展開したフォルダのまま開いてください。"
                    : "Some files are missing. Open this from the folder you extracted from the zip.");
            return 1;
        }
        var line = new StringBuilder(Quote(script)).Append(" start");
        foreach (var a in args) line.Append(' ').Append(Quote(a));
        var psi = new ProcessStartInfo(node, line.ToString())
        {
            UseShellExecute = false,
            CreateNoWindow = true,
            WindowStyle = ProcessWindowStyle.Hidden,
            RedirectStandardOutput = true,
            StandardOutputEncoding = Encoding.UTF8,
            WorkingDirectory = dir,
        };
        try
        {
            using (var p = Process.Start(psi))
            {
                string output = p.StandardOutput.ReadToEnd();
                p.WaitForExit();
                if (p.ExitCode == 0) return 0;
                bool port = output.Contains("port in use");
                string log = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "GlassPortBridge", "logs", "bridge.log");
                Tell(port
                    ? (Ja ? "PC ブリッジを起動できませんでした。ポート 8780 か 8781 を、ほかのソフトが使っています。"
                          : "PC Bridge couldn't start. Another program is using port 8780 or 8781.")
                    : (Ja ? "PC ブリッジを起動できませんでした。理由はログに書いてあります：\n" + log
                          : "PC Bridge couldn't start. The log has the reason:\n" + log));
                return p.ExitCode;
            }
        }
        catch (Exception e)
        {
            Tell((Ja ? "PC ブリッジを起動できませんでした：" : "PC Bridge couldn't start: ") + e.Message);
            return 1;
        }
    }
}
