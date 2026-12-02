using System.Runtime.InteropServices;
using System.Windows;
using System.Windows.Interop;

namespace JellySync.Core;

internal static class Native
{
    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool GetDiskFreeSpaceEx(
        string lpDirectoryName,
        out ulong lpFreeBytesAvailable,
        out ulong lpTotalNumberOfBytes,
        out ulong lpTotalNumberOfFreeBytes);

    [DllImport("dwmapi.dll")]
    private static extern int DwmSetWindowAttribute(IntPtr hwnd, int attribute, ref int value, int size);

    /// <summary>Free space for the drive holding <paramref name="path"/>, or -1 if unknown/not connected.</summary>
    public static long FreeBytes(string path)
    {
        try
        {
            string? dir = path;
            while (!string.IsNullOrEmpty(dir) && !Directory.Exists(dir)) dir = Path.GetDirectoryName(dir);
            if (string.IsNullOrEmpty(dir)) return -1;
            return GetDiskFreeSpaceEx(dir, out var free, out _, out _) ? (long)free : -1;
        }
        catch
        {
            return -1;
        }
    }

    /// <summary>Dark title bar on Windows 10 (20H1+) and 11.</summary>
    public static void UseDarkTitleBar(Window window)
    {
        window.SourceInitialized += (_, _) =>
        {
            try
            {
                var handle = new WindowInteropHelper(window).Handle;
                int on = 1;
                DwmSetWindowAttribute(handle, 20, ref on, sizeof(int));
            }
            catch
            {
                // older Windows: keep the default title bar
            }
        };
    }
}

/// <summary>Stops Windows going back to sleep while a sync is downloading.</summary>
public sealed class KeepAwake : IDisposable
{
    [DllImport("kernel32.dll")]
    private static extern uint SetThreadExecutionState(uint flags);

    private const uint EsContinuous = 0x80000000;
    private const uint EsSystemRequired = 0x00000001;

    private readonly ManualResetEventSlim stop = new(false);

    private KeepAwake()
    {
        // The setting belongs to the thread that makes it, so keep one thread alive for it.
        var thread = new Thread(() =>
        {
            SetThreadExecutionState(EsContinuous | EsSystemRequired);
            stop.Wait();
            SetThreadExecutionState(EsContinuous);
        })
        {
            IsBackground = true,
            Name = "JellySync keep-awake",
        };
        thread.Start();
    }

    public static KeepAwake Start() => new();

    public void Dispose() => stop.Set();
}
