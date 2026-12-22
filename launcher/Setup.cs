// LocalArknights-Setup.exe: the one small file people download.
// First screen: "Play by myself" or "Join a friend". It downloads only what that needs from official sources plus
// this project's GitHub release, sets everything up, makes a desktop shortcut and starts the launcher.
// Run it again any time to repair or update (your accounts, settings and config are kept).
using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.Globalization;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Text;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Forms;
using LocalArknights;
using Microsoft.Win32;

namespace LocalArknightsSetup
{
    public class SetupForm : Form
    {
        const string PyVersion = "3.13.5";
        const string PyZip = "https://www.python.org/ftp/python/" + PyVersion + "/python-" + PyVersion + "-embed-amd64.zip";
        const string GetPip = "https://bootstrap.pypa.io/get-pip.py";
        const string PipPackages = "mitmproxy==12.3.1 Flask==3.1.3";
        const string JreZip = "https://api.adoptium.net/v3/binary/latest/21/ga/windows/x64/jre/hotspot/normal/eclipse";
        const string MysqlVersion = "8.4.10";
        static readonly string[] MysqlZips =
        {
            "https://cdn.mysql.com/Downloads/MySQL-8.4/mysql-" + MysqlVersion + "-winx64.zip",
            "https://downloads.mysql.com/archives/get/p/23/file/mysql-" + MysqlVersion + "-winx64.zip",
        };
        const string CloudflaredExe = "https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-windows-amd64.exe";
        const string RegKey = @"Software\LocalArknights";

        static readonly Color Bg = Color.FromArgb(18, 18, 18), Panel_ = Color.FromArgb(26, 26, 26), Field = Color.FromArgb(15, 15, 15),
            Line = Color.FromArgb(51, 51, 51), Fg = Color.FromArgb(238, 238, 238), Soft = Color.FromArgb(196, 196, 196),
            Yellow = Color.FromArgb(255, 250, 0), Ink = Color.FromArgb(18, 18, 18);

        bool zh = CultureInfo.CurrentUICulture.Name.StartsWith("zh");
        readonly List<Action> words = new List<Action>();     // every label, so the language button can change them
        readonly Panel choose, ask;
        readonly Label heading, askTitle, askLabel, status;
        readonly TextBox folder, link, log;
        readonly Button browse, install, back;
        readonly ProgressBar bar;
        bool play = true, busy;

        string T(string en, string cn) { return zh ? cn : en; }

