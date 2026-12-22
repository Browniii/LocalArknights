// Shared by LocalArknights-Setup.exe and the launcher: downloads that carry on where they stopped,
// and updates from this project's GitHub releases.
using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Net;
using System.Security.Cryptography;
using System.Threading;

namespace LocalArknights
{
    public static class Updater
    {
        public static string ReleaseUrl = "https://github.com/Browniii/LocalArknights/releases/latest/download/";
        public const string CoreZip = "LocalArknights-core.zip";

        // never replaced by an update: they hold your own data
        static readonly string[] Keep = { "LocalArknights_rootlocation/config.json", "launcher_settings.ini" };
        // game tables: the server updates these itself, so a newer copy on this PC stays
        static readonly string[] Tables = { "LocalArknights_rootlocation/data/excel/", "LocalArknights_rootlocation/data/excel_en/" };

        /// <summary>"https://x.example.com/join/abc" or "x.example.com" to the server's address; null if it is not one.</summary>
        public static string ServerAddress(string typed)
        {
            string u = (typed ?? "").Trim();
            if (u.Length == 0 || u.Any(char.IsWhiteSpace)) return null;
            if (!u.Contains("://")) u = "https://" + u;
            Uri uri;
            if (!Uri.TryCreate(u, UriKind.Absolute, out uri)) return null;
            if (uri.Scheme != Uri.UriSchemeHttp && uri.Scheme != Uri.UriSchemeHttps) return null;
            if (uri.Host.IndexOf('.') < 0 && uri.Host != "localhost") return null;
            return uri.GetLeftPart(UriPartial.Authority).Replace(uri.UserInfo + "@", "");
        }

        /// <summary>Downloads to <paramref name="dest"/>. A broken download stays as ".part" and carries on next time.</summary>
        public static void Download(string url, string dest, Action<long, long> progress)
        {
            ServicePointManager.SecurityProtocol = (SecurityProtocolType)3072; // TLS 1.2
            string part = dest + ".part", tag = part + ".tag";
            Directory.CreateDirectory(Path.GetDirectoryName(Path.GetFullPath(dest)));
            for (int attempt = 1; ; attempt++)
            {
                try { Fetch(url, part, tag, progress); break; }
                catch (WebException ex)
                {
                    var answer = ex.Response as HttpWebResponse;
                    int code = answer == null ? 0 : (int)answer.StatusCode;
                    if (code == 416) File.Delete(part);             // the file on the server changed
                    else if (code >= 400 && code < 500) throw;
                    if (attempt >= 5) throw;
                }
                catch (IOException) { if (attempt >= 5) throw; }
                Thread.Sleep(1000 * attempt);
            }
            if (File.Exists(dest)) File.Delete(dest);
            File.Move(part, dest);
            File.Delete(tag);
        }

        static void Fetch(string url, string part, string tagFile, Action<long, long> progress)
        {
            long have = File.Exists(part) ? new FileInfo(part).Length : 0;
            string tag = File.Exists(tagFile) ? File.ReadAllText(tagFile) : "";
            var req = (HttpWebRequest)WebRequest.Create(url);
            req.UserAgent = "LocalArknights";
            req.Timeout = 60000;
            req.ReadWriteTimeout = 60000;
            if (have > 0 && tag.Length > 0)
            {
                req.AddRange(have);
                req.Headers["If-Range"] = tag;                      // only carry on if it is still the same file
            }
            using (var resp = (HttpWebResponse)req.GetResponse())
            using (var input = resp.GetResponseStream())
            {
                bool resumed = resp.StatusCode == HttpStatusCode.PartialContent;
                if (!resumed) have = 0;
                string etag = resp.Headers["ETag"];
                if (etag == null || etag.StartsWith("W/")) etag = resp.Headers["Last-Modified"];
                File.WriteAllText(tagFile, etag ?? "");
                long total = resp.ContentLength < 0 ? -1 : have + resp.ContentLength, done = have;
                using (var output = new FileStream(part, resumed ? FileMode.Append : FileMode.Create, FileAccess.Write))
                {
                    var buf = new byte[1 << 16];
                    int n, last = Environment.TickCount;
                    while ((n = input.Read(buf, 0, buf.Length)) > 0)
                    {
                        output.Write(buf, 0, n);
                        done += n;
                        if (progress != null && Environment.TickCount - last > 250) { last = Environment.TickCount; progress(done, total); }
                    }
                }
                if (total >= 0 && done < total) throw new IOException("the download stopped early");
                if (progress != null) progress(done, done);
            }
        }

        public static string Sha256(string file)
        {
            using (var sha = SHA256.Create())
            using (var f = File.OpenRead(file))
                return BitConverter.ToString(sha.ComputeHash(f)).Replace("-", "").ToLowerInvariant();
        }

        /// <summary>The hash the newest release gives for its files.</summary>
        public static string LatestHash()
        {
            ServicePointManager.SecurityProtocol = (SecurityProtocolType)3072;
            var req = (HttpWebRequest)WebRequest.Create(ReleaseUrl + CoreZip + ".sha256");
            req.UserAgent = "LocalArknights";
            req.Timeout = 10000;
            using (var resp = req.GetResponse())
            using (var r = new StreamReader(resp.GetResponseStream()))
            {
                string hash = r.ReadToEnd().Trim().Split(' ', '\t', '\r', '\n')[0].ToLowerInvariant();
                if (hash.Length != 64 || !hash.All(Uri.IsHexDigit)) throw new Exception("the release's hash file is not readable");
                return hash;
            }
        }

