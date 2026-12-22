using System;
using System.Collections.Concurrent;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Net;
using System.Net.Sockets;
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

    /// <summary>First start: host my own server, or join a friend's.</summary>
    public class ModeDialog : Form
    {
        public string Mode = "HOST";
        public string JoinUrl = "";
        public bool QuickTunnel;
        private readonly TextBox url;
        private readonly CheckBox share;

        public ModeDialog(string currentUrl, bool currentShare)
        {
            Text = "LocalArknights";
            FormBorderStyle = FormBorderStyle.FixedDialog;
            MaximizeBox = MinimizeBox = false;
            StartPosition = FormStartPosition.CenterScreen;
            ClientSize = new Size(520, 300);
            BackColor = Color.FromArgb(15, 19, 26);
            ForeColor = Color.FromArgb(232, 237, 245);
            Font = new Font("Segoe UI", 9.5f);

            Controls.Add(new Label { Text = "HOW DO YOU WANT TO PLAY?", Font = new Font("Segoe UI", 12f, FontStyle.Bold), ForeColor = Color.FromArgb(34, 184, 207), Location = new Point(20, 16), AutoSize = true });

            var host = Btn("Host my own server", 20, 56);
            host.Click += (s, e) => { Mode = "HOST"; QuickTunnel = share.Checked; DialogResult = DialogResult.OK; };
            Controls.Add(host);
            share = new CheckBox { Text = "Let friends join over the internet (free Cloudflare quick tunnel)", Checked = currentShare, Location = new Point(22, 100), AutoSize = true, ForeColor = Color.FromArgb(185, 197, 217) };
            Controls.Add(share);

            Controls.Add(new Label { Text = "Join a friend's server: paste the address they sent you", Location = new Point(20, 148), AutoSize = true, ForeColor = Color.FromArgb(185, 197, 217) });
            url = new TextBox { Text = currentUrl, Location = new Point(22, 172), Size = new Size(476, 26), BackColor = Color.FromArgb(9, 12, 17), ForeColor = Color.White, BorderStyle = BorderStyle.FixedSingle };
            Controls.Add(url);
            var join = Btn("Join", 20, 210);
            join.Click += (s, e) =>
            {
                string u = url.Text.Trim().TrimEnd('/');
                if (u.Length == 0) { MessageBox.Show(this, "Paste your friend's server address first, for example https://ak.example.com", "LocalArknights"); return; }
                if (!u.Contains("://")) u = "https://" + u;
                Mode = "JOIN"; JoinUrl = u; DialogResult = DialogResult.OK;
            };
            Controls.Add(join);
            Controls.Add(new Label { Text = "You can change this later with the Switch Mode button.", Location = new Point(20, 264), AutoSize = true, ForeColor = Color.FromArgb(143, 155, 179), Font = new Font("Segoe UI", 8.5f) });
        }

        private static Button Btn(string text, int x, int y)
        {
            var b = new Button { Text = text, Location = new Point(x, y), Size = new Size(220, 36), FlatStyle = FlatStyle.Flat, BackColor = Color.FromArgb(34, 184, 207), ForeColor = Color.FromArgb(9, 16, 23), Font = new Font("Segoe UI", 9.5f, FontStyle.Bold), Cursor = Cursors.Hand };
            b.FlatAppearance.BorderColor = Color.FromArgb(34, 184, 207);
            return b;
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

        private Process mysqlProc, serverProc, proxyProc, singboxProc, cloudflaredProc, adminProc;
        private bool startedMysqlOurselves;
        private bool shuttingDown;
        private string publicUrl;

        private Label lblMode, lblMysql, lblServer, lblProxy, lblAdmin;
        private TextBox txtLog;
        private Button btnAdmin, btnGame, btnGameEn, btnAccount, btnCopy, btnRestart, btnSwitch, btnStop;
        private System.Windows.Forms.Timer statusTimer;

        private bool Host { get { return mode != "JOIN"; } }

        public LauncherForm()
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
            tunnelLogPath = Path.Combine(rootDir, @"runtime\launcher_tunnel.log");
            singboxExe = Path.Combine(rootDir, @"runtime\sing-box\sing-box.exe");
            singboxConfig = Path.Combine(rootDir, @"runtime\sing-box\config.json");
            string cf = Path.Combine(rootDir, @"runtime\cloudflared\cloudflared.exe");
            cloudflaredExe = File.Exists(cf) ? cf : @"C:\Program Files (x86)\cloudflared\cloudflared.exe";
            cloudflaredTokenPath = Path.Combine(rootDir, @"runtime\cloudflared_token.txt");
            settingsPath = Path.Combine(rootDir, "launcher_settings.ini");
            Directory.CreateDirectory(Path.Combine(rootDir, "runtime"));
            LoadSettings();

            if (mode != "HOST" && mode != "JOIN") AskMode();

            BuildUi();
            Shown += (s, e) => Task.Run(() => StartupSequence());
            FormClosing += (s, e) => ShutdownAll();
        }

        private void AskMode()
        {
            using (var d = new ModeDialog(joinUrl, tunnel == "QUICK"))
            {
                if (d.ShowDialog() != DialogResult.OK) { Environment.Exit(0); }
                mode = d.Mode;
                if (mode == "JOIN") joinUrl = d.JoinUrl;
                else if (tunnel != "TOKEN") tunnel = d.QuickTunnel ? "QUICK" : "OFF";
            }
            WriteSettings();
        }

        // ───────────── UI ─────────────

        private void BuildUi()
        {
            Text = "LocalArknights Launcher";
            Size = new Size(820, 470);
            MinimumSize = new Size(660, 440);
            StartPosition = FormStartPosition.CenterScreen;
            BackColor = Color.FromArgb(15, 19, 26);
            ForeColor = Color.FromArgb(232, 237, 245);
            Font = new Font("Segoe UI", 9.5f);

            Controls.Add(new Label
            {
                Text = "LOCAL ARKNIGHTS // LAUNCHER",
                Font = new Font("Segoe UI", 13f, FontStyle.Bold),
                ForeColor = Color.FromArgb(34, 184, 207),
                Location = new Point(18, 14),
                AutoSize = true
            });

            lblMode = new Label
            {
                Text = Host ? "HOST: your own server on this PC" : "JOIN: playing on " + joinUrl,
                Font = new Font("Segoe UI", 8.5f),
                ForeColor = Color.FromArgb(143, 155, 179),
                Location = new Point(20, 40),
                AutoSize = true
            };
            Controls.Add(lblMode);

            var statusPanel = new FlowLayoutPanel
            {
                Location = new Point(18, 66),
                Size = new Size(768, 34),
                BackColor = Color.FromArgb(23, 29, 39),
                Padding = new Padding(8, 6, 8, 4),
                Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
            };
            lblMysql = MakeBadge(Host ? "MySQL: Starting..." : "");
            lblServer = MakeBadge("Server: Waiting...");
            lblProxy = MakeBadge("Proxy: Waiting...");
            lblAdmin = MakeBadge(Host ? "GM Panel: Waiting..." : "");
            statusPanel.Controls.AddRange(new Control[] { lblMysql, lblServer, lblProxy, lblAdmin });
            Controls.Add(statusPanel);

            var btnPanel = new FlowLayoutPanel
            {
                Location = new Point(18, 108),
                Size = new Size(768, 84),
                Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
            };
            Color teal = Color.FromArgb(34, 184, 207), ink = Color.FromArgb(9, 16, 23), dark = Color.FromArgb(31, 39, 53), green = Color.FromArgb(43, 138, 62);

            btnAdmin = MakeButton("Open GM Panel", teal, ink);
            btnAdmin.Click += (s, e) => OpenUrl("http://127.0.0.1:10030");

            btnGame = MakeButton("Launch CN", green, Color.White);
            btnGame.Click += (s, e) => { SaveAutoLaunch("CN"); LaunchGame("CN"); };

            btnGameEn = MakeButton("Launch EN (Global)", green, Color.White);
            btnGameEn.Click += (s, e) => { SaveAutoLaunch("EN"); LaunchGame("EN"); };

            btnAccount = MakeButton(Host ? "Register CN Account" : "My Account", dark, Color.White);
            btnAccount.Click += (s, e) => OpenUrl(Host ? "http://127.0.0.1:10030/account/register.html" : joinUrl + "/player");

            btnCopy = MakeButton("Copy Join Address", dark, Color.White);
            btnCopy.Click += (s, e) => CopyJoinAddress();

            btnRestart = MakeButton("Restart Server", dark, Color.White);
            btnRestart.Click += (s, e) => Task.Run(() => RestartServer());

            btnSwitch = MakeButton("Switch Mode", dark, Color.White);
            btnSwitch.Click += (s, e) => SwitchMode();

            btnStop = MakeButton("Stop All & Exit", Color.FromArgb(180, 40, 40), Color.White);
            btnStop.Click += (s, e) => { ShutdownAll(); Close(); };

            if (Host)
                btnPanel.Controls.AddRange(new Control[] { btnAdmin, btnGame, btnGameEn, btnAccount, btnCopy, btnRestart, btnSwitch, btnStop });
            else
                btnPanel.Controls.AddRange(new Control[] { btnGame, btnGameEn, btnAccount, btnSwitch, btnStop });
            Controls.Add(btnPanel);

            txtLog = new TextBox
            {
                Location = new Point(18, 198),
                Size = new Size(768, 216),
                Multiline = true,
                ReadOnly = true,
                ScrollBars = ScrollBars.Vertical,
                BackColor = Color.FromArgb(9, 12, 17),
                ForeColor = Color.FromArgb(185, 197, 217),
                Font = new Font("Consolas", 9f),
                BorderStyle = BorderStyle.FixedSingle,
                Anchor = AnchorStyles.Top | AnchorStyles.Bottom | AnchorStyles.Left | AnchorStyles.Right
            };
            Controls.Add(txtLog);

            statusTimer = new System.Windows.Forms.Timer { Interval = 2000 };
            statusTimer.Tick += (s, e) => RefreshBadges();
            statusTimer.Start();
        }

        private Label MakeBadge(string text)
        {
            return new Label
            {
                Text = text,
                AutoSize = true,
                Margin = new Padding(0, 0, 14, 0),
                ForeColor = Color.FromArgb(250, 176, 5),
                Font = new Font("Segoe UI", 8.5f, FontStyle.Bold),
                Visible = text.Length > 0
            };
        }

        private Button MakeButton(string text, Color bg, Color fg)
        {
            var b = new Button
            {
                Text = text,
                AutoSize = true,
                Padding = new Padding(8, 4, 8, 4),
                Height = 34,
                FlatStyle = FlatStyle.Flat,
                BackColor = bg,
                ForeColor = fg,
                Font = new Font("Segoe UI", 9f, FontStyle.Bold),
                Cursor = Cursors.Hand,
                Margin = new Padding(0, 0, 8, 6)
            };
            b.FlatAppearance.BorderColor = Color.FromArgb(44, 54, 72);
            return b;
        }

        private void Log(string msg)
        {
            string line = string.Format("[{0:HH:mm:ss}] {1}{2}", DateTime.Now, msg, Environment.NewLine);
            try
            {
                if (InvokeRequired) BeginInvoke((Action)(() => txtLog.AppendText(line)));
                else txtLog.AppendText(line);
            }
            catch { }
        }

        private void RefreshBadges()
        {
            if (Host)
            {
                SetBadge(lblMysql, "MySQL", IsPortOpen(3306));
                SetBadge(lblServer, "Server", IsPortOpen(10029));
                SetBadge(lblAdmin, "GM Panel", IsPortOpen(10030));
            }
            SetBadge(lblProxy, "Proxy", proxyProc != null && !proxyProc.HasExited);
        }

        private void SetBadge(Label lbl, string name, bool up)
        {
            lbl.Text = name + (up ? ": ON" : ": OFF");
            lbl.ForeColor = up ? Color.FromArgb(64, 192, 87) : Color.FromArgb(250, 82, 82);
        }

        private void SetServerBadge(string text, bool up)
        {
            try { BeginInvoke((Action)(() => { lblServer.Text = text; lblServer.ForeColor = up ? Color.FromArgb(64, 192, 87) : Color.FromArgb(250, 82, 82); })); } catch { }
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

        private void EnsureCertTrusted()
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
                if (File.Exists(certPath))
                {
                    var cert = new X509Certificate2(certPath);
                    using (var store = new X509Store(StoreName.Root, StoreLocation.LocalMachine))
                    {
                        store.Open(OpenFlags.ReadWrite);
                        if (store.Certificates.Find(X509FindType.FindByThumbprint, cert.Thumbprint, false).Count == 0)
                        {
                            store.Add(cert);
                            Log("Installed this PC's proxy certificate (Trusted Root).");
                        }
                    }
                    Log("Proxy HTTPS certificate trusted OK.");
                }
            }
            catch (Exception ex)
            {
                Log("Warning: could not trust the proxy certificate (" + ex.Message + ").");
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
                BeginInvoke((Action)(() =>
                {
                    Process.Start(new ProcessStartInfo { FileName = Application.ExecutablePath, WorkingDirectory = rootDir, UseShellExecute = true });
                    Close();
                }));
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
            try
            {
                if (SelfUpdate()) return;
                if (!File.Exists(pythonExe) || !File.Exists(mitmdumpExe))
                {
                    Log("[ERROR] Python / mitmproxy is missing in runtime\\. Run LocalArknights-Setup.exe again to repair.");
                    return;
                }
                EnsureCertTrusted();
                if (Host) StartHost();
                else StartJoin();
            }
            catch (Exception ex)
            {
                Log("[ERROR] Startup exception: " + ex.Message);
            }
        }

        private void StartJoin()
        {
            Log("JOIN mode: game traffic goes to " + joinUrl);
            File.WriteAllText(proxyTargetPath, joinUrl, new UTF8Encoding(false));
            SetServerBadge("Server: checking...", false);
            bool up = RemoteHealthy(joinUrl);
            SetServerBadge(up ? "Server: ONLINE" : "Server: NOT REACHABLE", up);
            if (!up) Log("[WARN] " + joinUrl + " does not answer. Is your friend's server running? Is the address right? (Switch Mode to change it)");

            Log("[1/1] Starting proxy for the game on this PC...");
            proxyProc = StartBg(mitmdumpExe,
                string.Format("--mode local:Arknights.exe,PlatformProcess.exe,QtWebEngineProcess.exe,msedgewebview2.exe --set rawtcp=false -s \"{0}\"", proxyScript),
                rootDir, proxyLogPath);
            Thread.Sleep(1500);
            Log("Proxy active. Log in with your e-mail; the first code you type becomes your PIN.");
            Log("\"My Account\" opens your account page (skip tutorial, add operators, change PIN).");
            AutoLaunch();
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
                    if (RunPython(firstRunScript, "mysql-files", 180000) != 0) { Log("[ERROR] MySQL setup failed (see above)."); return; }
                }
                Log("[1/4] Starting MySQL on 127.0.0.1:3306...");
                mysqlProc = StartBg(Path.Combine(mysqlBin, "mysqld.exe"), string.Format("--defaults-file=\"{0}\"", mysqlIni), mysqlBin, null);
                startedMysqlOurselves = true;
                if (!WaitForPort(3306, 60)) { Log("[ERROR] MySQL did not start within 60 seconds."); return; }
                Log("[1/4] MySQL is ready.");
            }
            else Log("[1/4] MySQL is already running.");
            if (RunPython(firstRunScript, "database", 60000) != 0) { Log("[ERROR] Database setup failed (see above)."); return; }

            // 1b. Tunnel first, so the server starts with its public address
            StartTunnel();

            // 2. Server
            StartServerOnly();

            // 3. Proxy: this PC's game, and phones on the Wi-Fi (:8080) if enabled
            string modes = "--mode local:Arknights.exe,PlatformProcess.exe,QtWebEngineProcess.exe,msedgewebview2.exe";
            if (phoneProxy)
            {
                EnsureFirewallRules();
                modes += " --mode regular@0.0.0.0:8080";
            }
            Log("[3/4] Starting proxy" + (phoneProxy ? " (this PC + phones on :8080)" : "") + "...");
            // phone_guard first: tunnels of the phone bridge may only reach game addresses
            proxyProc = StartBg(mitmdumpExe, string.Format("{0} --set rawtcp=false -s \"{1}\" -s \"{2}\"", modes, Path.Combine(rootDir, @"proxy\phone_guard.py"), proxyScript), rootDir, proxyLogPath);
            Thread.Sleep(1500);
            Log("[3/4] Proxy active.");

            // 3b. Optional private VLESS-WS bridge (only if you set up runtime\sing-box yourself).
            // Only the safe copy of its settings is ever run: game addresses only, one ID per player.
            if (File.Exists(singboxExe) && File.Exists(singboxConfig) && !IsPortOpen(8081))
            {
                if (RunPython(Path.Combine(rootDir, @"launcher\phone_bridge.py"), "", 30000) != 0)
                    Log("[3b] The phone bridge stays off: its safe settings could not be made (see above).");
                else
                {
                    string safeConfig = Path.Combine(Path.GetDirectoryName(singboxConfig), "config.safe.json");
                    singboxProc = StartBg(singboxExe, string.Format("run -c \"{0}\"", safeConfig), Path.GetDirectoryName(singboxExe), null);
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
            if (publicUrl != null)
                Log("Friends: send them  " + publicUrl + "  (Copy Join Address). Their account page: " + publicUrl + "/player");
            OpenUrl("http://127.0.0.1:10030");
            AutoLaunch();
            Log("Keep this window open while playing. Close it to shut everything down.");
        }

        private void StartTunnel()
        {
            string mode = tunnel;
            if (mode == "") mode = File.Exists(cloudflaredTokenPath) ? "TOKEN" : "OFF";
            if (mode == "OFF") { publicUrl = null; return; }
            if (!File.Exists(cloudflaredExe))
            {
                Log("[WARN] cloudflared.exe not found; friends can't join over the internet. Run Setup again and tick 'let friends join'.");
                return;
            }
            if (mode == "TOKEN" && File.Exists(cloudflaredTokenPath))
            {
                string cfToken = File.ReadAllText(cloudflaredTokenPath).Trim();
                if (cfToken.Length == 0) return;
                cloudflaredProc = StartBg(cloudflaredExe, "tunnel --no-autoupdate run --token " + cfToken, rootDir, tunnelLogPath);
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

        private void CopyJoinAddress()
        {
            string u = publicUrl ?? ReadServerUrl();
            if (u == null)
            {
                MessageBox.Show(this, "Friends can't join yet: no tunnel is running.\r\n\r\nClick Switch Mode, choose Host and tick \"Let friends join\".", "LocalArknights");
                return;
            }
            try { Clipboard.SetText(u); } catch { }
            MessageBox.Show(this, "Copied:\r\n\r\n" + u + "\r\n\r\nSend this to your friends. In their launcher they choose \"Join\" and paste it.\r\nThey log in in the game with any e-mail; the first code they type becomes their PIN.\r\nTheir own account page: " + u + "/player", "LocalArknights");
        }

        private void SwitchMode()
        {
            string oldMode = mode, oldUrl = joinUrl, oldTunnel = tunnel;
            mode = "";
            AskModeKeepRunning();
            if (mode == oldMode && joinUrl == oldUrl && tunnel == oldTunnel) return;
            MessageBox.Show(this, "Saved. The launcher will now close; start it again to use the new mode.", "LocalArknights");
            ShutdownAll();
            Close();
        }

        private void AskModeKeepRunning()
        {
            using (var d = new ModeDialog(joinUrl, tunnel == "QUICK"))
            {
                if (d.ShowDialog(this) != DialogResult.OK) { mode = Host ? "HOST" : "JOIN"; LoadSettings(); return; }
                mode = d.Mode;
                if (mode == "JOIN") joinUrl = d.JoinUrl;
                else if (tunnel != "TOKEN") tunnel = d.QuickTunnel ? "QUICK" : "OFF";
            }
            WriteSettings();
        }

        private void EnsureFirewallRules()
        {
            try
            {
                RunHidden("netsh", "advfirewall firewall delete rule name=\"LocalArknights Phone Proxy 8080\"", rootDir, 5000);
                RunHidden("netsh", "advfirewall firewall add rule name=\"LocalArknights Phone Proxy 8080\" dir=in action=allow protocol=TCP localport=8080 profile=private", rootDir, 5000);
                Log("Windows Firewall: port 8080 opened on private (home) networks for phones.");
            }
            catch (Exception ex)
            {
                Log("Warning: could not configure the firewall (" + ex.Message + ").");
            }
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
            Log("Restarting LocalArknights server...");
            KillProc(ref serverProc);
            Thread.Sleep(1000);
            StartServerOnly();
        }

        private int ConfiguredClientCount()
        {
            int count = 0;
            if (!string.IsNullOrWhiteSpace(gameExe) && File.Exists(gameExe)) count++;
            if (!string.IsNullOrWhiteSpace(gameExeEn) && File.Exists(gameExeEn)) count++;
            return count;
        }

        private void AutoLaunch()
        {
            if (ConfiguredClientCount() >= 2)
            {
                Log("Multiple clients configured (CN & EN) — click \"Launch CN\" or \"Launch EN (Global)\" to pick which one to start.");
                return;
            }
            if (autoLaunch == "EN") LaunchGame("EN");
            else if (autoLaunch == "CN") LaunchGame("CN");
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
                    "# Game started when the launcher is ready: CN, EN or NONE (set by the last Launch button you pressed)\r\n" +
                    "AUTO_LAUNCH=" + autoLaunch + "\r\n" +
                    "# Get new versions by itself when the launcher starts: ON or OFF\r\n" +
                    "AUTO_UPDATE=" + (autoUpdate ? "ON" : "OFF") + "\r\n", Encoding.UTF8);
            }
            catch (Exception) { }
        }

        private void SaveAutoLaunch(string which)
        {
            autoLaunch = which;
            WriteSettings();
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

        private void LaunchGame(string label)
        {
            string exe = FindGame(label);
            if (exe == null) { Log("[WARN] Arknights " + label + " was not picked; not launching."); return; }
            try
            {
                Process.Start(new ProcessStartInfo { FileName = exe, WorkingDirectory = Path.GetDirectoryName(exe), UseShellExecute = true });
                Log("Launched Arknights " + label + ".");
            }
            catch (Exception ex)
            {
                Log("[ERROR] Failed launching Arknights " + label + ": " + ex.Message);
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

        private Process StartBg(string exe, string args, string workDir, string logFile, Action<string> onLine = null)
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

        private void RunHidden(string exe, string args, string workDir, int timeoutMs)
        {
            var psi = new ProcessStartInfo { FileName = exe, Arguments = args, WorkingDirectory = workDir, UseShellExecute = false, CreateNoWindow = true };
            using (var p = Process.Start(psi))
            {
                if (p != null) p.WaitForExit(timeoutMs);
            }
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

        [STAThread]
        public static void Main()
        {
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            Application.Run(new LauncherForm());
        }
    }
}