        public SetupForm()
        {
            FormBorderStyle = FormBorderStyle.FixedDialog;
            MaximizeBox = false;
            StartPosition = FormStartPosition.CenterScreen;
            AutoScaleMode = AutoScaleMode.Dpi;
            ClientSize = new Size(640, 500);
            BackColor = Bg;
            ForeColor = Fg;
            Font = new Font("Segoe UI", 10f);
            words.Add(() => Text = T("LocalArknights Setup", "LocalArknights 安装"));

            var lang = Flat(548, 16, 72, false);
            words.Add(() => lang.Text = T("中文", "EN"));
            lang.Click += (s, e) => { zh = !zh; Retext(); };
            Controls.Add(lang);
            heading = Words(20, 20, 500, 32, 15f, FontStyle.Bold, Fg, () => T("How do you want to play?", "你想怎么玩？"));
            Controls.Add(heading);

            // ── first screen: two pictures ──
            choose = new Panel { Location = new Point(0, 64), Size = new Size(640, 340) };
            Controls.Add(choose);
            choose.Controls.Add(Card(20, false, () => T("Play by myself", "自己玩"),
                () => T("The game world runs on your own PC. Nobody else can join unless you invite them.", "游戏世界在你自己的电脑上运行。除非你邀请，否则别人进不来。"),
                () => Ask(true)));
            choose.Controls.Add(Card(328, true, () => T("Join a friend", "加入朋友"),
                () => T("Your friend's PC runs the game world. You only need their link.", "游戏世界在朋友的电脑上运行。你只需要他的链接。"),
                () => Ask(false)));

            // ── second screen: folder, or the friend's link ──
            ask = new Panel { Location = new Point(0, 64), Size = new Size(640, 340), Visible = false };
            Controls.Add(ask);
            askTitle = Words(20, 8, 600, 28, 13f, FontStyle.Bold, Yellow, () => play ? T("Play by myself", "自己玩") : T("Join a friend", "加入朋友"));
            askLabel = Words(20, 56, 600, 46, 10f, FontStyle.Regular, Soft, () => play
                ? T("Where should the server files go? This folder is fine as it is.", "服务器文件放在哪里？用现在这个文件夹就可以。")
                : T("Paste the link your friend sent you.", "粘贴朋友发给你的链接。"));
            folder = Box(20, 108, 500);
            link = Box(20, 108, 600);
            browse = Flat(528, 107, 92, false);
            words.Add(() => browse.Text = T("Change", "更改"));
            browse.Click += (s, e) => { using (var d = new FolderBrowserDialog { SelectedPath = folder.Text }) if (d.ShowDialog(this) == DialogResult.OK) folder.Text = Path.Combine(d.SelectedPath, "LocalArknights"); };
            install = Flat(20, 164, 260, true);
            words.Add(() => install.Text = T("Install", "安装"));
            install.Click += (s, e) => Start();
            back = Flat(288, 164, 120, false);
            words.Add(() => back.Text = T("Back", "返回"));
            back.Click += (s, e) => First();
            var note = Words(20, 220, 600, 60, 9f, FontStyle.Regular, Soft, () => play
                ? T("About 500 MB to download. If it stops, run Setup again: it carries on. You can let friends join later.", "大约下载 500 MB。如果中断，再运行一次安装程序就会接着下载。以后可以随时让朋友加入。")
                : T("About 150 MB to download. If it stops, run Setup again: it carries on.", "大约下载 150 MB。如果中断，再运行一次安装程序就会接着下载。"));
            ask.Controls.AddRange(new Control[] { askTitle, askLabel, folder, link, browse, install, back, note });

            bar = new ProgressBar { Location = new Point(20, 412), Size = new Size(600, 8), Style = ProgressBarStyle.Continuous, Visible = false };
            Controls.Add(bar);
            status = new Label { Location = new Point(20, 428), Size = new Size(500, 60), ForeColor = Fg };
            Controls.Add(status);
            var details = Flat(528, 448, 92, false);
            words.Add(() => details.Text = T("Details", "详情"));
            log = new TextBox { Location = new Point(20, 64), Size = new Size(600, 340), Multiline = true, ReadOnly = true, Visible = false, ScrollBars = ScrollBars.Vertical, BackColor = Field, ForeColor = Soft, BorderStyle = BorderStyle.FixedSingle, Font = new Font("Consolas", 8.5f) };
            Controls.Add(log);
            details.Click += (s, e) => { log.Visible = !log.Visible; if (log.Visible) log.BringToFront(); };
            Controls.Add(details);

            folder.Text = DefaultFolder();
            LoadExisting(folder.Text);
            Retext();
        }

        void Retext() { foreach (var w in words) w(); }

        void First()
        {
            ask.Visible = false;
            choose.Visible = heading.Visible = true;
            status.Text = "";
        }

        void Ask(bool alone)
        {
            play = alone;
            choose.Visible = heading.Visible = false;
            ask.Visible = true;
            folder.Visible = browse.Visible = alone;
            link.Visible = !alone;
            Retext();
            (alone ? (Control)install : link).Focus();
        }

        static string DefaultFolder()
        {
            string exeDir = Path.GetDirectoryName(Application.ExecutablePath);
            if (File.Exists(Path.Combine(exeDir, "LocalArknightsLauncher.exe"))) return exeDir;
            using (var k = Registry.CurrentUser.OpenSubKey(RegKey))
            {
                string last = k == null ? null : k.GetValue("Folder") as string;
                if (!string.IsNullOrEmpty(last) && Directory.Exists(last)) return last;
            }
            // short and in plain letters: MySQL can fail under a user folder with a Chinese name
            return Path.Combine(Path.GetPathRoot(Environment.SystemDirectory), "LocalArknights");
        }

