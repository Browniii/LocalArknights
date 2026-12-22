using System;
using System.Collections.Concurrent;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Globalization;
using System.Runtime.InteropServices;
using System.Security.Cryptography.X509Certificates;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Forms;
using LocalArknights;

namespace LocalArknightsLauncher
{
    /// <summary>
    /// Writes a program's output to its log on a thread of its own, with the file kept open.
    /// Opening the file for every line took 8 ms a line on this drive, and the server had to wait for it.
    /// </summary>
    public sealed class LogWriter
    {
        private readonly BlockingCollection<string> lines = new BlockingCollection<string>();
        public event Action<string> Line;

        public LogWriter(string path)
        {
            var thread = new Thread(() => Run(path)) { IsBackground = true, Name = "log " + Path.GetFileName(path) };
            thread.Start();
        }

        public void Add(string line)
        {
            if (line == null) return;
            lines.Add(line);
            var h = Line;
            if (h != null) { try { h(line); } catch { } }
        }

        private void Run(string path)
        {
            StreamWriter file = null;
            foreach (string line in lines.GetConsumingEnumerable())
            {
                try
                {
                    if (file == null)
                        file = new StreamWriter(new FileStream(path, FileMode.Create, FileAccess.Write, FileShare.ReadWrite | FileShare.Delete), Encoding.UTF8, 65536);
                    file.WriteLine(line);
                    if (lines.Count == 0) file.Flush();
                }
                catch (Exception) { } // a log that can't be written must never stop the server
            }
        }
    }

    /// <summary>The colours and buttons of the launcher and its dialogs (square, one yellow accent).</summary>
    static class Look
    {
        public static readonly Color Bg = Color.FromArgb(18, 18, 18), Raised = Color.FromArgb(26, 26, 26), Field = Color.FromArgb(15, 15, 15),
            Line = Color.FromArgb(51, 51, 51), Fg = Color.FromArgb(238, 238, 238), Soft = Color.FromArgb(196, 196, 196),
            Yellow = Color.FromArgb(255, 250, 0), Ink = Color.FromArgb(18, 18, 18);

        public static Button Flat(int x, int y, int w, int h, bool main)
        {
            var b = new Button { Location = new Point(x, y), Size = new Size(w, h), FlatStyle = FlatStyle.Flat, Font = new Font("Segoe UI", 10f, FontStyle.Bold), Cursor = Cursors.Hand };
            Paint(b, main);
            return b;
        }

        public static void Paint(Button b, bool main)
        {
            b.BackColor = main ? Yellow : Raised;
            b.ForeColor = main ? Ink : Fg;
            b.FlatAppearance.BorderColor = main ? Yellow : Line;
        }
    }

    /// <summary>"Play by myself" or "Join a friend": asked when Setup did not already write the choice.</summary>
    public class ModeDialog : Form
    {
        public string Mode = "HOST";
        public string JoinUrl = "";

        public ModeDialog(string currentUrl, bool zh)
        {
            Func<string, string, string> T = (en, cn) => zh ? cn : en;
            Text = "LocalArknights";
            FormBorderStyle = FormBorderStyle.FixedDialog;
            MaximizeBox = MinimizeBox = false;
            StartPosition = FormStartPosition.CenterScreen;
            ClientSize = new Size(560, 360);
            BackColor = Look.Bg;
            ForeColor = Look.Fg;
            Font = new Font("Segoe UI", 10f);

            Controls.Add(new Label { Text = T("How do you want to play?", "你想怎么玩？"), Font = new Font("Segoe UI", 14f, FontStyle.Bold), Location = new Point(20, 16), Size = new Size(520, 32) });

            var alone = Look.Flat(20, 64, 240, 40, true);
            alone.Text = T("Play by myself", "自己玩");
            alone.Click += (s, e) => { Mode = "HOST"; DialogResult = DialogResult.OK; };
            Controls.Add(alone);
            Controls.Add(new Label { Text = T("Your own PC runs the private server. Nobody else can join unless you invite them.", "游戏世界在你自己的电脑上运行。除非你邀请，否则别人进不来。"), Location = new Point(20, 112), Size = new Size(520, 44), ForeColor = Look.Soft });

            Controls.Add(new Label { Text = T("Join a friend", "加入朋友"), Font = new Font("Segoe UI", 12f, FontStyle.Bold), Location = new Point(20, 184), Size = new Size(520, 26), ForeColor = Look.Yellow });
            Controls.Add(new Label { Text = T("Your friend's PC runs the private server. You only need their invite link.", "游戏世界在朋友的电脑上运行。你只需要他的链接。"), Location = new Point(20, 212), Size = new Size(520, 24), ForeColor = Look.Soft });
            var url = new TextBox { Text = currentUrl, Location = new Point(20, 246), Size = new Size(520, 30), Font = new Font("Segoe UI", 12f), BackColor = Look.Field, ForeColor = Look.Fg, BorderStyle = BorderStyle.FixedSingle };
            Controls.Add(url);
            var join = Look.Flat(20, 292, 240, 40, false);
            join.Text = T("Join", "加入");
            join.Click += (s, e) =>
            {
                string u = Updater.ServerAddress(url.Text);
                if (u == null) { MessageBox.Show(this, T("That is not a link. Ask your friend for it again and paste all of it.", "这不是一个链接。请让朋友再发一次，并完整粘贴。"), "LocalArknights"); return; }
                Mode = "JOIN"; JoinUrl = u; DialogResult = DialogResult.OK;
            };
            Controls.Add(join);
        }
    }

    public class LauncherForm : Form
    {
        private readonly string rootDir;
        private readonly string mysqlBin;
        private readonly string mysqlIni;
        private readonly string mysqlData;
        private readonly string jdkJava;
        private readonly string serverDir;
        private readonly string jarFile;
        private readonly string mitmdumpExe;
        private readonly string pythonExe;
        private readonly string proxyScript;
        private readonly string proxyTargetPath;
        private readonly string adminScript;
        private readonly string firstRunScript;
        private readonly string serverLogPath;
        private readonly string proxyLogPath;
        private readonly string phoneLogPath;
        private readonly string tunnelLogPath;
        private readonly string singboxExe;
        private readonly string singboxConfig;
        private readonly string cloudflaredExe;
        private readonly string cloudflaredTokenPath;
        private readonly string settingsPath;

        // launcher_settings.ini
        private string mode = "";          // HOST or JOIN ("" = ask)
        private string joinUrl = "";       // JOIN: the friend's server, e.g. https://ak.example.com
        private string tunnel = "";        // HOST: OFF, QUICK (random trycloudflare.com address) or TOKEN (named tunnel)
        private bool phoneProxy = true;    // HOST: phones on the Wi-Fi can use this PC as proxy on :8080
        private string gameExe = "";
        private string gameExeEn = "";
        private string autoLaunch = "NONE"; // CN, EN or NONE
        private bool autoUpdate = true;

        private Process mysqlProc, serverProc, proxyProc, singboxProc, cloudflaredProc, adminProc;   // proxyProc: phones only
        private Process link;                   // the game link (GameLink), the only part with administrator rights
        private bool startedMysqlOurselves;
        private volatile bool shuttingDown;
        private string publicUrl;

