// Opens Windows' own window for choosing files or a folder, which Java can't do by itself. Says what was chosen, one to a
// line. Started as: ConvexPick files|folder "title" "button" owner-window
using System;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;

static class ConvexPick
{
    [ComImport, Guid("DC1C5A9C-E88A-4DDE-A5A1-60F82A20AEF7")]
    class Dialog { }

    [ComImport, Guid("D57C7288-D4AD-4768-BE02-9D969532D960"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IFileOpenDialog
    {
        [PreserveSig] int Show(IntPtr owner);
        void SetFileTypes(uint n, IntPtr types);
        void SetFileTypeIndex(uint i);
        void GetFileTypeIndex(out uint i);
        void Advise(IntPtr events, out uint cookie);
        void Unadvise(uint cookie);
        void SetOptions(uint options);
        void GetOptions(out uint options);
        void SetDefaultFolder(IShellItem item);
        void SetFolder(IShellItem item);
        void GetFolder(out IShellItem item);
        void GetCurrentSelection(out IShellItem item);
        void SetFileName([MarshalAs(UnmanagedType.LPWStr)] string name);
        void GetFileName([MarshalAs(UnmanagedType.LPWStr)] out string name);
        void SetTitle([MarshalAs(UnmanagedType.LPWStr)] string title);
        void SetOkButtonLabel([MarshalAs(UnmanagedType.LPWStr)] string text);
        void SetFileNameLabel([MarshalAs(UnmanagedType.LPWStr)] string text);
        void GetResult(out IShellItem item);
        void AddPlace(IShellItem item, int where);
        void SetDefaultExtension([MarshalAs(UnmanagedType.LPWStr)] string ending);
        void Close(int result);
        void SetClientGuid(ref Guid id);
        void ClearClientData();
        void SetFilter(IntPtr filter);
        void GetResults(out IShellItemArray items);
        void GetSelectedItems(out IShellItemArray items);
    }

    [ComImport, Guid("43826D1E-E718-42EE-BC55-A1E261C37BFE"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IShellItem
    {
        void BindToHandler(IntPtr context, ref Guid handler, ref Guid id, out IntPtr result);
        void GetParent(out IShellItem parent);
        void GetDisplayName(uint kind, [MarshalAs(UnmanagedType.LPWStr)] out string name);
        void GetAttributes(uint mask, out uint attributes);
        void Compare(IShellItem other, uint hint, out int order);
    }

    [ComImport, Guid("B63EA76D-1F85-456F-A19C-48159EFA858B"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IShellItemArray
    {
        void BindToHandler(IntPtr context, ref Guid handler, ref Guid id, out IntPtr result);
        void GetPropertyStore(int flags, ref Guid id, out IntPtr store);
        void GetPropertyDescriptionList(IntPtr key, ref Guid id, out IntPtr list);
        void GetAttributes(int flags, uint mask, out uint attributes);
        void GetCount(out uint count);
        void GetItemAt(uint i, out IShellItem item);
    }

    [DllImport("user32.dll")] static extern bool SetProcessDpiAwarenessContext(IntPtr how);

    [STAThread]
    static int Main(string[] words)
    {
        try
        {
            // Sharp on every screen, and not stretched.
            try { SetProcessDpiAwarenessContext(new IntPtr(-4)); } catch (EntryPointNotFoundException) { }
            bool folder = words[0] == "folder";
            var d = (IFileOpenDialog)new Dialog();
            uint options;
            d.GetOptions(out options);
            // Real files only, and then either a folder or as many files as wanted.
            d.SetOptions(options | 0x40u | (folder ? 0x20u : 0x200u | 0x1000u));
            // Files and folders each remember where they were last.
            var id = new Guid(folder ? "5E0B7E0A-6C43-4C0E-9C36-0F2B4B8E7A11" : "5E0B7E0A-6C43-4C0E-9C36-0F2B4B8E7A12");
            d.SetClientGuid(ref id);
            d.SetTitle(words[1]);
            d.SetOkButtonLabel(words[2]);
            if (d.Show(new IntPtr(long.Parse(words[3]))) != 0) return 1; // Changed their mind
            IShellItemArray items;
            d.GetResults(out items);
            uint n;
            items.GetCount(out n);
            using (var o = new StreamWriter(Console.OpenStandardOutput(), new UTF8Encoding(false)))
                for (uint i = 0; i < n; i++)
                {
                    IShellItem item;
                    string path;
                    items.GetItemAt(i, out item);
                    item.GetDisplayName(0x80058000u, out path);
                    o.WriteLine(path);
                }
            return 0;
        }
        catch (Exception)
        {
            return 2;
        }
    }
}