        void LoadExisting(string dir)
        {
            try
            {
                string ini = Path.Combine(dir, "launcher_settings.ini");
                if (!File.Exists(ini)) return;
                foreach (string l in File.ReadAllLines(ini))
                    if (l.StartsWith("JOIN_URL=")) link.Text = l.Substring(9).Trim();
            }
            catch (Exception) { }
        }

        // ───────────── look ─────────────

        Label Words(int x, int y, int w, int h, float size, FontStyle style, Color colour, Func<string> text)
        {
            var l = new Label { Location = new Point(x, y), Size = new Size(w, h), ForeColor = colour, Font = new Font("Segoe UI", size, style) };
            words.Add(() => l.Text = text());
            return l;
        }

        static Button Flat(int x, int y, int w, bool main)
        {
            var b = new Button { Location = new Point(x, y), Size = new Size(w, 36), FlatStyle = FlatStyle.Flat, BackColor = main ? Yellow : Panel_, ForeColor = main ? Ink : Fg, Font = new Font("Segoe UI", 10f, FontStyle.Bold), Cursor = Cursors.Hand };
            b.FlatAppearance.BorderColor = main ? Yellow : Line;
            return b;
        }

        TextBox Box(int x, int y, int w)
        {
            return new TextBox { Location = new Point(x, y), Size = new Size(w, 30), Font = new Font("Segoe UI", 12f), BackColor = Field, ForeColor = Fg, BorderStyle = BorderStyle.FixedSingle };
        }

        /// <summary>One of the two choices: a drawn picture, its name and what it means. The whole card is the button.</summary>
        Control Card(int x, bool two, Func<string> title, Func<string> text, Action pick)
        {
            var card = new Button { Location = new Point(x, 8), Size = new Size(292, 320), FlatStyle = FlatStyle.Flat, BackColor = Panel_, Cursor = Cursors.Hand };
            card.FlatAppearance.BorderColor = Line;
            card.FlatAppearance.MouseOverBackColor = Color.FromArgb(38, 38, 30);
            words.Add(() => { card.AccessibleName = title(); card.Invalidate(); });
            card.Paint += (s, e) =>
            {
                var g = e.Graphics;
                float k = card.Width / 292f;
                g.ScaleTransform(k, k);
                Picture(g, two);
                using (var f = new Font("Segoe UI", 14f, FontStyle.Bold)) TextRenderer.DrawText(g, title(), f, new Point((int)(18 * k), (int)(178 * k)), Fg);
                using (var f = new Font("Segoe UI", 10f))
                    TextRenderer.DrawText(g, text(), f, new Rectangle((int)(18 * k), (int)(214 * k), (int)(256 * k), (int)(96 * k)), Soft, TextFormatFlags.WordBreak);
                using (var b = new SolidBrush(Yellow)) g.FillRectangle(b, 0, 0, 48, 3);
            };
            card.Click += (s, e) => pick();
            return card;
        }

        static void Picture(Graphics g, bool two)
        {
            using (var frame = new Pen(Soft, 4))
            using (var yellow = new SolidBrush(Yellow))
            using (var link = new Pen(Yellow, 4) { DashPattern = new[] { 2f, 1.5f } })
            {
                Action<int, int, int> pc = (x, y, w) =>
                {
                    g.DrawRectangle(frame, x, y, w, w * 2 / 3);
                    g.DrawLine(frame, x + w / 2, y + w * 2 / 3, x + w / 2, y + w * 2 / 3 + 14);
                    g.DrawLine(frame, x + w / 4, y + w * 2 / 3 + 16, x + w * 3 / 4, y + w * 2 / 3 + 16);
                    int c = x + w / 2, s = w / 8;
                    g.FillRectangle(yellow, c - s / 2, y + w / 8, s, s);                              // head
                    g.FillRectangle(yellow, c - s, y + w / 8 + s + 4, s * 2, w * 2 / 3 - w / 8 - s - 12); // body
                };
                if (!two) pc(76, 36, 140);
                else
                {
                    pc(24, 52, 100);
                    pc(168, 52, 100);
                    g.DrawLine(link, 128, 86, 164, 86);
                }
            }
        }

        // ───────────── work ─────────────

        void Say(string text)
        {
            BeginInvoke((Action)(() => { status.Text = text; log.AppendText(text + Environment.NewLine); }));
        }