        private Button btnPlay, btnGlobal, btnChina, btnLang;
        private Label lblMode, lblStatus, lblParts;
        private FlowLayoutPanel links;
        private Panel details;
        private TextBox txtLog;
        private readonly Action[] words = new Action[2];    // re-writes every text after a language change
        private bool zh = CultureInfo.CurrentUICulture.Name.StartsWith("zh");
        private Func<string> statusText;
        private volatile bool ready;            // everything PLAY needs is running
        private int working;                    // 1 while services are being started

        private bool Host { get { return mode != "JOIN"; } }

        private string T(string en, string cn) { return zh ? cn : en; }

        public LauncherForm() : this(null) { }

        /// <summary><paramref name="preview"/>: a mode to only draw the screen with, starting nothing.</summary>
        public LauncherForm(string preview)
        {
            rootDir = AppDomain.CurrentDomain.BaseDirectory.TrimEnd('\\');
            mysqlBin = Path.Combine(rootDir, @"runtime\mysql\bin");
            mysqlIni = Path.Combine(rootDir, @"runtime\mysql\my.ini");
            mysqlData = Path.Combine(rootDir, @"runtime\mysql_data");
            jdkJava = Path.Combine(rootDir, @"runtime\jdk21\bin\java.exe");
            serverDir = Path.Combine(rootDir, @"LocalArknights_rootlocation");
            jarFile = Path.Combine(serverDir, "hypergryph-latest.jar");
            // runtime\python (made by Setup) or the older runtime\proxy_venv
            string py = Path.Combine(rootDir, @"runtime\python");
            if (!File.Exists(Path.Combine(py, "python.exe"))) py = Path.Combine(rootDir, @"runtime\proxy_venv\Scripts");
            pythonExe = Path.Combine(py, "python.exe");
            mitmdumpExe = File.Exists(Path.Combine(py, "mitmdump.exe")) ? Path.Combine(py, "mitmdump.exe") : Path.Combine(py, @"Scripts\mitmdump.exe");
            proxyScript = Path.Combine(rootDir, @"proxy\proxy_redirect.py");
            proxyTargetPath = Path.Combine(rootDir, @"runtime\proxy_target.txt");
            adminScript = Path.Combine(rootDir, @"launcher\admin_panel.py");
            firstRunScript = Path.Combine(rootDir, @"launcher\first_run.py");
            serverLogPath = Path.Combine(rootDir, @"runtime\launcher_server.log");
            proxyLogPath = Path.Combine(rootDir, @"runtime\launcher_proxy.log");
            phoneLogPath = Path.Combine(rootDir, @"runtime\launcher_phone_proxy.log");
            tunnelLogPath = Path.Combine(rootDir, @"runtime\launcher_tunnel.log");
            singboxExe = Path.Combine(rootDir, @"runtime\sing-box\sing-box.exe");
            singboxConfig = Path.Combine(rootDir, @"runtime\sing-box\config.json");
            string cf = Path.Combine(rootDir, @"runtime\cloudflared\cloudflared.exe");
            cloudflaredExe = File.Exists(cf) ? cf : @"C:\Program Files (x86)\cloudflared\cloudflared.exe";
            cloudflaredTokenPath = Path.Combine(rootDir, @"runtime\cloudflared_token.txt");
            settingsPath = Path.Combine(rootDir, "launcher_settings.ini");
            if (preview == null)
            {
                Directory.CreateDirectory(Path.Combine(rootDir, "runtime"));
                LoadSettings();
                if (mode != "HOST" && mode != "JOIN") AskMode();
            }
            else mode = preview;

            BuildUi();
            if (preview != null) return;
            Shown += (s, e) => Task.Run(() => StartupSequence());
            FormClosing += (s, e) => ShutdownAll();
        }

        private void AskMode()
        {
            using (var d = new ModeDialog(joinUrl, zh))
            {
                if (d.ShowDialog() != DialogResult.OK) { Environment.Exit(0); }
                mode = d.Mode;
                if (mode == "JOIN") joinUrl = d.JoinUrl;
            }
            WriteSettings();
        }

        // ───────────── UI: one large button and one status line ─────────────

        private void BuildUi()
        {
            Text = "LocalArknights";
            FormBorderStyle = FormBorderStyle.FixedSingle;
            MaximizeBox = false;
            StartPosition = FormStartPosition.CenterScreen;
            AutoScaleMode = AutoScaleMode.Dpi;
            ClientSize = new Size(640, 440);
            BackColor = Look.Bg;
            ForeColor = Look.Fg;
            Font = new Font("Segoe UI", 10f);
            try { Icon = Icon.ExtractAssociatedIcon(Application.ExecutablePath); } catch (Exception) { }

            lblMode = new Label { Location = new Point(20, 24), Size = new Size(480, 24), ForeColor = Look.Soft };
            btnLang = Look.Flat(548, 16, 72, 36, false);
            btnLang.Click += (s, e) => { zh = !zh; Retext(); WriteSettings(); };

            btnPlay = Look.Flat(120, 88, 400, 128, false);
            btnPlay.Font = new Font("Segoe UI", 36f, FontStyle.Bold);
            btnPlay.Text = "PLAY";
            btnPlay.Click += (s, e) => Play();

            btnGlobal = Look.Flat(156, 232, 160, 36, false);
            btnGlobal.Click += (s, e) => Pick("EN");
            btnChina = Look.Flat(324, 232, 160, 36, false);
            btnChina.Click += (s, e) => Pick("CN");

            lblStatus = new Label { Location = new Point(32, 276), Size = new Size(576, 76), TextAlign = ContentAlignment.MiddleCenter, Font = new Font("Segoe UI", 12f) };

            lblParts = new Label { Location = new Point(20, 354), Size = new Size(600, 20), TextAlign = ContentAlignment.MiddleCenter, ForeColor = Look.Soft, Font = new Font("Segoe UI", 8.5f) };
            var parts = new System.Windows.Forms.Timer { Interval = 3000 };
            parts.Tick += (s, e) => Task.Run(() => Parts());
            parts.Start();

            links = new FlowLayoutPanel { Location = new Point(20, 388), Size = new Size(600, 40), WrapContents = false };
            if (Host)
            {
                Link(() => publicUrl == null && (tunnel == "OFF" || tunnel == "") ? T("Let friends join", "让朋友加入") : T("Copy invite link", "复制邀请链接"), Invite);
                Link(() => T("GM panel", "GM 面板"), () => OpenUrl("http://127.0.0.1:10030"));
            }
            Link(() => T("My account", "我的账号"), () => OpenUrl((Host ? "http://127.0.0.1:10029" : joinUrl) + "/player"));
            Link(() => T("Change", "更换模式"), SwitchMode);
            Link(() => T("Details", "详情"), () => { details.Visible = !details.Visible; if (details.Visible) details.BringToFront(); });

            details = new Panel { Location = new Point(20, 64), Size = new Size(600, 312), Visible = false, BackColor = Look.Field };
            txtLog = new TextBox { Location = new Point(0, 0), Size = new Size(600, 268), Multiline = true, ReadOnly = true, ScrollBars = ScrollBars.Vertical, BackColor = Look.Field, ForeColor = Look.Soft, BorderStyle = BorderStyle.FixedSingle, Font = new Font("Consolas", 9f) };
            var restart = Look.Flat(0, 276, 180, 36, false);
            restart.Visible = Host;
            restart.Click += (s, e) => Task.Run(() => RestartServer());
            details.Controls.Add(txtLog);
            details.Controls.Add(restart);

            Controls.AddRange(new Control[] { lblMode, btnLang, btnPlay, btnGlobal, btnChina, lblStatus, lblParts, links, details });
            words[0] = () =>
            {
                lblMode.Text = Host ? T("Private server on this PC", "本机私人服务器") : T("Friend's private server: ", "朋友的私人服务器：") + joinUrl;
                btnLang.Text = T("中文", "EN");
                btnGlobal.Text = T("Global (EN)", "国际服 (EN)");
                btnChina.Text = T("China (CN)", "国服 (CN)");
                restart.Text = T("Restart server", "重启服务器");
                lblStatus.Text = statusText == null ? "" : statusText();
            };
            Pick(Chosen(), false);
            Status(() => T("Getting ready...", "正在准备……"));
            Retext();
        }

