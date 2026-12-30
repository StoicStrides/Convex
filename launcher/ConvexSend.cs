// Right-clicking fifty photos makes Windows start fifty programs, one for each. This is that program: tiny, and gone
// in an instant. It leaves a note saying which file it was given, and starts Convex if it isn't already running.
using System;
using System.Diagnostics;
using System.IO;
using System.Text;
using System.Threading;

static class ConvexSend
{
    static int Main(string[] words)
    {
        try
        {
            string to = "";
            int first = 0;
            if (words.Length > 1 && words[0] == "--to") { to = words[1]; first = 2; }
            string inbox = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Convex Data", "inbox");
            Directory.CreateDirectory(inbox);
            var note = new StringBuilder().Append(to).Append('\n');
            for (int i = first; i < words.Length; i++) note.Append(Path.GetFullPath(words[i])).Append('\n');
            string name = Path.Combine(inbox, Guid.NewGuid().ToString("N"));
            File.WriteAllText(name + ".part", note.ToString(), new UTF8Encoding(false));
            File.Move(name + ".part", name + ".txt");

            bool mine;
            using (new Mutex(true, "Local\\ConvexStarting", out mine))
            {
                if (mine && Process.GetProcessesByName("Convex").Length == 0)
                {
                    string app = Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "Convex.exe");
                    Process.Start(new ProcessStartInfo(app) { UseShellExecute = false });
                    Thread.Sleep(1500);
                }
            }
            return 0;
        }
        catch (Exception)
        {
            return 1;
        }
    }
}