        void Progress(int pct)
        {
            BeginInvoke((Action)(() => bar.Value = Math.Max(0, Math.Min(100, pct))));
        }

        void Start()
        {
            bool host = play;
            string join = host ? "" : Updater.ServerAddress(link.Text);
            if (join == null) { status.Text = T("That is not a link. Ask your friend for it again and paste all of it.", "这不是一个链接。请让朋友再发一次，并完整粘贴。"); return; }
            string dir = folder.Text.Trim();
            if (dir.Length == 0) return;
            if (Updater.GameRunning() || Process.GetProcessesByName("LocalArknightsLauncher").Length > 0)
            {
                status.Text = T("Close the game and LocalArknights first, then press Install again.", "请先关闭游戏和 LocalArknights，然后再按安装。");
                return;
            }
            busy = true;
            install.Enabled = back.Enabled = folder.Enabled = link.Enabled = browse.Enabled = false;
            bar.Visible = true;
            Task.Run(() =>
            {
                try
                {
                    Install(dir, host, join);
                    Say(T("Done. Starting LocalArknights...", "完成。正在启动 LocalArknights……"));
                    Progress(100);
                    Process.Start(new ProcessStartInfo { FileName = Path.Combine(dir, "LocalArknightsLauncher.exe"), WorkingDirectory = dir, UseShellExecute = true });
                    Thread.Sleep(1500);
                    busy = false;
                    BeginInvoke((Action)Close);
                }
                catch (Exception ex)
                {
                    busy = false;
                    Say("[ERROR] " + ex.Message);
                    Say(T("It stopped. Check your internet and press Install again: it carries on where it stopped.", "安装中断了。请检查网络后再按一次安装，会接着上次继续。"));
                    BeginInvoke((Action)(() => { install.Enabled = back.Enabled = folder.Enabled = link.Enabled = browse.Enabled = true; }));
                }
            });
        }

        protected override void OnFormClosing(FormClosingEventArgs e)
        {
            if (busy && MessageBox.Show(this, T("Stop installing? You can carry on later.", "要停止安装吗？以后可以接着装。"), Text, MessageBoxButtons.YesNo) != DialogResult.Yes) e.Cancel = true;
            base.OnFormClosing(e);
        }