        /// <summary>A quiet button in the bottom row.</summary>
        private void Link(Func<string> text, Action click)
        {
            var b = new Button { AutoSize = true, Height = 36, FlatStyle = FlatStyle.Flat, Font = new Font("Segoe UI", 9f, FontStyle.Bold), Cursor = Cursors.Hand, Margin = new Padding(0, 0, 8, 0), Padding = new Padding(6, 2, 6, 2) };
            Look.Paint(b, false);
            b.Click += (s, e) => click();
            words[1] += () => b.Text = text();
            links.Controls.Add(b);
        }

        private void Retext() { foreach (var w in words) if (w != null) w(); }

        private void Ui(Action act)
        {
            try { if (InvokeRequired) BeginInvoke(act); else act(); }
            catch (Exception) { }           // the window is closing
        }

        /// <summary>The one line under PLAY.</summary>
        private void Status(Func<string> text)
        {
            Ui(() => { statusText = text; lblStatus.Text = text(); });
        }

        /// <summary>The real parts and whether each one runs. Somebody new can ignore this row.</summary>
        private void Parts()
        {
            Func<bool, string> on = up => up ? T("on", "运行中") : T("off", "未运行");
            string text = T("Local proxy: ", "本地代理：") + (LinkUp ? T("on", "运行中") : T("starts with PLAY", "按 PLAY 时启动"));
            if (Host)
                text = T("MySQL database: ", "MySQL 数据库：") + on(IsPortOpen(3306)) + "   |   " + T("Game server: ", "游戏服务器：") + on(IsPortOpen(10029))
                    + "   |   " + text + "   |   Cloudflare Tunnel: " + (publicUrl != null ? T("on", "运行中") : T("off", "未运行"));
            Ui(() => lblParts.Text = text);
            // the GM panel's "Start game" buttons ask here while no game link runs yet (a running one answers by itself)
            string ask = Path.Combine(rootDir, GameLink.AskFile);
            if (!ready || LinkUp || !File.Exists(ask)) return;
            try
            {
                string which = File.ReadAllText(ask).Trim() == "EN" ? "EN" : "CN";
                File.Delete(ask);
                Ui(() => { Pick(which); Play(); });
            }
            catch (IOException) { }         // still being written: next time
        }

        private void SetReady(bool now)
        {
            ready = now;
            Ui(() => { Look.Paint(btnPlay, now); Retext(); });
        }

        /// <summary>The game PLAY starts: the one picked last, else the one that is installed.</summary>
        private string Chosen()
        {
            if (autoLaunch == "CN" || autoLaunch == "EN") return autoLaunch;
            foreach (string g in EnGuesses) if (File.Exists(g)) return "EN";
            foreach (string g in CnGuesses) if (File.Exists(g)) return "CN";
            return zh ? "CN" : "EN";
        }

        private void Pick(string which, bool save = true)
        {
            autoLaunch = which;
            Look.Paint(btnGlobal, false);
            Look.Paint(btnChina, false);
            (which == "EN" ? btnGlobal : btnChina).FlatAppearance.BorderColor = Look.Yellow;
            (which == "EN" ? btnGlobal : btnChina).ForeColor = Look.Yellow;
            if (save) WriteSettings();
        }

        private void Log(string msg)
        {
            string line = string.Format("[{0:HH:mm:ss}] {1}{2}", DateTime.Now, msg, Environment.NewLine);
            Ui(() => txtLog.AppendText(line));
        }

        private void Asleep()
        {
            Status(() => T("The server is asleep. Ask your friend to turn it on. This starts by itself.", "服务器还没开。请朋友把它打开。开了以后这里会自动继续。"));
        }

        private void Ready()
        {
            SetReady(true);
            Status(() => T("Ready. Press PLAY.", "准备好了。按 PLAY。"));
        }

        private void Broken(string detail)
        {
            Log("[ERROR] " + detail);
            SetReady(false);
            Status(() => T("Something went wrong. Press PLAY to try again. Still stuck? Press Details and show your friend.", "出错了。按 PLAY 再试一次。还是不行就按“详情”给朋友看。"));
        }

        // ───────────── PLAY ─────────────

        /// <summary>The game has fetched its files when its download folder holds its many groups.</summary>
        public static bool FirstDownloadDone(string gameExePath)
        {
            string bundles = Path.Combine(Path.GetDirectoryName(gameExePath), @"Arknights_Data\PersistentData\Bundles");
            try { return Directory.Exists(bundles) && Directory.GetDirectories(bundles).Length >= 5; }
            catch (Exception) { return false; }
        }

        private void Play()
        {
            if (!ready)
            {
                if (working == 0) Task.Run(() => StartupSequence());
                return;
            }
            if (Updater.GameRunning())
            {
                if (LinkUp) Status(() => T("The game is already open.", "游戏已经打开了。")); else NotLinked();
                return;
            }
            string which = autoLaunch == "CN" ? "CN" : "EN";
            string exe = FindGame(which);
            if (exe == null)
            {
                Status(() => T("I can't find the game. Install it from the official launcher, open it once, then press PLAY and show me Arknights.exe.",
                               "找不到游戏。请用官方启动器安装并打开一次，然后按 PLAY，指给我看 Arknights.exe。"));
                return;
            }
            bool downloaded = FirstDownloadDone(exe);
            if (!LaunchGame(which, exe)) return;
            if (downloaded) Status(() => T("Have fun. Keep this window open while you play. Closing it takes your game back to the official servers.",
                                           "玩得开心。游戏时请保持此窗口打开。关闭它，游戏就回到官方服务器。"));
            else Status(() => T("The game still has to download its files. Let it finish, then log in. Keep this window open.",
                                "游戏还要下载文件。等它下载完再登录。请保持此窗口打开。"));
        }

        private bool LinkUp
        {
            get
            {
                Process p = link;
                try { return p != null && !p.HasExited; } catch (Exception) { return false; }
            }
        }

        private void NotLinked()
        {
            Status(() => T("The game is open, but not through LocalArknights. Close the game, then press PLAY.", "游戏已打开，但没有连接到 LocalArknights。请关闭游戏，然后按 PLAY。"));
        }