        static string HashFile(string dir) { return Path.Combine(dir, @"runtime\installed.sha256"); }

        public static string InstalledHash(string dir)
        {
            return File.Exists(HashFile(dir)) ? File.ReadAllText(HashFile(dir)).Trim() : "";
        }

        /// <summary>Only a folder that Setup installed updates itself: never a developer's copy of the source.</summary>
        public static bool MayUpdateItself(string dir)
        {
            string git = Path.Combine(dir, ".git");
            return File.Exists(HashFile(dir)) && !Directory.Exists(git) && !File.Exists(git);
        }

        public static bool GameRunning()
        {
            return Process.GetProcessesByName("Arknights").Length > 0;
        }

        /// <summary>Downloads the release's files and checks them against its hash.</summary>
        public static string FetchCore(string dir, string hash, Action<long, long> progress)
        {
            string zip = Path.Combine(dir, @"runtime\downloads\core-" + hash.Substring(0, 12) + ".zip");
            for (int attempt = 1; ; attempt++)
            {
                if (!File.Exists(zip)) Download(ReleaseUrl + CoreZip, zip, progress);
                if (Sha256(zip) == hash) return zip;
                File.Delete(zip);
                if (attempt >= 2) throw new Exception("the downloaded file is broken (its hash does not match)");
            }
        }

        /// <summary>
        /// Puts the release's files into <paramref name="dir"/>. Settings and everything under runtime\ (saves)
        /// are never touched. Each file it replaces is kept in runtime\previous, and put back if anything fails.
        /// </summary>
        public static void Apply(string zip, string dir, string hash)
        {
            string root = Path.GetFullPath(dir).TrimEnd('\\') + "\\";
            string previous = Path.Combine(root, @"runtime\previous");
            if (Directory.Exists(previous)) Directory.Delete(previous, true);
            var replaced = new List<string>();
            var added = new List<string>();
            try
            {
                using (var z = ZipFile.OpenRead(zip))
                {
                    foreach (var e in z.Entries)
                    {
                        string name = e.FullName.Replace('\\', '/');
                        if (name.EndsWith("/")) continue;
                        string target = Path.GetFullPath(Path.Combine(root, name.Replace('/', '\\')));
                        if (!target.StartsWith(root, StringComparison.OrdinalIgnoreCase)) continue;
                        string rel = target.Substring(root.Length).Replace('\\', '/');
                        if (rel.StartsWith("runtime/", StringComparison.OrdinalIgnoreCase)) continue;
                        bool exists = File.Exists(target);
                        if (exists && Keep.Contains(rel, StringComparer.OrdinalIgnoreCase)) continue;
                        if (exists && Tables.Any(t => rel.StartsWith(t, StringComparison.OrdinalIgnoreCase))
                            && File.GetLastWriteTime(target) > e.LastWriteTime.DateTime.AddSeconds(2)) continue;
                        if (exists && SameContent(e, target)) continue;

                        Directory.CreateDirectory(Path.GetDirectoryName(target));
                        if (exists)
                        {
                            string backup = Path.Combine(previous, rel.Replace('/', '\\'));
                            Directory.CreateDirectory(Path.GetDirectoryName(backup));
                            File.Copy(target, backup, true);
                            replaced.Add(rel.Replace('/', '\\'));
                            if (target.EndsWith(".exe", StringComparison.OrdinalIgnoreCase))
                            {
                                // a running program can't be overwritten, but it can be renamed
                                try { File.Delete(target + ".old"); File.Move(target, target + ".old"); }
                                catch (Exception) { }
                            }
                        }
                        else added.Add(target);
                        e.ExtractToFile(target, true);
                    }
                }
            }
            catch
            {
                foreach (string rel in replaced)
                    try { File.Copy(Path.Combine(previous, rel), Path.Combine(root, rel), true); } catch (Exception) { }
                foreach (string file in added)
                    try { File.Delete(file); } catch (Exception) { }
                throw;
            }
            Directory.CreateDirectory(Path.GetDirectoryName(HashFile(root)));
            File.WriteAllText(HashFile(root), hash);
            try { File.Delete(zip); } catch (Exception) { }
        }

        static bool SameContent(ZipArchiveEntry e, string file)
        {
            if (new FileInfo(file).Length != e.Length) return false;
            using (var a = e.Open())
            using (var b = File.OpenRead(file))
            {
                var x = new byte[1 << 16];
                var y = new byte[1 << 16];
                int n;
                while ((n = a.Read(x, 0, x.Length)) > 0)
                {
                    for (int got = 0; got < n; )
                    {
                        int m = b.Read(y, got, n - got);
                        if (m == 0) return false;
                        got += m;
                    }
                    for (int i = 0; i < n; i++) if (x[i] != y[i]) return false;
                }
            }
            return true;
        }
    }
}