        void Install(string dir, bool host, string join)
        {
            Directory.CreateDirectory(dir);
            string rt = Path.Combine(dir, "runtime");
            string dl = Path.Combine(rt, "downloads");
            Directory.CreateDirectory(dl);

            // 1. LocalArknights itself, checked against the release's hash
            string hash = Updater.LatestHash();
            if (hash != Updater.InstalledHash(dir) || !File.Exists(Path.Combine(dir, "LocalArknightsLauncher.exe")))
            {
                Say(T("Downloading LocalArknights...", "正在下载 LocalArknights……"));
                string core = Updater.FetchCore(dir, hash, Bar("LocalArknights", 0, 30));
                Say(T("Unpacking...", "正在解压……"));
                Updater.Apply(core, dir, hash);
            }

            // 2. Python + mitmproxy (the proxy; the server's PC also runs the GM panel on it)
            string py = Path.Combine(rt, "python");
            if (!File.Exists(Path.Combine(py, @"Scripts\mitmdump.exe")))
            {
                Say(T("Downloading Python...", "正在下载 Python……"));
                string pz = Download(PyZip, Path.Combine(dl, "python-embed.zip"), 30, 35);
                Directory.CreateDirectory(py);
                Unzip(pz, py, 0);
                // let the embedded Python load installed packages
                foreach (string pth in Directory.GetFiles(py, "python*._pth"))
                    File.WriteAllText(pth, string.Join("\r\n", File.ReadAllLines(pth).Select(l => l.Trim() == "#import site" ? "import site" : l)) + "\r\nLib\\site-packages\r\n");
                string gp = Download(GetPip, Path.Combine(dl, "get-pip.py"), 35, 37);
                Say(T("Installing the proxy (a few minutes)...", "正在安装代理（需要几分钟）……"));
                Run(Path.Combine(py, "python.exe"), "\"" + gp + "\" --no-warn-script-location", py);
                Progress(40);
                Run(Path.Combine(py, "python.exe"), "-m pip install --no-warn-script-location " + PipPackages, py);
                if (!File.Exists(Path.Combine(py, @"Scripts\mitmdump.exe"))) throw new Exception("mitmproxy did not install (see Details)");
            }
            Progress(55);

            if (host)
            {
                // 3. Java 21. A marker says the folder is whole: a stopped unpack is done again.
                string jdk = Path.Combine(rt, "jdk21");
                if (!File.Exists(Path.Combine(jdk, @"bin\java.exe")) || File.Exists(jdk + ".unpacking"))
                {
                    Say(T("Downloading Java...", "正在下载 Java……"));
                    Unpack(Download(JreZip, Path.Combine(dl, "jre21.zip"), 55, 65), jdk, null);
                }

                // 4. MySQL 8.4
                string mysql = Path.Combine(rt, "mysql");
                if (!File.Exists(Path.Combine(mysql, @"bin\mysqld.exe")) || File.Exists(mysql + ".unpacking"))
                {
                    Say(T("Downloading MySQL (the biggest part)...", "正在下载 MySQL（最大的部分）……"));
                    string mz = null;
                    Exception last = null;
                    foreach (string u in MysqlZips)
                    {
                        try { mz = Download(u, Path.Combine(dl, "mysql.zip"), 65, 92); break; }
                        catch (Exception ex) { last = ex; Say("  " + ex.Message); }
                    }
                    if (mz == null) throw last;
                    Say(T("Unpacking...", "正在解压……"));
                    Unpack(mz, mysql, n => n.EndsWith(".pdb") || n.Contains("/lib/debug/") || n.Contains("/lib/plugin/debug/") || n.Contains("/mecab/") || n.EndsWith(".lib"));
                }

                // 5. Cloudflare tunnel, for "Let friends join"
                string cf = Path.Combine(rt, @"cloudflared\cloudflared.exe");
                if (!File.Exists(cf)) Download(CloudflaredExe, cf, 92, 97);
            }

            // 6. settings + shortcut
            WriteSettings(dir, host, join);
            Shortcut(dir);
            using (var k = Registry.CurrentUser.CreateSubKey(RegKey)) k.SetValue("Folder", dir);
            try { Directory.Delete(dl, true); } catch (Exception) { }
        }

        static void WriteSettings(string dir, bool host, string join)
        {
            string ini = Path.Combine(dir, "launcher_settings.ini");
            var keep = new List<string>();
            if (File.Exists(ini))
                keep.AddRange(File.ReadAllLines(ini).Where(l => !l.StartsWith("MODE=") && !l.StartsWith("JOIN_URL=")));
            var lines = new List<string> { "MODE=" + (host ? "HOST" : "JOIN"), "JOIN_URL=" + join };
            if (host && !keep.Any(l => l.StartsWith("TUNNEL="))) lines.Add("TUNNEL=OFF");
            lines.AddRange(keep);
            File.WriteAllLines(ini, lines, new UTF8Encoding(false));
        }

        void Shortcut(string dir)
        {
            try
            {
                string desktop = Environment.GetFolderPath(Environment.SpecialFolder.DesktopDirectory);
                Type t = Type.GetTypeFromProgID("WScript.Shell");
                object shell = Activator.CreateInstance(t);
                object lnk = t.InvokeMember("CreateShortcut", System.Reflection.BindingFlags.InvokeMethod, null, shell, new object[] { Path.Combine(desktop, "LocalArknights.lnk") });
                Type lt = lnk.GetType();
                lt.InvokeMember("TargetPath", System.Reflection.BindingFlags.SetProperty, null, lnk, new object[] { Path.Combine(dir, "LocalArknightsLauncher.exe") });
                lt.InvokeMember("WorkingDirectory", System.Reflection.BindingFlags.SetProperty, null, lnk, new object[] { dir });
                lt.InvokeMember("Description", System.Reflection.BindingFlags.SetProperty, null, lnk, new object[] { "LocalArknights" });
                lt.InvokeMember("Save", System.Reflection.BindingFlags.InvokeMethod, null, lnk, null);
            }
            catch (Exception ex) { Say("Could not make the desktop shortcut (" + ex.Message + ")."); }
        }