        /// <summary>Host: turns the tunnel on, or copies the link friends join with.</summary>
        private void Invite()
        {
            if (publicUrl == null && (tunnel == "OFF" || tunnel == "")) { LetFriendsJoin(); return; }
            string link = null;
            try
            {
                string key = Regex.Match(File.ReadAllText(Path.Combine(serverDir, "config.json")), "\"GMKey\"\\s*:\\s*\"([^\"]*)\"").Groups[1].Value;
                var req = (HttpWebRequest)WebRequest.Create("http://127.0.0.1:10029/admin/invite");
                req.Headers["GMKey"] = key;
                req.Timeout = 8000;
                using (var resp = req.GetResponse())
                using (var r = new StreamReader(resp.GetResponseStream()))
                    link = Regex.Match(r.ReadToEnd(), "\"link\"\\s*:\\s*\"([^\"]+)\"").Groups[1].Value;
            }
            catch (Exception ex) { Log("[WARN] " + ex.Message); }
            if (string.IsNullOrEmpty(link) || link.Contains("127.0.0.1"))
            {
                Status(() => T("There is no invite link yet. Wait for Ready, then try again.", "还没有邀请链接。等显示“准备好了”后再试。"));
                return;
            }
            try { Clipboard.SetText(link); } catch (Exception) { }
            Status(() => T("Invite link copied. Send it to your friend. Anyone with it can join, so only send it to friends.",
                           "邀请链接已复制。发给朋友。拿到链接的人都能加入，只发给朋友。"));
        }

        private void LetFriendsJoin()
        {
            if (MessageBox.Show(this, T("Let friends join over the internet? Your server gets a public address (Cloudflare Tunnel), and only people with your invite link can make an account. LocalArknights will restart.",
                                        "让朋友通过网络加入吗？你的游戏世界会得到一个公开地址，只有拿到邀请链接的人能注册。LocalArknights 会重新启动。"),
                                "LocalArknights", MessageBoxButtons.YesNo) != DialogResult.Yes) return;
            SetReady(false);
            Status(() => T("Downloading Cloudflare Tunnel, the part that lets friends in...", "正在下载让朋友加入所需的组件……"));
            Task.Run(() =>
            {
                try
                {
                    if (!File.Exists(cloudflaredExe))
                        Updater.Download("https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-windows-amd64.exe",
                                         Path.Combine(rootDir, @"runtime\cloudflared\cloudflared.exe"), null);
                    tunnel = "QUICK";
                    Ui(() => { WriteSettings(); Restart(); });
                }
                catch (Exception ex) { Broken("Could not download cloudflared: " + ex.Message); }
            });
        }

        /// <summary>Stops everything and opens the launcher again.</summary>
        private void Restart()
        {
            ShutdownAll();
            if (Program.Single != null) { Program.Single.Dispose(); Program.Single = null; }
            Process.Start(new ProcessStartInfo { FileName = Application.ExecutablePath, WorkingDirectory = rootDir, UseShellExecute = true });
            Close();
        }

        private bool IsPortOpen(int port)
        {
            try
            {
                using (var c = new TcpClient())
                {
                    var res = c.BeginConnect("127.0.0.1", port, null, null);
                    bool ok = res.AsyncWaitHandle.WaitOne(250);
                    if (ok && c.Connected) { c.EndConnect(res); return true; }
                }
            }
            catch { }
            return false;
        }

        // ───────────── startup ─────────────

