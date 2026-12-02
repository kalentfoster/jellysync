namespace JellySync;

public static class Program
{
    private const string MutexName = "Local\\JellySync.Primary";

    [STAThread]
    public static int Main(string[] args)
    {
        bool sync = args.Any(a => a.Equals("--sync", StringComparison.OrdinalIgnoreCase));
        bool tray = args.Any(a => a.Equals("--tray", StringComparison.OrdinalIgnoreCase));

        // Only one copy runs. A second launch passes its request to the first and exits.
        using var mutex = new Mutex(true, MutexName, out bool isFirst);
        if (!isFirst)
        {
            Signals.Send(sync ? Signals.SyncEventName : Signals.ShowEventName);
            return 0;
        }

        var app = new App(startSync: sync, startHidden: tray || sync);
        return app.Run();
    }
}