        Action<long, long> Bar(string name, int from, int to)
        {
            return (done, total) =>
            {
                if (total > 0) Progress(from + (int)((to - from) * done / total));
                BeginInvoke((Action)(() => status.Text = string.Format("{0}  {1:0.0} / {2:0.0} MB", name, done / 1048576.0, total / 1048576.0)));
            };
        }

        string Download(string src, string dest, int from, int to)
        {
            if (!File.Exists(dest) || new FileInfo(dest).Length == 0) Updater.Download(src, dest, Bar(Path.GetFileName(dest), from, to));
            Progress(to);
            return dest;
        }

        /// <summary>Unzips a program whose zip has one top folder, keeping a marker until it is all there.</summary>
        static void Unpack(string zip, string dest, Func<string, bool> skip)
        {
            File.WriteAllText(dest + ".unpacking", "");
            try { Unzip(zip, dest, 1, skip); }
            catch (InvalidDataException) { File.Delete(zip); throw; }
            File.Delete(dest + ".unpacking");
        }

        /// <summary>Unzips, dropping the first <paramref name="strip"/> folder levels; never writes outside <paramref name="dest"/>.</summary>
        static void Unzip(string zip, string dest, int strip, Func<string, bool> skip = null)
        {
            string root = Path.GetFullPath(dest).TrimEnd('\\') + "\\";
            using (var z = ZipFile.OpenRead(zip))
            {
                foreach (var e in z.Entries)
                {
                    string name = e.FullName.Replace('\\', '/');
                    if (skip != null && skip(name)) continue;
                    string[] parts = name.Split('/');
                    if (parts.Length <= strip) continue;
                    string rel = string.Join("/", parts.Skip(strip));
                    if (rel.Length == 0) continue;
                    string target = Path.GetFullPath(Path.Combine(root, rel.Replace('/', '\\')));
                    if (!target.StartsWith(root, StringComparison.OrdinalIgnoreCase)) continue;
                    if (rel.EndsWith("/")) { Directory.CreateDirectory(target); continue; }
                    Directory.CreateDirectory(Path.GetDirectoryName(target));
                    e.ExtractToFile(target, true);
                }
            }
        }

        void Run(string exe, string args, string workDir)
        {
            var psi = new ProcessStartInfo { FileName = exe, Arguments = args, WorkingDirectory = workDir, UseShellExecute = false, CreateNoWindow = true, RedirectStandardOutput = true, RedirectStandardError = true };
            using (var p = new Process { StartInfo = psi })
            {
                DataReceivedEventHandler line = (s, e) => { if (!string.IsNullOrEmpty(e.Data)) BeginInvoke((Action)(() => log.AppendText("  " + e.Data + Environment.NewLine))); };
                p.OutputDataReceived += line;
                p.ErrorDataReceived += line;
                p.Start();
                p.BeginOutputReadLine();
                p.BeginErrorReadLine();
                p.WaitForExit();
                if (p.ExitCode != 0) throw new Exception(Path.GetFileName(exe) + " failed (exit " + p.ExitCode + ")");
            }
        }

        [STAThread]
        public static void Main(string[] args)
        {
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            var form = new SetupForm();
            // draws each screen into a picture and quits, so the design can be looked at without installing
            if (args.Length == 2 && args[0] == "--shots") { form.Shots(args[1]); return; }
            Application.Run(form);
        }

        void Shots(string folderOut)
        {
            ShowInTaskbar = false;
            StartPosition = FormStartPosition.Manual;
            Location = new Point(-4000, -4000);
            Show();
            foreach (bool cn in new[] { false, true })
            {
                zh = cn;
                Retext();
                foreach (string screen in new[] { "choose", "play", "join" })
                {
                    if (screen == "choose") First();
                    else Ask(screen == "play");
                    Application.DoEvents();
                    using (var bmp = new Bitmap(Width, Height))
                    {
                        DrawToBitmap(bmp, new Rectangle(0, 0, Width, Height));
                        bmp.Save(Path.Combine(folderOut, "setup-" + screen + (cn ? "-zh" : "-en") + ".png"));
                    }
                }
            }
            Close();
        }
    }
}