        /// <summary>Makes this PC's own proxy certificate if there is none. The game link makes Windows trust it.</summary>
        private bool EnsureCertMade()
        {
            try
            {
                string certDir = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile), ".mitmproxy");
                string certPath = Path.Combine(certDir, "mitmproxy-ca-cert.cer");
                if (!File.Exists(certPath))
                {
                    Log("Making this PC's own proxy certificate...");
                    RunHidden(pythonExe, "-c \"from mitmproxy.certs import CertStore; from pathlib import Path; p = Path.home() / '.mitmproxy'; p.mkdir(parents=True, exist_ok=True); CertStore.from_store(p, 'mitmproxy', 2048)\"", rootDir, 30000);
                }
                return File.Exists(certPath);
            }
            catch (Exception ex)
            {
                Log("Warning: could not make the proxy certificate (" + ex.Message + ").");
                return false;
            }
        }

        /// <summary>
        /// Gets a newer release before anything starts, so never during play. Only for folders Setup installed.
        /// True: the launcher is starting again and nothing else must run.
        /// </summary>
        private bool SelfUpdate()
        {
            try { File.Delete(Application.ExecutablePath + ".old"); } catch (Exception) { }
            if (!autoUpdate || !Updater.MayUpdateItself(rootDir) || Updater.GameRunning() || IsPortOpen(10029)) return false;
            try
            {
                string hash = Updater.LatestHash();
                if (hash == Updater.InstalledHash(rootDir)) return false;
                Log("A new version is out. Downloading it...");
                string zip = Updater.FetchCore(rootDir, hash, null);
                if (Updater.GameRunning()) return false;          // started meanwhile: next time
                Updater.Apply(zip, rootDir, hash);
                Log("Updated. Starting again...");
                Ui(Restart);
                return true;
            }
            catch (Exception ex)
            {
                Log("No update this time (" + ex.Message + ").");
                return false;
            }
        }

        private void StartupSequence()
        {
            if (Interlocked.Exchange(ref working, 1) == 1) return;
            try
            {
                if (SelfUpdate()) return;
                Status(() => T("Getting ready...", "正在准备……"));
                if (!File.Exists(pythonExe) || !File.Exists(mitmdumpExe) || (Host && (!File.Exists(jdkJava) || !File.Exists(jarFile))))
                {
                    Status(() => T("Something is missing. Run LocalArknights-Setup.exe again. It repairs this.", "缺少文件。请再运行一次 LocalArknights-Setup.exe 来修复。"));
                    return;
                }
                if (!EnsureCertMade()) { Broken("The proxy certificate could not be made."); return; }
                if (Host) StartHost();
                else StartJoin();
                Task.Run(() => Watch());
            }
            catch (Exception ex)
            {
                Broken("Startup: " + ex.Message);
            }
            finally { working = 0; }
        }

        private void StartJoin()
        {
            Log("JOIN mode: game traffic goes to " + joinUrl);
            File.WriteAllText(proxyTargetPath, joinUrl, new UTF8Encoding(false));
            while (!RemoteHealthy(joinUrl))
            {
                Asleep();
                if (shuttingDown) return;
                Thread.Sleep(5000);
            }
            Ready();
        }

        private Thread watcher;

        /// <summary>Keeps things running while the window is open: restarts what stopped, and notices a sleeping server.</summary>
        private void Watch()
        {
            if (Interlocked.CompareExchange(ref watcher, Thread.CurrentThread, null) != null) return;
            int repairs = 0;
            bool asleep = false;
            while (!shuttingDown)
            {
                Thread.Sleep(asleep ? 5000 : 10000);
                if (shuttingDown || working == 1) continue;
                try
                {
                    bool proxyDown = proxyProc != null && proxyProc.HasExited;
                    bool serverDown = Host && ready && !IsPortOpen(10029);
                    if (ready && Updater.GameRunning() && !LinkUp) NotLinked();
                    if (Host && phoneProxy && proxyProc == null && PhoneRule() && !IsPortOpen(8080)) StartPhoneProxy();
                    if (proxyDown || serverDown)
                    {
                        if (++repairs > 3) { Broken(proxyDown ? "The proxy keeps stopping." : "The server keeps stopping."); continue; }
                        Status(() => T("Something stopped. Starting it again...", "有组件停止了，正在重新启动……"));
                        SetReady(false);
                        if (serverDown) StartServerOnly();
                        if (proxyDown) StartPhoneProxy();
                        if (!Host || IsPortOpen(10029)) Ready(); else Broken("The server did not start again.");
                    }
                    else if (!Host)
                    {
                        bool up = RemoteHealthy(joinUrl);
                        if (!up && !asleep) { asleep = true; SetReady(false); Asleep(); }
                        else if (up && asleep) { asleep = false; Ready(); }
                    }
                }
                catch (Exception ex) { Log("[WARN] " + ex.Message); }
            }
        }

        private bool RemoteHealthy(string baseUrl)
        {
            try
            {
                ServicePointManager.SecurityProtocol = (SecurityProtocolType)3072; // TLS 1.2
                var req = (HttpWebRequest)WebRequest.Create(baseUrl + "/checkHealth");
                req.Timeout = 8000;
                using (var resp = (HttpWebResponse)req.GetResponse())
                    return (int)resp.StatusCode == 200;
            }
            catch { return false; }
        }

        private void StartHost()
        {
            File.WriteAllText(proxyTargetPath, "http://127.0.0.1:10029", new UTF8Encoding(false));

            // 1. MySQL
            if (!IsPortOpen(3306))
            {
                if (!Directory.Exists(mysqlData) || Directory.GetFileSystemEntries(mysqlData).Length == 0 || !File.Exists(mysqlIni))
                {
                    Log("[1/4] First start: preparing MySQL (up to a minute)...");
                    if (RunPython(firstRunScript, "mysql-files", 180000) != 0) { Broken("MySQL setup failed (see above)."); return; }
                }
                Log("[1/4] Starting MySQL on 127.0.0.1:3306...");
                mysqlProc = StartBg(Path.Combine(mysqlBin, "mysqld.exe"), string.Format("--defaults-file=\"{0}\"", mysqlIni), mysqlBin, null);
                startedMysqlOurselves = true;
                if (!WaitForPort(3306, 60)) { Broken("MySQL did not start within 60 seconds."); return; }
                Log("[1/4] MySQL is ready.");
            }
            else Log("[1/4] MySQL is already running.");
            if (RunPython(firstRunScript, "database", 60000) != 0) { Broken("Database setup failed (see above)."); return; }

            // 1b. Tunnel first, so the server starts with its public address
            StartTunnel();

            // 2. Server
            Status(() => T("Starting the database and game server (about a minute)...", "正在启动数据库和游戏服务器（大约一分钟）……"));
            StartServerOnly();
            if (!IsPortOpen(10029)) { Broken("The server did not start."); return; }

            // 3. Proxy for phones on the Wi-Fi (:8080) if enabled. This PC's game gets its own with PLAY (GameLink).
            if (phoneProxy && IsPortOpen(8080)) Log("[3/4] Phone proxy is already running on :8080.");
            else if (phoneProxy && PhoneRule()) StartPhoneProxy();
            else Log(phoneProxy ? "[3/4] The phone proxy starts after you press PLAY for the first time." : "[3/4] Phone proxy is off.");

            // 3b. Optional private VLESS-WS bridge (only if you set up runtime\sing-box yourself).
            // Only the safe copy of its settings is ever run: game addresses only, one ID per player.
            if (File.Exists(singboxExe) && File.Exists(singboxConfig) && !IsPortOpen(8081))
            {
                if (RunPython(Path.Combine(rootDir, @"launcher\phone_bridge.py"), "", 30000) != 0)
                    Log("[3b] The phone bridge stays off: its safe settings could not be made (see above).");
                else
                {
                    string safeConfig = Path.Combine(Path.GetDirectoryName(singboxConfig), "config.safe.json");
                    singboxProc = Keep(StartBg(singboxExe, string.Format("run -c \"{0}\"", safeConfig), Path.GetDirectoryName(singboxExe), null));
                    WaitForPort(8081, 8);
                    Log("[3b] Phone bridge on 127.0.0.1:8081 (game addresses only).");
                }
            }

            // 4. GM panel
            if (!IsPortOpen(10030))
            {
                Log("[4/4] Starting GM panel on http://127.0.0.1:10030...");
                adminProc = StartBg(pythonExe, string.Format("\"{0}\"", adminScript), rootDir, null);
                WaitForPort(10030, 20);
            }
            Log("[4/4] GM panel ready at http://127.0.0.1:10030 (only this PC can open it).");

            Log("All services are ONLINE.");
            if (publicUrl != null) Log("Friends can join: press Copy invite link.");
            Ready();
        }

        private void StartPhoneProxy()
        {
            KillProc(ref proxyProc);
            if (IsPortOpen(8080))
            {
                Log("[3/4] Phone proxy is already running on :8080.");
                return;
            }
            // phone_guard first: tunnels of the phone bridge may only reach game addresses
            proxyProc = Keep(StartBg(mitmdumpExe, string.Format("--mode regular@0.0.0.0:8080 --set rawtcp=false -s \"{0}\" -s \"{1}\"", Path.Combine(rootDir, @"proxy\phone_guard.py"), proxyScript), rootDir, phoneLogPath));
            Log("[3/4] Phone proxy active on :8080.");
        }

        /// <summary>Whether Windows lets phones reach :8080. Without the rule Windows would ask in a window of its own.</summary>
        private bool PhoneRule() { return Hidden("netsh", "advfirewall firewall show rule name=\"" + GameLink.PhoneRule + "\"", rootDir, 5000) == 0; }

        private void StartTunnel()
        {
            KillProc(ref cloudflaredProc);      // a second try must not leave the first one running
            string mode = tunnel;
            if (mode == "") mode = File.Exists(cloudflaredTokenPath) ? "TOKEN" : "OFF";
            if (mode == "OFF") { publicUrl = null; return; }
            if (!File.Exists(cloudflaredExe))
            {
                Log("[WARN] cloudflared.exe not found; friends can't join over the internet. Run Setup again.");
                return;
            }
            if (mode == "TOKEN" && File.Exists(cloudflaredTokenPath))
            {
                string cfToken = File.ReadAllText(cloudflaredTokenPath).Trim();
                if (cfToken.Length == 0) return;
                cloudflaredProc = Keep(StartBg(cloudflaredExe, "tunnel --no-autoupdate run --token " + cfToken, rootDir, tunnelLogPath));
                publicUrl = ReadServerUrl();
                Log("[1b] Cloudflare tunnel (your own named tunnel) started" + (publicUrl != null ? ": " + publicUrl : "."));
                return;
            }
            // QUICK: free random https://xxxx.trycloudflare.com address, new every start
            Log("[1b] Starting a free Cloudflare quick tunnel...");
            string found = null;
            var got = new ManualResetEvent(false);
            cloudflaredProc = StartBg(cloudflaredExe, "tunnel --no-autoupdate --url http://127.0.0.1:10029", rootDir, tunnelLogPath, line =>
            {
                var m = Regex.Match(line, @"https://[a-z0-9-]+\.trycloudflare\.com");
                if (m.Success && found == null) { found = m.Value; got.Set(); }
            });
            Keep(cloudflaredProc);
            if (!got.WaitOne(40000) || found == null)
            {
                Log("[WARN] The quick tunnel gave no address (see runtime\\launcher_tunnel.log). Friends can't join this time.");
                return;
            }
            publicUrl = found;
            RunPython(firstRunScript, "set-url " + publicUrl, 20000);
            Log("[1b] Quick tunnel ready: " + publicUrl + "  (it changes every time you start the launcher)");
        }

        private string ReadServerUrl()
        {
            try
            {
                string cfg = File.ReadAllText(Path.Combine(serverDir, "config.json"));
                var m = Regex.Match(cfg, "\"url\"\\s*:\\s*\"(https?://[^\"]+)\"");
                if (m.Success && !m.Groups[1].Value.Contains("127.0.0.1")) return m.Groups[1].Value.TrimEnd('/');
            }
            catch { }
            return null;
        }

        private void SwitchMode()
        {
            using (var d = new ModeDialog(joinUrl, zh))
            {
                if (d.ShowDialog(this) != DialogResult.OK) return;
                if (d.Mode == mode && (mode == "HOST" || d.JoinUrl == joinUrl)) return;
                if (d.Mode == "HOST" && !File.Exists(jdkJava))
                {
                    Status(() => T("To play by yourself, run LocalArknights-Setup.exe and choose \"Play by myself\".", "想自己玩的话，请运行 LocalArknights-Setup.exe，选择“自己玩”。"));
                    return;
                }
                mode = d.Mode;
                if (mode == "JOIN") joinUrl = d.JoinUrl;
            }
            WriteSettings();
            Restart();
        }

        private void StartServerOnly()
        {
            if (IsPortOpen(10029))
            {
                Log("[2/4] LocalArknights server is already running on 127.0.0.1:10029.");
                return;
            }
            Log("[2/4] Starting LocalArknights server...");
            serverProc = StartBg(jdkJava, string.Format("-Dfile.encoding=UTF-8 -jar \"{0}\"", jarFile), serverDir, serverLogPath);
            if (!WaitForPort(10029, 90))
            {
                Log("[ERROR] The server did not start within 90 seconds. Check runtime\\launcher_server.log.");
                return;
            }
            Thread.Sleep(3500); // tables & game data
            Log("[2/4] LocalArknights server is ready.");
        }

        private void RestartServer()
        {
            if (!ready) return;                 // starting up, or already being restarted
            SetReady(false);                    // so the watcher leaves it alone
            Status(() => T("Restarting the game server...", "正在重启游戏服务器……"));
            Log("Restarting LocalArknights server...");
            KillProc(ref serverProc);
            Thread.Sleep(1000);
            StartServerOnly();
            if (IsPortOpen(10029)) Ready(); else Broken("The server did not start again.");
        }

        // ───────────── settings ─────────────

        private void LoadSettings()
        {
            try
            {
                if (!File.Exists(settingsPath)) return;
                foreach (string raw in File.ReadAllLines(settingsPath))
                {
                    string line = raw.Trim();
                    int eq = line.IndexOf('=');
                    if (line.StartsWith("#") || eq <= 0) continue;
                    string key = line.Substring(0, eq).Trim().ToUpperInvariant();
                    string val = line.Substring(eq + 1).Trim();
                    if (key == "CN_GAME") gameExe = val;
                    else if (key == "EN_GAME") gameExeEn = val;
                    else if (key == "AUTO_LAUNCH") autoLaunch = val.ToUpperInvariant();
                    else if (key == "MODE") mode = val.ToUpperInvariant();
                    else if (key == "JOIN_URL") joinUrl = val.TrimEnd('/');
                    else if (key == "TUNNEL") tunnel = val.ToUpperInvariant();
                    else if (key == "PHONE_PROXY") phoneProxy = val.ToUpperInvariant() != "OFF";
                    else if (key == "AUTO_UPDATE") autoUpdate = val.ToUpperInvariant() != "OFF";
                    else if (key == "LANG") zh = val.ToLowerInvariant() == "zh";
                }
            }
            catch (Exception) { } // bad settings file: keep defaults
        }

        private void WriteSettings()
        {
            try
            {
                File.WriteAllText(settingsPath,
                    "# LocalArknights launcher settings\r\n" +
                    "# HOST = run your own server on this PC; JOIN = play on a friend's server\r\n" +
                    "MODE=" + mode + "\r\n" +
                    "# JOIN: your friend's server address\r\n" +
                    "JOIN_URL=" + joinUrl + "\r\n" +
                    "# HOST: OFF, QUICK (free random trycloudflare.com address) or TOKEN (your own named tunnel: runtime\\cloudflared_token.txt)\r\n" +
                    "TUNNEL=" + tunnel + "\r\n" +
                    "# HOST: let phones on your Wi-Fi use this PC as proxy (port 8080): ON or OFF\r\n" +
                    "PHONE_PROXY=" + (phoneProxy ? "ON" : "OFF") + "\r\n" +
                    "# Path to each game's Arknights.exe (asked the first time you press Launch)\r\n" +
                    "CN_GAME=" + gameExe + "\r\n" +
                    "EN_GAME=" + gameExeEn + "\r\n" +
                    "# Game the PLAY button starts: CN, EN or NONE\r\n" +
                    "AUTO_LAUNCH=" + autoLaunch + "\r\n" +
                    "# Get new versions by itself when the launcher starts: ON or OFF\r\n" +
                    "AUTO_UPDATE=" + (autoUpdate ? "ON" : "OFF") + "\r\n" +
                    "# Language of this window: en or zh\r\n" +
                    "LANG=" + (zh ? "zh" : "en") + "\r\n", Encoding.UTF8);
            }
            catch (Exception) { }
        }

        private static readonly string[] CnGuesses =
        {
            @"C:\Program Files\Hypergryph Launcher\games\Arknights\Arknights.exe",
            @"C:\Hypergryph Launcher\games\Arknights\Arknights.exe",
            @"D:\Hypergryph Launcher\games\Arknights\Arknights.exe",
            @"C:\Program Files (x86)\Hypergryph Launcher\games\Arknights\Arknights.exe",
        };

        private static readonly string[] EnGuesses =
        {
            @"C:\Program Files\YostarGames\Arknights_EN\Arknights.exe",
            @"C:\YostarGames\Arknights_EN\Arknights.exe",
            @"D:\Games\YostarGames\Arknights_EN\Arknights.exe",
            @"D:\YostarGames\Arknights_EN\Arknights.exe",
            @"C:\Program Files (x86)\YostarGames\Arknights_EN\Arknights.exe",
        };

        private string FindGame(string label)
        {
            string cur = label == "EN" ? gameExeEn : gameExe;
            if (cur.Length > 0 && File.Exists(cur)) return cur;
            foreach (string g in label == "EN" ? EnGuesses : CnGuesses)
                if (File.Exists(g)) return Remember(label, g);

            string picked = null;
            Invoke((Action)(() =>
            {
                using (var dlg = new OpenFileDialog
                {
                    Title = "Where is Arknights " + (label == "EN" ? "(Global / EN)" : "(CN)") + "? Pick its Arknights.exe",
                    Filter = "Arknights.exe|Arknights.exe|Programs (*.exe)|*.exe",
                    CheckFileExists = true
                })
                {
                    if (dlg.ShowDialog(this) == DialogResult.OK) picked = dlg.FileName;
                }
            }));
            return picked == null ? null : Remember(label, picked);
        }

        private string Remember(string label, string path)
        {
            if (label == "EN") gameExeEn = path; else gameExe = path;
            WriteSettings();
            return path;
        }

        /// <summary>
        /// Opens the game through the game link. The game's own file demands administrator rights, so Windows asks once;
        /// that one answer covers the link and the game. A link that already runs is only told to open the game again.
        /// </summary>
        private bool LaunchGame(string label, string exe)
        {
            string ask = Path.Combine(rootDir, GameLink.AskFile);
            try
            {
                if (LinkUp)
                {
                    File.WriteAllText(ask, label);
                    Log("Opening Arknights " + label + "...");
                    return true;
                }
                File.Delete(ask);
                link = Process.Start(new ProcessStartInfo
                {
                    FileName = Application.ExecutablePath,
                    Arguments = string.Format("--game-link {0} {1} {2}", Process.GetCurrentProcess().Id, label, Host && phoneProxy ? "PHONES" : "PC"),
                    WorkingDirectory = rootDir,
                    UseShellExecute = true,
                    Verb = GameLink.Verb
                });
                Log("Connecting and opening Arknights " + label + "...");
                Process started = link;
                Task.Run(() =>
                {
                    started.WaitForExit();
                    if (shuttingDown) return;
                    Log("[ERROR] The game link stopped (code " + started.ExitCode + "). See runtime\\launcher_proxy.log.");
                    Status(() => T("The connection to the game stopped. Close the game, then press PLAY.", "与游戏的连接已停止。请关闭游戏，然后按 PLAY。"));
                });
                return true;
            }
            catch (System.ComponentModel.Win32Exception ex)
            {
                Log("[ERROR] " + ex.Message);
                if (ex.NativeErrorCode == 1223) Status(() => T("Windows asks because the game itself needs it. Press PLAY again and choose Yes.", "是游戏本身需要管理员权限，所以 Windows 会询问。请再按一次 PLAY，然后选“是”。"));
                else Status(() => T("The game did not start. Press PLAY to try again.", "游戏没有启动。请再按一次 PLAY。"));
                return false;
            }
        }

        public static void Shots(string folderOut)
        {
            foreach (string m in new[] { "HOST", "JOIN" })
                foreach (bool cn in new[] { false, true })
                    foreach (string state in new[] { "ready", "asleep" })
                    {
                        if (m == "HOST" && state == "asleep") continue;
                        using (var f = new LauncherForm(m))
                        {
                            f.zh = cn;
                            f.joinUrl = "https://my-friend.example.com";
                            f.StartPosition = FormStartPosition.Manual;
                            f.Location = new Point(-4000, -4000);
                            f.ShowInTaskbar = false;
                            f.Show();
                            if (state == "ready") f.Ready(); else f.Asleep();
                            f.Retext(); f.Parts();
                            Application.DoEvents();
                            using (var bmp = new Bitmap(f.Width, f.Height))
                            {
                                f.DrawToBitmap(bmp, new Rectangle(0, 0, f.Width, f.Height));
                                bmp.Save(Path.Combine(folderOut, "play-" + m.ToLower() + "-" + state + (cn ? "-zh" : "-en") + ".png"));
                            }
                        }
                    }
        }

        // ───────────── helpers ─────────────

        private void OpenUrl(string url)
        {
            try { Process.Start(new ProcessStartInfo { FileName = url, UseShellExecute = true }); }
            catch (Exception ex) { Log("[WARN] Could not open browser: " + ex.Message); }
        }

        private bool WaitForPort(int port, int timeoutSec)
        {
            for (int i = 0; i < timeoutSec * 2; i++)
            {
                if (IsPortOpen(port)) return true;
                Thread.Sleep(500);
            }
            return false;
        }

        public static Process StartBg(string exe, string args, string workDir, string logFile, Action<string> onLine = null)
        {
            var psi = new ProcessStartInfo
            {
                FileName = exe,
                Arguments = args,
                WorkingDirectory = workDir,
                UseShellExecute = false,
                CreateNoWindow = true,
                RedirectStandardOutput = logFile != null,
                RedirectStandardError = logFile != null,
                StandardOutputEncoding = logFile != null ? Encoding.UTF8 : null,
                StandardErrorEncoding = logFile != null ? Encoding.UTF8 : null
            };
            psi.EnvironmentVariables["PYTHONUNBUFFERED"] = "1";     // the proxy's log lines arrive at once, not in blocks
            var p = new Process { StartInfo = psi };
            if (logFile != null)
            {
                var log = new LogWriter(logFile);
                if (onLine != null) log.Line += onLine;
                p.OutputDataReceived += (s, e) => log.Add(e.Data);
                p.ErrorDataReceived += (s, e) => log.Add(e.Data);
            }
            p.Start();
            if (logFile != null)
            {
                p.BeginOutputReadLine();
                p.BeginErrorReadLine();
            }
            return p;
        }

        /// <summary>Runs launcher\first_run.py (or another script) and shows its output in the log.</summary>
        private int RunPython(string script, string args, int timeoutMs)
        {
            try
            {
                var psi = new ProcessStartInfo
                {
                    FileName = pythonExe,
                    Arguments = string.Format("\"{0}\" {1}", script, args),
                    WorkingDirectory = rootDir,
                    UseShellExecute = false,
                    CreateNoWindow = true,
                    RedirectStandardOutput = true,
                    RedirectStandardError = true,
                    StandardOutputEncoding = Encoding.UTF8,
                    StandardErrorEncoding = Encoding.UTF8
                };
                psi.EnvironmentVariables["PYTHONUTF8"] = "1";
                using (var p = new Process { StartInfo = psi })
                {
                    p.OutputDataReceived += (s, e) => { if (!string.IsNullOrEmpty(e.Data)) Log(e.Data); };
                    p.ErrorDataReceived += (s, e) => { if (!string.IsNullOrEmpty(e.Data)) Log(e.Data); };
                    p.Start();
                    p.BeginOutputReadLine();
                    p.BeginErrorReadLine();
                    if (!p.WaitForExit(timeoutMs)) { try { p.Kill(); } catch { } return -1; }
                    p.WaitForExit();
                    return p.ExitCode;
                }
            }
            catch (Exception ex)
            {
                Log("[ERROR] " + ex.Message);
                return -1;
            }
        }

        private void RunHidden(string exe, string args, string workDir, int timeoutMs) { Hidden(exe, args, workDir, timeoutMs); }

        /// <summary>Runs a program without a window and returns its exit code, or -1 when it takes too long.</summary>
        public static int Hidden(string exe, string args, string workDir, int timeoutMs)
        {
            var psi = new ProcessStartInfo { FileName = exe, Arguments = args, WorkingDirectory = workDir, UseShellExecute = false, CreateNoWindow = true };
            using (var p = Process.Start(psi))
                return p != null && p.WaitForExit(timeoutMs) ? p.ExitCode : -1;
        }

        [StructLayout(LayoutKind.Sequential)]
        private struct BasicLimits
        {
            public long PerProcessUserTime, PerJobUserTime;
            public uint Flags;
            public UIntPtr MinWorkingSet, MaxWorkingSet;
            public uint ActiveProcessLimit;
            public UIntPtr Affinity;
            public uint PriorityClass, SchedulingClass;
        }

        [StructLayout(LayoutKind.Sequential)]
        private struct ExtendedLimits
        {
            public BasicLimits Basic;
            public ulong ReadOps, WriteOps, OtherOps, ReadBytes, WriteBytes, OtherBytes;
            public UIntPtr ProcessMemory, JobMemory, PeakProcessMemory, PeakJobMemory;
        }

        [DllImport("kernel32.dll", CharSet = CharSet.Unicode)] private static extern IntPtr CreateJobObject(IntPtr security, string name);
        [DllImport("kernel32.dll")] private static extern bool SetInformationJobObject(IntPtr job, int kind, ref ExtendedLimits info, int length);
        [DllImport("kernel32.dll")] private static extern bool AssignProcessToJobObject(IntPtr job, IntPtr process);
        private static IntPtr job;

        /// <summary>
        /// Ties a helper program to this window: Windows ends it when the launcher ends, even after a crash,
        /// so the game is never left pointing at the private server. Returns the process.
        /// </summary>
        public static Process Keep(Process p)
        {
            if (job == IntPtr.Zero)
            {
                job = CreateJobObject(IntPtr.Zero, null);
                var limits = new ExtendedLimits();
                limits.Basic.Flags = 0x2000;        // kill on job close
                SetInformationJobObject(job, 9, ref limits, Marshal.SizeOf(limits));
            }
            try { if (p != null) AssignProcessToJobObject(job, p.Handle); }
            catch (Exception) { }                   // it already ended
            return p;
        }

        private void KillProc(ref Process p)
        {
            try
            {
                if (p != null && !p.HasExited)
                {
                    p.Kill();
                    p.WaitForExit(3000);
                }
            }
            catch { }
            p = null;
        }

        private void ShutdownAll()
        {
            if (shuttingDown) return;
            shuttingDown = true;
            try
            {
                KillProc(ref cloudflaredProc);
                KillProc(ref singboxProc);
                KillProc(ref proxyProc);
                KillProc(ref adminProc);
                KillProc(ref serverProc);
                if (startedMysqlOurselves)
                {
                    RunHidden(Path.Combine(mysqlBin, "mysqladmin.exe"), "-u root -h 127.0.0.1 -P 3306 shutdown", mysqlBin, 10000);
                    KillProc(ref mysqlProc);
                }
            }
            catch { }
        }
    }

    /// <summary>
    /// The only part with administrator rights: catches the game's traffic (Windows allows that to administrators only) and
    /// opens the game, whose own file demands the same. No window. Ends together with the launcher that started it.
    /// </summary>
    static class GameLink
    {
        public const string PhoneRule = "LocalArknights Phone Proxy 8080";
        public const string AskFile = @"runtime\play_request.txt";
        // for tests without administrator rights; a program started as administrator never sees the caller's variables
        public static readonly string Verb = Environment.GetEnvironmentVariable("LARK_LINK_VERB") ?? "runas";

        public static int Run(int launcherId, string game, bool phones)
        {
            string root = AppDomain.CurrentDomain.BaseDirectory.TrimEnd('\\');
            Process launcher;
            try { launcher = Process.GetProcessById(launcherId); var held = launcher.Handle; }
            catch (Exception) { return 2; }
            try
            {
                Trust();
                if (phones && LauncherForm.Hidden("netsh", "advfirewall firewall show rule name=\"" + PhoneRule + "\"", root, 5000) != 0)
                    LauncherForm.Hidden("netsh", "advfirewall firewall add rule name=\"" + PhoneRule + "\" dir=in action=allow protocol=TCP localport=8080 profile=private", root, 5000);
                string py = Path.Combine(root, @"runtime\python");
                if (!File.Exists(Path.Combine(py, "python.exe"))) py = Path.Combine(root, @"runtime\proxy_venv\Scripts");
                string mitm = File.Exists(Path.Combine(py, "mitmdump.exe")) ? Path.Combine(py, "mitmdump.exe") : Path.Combine(py, @"Scripts\mitmdump.exe");
                string mode = Environment.GetEnvironmentVariable("LARK_LINK_MODE") ?? "local:Arknights.exe,PlatformProcess.exe,QtWebEngineProcess.exe,msedgewebview2.exe";
                string args = string.Format("--mode {0} --set rawtcp=false -s \"{1}\"", mode, Path.Combine(root, @"proxy\proxy_redirect.py"));
                Func<Process> proxy = () => LauncherForm.Keep(LauncherForm.StartBg(mitm, args, root, Path.Combine(root, @"runtime\launcher_proxy.log")));
                Process p = proxy();
                if (p.WaitForExit(2000)) return 3;      // never open the game without its link: it would go to the official servers
                Open(root, game);
                int restarts = 0;
                string ask = Path.Combine(root, AskFile);
                while (!launcher.WaitForExit(500))
                {
                    if (p.HasExited)
                    {
                        if (++restarts > 3) return 3;
                        p = proxy();
                    }
                    if (!File.Exists(ask)) continue;
                    string which;
                    try { which = File.ReadAllText(ask).Trim(); File.Delete(ask); }
                    catch (IOException) { continue; }   // still being written
                    Open(root, which);
                }
                try { p.Kill(); } catch (Exception) { }
                return 0;
            }
            catch (Exception ex)
            {
                try { File.AppendAllText(Path.Combine(root, @"runtime\launcher_proxy.log"), "\r\n[game link] " + ex.Message + "\r\n"); } catch (Exception) { }
                return 4;
            }
        }

        /// <summary>Opens CN or EN from the launcher's settings: nothing else can be asked for.</summary>
        private static void Open(string root, string game)
        {
            string key = game == "EN" ? "EN_GAME=" : "CN_GAME=";
            foreach (string line in File.ReadAllLines(Path.Combine(root, "launcher_settings.ini")))
            {
                if (!line.StartsWith(key)) continue;
                string exe = line.Substring(key.Length).Trim();
                Process.Start(new ProcessStartInfo { FileName = exe, WorkingDirectory = Path.GetDirectoryName(exe), UseShellExecute = true });
                return;
            }
        }

        /// <summary>Makes Windows trust this PC's own proxy certificate.</summary>
        private static void Trust()
        {
            var cert = new X509Certificate2(Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile), @".mitmproxy\mitmproxy-ca-cert.cer"));
            using (var store = new X509Store(StoreName.Root, StoreLocation.LocalMachine))
            {
                store.Open(OpenFlags.ReadOnly);
                if (store.Certificates.Find(X509FindType.FindByThumbprint, cert.Thumbprint, false).Count > 0) return;
            }
            using (var store = new X509Store(StoreName.Root, StoreLocation.LocalMachine))
            {
                store.Open(OpenFlags.ReadWrite);
                store.Add(cert);
            }
        }
    }

    static class Program
    {
        public static Mutex Single;

        [STAThread]
        public static void Main(string[] args)
        {
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            // draws the screen into pictures and quits, starting nothing: for looking at the design
            if (args.Length == 2 && args[0] == "--shots") { LauncherForm.Shots(args[1]); return; }
            if (args.Length == 4 && args[0] == "--game-link") { Environment.ExitCode = GameLink.Run(int.Parse(args[1]), args[2], args[3] == "PHONES"); return; }
            bool first;
            Single = new Mutex(true, "Global\\LocalArknightsLauncher", out first);
            if (!first) { MessageBox.Show("LocalArknights is already open.\r\nLocalArknights 已经打开了。", "LocalArknights"); return; }
            Application.Run(new LauncherForm());
        }
    }
}
